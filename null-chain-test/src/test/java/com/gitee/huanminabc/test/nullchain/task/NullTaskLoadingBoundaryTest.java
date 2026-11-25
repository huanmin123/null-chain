package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullGroupTask;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.syntaxNode.linenode.ImportSyntaxNode;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.task.NullTaskFactory;
import com.gitee.huanminabc.nullchain.tool.object.DeserializeTool;
import com.gitee.huanminabc.nullchain.tool.object.SerializeTool;
import com.gitee.huanminabc.test.nullchain.boundary.NonTaskProbeGroupTask;
import com.gitee.huanminabc.test.nullchain.boundary.NonTaskProbeImportTask;
import com.gitee.huanminabc.test.nullchain.boundary.NonTaskProbeLoadByName;
import com.gitee.huanminabc.test.nullchain.boundary.ProbeInitCounter;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.implementation.FixedValue;
import net.bytebuddy.implementation.StubMethod;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InvalidClassException;
import java.io.ObjectOutputStream;
import java.io.StreamCorruptedException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B5-2：反序列化与动态任务加载边界。
 */
public class NullTaskLoadingBoundaryTest {

    @BeforeEach
    public void resetProbeCounters() {
        ProbeInitCounter.reset();
    }

    // ========== 反序列化边界 ==========

    @Test
    public void deserializeTrustedPayloadRoundTrips() throws Exception {
        Map<String, Object> serializeContext = new HashMap<>();
        serializeContext.put("open", false);
        byte[] data = new SerializeTool().run("payload", new NullChain<?>[0], serializeContext);

        Object result = new DeserializeTool().run(data, new NullChain<?>[0], new HashMap<String, Object>());

        assertEquals("payload", result);
    }

    @Test
    public void deserializeBadBytesKeepsOriginalFailure() {
        byte[] invalidHeader = {(byte) 0xAC, (byte) 0xED, 0x00, 0x01};
        Exception error = assertThrows(Exception.class,
                () -> new DeserializeTool().run(invalidHeader, new NullChain<?>[0], new HashMap<String, Object>()));

        assertTrue(error instanceof StreamCorruptedException, String.valueOf(error));
    }

    @Test
    public void jvmGlobalFilterRejectsHashMapPayload() throws Exception {
        Assumptions.assumeTrue(System.getProperty("jdk.serialFilter") != null,
                "需要显式设置 jdk.serialFilter 才验证 JVM 全局过滤策略");

        byte[] data = serialize(new HashMap<String, String>());
        InvalidClassException error = assertThrows(InvalidClassException.class,
                () -> new DeserializeTool().run(data, new NullChain<?>[0], new HashMap<String, Object>()));

        assertTrue(error.getMessage() != null && error.getMessage().contains("REJECTED"), error.getMessage());
    }

    // ========== 非任务类型与静态初始化 ==========

    @Test
    public void loadTaskByNameRejectsNonTaskWithoutInitializing() {
        NullChainException error = assertThrows(NullChainException.class,
                () -> NullTaskFactory.loadTaskByName(NonTaskProbeLoadByName.class.getName()));

        assertEquals(0, ProbeInitCounter.LOAD_BY_NAME.get(), "类型校验失败前不应初始化目标类");
        assertTrue(hasCause(error, ClassCastException.class), causeChain(error));
    }

    @Test
    public void groupTaskRejectsNonTaskWithoutInitializing() {
        NullChainException error = assertThrows(NullChainException.class,
                () -> NullGroupTask.task(NonTaskProbeGroupTask.class.getName()));

        assertEquals(0, ProbeInitCounter.GROUP_TASK.get(), "类型校验失败前不应初始化目标类");
        assertTrue(hasCause(error, ClassCastException.class), causeChain(error));
    }

    @Test
    public void nfImportTaskRejectsNonTaskWithoutInitializing() {
        String script = "import task " + NonTaskProbeImportTask.class.getName() + " as probe\n"
                + "Integer a = 1\n"
                + "export a\n";

        NfException error = assertThrows(NfException.class,
                () -> NfSynta.buildMainStatement(NfToken.tokens(script)));

        assertEquals(0, ProbeInitCounter.IMPORT_TASK.get(), "类型校验失败前不应初始化目标类");
        assertTrue(hasCause(error, ClassCastException.class), causeChain(error));
    }

    @Test
    public void nfImportTaskRunBranchRejectsNonTaskWithoutLeavingAlias() {
        ImportSyntaxNode importNode = new ImportSyntaxNode(SyntaxNodeType.IMPORT_EXP);
        importNode.setImportType(ImportSyntaxNode.ImportType.TASK);
        importNode.setClassPath(NonTaskProbeImportTask.class.getName());
        importNode.setName("probe");
        importNode.setLine(1);
        NfContext context = new NfContext();

        NfException error = assertThrows(NfException.class, () -> importNode.run(context, importNode));

        assertEquals(0, ProbeInitCounter.IMPORT_TASK.get(), "类型校验失败前不应初始化目标类");
        assertTrue(hasCause(error, ClassCastException.class), causeChain(error));
        assertNull(context.getTask("probe"), "注册失败不得留下任务别名");
    }

    // ========== 字节码加载 ==========

    @Test
    public void validTaskBytesLoadAndExecute() {
        String name = generatedName("ValidTask");
        NullTaskFactory.loadTaskClass(name, taskBytes(name, "generated"));

        assertNotNull(NullTaskFactory.getTask(name));
        assertEquals("generated", Null.of("x").task(name).get());
    }

    @Test
    public void validTaskBytesReplaceExistingDynamicTask() {
        String name = generatedName("ReplacedTask");
        NullTaskFactory.loadTaskClass(name, taskBytes(name, "first"));
        NullTaskFactory.loadTaskClass(name, taskBytes(name, "second"));

        assertEquals("second", Null.of("x").task(name).get());
    }

    @Test
    public void validTaskBytesReplaceManualRegistration() {
        String name = ManualReplacementTask.class.getName();
        NullTaskFactory.__registerTask__(new ManualReplacementTask());
        assertEquals("manual", Null.of("x").task(name).get());

        NullTaskFactory.loadTaskClass(name, taskBytes(name, "dynamic"));

        assertNotNull(NullTaskFactory.getTask(name));
        assertEquals("dynamic", Null.of("x").task(name).get());
    }

    @Test
    public void nonTaskBytesDoNotReplaceExistingRegistration() {
        String name = generatedName("NonTaskBytes");
        NullTaskFactory.loadTaskClass(name, taskBytes(name, "old"));

        byte[] nonTaskBytes = new ByteBuddy()
                .subclass(Object.class)
                .name(name)
                .modifiers(java.lang.reflect.Modifier.PUBLIC)
                .make()
                .getBytes();

        NullChainException error = assertThrows(NullChainException.class,
                () -> NullTaskFactory.loadTaskClass(name, nonTaskBytes));

        assertTrue(hasCause(error, ClassCastException.class), causeChain(error));
        assertNotNull(NullTaskFactory.getTask(name));
        assertEquals("old", Null.of("x").task(name).get());
    }

    @Test
    public void throwingConstructorBytesDoNotReplaceExistingRegistration() {
        String name = generatedName("ThrowingConstructorTask");
        NullTaskFactory.loadTaskClass(name, taskBytes(name, "old"));

        byte[] bytes = new ByteBuddy()
                .subclass(ThrowingConstructorParent.class)
                .name(name)
                .modifiers(java.lang.reflect.Modifier.PUBLIC)
                .implement(NullTask.class)
                .method(named("run")).intercept(StubMethod.INSTANCE)
                .make()
                .getBytes();

        NullChainException error = assertThrows(NullChainException.class,
                () -> NullTaskFactory.loadTaskClass(name, bytes));

        assertTrue(hasCause(error, IllegalStateException.class), causeChain(error));
        assertNotNull(NullTaskFactory.getTask(name));
        assertEquals("old", Null.of("x").task(name).get());
    }

    @Test
    public void loadTaskClassFromPathDoesNotSwallowFailures() throws Exception {
        String name = generatedName("BadPathTask");
        File temp = File.createTempFile("null-chain-bad-task", ".class");
        try {
            Files.write(temp.toPath(), new byte[]{1, 2, 3, 4});

            NullChainException error = assertThrows(NullChainException.class,
                    () -> NullTaskFactory.loadTaskClass(name, temp.getAbsolutePath()));

            assertNotNull(error.getCause(), "读取/定义失败必须保留 cause");
            assertNull(NullTaskFactory.getTask(name));
        } finally {
            temp.delete();
        }
    }

    // ========== 并发注册 ==========

    @Test
    public void concurrentLoadTaskByNameReturnsSingleInstance() throws Exception {
        String name = ConcurrentLoadableTask.class.getName();
        assertNull(NullTaskFactory.getTask(name), "测试前该任务不应被注册");

        int threadCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<NullTask>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threadCount; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return NullTaskFactory.loadTaskByName(name);
                }));
            }
            start.countDown();

            NullTask first = futures.get(0).get(10, TimeUnit.SECONDS);
            assertNotNull(first);
            for (Future<NullTask> future : futures) {
                assertSame(first, future.get(10, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // ========== 测试辅助 ==========

    private static byte[] taskBytes(String name, String returnValue) {
        return new ByteBuddy()
                .subclass(Object.class)
                .name(name)
                .modifiers(java.lang.reflect.Modifier.PUBLIC)
                .implement(NullTask.class)
                .method(named("run")).intercept(FixedValue.value(returnValue))
                .make()
                .getBytes();
    }

    private static byte[] serialize(Object value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(output)) {
            oos.writeObject(value);
        }
        return output.toByteArray();
    }

    private static String generatedName(String simpleName) {
        return "com.gitee.huanminabc.test.nullchain.boundary.generated."
                + simpleName + "_" + System.nanoTime();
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

    private static String causeChain(Throwable throwable) {
        StringBuilder builder = new StringBuilder();
        Throwable current = throwable;
        while (current != null) {
            if (builder.length() > 0) {
                builder.append(" <- ");
            }
            builder.append(current.getClass().getName()).append(": ").append(current.getMessage());
            current = current.getCause();
        }
        return builder.toString();
    }

    /**
     * 构造器抛异常的父类，用于生成"构造器失败"的动态任务字节。
     */
    public static class ThrowingConstructorParent {
        public ThrowingConstructorParent() {
            throw new IllegalStateException("ctor-boom");
        }
    }

    /**
     * 并发加载测试使用的任务类。
     */
    public static class ConcurrentLoadableTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            return "concurrent";
        }
    }

    /**
     * 手动注册后被字节码热替换的测试任务。
     */
    public static class ManualReplacementTask implements NullTask<Object, String> {
        @Override
        public String run(Object preValue, NullChain<?>[] params, Map<String, Object> context) {
            return "manual";
        }
    }
}
