package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfProgram;
import com.gitee.huanminabc.nullchain.language.NfSyntaxException;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnostic;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnosticCodes;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.alibaba.fastjson2.JSON;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1：NfProgram 编译/校验/执行契约。
 */
public class NfProgramTest {

    @Test
    @DisplayName("编译一次、执行多次，每次使用独立上下文")
    public void testCompileOnceExecuteMultiple() {
        NfProgram program = NfProgram.compile(
            "Integer x = 0\n" +
            "x = x + 1\n" +
            "export x");

        assertFalse(program.hasErrors(), program.getDiagnostics().toString());
        assertEquals(1, program.execute());
        assertEquals(1, program.execute());
    }

    @Test
    @DisplayName("executeWithContext 遵循 N5 清理，旧上下文不可复用")
    public void testExecuteWithContextLifecycle() {
        NfProgram program = NfProgram.compile("export 2");
        NfContext context = new NfContext();

        assertEquals(2, program.executeWithContext(context, null, null));
        assertTrue(context.isCleared());
        assertThrows(IllegalStateException.class,
            () -> program.executeWithContext(context, null, null));
    }

    @Test
    @DisplayName("同一编译产物可被多个线程并发执行")
    public void testConcurrentExecute() throws Exception {
        final NfProgram program = NfProgram.compile(
            "fun inc(int a) Integer {\n" +
            "    return a + 1\n" +
            "}\n" +
            "Integer total = 0\n" +
            "for i in 1..20 {\n" +
            "    total = total + i\n" +
            "}\n" +
            "export inc(total)");
        assertFalse(program.hasErrors(), program.getDiagnostics().toString());

        int threads = 8;
        int perThread = 30;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(new Callable<Integer>() {
                    @Override
                    public Integer call() throws Exception {
                        start.await(5, TimeUnit.SECONDS);
                        int last = -1;
                        for (int j = 0; j < perThread; j++) {
                            last = ((Number) program.execute()).intValue();
                        }
                        return last;
                    }
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                assertEquals(211, future.get(20, TimeUnit.SECONDS).intValue());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("合法脚本不因导入、类型名和 null 字面量产生未定义 warning")
    public void testCommonValidScriptHasNoUndefinedWarnings() {
        NfProgram program = NfProgram.compile(
            "import type java.lang.Math\n" +
            "import type java.lang.String\n" +
            "Integer value = null\n" +
            "String text = \"x\"\n" +
            "export Math.max(1, 2) + \",\" + text");
        assertFalse(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            program.getDiagnostics().toString());
        assertFalse(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_FUNCTION),
            program.getDiagnostics().toString());
        assertEquals("2,x", program.execute());
    }

    @Test
    @DisplayName("内建类型声明不产生未定义变量 warning")
    public void testPrimitiveDeclarationDoesNotWarn() {
        NfProgram program = NfProgram.compile(
            "int x = 10\n" +
            "export x");
        assertFalse(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            program.getDiagnostics().toString());
        assertEquals(10, program.execute());
    }

    @Test
    @DisplayName("可变参数和 Fun 泛型参数不误报参数个数")
    public void testArityCheckSkipsVarArgsAndGenericCommas() {
        NfProgram varArgs = NfProgram.compile(
            "fun sum(int first, int... rest) Integer {\n" +
            "    Integer total = first\n" +
            "    for item in rest {\n" +
            "        total = total + item\n" +
            "    }\n" +
            "    return total\n" +
            "}\n" +
            "export sum(1, 2, 3)");
        assertFalse(hasCode(varArgs.getDiagnostics(), NfDiagnosticCodes.FUNCTION_ARITY_MISMATCH),
            varArgs.getDiagnostics().toString());
        assertEquals(6, varArgs.execute());

        NfProgram funParameter = NfProgram.compile(
            "fun apply(Fun<Integer, Integer : Integer> operation, Integer x, Integer y) Integer {\n" +
            "    return operation(x, y)\n" +
            "}\n" +
            "export apply((a, b) -> { return a + b }, 1, 2)");
        assertFalse(hasCode(funParameter.getDiagnostics(), NfDiagnosticCodes.FUNCTION_ARITY_MISMATCH),
            funParameter.getDiagnostics().toString());
        assertEquals(3, funParameter.execute());
    }

    @Test
    @DisplayName("else 分支中的无条件 return 之后也能识别不可达语句")
    public void testElseBranchUnreachableWarning() {
        NfProgram program = NfProgram.compile(
            "fun pick(Boolean flag) Integer {\n" +
            "    if flag {\n" +
            "        return 1\n" +
            "    } else {\n" +
            "        return 2\n" +
            "        Integer dead = 3\n" +
            "    }\n" +
            "}\n" +
            "export pick(true)");
        assertTrue(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNREACHABLE_CODE),
            program.getDiagnostics().toString());
    }

    @Test
    @DisplayName("knownVariables 可抑制宿主变量误报")
    public void testKnownVariablesSuppressUndefinedWarning() {
        NfProgram withoutKnown = NfProgram.compile("export hostValue");
        assertTrue(hasCode(withoutKnown.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE));

        NfProgram withKnown = NfProgram.compile("export hostValue",
            Collections.singleton("hostValue"));
        assertFalse(hasCode(withKnown.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE));
    }

    @Test
    @DisplayName("语法错误编译为诊断，执行时抛出原始异常")
    public void testCompileCapturesSyntaxError() {
        NfProgram program = NfProgram.compile("break\nexport 1");
        assertTrue(program.hasErrors());
        assertEquals(NfDiagnosticCodes.CONTROL_FLOW, program.getDiagnostics().get(0).getCode());
        assertEquals("break", program.getDiagnostics().get(0).getSnippet());
        assertThrows(NfSyntaxException.class, program::execute);
    }

    @Test
    @DisplayName("无法识别的根表达式在 compile 阶段转为 error 诊断")
    public void testMalformedRootExpressionBecomesDiagnostic() {
        for (String source : Arrays.asList("null", "a.b", "x.")) {
            NfProgram program = NfProgram.compile(source);
            assertTrue(program.hasErrors(), source + " -> " + program.getDiagnostics());
            assertThrows(RuntimeException.class, program::execute, source);
        }
    }

    @Test
    @DisplayName("for 循环变量不产生未定义变量 warning")
    public void testForLoopVariablesDoNotWarn() {
        NfProgram single = NfProgram.compile(
            "Integer total = 0\n" +
            "for i in 1..3 {\n" +
            "    total = total + i\n" +
            "}\n" +
            "export total");
        assertFalse(hasCode(single.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            single.getDiagnostics().toString());
        assertEquals(6, single.execute());

        NfProgram doubleVariables = NfProgram.compile(
            "for k, v in values {\n" +
            "    Integer copy = k\n" +
            "}\n" +
            "export 1", Collections.singleton("values"));
        assertFalse(hasCode(doubleVariables.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            doubleVariables.getDiagnostics().toString());
    }

    @Test
    @DisplayName("Lambda 声明与内联形参不产生未定义 warning")
    public void testLambdaDeclarationsDoNotWarn() {
        NfProgram program = NfProgram.compile(
            "Fun<Integer : Integer> f = (x) -> { return x + 1 }\n" +
            "fun apply(Fun<Integer : Integer> callback) Integer {\n" +
            "    return callback(1)\n" +
            "}\n" +
            "export apply((x) -> { return x + 2 }) + f(1)");
        assertFalse(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            program.getDiagnostics().toString());
        assertFalse(hasCode(program.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_FUNCTION),
            program.getDiagnostics().toString());
        assertEquals(5, program.execute());

        NfProgram returnedLambda = NfProgram.compile(
            "fun getDoubler() Fun<Integer : Integer> {\n" +
            "    return (x) -> { return x * 2 }\n" +
            "}\n" +
            "Fun double = getDoubler()\n" +
            "export double(21)");
        assertFalse(hasCode(returnedLambda.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            returnedLambda.getDiagnostics().toString());
        assertFalse(hasCode(returnedLambda.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_FUNCTION),
            returnedLambda.getDiagnostics().toString());
        assertEquals(42, returnedLambda.execute());
    }

    @Test
    @DisplayName("return 表达式中的内联 Lambda 实参按外层调用求值")
    public void testReturnInlineLambdaArgument() {
        NfProgram javaCall = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.LambdaTestUtils\n" +
            "fun g() Integer {\n" +
            "    return LambdaTestUtils.applyFunction((a) -> { return a + 1 }, 1)\n" +
            "}\n" +
            "export g()");
        assertEquals(2, javaCall.execute(), javaCall.getDiagnostics().toString());

        NfProgram nfCall = NfProgram.compile(
            "fun apply(Fun<Integer : Integer> cb, Integer value) Integer {\n" +
            "    return cb(value)\n" +
            "}\n" +
            "fun g() Integer {\n" +
            "    return apply((x) -> { return x + 2 }, 1)\n" +
            "}\n" +
            "export g()");
        assertEquals(3, nfCall.execute(), nfCall.getDiagnostics().toString());

        NfProgram prefixed = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.LambdaTestUtils\n" +
            "fun g() Integer {\n" +
            "    return 10 + LambdaTestUtils.applyFunction((a) -> { return a + 1 }, 1)\n" +
            "}\n" +
            "export g()");
        assertEquals(12, prefixed.execute(), prefixed.getDiagnostics().toString());
    }

    @Test
    @DisplayName("Lambda 形参不泄漏到外层，未使用的 Lambda 变量仍可检出")
    public void testLambdaParameterScopeInAnalysis() {
        NfProgram root = NfProgram.compile(
            "Fun<Integer : Integer> f = (x) -> { return x }\n" +
            "export x");
        assertTrue(hasCode(root.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            root.getDiagnostics().toString());
        assertThrows(RuntimeException.class, root::execute);

        NfProgram function = NfProgram.compile(
            "fun g() Integer {\n" +
            "    Fun<Integer : Integer> f = (x) -> { return x }\n" +
            "    return x\n" +
            "}\n" +
            "export g()");
        assertTrue(hasCode(function.getDiagnostics(), NfDiagnosticCodes.UNDEFINED_VARIABLE),
            function.getDiagnostics().toString());

        NfProgram unused = NfProgram.compile(
            "fun g() Integer {\n" +
            "    Fun<Integer : Integer> f = (x) -> { return x }\n" +
            "    return 2\n" +
            "}\n" +
            "export g()");
        assertTrue(hasCode(unused.getDiagnostics(), NfDiagnosticCodes.UNUSED_VARIABLE),
            unused.getDiagnostics().toString());
        assertEquals(2, unused.execute());
    }

    @Test
    @DisplayName("括号属性链 instanceof 求值正确")
    public void testParenthesizedPropertyInstanceof() {
        Map<String, Object> context = new HashMap<>();
        context.put("m", Collections.singletonMap("a", 1));

        Object result = NfMain.run(
            "fun id(Object value) Object {\n" +
            "    return value\n" +
            "}\n" +
            "Boolean direct = (m).a instanceof Integer\n" +
            "Boolean viaCall = (id(m)).a instanceof Integer\n" +
            "export direct + \",\" + viaCall", null, context);

        assertEquals("true,true", result);
    }

    @Test
    @DisplayName("Token 行列号覆盖关键字、变量和表达式")
    public void testTokenPositions() {
        List<Token> tokens = NfToken.tokens("Integer x = 1\nexport x");
        Token firstX = findToken(tokens, TokenType.IDENTIFIER, "x", 1);
        Token export = findToken(tokens, TokenType.EXPORT, 2);
        Token secondX = findToken(tokens, TokenType.IDENTIFIER, "x", 2);

        assertNotNull(firstX);
        assertEquals(Integer.valueOf(9), firstX.column);
        assertEquals(Integer.valueOf(1), firstX.endLine);
        assertEquals(Integer.valueOf(9), firstX.endColumn);

        assertNotNull(export);
        assertEquals(Integer.valueOf(1), export.column);
        assertEquals(Integer.valueOf(2), export.endLine);
        assertEquals(Integer.valueOf(6), export.endColumn);

        assertNotNull(secondX);
        assertEquals(Integer.valueOf(8), secondX.column);
        assertEquals(Integer.valueOf(2), secondX.line);

        List<Token> multiline = NfToken.tokens("String s = ```a\nb```\nexport s");
        Token template = null;
        for (Token token : multiline) {
            if (token.type == TokenType.TEMPLATE_STRING) {
                template = token;
                break;
            }
        }
        assertNotNull(template);
        assertEquals(Integer.valueOf(1), template.line);
        assertEquals(Integer.valueOf(12), template.column);
        assertEquals(Integer.valueOf(2), template.endLine);
        assertEquals(Integer.valueOf(4), template.endColumn);
        Token exportAfterTemplate = findToken(multiline, TokenType.EXPORT, 3);
        assertNotNull(exportAfterTemplate);
        assertEquals(Integer.valueOf(1), exportAfterTemplate.column);

        List<Token> semicolon = NfToken.tokens("export 1; export 2");
        Token secondExport = null;
        for (Token token : semicolon) {
            if (token.type == TokenType.EXPORT) {
                if (secondExport == null) {
                    secondExport = token;
                } else {
                    secondExport = token;
                    break;
                }
            }
        }
        assertNotNull(secondExport);
        assertEquals(Integer.valueOf(1), secondExport.line);
        assertEquals(Integer.valueOf(11), secondExport.column);
    }

    @Test
    @DisplayName("AST 文本输出和只读节点视图可用")
    public void testAstOutput() {
        NfProgram program = NfProgram.compile(
            "fun add(int a, int b) Integer {\n" +
            "    return a + b\n" +
            "}\n" +
            "export add(1, 2)");

        assertTrue(program.toTreeString().contains("FUN_DEF_EXP"), program.toTreeString());
        assertTrue(program.toTreeString().contains("EXPORT_EXP"), program.toTreeString());
        assertTrue(program.toJsonString().contains("\"type\": \"FUN_DEF_EXP\""), program.toJsonString());
        List<SyntaxNode> nodes = program.getSyntaxNodes();
        assertThrows(UnsupportedOperationException.class, () -> nodes.add(null));
    }

    @Test
    @DisplayName("AST JSON 输出可被标准 JSON 解析器解析")
    public void testAstJsonIsValidJson() {
        NfProgram program = NfProgram.compile(
            "fun add(int a, int b) Integer {\n" +
            "    return a + b\n" +
            "}\n" +
            "export add(1, 2)");
        List<Object> nodes = JSON.parseArray(program.toJsonString());
        assertFalse(nodes.isEmpty());
        Map<?, ?> root = (Map<?, ?>) nodes.get(0);
        assertEquals("FUN_DEF_EXP", root.get("type"));
        assertTrue(root.containsKey("children"), root.toString());

        List<Object> simple = JSON.parseArray(NfProgram.compile("export 1").toJsonString());
        assertEquals(1, simple.size());
        assertEquals("EXPORT_EXP", ((Map<?, ?>) simple.get(0)).get("type"));
    }

    @Test
    @DisplayName("方法选择缓存覆盖重载、可变参数、实例调用和继承")
    public void testMethodSelectionCacheMatrix() {
        String imports =
            "import type com.gitee.huanminabc.test.nullchain.nf.NfMethodOverloadProbe\n" +
            "import type com.gitee.huanminabc.test.nullchain.nf.NfMethodOverloadProbeChild\n";
        NfProgram program = NfProgram.compile(imports +
            "NfMethodOverloadProbe.overload(1)\n" +
            "NfMethodOverloadProbe.overload(\"s\")\n" +
            "Object object = new\n" +
            "NfMethodOverloadProbe.overload(object)\n" +
            "NfMethodOverloadProbe.varargs(\"b\", 1, 2)\n" +
            "NfMethodOverloadProbe.varargs(\"c\", \"x\", \"y\")\n" +
            "NfMethodOverloadProbe probe = new\n" +
            "probe.instance(1)\n" +
            "probe.instance(\"s\")\n" +
            "NfMethodOverloadProbeChild.overload(1)\n" +
            "export 1");

        List<String> expected = Arrays.asList(
            "Integer", "String", "Object",
            "b:int2", "c:str2", "int", "String", "Integer");
        NfMethodOverloadProbe.reset();
        assertEquals(1, program.execute(), program.getDiagnostics().toString());
        assertEquals(expected, NfMethodOverloadProbe.events());

        // 第二次执行命中方法选择缓存，仍必须按本次参数类型适配
        NfMethodOverloadProbe.reset();
        assertEquals(1, program.execute());
        assertEquals(expected, NfMethodOverloadProbe.events());
    }

    @Test
    @DisplayName("表达式中的 Java 可变参数调用")
    public void testJavaVarargsInExpression() {
        NfProgram program = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.NfMethodOverloadProbe\n" +
            "String v = NfMethodOverloadProbe.varargs(\"b\", 1, 2)\n" +
            "export v");
        assertEquals("b:int2", program.execute(), program.getDiagnostics().toString());

        NfProgram instance = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.NfMethodOverloadProbe\n" +
            "NfMethodOverloadProbe probe = new\n" +
            "String v = probe.instanceVarargs(1, 2)\n" +
            "export v");
        assertEquals("instance:int2", instance.execute(), instance.getDiagnostics().toString());
    }

    @Test
    @DisplayName("表达式中单一 Java 可变参数调用")
    public void testJavaSingleVarargsInExpression() {
        NfProgram program = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.NfSingleVarargsProbe\n" +
            "String v = NfSingleVarargsProbe.sum(1, 2)\n" +
            "export v");
        assertEquals("sum3", program.execute(), program.getDiagnostics().toString());
    }

    @Test
    @DisplayName("方法选择缓存不缓存函数式接口代理，跨执行读取当前上下文")
    public void testMethodCacheDoesNotReuseProxy() {
        NfProgram program = NfProgram.compile(
            "import type com.gitee.huanminabc.test.nullchain.nf.LambdaTestUtils\n" +
            "Integer offset = input\n" +
            "fun addOffset(Integer x) Integer {\n" +
            "    return x + offset\n" +
            "}\n" +
            "Fun<Integer : Integer> f = addOffset\n" +
            "export LambdaTestUtils.applyFunction(f, 5)",
            Collections.singleton("input"));

        java.util.Map<String, Object> firstContext = new java.util.HashMap<>();
        firstContext.put("input", 10);
        java.util.Map<String, Object> secondContext = new java.util.HashMap<>();
        secondContext.put("input", 20);

        assertEquals(15, ((Number) program.execute(null, firstContext)).intValue());
        assertEquals(25, ((Number) program.execute(null, secondContext)).intValue());
    }

    @Test
    @DisplayName("NfMain.run 保持原有结果和重复执行行为")
    public void testNfMainCompatibility() {
        String script =
            "fun add(int a, int b) Integer {\n" +
            "    return a + b\n" +
            "}\n" +
            "export add(40, 2)";
        assertEquals(42, NfMain.run(script, null, null));
        assertEquals(42, NfMain.run(script, null, null));
    }

    @Test
    @DisplayName("NfMain.run 不缓存编译失败产物，重复调用抛出独立异常实例")
    public void testNfMainDoesNotCacheCompileFailure() {
        String script = "break\nexport 1";
        RuntimeException first = assertThrows(RuntimeException.class,
            () -> NfMain.run(script, null, null));
        RuntimeException second = assertThrows(RuntimeException.class,
            () -> NfMain.run(script, null, null));

        assertNotSame(first, second);
        assertEquals(first.getClass(), second.getClass());
    }

    private static boolean hasCode(List<NfDiagnostic> diagnostics, String code) {
        for (NfDiagnostic diagnostic : diagnostics) {
            if (code.equals(diagnostic.getCode())) {
                return true;
            }
        }
        return false;
    }

    private static Token findToken(List<Token> tokens, TokenType type, String value, int line) {
        for (Token token : tokens) {
            if (token.type == type && token.line != null && token.line == line
                && value.equals(token.value)) {
                return token;
            }
        }
        return null;
    }

    private static Token findToken(List<Token> tokens, TokenType type, int line) {
        for (Token token : tokens) {
            if (token.type == type && token.line != null && token.line == line) {
                return token;
            }
        }
        return null;
    }
}
