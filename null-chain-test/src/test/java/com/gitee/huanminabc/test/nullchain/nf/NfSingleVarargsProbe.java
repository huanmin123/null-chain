package com.gitee.huanminabc.test.nullchain.nf;

/**
 * 单一可变参数方法测试探针。
 */
public final class NfSingleVarargsProbe {

    private NfSingleVarargsProbe() {
    }

    public static String sum(int... values) {
        int total = 0;
        for (int value : values) {
            total += value;
        }
        return "sum" + total;
    }
}
