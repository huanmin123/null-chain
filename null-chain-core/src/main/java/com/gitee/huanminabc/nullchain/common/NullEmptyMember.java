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

    /**
     * 字段查找结果。普通 NullExt 对象没有空对象标记字段，用 ABSENT 缓存“没有字段”这一结论，
     * 避免每次 isEmpty 都触发一次 NoSuchFieldException。
     */
    private static final class FieldHolder {
        private static final FieldHolder ABSENT = new FieldHolder(null);
        private final Field field;

        private FieldHolder(Field field) {
            this.field = field;
        }
    }

    /**
     * 按运行时类型缓存空对象标记字段。ClassValue 会随类卸载释放条目，不会反向持有类加载器。
     * 缓存“存在字段”和“确定没有字段”两种结论；setAccessible 失败仍按原样抛出，不写入缓存。
     */
    private static final ClassValue<FieldHolder> EMPTY_MEMBER_FIELDS = new ClassValue<FieldHolder>() {
        @Override
        protected FieldHolder computeValue(Class<?> type) {
            try {
                Field field = type.getDeclaredField(EMPTY_MEMBER_NAME);
                field.setAccessible(true);
                return new FieldHolder(field);
            } catch (NoSuchFieldException e) {
                return FieldHolder.ABSENT;
            }
        }
    };

    private NullEmptyMember() {
    }

    /**
     * 反射读取空对象标记；成员不存在或不可访问时返回 {@code false}。
     *
     * @param obj 待检查的对象
     * @return 是否为空对象代理
     */
    public static boolean getEmptyMember(NullCheck obj) {
        Field field = EMPTY_MEMBER_FIELDS.get(obj.getClass()).field;
        if (field == null) {
            return false;
        }
        try {
            return field.getBoolean(obj);
        } catch (IllegalAccessException e) {
            return false;
        }
    }
}
