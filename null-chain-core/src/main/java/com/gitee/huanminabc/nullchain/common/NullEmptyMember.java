package com.gitee.huanminabc.nullchain.common;

import com.gitee.huanminabc.nullchain.NullCheck;

import java.lang.reflect.Field;

/**
 * 空对象成员标记的反射读取工具。
 *
 * <p>该工具不依赖 ByteBuddy，供核心接口在缺少 ByteBuddy 时仍能判断
 * {@link NullCheck} 是否为空代理对象。代理对象的创建仍由
 * {@link NullByteBuddy} 负责。</p>
 *
 * @author huanmin
 * @since 2.1.0
 */
public final class NullEmptyMember {

    /**
     * 空对象代理上用于标记“这是一个空对象”的成员变量名。
     */
    public static final String EMPTY_MEMBER_NAME = "$NULL_MEMBER_EMPTY$";

    private NullEmptyMember() {
    }

    /**
     * 反射读取空对象标记；成员不存在或不可访问时返回 {@code false}。
     *
     * @param obj 待检查的对象
     * @return 是否为空对象代理
     */
    public static boolean getEmptyMember(NullCheck obj) {
        try {
            Field declaredField = obj.getClass().getDeclaredField(EMPTY_MEMBER_NAME);
            declaredField.setAccessible(true);
            return declaredField.getBoolean(obj);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            return false;
        }
    }
}
