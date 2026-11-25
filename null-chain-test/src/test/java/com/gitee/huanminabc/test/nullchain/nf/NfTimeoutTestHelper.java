package com.gitee.huanminabc.test.nullchain.nf;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * NF 超时边界测试辅助类。
 *
 * <p>用于验证协作式超时检查不会抢占正在执行的同步 Java 调用。</p>
 */
public final class NfTimeoutTestHelper {

    private static final AtomicBoolean COMPLETED = new AtomicBoolean(false);
    private static volatile long elapsedMillis;

    private NfTimeoutTestHelper() {
    }

    public static void reset() {
        COMPLETED.set(false);
        elapsedMillis = 0L;
    }

    /**
     * 模拟不可被 NF 超时检查抢占的同步 Java 调用。
     */
    public static Boolean sleepAndMark(Integer sleepMillis) throws InterruptedException {
        long start = System.nanoTime();
        Thread.sleep(sleepMillis);
        elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        COMPLETED.set(true);
        return Boolean.TRUE;
    }

    public static boolean isCompleted() {
        return COMPLETED.get();
    }

    public static long elapsedMillis() {
        return elapsedMillis;
    }
}
