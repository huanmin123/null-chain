package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.jcommon.multithreading.executor.ExecutorProviders;
import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullGroupTask;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.leaf.http.sse.SSEController;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.response.SSEResponseStrategy;
import com.gitee.huanminabc.nullchain.task.NullTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 仅在 {@code -Pjdk21-virtual} 且运行 JDK 21+ 时执行；验证任务组真正落到虚拟线程。
 */
public class VirtualThreadTaskGroupIntegrationTest {
    private final String poolName = "null-chain-virtual-test-" + System.nanoTime();

    @AfterEach
    public void tearDown() {
        ThreadFactoryUtil.removeExecutor(poolName);
    }

    @Test
    public void taskGroupUsesVirtualThreadsWhenProviderIsPresent() throws Exception {
        Assumptions.assumeTrue(ExecutorProviders.isVirtualThreadProviderActive(),
                "未启用 jcommon-jdk21 provider");

        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(VirtualThreadProbeTask.class.getName()));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) Null.of("v").task(group, poolName).get();

        assertEquals(Boolean.TRUE, result.get(VirtualThreadProbeTask.class.getName()));
    }

    @Test
    public void sseSharedExecutorsUseVirtualThreadsWhenProviderIsPresent() throws Exception {
        Assumptions.assumeTrue(ExecutorProviders.isVirtualThreadProviderActive(),
                "未启用 jcommon-jdk21 provider");

        assertTrue(isVirtualExecutor(SSEController.getSharedExecutor()), "SSE reconnect executor");

        Field field = SSEResponseStrategy.class.getDeclaredField("SHARED_EXECUTOR");
        field.setAccessible(true);
        assertTrue(isVirtualExecutor((ExecutorService) field.get(null)), "SSE request executor");
    }

    private static boolean isVirtualExecutor(ExecutorService executor) throws Exception {
        Future<Boolean> future = executor.submit(() ->
                (Boolean) Thread.class.getMethod("isVirtual").invoke(Thread.currentThread()));
        return future.get();
    }

    public static class VirtualThreadProbeTask implements NullTask<Object, Boolean> {
        @Override
        public Boolean run(Object preValue, NullChain<?>[] params, Map<String, Object> context) throws Exception {
            return (Boolean) Thread.class.getMethod("isVirtual").invoke(Thread.currentThread());
        }
    }
}
