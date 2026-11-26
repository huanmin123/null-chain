package com.gitee.huanminabc.test.nullchain.nf.benchmark;

import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfProgram;
import com.gitee.huanminabc.nullchain.language.NfRun;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeFactory;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * NF 演进计划的 P0 可重复基准。
 *
 * <p>默认不参与普通测试，使用以下命令显式运行：</p>
 * <pre>
 * mvn -pl null-chain-test -am -Dtest=NfEvolutionBenchmarkTest -Dnf.benchmark=true test
 * </pre>
 *
 * <p>每组先 warm-up，再采样多轮，报告每次操作耗时中位数与四分位距（IQR）。
 * 该基准只用于同机 A/B 趋势，不作为共享机器上的硬门禁。</p>
 */
@Slf4j
public class NfEvolutionBenchmarkTest {

    private static final int WARMUP_ROUNDS = 3;
    private static final int SAMPLE_ROUNDS = 7;

    @Test
    @DisplayName("NF 解析、表达式调用、Java 方法、控制流与 instanceof 基准")
    public void runBenchmarks() {
        Assumptions.assumeTrue(Boolean.getBoolean("nf.benchmark"),
            "设置 -Dnf.benchmark=true 运行 NF 基准");

        String parseScript =
            "import type java.lang.Math\n" +
            "fun add(int a, int b) Integer { return a + b }\n" +
            "Integer i = 0\n" +
            "Integer total = 0\n" +
            "while i < 10 {\n" +
            "    if i % 2 == 0 {\n" +
            "        total = total + add(i, 1)\n" +
            "    } else {\n" +
            "        total = total + Math.max(i, 1)\n" +
            "    }\n" +
            "    i = i + 1\n" +
            "}\n" +
            "export total";

        String javaMethodScript =
            "import type java.lang.Math\n" +
            "Integer i = 0\n" +
            "Integer total = 0\n" +
            "while i < 200 {\n" +
            "    total = total + Math.max(i, 3)\n" +
            "    i = i + 1\n" +
            "}\n" +
            "export total";

        String functionCallScript =
            "fun add(int a, int b) Integer { return a + b }\n" +
            "Integer i = 0\n" +
            "Integer total = 0\n" +
            "while i < 100 {\n" +
            "    total = total + add(i, 1) + add(i, 2) + add(i, 3) + add(i, 4)\n" +
            "    i = i + 1\n" +
            "}\n" +
            "export total";

        String controlFlowScript =
            "Integer total = 0\n" +
            "for i in 1..200 {\n" +
            "    switch i % 3 {\n" +
            "        case 0\n" +
            "            total = total + 1\n" +
            "        case 1\n" +
            "            total = total + 2\n" +
            "        default\n" +
            "            total = total + 3\n" +
            "    }\n" +
            "}\n" +
            "export total";

        String instanceofScript =
            "import type java.lang.String\n" +
            "Integer i = 0\n" +
            "Integer total = 0\n" +
            "while i < 100 {\n" +
            "    if String.valueOf(i) instanceof String {\n" +
            "        total = total + 1\n" +
            "    }\n" +
            "    i = i + 1\n" +
            "}\n" +
            "export total";

        assertEquals(19906, runOnce(javaMethodScript));
        assertEquals(20800, runOnce(functionCallScript));
        assertEquals(401, runOnce(controlFlowScript));
        assertEquals(100, runOnce(instanceofScript));

        System.out.println("NF_BENCHMARK_ENV java.version=" + System.getProperty("java.version")
            + " os=" + System.getProperty("os.name") + " arch=" + System.getProperty("os.arch"));
        System.out.println("NF_BENCHMARK_HEADER workload,median_us,min_us,p25_us,p75_us,max_us,iterations");

        measure("parse", 100, () -> {
            List<SyntaxNode> nodes = NfSynta.buildMainStatement(NfToken.tokens(parseScript));
            assertFalse(nodes.isEmpty());
        });

        measure("execute_function_calls", 20, () -> {
            Object result = NfMain.run(functionCallScript, log, null);
            assertEquals(20800, result);
        });

        measure("execute_java_method", 30, () -> {
            Object result = NfMain.run(javaMethodScript, log, null);
            assertEquals(19906, result);
        });

        measure("execute_control_flow", 20, () -> {
            Object result = NfMain.run(controlFlowScript, log, null);
            assertEquals(401, result);
        });

        measure("execute_instanceof_chain", 20, () -> {
            Object result = NfMain.run(instanceofScript, log, null);
            assertEquals(100, result);
        });

        String setupScript =
            "import type java.lang.Math\n" +
            "fun add(int a, int b) Integer { return a + b }";
        NfProgram setup = NfProgram.compile(setupScript);
        NfContext expressionContext = new NfContext();
        NfRun.prepareContext(expressionContext, log, null);
        try {
            SyntaxNodeFactory.executeAll(setup.getSyntaxNodes(), expressionContext);
            String nfCallExpression = "add(1, 2) + add(3, 4) + add(5, 6) + add(7, 8)";
            String javaMethodExpression = "Math.max(1, 2) + Math.max(3, 4) + Math.max(5, 6) + Math.max(7, 8)";
            String nfCallExpressionLarge = buildCallExpression("add", 16, false);
            String javaMethodExpressionLarge = buildCallExpression("Math.max", 16, true);
            assertEquals(36, ((Number) NfCalculator.arithmetic(nfCallExpression, expressionContext)).intValue());
            assertEquals(20, ((Number) NfCalculator.arithmetic(javaMethodExpression, expressionContext)).intValue());
            assertEquals(288, ((Number) NfCalculator.arithmetic(nfCallExpressionLarge, expressionContext)).intValue());
            assertEquals(152, ((Number) NfCalculator.arithmetic(javaMethodExpressionLarge, expressionContext)).intValue());
            measure("preprocess_nf_calls", 3000, () -> {
                Object result = NfCalculator.arithmetic(nfCallExpression, expressionContext);
                assertEquals(36, ((Number) result).intValue());
            });
            measure("method_resolution", 3000, () -> {
                Object result = NfCalculator.arithmetic(javaMethodExpression, expressionContext);
                assertEquals(20, ((Number) result).intValue());
            });
            measure("preprocess_nf_calls_x16", 2000, () -> {
                Object result = NfCalculator.arithmetic(nfCallExpressionLarge, expressionContext);
                assertEquals(288, ((Number) result).intValue());
            });
            measure("method_resolution_x16", 2000, () -> {
                Object result = NfCalculator.arithmetic(javaMethodExpressionLarge, expressionContext);
                assertEquals(152, ((Number) result).intValue());
            });
        } finally {
            expressionContext.clear();
        }
    }

    private static String buildCallExpression(String functionName, int count, boolean twoArgumentMax) {
        StringBuilder builder = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) {
                builder.append(" + ");
            }
            if (twoArgumentMax) {
                builder.append(functionName).append('(').append(i).append(", ").append(i + 1).append(')');
            } else {
                builder.append(functionName).append('(').append(i).append(", ").append(i + 1).append(')');
            }
        }
        return builder.toString();
    }

    private static int runOnce(String script) {
        Object value = NfMain.run(script, log, null);
        return ((Number) value).intValue();
    }

    private static int sumMax(String script) {
        int total = 0;
        for (int i = 0; i < 200; i++) {
            total += Math.max(i, 3);
        }
        return total;
    }

    private static void measure(String name, int iterations, Runnable action) {
        for (int i = 0; i < WARMUP_ROUNDS; i++) {
            runRound(iterations, action);
        }

        List<Long> perOperationNanos = new ArrayList<>();
        for (int i = 0; i < SAMPLE_ROUNDS; i++) {
            long elapsed = runRound(iterations, action);
            perOperationNanos.add(elapsed / iterations);
        }
        Collections.sort(perOperationNanos);

        long min = perOperationNanos.get(0);
        long p25 = percentile(perOperationNanos, 0.25);
        long median = percentile(perOperationNanos, 0.50);
        long p75 = percentile(perOperationNanos, 0.75);
        long max = perOperationNanos.get(perOperationNanos.size() - 1);

        System.out.println(String.format(Locale.ROOT,
            "NF_BENCHMARK_ROW %s,%.3f,%.3f,%.3f,%.3f,%.3f,%d",
            name, median / 1000.0, min / 1000.0, p25 / 1000.0, p75 / 1000.0, max / 1000.0, iterations));
        log.info("NF benchmark {}: median={}us iqr=[{}, {}]us", name, median / 1000.0, p25 / 1000.0, p75 / 1000.0);
    }

    private static long runRound(int iterations, Runnable action) {
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            action.run();
        }
        return System.nanoTime() - start;
    }

    private static long percentile(List<Long> sortedValues, double percentile) {
        if (sortedValues.size() == 1) {
            return sortedValues.get(0);
        }
        double index = percentile * (sortedValues.size() - 1);
        int lower = (int) Math.floor(index);
        int upper = (int) Math.ceil(index);
        if (lower == upper) {
            return sortedValues.get(lower);
        }
        double weight = index - lower;
        return Math.round(sortedValues.get(lower) * (1 - weight) + sortedValues.get(upper) * weight);
    }
}
