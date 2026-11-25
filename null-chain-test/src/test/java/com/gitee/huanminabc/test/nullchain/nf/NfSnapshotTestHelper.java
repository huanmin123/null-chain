package com.gitee.huanminabc.test.nullchain.nf;

import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * NF 上下文复制测试辅助类。
 *
 * <p>提供静态方法供 NF 脚本通过 {@code import type} 调用，用于观察和修改脚本内的副本。</p>
 */
public final class NfSnapshotTestHelper {

    private static final AtomicInteger SIDE_EFFECTS = new AtomicInteger();

    private NfSnapshotTestHelper() {
    }

    public static void resetSideEffects() {
        SIDE_EFFECTS.set(0);
    }

    public static int sideEffectCount() {
        return SIDE_EFFECTS.get();
    }

    public static void sideEffect() {
        SIDE_EFFECTS.incrementAndGet();
    }

    public static void setTime(Object target, Integer millis) {
        ((Date) target).setTime(millis.longValue());
    }

    public static Long timeOf(Object target) {
        return ((Date) target).getTime();
    }

    public static Object first(Object array) {
        Object[] values = (Object[]) array;
        return values.length == 0 ? null : values[0];
    }

    public static Boolean sameInstance(Object left, Object right) {
        return left == right;
    }

    public static void mutateDto(Object target, Integer age, Integer millis) {
        NfSnapshotMutableDto dto = (NfSnapshotMutableDto) target;
        dto.setAge(age);
        dto.getCreatedAt().setTime(millis.longValue());
        dto.getTags().add("copy");
    }

    public static String dtoSummary(Object target) {
        return ((NfSnapshotMutableDto) target).summary();
    }

    public static String describe(Boolean first, Object second) {
        return first + "|" + second;
    }

    public static String describe(Boolean first, Object second, Object third) {
        return first + "|" + second + "|" + third;
    }

    public static Boolean nestedSharesReference(Object target) {
        NfSnapshotNestedHolder holder = (NfSnapshotNestedHolder) target;
        return holder.getLeft() != null && holder.getLeft() == holder.getRight();
    }

    public static void mutateNestedLeft(Object target, Integer millis) {
        ((NfSnapshotNestedHolder) target).getLeft().setTime(millis.longValue());
    }

    public static Long nestedRightTime(Object target) {
        return ((NfSnapshotNestedHolder) target).getRight().getTime();
    }
}
