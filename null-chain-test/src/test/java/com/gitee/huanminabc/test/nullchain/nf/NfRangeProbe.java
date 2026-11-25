package com.gitee.huanminabc.test.nullchain.nf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * B5-8 测试用探针：记录范围循环变量的实际类型和值。
 */
public final class NfRangeProbe {

    private static final List<String> VALUES = Collections.synchronizedList(new ArrayList<String>());

    private NfRangeProbe() {
    }

    public static void reset() {
        VALUES.clear();
    }

    public static void add(Object value) {
        if (value == null) {
            VALUES.add("null");
        } else {
            VALUES.add(value.getClass().getSimpleName() + ":" + value);
        }
    }

    public static List<String> values() {
        synchronized (VALUES) {
            return new ArrayList<>(VALUES);
        }
    }
}
