package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * N6：具名函数词法作用域、函数引用归属和嵌套 fun 限制。
 */
@Slf4j
public class NfFunctionScopeTest {

    @BeforeEach
    public void setUp() {
        NfScriptRegistry.clear();
    }

    @AfterEach
    public void tearDown() {
        NfScriptRegistry.clear();
    }

    @Test
    @DisplayName("具名函数读取定义方全局变量而不是调用者局部变量")
    public void testFunctionsUseLexicalGlobalScope() {
        String script =
            "String fee = \"global\"\n" +
            "fun current()String {\n" +
            "    return fee\n" +
            "}\n" +
            "fun calculate(String fee)String {\n" +
            "    return current()\n" +
            "}\n" +
            "fun currentParam(String fee)String {\n" +
            "    return fee\n" +
            "}\n" +
            "fun calculateParam(String fee)String {\n" +
            "    return currentParam(fee)\n" +
            "}\n" +
            "export current() + \"|\" + calculate(\"caller\") + \"|\" + calculateParam(\"caller\")";

        Object result = NfMain.run(script, log, null);

        assertEquals("global|global|caller", result);
    }

    @Test
    @DisplayName("Fun 命名函数引用与直接调用使用同一词法作用域")
    public void testFunRefUsesDefinitionScope() {
        String script =
            "String fee = \"global\"\n" +
            "fun current()String {\n" +
            "    return fee\n" +
            "}\n" +
            "Fun ref = current\n" +
            "export ref() + \"|\" + current()";

        Object result = NfMain.run(script, log, null);

        assertEquals("global|global", result);
    }

    @Test
    @DisplayName("函数引用传入导入脚本后仍使用定义方全局作用域")
    public void testFunRefKeepsOwnerAcrossImportedScript() {
        NfScriptRegistry.registerScript("scopeImp",
            "String fee = \"imported\"\n" +
            "fun invoke(Fun< : String> callback)String {\n" +
            "    return callback()\n" +
            "}\n");

        String script =
            "import nf scopeImp as scopeImp\n" +
            "String fee = \"global\"\n" +
            "fun current()String {\n" +
            "    return fee\n" +
            "}\n" +
            "Fun ref = current\n" +
            "export scopeImp.invoke(ref)";

        Object result = NfMain.run(script, log, null);

        assertEquals("global", result);
    }

    @Test
    @DisplayName("块内、函数体内和 Lambda 体内的 fun 都在解析期拒绝")
    public void testNestedFunRejectedAtEveryBoundary() {
        String blockScript =
            "if true {\n" +
            "    fun inner()Integer {\n" +
            "        return 1\n" +
            "    }\n" +
            "}\n" +
            "export 0";

        String functionScript =
            "fun outer()Integer {\n" +
            "    fun inner()Integer {\n" +
            "        return 1\n" +
            "    }\n" +
            "    return inner()\n" +
            "}\n" +
            "export outer()";

        String lambdaScript =
            "fun applyOperation(Fun<Integer : Integer> operation, Integer x)Integer {\n" +
            "    return operation(x)\n" +
            "}\n" +
            "Integer result = applyOperation((x) -> { fun inner()Integer { return 1 } return x }, 1)\n" +
            "export result";

        assertNestedFunRejected(blockScript);
        assertNestedFunRejected(functionScript);
        assertNestedFunRejected(lambdaScript);
    }

    @Test
    @DisplayName("Lambda 闭包捕获和递归保持可用")
    public void testLambdaCaptureAndRecursionStillWork() {
        String lambdaScript =
            "fun createMultiplier(int factor)Fun<Integer : Integer> {\n" +
            "    Fun<Integer : Integer> multiplier = (x) -> { return x * factor }\n" +
            "    return multiplier\n" +
            "}\n" +
            "Fun times3 = createMultiplier(3)\n" +
            "export times3(4)";

        String recursionScript =
            "fun fact(int n)Integer {\n" +
            "    if (n <= 1) {\n" +
            "        return 1\n" +
            "    }\n" +
            "    return n * fact(n - 1)\n" +
            "}\n" +
            "export fact(5)";

        assertEquals(12, NfMain.run(lambdaScript, log, null));
        assertEquals(120, NfMain.run(recursionScript, log, null));
    }

    @Test
    @DisplayName("函数内 Fun 引用仍读取定义方全局变量而不是同名参数")
    public void testFunRefFromFunctionWithSameNameParam() {
        String script =
            "String fee = \"global\"\n" +
            "fun current()String {\n" +
            "    return fee\n" +
            "}\n" +
            "fun invoke(String fee)String {\n" +
            "    Fun ref = current\n" +
            "    return ref()\n" +
            "}\n" +
            "export invoke(\"caller\")";

        assertEquals("global", NfMain.run(script, log, null));
    }

    @Test
    @DisplayName("普通局部变量不遮蔽同名全局函数调用")
    public void testScalarLocalVariableDoesNotShadowFunction() {
        String script =
            "Integer marker = 1\n" +
            "fun value()Integer {\n" +
            "    return marker\n" +
            "}\n" +
            "fun caller()Integer {\n" +
            "    Integer value = 5\n" +
            "    return value()\n" +
            "}\n" +
            "export caller()";

        assertEquals(1, NfMain.run(script, log, null));
    }

    @Test
    @DisplayName("同名 Fun 局部引用遮蔽全局函数调用")
    public void testFunLocalReferenceShadowsFunction() {
        String script =
            "fun value()Integer {\n" +
            "    return 1\n" +
            "}\n" +
            "fun caller()Integer {\n" +
            "    Fun<Integer : Integer> value = (x) -> { return x + 10 }\n" +
            "    return value(5)\n" +
            "}\n" +
            "export caller()";

        assertEquals(15, NfMain.run(script, log, null));
    }

    @Test
    @DisplayName("不同脚本中的同名函数各自读取自己的全局绑定")
    public void testSameFunctionNameAcrossScripts() {
        NfScriptRegistry.registerScript("scopeOther",
            "Integer fee = 99\n" +
            "fun current()Integer {\n" +
            "    return fee\n" +
            "}\n");

        String script =
            "import nf scopeOther as other\n" +
            "Integer fee = 7\n" +
            "fun current()Integer {\n" +
            "    return fee\n" +
            "}\n" +
            "export current() + \"|\" + other.current()";

        assertEquals("7|99", NfMain.run(script, log, null));
    }

    @Test
    @DisplayName("Fun 参数按词法可见绑定解析，无参函数不能读取调用者局部引用")
    public void testFunParameterDoesNotLeakFromCaller() {
        String leakedScript =
            "fun callCallback()Integer {\n" +
            "    return cb(4)\n" +
            "}\n" +
            "fun caller(Fun<Integer : Integer> cb)Integer {\n" +
            "    return callCallback()\n" +
            "}\n" +
            "export caller((x) -> { return x + 5 })";

        String returnedRefScript =
            "fun readCallback()Fun<Integer : Integer> {\n" +
            "    return cb\n" +
            "}\n" +
            "fun caller(Fun<Integer : Integer> cb)Fun<Integer : Integer> {\n" +
            "    return readCallback()\n" +
            "}\n" +
            "export caller((x) -> { return x + 5 })";

        String passedScript =
            "fun apply(Fun<Integer : Integer> callback, Integer x)Integer {\n" +
            "    return callback(x)\n" +
            "}\n" +
            "fun caller(Fun<Integer : Integer> cb)Integer {\n" +
            "    return apply(cb, 4)\n" +
            "}\n" +
            "export caller((x) -> { return x + 5 })";

        assertUndefinedFunFailure(assertThrows(NfException.class,
            () -> NfMain.run(leakedScript, log, null)), "cb");
        assertUndefinedFunFailure(assertThrows(NfException.class,
            () -> NfMain.run(returnedRefScript, log, null)), "cb");
        assertEquals(9, NfMain.run(passedScript, log, null));
    }

    private void assertNestedFunRejected(String script) {
        NfException exception = assertThrows(NfException.class, () -> NfMain.run(script, log, null));
        assertMessageInCauseChain(exception, "只能定义在脚本根层级");
    }

    private void assertMessageInCauseChain(NfException exception, String expected) {
        Throwable current = exception;
        while (current != null) {
            if (current.getMessage() != null && current.getMessage().contains(expected)) {
                return;
            }
            current = current.getCause();
        }
        fail("未找到异常信息 [" + expected + "]: " + exception.getMessage());
    }

    private void assertUndefinedFunFailure(NfException exception, String name) {
        assertMessageInCauseChain(exception, name);
        Throwable current = exception;
        while (current != null) {
            String message = current.getMessage();
            if (message != null
                && (message.contains("未定义") || message.contains("unsolvable")
                    || message.contains("undefined"))) {
                return;
            }
            current = current.getCause();
        }
        fail("未找到函数未定义诊断 [" + name + "]: " + exception.getMessage());
    }
}
