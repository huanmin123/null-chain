package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfRun;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Date;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * NF 执行前上下文值复制测试。
 *
 * <p>验证每个顶层绑定在执行前获得独立副本，包括根 Date、$params 内的 Date、
 * 嵌套可变 DTO、共享引用、并行执行，以及不可复制值在脚本运行前的失败行为。</p>
 */
public class NfContextSnapshotTest {

    private static final String HELPER_IMPORT =
        "import type com.gitee.huanminabc.test.nullchain.nf.NfSnapshotTestHelper\n";

    @Test
    public void testPreValueRootDateIsCopied() {
        Date original = new Date(1000L);
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("$preValue", original);

        String script = HELPER_IMPORT
            + "NfSnapshotTestHelper.setTime($preValue, 777)\n"
            + "export NfSnapshotTestHelper.timeOf($preValue)";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals(777L, ((Number) result).longValue());
        assertEquals(1000L, original.getTime(), "脚本修改的应是副本，原 Date 不应改变");
    }

    @Test
    public void testDateInsideParamsArrayIsCopied() {
        Date original = new Date(2000L);
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("$params", new Object[]{original, "extra"});

        String script = HELPER_IMPORT
            + "Object target = NfSnapshotTestHelper.first($params)\n"
            + "NfSnapshotTestHelper.setTime(target, 888)\n"
            + "export NfSnapshotTestHelper.timeOf(target)";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals(888L, ((Number) result).longValue());
        assertEquals(2000L, original.getTime(), "$params 数组应整体复制，原 Date 不应改变");
    }

    @Test
    public void testNestedMutableDtoIsCopied() {
        NfSnapshotMutableDto original = new NfSnapshotMutableDto();
        original.setAge(10);
        original.setCreatedAt(new Date(3000L));
        original.getTags().add("a");

        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("dto", original);

        String script = HELPER_IMPORT
            + "NfSnapshotTestHelper.mutateDto(dto, 99, 4444)\n"
            + "export NfSnapshotTestHelper.dtoSummary(dto)";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals("99|4444|[a, copy]", result);
        assertEquals(Integer.valueOf(10), original.getAge(), "原 DTO 的字段不应被修改");
        assertEquals(3000L, original.getCreatedAt().getTime(), "原 DTO 内的 Date 不应被修改");
        assertEquals(1, original.getTags().size(), "原 DTO 内的集合不应被修改");
        assertEquals("a", original.getTags().get(0));
    }

    @Test
    public void testTwoBindingsToSameObjectGetIndependentCopies() {
        Date shared = new Date(5000L);
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("a", shared);
        mainSystemContext.put("b", shared);

        String script = HELPER_IMPORT
            + "Boolean same = NfSnapshotTestHelper.sameInstance(a, b)\n"
            + "NfSnapshotTestHelper.setTime(a, 6000)\n"
            + "Object aTime = NfSnapshotTestHelper.timeOf(a)\n"
            + "Object bTime = NfSnapshotTestHelper.timeOf(b)\n"
            + "export NfSnapshotTestHelper.describe(same, aTime, bTime)";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals("false|6000|5000", result, "两个顶层绑定应分别获得互不影响的副本");
        assertEquals(5000L, shared.getTime(), "原对象不应被任一绑定的副本修改");
    }

    @Test
    public void testSharedReferenceInsideSingleGraphStaysShared() {
        Date shared = new Date(7000L);
        NfSnapshotNestedHolder original = new NfSnapshotNestedHolder();
        original.setLeft(shared);
        original.setRight(shared);

        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("holder", original);

        String script = HELPER_IMPORT
            + "Boolean same = NfSnapshotTestHelper.nestedSharesReference(holder)\n"
            + "NfSnapshotTestHelper.mutateNestedLeft(holder, 7100)\n"
            + "Object rightTime = NfSnapshotTestHelper.nestedRightTime(holder)\n"
            + "export NfSnapshotTestHelper.describe(same, rightTime)";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals("true|7100", result, "同一对象图内的共享引用在复制后应仍指向同一副本");
        assertEquals(7000L, shared.getTime(), "原对象图中的 Date 不应被修改");
        assertTrue(original.getLeft() == original.getRight(), "原对象图的引用关系不应被改变");
    }

    @Test
    public void testUnreferencedNonSerializableValueFailsBeforeExecution() {
        NfSnapshotTestHelper.resetSideEffects();
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("bad", new NfSnapshotNotSerializable(5));

        String script = HELPER_IMPORT
            + "NfSnapshotTestHelper.sideEffect()\n"
            + "export 1";

        NfException exception = assertThrows(NfException.class,
            () -> NfMain.run(script, null, mainSystemContext));

        assertTrue(exception.getMessage().contains("bad"), "错误消息应包含变量名，实际: " + exception.getMessage());
        assertNotNull(exception.getCause(), "应保留原始复制异常作为 cause");
        assertTrue(exception.getCause() instanceof RuntimeException);
        assertTrue(exception.getCause().getMessage().contains("序列化"),
            "cause 应说明对象不可序列化，实际: " + exception.getCause().getMessage());
        assertEquals(0, NfSnapshotTestHelper.sideEffectCount(), "脚本不应开始执行");
    }

    @Test
    public void testPrepareFailureKeepsContextReusable() {
        NfContext context = new NfContext();
        Map<String, Object> badSystemContext = new HashMap<>();
        badSystemContext.put("bad", new NfSnapshotNotSerializable(1));
        List<SyntaxNode> syntaxNodes = NfSynta.buildMainStatement(NfToken.tokens("export 1"));

        assertThrows(NfException.class, () -> NfRun.run(syntaxNodes, context, null, badSystemContext));

        assertEquals(0, context.getExecutionDepth(), "准备失败后不应残留 executionDepth");
        assertEquals(0L, context.getExecutionStartTime(), "准备失败后不应残留开始时间");
        assertNull(context.getMainScopeId(), "准备失败后应恢复主作用域标识");
        assertNull(context.getCurrentScopeId(), "准备失败后应恢复当前作用域标识");

        assertEquals(1, NfRun.run(syntaxNodes, context, null, null), "同一上下文应可继续执行正常脚本");
    }

    @Test
    public void testParallelRunsIsolateSharedPreValue() throws Exception {
        Date shared = new Date(8000L);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        try {
            Callable<Long> first = () -> {
                startLatch.await();
                return runSetTimeOnPreValue(shared, 8100);
            };
            Callable<Long> second = () -> {
                startLatch.await();
                return runSetTimeOnPreValue(shared, 8200);
            };

            Future<Long> firstFuture = executor.submit(first);
            Future<Long> secondFuture = executor.submit(second);
            startLatch.countDown();

            assertEquals(8100L, firstFuture.get(10, TimeUnit.SECONDS).longValue());
            assertEquals(8200L, secondFuture.get(10, TimeUnit.SECONDS).longValue());
            assertEquals(8000L, shared.getTime(), "并行执行时共享的原对象不应被任一脚本修改");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testNormalValuesAndScriptResultRemainUnchanged() {
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("name", "nf");
        mainSystemContext.put("count", 3);
        mainSystemContext.put("day", LocalDate.of(2026, 11, 25));
        mainSystemContext.put("amount", new BigDecimal("1.5"));

        String script = "Integer total = count + 3\n"
            + "export name + total";

        Object result = NfMain.run(script, null, mainSystemContext);

        assertEquals("nf6", result);
        assertEquals("nf", mainSystemContext.get("name"));
        assertEquals(3, mainSystemContext.get("count"));
        assertFalse(mainSystemContext.containsKey("total"));
    }

    private static long runSetTimeOnPreValue(Date shared, int millis) {
        Map<String, Object> mainSystemContext = new HashMap<>();
        mainSystemContext.put("$preValue", shared);
        String script = HELPER_IMPORT
            + "NfSnapshotTestHelper.setTime($preValue, " + millis + ")\n"
            + "export NfSnapshotTestHelper.timeOf($preValue)";
        Object result = NfMain.run(script, null, mainSystemContext);
        return ((Number) result).longValue();
    }
}
