package com.gitee.huanminabc.nullchain.common;

import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.function.Function;

/**
 * 轻量 lambda 字段名解析。
 *
 * <p>仅使用 {@link SerializedLambda} 的公开信息，不反射 java.lang.invoke 内部字段，
 * 因此 JDK 17 无需额外 {@code --add-opens}。JVM 生成的 lambda 类按类缓存字段名；
 * 其他 Function 实现仍按实例逐次解析。IDEA 调试代理 lambda 若无法提供
 * {@code writeReplace}，会以 {@link NullChainException} 明确报告。</p>
 */
public final class NullLambdaKit {

    /**
     * 单个 lambda 类的元信息。JVM 生成的合成 lambda 类，其 writeReplace 返回的 implMethodName
     * 由调用点固定，因此按类缓存字段名是安全的；其他 Function 实现可能按实例返回不同结果，
     * 只缓存 writeReplace 方法，仍逐次解析，保持原有语义。
     */
    private static final class LambdaMeta {
        private final Method writeReplace;
        private final boolean cacheFieldName;
        private volatile String fieldName;

        private LambdaMeta(Method writeReplace, boolean cacheFieldName) {
            this.writeReplace = writeReplace;
            this.cacheFieldName = cacheFieldName;
        }
    }

    private static final ClassValue<LambdaMeta> LAMBDA_METAS = new ClassValue<LambdaMeta>() {
        @Override
        protected LambdaMeta computeValue(Class<?> type) {
            try {
                Method writeReplace = type.getDeclaredMethod("writeReplace");
                writeReplace.setAccessible(true);
                return new LambdaMeta(writeReplace, isJvmLambdaClass(type));
            } catch (Throwable e) {
                throw new NullChainException(e, "无法解析 lambda 字段名，请关闭 IDE 调试代理后重试");
            }
        }
    };

    private NullLambdaKit() {
    }

    public static <T, U> String getFieldName(Function<T, U> function) {
        if (function == null) {
            throw new NullChainException("lambda 不能为空");
        }
        LambdaMeta meta = LAMBDA_METAS.get(function.getClass());
        if (!meta.cacheFieldName) {
            return resolveFieldName(function, meta.writeReplace);
        }
        String fieldName = meta.fieldName;
        if (fieldName != null) {
            return fieldName;
        }
        synchronized (meta) {
            fieldName = meta.fieldName;
            if (fieldName == null) {
                fieldName = resolveFieldName(function, meta.writeReplace);
                meta.fieldName = fieldName;
            }
            return fieldName;
        }
    }

    /**
     * 仅识别 JVM LambdaMetafactory 生成的合成类，避免把其他框架生成的合成 Function 当成可缓存 lambda。
     * 命名不符的类只失去缓存优化，仍按原逻辑逐次解析。
     */
    private static boolean isJvmLambdaClass(Class<?> type) {
        return type.isSynthetic() && type.getName().contains("$$Lambda");
    }

    private static String resolveFieldName(Function<?, ?> function, Method writeReplace) {
        try {
            Object replaced = writeReplace.invoke(function);
            if (!(replaced instanceof SerializedLambda)) {
                throw new NullChainException("无法解析 lambda 字段名: " + function.getClass().getName());
            }
            return methodToField(((SerializedLambda) replaced).getImplMethodName());
        } catch (NullChainException e) {
            throw e;
        } catch (Throwable e) {
            throw new NullChainException(e, "无法解析 lambda 字段名，请关闭 IDE 调试代理后重试");
        }
    }

    private static String methodToField(String methodName) {
        String fieldName = methodName;
        if (fieldName.startsWith("is")) {
            fieldName = fieldName.substring(2);
        } else if (fieldName.startsWith("get") || fieldName.startsWith("set")) {
            fieldName = fieldName.substring(3);
        } else {
            throw new NullChainException("Error parsing property name '" + methodName
                    + "'. Didn't start with 'is', 'get' or 'set'.");
        }
        if (fieldName.isEmpty()) {
            throw new NullChainException("Error parsing property name '" + methodName + "'. Empty property name.");
        }
        if (fieldName.length() == 1 || !Character.isUpperCase(fieldName.charAt(1))) {
            fieldName = fieldName.substring(0, 1).toLowerCase(Locale.ENGLISH) + fieldName.substring(1);
        }
        return fieldName;
    }
}
