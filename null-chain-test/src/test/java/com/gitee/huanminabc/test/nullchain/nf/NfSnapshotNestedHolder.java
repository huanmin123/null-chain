package com.gitee.huanminabc.test.nullchain.nf;

import java.io.Serializable;
import java.util.Date;

/**
 * 同一对象图内两个字段指向同一个 Date 的持有者，用于验证复制后的共享引用。
 */
public class NfSnapshotNestedHolder implements Serializable {

    private static final long serialVersionUID = 1L;

    private Date left;
    private Date right;

    public Date getLeft() {
        return left;
    }

    public void setLeft(Date left) {
        this.left = left;
    }

    public Date getRight() {
        return right;
    }

    public void setRight(Date right) {
        this.right = right;
    }
}
