package com.gitee.huanminabc.test.nullchain.nf;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * N3 表达式顺序、短路和字符串边界测试探针。
 */
public class NfExpressionProbe {

    private static final AtomicInteger TOUCH_COUNT = new AtomicInteger();
    private static final AtomicInteger HOST_COUNT = new AtomicInteger();
    private static final AtomicInteger CALLBACK_COUNT = new AtomicInteger();
    private static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<String>());

    public static void reset() {
        TOUCH_COUNT.set(0);
        HOST_COUNT.set(0);
        CALLBACK_COUNT.set(0);
        EVENTS.clear();
    }

    public static int touchCount() {
        return TOUCH_COUNT.get();
    }

    public static int hostCount() {
        return HOST_COUNT.get();
    }

    public static int callbackCount() {
        return CALLBACK_COUNT.get();
    }

    public static List<String> events() {
        synchronized (EVENTS) {
            return new ArrayList<>(EVENTS);
        }
    }

    public static boolean touch() {
        TOUCH_COUNT.incrementAndGet();
        EVENTS.add("touch");
        return true;
    }

    public static int mark(String value) {
        EVENTS.add(value);
        return "first".equals(value) ? 1 : 2;
    }

    public static boolean callbackAndTrue() {
        CALLBACK_COUNT.incrementAndGet();
        EVENTS.add("callback");
        return true;
    }

    public static String braced() {
        return "{name}";
    }

    public static String wrap(String value) {
        EVENTS.add("wrap:" + value);
        return "[" + value + "]";
    }

    public static Integer add(Integer a, Integer b) {
        return a + b;
    }

    public static int lookup(String customer) {
        EVENTS.add("lookup:" + customer);
        return 100;
    }

    public static int save(String label, int total) {
        EVENTS.add("save:" + label + ":" + total);
        return total;
    }

    public static boolean eligible(int total) {
        EVENTS.add("eligible:" + total);
        return total > 50;
    }

    public static Map<String, String> bracedMap() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("value", "{name}");
        return values;
    }

    public boolean add(String value) {
        EVENTS.add(value);
        return true;
    }

    public void apply(BooleanSupplier callback) {
        HOST_COUNT.incrementAndGet();
        callback.getAsBoolean();
    }

    /**
     * 深层属性链回调测试载体。NfRun 会复制宿主上下文，因此需要可序列化。
     */
    public static class Holder implements Serializable {
        private static final long serialVersionUID = 1L;

        public final MathBox math = new MathBox();
    }

    public static class MathBox implements Serializable {
        private static final long serialVersionUID = 1L;

        public Integer apply(Function<Integer, Integer> callback) {
            return callback.apply(5);
        }

        public Integer applyWith(Function<Integer, Integer> callback, Integer value) {
            return callback.apply(value);
        }
    }
}
