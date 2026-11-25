package com.gitee.huanminabc.test.nullchain.leaf.http.websocket;

import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketConnectionState;
import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketController;
import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketHeartbeatHandler;
import okhttp3.Request;
import okhttp3.WebSocket;
import okio.ByteString;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3-8：心跳轮次、单调时钟超时与发送失败可观察性。
 */
public class WebSocketHeartbeatRoundTest {

    @Test
    public void configuredIntervalAndTimeoutShouldBeUsedDirectly() {
        WebSocketController controller = new WebSocketController();
        try {
            controller.startHeartbeat(new TestHeartbeatHandler(), 5000, 100);

            assertEquals(5000, controller.getHeartbeatInterval(), "interval 应直接使用配置值");
            assertEquals(100, controller.getHeartbeatTimeout(), "timeout 不应被放大为 interval 的倍数");
        } finally {
            controller.close();
        }
    }

    @Test
    public void firstSendShouldWaitOneIntervalAndOnlyOneRoundShouldBeOutstanding() throws Exception {
        FakeWebSocket socket = new FakeWebSocket();
        WebSocketController controller = openController(socket);
        TestHeartbeatHandler handler = new TestHeartbeatHandler();
        try {
            controller.startHeartbeat(handler, 200, 3000);

            assertFalse(awaitTrue(() -> socket.sendAttempts.get() >= 1, 80),
                    "首个心跳应在握手后一个 interval 才发送");

            awaitTrue(() -> socket.sendAttempts.get() >= 1, 2000, "首个心跳未发送");
            assertEquals(1, socket.sentCount());
            assertEquals("PING", socket.firstSent());

            // 未收到回复时，后续 tick 必须跳过
            Thread.sleep(700);
            assertEquals(1, socket.sendAttempts.get(), "存在未决轮次时不应再次发送心跳");

            controller.updateHeartbeatResponseTime(socket, handler);
            awaitTrue(() -> socket.sendAttempts.get() >= 2, 2000, "回复后下一轮心跳未发送");
            assertEquals(2, socket.sentCount());
        } finally {
            controller.close();
        }
    }

    @Test
    public void timeoutShouldCloseOnceAfterConfiguredWindow() throws Exception {
        FakeWebSocket socket = new FakeWebSocket();
        WebSocketController controller = openController(socket);
        try {
            // timeout 小于 interval 也应被直接使用
            controller.startHeartbeat(new TestHeartbeatHandler(), 100, 150);

            awaitTrue(() -> socket.sendAttempts.get() >= 1, 2000, "首个心跳未发送");
            awaitTrue(() -> socket.closeCount.get() >= 1, 2000, "deadline 到达后未关闭连接");

            assertEquals(1, socket.closeCount.get());
            assertTrue(socket.closeReason.get() != null && socket.closeReason.get().contains("心跳超时"),
                    "关闭原因应体现心跳超时: " + socket.closeReason.get());
            assertEquals(1, socket.sendAttempts.get(), "超时处理后不应继续发送心跳");
            assertFalse(controller.isOpen());

            Thread.sleep(300);
            assertEquals(1, socket.closeCount.get(), "同一轮超时只能处理一次");
            assertEquals(WebSocketConnectionState.CLOSING, controller.getConnectionState());
        } finally {
            controller.close();
        }
    }

    @Test
    public void replyFromOldConnectionShouldNotClearCurrentRound() throws Exception {
        FakeWebSocket socket = new FakeWebSocket();
        WebSocketController controller = openController(socket);
        TestHeartbeatHandler handler = new TestHeartbeatHandler();
        try {
            controller.startHeartbeat(handler, 150, 3000);
            awaitTrue(() -> socket.sendAttempts.get() >= 1, 2000, "首个心跳未发送");

            FakeWebSocket oldSocket = new FakeWebSocket();
            controller.updateHeartbeatResponseTime(oldSocket, handler);
            Thread.sleep(500);
            assertEquals(1, socket.sendAttempts.get(), "旧连接回复不应清除当前轮次");

            // 模拟重连后在新连接上重新启动心跳
            FakeWebSocket newSocket = new FakeWebSocket();
            controller.setWebSocket(newSocket);
            controller.startHeartbeat(handler, 150, 3000);
            awaitTrue(() -> newSocket.sendAttempts.get() >= 1, 2000, "重连后首个心跳未发送");
            assertEquals(1, socket.sendAttempts.get(), "旧连接不应再发送心跳");

            // 重连已重置轮次，旧连接回复仍不能清除新轮次
            controller.updateHeartbeatResponseTime(oldSocket, handler);
            Thread.sleep(400);
            assertEquals(1, newSocket.sendAttempts.get(), "旧连接回复不应清除重连后的轮次");

            controller.updateHeartbeatResponseTime(newSocket, handler);
            awaitTrue(() -> newSocket.sendAttempts.get() >= 2, 2000, "新连接回复后下一轮未发送");
        } finally {
            controller.close();
        }
    }

    @Test
    public void missingOrFailingHeartbeatMustNotStartReplyTimer() throws Exception {
        // 无消息
        FakeWebSocket nullSocket = new FakeWebSocket();
        WebSocketController nullController = openController(nullSocket);
        TestHeartbeatHandler nullHandler = new TestHeartbeatHandler();
        nullHandler.nullMessage = true;
        try {
            nullController.startHeartbeat(nullHandler, 80, 80);
            awaitTrue(() -> nullHandler.generated.get() >= 3, 2000, "未持续尝试生成心跳");
            assertEquals(0, nullSocket.closeCount.get(), "无消息不应启动回复计时或关闭连接");
            assertTrue(nullController.isOpen());
        } finally {
            nullController.close();
        }

        // 生成异常
        FakeWebSocket throwSocket = new FakeWebSocket();
        WebSocketController throwController = openController(throwSocket);
        TestHeartbeatHandler throwHandler = new TestHeartbeatHandler();
        throwHandler.throwOnGenerate = true;
        try {
            throwController.startHeartbeat(throwHandler, 80, 80);
            awaitTrue(() -> throwHandler.generated.get() >= 3, 2000, "生成异常后未继续尝试");
            assertEquals(0, throwSocket.closeCount.get(), "生成异常不应启动回复计时或关闭连接");
            assertTrue(throwController.isOpen());
        } finally {
            throwController.close();
        }

        // 底层拒绝发送
        FakeWebSocket rejectSocket = new FakeWebSocket();
        rejectSocket.sendResult = false;
        WebSocketController rejectController = openController(rejectSocket);
        TestHeartbeatHandler rejectHandler = new TestHeartbeatHandler();
        try {
            rejectController.startHeartbeat(rejectHandler, 80, 80);
            awaitTrue(() -> rejectSocket.sendAttempts.get() >= 3, 2000, "发送被拒绝后未继续尝试");
            assertEquals(0, rejectSocket.sentCount());
            assertEquals(0, rejectSocket.closeCount.get(), "发送被拒绝不应启动回复计时或关闭连接");
            assertTrue(rejectController.isOpen());
        } finally {
            rejectController.close();
        }
    }

    @Test
    public void slowGenerationShouldNotBlockTimerOrOtherConnections() throws Exception {
        FakeWebSocket slowSocket = new FakeWebSocket();
        WebSocketController slowController = openController(slowSocket);
        TestHeartbeatHandler slowHandler = new TestHeartbeatHandler();
        slowHandler.started = new CountDownLatch(1);
        slowHandler.release = new CountDownLatch(1);
        WebSocketController normalController = null;
        try {
            slowController.startHeartbeat(slowHandler, 50, 1000);
            assertTrue(slowHandler.started.await(2, TimeUnit.SECONDS), "慢生成未开始");

            // 慢生成占用独立线程时，另一个连接的心跳仍应正常发送
            FakeWebSocket normalSocket = new FakeWebSocket();
            normalController = openController(normalSocket);
            normalController.startHeartbeat(new TestHeartbeatHandler(), 50, 1000);
            awaitTrue(() -> normalSocket.sendAttempts.get() >= 1, 2000, "其他连接心跳被慢生成阻塞");

            // 慢生成期间 tick 应跳过，不能在恢复后补发多轮
            Thread.sleep(300);
            slowHandler.release.countDown();
            awaitTrue(() -> slowSocket.sendAttempts.get() >= 1, 2000, "慢生成恢复后未发送心跳");
            Thread.sleep(200);
            assertEquals(1, slowSocket.sendAttempts.get(), "慢生成期间不应叠加多个发送任务");
            assertTrue(normalController.isOpen());
        } finally {
            slowHandler.release.countDown();
            slowController.close();
            if (normalController != null) {
                normalController.close();
            }
        }
    }

    private static WebSocketController openController(FakeWebSocket socket) {
        WebSocketController controller = new WebSocketController();
        controller.setWebSocket(socket);
        controller.setConnectionState(WebSocketConnectionState.CONNECTED);
        return controller;
    }

    private static boolean awaitTrue(BooleanSupplier condition, long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() - deadline < 0) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }

    private static void awaitTrue(BooleanSupplier condition, long timeoutMillis, String message) throws InterruptedException {
        assertTrue(awaitTrue(condition, timeoutMillis), message);
    }

    private static class TestHeartbeatHandler implements WebSocketHeartbeatHandler {
        private final AtomicInteger generated = new AtomicInteger();
        private volatile CountDownLatch started;
        private volatile CountDownLatch release;
        private volatile boolean throwOnGenerate;
        private volatile boolean nullMessage;

        @Override
        public String generateHeartbeat() {
            generated.incrementAndGet();
            CountDownLatch startedLatch = started;
            if (startedLatch != null) {
                startedLatch.countDown();
            }
            CountDownLatch releaseLatch = release;
            if (releaseLatch != null) {
                try {
                    releaseLatch.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (throwOnGenerate) {
                throw new IllegalStateException("generation failed");
            }
            return nullMessage ? null : "PING";
        }

        @Override
        public boolean isHeartbeatResponse(String text) {
            return "PONG".equals(text);
        }
    }

    private static class FakeWebSocket implements WebSocket {
        private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger sendAttempts = new AtomicInteger();
        private final AtomicInteger closeCount = new AtomicInteger();
        private final AtomicReference<String> closeReason = new AtomicReference<>();
        private volatile boolean sendResult = true;

        @Override
        public Request request() {
            return new Request.Builder().url("http://127.0.0.1/").build();
        }

        @Override
        public long queueSize() {
            return 0;
        }

        @Override
        public boolean send(String text) {
            sendAttempts.incrementAndGet();
            if (!sendResult) {
                return false;
            }
            sent.add(text);
            return true;
        }

        @Override
        public boolean send(ByteString bytes) {
            return send(bytes.utf8());
        }

        @Override
        public boolean close(int code, String reason) {
            closeCount.incrementAndGet();
            closeReason.set(reason);
            return true;
        }

        @Override
        public void cancel() {
        }

        int sentCount() {
            synchronized (sent) {
                return sent.size();
            }
        }

        String firstSent() {
            synchronized (sent) {
                return sent.isEmpty() ? null : sent.get(0);
            }
        }
    }
}
