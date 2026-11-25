package com.gitee.huanminabc.test.nullchain.boundary;

/**
 * NullGroupTask.task(String) 场景的非任务类探针。
 */
public class NonTaskProbeGroupTask {

    static {
        ProbeInitCounter.GROUP_TASK.incrementAndGet();
    }
}
