package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B5-8：Long 范围端点、int/Long 边界与包含上界退出。
 */
@Slf4j
public class NfRangeLoopBoundaryTest {

    private static final String IMPORT = "import type com.gitee.huanminabc.test.nullchain.nf.NfRangeProbe\n";

    @BeforeEach
    public void resetProbe() {
        NfRangeProbe.reset();
    }

    @Test
    public void ordinaryIntRangeShouldKeepIntegerLoopVariable() {
        Object result = NfMain.run(IMPORT +
                "for i in 1..5 {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n" +
                "Integer sum = 0\n" +
                "for i in 1..5 {\n" +
                "    sum = sum + i\n" +
                "}\n" +
                "export sum\n", log, new HashMap<>());

        assertEquals(15, result);
        assertEquals(Arrays.asList("Integer:1", "Integer:2", "Integer:3", "Integer:4", "Integer:5"),
                NfRangeProbe.values());
    }

    @Test
    public void contextLongRangeShouldNotTruncateAcrossIntBoundary() {
        Map<String, Object> context = new HashMap<>();
        context.put("start", 2147483646L);
        context.put("end", 2147483648L);

        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, context);

        assertEquals(Arrays.asList("Long:2147483646", "Long:2147483647", "Long:2147483648"),
                NfRangeProbe.values());
    }

    @Test
    public void largeLiteralRangeShouldUseLongAndTerminate() {
        NfMain.run(IMPORT +
                "for i in 2147483648..2147483649 {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, new HashMap<>());

        assertEquals(Arrays.asList("Long:2147483648", "Long:2147483649"), NfRangeProbe.values());
    }

    @Test
    public void negativeIntBoundaryRangeShouldKeepValueAndTerminate() {
        Map<String, Object> context = new HashMap<>();
        context.put("start", -2147483648L);
        context.put("end", -2147483646L);

        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, context);

        assertEquals(Arrays.asList("Long:-2147483648", "Long:-2147483647", "Long:-2147483646"),
                NfRangeProbe.values());
    }

    @Test
    public void longMaxValueRangeShouldIncludeUpperBoundAndTerminate() {
        NfMain.run(IMPORT +
                "for i in 9223372036854775806..9223372036854775807 {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, new HashMap<>());

        assertEquals(Arrays.asList("Long:9223372036854775806", "Long:9223372036854775807"),
                NfRangeProbe.values());
    }

    @Test
    public void mixedLongVariableAndLiteralShouldKeepWidth() {
        Map<String, Object> context = new HashMap<>();
        context.put("start", 2147483647L);
        context.put("end", 2147483648L);

        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, context);

        assertEquals(Arrays.asList("Long:2147483647", "Long:2147483648"), NfRangeProbe.values());
    }

    @Test
    public void longLiteralOrderShouldBeCheckedBeforeExecution() {
        NfException error = assertThrows(NfException.class, () -> NfMain.run(IMPORT +
                "for i in 9223372036854775807..9223372036854775806 {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, new HashMap<>()));
        assertTrue(error.getMessage().contains("起始值不能大于结束值"), error.getMessage());
        assertTrue(NfRangeProbe.values().isEmpty());
    }

    @Test
    public void dynamicStartGreaterThanEndShouldNotIterate() {
        Map<String, Object> context = new HashMap<>();
        context.put("start", 10);
        context.put("end", 1);

        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, context);

        assertEquals(0, NfRangeProbe.values().size());
    }

    @Test
    public void rangeValuesOutsideLongShouldFailClearly() {
        NfException error = assertThrows(NfException.class, () -> NfMain.run(IMPORT +
                "for i in 9223372036854775808..9223372036854775809 {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, new HashMap<>()));
        assertTrue(error.getMessage().contains("long"), error.getMessage());
    }

    @Test
    public void integerVariablesAtIntBoundariesShouldStayIntegerAndTerminate() {
        Map<String, Object> maxContext = new HashMap<>();
        maxContext.put("start", Integer.MAX_VALUE - 1);
        maxContext.put("end", Integer.MAX_VALUE);
        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, maxContext);
        assertEquals(Arrays.asList("Integer:2147483646", "Integer:2147483647"), NfRangeProbe.values());

        NfRangeProbe.reset();
        Map<String, Object> minContext = new HashMap<>();
        minContext.put("start", Integer.MIN_VALUE);
        minContext.put("end", Integer.MIN_VALUE + 1);
        NfMain.run(IMPORT +
                "for i in start..end {\n" +
                "    NfRangeProbe.add(i)\n" +
                "}\n", log, minContext);
        assertEquals(Arrays.asList("Integer:-2147483648", "Integer:-2147483647"), NfRangeProbe.values());
    }
}
