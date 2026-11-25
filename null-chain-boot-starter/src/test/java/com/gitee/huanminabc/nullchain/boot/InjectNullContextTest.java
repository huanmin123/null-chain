package com.gitee.huanminabc.nullchain.boot;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.registry.NullBeanRegistry;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.task.NullTaskFactory;
import com.gitee.huanminabc.nullchain.tool.NullTool;
import com.gitee.huanminabc.nullchain.tool.NullToolFactory;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B5-3：Spring 注册生命周期、上下文归属与代理。
 *
 * <p>静态注册表跨用例保留，因此每个用例使用独立命名的 Bean 类，并在 finally 中关闭上下文。</p>
 */
public class InjectNullContextTest {

    // ========== a. 批次失败原子性与重试 ==========

    @Test
    public void failedBatchLeavesNoEntriesAndRetrySucceeds() {
        AnnotationConfigApplicationContext failed = newContext(AtomicityConfig.class);
        try {
            NullChainException error = assertRefreshFails(failed);
            assertTrue(error.getMessage().contains("NULL注解只能用于NULLTool和NULLTask"), error.getMessage());
            assertNull(NullToolFactory.getTool(AtomicityValidTool.class));
            assertNull(NullTaskFactory.getTask(AtomicityValidTask.class.getName()));
        } finally {
            failed.close();
        }

        AnnotationConfigApplicationContext retry = newContext(AtomicityValidOnlyConfig.class);
        try {
            retry.refresh();
            assertNotNull(NullToolFactory.getTool(AtomicityValidTool.class));
            assertNotNull(NullTaskFactory.getTask(AtomicityValidTask.class.getName()));
        } finally {
            retry.close();
        }
        assertNull(NullToolFactory.getTool(AtomicityValidTool.class));
        assertNull(NullTaskFactory.getTask(AtomicityValidTask.class.getName()));
    }

    @Test
    public void publishConflictLeavesBatchAtomic() {
        AtomicPublishConflictTask manualTask = new AtomicPublishConflictTask();
        NullTaskFactory.__registerTask__(manualTask);

        AnnotationConfigApplicationContext context = newContext(AtomicPublishConflictConfig.class);
        try {
            NullChainException error = assertRefreshFails(context);
            assertTrue(error.getMessage().contains("占用"), error.getMessage());
            assertNull(NullToolFactory.getTool(AtomicPublishValidTool.class),
                    "冲突批次不能留下已检查通过的条目");
            assertSame(manualTask, NullTaskFactory.getTask(AtomicPublishConflictTask.class.getName()));
        } finally {
            context.close();
        }
        assertSame(manualTask, NullTaskFactory.getTask(AtomicPublishConflictTask.class.getName()));
    }

    // ========== b. 关闭 A 后重建 B ==========

    @Test
    public void contextCloseRemovesOwnEntriesAndRebuildWorks() {
        AnnotationConfigApplicationContext contextA = newContext(ContextAToolConfig.class);
        try {
            contextA.refresh();
            Object beanA = contextA.getBean(ContextATool.class);
            assertSame(beanA, NullToolFactory.getTool(ContextATool.class));
        } finally {
            contextA.close();
        }
        assertNull(NullToolFactory.getTool(ContextATool.class));

        AnnotationConfigApplicationContext contextB = newContext(ContextBToolConfig.class);
        try {
            contextB.refresh();
            Object beanB = contextB.getBean(ContextBTool.class);
            assertSame(beanB, NullToolFactory.getTool(ContextBTool.class));
        } finally {
            contextB.close();
        }
        assertNull(NullToolFactory.getTool(ContextBTool.class));
    }

    // ========== c. 父子上下文 ==========

    @Test
    public void parentAndChildContextsManageOwnEntriesOnly() {
        AnnotationConfigApplicationContext parent = newContext(ParentToolConfig.class);
        AnnotationConfigApplicationContext child = new AnnotationConfigApplicationContext();
        try {
            parent.refresh();
            Object parentBean = parent.getBean(ParentOwnedTool.class);
            assertSame(parentBean, NullToolFactory.getTool(ParentOwnedTool.class));

            child.setParent(parent);
            child.register(NullSpringConfig.class, ChildToolConfig.class);
            child.refresh();

            Object childBean = child.getBean(ChildOwnedTool.class);
            assertSame(childBean, NullToolFactory.getTool(ChildOwnedTool.class));
            assertSame(parentBean, NullToolFactory.getTool(ParentOwnedTool.class));

            child.close();
            assertNull(NullToolFactory.getTool(ChildOwnedTool.class), "关闭子上下文只清理子条目");
            assertSame(parentBean, NullToolFactory.getTool(ParentOwnedTool.class),
                    "父监听器不应把子上下文事件注册成父条目");
        } finally {
            if (child.isActive()) {
                child.close();
            }
            parent.close();
        }
        assertNull(NullToolFactory.getTool(ParentOwnedTool.class));
    }

    // ========== d. 并发刷新 ==========

    @Test
    public void concurrentRefreshWithDifferentKeysBothSucceed() throws Exception {
        AnnotationConfigApplicationContext contextA = newContext(ConcurrentAToolConfig.class);
        AnnotationConfigApplicationContext contextB = newContext(ConcurrentBToolConfig.class);
        try {
            List<Throwable> failures = refreshConcurrently(contextA, contextB);
            assertNull(failures.get(0));
            assertNull(failures.get(1));
            assertNotNull(NullToolFactory.getTool(ConcurrentATool.class));
            assertNotNull(NullToolFactory.getTool(ConcurrentBTool.class));
        } finally {
            contextA.close();
            contextB.close();
        }
    }

    @Test
    public void concurrentRefreshWithSameKeyOnlyOneOwnerWins() throws Exception {
        AnnotationConfigApplicationContext contextA = newContext(SharedKeyToolConfigA.class);
        AnnotationConfigApplicationContext contextB = newContext(SharedKeyToolConfigB.class);
        try {
            List<Throwable> failures = refreshConcurrently(contextA, contextB);
            int successCount = 0;
            int failureCount = 0;
            for (Throwable failure : failures) {
                if (failure == null) {
                    successCount++;
                } else {
                    failureCount++;
                    assertNotNull(findCause(failure, NullChainException.class), String.valueOf(failure));
                }
            }
            assertEquals(1, successCount, "同键并发刷新只能有一个上下文发布成功");
            assertEquals(1, failureCount);

            Object registered = NullToolFactory.getTool(SharedKeyTool.class);
            assertNotNull(registered);
            boolean ownerIsA = registered == contextA.getBean("sharedKeyToolA");
            boolean ownerIsB = registered == contextB.getBean("sharedKeyToolB");
            assertTrue(ownerIsA ^ ownerIsB, "注册实例必须来自成功发布的上下文");

            AnnotationConfigApplicationContext failedContext = ownerIsA ? contextB : contextA;
            AnnotationConfigApplicationContext ownerContext = ownerIsA ? contextA : contextB;
            failedContext.close();
            assertSame(registered, NullToolFactory.getTool(SharedKeyTool.class), "失败上下文关闭不应改变 owner");
            ownerContext.close();
            assertNull(NullToolFactory.getTool(SharedKeyTool.class));
        } finally {
            if (contextA.isActive()) {
                contextA.close();
            }
            if (contextB.isActive()) {
                contextB.close();
            }
        }
    }

    // ========== e. 同一批次重复声明类型 ==========

    @Test
    public void sameDeclaredTypeTwiceFailsWholeBatch() {
        AnnotationConfigApplicationContext context = newContext(DuplicateDeclaredTypeConfig.class);
        try {
            NullChainException error = assertRefreshFails(context);
            assertTrue(error.getMessage().contains("同一个声明类型"), error.getMessage());
            assertNull(NullToolFactory.getTool(DuplicateDeclaredTool.class));
        } finally {
            context.close();
        }
    }

    // ========== f. 跨来源同键冲突 ==========

    @Test
    public void manualRegistrationFirstBlocksSpringAndKeepsOwner() {
        ManualFirstTask manualTask = new ManualFirstTask();
        NullTaskFactory.__registerTask__(manualTask);
        assertSame(manualTask, NullTaskFactory.getTask(ManualFirstTask.class.getName()));

        AnnotationConfigApplicationContext context = newContext(ManualFirstTaskConfig.class);
        try {
            NullChainException error = assertRefreshFails(context);
            assertTrue(error.getMessage().contains("占用") || error.getMessage().contains("已经存在"),
                    error.getMessage());
            assertSame(manualTask, NullTaskFactory.getTask(ManualFirstTask.class.getName()));
        } finally {
            context.close();
        }
        assertSame(manualTask, NullTaskFactory.getTask(ManualFirstTask.class.getName()),
                "手动注册条目不应因上下文关闭被移除");
    }

    @Test
    public void springRegistrationFirstBlocksManualAndKeepsOwner() {
        AnnotationConfigApplicationContext context = newContext(SpringFirstTaskConfig.class);
        try {
            context.refresh();
            Object springTask = context.getBean(SpringFirstTask.class);
            assertSame(springTask, NullTaskFactory.getTask(SpringFirstTask.class.getName()));

            NullChainException error = assertThrows(NullChainException.class,
                    () -> NullTaskFactory.__registerTask__(new SpringFirstTask()));
            assertTrue(error.getMessage().contains("已经存在任务"), error.getMessage());
            assertSame(springTask, NullTaskFactory.getTask(SpringFirstTask.class.getName()),
                    "冲突失败后原 owner 必须保留");
        } finally {
            context.close();
        }
        assertNull(NullTaskFactory.getTask(SpringFirstTask.class.getName()),
                "条目仍归 Spring 上下文所有，关闭后应被移除");
    }

    @Test
    public void dynamicRegistrationFirstBlocksSpringAndKeepsDynamic() {
        DynamicFirstTask dynamicTask = new DynamicFirstTask();
        NullBeanRegistry.getInstance().putDynamicTask(DynamicFirstTask.class.getName(), dynamicTask);

        AnnotationConfigApplicationContext context = newContext(DynamicFirstTaskConfig.class);
        try {
            NullChainException error = assertRefreshFails(context);
            assertTrue(error.getMessage().contains("占用"), error.getMessage());
            assertSame(dynamicTask, NullTaskFactory.getTask(DynamicFirstTask.class.getName()),
                    "Spring 发布冲突后动态条目必须保留");
        } finally {
            context.close();
        }
        assertSame(dynamicTask, NullTaskFactory.getTask(DynamicFirstTask.class.getName()),
                "Spring 上下文关闭不能移除动态任务");
    }

    @Test
    public void springRegistrationFirstBlocksDynamicAndKeepsOwner() {
        AnnotationConfigApplicationContext context = newContext(SpringOwnedDynamicTaskConfig.class);
        try {
            context.refresh();
            Object springTask = context.getBean(SpringOwnedDynamicTask.class);
            assertSame(springTask, NullTaskFactory.getTask(SpringOwnedDynamicTask.class.getName()));

            NullChainException error = assertThrows(NullChainException.class,
                    () -> NullBeanRegistry.getInstance().putDynamicTask(
                            SpringOwnedDynamicTask.class.getName(), new SpringOwnedDynamicTask()));
            assertTrue(error.getMessage().contains("Spring"), error.getMessage());
            assertSame(springTask, NullTaskFactory.getTask(SpringOwnedDynamicTask.class.getName()),
                    "动态注册冲突后 Spring 条目必须保留");
        } finally {
            context.close();
        }
        assertNull(NullTaskFactory.getTask(SpringOwnedDynamicTask.class.getName()));
    }

    @Test
    public void sameKeyCanBeRegisteredAfterPreviousContextCloses() {
        AnnotationConfigApplicationContext first = newContext(SameKeyRebuildTaskConfig.class);
        Object firstBean;
        try {
            first.refresh();
            firstBean = first.getBean(SameKeyRebuildTask.class);
            assertSame(firstBean, NullTaskFactory.getTask(SameKeyRebuildTask.class.getName()));
        } finally {
            first.close();
        }
        assertNull(NullTaskFactory.getTask(SameKeyRebuildTask.class.getName()));

        AnnotationConfigApplicationContext second = newContext(SameKeyRebuildTaskConfig.class);
        try {
            second.refresh();
            Object secondBean = second.getBean(SameKeyRebuildTask.class);
            assertSame(secondBean, NullTaskFactory.getTask(SameKeyRebuildTask.class.getName()));
            assertNotSame(firstBean, secondBean);
        } finally {
            second.close();
        }
        assertNull(NullTaskFactory.getTask(SameKeyRebuildTask.class.getName()));
    }

    @Test
    public void repeatedContextRefreshedEventIsIdempotent() {
        AnnotationConfigApplicationContext context = newContext(RepeatedRefreshTaskConfig.class);
        try {
            context.refresh();
            Object bean = context.getBean(RepeatedRefreshTask.class);
            assertSame(bean, NullTaskFactory.getTask(RepeatedRefreshTask.class.getName()));

            context.publishEvent(new org.springframework.context.event.ContextRefreshedEvent(context));

            assertSame(bean, NullTaskFactory.getTask(RepeatedRefreshTask.class.getName()));
        } finally {
            context.close();
        }
        assertNull(NullTaskFactory.getTask(RepeatedRefreshTask.class.getName()));
    }

    // ========== g. JDK / CGLIB 代理 ==========

    @Test
    public void declaredTypeKeyKeepsOriginalProxiedBeans() {
        AnnotationConfigApplicationContext context = newContext(ProxyConfig.class);
        try {
            context.refresh();

            Object jdkBean = context.getBean("jdkProxiedTool");
            Object cglibBean = context.getBean("cglibProxiedTask");
            assertTrue(Proxy.isProxyClass(jdkBean.getClass()), "JDK 代理应为 java.lang.reflect.Proxy");
            assertFalse(cglibBean.getClass() == CglibProxiedTask.class, "CGLIB 代理应为子类");
            assertTrue(cglibBean instanceof NullTask);

            assertSame(jdkBean, NullToolFactory.getTool(JdkProxiedTool.class));
            assertSame(cglibBean, NullTaskFactory.getTask(CglibProxiedTask.class.getName()));

            assertNull(NullBeanRegistry.getInstance().getTool(jdkBean.getClass().getName()),
                    "不应使用 JDK 代理运行时类名作为键");
            assertNull(NullBeanRegistry.getInstance().getTask(cglibBean.getClass().getName()),
                    "不应使用 CGLIB 代理运行时类名作为键");

            assertEquals(JdkProxiedTool.class, context.getBeanFactory()
                    .getBeanDefinition("jdkProxiedTool").getResolvableType().resolve());
            assertEquals(CglibProxiedTask.class, context.getBeanFactory()
                    .getBeanDefinition("cglibProxiedTask").getResolvableType().resolve());
        } finally {
            context.close();
        }
        assertNull(NullToolFactory.getTool(JdkProxiedTool.class));
        assertNull(NullTaskFactory.getTask(CglibProxiedTask.class.getName()));
    }

    // ========== h. 关闭上下文不影响其他来源 ==========

    @Test
    public void contextCloseDoesNotRemoveManualOrOtherContextEntries() {
        NullToolFactory.registerTool(ManualSurvivorTool.class);
        ManualSurvivorTask manualTask = new ManualSurvivorTask();
        NullTaskFactory.__registerTask__(manualTask);
        // 内置注册与手动注册使用同一个 MANUAL_OWNER 哨兵；
        // starter 测试不依赖 null-chain-work 的内置类，这里验证等价的 owner 语义。
        assertNotNull(NullToolFactory.getTool(ManualSurvivorTool.class));
        assertSame(manualTask, NullTaskFactory.getTask(ManualSurvivorTask.class.getName()));

        AnnotationConfigApplicationContext otherContext = newContext(OtherContextToolConfig.class);
        AnnotationConfigApplicationContext closingContext = newContext(ClosingContextToolConfig.class);
        try {
            otherContext.refresh();
            closingContext.refresh();
            Object otherBean = otherContext.getBean(OtherContextTool.class);
            assertSame(otherBean, NullToolFactory.getTool(OtherContextTool.class));

            closingContext.close();
            assertNull(NullToolFactory.getTool(ClosingContextTool.class));
            assertNotNull(NullToolFactory.getTool(ManualSurvivorTool.class));
            assertSame(manualTask, NullTaskFactory.getTask(ManualSurvivorTask.class.getName()));
            assertSame(otherBean, NullToolFactory.getTool(OtherContextTool.class));
        } finally {
            if (closingContext.isActive()) {
                closingContext.close();
            }
            otherContext.close();
        }
        assertNotNull(NullToolFactory.getTool(ManualSurvivorTool.class));
        assertSame(manualTask, NullTaskFactory.getTask(ManualSurvivorTask.class.getName()));
    }

    // ========== 测试辅助 ==========

    private static AnnotationConfigApplicationContext newContext(Class<?>... configs) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.register(NullSpringConfig.class);
        context.register(configs);
        return context;
    }

    private static NullChainException assertRefreshFails(AnnotationConfigApplicationContext context) {
        Throwable error = assertThrows(Throwable.class, context::refresh);
        NullChainException found = findCause(error, NullChainException.class);
        assertNotNull(found, String.valueOf(error));
        return found;
    }

    private static List<Throwable> refreshConcurrently(AnnotationConfigApplicationContext... contexts) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(contexts.length);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Throwable>> futures = new ArrayList<>();
        try {
            for (AnnotationConfigApplicationContext context : contexts) {
                futures.add(executor.submit(() -> {
                    start.await();
                    try {
                        context.refresh();
                        return null;
                    } catch (Throwable throwable) {
                        return throwable;
                    }
                }));
            }
            start.countDown();
            List<Throwable> results = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private static <T extends Throwable> T findCause(Throwable throwable, Class<T> type) {
        Throwable current = throwable;
        while (current != null) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            current = current.getCause();
        }
        return null;
    }

    // ========== 批次原子性用例 ==========

    @Configuration
    static class AtomicityConfig {
        @Bean
        public AtomicityValidTool atomicityValidTool() {
            return new AtomicityValidTool();
        }

        @Bean
        public AtomicityValidTask atomicityValidTask() {
            return new AtomicityValidTask();
        }

        @Bean
        public AtomicityInvalidBean atomicityInvalidBean() {
            return new AtomicityInvalidBean();
        }
    }

    @Configuration
    static class AtomicityValidOnlyConfig {
        @Bean
        public AtomicityValidTool atomicityValidTool() {
            return new AtomicityValidTool();
        }

        @Bean
        public AtomicityValidTask atomicityValidTask() {
            return new AtomicityValidTask();
        }
    }

    @NullLabel
    static class AtomicityValidTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @NullLabel
    static class AtomicityValidTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @NullLabel
    static class AtomicityInvalidBean {
    }

    @Configuration
    static class AtomicPublishConflictConfig {
        @Bean
        public AtomicPublishValidTool atomicPublishValidTool() {
            return new AtomicPublishValidTool();
        }

        @Bean
        public AtomicPublishConflictTask atomicPublishConflictTask() {
            return new AtomicPublishConflictTask();
        }
    }

    @NullLabel
    static class AtomicPublishValidTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @NullLabel
    static class AtomicPublishConflictTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 生命周期用例 ==========

    @Configuration
    static class ContextAToolConfig {
        @Bean
        public ContextATool contextATool() {
            return new ContextATool();
        }
    }

    @NullLabel
    static class ContextATool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ContextBToolConfig {
        @Bean
        public ContextBTool contextBTool() {
            return new ContextBTool();
        }
    }

    @NullLabel
    static class ContextBTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 父子上下文用例 ==========

    @Configuration
    static class ParentToolConfig {
        @Bean
        public ParentOwnedTool parentOwnedTool() {
            return new ParentOwnedTool();
        }
    }

    @NullLabel
    static class ParentOwnedTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ChildToolConfig {
        @Bean
        public ChildOwnedTool childOwnedTool() {
            return new ChildOwnedTool();
        }
    }

    @NullLabel
    static class ChildOwnedTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 并发不同键用例 ==========

    @Configuration
    static class ConcurrentAToolConfig {
        @Bean
        public ConcurrentATool concurrentATool() {
            return new ConcurrentATool();
        }
    }

    @NullLabel
    static class ConcurrentATool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ConcurrentBToolConfig {
        @Bean
        public ConcurrentBTool concurrentBTool() {
            return new ConcurrentBTool();
        }
    }

    @NullLabel
    static class ConcurrentBTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 并发同键用例 ==========

    @Configuration
    static class SharedKeyToolConfigA {
        @Bean
        public SharedKeyTool sharedKeyToolA() {
            return new SharedKeyTool();
        }
    }

    @Configuration
    static class SharedKeyToolConfigB {
        @Bean
        public SharedKeyTool sharedKeyToolB() {
            return new SharedKeyTool();
        }
    }

    @NullLabel
    static class SharedKeyTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 重复声明类型用例 ==========

    @Configuration
    static class DuplicateDeclaredTypeConfig {
        @Bean
        public DuplicateDeclaredTool duplicateDeclaredToolOne() {
            return new DuplicateDeclaredTool();
        }

        @Bean
        public DuplicateDeclaredTool duplicateDeclaredToolTwo() {
            return new DuplicateDeclaredTool();
        }
    }

    @NullLabel
    static class DuplicateDeclaredTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    // ========== 跨来源冲突用例 ==========

    @NullLabel
    static class ManualFirstTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ManualFirstTaskConfig {
        @Bean
        public ManualFirstTask manualFirstTask() {
            return new ManualFirstTask();
        }
    }

    @NullLabel
    static class SpringFirstTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class SpringFirstTaskConfig {
        @Bean
        public SpringFirstTask springFirstTask() {
            return new SpringFirstTask();
        }
    }

    @NullLabel
    static class DynamicFirstTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class DynamicFirstTaskConfig {
        @Bean
        public DynamicFirstTask dynamicFirstTask() {
            return new DynamicFirstTask();
        }
    }

    @NullLabel
    static class SpringOwnedDynamicTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class SpringOwnedDynamicTaskConfig {
        @Bean
        public SpringOwnedDynamicTask springOwnedDynamicTask() {
            return new SpringOwnedDynamicTask();
        }
    }

    @NullLabel
    static class SameKeyRebuildTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class SameKeyRebuildTaskConfig {
        @Bean
        public SameKeyRebuildTask sameKeyRebuildTask() {
            return new SameKeyRebuildTask();
        }
    }

    @NullLabel
    static class RepeatedRefreshTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class RepeatedRefreshTaskConfig {
        @Bean
        public RepeatedRefreshTask repeatedRefreshTask() {
            return new RepeatedRefreshTask();
        }
    }

    // ========== 代理用例 ==========

    @NullLabel
    interface JdkProxiedTool extends NullTool<String, String> {
    }

    static class JdkProxiedToolImpl implements JdkProxiedTool {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @NullLabel
    static class CglibProxiedTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ProxyConfig {
        @Bean
        public JdkProxiedTool jdkProxiedTool() {
            return new JdkProxiedToolImpl();
        }

        @Bean
        public CglibProxiedTask cglibProxiedTask() {
            return new CglibProxiedTask();
        }

        @Bean
        public static ProxyingBeanPostProcessor proxyingBeanPostProcessor() {
            return new ProxyingBeanPostProcessor();
        }
    }

    static class ProxyingBeanPostProcessor implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if ("jdkProxiedTool".equals(beanName)) {
                ProxyFactory proxyFactory = new ProxyFactory(bean);
                proxyFactory.setInterfaces(JdkProxiedTool.class);
                proxyFactory.setProxyTargetClass(false);
                return proxyFactory.getProxy();
            }
            if ("cglibProxiedTask".equals(beanName)) {
                ProxyFactory proxyFactory = new ProxyFactory(bean);
                proxyFactory.setProxyTargetClass(true);
                return proxyFactory.getProxy();
            }
            return bean;
        }
    }

    // ========== 其他来源关闭隔离用例 ==========

    public static class ManualSurvivorTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    static class ManualSurvivorTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class OtherContextToolConfig {
        @Bean
        public OtherContextTool otherContextTool() {
            return new OtherContextTool();
        }
    }

    @NullLabel
    static class OtherContextTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }

    @Configuration
    static class ClosingContextToolConfig {
        @Bean
        public ClosingContextTool closingContextTool() {
            return new ClosingContextTool();
        }
    }

    @NullLabel
    static class ClosingContextTool implements NullTool<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return preValue;
        }
    }
}
