package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.nullchain.common.NullType;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 用于验证必填/可选参数校验的任务。
 */
public class RequiredParamTask implements NullTask<String, String> {

    public static final AtomicInteger INIT_COUNT = new AtomicInteger();
    public static final AtomicInteger RUN_COUNT = new AtomicInteger();

    public static void reset() {
        INIT_COUNT.set(0);
        RUN_COUNT.set(0);
    }

    @Override
    public NullType checkTypeParams() {
        return NullType.params(1,
                NullType.of("required", String.class),
                NullType.of("optional", "default-value", String.class));
    }

    @Override
    public void init(String preValue, NullChain<?>[] params, Map<String, Object> context) {
        INIT_COUNT.incrementAndGet();
    }

    @Override
    public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
        RUN_COUNT.incrementAndGet();
        return context.get("required") + ":" + context.get("optional");
    }
}
