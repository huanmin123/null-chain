package com.gitee.huanminabc.test.nullchain.leaf.stream;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.leaf.stream.NullStream;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B4-1：对象流单次映射、flatMap 展开与同一管线单次消费。
 */
public class NullStreamMappingTest {

    @Test
    public void mapShouldCallMapperOncePerElement() {
        AtomicInteger calls = new AtomicInteger();
        List<Integer> result = Null.ofStream(Arrays.asList(1, 2, 3))
                .map(value -> {
                    calls.incrementAndGet();
                    return value + 1;
                })
                .collect(Collectors.toList());

        assertEquals(Arrays.asList(2, 3, 4), result);
        assertEquals(3, calls.get(), "每个元素只能调用一次 mapper");
    }

    @Test
    public void mapShouldExcludeNullResultsAndKeepFilterIndependent() {
        List<Integer> mapped = Null.ofStream(Arrays.asList(1, 2, 3))
                .map(value -> value == 2 ? null : value * 10)
                .collect(Collectors.toList());
        assertEquals(Arrays.asList(10, 30), mapped);

        List<Integer> filtered = Null.ofStream(Arrays.asList(1, 2, 3, 4))
                .filter(value -> value % 2 == 0)
                .collect(Collectors.toList());
        assertEquals(Arrays.asList(2, 4), filtered);
    }

    @Test
    public void flatMapShouldUnwrapNullStreams() {
        List<Integer> result = Null.ofStream(Arrays.asList(1, 2))
                .flatMap(value -> Null.ofStream(Arrays.asList(value, value * 10)))
                .collect(Collectors.toList());

        assertEquals(Arrays.asList(1, 10, 2, 20), result);
    }

    @Test
    public void flatMapShouldTreatNullAndEmptyWrappersAsEmpty() {
        List<Integer> result = Null.ofStream(Arrays.asList(1, 2, 3))
                .flatMap(value -> {
                    if (value == 1) {
                        return null;
                    }
                    if (value == 2) {
                        return Null.ofStream(Arrays.<Integer>asList());
                    }
                    return Null.ofStream(Arrays.asList(30));
                })
                .collect(Collectors.toList());

        assertEquals(Arrays.asList(30), result);
    }

    @Test
    public void derivedWrapperShouldFailBeforeRerunningUserFunction() {
        AtomicInteger calls = new AtomicInteger();
        NullStream<Integer> stream = Null.ofStream(Stream.of(1, 2, 3));
        NullStream<Integer> derived = stream.map(value -> {
            calls.incrementAndGet();
            return value;
        });

        assertEquals(3L, derived.count());
        assertEquals(3, calls.get());

        NullChainException error = assertThrows(NullChainException.class,
                () -> stream.collect(Collectors.toList()));
        assertTrue(error.getCause() instanceof IllegalStateException, String.valueOf(error.getCause()));
        assertEquals(3, calls.get(), "第二次消费应在用户函数重跑前失败");

        NullChainException derivedError = assertThrows(NullChainException.class,
                () -> derived.collect(Collectors.toList()));
        assertTrue(derivedError.getCause() instanceof IllegalStateException, String.valueOf(derivedError.getCause()));
        assertEquals(3, calls.get(), "分出的包装第二次消费同样不应重跑用户函数");
    }

    @Test
    public void sameCollectionShouldCreateIndependentConsumableStreams() {
        List<Integer> source = Arrays.asList(1, 2, 3);

        assertEquals(3L, Null.ofStream(source).count());
        assertEquals(3L, Null.ofStream(source).count());
    }

    @Test
    public void findFirstResultChainShouldBeRepeatable() {
        AtomicInteger consumed = new AtomicInteger();
        NullChain<Integer> first = Null.ofStream(Stream.of(5, 6, 7).peek(value -> consumed.incrementAndGet()))
                .findFirst();

        assertEquals(Integer.valueOf(5), first.get());
        assertEquals(1, consumed.get());
        assertEquals(Integer.valueOf(5), first.get(), "普通结果链应返回缓存结果而不是重跑流");
        assertEquals(1, consumed.get(), "重复 get 不应再次消费流");
    }

    @Test
    public void emptyStreamShouldKeepEmptyContract() {
        List<Integer> result = Null.ofStream(Arrays.<Integer>asList())
                .map(value -> value + 1)
                .collect(Collectors.toList());
        assertEquals(0, result.size());

        assertThrows(NullChainException.class, () -> Null.ofStream(Arrays.asList(1, 2))
                .map(null)
                .collect(Collectors.toList()));
    }
}
