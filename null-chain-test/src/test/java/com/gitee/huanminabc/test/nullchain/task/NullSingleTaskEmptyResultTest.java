package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.core.NullChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 单任务空结果与失败契约测试。
 */
public class NullSingleTaskEmptyResultTest {

    @BeforeEach
    public void setUp() {
        EmptyListTask.reset();
    }

    @Test
    public void classEntryShouldTreatEmptyCollectionAsSuccessfulEmpty() {
        NullChain<List<String>> chain = Null.of("x").task(EmptyListTask.class);

        assertNull(chain.orElseNull());
        assertEquals(Collections.singletonList("fallback"),
                chain.or(Collections.singletonList("fallback")).get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void nameEntryShouldTreatEmptyCollectionAsSuccessfulEmpty() {
        NullChain<Object> chain = (NullChain<Object>) Null.of("x")
                .task(EmptyListTask.class.getName());

        assertNull(chain.orElseNull());
        assertEquals(Arrays.asList("fallback"),
                chain.or(Arrays.asList("fallback")).get());
    }

    @Test
    public void taskFailureShouldPreserveCauseAndSkipOrdinarySuccessor() {
        NullChain<String> chain = Null.of("x").task(ThrowingTask.class);

        RuntimeException error = assertThrows(RuntimeException.class, chain::get);
        assertTrue(error.getCause() instanceof IllegalStateException, String.valueOf(error.getCause()));
        assertTrue(error.getCause().getMessage().contains("task-boom"), error.getCause().getMessage());
    }
}
