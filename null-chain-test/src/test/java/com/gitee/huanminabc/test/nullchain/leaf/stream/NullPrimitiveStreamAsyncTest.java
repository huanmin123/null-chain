package com.gitee.huanminabc.test.nullchain.leaf.stream;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.leaf.stream.NullDoubleStream;
import com.gitee.huanminabc.nullchain.leaf.stream.NullIntStream;
import com.gitee.huanminabc.nullchain.leaf.stream.NullLongStream;
import com.gitee.huanminabc.nullchain.leaf.stream.NullLongStreamBase;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B2-4：基础类型流异步入口明确拒绝，保留同步聚合能力。
 */
public class NullPrimitiveStreamAsyncTest {

    private static final List<Integer> INT_VALUES = Arrays.asList(1, 2);
    private static final List<Long> LONG_VALUES = Arrays.asList(1L, 2L);
    private static final List<Double> DOUBLE_VALUES = Arrays.asList(1.0, 2.0);

    @Test
    public void intStreamAsyncShouldRejectWithoutConsumingStream() {
        NullIntStream stream = Null.ofStream(INT_VALUES).mapToInt(Integer::intValue);

        NullChainException asyncError = assertThrows(NullChainException.class, stream::async);
        assertTrue(asyncError.getMessage().contains("async"), asyncError.getMessage());
        NullChainException namedError = assertThrows(NullChainException.class, () -> stream.async("pool"));
        assertTrue(namedError.getMessage().contains("async"), namedError.getMessage());

        assertEquals(3, stream.sum(), "拒绝异步后原流仍可同步终结");
    }

    @Test
    public void doubleStreamAsyncShouldRejectWithoutConsumingStream() {
        NullDoubleStream stream = Null.ofStream(DOUBLE_VALUES).mapToDouble(Double::doubleValue);

        NullChainException asyncError = assertThrows(NullChainException.class, stream::async);
        assertTrue(asyncError.getMessage().contains("async"), asyncError.getMessage());
        assertThrows(NullChainException.class, () -> stream.async("pool"));

        assertEquals(3.0, stream.sum(), "拒绝异步后原流仍可同步终结");
    }

    @Test
    public void longStreamInterfaceShouldNotDeclareAsyncButImplementationShouldReject() throws Exception {
        assertThrows(NoSuchMethodException.class, () -> NullLongStream.class.getMethod("async"));
        assertThrows(NoSuchMethodException.class, () -> NullLongStream.class.getMethod("async", String.class));

        NullLongStreamBase stream = (NullLongStreamBase) Null.ofStream(LONG_VALUES).mapToLong(Long::longValue);
        NullChainException asyncError = assertThrows(NullChainException.class, stream::async);
        assertTrue(asyncError.getMessage().contains("async"), asyncError.getMessage());
        assertThrows(NullChainException.class, () -> stream.async("pool"));

        assertEquals(3L, stream.sum(), "拒绝异步后原流仍可同步终结");
    }

    @Test
    public void primitiveStreamsShouldAggregateAsynchronouslyOnCallerExecutor() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Integer> intSum = CompletableFuture.supplyAsync(
                    () -> Null.ofStream(INT_VALUES).mapToInt(Integer::intValue).sum(), executor);
            CompletableFuture<Long> longSum = CompletableFuture.supplyAsync(
                    () -> Null.ofStream(LONG_VALUES).mapToLong(Long::longValue).sum(), executor);
            CompletableFuture<Double> doubleSum = CompletableFuture.supplyAsync(
                    () -> Null.ofStream(DOUBLE_VALUES).mapToDouble(Double::doubleValue).sum(), executor);

            assertEquals(Integer.valueOf(3), intSum.get(2, TimeUnit.SECONDS));
            assertEquals(Long.valueOf(3L), longSum.get(2, TimeUnit.SECONDS));
            assertEquals(Double.valueOf(3.0), doubleSum.get(2, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }
}
