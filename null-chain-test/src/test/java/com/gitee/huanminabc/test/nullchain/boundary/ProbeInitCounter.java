package com.gitee.huanminabc.test.nullchain.boundary;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 非任务类探针的静态初始化计数。计数器独立于探针类，读取计数器不会初始化探针。
 */
public final class ProbeInitCounter {

    public static final AtomicInteger LOAD_BY_NAME = new AtomicInteger();
    public static final AtomicInteger GROUP_TASK = new AtomicInteger();
    public static final AtomicInteger IMPORT_TASK = new AtomicInteger();

    private ProbeInitCounter() {
    }

    public static void reset() {
        LOAD_BY_NAME.set(0);
        GROUP_TASK.set(0);
        IMPORT_TASK.set(0);
    }
}
