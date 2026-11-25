package com.gitee.huanminabc.test.nullchain.nf.expression;

import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScopeType;
import com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo;
import com.github.benmanes.caffeine.cache.Cache;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * B5-7：相同表达式使用稳定缓存键，预热后不再新增编译条目；不同上下文与递归绑定各自正确。
 */
@Slf4j
public class NfExpressionCacheStabilityTest {

    @Test
    public void globalVariableExpressionShouldReuseCompiledEntry() throws Exception {
        NfContext context = createContext();
        context.getCurrentScope().addVariable(new NfVariableInfo("x", 1, Integer.class));

        assertEquals(2, NfCalculator.arithmetic("global.x + 1", context));
        long afterFirst = cacheSize();
        context.getCurrentScope().addVariable(new NfVariableInfo("x", 5, Integer.class));
        assertEquals(6, NfCalculator.arithmetic("global.x + 1", context));
        assertEquals(afterFirst, cacheSize(), "相同表达式不应再次新增缓存项");
    }

    @Test
    public void importedScriptVariableExpressionShouldReuseCompiledEntry() throws Exception {
        NfContext context = createContext();
        NfContextScope scriptScope = context.createScope(
                NfContext.generateScopeId(), null, NfContextScopeType.ALL);
        scriptScope.addVariable(new NfVariableInfo("PI", 3, Integer.class));
        context.addImportedScriptScope("math", scriptScope);

        assertEquals(4, NfCalculator.arithmetic("math.PI + 1", context));
        long afterFirst = cacheSize();
        assertEquals(4, NfCalculator.arithmetic("math.PI + 1", context));
        assertEquals(afterFirst, cacheSize(), "复用已有表达式不应再次新增缓存项");
        assertEquals(5, NfCalculator.arithmetic("math.PI + 2", context));
    }

    @Test
    public void functionCallExpressionShouldReuseCompiledEntry() throws Exception {
        String script = "fun add(int a, int b)Integer {\n" +
                "    return a + b\n" +
                "}\n" +
                "Integer result = add(1, 2) + add(3, 4)\n" +
                "export result\n";

        assertEquals(10, NfMain.run(script, log, new java.util.HashMap<>()));
        long afterFirst = cacheSize();
        assertEquals(10, NfMain.run(script, log, new java.util.HashMap<>()));
        assertEquals(afterFirst, cacheSize(), "重复执行同一函数调用表达式不应新增缓存项");
    }

    @Test
    public void importedScriptFunctionExpressionShouldReuseCompiledEntry() throws Exception {
        NfScriptRegistry.registerScript("cacheMath",
                "fun add(Integer a, Integer b)Integer {\n" +
                        "    return a + b\n" +
                        "}\n");
        String script = "import nf cacheMath\n" +
                "Integer result = cacheMath.add(1, 2)\n" +
                "export result\n";

        assertEquals(3, NfMain.run(script, log, new java.util.HashMap<>()));
        long afterFirst = cacheSize();
        assertEquals(3, NfMain.run(script, log, new java.util.HashMap<>()));
        assertEquals(afterFirst, cacheSize(), "导入脚本函数调用不应新增缓存项");
    }

    @Test
    public void recursiveFunctionShouldKeepBindingsAndReuseCompiledEntries() throws Exception {
        String script = "fun fact(int n)Integer {\n" +
                "    if (n <= 1) {\n" +
                "        return 1\n" +
                "    }\n" +
                "    return n * fact(n - 1)\n" +
                "}\n" +
                "Integer result = fact(5)\n" +
                "export result\n";

        assertEquals(120, NfMain.run(script, log, new java.util.HashMap<>()));
        long afterFirst = cacheSize();
        assertEquals(120, NfMain.run(script, log, new java.util.HashMap<>()));
        assertEquals(afterFirst, cacheSize(), "递归调用的临时绑定不应改写缓存键");
    }

    @Test
    public void sameExpressionWithDifferentValuesShouldKeepResultsIndependent() throws Exception {
        NfContext context = createContext();
        context.getCurrentScope().addVariable(new NfVariableInfo("x", 1, Integer.class));
        assertEquals(2, NfCalculator.arithmetic("global.x + 1", context));

        context.getCurrentScope().addVariable(new NfVariableInfo("x", 100, Integer.class));
        assertEquals(101, NfCalculator.arithmetic("global.x + 1", context));

        context.getCurrentScope().addVariable(new NfVariableInfo("x", -7, Integer.class));
        assertEquals(-6, NfCalculator.arithmetic("global.x + 1", context));
    }

    @Test
    public void concurrentExpressionsShouldNotShareTemporaryValues() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                final int value = i;
                tasks.add(() -> {
                    NfContext context = createContext();
                    context.getCurrentScope().addVariable(new NfVariableInfo("x", value, Integer.class));
                    return (Integer) NfCalculator.arithmetic("global.x + 1", context);
                });
            }
            List<Future<Integer>> futures = executor.invokeAll(tasks, 30, TimeUnit.SECONDS);
            for (int i = 0; i < futures.size(); i++) {
                assertNotNull(futures.get(i).get());
                assertEquals(i + 1, futures.get(i).get().intValue());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static NfContext createContext() {
        NfContext context = new NfContext();
        String mainScopeId = NfContext.generateScopeId();
        context.setMainScopeId(mainScopeId);
        context.setCurrentScopeId(mainScopeId);
        context.createScope(mainScopeId, null, NfContextScopeType.ALL);
        return context;
    }

    private static long cacheSize() throws Exception {
        Field field = NfCalculator.class.getDeclaredField("globalExpressionCache");
        field.setAccessible(true);
        Cache<?, ?> cache = (Cache<?, ?>) field.get(null);
        cache.cleanUp();
        return cache.estimatedSize();
    }
}
