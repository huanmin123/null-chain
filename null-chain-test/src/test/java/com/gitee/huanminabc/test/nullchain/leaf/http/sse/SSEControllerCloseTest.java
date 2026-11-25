package com.gitee.huanminabc.test.nullchain.leaf.http.sse;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.leaf.http.sse.EventMessage;
import com.gitee.huanminabc.nullchain.leaf.http.sse.SSEController;
import com.gitee.huanminabc.nullchain.leaf.http.sse.SSEEventListener;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3-4：SSE 关闭唤醒阻塞读取、释放连接且不触发重试/重连。
 */
public class SSEControllerCloseTest {

    private HttpServer server;
    private ExecutorService serverExecutor;

    @AfterEach
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
    }

    @Test
    public void closeShouldWakeBlockedReadWithoutRetryOrReconnect() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch firstEvent = new CountDownLatch(1);
        CountDownLatch interruptReceived = new CountDownLatch(1);
        CountDownLatch serverWriteFailed = new CountDownLatch(1);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "sse-close-test-server");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(serverExecutor);
        server.createContext("/sse", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            OutputStream output = exchange.getResponseBody();
            try {
                output.write("data: first\n\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
                firstEvent.countDown();
                Thread.sleep(300);
                output.write("data: second\n\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
            } catch (Exception e) {
                serverWriteFailed.countDown();
            } finally {
                try {
                    output.close();
                } catch (Exception ignored) {
                }
                exchange.close();
            }
        });
        server.start();

        AtomicInteger errors = new AtomicInteger();
        AtomicInteger events = new AtomicInteger();
        CountDownLatch eventReceived = new CountDownLatch(1);
        SSEController controller = Null.ofHttp("http://127.0.0.1:" + server.getAddress().getPort() + "/sse")
                .retryCount(2)
                .connectTimeout(2, TimeUnit.SECONDS)
                .get()
                .toSSEText(new SSEEventListener<String>() {
                    @Override
                    public void onOpen() {
                    }

                    @Override
                    public void onEvent(EventMessage<String> msg) {
                        events.incrementAndGet();
                        eventReceived.countDown();
                    }

                    @Override
                    public void onNonSseResponse(String responseBody, String contentType) {
                        errors.incrementAndGet();
                    }

                    @Override
                    public void onError(int attempt, int errorCode, String message, Throwable t) {
                        errors.incrementAndGet();
                    }

                    @Override
                    public void onComplete() {
                    }

                    @Override
                    public void onInterrupt() {
                        interruptReceived.countDown();
                    }
                });

        assertTrue(eventReceived.await(3, TimeUnit.SECONDS), "未收到首个 SSE 事件");
        controller.close("测试主动关闭");

        assertTrue(interruptReceived.await(3, TimeUnit.SECONDS), "阻塞读取未被唤醒");
        assertTrue(controller.await(2, TimeUnit.SECONDS), "控制器未在有界时间内结束");
        assertEquals(0, errors.get(), "主动关闭不应报告错误");
        assertEquals(1, requests.get(), "主动关闭不应触发重试或重连");
        assertTrue(events.get() <= 1);

        // 重复关闭安全
        controller.close();
        controller.close("重复关闭");
        assertTrue(controller.isDestroyed());
    }

    @Test
    public void closeBeforeHandshakeShouldPreventConnectionAndReportNoError() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "sse-preclose-test-server");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(serverExecutor);
        server.createContext("/sse", exchange -> {
            requests.incrementAndGet();
            try {
                release.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();

        AtomicInteger errors = new AtomicInteger();
        AtomicInteger events = new AtomicInteger();
        CountDownLatch eventReceived = new CountDownLatch(1);
        SSEController controller = Null.ofHttp("http://127.0.0.1:" + server.getAddress().getPort() + "/sse")
                .retryCount(2)
                .connectTimeout(2, TimeUnit.SECONDS)
                .get()
                .toSSEText(new SSEEventListener<String>() {
                    @Override
                    public void onOpen() {
                    }

                    @Override
                    public void onEvent(EventMessage<String> msg) {
                        events.incrementAndGet();
                    }

                    @Override
                    public void onNonSseResponse(String responseBody, String contentType) {
                        errors.incrementAndGet();
                    }

                    @Override
                    public void onError(int attempt, int errorCode, String message, Throwable t) {
                        errors.incrementAndGet();
                    }

                    @Override
                    public void onComplete() {
                    }

                    @Override
                    public void onInterrupt() {
                    }
                });

        controller.close("握手前关闭");
        release.countDown();

        assertTrue(controller.await(2, TimeUnit.SECONDS), "握手前关闭后控制器未结束");
        Thread.sleep(300);
        assertEquals(0, errors.get(), "握手前关闭不应报告错误");
        assertEquals(0, events.get());
        assertFalse(requests.get() > 1, "握手前关闭后不应建立多次连接，实际: " + requests.get());
    }
}
