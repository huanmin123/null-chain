package com.gitee.huanminabc.test.nullchain.nf.diagnostic;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfProgram;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnostic;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * NF 诊断盘点：固定一组代表性错误脚本，作为 P1 诊断金样的输入清单。
 *
 * <p>P0 阶段先记录现有异常类型和消息；P1 接入 {@code NfProgram} 后，
 * 本类改为断言稳定错误码、行号和列号。</p>
 */
@Slf4j
public class NfDiagnosticInventoryTest {

    private static final List<ErrorScript> SCRIPTS = new ArrayList<>();
    private static final Map<String, String> EXPECTED_CODE = new HashMap<>();
    private static final Map<String, List<String>> EXPECTED_CODES = new HashMap<>();
    private static final Map<String, Integer> EXPECTED_LINE = new HashMap<>();
    private static final Map<String, Integer> EXPECTED_COLUMN = new HashMap<>();

    static {
        EXPECTED_CODE.put("undefined_variable", "NF1101");
        EXPECTED_CODES.put("undefined_variable", Arrays.asList("NF1101"));
        EXPECTED_LINE.put("undefined_variable", 1);
        EXPECTED_COLUMN.put("undefined_variable", 8);
        EXPECTED_CODE.put("undefined_function", "NF1105");
        EXPECTED_CODES.put("undefined_function", Arrays.asList("NF1105"));
        EXPECTED_LINE.put("undefined_function", 1);
        EXPECTED_COLUMN.put("undefined_function", 13);
        EXPECTED_CODE.put("function_arity", "NF1102");
        EXPECTED_CODES.put("function_arity", Arrays.asList("NF1102"));
        EXPECTED_LINE.put("function_arity", 4);
        EXPECTED_COLUMN.put("function_arity", 8);
        EXPECTED_CODE.put("unreachable_code", "NF1103");
        EXPECTED_CODES.put("unreachable_code", Arrays.asList("NF1103", "NF1103"));
        EXPECTED_LINE.put("unreachable_code", 3);
        EXPECTED_COLUMN.put("unreachable_code", 5);
        EXPECTED_CODE.put("unused_local", "NF1104");
        EXPECTED_CODES.put("unused_local", Arrays.asList("NF1104"));
        EXPECTED_LINE.put("unused_local", 2);
        EXPECTED_COLUMN.put("unused_local", 13);
        EXPECTED_CODE.put("break_outside_loop", "NF1002");
        EXPECTED_CODES.put("break_outside_loop", Arrays.asList("NF1002"));
        EXPECTED_CODE.put("continue_outside_loop", "NF1002");
        EXPECTED_CODES.put("continue_outside_loop", Arrays.asList("NF1002"));
        EXPECTED_CODE.put("return_outside_function", "NF1002");
        EXPECTED_CODES.put("return_outside_function", Arrays.asList("NF1002"));
        EXPECTED_CODE.put("duplicate_variable", "NF1003");
        EXPECTED_CODES.put("duplicate_variable", Arrays.asList("NF1003"));
        EXPECTED_CODE.put("duplicate_function", "NF1004");
        EXPECTED_CODES.put("duplicate_function", Arrays.asList("NF1004"));
        EXPECTED_CODE.put("nested_function", "NF1005");
        EXPECTED_CODES.put("nested_function", Arrays.asList("NF1005"));
        EXPECTED_CODES.put("unknown_type", Arrays.<String>asList());
        EXPECTED_CODE.put("assignment_undefined", "NF1101");
        EXPECTED_CODES.put("assignment_undefined", Arrays.asList("NF1101", "NF1101"));
        EXPECTED_CODE.put("malformed_brackets", "NF1001");
        EXPECTED_CODES.put("malformed_brackets", Arrays.asList("NF1001"));
        EXPECTED_CODE.put("unknown_syntax", "NF1001");
        EXPECTED_CODES.put("unknown_syntax", Arrays.asList("NF1001"));
        EXPECTED_CODE.put("empty_export", "NF1001");
        EXPECTED_CODES.put("empty_export", Arrays.asList("NF1001"));
    }

    static {
        SCRIPTS.add(new ErrorScript("undefined_variable",
            "export missingVar", "未定义变量", true));
        SCRIPTS.add(new ErrorScript("undefined_function",
            "Integer x = missingFn()\nexport x", "未定义函数", true));
        SCRIPTS.add(new ErrorScript("function_arity",
            "fun add(int a, int b) Integer {\n    return a + b\n}\nexport add(1)", "函数参数个数", true));
        SCRIPTS.add(new ErrorScript("unreachable_code",
            "fun f() Integer {\n    return 1\n    Integer x = 2\n    return x\n}\nexport f()", "不可达语句", false));
        SCRIPTS.add(new ErrorScript("unused_local",
            "fun f() Integer {\n    Integer unused = 1\n    return 2\n}\nexport f()", "未使用局部变量", false));
        SCRIPTS.add(new ErrorScript("break_outside_loop",
            "break\nexport 1", "循环外 break", true));
        SCRIPTS.add(new ErrorScript("continue_outside_loop",
            "continue\nexport 1", "循环外 continue", true));
        SCRIPTS.add(new ErrorScript("return_outside_function",
            "return 1", "顶层 return", true));
        SCRIPTS.add(new ErrorScript("duplicate_variable",
            "Integer x = 1\nInteger x = 2\nexport x", "变量重复声明", true));
        SCRIPTS.add(new ErrorScript("duplicate_function",
            "fun f() Integer {\n    return 1\n}\nfun f() Integer {\n    return 2\n}\nexport f()", "函数重复定义", true));
        SCRIPTS.add(new ErrorScript("nested_function",
            "if true {\n    fun f() Integer {\n        return 1\n    }\n}\nexport 1", "函数定义位置", true));
        SCRIPTS.add(new ErrorScript("unknown_type",
            "UnknownType x = 1\nexport x", "未知类型", true));
        SCRIPTS.add(new ErrorScript("assignment_undefined",
            "x = 1\nexport x", "未定义变量赋值", true));
        SCRIPTS.add(new ErrorScript("malformed_brackets",
            "if true {\nexport 1", "括号不匹配", true));
        SCRIPTS.add(new ErrorScript("unknown_syntax",
            "foo bar baz", "无法识别的语法", true));
        SCRIPTS.add(new ErrorScript("empty_export",
            "export", "空 export", true));
    }

    @Test
    @DisplayName("盘点代表性错误脚本的当前异常信息")
    public void inventory() {
        for (ErrorScript script : SCRIPTS) {
            NfProgram program = NfProgram.compile(script.source);
            StringBuilder diagText = new StringBuilder();
            for (NfDiagnostic diagnostic : program.getDiagnostics()) {
                if (diagText.length() > 0) {
                    diagText.append(" || ");
                }
                diagText.append(diagnostic.format());
            }
            assertExpectedDiagnostic(script, program);
            System.out.println("NF_DIAG_INVENTORY " + script.name
                + " | compile=" + (program.hasErrors() ? "ERROR" : "OK")
                + " | " + script.focus
                + " | " + diagText);

            if (program.hasErrors()) {
                assertTrue(script.mustFail, "编译不应失败: " + script.name);
                continue;
            }
            try {
                NfMain.run(script.source, log, null);
                assertFalse(script.mustFail, "脚本应当失败: " + script.name);
            } catch (RuntimeException exception) {
                assertTrue(script.mustFail, "脚本不应失败: " + script.name);
                System.out.println("NF_DIAG_RUNTIME " + script.name
                    + " | " + exception.getClass().getSimpleName()
                    + " | " + firstLine(exception));
            }
        }
    }

    private static void assertExpectedDiagnostic(ErrorScript script, NfProgram program) {
        List<String> expectedCodes = EXPECTED_CODES.get(script.name);
        assertNotNull(expectedCodes, "缺少诊断期望: " + script.name);
        List<String> actualCodes = new ArrayList<>();
        for (NfDiagnostic diagnostic : program.getDiagnostics()) {
            actualCodes.add(diagnostic.getCode());
        }
        assertEquals(expectedCodes, actualCodes, "诊断序列: " + script.name);

        if ("unreachable_code".equals(script.name)) {
            assertEquals(Integer.valueOf(4), program.getDiagnostics().get(1).getLine(),
                "第二条不可达诊断行号");
            assertEquals(Integer.valueOf(5), program.getDiagnostics().get(1).getColumn(),
                "第二条不可达诊断列号");
        }

        String code = EXPECTED_CODE.get(script.name);
        if (code == null) {
            return;
        }
        NfDiagnostic matched = null;
        for (NfDiagnostic diagnostic : program.getDiagnostics()) {
            if (code.equals(diagnostic.getCode())) {
                matched = diagnostic;
                break;
            }
        }
        assertNotNull(matched, "缺少诊断 " + code + ": " + script.name);
        Integer expectedLine = EXPECTED_LINE.get(script.name);
        if (expectedLine != null) {
            assertEquals(expectedLine, matched.getLine(), "诊断行号: " + script.name);
        }
        Integer expectedColumn = EXPECTED_COLUMN.get(script.name);
        if (expectedColumn != null) {
            assertEquals(expectedColumn, matched.getColumn(), "诊断列号: " + script.name);
        }
    }

    private static String firstLine(RuntimeException exception) {
        return exception.getMessage() == null ? ""
            : exception.getMessage().split("\\R", 2)[0];
    }

    private static class ErrorScript {
        private final String name;
        private final String source;
        private final String focus;
        private final boolean mustFail;

        private ErrorScript(String name, String source, String focus, boolean mustFail) {
            this.name = name;
            this.source = source;
            this.focus = focus;
            this.mustFail = mustFail;
        }
    }
}
