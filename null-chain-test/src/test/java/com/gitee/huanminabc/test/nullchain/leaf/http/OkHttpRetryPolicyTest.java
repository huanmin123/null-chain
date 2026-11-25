package com.gitee.huanminabc.test.nullchain.leaf.http;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.leaf.http.OkHttpBuild;
import com.sun.net.httpserver.HttpServer;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3-7：重试次数语义、幂等方法分类与退避中断。
 */
public class OkHttpRetryPolicyTest {

    private HttpServer server;
    private ExecutorService serverExecutor;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build();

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
    public void configuredRetryCountShouldMeanAttemptsAfterFirstFailure() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            exchange.close();
        });
        String url = baseUrl() + "/fail";

        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 0, 10));
        assertEquals(1, requests.get());

        requests.set(0);
        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 1, 10));
        assertEquals(2, requests.get());

        requests.set(0);
        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 2, 10));
        assertEquals(3, requests.get());
    }

    @Test
    public void retryShouldStopImmediatelyAfterSuccess() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            int attempt = requests.incrementAndGet();
            if (attempt < 3) {
                exchange.close();
                return;
            }
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        String url = baseUrl() + "/flaky";

        String result = OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 5, 10);

        assertEquals("ok", result);
        assertEquals(3, requests.get());
    }

    @Test
    public void postShouldNotBeRetriedWhileIdempotentMethodsAreRetried() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        AtomicInteger puts = new AtomicInteger();
        AtomicInteger deletes = new AtomicInteger();
        startServer(exchange -> {
            String method = exchange.getRequestMethod();
            if ("POST".equals(method)) {
                posts.incrementAndGet();
            } else if ("PUT".equals(method)) {
                puts.incrementAndGet();
            } else if ("DELETE".equals(method)) {
                deletes.incrementAndGet();
            }
            exchange.close();
        });
        String base = baseUrl();

        RequestBody body = RequestBody.create(MediaType.parse("text/plain"), "payload");
        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(base + "/p", client,
                        new Request.Builder().url(base + "/p").post(body), 2, 10));
        assertEquals(1, posts.get(), "POST 不应自动重发");

        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(base + "/u", client,
                        new Request.Builder().url(base + "/u").put(body), 2, 10));
        assertEquals(3, puts.get(), "PUT 应重试");

        assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(base + "/d", client,
                        new Request.Builder().url(base + "/d").delete(), 2, 10));
        assertEquals(3, deletes.get(), "DELETE 应重试");
    }

    @Test
    public void postBodyShouldBeMarkedOneShotWithoutChangingPayload() throws Exception {
        AtomicBoolean written = new AtomicBoolean();
        RequestBody original = new RequestBody() {
            @Override
            public MediaType contentType() {
                return MediaType.parse("text/plain; charset=utf-8");
            }

            @Override
            public void writeTo(okio.BufferedSink sink) throws IOException {
                written.set(true);
                sink.writeUtf8("payload");
            }
        };

        assertFalse(original.isOneShot());
        RequestBody oneShot = OkHttpBuild.oneShotRequestBody(original);
        assertTrue(oneShot.isOneShot(), "POST 请求体必须标记为 one-shot");
        assertEquals(original.contentType(), oneShot.contentType());
        assertEquals(original.contentLength(), oneShot.contentLength());

        okio.Buffer buffer = new okio.Buffer();
        oneShot.writeTo(buffer);
        assertEquals("payload", buffer.readUtf8());
        assertTrue(written.get());
        assertSame(oneShot, OkHttpBuild.oneShotRequestBody(oneShot));
    }

    @Test
    public void non2xxShouldNotBeRetriedByStatus() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            byte[] body = "error".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        String url = baseUrl() + "/500";

        NullChainException error = assertThrows(NullChainException.class,
                () -> OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 2, 10));

        assertTrue(error.getClass().getSimpleName().contains("HttpStatus"), error.getClass().getName());
        assertEquals(1, requests.get(), "非 2xx 不应按状态重试");
    }

    @Test
    public void interruptDuringBackoffShouldStopRetryingAndRestoreFlag() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            exchange.close();
        });
        String url = baseUrl() + "/fail";
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean interruptedFlag = new AtomicBoolean();
        CountDownLatch finished = new CountDownLatch(1);

        Thread worker = new Thread(() -> {
            try {
                OkHttpBuild.toStr(url, client, new Request.Builder().url(url).get(), 3, 1000);
            } catch (Throwable e) {
                error.set(e);
                interruptedFlag.set(Thread.currentThread().isInterrupted());
            } finally {
                finished.countDown();
            }
        }, "retry-interrupt-worker");
        worker.start();

        long deadline = System.currentTimeMillis() + 2000;
        while (requests.get() < 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        worker.interrupt();

        assertTrue(finished.await(2, TimeUnit.SECONDS), "退避中断后应立即停止重试");
        assertTrue(error.get() instanceof NullChainException, String.valueOf(error.get()));
        assertTrue(error.get().getMessage().contains("中断"), error.get().getMessage());
        assertTrue(interruptedFlag.get(), "中断标志应被恢复");
        assertEquals(1, requests.get(), "中断后不应继续尝试");
    }

    @Test
    public void genericRetryShouldKeepCallerSpecifiedCount() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String result = OkHttpBuild.retry("generic", 2, 10, () -> {
            if (calls.incrementAndGet() < 3) {
                throw new IOException("temporary");
            }
            return "done";
        });

        assertEquals("done", result);
        assertEquals(3, calls.get(), "配置 2 次重试应共尝试 3 次");
    }

    @Test
    public void nonRetryableIoFailuresShouldBeClassified() throws Exception {
        Method method = OkHttpBuild.class.getDeclaredMethod("isRetryableIoFailure", IOException.class);
        method.setAccessible(true);

        assertEquals(Boolean.FALSE, method.invoke(null, new SSLHandshakeException("cert")));
        assertEquals(Boolean.FALSE, method.invoke(null, new ProtocolException("bad protocol")));
        assertEquals(Boolean.FALSE, method.invoke(null, new java.io.FileNotFoundException("missing")));
        assertEquals(Boolean.FALSE, method.invoke(null, new IOException("Canceled")));
        assertEquals(Boolean.TRUE, method.invoke(null, new IOException("unexpected end of stream")));
        assertFalse((Boolean) method.invoke(null, new SSLHandshakeException("cert")));
    }

    private void startServer(com.sun.net.httpserver.HttpHandler handler) throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "okhttp-retry-test-server");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(serverExecutor);
        server.createContext("/", handler);
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
