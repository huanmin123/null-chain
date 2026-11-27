package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.jcommon.multithreading.executor.ExecutorProviders;
import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullGroupNfTask;
import com.gitee.huanminabc.nullchain.common.NullGroupTask;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B2-5/B2-6：任务组同池调度、失败、中断与结果稳定性。
 */
public class NullTaskGroupExecutionTest {

    private static final AtomicInteger ECHO_CALLS = new AtomicInteger();
    private static final AtomicInteger SECOND_CALLS = new AtomicInteger();
    // 每个用例重建闭锁，避免上一用例的 tearDown 提前释放本次阻塞任务
    private static volatile CountDownLatch BLOCK_STARTED = new CountDownLatch(1);
    private static volatile CountDownLatch BLOCK_RELEASE = new CountDownLatch(1);

    private String poolName;

    @BeforeEach
    public void setUp() {
        ECHO_CALLS.set(0);
        SECOND_CALLS.set(0);
        BLOCK_STARTED = new CountDownLatch(1);
        BLOCK_RELEASE = new CountDownLatch(1);
        poolName = "null-chain-group-test-" + System.nanoTime();
    }

    @AfterEach
    public void tearDown() {
        BLOCK_RELEASE.countDown();
        ThreadFactoryUtil.removeExecutor(poolName);
    }

    @Test
    public void javaGroupShouldMergeAllSuccessfulResultsInInputOrder() {
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(EchoTask.class.getName(), "a"),
                NullGroupTask.task(SecondEchoTask.class.getName(), "b"));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) Null.of("v").task(group).get();

        assertEquals(2, result.size());
        assertEquals("v:a", result.get(EchoTask.class.getName()));
        assertEquals("v:b", result.get(SecondEchoTask.class.getName()));
        assertEquals(1, ECHO_CALLS.get());
        assertEquals(1, SECOND_CALLS.get());
    }

    @Test
    public void javaGroupShouldDeliverEmptyMapWhenAllChildrenAreEmpty() {
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(EmptyTask.class.getName()));

        NullChain<Map<String, Object>> chain = Null.of("v").task(group);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) chain.get();

        assertNotNull(result);
        assertTrue(result.isEmpty());
        assertFalse(Null.of("v").task(group).is(), "有效空 Map 不应被视为空链");
    }

    @Test
    public void javaGroupShouldFailWithoutPartialMapAndKeepFirstCause() {
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(EchoTask.class.getName(), "ok"),
                NullGroupTask.task(FailingTask.class.getName(), "bad"));

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").task(group).get());

        assertTrue(error.getMessage().contains(FailingTask.class.getName()), error.getMessage());
        assertTrue(error.getCause() instanceof IllegalStateException, String.valueOf(error.getCause()));
        assertEquals(1, ECHO_CALLS.get(), "成功子项仍应执行并结束");
    }

    @Test
    public void javaGroupShouldPreserveAllFailuresInInputOrder() {
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(FailingTask.class.getName(), "first"),
                NullGroupTask.task(SecondFailingTask.class.getName(), "second"));

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").task(group).get());

        assertTrue(error.getMessage().contains(FailingTask.class.getName()), error.getMessage());
        assertEquals(1, error.getSuppressed().length);
        assertTrue(error.getSuppressed()[0].getMessage().contains(SecondFailingTask.class.getName()),
                error.getSuppressed()[0].getMessage());
        assertTrue(error.getCause() instanceof IllegalStateException, String.valueOf(error.getCause()));
    }

    @Test
    public void javaGroupShouldRejectDuplicateTaskNamesBeforeExecuting() {
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(EchoTask.class.getName(), "a"),
                NullGroupTask.task(EchoTask.class.getName(), "b"));

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").task(group).get());

        assertTrue(error.getMessage().contains("重复"), error.getMessage());
        assertEquals(0, ECHO_CALLS.get(), "重复键应在提交前拒绝");
    }

    @Test
    public void javaGroupShouldFinishAcceptedItemsWhenLookupFailsMidway() {
        NullGroupTask.NullTaskInfo unknown = new NullGroupTask.NullTaskInfo();
        unknown.setTaskClassName("not.exists.MidwayTask");
        NullGroupTask group = new NullGroupTask(
                NullGroupTask.task(EchoTask.class.getName(), "a"),
                unknown,
                NullGroupTask.task(SecondEchoTask.class.getName(), "b"));

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").task(group, poolName).get());

        assertTrue(error.getMessage().contains("not.exists.MidwayTask"), error.getMessage());
        assertEquals(1, ECHO_CALLS.get(), "已提交子项应收尾");
        assertEquals(0, SECOND_CALLS.get(), "查找失败后的子项不应提交");
    }

    @Test
    public void javaGroupShouldRecreatePoolAfterCallerClosesIt() {
        Assumptions.assumeFalse(ExecutorProviders.isVirtualThreadProviderActive(),
                "平台线程池重建语义在虚拟线程 provider 下不适用");
        ThreadPoolExecutor executor = ThreadFactoryUtil.addExecutor(poolName, 1, 1, 8);
        executor.shutdown();

        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(EchoTask.class.getName(), "a"),
                NullGroupTask.task(SecondEchoTask.class.getName(), "b"));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) Null.of("v").task(group, poolName).get();

        assertEquals("v:a", result.get(EchoTask.class.getName()));
        assertEquals("v:b", result.get(SecondEchoTask.class.getName()));
        assertEquals(1, ECHO_CALLS.get());
        assertEquals(1, SECOND_CALLS.get());
    }

    @Test
    public void javaGroupShouldNotBlockSingleThreadPoolWithItself() throws Exception {
        Assumptions.assumeFalse(ExecutorProviders.isVirtualThreadProviderActive(),
                "单线程池自阻塞语义在虚拟线程 provider 下不适用");
        ThreadFactoryUtil.addExecutor(poolName, 1, 1, 8);
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(ThreadNameTask.class.getName(), "a"),
                NullGroupTask.task(SecondThreadNameTask.class.getName(), "b"));

        CountDownLatch callback = new CountDownLatch(1);
        AtomicReference<Map<String, Object>> observed = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Null.of("v").async(poolName).task(group, poolName).ifPresent(value -> {
            observed.set(value);
            callback.countDown();
        });

        assertTrue(callback.await(5, TimeUnit.SECONDS), "同池任务组未在有界时间内完成");
        assertNotNull(observed.get());
        assertEquals(2, observed.get().size());
    }

    @Test
    public void javaGroupShouldRunChildrenOnSpecifiedDifferentPool() throws Exception {
        Assumptions.assumeFalse(ExecutorProviders.isVirtualThreadProviderActive(),
                "指定平台线程池语义在虚拟线程 provider 下不适用");
        String chainPool = poolName + "-chain";
        String groupPool = poolName + "-group";
        try {
            ThreadFactoryUtil.addExecutor(chainPool, 1, 1, 8);
            ThreadFactoryUtil.addExecutor(groupPool, 1, 1, 8);
            NullGroupTask group = NullGroupTask.buildGroup(
                    NullGroupTask.task(ThreadNameTask.class.getName(), "a"),
                    NullGroupTask.task(SecondThreadNameTask.class.getName(), "b"));

            CountDownLatch callback = new CountDownLatch(1);
            AtomicReference<Map<String, Object>> observed = new AtomicReference<>();
            Null.of("v").async(chainPool).task(group, groupPool).ifPresent(value -> {
                observed.set(value);
                callback.countDown();
            });

            assertTrue(callback.await(5, TimeUnit.SECONDS), "异池任务组未在有界时间内完成");
            assertTrue(String.valueOf(observed.get().get(ThreadNameTask.class.getName())).startsWith(groupPool + "-"),
                    String.valueOf(observed.get().get(ThreadNameTask.class.getName())));
            assertTrue(String.valueOf(observed.get().get(SecondThreadNameTask.class.getName())).startsWith(groupPool + "-"),
                    String.valueOf(observed.get().get(SecondThreadNameTask.class.getName())));
        } finally {
            ThreadFactoryUtil.removeExecutor(chainPool);
            ThreadFactoryUtil.removeExecutor(groupPool);
        }
    }

    @Test
    public void javaGroupWaitShouldRestoreInterruptAndCancelChildren() throws Exception {
        Assumptions.assumeFalse(ExecutorProviders.isVirtualThreadProviderActive(),
                "平台线程池中断/取消语义在虚拟线程 provider 下不适用");
        ThreadFactoryUtil.addExecutor(poolName, 2, 2, 8);
        NullGroupTask group = NullGroupTask.buildGroup(
                NullGroupTask.task(BlockingTask.class.getName()));

        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean interruptedFlag = new AtomicBoolean();
        Thread worker = new Thread(() -> {
            try {
                Null.of("v").task(group, poolName).get();
            } catch (Throwable e) {
                error.set(e);
                interruptedFlag.set(Thread.currentThread().isInterrupted());
            }
        }, "group-wait-worker");
        worker.start();

        assertTrue(BLOCK_STARTED.await(2, TimeUnit.SECONDS), "阻塞任务未启动");
        worker.interrupt();
        worker.join(3000);

        assertFalse(worker.isAlive(), "等待线程应立即结束");
        assertTrue(error.get() instanceof NullChainException, String.valueOf(error.get()));
        assertTrue(error.get().getCause() instanceof InterruptedException,
                String.valueOf(error.get().getCause()));
        assertTrue(interruptedFlag.get(), "中断标志应被恢复");
    }

    @Test
    public void nfGroupShouldMergeAllSuccessfulResults() {
        NullGroupNfTask.NullTaskInfo first = NullGroupNfTask.task("export $preValue + \"_1\"");
        NullGroupNfTask.NullTaskInfo second = NullGroupNfTask.task("export $preValue + \"_2\"");
        NullGroupNfTask group = NullGroupNfTask.buildGroup(first, second);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) Null.of("v").nfTasks(group, "default").get();

        assertEquals(2, result.size());
        assertEquals("v_1", result.get(first.getKey()));
        assertEquals("v_2", result.get(second.getKey()));
    }

    @Test
    public void nfGroupShouldFailWithoutPartialMap() {
        NullGroupNfTask.NullTaskInfo ok = NullGroupNfTask.task("export $preValue + \"_1\"");
        NullGroupNfTask.NullTaskInfo bad = NullGroupNfTask.task("export undefinedVariable");
        NullGroupNfTask group = NullGroupNfTask.buildGroup(ok, bad);

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").nfTasks(group, "default").get());

        assertTrue(error.getMessage().contains(bad.getKey()), error.getMessage());
        assertTrue(error.getMessage().contains("nfTasks?"), error.getMessage());
    }

    @Test
    public void nfGroupShouldRejectDuplicateKeysBeforeSubmitting() {
        NullGroupNfTask.NullTaskInfo info = NullGroupNfTask.task("export $preValue + \"_1\"");
        NullGroupNfTask group = new NullGroupNfTask(info, info);

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").nfTasks(group, "default").get());

        assertTrue(error.getMessage().contains("重复"), error.getMessage());
    }

    @Test
    public void nfGroupShouldRejectNullKey() {
        NullGroupNfTask.NullTaskInfo info = NullGroupNfTask.task("export $preValue + \"_1\"");
        info.setKey(null);
        NullGroupNfTask group = new NullGroupNfTask(info);

        NullChainException error = assertThrows(NullChainException.class,
                () -> Null.of("v").nfTasks(group, "default").get());

        assertTrue(error.getMessage().contains("任务键"), error.getMessage());
    }

    @Test
    public void nfGroupShouldNotBlockSingleThreadPoolWithItself() throws Exception {
        Assumptions.assumeFalse(ExecutorProviders.isVirtualThreadProviderActive(),
                "单线程池自阻塞语义在虚拟线程 provider 下不适用");
        ThreadFactoryUtil.addExecutor(poolName, 1, 1, 8);
        NullGroupNfTask group = NullGroupNfTask.buildGroup(
                NullGroupNfTask.task("export $preValue + \"_1\""),
                NullGroupNfTask.task("export $preValue + \"_2\""));

        CountDownLatch callback = new CountDownLatch(1);
        AtomicReference<Map<String, Object>> observed = new AtomicReference<>();
        Null.of("v").async(poolName).nfTasks(group, poolName).ifPresent(value -> {
            observed.set(value);
            callback.countDown();
        });

        assertTrue(callback.await(5, TimeUnit.SECONDS), "NF 同池任务组未在有界时间内完成");
        assertNotNull(observed.get());
        assertEquals(2, observed.get().size());
    }

    // ========== 测试任务 ==========

    public static class EchoTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            ECHO_CALLS.incrementAndGet();
            return preValue + ":" + params[0].get();
        }
    }

    public static class SecondEchoTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            SECOND_CALLS.incrementAndGet();
            return preValue + ":" + params[0].get();
        }
    }

    public static class FailingTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            throw new IllegalStateException("boom-" + params[0].get());
        }
    }

    public static class SecondFailingTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            throw new IllegalArgumentException("second-" + params[0].get());
        }
    }

    public static class EmptyTask implements NullTask<Object, Object> {
        @Override
        public Object run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            return null;
        }
    }

    public static class BlockingTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            BLOCK_STARTED.countDown();
            try {
                BLOCK_RELEASE.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("blocking interrupted", e);
            }
            return "done";
        }
    }

    public static class ThreadNameTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            return Thread.currentThread().getName();
        }
    }

    public static class SecondThreadNameTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            return Thread.currentThread().getName();
        }
    }
}
