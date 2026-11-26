package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfRun;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfTimeoutException;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeFactory;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N5：块作用域与整次执行上下文生命周期。
 */
@Slf4j
public class NfScopeLifecycleTest {

    @AfterEach
    public void tearDown() {
        NfScriptRegistry.clear();
    }

    private static List<SyntaxNode> parse(String script) {
        return NfSynta.buildMainStatement(NfToken.tokens(script));
    }

    @Test
    @DisplayName("函数内 if 中 return 不累积块作用域")
    public void testBlockScopesReleasedAfterReturn() {
        String script =
            "fun f() Integer {\n" +
            "    if true {\n" +
            "        return 1\n" +
            "    }\n" +
            "    return 0\n" +
            "}\n" +
            "for i in 1..200 {\n" +
            "    f()\n" +
            "}\n" +
            "export 0";

        List<SyntaxNode> nodes = parse(script);
        NfContext context = new NfContext();
        NfRun.prepareContext(context, log, null);
        try {
            SyntaxNodeFactory.executeAll(nodes, context);
            // 只剩主作用域；函数、循环和 if 的子作用域都已释放
            assertEquals(1, context.getScopeMap().size());
        } finally {
            context.clear();
        }
    }

    @Test
    @DisplayName("循环内 break、continue 的块作用域不累积")
    public void testLoopControlFlowScopesReleased() {
        String script =
            "fun f() Integer {\n" +
            "    for i in 1..3 {\n" +
            "        if i == 2 {\n" +
            "            continue\n" +
            "        }\n" +
            "        if i == 3 {\n" +
            "            break\n" +
            "        }\n" +
            "    }\n" +
            "    return 1\n" +
            "}\n" +
            "for i in 1..200 {\n" +
            "    f()\n" +
            "}\n" +
            "export 0";

        List<SyntaxNode> nodes = parse(script);
        NfContext context = new NfContext();
        NfRun.prepareContext(context, log, null);
        try {
            SyntaxNodeFactory.executeAll(nodes, context);
            assertEquals(1, context.getScopeMap().size());
        } finally {
            context.clear();
        }
    }

    @Test
    @DisplayName("执行失败后上下文完整清理且旧上下文禁止复用")
    public void testExecutionFailureClearsContext() {
        NfScriptRegistry.registerScript("scopeLifecycleImp", "String fee = \"imported\"\n");
        String failing =
            "import type java.util.HashMap\n" +
            "import task com.gitee.huanminabc.test.nullchain.task.RunCaptureTask as capture\n" +
            "import nf scopeLifecycleImp as imp\n" +
            "fun carry() Integer {\n" +
            "    return 2\n" +
            "}\n" +
            "Integer x = undefinedFn()\n" +
            "export x";

        NfContext context = new NfContext();
        NfException failure = assertThrows(NfException.class,
            () -> NfRun.run(parse(failing), context, log, null));
        assertTrue(failure.getMessage().contains("undefinedFn"), failure.getMessage());

        assertTrue(context.isCleared());
        assertTrue(context.getScopeMap().isEmpty());
        assertTrue(context.getFunctionMap().isEmpty());
        assertTrue(context.getFunRefMap().isEmpty());
        assertTrue(context.getImportMap().isEmpty());
        assertEquals(0, context.getExecutionDepth());
        assertEquals(0L, context.getExecutionStartTime());

        // 任务和脚本别名绑定同样随旧上下文失效
        assertThrows(IllegalStateException.class, () -> context.getTask("capture"));
        assertThrows(IllegalStateException.class, () -> context.getImportedScriptName("imp"));

        // 旧上下文不可复用，下一次执行必须使用新的 NfContext
        assertThrows(IllegalStateException.class,
            () -> NfRun.run(parse("export carry()"), context, log, null));

        // 新上下文看不到失败脚本注册的函数
        NfContext fresh = new NfContext();
        assertThrows(NfException.class,
            () -> NfRun.run(parse("export carry()"), fresh, log, null));
    }

    @Test
    @DisplayName("执行成功后上下文完整清理")
    public void testExecutionSuccessClearsContext() {
        NfContext context = new NfContext();
        Object result = NfRun.run(parse("export 1"), context, log, null);

        assertEquals(1, result);
        assertTrue(context.isCleared());
        assertTrue(context.getScopeMap().isEmpty());
    }

    @Test
    @DisplayName("准备失败保留上下文，允许修正参数后重试")
    public void testPrepareFailureAllowsRetry() {
        List<SyntaxNode> nodes = parse("export 1");
        NfContext context = new NfContext();
        Map<String, Object> badContext = new HashMap<>();
        // Object 不可序列化，prepareContext 的深拷贝失败
        badContext.put("bad", new Object());

        assertThrows(NfException.class,
            () -> NfRun.run(nodes, context, log, badContext));
        assertFalse(context.isCleared());

        Object result = NfRun.run(nodes, context, log, null);
        assertEquals(1, result);
        assertTrue(context.isCleared());
    }

    @Test
    @DisplayName("执行超时后上下文完整清理")
    public void testTimeoutClearsContext() {
        long original = NfContext.getGlobalTimeout();
        try {
            NfContext.setGlobalTimeout(50);
            String script =
                "Integer i = 0\n" +
                "while i < 1000000 {\n" +
                "    i = i + 1\n" +
                "}\n" +
                "export i";

            NfContext context = new NfContext();
            assertThrows(NfTimeoutException.class,
                () -> NfRun.run(parse(script), context, log, null));
            assertTrue(context.isCleared());
            assertTrue(context.getScopeMap().isEmpty());
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    @DisplayName("监控执行失败后上下文完整清理")
    public void testMonitoringFailureClearsContext() {
        NfContext context = new NfContext();
        assertThrows(NfException.class,
            () -> NfRun.run(parse("Integer x = undefinedFn()\nexport x"), context, log, null, true));
        assertTrue(context.isCleared());
    }
}
