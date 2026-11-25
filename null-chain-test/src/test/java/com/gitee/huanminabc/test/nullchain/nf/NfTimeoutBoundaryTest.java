package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfTimeoutException;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * NF 超时边界测试。
 *
 * <p>覆盖默认超时配置、直接入口与链入口的超时异常类型，以及协作式检查不抢占
 * 同步 Java 调用的边界。所有修改全局超时的用例都在 finally 中恢复原值。</p>
 */
public class NfTimeoutBoundaryTest {

    @Test
    public void testDefaultGlobalTimeoutIsFiveMinutes() {
        long original = NfContext.getGlobalTimeout();
        try {
            assertEquals(300000L, original, "默认超时时间应为 5 分钟");
            assertEquals(300000L, NfContext.getGlobalTimeout());
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    public void testGlobalTimeoutRejectsNonPositiveValues() {
        long original = NfContext.getGlobalTimeout();
        try {
            assertThrows(IllegalArgumentException.class, () -> NfContext.setGlobalTimeout(0));
            assertThrows(IllegalArgumentException.class, () -> NfContext.setGlobalTimeout(-1L));
            assertEquals(original, NfContext.getGlobalTimeout(), "非法配置不应改变当前超时时间");
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    public void testDirectEntryWhileLoopTimesOut() {
        long original = NfContext.getGlobalTimeout();
        try {
            NfContext.setGlobalTimeout(50);
            String script = "Integer i = 0\n"
                + "while i < 1000000 {\n"
                + "    i = i + 1\n"
                + "}\n"
                + "export i";

            NfTimeoutException exception = assertThrows(NfTimeoutException.class,
                () -> NfMain.run(script, null, null));
            assertTrue(exception.getMessage().contains("超时"), "超时异常消息应说明超时原因");
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    public void testLambdaBodyTimeoutReachesDirectEntryAsTimeoutException() {
        long original = NfContext.getGlobalTimeout();
        try {
            NfContext.setGlobalTimeout(50);
            String script = "import type com.gitee.huanminabc.test.nullchain.nf.LambdaTestUtils\n"
                + "Fun<Integer : Integer> loop = (x) -> {\n"
                + "    Integer i = 0\n"
                + "    while i < 1000000 {\n"
                + "        i = i + 1\n"
                + "    }\n"
                + "    return i\n"
                + "}\n"
                + "Integer result = LambdaTestUtils.applyFunction(loop, 1)\n"
                + "export result";

            assertThrows(NfTimeoutException.class, () -> NfMain.run(script, null, null));
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    public void testChainEntryKeepsTimeoutAsCause() {
        long original = NfContext.getGlobalTimeout();
        try {
            NfContext.setGlobalTimeout(50);
            String script = "Integer i = 0\n"
                + "while i < 1000000 {\n"
                + "    i = i + 1\n"
                + "}\n"
                + "export i";

            NullChainException exception = assertThrows(NullChainException.class,
                () -> Null.of("input").nfTask(script).get());
            assertTrue(hasCause(exception, NfTimeoutException.class),
                "链入口异常应保留 NfTimeoutException cause，实际异常链: " + describeCauseChain(exception));
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    @Test
    public void testSynchronousJavaCallIsNotPreempted() {
        long original = NfContext.getGlobalTimeout();
        NfTimeoutTestHelper.reset();
        try {
            NfContext.setGlobalTimeout(50);
            String script = "import type com.gitee.huanminabc.test.nullchain.nf.NfTimeoutTestHelper\n"
                + "NfTimeoutTestHelper.sleepAndMark(180)\n"
                + "Integer i = 0\n"
                + "while i < 100000 {\n"
                + "    i = i + 1\n"
                + "}\n"
                + "export i";

            assertThrows(NfTimeoutException.class, () -> NfMain.run(script, null, null));
            assertTrue(NfTimeoutTestHelper.isCompleted(), "同步 Java 调用应完整执行后才触发超时检查");
            assertTrue(NfTimeoutTestHelper.elapsedMillis() >= 150L, "同步 Java 调用不应被提前中断");
        } finally {
            NfContext.setGlobalTimeout(original);
        }
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        Throwable current = throwable;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String describeCauseChain(Throwable throwable) {
        StringBuilder builder = new StringBuilder();
        Throwable current = throwable;
        while (current != null) {
            if (builder.length() > 0) {
                builder.append(" -> ");
            }
            builder.append(current.getClass().getName()).append('(').append(current.getMessage()).append(')');
            current = current.getCause();
        }
        return builder.toString();
    }
}
