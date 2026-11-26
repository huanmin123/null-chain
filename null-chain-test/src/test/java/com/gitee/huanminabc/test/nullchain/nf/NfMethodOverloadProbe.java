package com.gitee.huanminabc.test.nullchain.nf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 方法选择缓存测试用探针：覆盖重载、可变参数、静态/实例调用和继承。
 */
public class NfMethodOverloadProbe {

    private static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<String>());

    public static void reset() {
        EVENTS.clear();
    }

    public static List<String> events() {
        synchronized (EVENTS) {
            return new ArrayList<>(EVENTS);
        }
    }

    public static String overload(int value) {
        return record("int");
    }

    public static String overload(Integer value) {
        return record("Integer");
    }

    public static String overload(String value) {
        return record("String");
    }

    public static String overload(Object value) {
        return record("Object");
    }

    public static String varargs(String prefix, int... values) {
        return record(prefix + ":int" + values.length);
    }

    public static String varargs(String prefix, String... values) {
        return record(prefix + ":str" + values.length);
    }

    public String instance(int value) {
        return record("int");
    }

    public String instance(String value) {
        return record("String");
    }

    public String instanceVarargs(int... values) {
        return record("instance:int" + values.length);
    }

    private static String record(String value) {
        EVENTS.add(value);
        return value;
    }
}
