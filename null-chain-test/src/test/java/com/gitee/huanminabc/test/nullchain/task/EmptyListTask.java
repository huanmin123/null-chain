package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 返回空集合的任务，用于验证空结果按成功空状态处理。
 */
public class EmptyListTask implements NullTask<String, List<String>> {
    private static final AtomicInteger RUN_COUNT = new AtomicInteger();

    public static int getRunCount() {
        return RUN_COUNT.get();
    }

    public static void reset() {
        RUN_COUNT.set(0);
    }

    @Override
    public List<String> run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
        RUN_COUNT.incrementAndGet();
        return Collections.emptyList();
    }
}
