package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N4：条件类型、块尾解析和 range 边界。
 */
@Slf4j
public class NfParserBoundaryTest {

    private static final String IMPORT_PROBE =
        "import type com.gitee.huanminabc.test.nullchain.nf.NfAliasProbe\n";

    @BeforeEach
    public void resetProbe() {
        NfAliasProbe.reset();
    }

    @Test
    @DisplayName("if 条件为整数时报类型错误")
    public void testIfIntegerConditionRejected() {
        String script =
            "if 1 {\n" +
            "    echo \"x\"\n" +
            "}\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Integer"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Line:1"), exception.getMessage());
    }

    @Test
    @DisplayName("if 条件为字符串时报类型错误")
    public void testIfStringConditionRejected() {
        String script =
            "if \"true\" {\n" +
            "    echo \"x\"\n" +
            "}\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("String"), exception.getMessage());
    }

    @Test
    @DisplayName("if 条件为 null 时报类型错误")
    public void testIfNullConditionRejected() {
        String script =
            "Object n = null\n" +
            "if n {\n" +
            "    echo \"x\"\n" +
            "}\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("null"), exception.getMessage());
    }

    @Test
    @DisplayName("while 非 Boolean 条件报错且不执行循环体")
    public void testWhileNonBooleanConditionRejected() {
        String script =
            IMPORT_PROBE +
            "Integer i = 1\n" +
            "while i {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Integer"), exception.getMessage());
        assertEquals(0, NfAliasProbe.count());
    }

    @Test
    @DisplayName("do-while 先执行首轮，再在尾部条件报错")
    public void testDoWhileFirstRoundThenConditionError() {
        String script =
            IMPORT_PROBE +
            "Integer i = 1\n" +
            "do {\n" +
            "    NfAliasProbe.increment()\n" +
            "} while i\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Line:5"), exception.getMessage());
        assertEquals(1, NfAliasProbe.count());
    }

    @Test
    @DisplayName("Boolean 变量和比较表达式条件保持可用")
    public void testBooleanConditionsStillWork() {
        String script =
            IMPORT_PROBE +
            "Boolean b = true\n" +
            "if b {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "if 1 < 2 {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "export 0";

        Object result = NfMain.run(script, log, null);
        assertEquals(0, result);
        assertEquals(2, NfAliasProbe.count());
    }

    @Test
    @DisplayName("else if 的非 Boolean 条件实际求值时报错")
    public void testElseIfNonBooleanConditionRejectedWhenEvaluated() {
        String script =
            IMPORT_PROBE +
            "Integer i = 1\n" +
            "if false {\n" +
            "    NfAliasProbe.increment()\n" +
            "} else if i {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "export 0";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("Boolean"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Integer"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Line:5"), exception.getMessage());
        assertEquals(0, NfAliasProbe.count());
    }

    @Test
    @DisplayName("已命中分支后的 else if 条件保持跳过，不触发类型错误")
    public void testSkippedElseIfConditionNotEvaluated() {
        String script =
            IMPORT_PROBE +
            "Integer i = 1\n" +
            "if true {\n" +
            "    NfAliasProbe.increment()\n" +
            "} else if i {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "export 0";

        Object result = NfMain.run(script, log, null);
        assertEquals(0, result);
        assertEquals(1, NfAliasProbe.count());
    }

    @Test
    @DisplayName("if 块末尾没有换行也能解析")
    public void testIfWithoutTrailingNewline() {
        String script =
            IMPORT_PROBE +
            "Boolean b = true\n" +
            "if b {\n" +
            "    NfAliasProbe.increment()\n" +
            "}";

        NfMain.run(script, log, null);
        assertEquals(1, NfAliasProbe.count());
    }

    @Test
    @DisplayName("if/else 块末尾没有换行也能解析")
    public void testIfElseWithoutTrailingNewline() {
        String script =
            IMPORT_PROBE +
            "Boolean b = false\n" +
            "if b {\n" +
            "    NfAliasProbe.increment()\n" +
            "} else {\n" +
            "    NfAliasProbe.increment()\n" +
            "}";

        NfMain.run(script, log, null);
        assertEquals(1, NfAliasProbe.count());
    }

    @Test
    @DisplayName("动态端点倒序 range 迭代零次")
    public void testDynamicReverseRangeZeroIterations() {
        String script =
            IMPORT_PROBE +
            "Integer start = 3\n" +
            "Integer end = 1\n" +
            "for i in start..end {\n" +
            "    NfAliasProbe.increment()\n" +
            "}\n" +
            "export 0";

        Object result = NfMain.run(script, log, null);
        assertEquals(0, result);
        assertEquals(0, NfAliasProbe.count());
    }
}
