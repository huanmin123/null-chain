package com.gitee.huanminabc.test.nullchain.boundary;

/**
 * loadTaskByName 场景的非任务类探针。
 */
public class NonTaskProbeLoadByName {

    static {
        ProbeInitCounter.LOAD_BY_NAME.incrementAndGet();
    }
}
