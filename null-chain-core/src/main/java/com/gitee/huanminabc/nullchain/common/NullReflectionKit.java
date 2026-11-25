package com.gitee.huanminabc.nullchain.common;

import com.gitee.huanminabc.jcommon.reflect.ClassIdentifyUtil;
import com.gitee.huanminabc.jcommon.reflect.FieldUtil;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;

/**
 * Null反射工具类 - 提供反射操作的工具功能
 * 
 * <p>该类提供了反射操作的工具功能，支持动态调用方法、访问字段、创建实例等反射操作。
 * 通过反射机制，为Null链操作提供动态性和灵活性。</p>
 * 
 * <h3>主要功能：</h3>
 * <ul>
 *   <li>方法调用：动态调用对象的方法</li>
 *   <li>字段访问：动态访问对象的字段</li>
 *   <li>实例创建：动态创建对象实例</li>
 *   <li>类型检查：检查对象类型和继承关系</li>
 *   <li>数组操作：动态操作数组对象</li>
 * </ul>
 * 
 * <h3>设计特点：</h3>
 * <ul>
 *   <li>反射支持：提供完整的反射操作支持</li>
 *   <li>异常处理：完善的异常处理机制</li>
 *   <li>类型安全：通过类型检查保证安全性</li>
 *   <li>性能优化：提供高效的反射操作</li>
 * </ul>
 * 
 * @author huanmin
 * @since 1.0.0
 * @version 1.1.1
 * @see ClassIdentifyUtil 类识别工具
 * @see FieldUtil 字段工具
 */
@Slf4j
public class NullReflectionKit {

    //追加异常链路信息
    public  static  <X extends RuntimeException> X orRuntimeException(X exception, StringBuilder linkLog) throws X {
        //反射取出来最顶级的detailMessage,把链路信息放进去
        Class<? extends Throwable> aClass = exception.getClass();
        updateDetailMessage(exception, linkLog);
        return exception;
    }
    public  static  <X extends Throwable> X orThrowable(X exception, StringBuilder linkLog) throws X {
        //供应者交付的异常实例由调用方持有，不修改其消息和 cause，只附加链路诊断。
        appendSuppressedDiagnostic(exception, linkLog == null ? "" : linkLog.toString());
        return exception;
    }



    public  static  <X extends Throwable> NullChainException addRunErrorMessage(X exception, StringBuilder linkLog)  {
        //反射取出来最顶级的detailMessage,把链路信息放进去
        updateDetailMessage(exception, linkLog);
        //必须是NullChainException,如果不是就包装成NullChainException返回, 在空链中基本不会出现这种情况,但是为了保险起见拦一道
        if (!(exception instanceof NullChainException)) {
            NullChainException wrapper = new NullChainException(exception);
            String diagnostic = linkLog == null ? "" : linkLog.toString();
            String causeMessage = exception.getMessage();
            if (!diagnostic.isEmpty() && (causeMessage == null || !causeMessage.contains(diagnostic))) {
                wrapper.appendDiagnostic(diagnostic);
            }
            return wrapper;
        }
        return (NullChainException) exception;
    }
    public  static  <X extends RuntimeException> X addRunErrorMessage(Class<? extends RuntimeException> exceptionClass, StackTraceElement[]  stackTraceElements, StringBuilder linkLog)  {
        if (exceptionClass == null) {
            throw new NullChainException(linkLog == null ? "" : linkLog.toString());
        }
        String diagnostic = linkLog == null ? "" : linkLog.toString();
        RuntimeException runtimeException = newRuntimeException(exceptionClass, diagnostic);
        if (stackTraceElements!=null){
            runtimeException.setStackTrace(stackTraceElements);
        }
         return (X) runtimeException;
    }

    /**
     * 优先使用带消息的构造器；没有时退化为无参构造器并附加诊断。
     * 不通过反射修改 Throwable.detailMessage，避免 JDK 17 模块访问失败。
     */
    private static RuntimeException newRuntimeException(Class<? extends RuntimeException> exceptionClass, String diagnostic) {
        RuntimeException withMessage = tryNewException(exceptionClass, new Class<?>[]{String.class}, new Object[]{diagnostic});
        if (withMessage != null) {
            return withMessage;
        }
        RuntimeException withoutMessage = tryNewException(exceptionClass, new Class<?>[0], new Object[0]);
        if (withoutMessage != null) {
            appendSuppressedDiagnostic(withoutMessage, diagnostic);
            return withoutMessage;
        }
        RuntimeException withCause = tryNewException(exceptionClass, new Class<?>[]{String.class, Throwable.class}, new Object[]{diagnostic, null});
        if (withCause != null) {
            return withCause;
        }
        // 极端情况下自定义异常没有任何可用构造器，仍返回框架可诊断异常，而不是抛出反射异常。
        return new NullChainException(diagnostic);
    }

    private static RuntimeException tryNewException(Class<? extends RuntimeException> exceptionClass,
                                                    Class<?>[] parameterTypes, Object[] args) {
        try {
            Constructor<? extends RuntimeException> constructor =
                    exceptionClass.getDeclaredConstructor(parameterTypes);
            if (!constructor.isAccessible()) {
                constructor.setAccessible(true);
            }
            return constructor.newInstance(args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    //反射获取对象内部size 或者length 调用公共的方法就行, 如果没有就返回0
    public static int getSize(Object object) {
        if (object == null) {
            return 0;
        }
        Class<?> aClass = object.getClass();
        //如果是8大数据类型那么勇toString 返回的就是本身的长度
        boolean primitiveOrWrapper = ClassIdentifyUtil.isPrimitiveOrWrapper(aClass);
        if (primitiveOrWrapper){
            return object.toString().length();
        }
        //如果数数组返回数组的长度
        if (aClass.isArray()) {
            return Array.getLength(object);
        }
        // 优先使用公开接口，避免 JDK 17 对非公开实现类反射 setAccessible 失败。
        if (object instanceof Collection) {
            return ((Collection<?>) object).size();
        }
        if (object instanceof Map) {
            return ((Map<?, ?>) object).size();
        }
        if (object instanceof CharSequence) {
            return ((CharSequence) object).length();
        }

        //否则取内部的size或者length方法,如果都没有那么返回0
        Method sizeMethod;
        try {
            sizeMethod = aClass.getMethod("size");
        } catch (NoSuchMethodException e) {
            try {
                sizeMethod = aClass.getMethod("length");
            } catch (NoSuchMethodException ex) {
                return 0;
            }
        }
        try {
            try {
                sizeMethod.setAccessible(true);
            } catch (Throwable ignored) {
                // JDK 17 对非公开实现类可能拒绝开放，继续尝试直接调用公开方法。
            }
            Object invoke = sizeMethod.invoke(object);
            if (invoke instanceof Integer || invoke instanceof Long) {
                return (int) invoke;
            }
        } catch (Throwable ignored) {
            return 0;
        }
        return 0;
    }






    private static  void updateDetailMessage(Throwable exception, StringBuilder linkLog) {
        if (exception == null) {
            return;
        }
        String diagnostic = linkLog == null ? "" : linkLog.toString();
        if (exception instanceof NullChainException) {
            ((NullChainException) exception).appendDiagnostic(diagnostic);
            return;
        }
        try {
            Field detailMessage = FieldUtil.getField(exception.getClass(), "detailMessage");
            if (detailMessage != null) {
                detailMessage.setAccessible(true);
                String o = (String) detailMessage.get(exception);
                if (o == null) {
                    o = "";
                }
                detailMessage.set(exception, diagnostic + " " + o);
                return;
            }
        } catch (Throwable ignored) {
            // JDK 17 未开放 java.lang 时反射会被拒绝，改用 suppressed 保留诊断。
        }
        appendSuppressedDiagnostic(exception, diagnostic);
    }

    private static void appendSuppressedDiagnostic(Throwable exception, String diagnostic) {
        if (exception == null || diagnostic == null || diagnostic.isEmpty()) {
            return;
        }
        try {
            int previousCount = exception.getSuppressed().length;
            exception.addSuppressed(new NullChainException(diagnostic));
            if (exception.getSuppressed().length == previousCount) {
                log.warn("异常 {} 已禁用 suppression，无法附加空链诊断: {}",
                        exception.getClass().getName(), diagnostic);
            }
        } catch (Throwable suppressedFailure) {
            log.warn("无法附加空链诊断信息，且异常已禁用 suppression", suppressedFailure);
        }
    }

}
