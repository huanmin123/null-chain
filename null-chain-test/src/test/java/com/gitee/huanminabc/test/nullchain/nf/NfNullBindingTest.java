package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N2：空值绑定语义。
 */
@Slf4j
public class NfNullBindingTest {

    @Test
    @DisplayName("有声明类型的变量可以接收 null")
    public void testTypedAssignAcceptsNull() {
        String script =
            "HashMap data = new\n" +
            "String result = data.get(\"optional\")\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("声明类型保持，null 后仍可赋同类型值")
    public void testTypedNullKeepsDeclaredType() {
        String script =
            "Integer n = null\n" +
            "n = 2\n" +
            "export n";

        Object result = NfMain.run(script, log, null);
        assertEquals(2, result);
    }

    @Test
    @DisplayName("未标类型的 var 用 null 初始化报可诊断错误")
    public void testVarNullReportsDiagnostic() {
        String script =
            "HashMap data = new\n" +
            "var result = data.get(\"optional\")\n" +
            "export result";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("result"), exception.getMessage());
        assertTrue(exception.getMessage().contains("无法推断变量"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Line:2"), exception.getMessage());
    }

    @Test
    @DisplayName("带类型标注的 var 可以接收 null")
    public void testManualTypedVarAcceptsNull() {
        String script =
            "var result:String = null\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("已有类型变量先赋 null 再赋新值")
    public void testReassignNullThenValue() {
        String script =
            "String result = \"old\"\n" +
            "result = null\n" +
            "result = \"new\"\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertEquals("new", result);
    }

    @Test
    @DisplayName("多值解构的显式类型分量可以接收 null")
    public void testMultiReturnTypedNullAccepted() {
        String script =
            "fun pair() {\n" +
            "    return null, \"b\"\n" +
            "}\n" +
            "var a:String, b = pair()\n" +
            "export b";

        Object result = NfMain.run(script, log, null);
        assertEquals("b", result);
    }

    @Test
    @DisplayName("多值解构的无类型分量遇到 null 报该分量诊断")
    public void testMultiReturnUntypedNullReportsComponent() {
        String script =
            "fun pair() {\n" +
            "    return null, \"b\"\n" +
            "}\n" +
            "var a, b = pair()\n" +
            "export b";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("变量 a"), exception.getMessage());
        assertTrue(exception.getMessage().contains("无法推断变量 a"), exception.getMessage());
    }

    @Test
    @DisplayName("Fun 绑定 null 报类型错误")
    public void testFunNullBindingRejected() {
        String script =
            "Fun<Integer : Integer> f = (x) -> { return x }\n" +
            "f = null\n" +
            "export 1";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("变量 f"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Fun"), exception.getMessage());
        assertTrue(exception.getMessage().contains("不能赋值为 null"), exception.getMessage());
    }

    @Test
    @DisplayName("Fun 声明直接绑定 null 报类型错误")
    public void testFunDeclarationNullRejected() {
        String script = "Fun<Integer : Integer> f = null\nexport 1";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("变量 f"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Fun"), exception.getMessage());
    }

    @Test
    @DisplayName("Fun 形参传 null 报可诊断类型错误而非裸 NPE")
    public void testFunParameterNullRejected() {
        String script =
            "fun apply(Fun<Integer : Integer> func, Integer value) Integer {\n" +
            "    return value\n" +
            "}\n" +
            "export apply(null, 1)";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));

        StringBuilder messages = new StringBuilder();
        for (Throwable current = exception; current != null; current = current.getCause()) {
            assertFalse(current instanceof NullPointerException, messages.toString());
            messages.append(current.getMessage()).append('\n');
        }
        String diagnostics = messages.toString();
        assertTrue(diagnostics.contains("Line:4"), diagnostics);
        assertTrue(diagnostics.contains("apply"), diagnostics);
        assertTrue(diagnostics.contains("func"), diagnostics);
        assertTrue(diagnostics.contains("null"), diagnostics);
    }

    @Test
    @DisplayName("非 null 类型不匹配仍按现契约报错")
    public void testTypeMismatchStillReported() {
        String script = "Integer n = \"x\"\nexport n";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Line:"), exception.getMessage());
        assertTrue(exception.getMessage().contains("类型"), exception.getMessage());
    }

    @Test
    @DisplayName("函数 return null 可由声明类型变量接收")
    public void testFunctionReturnNullAssigned() {
        String script =
            "fun empty() String {\n" +
            "    return null\n" +
            "}\n" +
            "String result = empty()\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("无 return 的函数返回 null 并可由声明类型变量接收")
    public void testFunctionWithoutReturnAssigned() {
        String script =
            "fun empty() String {\n" +
            "    Integer x = 1\n" +
            "}\n" +
            "String result = empty()\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("无 return 的函数结果用 var 接收时报推断错误")
    public void testFunctionWithoutReturnVarReportsDiagnostic() {
        String script =
            "fun empty() String {\n" +
            "    Integer x = 1\n" +
            "}\n" +
            "var result = empty()\n" +
            "export result";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("无法推断变量 result"), exception.getMessage());
    }

    @Test
    @DisplayName("只声明不赋值保持 null")
    public void testDeclareOnlyReturnsNull() {
        String script = "String result\nexport result";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }
}
