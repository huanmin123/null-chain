package com.gitee.huanminabc.nullchain.common;

import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.function.Function;

/**
 * 轻量 lambda 字段名解析。
 *
 * <p>仅使用 {@link SerializedLambda} 的公开信息，不反射 java.lang.invoke 内部字段，
 * 因此 JDK 17 无需额外 {@code --add-opens}。IDEA 调试代理 lambda 若无法提供
 * {@code writeReplace}，会以 {@link NullChainException} 明确报告。</p>
 */
public final class NullLambdaKit {

    private NullLambdaKit() {
    }

    public static <T, U> String getFieldName(Function<T, U> function) {
        if (function == null) {
            throw new NullChainException("lambda 不能为空");
        }
        try {
            Method writeReplace = function.getClass().getDeclaredMethod("writeReplace");
            writeReplace.setAccessible(true);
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
