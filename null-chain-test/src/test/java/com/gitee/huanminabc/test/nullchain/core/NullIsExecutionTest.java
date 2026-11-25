package com.gitee.huanminabc.test.nullchain.core;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B4-4：Null.is 对链会执行任务，异步未就绪时立即拒绝。
 */
public class NullIsExecutionTest {

    @Test
    public void nullIsShouldExecuteChainOnceAndReuseTerminalState() {
        CountingTask.reset();
        NullChain<String> chain = Null.of("x").task(CountingTask.class);

        assertFalse(Null.is(chain), "任务返回非空结果");
        assertEquals(1, CountingTask.RUN_COUNT.get(), "Null.is 应执行一次任务");

        assertFalse(Null.is(chain));
        assertEquals(1, CountingTask.RUN_COUNT.get(), "已完成链应返回缓存终态");
    }

    @Test
    public void nullIsShouldRejectPendingAsyncWithoutRunningSuffix() {
        CountingTask.reset();
        NullChain<String> chain = Null.of("x").task(CountingTask.class).async();

        NullChainException error = assertThrows(NullChainException.class, () -> Null.is(chain));
        assertTrue(error.getMessage().contains("异步"), error.getMessage());
        assertEquals(0, CountingTask.RUN_COUNT.get(), "未就绪异步链不应执行任务");
    }

    @Test
    public void nullIsShouldReadCompletedAsyncTerminalState() throws Exception {
        CountingTask.reset();
        NullChain<String> chain = Null.of("x").async().task(CountingTask.class);

        CompletableFuture<String> completed = chain.toCompletionStage().toCompletableFuture();
        assertEquals("ok", completed.get(2, TimeUnit.SECONDS));

        assertFalse(Null.is(chain), "异步完成后应读取真实终态");
        assertEquals(1, CountingTask.RUN_COUNT.get());
    }

    public static class CountingTask implements NullTask<String, String> {
        private static final AtomicInteger RUN_COUNT = new AtomicInteger();

        static void reset() {
            RUN_COUNT.set(0);
        }

        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            RUN_COUNT.incrementAndGet();
            return "ok";
        }
    }
}
