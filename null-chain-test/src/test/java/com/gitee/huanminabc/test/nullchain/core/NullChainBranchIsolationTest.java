package com.gitee.huanminabc.test.nullchain.core;

import com.gitee.huanminabc.jcommon.base.SerializeUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.core.NullChain;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 普通链分支隔离、执行状态和异步终结边界测试。
 */
public class NullChainBranchIsolationTest {

    @Test
    public void sharedPrefixShouldExecuteOnceAndBranchesShouldBeIndependent() {
        AtomicInteger prefixCalls = new AtomicInteger();
        NullChain<String> base = Null.of("x").map(value -> {
            prefixCalls.incrementAndGet();
            return value + "1";
        });

        NullChain<String> left = base.map(value -> value + "L");
        NullChain<String> right = base.map(value -> value + "R");

        assertEquals("x1L", left.get());
        assertEquals("x1R", right.get());
        assertEquals(1, prefixCalls.get());
        assertEquals("x1", base.get());
        assertEquals(1, prefixCalls.get());
    }

    @Test
    public void completedChainShouldReuseResultWhenAppendingBranch() {
        AtomicInteger calls = new AtomicInteger();
        NullChain<String> base = Null.of("x").map(value -> {
            calls.incrementAndGet();
            return value + "1";
        });

        assertEquals("x1", base.get());
        NullChain<String> branch = base.map(value -> value + "2");

        assertEquals("x12", branch.get());
        assertEquals("x1", base.get());
        assertEquals(1, calls.get());
    }

    @Test
    public void ignoredIntermediateReturnShouldKeepOriginalDefinition() {
        NullChain<String> base = Null.of("x");
        base.map(value -> value + "A");

        assertEquals("x", base.get());
    }

    @Test
    public void emptyResultShouldBeCachedAndFallbackNodeShouldContinue() {
        AtomicInteger calls = new AtomicInteger();
        NullChain<String> chain = Null.of("x").map(value -> {
            calls.incrementAndGet();
            return (String) null;
        });

        assertNull(chain.orElseNull());
        assertEquals("fallback", chain.orElse("fallback"));
        assertEquals(1, calls.get());
    }

    @Test
    public void failureShouldBeCachedWithCauseAndTailShouldNotRerun() {
        AtomicInteger calls = new AtomicInteger();
        IllegalStateException boom = new IllegalStateException("boom");
        NullChain<String> chain = Null.of("x").map(value -> {
            calls.incrementAndGet();
            throw boom;
        });

        RuntimeException first = assertThrows(RuntimeException.class, chain::get);
        RuntimeException second = assertThrows(RuntimeException.class, chain::get);

        assertSame(first, second);
        assertSame(boom, first.getCause());
        assertEquals(1, calls.get());
    }

    @Test
    public void emptyChainShouldNotInvokeMapperAndShouldSupportFallback() {
        AtomicInteger calls = new AtomicInteger();

        assertNull(Null.empty().map(value -> {
            calls.incrementAndGet();
            return "called";
        }).orElseNull());
        assertEquals(0, calls.get());

        // 裸空链终结不抛 NPE，也不调用非空回调。
        Null.<String>empty().ifPresent(value -> fail("empty 链不应调用非空回调"));
        assertEquals("fallback", Null.<String>empty().or("fallback").get());
    }

    @Test
    public void syncTerminalShouldRejectPendingAsyncWithoutConsumingTail() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger tailCalls = new AtomicInteger();

        NullChain<String> chain = Null.of("x")
                .async()
                .then(() -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                })
                .map(value -> {
                    tailCalls.incrementAndGet();
                    return value;
                });

        chain.ifPresent(value -> {
        });
        assertTrue(started.await(2, TimeUnit.SECONDS), "异步节点未启动");

        NullChainException rejected = assertThrows(NullChainException.class, chain::get);
        assertTrue(rejected.getMessage().contains("异步"), rejected.getMessage());
        assertEquals(0, tailCalls.get(), "同步终结被拒绝时不应消费异步后缀");

        release.countDown();
        Thread.sleep(200);
        assertEquals(1, tailCalls.get());
        assertEquals("x", chain.get());
    }

    @Test
    public void emptyPrefixShouldSkipOrdinaryBranchAndAllowFallbackBranch() {
        AtomicInteger calls = new AtomicInteger();
        NullChain<String> empty = Null.of("x").map(value -> (String) null);

        NullChain<String> ordinary = empty.map(value -> {
            calls.incrementAndGet();
            return value + "!";
        });

        assertNull(ordinary.orElseNull());
        assertEquals(0, calls.get());
        assertEquals("fallback", empty.or("fallback").get());
    }

    @Test
    public void failureShouldSkipAppendedBranchAndPreserveCachedFailure() {
        AtomicInteger calls = new AtomicInteger();
        NullChain<String> failed = Null.of("x").map(value -> {
            throw new IllegalStateException("boom");
        });
        RuntimeException first = assertThrows(RuntimeException.class, failed::get);

        NullChain<String> appended = failed.map(value -> {
            calls.incrementAndGet();
            return value + "!";
        });
        RuntimeException second = assertThrows(RuntimeException.class, appended::get);

        assertSame(first, second);
        assertEquals(0, calls.get());
    }

    @Test
    public void concurrentBranchesShouldSharePrefixAndIsolateResults() throws Exception {
        AtomicInteger prefixCalls = new AtomicInteger();
        NullChain<String> base = Null.of("x").map(value -> {
            prefixCalls.incrementAndGet();
            return value + "1";
        });

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return base.map(value -> value + "-" + index).get();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Set<String> results = new HashSet<>();
            for (Future<String> future : futures) {
                results.add(future.get(5, TimeUnit.SECONDS));
            }
            assertEquals(threads, results.size());
            assertEquals(1, prefixCalls.get());
            assertEquals("x1", base.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void concurrentTerminalOnSameChainShouldReturnStableResult() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        NullChain<String> chain = Null.of("x").map(value -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return value + "1";
        });

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return chain.get();
                }));
            }
            start.countDown();

            for (Future<String> future : futures) {
                assertEquals("x1", future.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, calls.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void restoredSnapshotShouldSupportAppendingMapDirectly() {
        NullChain<String> restored = SerializeUtil.deserialize(
                SerializeUtil.serialize(Null.of("ab")), NullChain.class);

        assertEquals("abc", restored.map(value -> value + "c").get());
    }
}
