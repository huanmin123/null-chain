package com.gitee.huanminabc.test.nullchain.boundary;

/**
 * NF import task 场景的非任务类探针。
 */
public class NonTaskProbeImportTask {

    static {
        ProbeInitCounter.IMPORT_TASK.incrementAndGet();
    }
}
