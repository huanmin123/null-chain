package com.gitee.huanminabc.test.nullchain.common;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullLambdaKit;
import com.gitee.huanminabc.nullchain.common.function.NullFun;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.SerializedLambda;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * lambda 字段名缓存的行为回归。
 */
public class NullLambdaKitCacheTest {

    static class User {
        public String getName() {
            return "name";
        }

        public String getEmail() {
            return "email";
        }
    }

    /**
     * 非合成 Function 可以按实例返回不同的 writeReplace 结果；缓存只能作用于 JVM 生成的合成 lambda 类。
     */
    static class MutableWriteReplace implements Function<User, String> {
        private final String implMethodName;

        MutableWriteReplace(String implMethodName) {
            this.implMethodName = implMethodName;
        }

        @Override
        public String apply(User user) {
            return user.getName();
        }

        private Object writeReplace() {
            return new SerializedLambda(
                    MutableWriteReplace.class,
                    "java/util/function/Function",
                    "apply",
                    "(Ljava/lang/Object;)Ljava/lang/Object;",
                    MethodHandleInfo.REF_invokeVirtual,
                    User.class.getName().replace('.', '/'),
                    implMethodName,
                    "()Ljava/lang/String;",
                    "(L" + User.class.getName().replace('.', '/') + ";)Ljava/lang/String;",
                    new Object[0]);
        }
    }

    @Test
    public void cachesSyntheticLambdaFieldName() {
        NullFun<User, String> name = User::getName;
        NullFun<User, String> email = User::getEmail;

        assertEquals("name", NullLambdaKit.getFieldName(name));
        assertEquals("name", NullLambdaKit.getFieldName(name));
        assertEquals("email", NullLambdaKit.getFieldName(email));
    }

    @Test
    public void doesNotCacheNonSyntheticFunctionResult() {
        assertEquals("name", NullLambdaKit.getFieldName(new MutableWriteReplace("getName")));
        assertEquals("email", NullLambdaKit.getFieldName(new MutableWriteReplace("getEmail")));
    }

    @Test
    public void rejectsNullFunction() {
        assertThrows(NullChainException.class, () -> NullLambdaKit.getFieldName(null));
    }

    @Test
    public void reportsMissingWriteReplaceOnEveryCall() {
        assertThrows(NullChainException.class, () -> NullLambdaKit.getFieldName(new NoWriteReplace()));
        assertThrows(NullChainException.class, () -> NullLambdaKit.getFieldName(new NoWriteReplace()));
    }

    static class NoWriteReplace implements Function<User, String> {
        @Override
        public String apply(User user) {
            return user.getName();
        }
    }
}
