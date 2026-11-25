package com.gitee.huanminabc.test.nullchain.leaf.http.websocket;

import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketConnectionState;
import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketController;
import okhttp3.Request;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3-5：WebSocket 并发发送串行协调、失败保留与三次释放队首。
 */
public class WebSocketSendConcurrencyTest {

    @Test
    public void concurrentSendersShouldKeepEveryMessageOnceInPerProducerOrder() throws Exception {
        FakeWebSocket socket = new FakeWebSocket();
        WebSocketController controller = openController(socket);

        int producers = 8;
        int perProducer = 40;
        ExecutorService executor = Executors.newFixedThreadPool(producers);
        CountDownLatch start = new CountDownLatch(1);
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        try {
            for (int p = 0; p < producers; p++) {
                final int producer = p;
                futures.add(executor.submit(() -> {
                    await(start);
                    for (int i = 0; i < perProducer; i++) {
                        controller.send(producer + "-" + i);
                    }
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        List<String> sent = socket.snapshot();
        assertEquals(producers * perProducer, sent.size(), "消息总数不一致");
        assertEquals(producers * perProducer, new HashSet<>(sent).size(), "存在重复发送的消息");
        assertEquals(0, controller.getPendingMessageCount());

        for (int p = 0; p < producers; p++) {
            int last = -1;
            for (String message : sent) {
                if (message.startsWith(p + "-")) {
                    int index = Integer.parseInt(message.substring((p + "-").length()));
                    assertTrue(index > last, "生产者内顺序被打乱: " + p + " -> " + sent);
                    last = index;
                }
            }
            assertEquals(perProducer - 1, last, "生产者消息缺失: " + p);
        }
    }

    @Test
    public void rejectedHeadShouldStayForTwoFailuresAndBeReleasedOnThird() {
        FakeWebSocket socket = new FakeWebSocket();
        socket.sendResult = false;
        WebSocketController controller = openController(socket);

        controller.send("head");
        assertEquals(1, controller.getPendingMessageCount(), "首次拒绝应保留队首");
        assertEquals(0, socket.snapshot().size());

        controller.trySend();
        assertEquals(1, controller.getPendingMessageCount(), "第二次拒绝应保留队首");

        controller.trySend();
        assertEquals(0, controller.getPendingMessageCount(), "第三次失败应释放队首");

        socket.sendResult = true;
        controller.send("next");
        assertEquals(1, socket.snapshot().size());
        assertEquals("next", socket.snapshot().get(0), "后续消息不应被误删");
        assertEquals(0, controller.getPendingMessageCount());
    }

    @Test
    public void exceptionShouldCountAsFailureAndDisconnectShouldKeepQueue() {
        FakeWebSocket socket = new FakeWebSocket();
        socket.sendThrows = true;
        WebSocketController controller = openController(socket);

        controller.send("head");
        assertEquals(1, controller.getPendingMessageCount());
        controller.trySend();
        assertEquals(1, controller.getPendingMessageCount());

        // 连接断开不是一次实际发送失败，消息保留在队列
        controller.setConnectionState(WebSocketConnectionState.CLOSED);
        controller.trySend();
        assertEquals(1, controller.getPendingMessageCount(), "断连不应释放队首");

        controller.setConnectionState(WebSocketConnectionState.CONNECTED);
        socket.sendThrows = false;
        socket.sendResult = true;
        controller.trySend();
        assertEquals(0, controller.getPendingMessageCount(), "恢复连接后应发送成功的队首");
        assertEquals(Collections.singletonList("head"), socket.snapshot());
    }

    @Test
    public void queuePoliciesShouldBePreservedUnderSerializedSend() {
        FakeWebSocket socket = new FakeWebSocket();
        WebSocketController controller = openController(socket);
        controller.setConnectionState(WebSocketConnectionState.CLOSED);
        controller.setMaxQueueSize(1);

        controller.setQueueFullPolicy(WebSocketController.QueueFullPolicy.DROP_OLDEST);
        controller.send("old");
        controller.send("new");
        assertEquals(1, controller.getPendingMessageCount());
        assertEquals("new", firstPending(controller, socket), "DROP_OLDEST 应保留最新消息");

        controller.clearMessageQueue();
        controller.setConnectionState(WebSocketConnectionState.CLOSED);
        controller.setQueueFullPolicy(WebSocketController.QueueFullPolicy.REJECT);
        controller.send("kept");
        assertFalse(controller.send("rejected"), "REJECT 策略应拒绝新消息");
        assertEquals(1, controller.getPendingMessageCount());
        assertEquals("kept", firstPending(controller, socket), "REJECT 不应移除已有消息");
    }

    private static String firstPending(WebSocketController controller, FakeWebSocket socket) {
        controller.setConnectionState(WebSocketConnectionState.CONNECTED);
        controller.trySend();
        List<String> sent = socket.snapshot();
        return sent.isEmpty() ? null : sent.get(sent.size() - 1);
    }

    private static WebSocketController openController(FakeWebSocket socket) {
        WebSocketController controller = new WebSocketController();
        controller.setWebSocket(socket);
        controller.setConnectionState(WebSocketConnectionState.CONNECTED);
        return controller;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static class FakeWebSocket implements WebSocket {
        private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        volatile boolean sendResult = true;
        volatile boolean sendThrows = false;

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
            if (sendThrows) {
                throw new IllegalStateException("send failed");
            }
            if (!sendResult) {
                return false;
            }
            sent.add(text);
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        }

        @Override
        public boolean send(ByteString bytes) {
            return send(bytes.utf8());
        }

        @Override
        public boolean close(int code, String reason) {
            return true;
        }

        @Override
        public void cancel() {
        }

        List<String> snapshot() {
            synchronized (sent) {
                return new ArrayList<>(sent);
            }
        }
    }
}
