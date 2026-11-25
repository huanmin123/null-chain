package com.gitee.huanminabc.test.nullchain.core;

import com.gitee.huanminabc.jcommon.base.SerializeUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullCollect;
import com.gitee.huanminabc.nullchain.core.NullChain;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B2：异步终结、CompletionStage 观察句柄、异常传播与队列隔离。
 */
public class NullChainCompletionStageTest {

    @Test
    public void syncChainShouldExposeValueThroughCompletionStage() throws Exception {
        NullChain<String> chain = Null.of("a").map(value -> value + "b");

        assertEquals("ab", chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("ab", chain.get());
    }

    @Test
    public void successEmptyShouldCompleteWithNull() throws Exception {
        NullChain<String> chain = Null.of("").map(value -> value + "x");

        assertEquals(null, chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals(null, chain.orElseNull());
    }

    @Test
    public void failureShouldCompleteExceptionallyWithOriginalCause() throws Exception {
        NullChain<String> chain = Null.of("x").async().map(value -> {
            throw new IllegalStateException("boom");
        });

        ExecutionException error = assertThrows(ExecutionException.class,
                () -> chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        NullChainException stageError = (NullChainException) error.getCause();
        assertTrue(stageError.getCause() instanceof IllegalStateException, String.valueOf(stageError.getCause()));
        assertTrue(stageError.getMessage().contains("boom"), stageError.getMessage());

        NullChainException syncError = assertThrows(NullChainException.class, chain::get);
        assertTrue(syncError.getCause() instanceof IllegalStateException, String.valueOf(syncError.getCause()));
    }

    @Test
    public void cancelledObserverShouldNotAffectSharedResult() throws Exception {
        AtomicInteger mapCalls = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        NullChain<String> chain = Null.of("x").async().map(value -> {
            mapCalls.incrementAndGet();
            started.countDown();
            await(release);
            return value + "1";
        });

        CompletionStage<String> cancelled = chain.toCompletionStage();
        assertTrue(started.await(2, TimeUnit.SECONDS), "异步节点未启动");
        assertTrue(cancelled.toCompletableFuture().cancel(true), "观察句柄应可独立取消");

        CompletionStage<String> observer = chain.toCompletionStage();
        release.countDown();

        assertEquals("x1", observer.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals("x1", chain.get());
        assertEquals(1, mapCalls.get(), "共享计算只应执行一次");
    }

    @Test
    public void derivedStageShouldExposeCallbackFailure() throws Exception {
        NullChain<String> chain = Null.of("x").async().map(value -> value);
        CompletionStage<String> valueStage = chain.toCompletionStage();

        CompletionStage<String> callbackStage = valueStage.thenApply(value -> {
            throw new IllegalArgumentException("callback");
        });

        ExecutionException error = assertThrows(ExecutionException.class,
                () -> callbackStage.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertTrue(error.getCause() instanceof IllegalArgumentException, String.valueOf(error.getCause()));
        assertEquals("x", chain.get());
    }

    @Test
    public void pendingAsyncShouldRejectSyncTerminationWithoutExecutingTail() throws Exception {
        AtomicInteger mapCalls = new AtomicInteger();
        NullChain<String> chain = Null.of("x").async().map(value -> {
            mapCalls.incrementAndGet();
            return value + "!";
        });

        NullChainException getError = assertThrows(NullChainException.class, chain::get);
        assertTrue(getError.getMessage().contains("异步"), getError.getMessage());
        assertThrows(NullChainException.class, chain::is);
        assertThrows(NullChainException.class, chain::collect);
        assertEquals(0, mapCalls.get(), "同步终结被拒绝时不应执行尾部节点");

        assertEquals("x!", chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals(1, mapCalls.get());
    }

    @Test
    public void completedAsyncPrefixShouldRunSyncSuffixOnce() throws Exception {
        AtomicInteger suffixCalls = new AtomicInteger();
        NullChain<Integer> asyncChain = Null.of(1).async().map(value -> value + 1);
        assertEquals(2, asyncChain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));

        NullChain<Integer> suffix = asyncChain.map(value -> {
            suffixCalls.incrementAndGet();
            return value + 10;
        });

        assertEquals(12, suffix.get());
        assertEquals(1, suffixCalls.get());
        NullCollect collect = suffix.collect();
        assertEquals(12, collect.get(Integer.class).get());
        assertEquals(1, suffixCalls.get(), "collect 不应重放已完成后缀");

        byte[] snapshot = SerializeUtil.serialize(suffix);
        NullChain<Integer> restored = SerializeUtil.deserialize(snapshot, NullChain.class);
        assertEquals(12, restored.get());
        assertEquals(13, restored.map(value -> value + 1).get());
    }

    @Test
    public void asyncEmptyShouldContinueWithFallbackAndSkipOrdinarySuffix() throws Exception {
        AtomicInteger fallbackCalls = new AtomicInteger();
        NullChain<String> fallbackChain = Null.of("x").async()
                .map(value -> (String) null)
                .or(() -> {
                    fallbackCalls.incrementAndGet();
                    return "fallback";
                })
                .map(value -> value + "-mapped");

        assertEquals("fallback-mapped",
                fallbackChain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals(1, fallbackCalls.get());

        AtomicInteger ordinaryCalls = new AtomicInteger();
        NullChain<String> ordinaryChain = Null.of("x").async()
                .map(value -> (String) null)
                .map(value -> {
                    ordinaryCalls.incrementAndGet();
                    return value + "-skipped";
                });
        assertEquals(null, ordinaryChain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertEquals(0, ordinaryCalls.get(), "空结果后的普通节点不应执行");
    }

    @Test
    public void concurrentSubmissionsShouldExecuteOnceAndNotifyEachObserver() throws Exception {
        AtomicInteger mapCalls = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        NullChain<String> chain = Null.of("x").async().map(value -> {
            mapCalls.incrementAndGet();
            started.countDown();
            await(release);
            return value + "-once";
        });

        int observers = 8;
        ExecutorService executor = Executors.newFixedThreadPool(observers);
        CountDownLatch submit = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < observers; i++) {
                futures.add(executor.submit(() -> {
                    await(submit);
                    return chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS);
                }));
            }
            submit.countDown();
            assertTrue(started.await(2, TimeUnit.SECONDS), "异步节点未启动");
            release.countDown();
            for (Future<String> future : futures) {
                assertEquals("x-once", future.get(2, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, mapCalls.get(), "并发观察应复用同一次计算");
    }

    @Test
    public void syncReadShouldNotWaitForBlockedTerminalCallback() throws Exception {
        CountDownLatch callbackStarted = new CountDownLatch(1);
        CountDownLatch releaseCallback = new CountDownLatch(1);
        NullChain<String> chain = Null.of("x").async().map(value -> value + "!");

        chain.ifPresent(value -> {
            callbackStarted.countDown();
            await(releaseCallback);
        });

        try {
            assertEquals("x!", chain.toCompletionStage().toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertTrue(callbackStarted.await(2, TimeUnit.SECONDS), "终结回调未启动");
            assertEquals("x!", chain.get(), "链值完成后同步读取不应等待其他终结回调");
        } finally {
            releaseCallback.countDown();
        }
    }

    @Test
    public void voidTerminalCallbackFailureShouldNotAffectChainValue() throws Exception {
        CountDownLatch callbackRan = new CountDownLatch(1);
        NullChain<String> chain = Null.of("x").async().map(value -> value + "!");

        chain.ifPresent(value -> {
            callbackRan.countDown();
            throw new IllegalStateException("callback");
        });

        assertTrue(callbackRan.await(2, TimeUnit.SECONDS), "终结回调未执行");
        assertEquals("x!", chain.get());
    }

    @Test
    public void failingExceptionHandlerShouldPreserveBothReasons() {
        NullChain<String> chain = Null.of("x").map(value -> {
            throw new IllegalStateException("boom");
        });

        IllegalArgumentException handlerError = assertThrows(IllegalArgumentException.class,
                () -> chain.capture(error -> {
                    throw new IllegalArgumentException("handler");
                }));

        assertEquals("handler", handlerError.getMessage());
        assertEquals(1, handlerError.getSuppressed().length, "应保留原失败作为 suppressed");
        assertTrue(handlerError.getSuppressed()[0] instanceof NullChainException,
                String.valueOf(handlerError.getSuppressed()[0]));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
