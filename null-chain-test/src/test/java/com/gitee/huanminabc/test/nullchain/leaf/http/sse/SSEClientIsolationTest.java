package com.gitee.huanminabc.test.nullchain.leaf.http.sse;

import com.gitee.huanminabc.nullchain.leaf.http.strategy.response.SSEResponseStrategy;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * B3-6：SSE 派生客户端按原客户端隔离配置，不跨客户端复用单槽缓存。
 */
public class SSEClientIsolationTest {

    @Test
    public void derivedClientsShouldKeepEachOriginalClientConfiguration() throws Exception {
        SSEResponseStrategy strategy = new SSEResponseStrategy();
        Proxy proxyA = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 18081));
        Proxy proxyB = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 18082));
        OkHttpClient clientA = new OkHttpClient.Builder()
                .connectTimeout(1100, TimeUnit.MILLISECONDS)
                .proxy(proxyA)
                .build();
        OkHttpClient clientB = new OkHttpClient.Builder()
                .connectTimeout(2200, TimeUnit.MILLISECONDS)
                .proxy(proxyB)
                .build();

        assertDerived(strategy, clientA, 1100, proxyA);
        assertDerived(strategy, clientB, 2200, proxyB);
        // 顺序再次连接，确认没有复用前一个客户端的配置
        assertDerived(strategy, clientA, 1100, proxyA);
    }

    @Test
    public void concurrentColdStartShouldNotMixClientConfigurations() throws Exception {
        final SSEResponseStrategy strategy = new SSEResponseStrategy();
        Proxy proxyA = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 18083));
        Proxy proxyB = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 18084));
        final OkHttpClient clientA = new OkHttpClient.Builder()
                .connectTimeout(1100, TimeUnit.MILLISECONDS)
                .proxy(proxyA)
                .build();
        final OkHttpClient clientB = new OkHttpClient.Builder()
                .connectTimeout(2200, TimeUnit.MILLISECONDS)
                .proxy(proxyB)
                .build();

        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<OkHttpClient>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final OkHttpClient client = i % 2 == 0 ? clientA : clientB;
                futures.add(executor.submit(new Callable<OkHttpClient>() {
                    @Override
                    public OkHttpClient call() throws Exception {
                        return derive(strategy, client);
                    }
                }));
            }
            for (int i = 0; i < futures.size(); i++) {
                OkHttpClient derived = futures.get(i).get(5, TimeUnit.SECONDS);
                OkHttpClient original = i % 2 == 0 ? clientA : clientB;
                Proxy expectedProxy = i % 2 == 0 ? proxyA : proxyB;
                assertEquals(original.connectTimeoutMillis(), derived.connectTimeoutMillis());
                assertEquals(0, derived.readTimeoutMillis());
                assertSame(expectedProxy, derived.proxy());
                assertSame(original.connectionPool(), derived.connectionPool());
            }
        } finally {
            executor.shutdownNow();
        }

        assertDerived(strategy, clientA, 1100, proxyA);
        assertDerived(strategy, clientB, 2200, proxyB);
    }

    @Test
    public void zeroReadTimeoutClientShouldBeReusedDirectly() throws Exception {
        SSEResponseStrategy strategy = new SSEResponseStrategy();
        OkHttpClient original = new OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.SECONDS)
                .build();

        assertSame(original, derive(strategy, original));
    }

    private static void assertDerived(SSEResponseStrategy strategy, OkHttpClient original,
                                      int connectTimeoutMillis, Proxy proxy) throws Exception {
        OkHttpClient derived = derive(strategy, original);
        assertEquals(connectTimeoutMillis, derived.connectTimeoutMillis());
        assertEquals(0, derived.readTimeoutMillis());
        assertSame(proxy, derived.proxy());
        assertSame(original.connectionPool(), derived.connectionPool());
    }

    private static OkHttpClient derive(SSEResponseStrategy strategy, OkHttpClient original) throws Exception {
        Method method = SSEResponseStrategy.class.getDeclaredMethod("getOrCreateSseClient", OkHttpClient.class);
        method.setAccessible(true);
        return (OkHttpClient) method.invoke(strategy, original);
    }
}
