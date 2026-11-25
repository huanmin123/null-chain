package com.gitee.huanminabc.test.nullchain.nf;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 包含 Date 和集合字段的可变 DTO，用于 NF 上下文复制测试。
 */
public class NfSnapshotMutableDto implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer age;
    private Date createdAt;
    private List<String> tags = new ArrayList<>();

    public Integer getAge() {
        return age;
    }

    public void setAge(Integer age) {
        this.age = age;
    }

    public Date getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt) {
        this.createdAt = createdAt;
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }

    public String summary() {
        return age + "|" + createdAt.getTime() + "|" + tags;
    }
}
