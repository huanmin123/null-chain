package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;

import java.util.Map;

/**
 * 抛出业务异常的任务，用于验证失败原因可见。
 */
public class ThrowingTask implements NullTask<String, String> {
    @Override
    public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
        throw new IllegalStateException("task-boom");
    }
}
