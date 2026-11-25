package com.gitee.huanminabc.test.nullchain.nf;

/**
 * 不可序列化对象，用于验证脚本执行前的复制失败行为。
 */
public class NfSnapshotNotSerializable {

    private final int value;

    public NfSnapshotNotSerializable(int value) {
        this.value = value;
    }

    public int getValue() {
        return value;
    }
}
