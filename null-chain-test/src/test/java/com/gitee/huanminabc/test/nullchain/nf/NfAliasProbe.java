package com.gitee.huanminabc.test.nullchain.nf;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * B5-9 测试用探针：记录被导入脚本顶层的执行次数。
 */
public final class NfAliasProbe {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private NfAliasProbe() {
    }

    public static void reset() {
        COUNTER.set(0);
    }

    public static int increment() {
        return COUNTER.incrementAndGet();
    }

    public static int count() {
        return COUNTER.get();
    }
}
