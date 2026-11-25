package com.gitee.huanminabc.nullchain.core;

import com.alibaba.fastjson2.JSON;
import com.gitee.huanminabc.jcommon.reflect.BeanCopyUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.*;
import com.gitee.huanminabc.nullchain.common.function.NullFun;
import com.gitee.huanminabc.nullchain.common.NullTaskList;
import com.gitee.huanminabc.nullchain.enums.DateFormatEnum;
import com.gitee.huanminabc.nullchain.enums.DateOffsetEnum;
import com.gitee.huanminabc.nullchain.enums.TimeEnum;
import static com.gitee.huanminabc.nullchain.common.NullLog.*;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Null类型转换基础实现类 - 提供类型转换、JSON、日期、复制等功能
 * 
 * <p>该类实现了NullConvert接口的所有方法，包括类型转换、JSON操作、日期处理和对象复制等功能。
 * 所有操作都是空值安全的，遇到null值会优雅处理而不会抛出异常。</p>
 * 
 * @param <T> 转换前的值的类型
 * @author huanmin
 * @date 2024/1/11
 * @since 1.1.2
 */
public class NullConvertBase<T> extends NullWorkFlowBase<T> implements NullConvert<T> {

    /**
     * 与 1.1.10/1.1.11 发布版本的自动生成值保持一致，保证旧结果快照可读取。
     */
    private static final long serialVersionUID = 4501419454131687603L;

    public NullConvertBase(StringBuilder linkLog, NullTaskList taskList) {
        super(linkLog,taskList);
    }

    @Override
    public <U> NullChain<U> type(Class<U> uClass) {
        NullChainBase<U> next = forkChain();
        next.taskList.add((value)->{
            if (uClass == null) {
                throw new NullChainException(linkLog.append(TYPE_Q).append(TYPE_CLASS_NULL).toString());
            }
            if (uClass.isInstance(value)) {
                linkLog.append(TYPE_ARROW);
                return NullBuild.noEmpty(uClass.cast(value));
            } else {
                linkLog.append(TYPE_Q).append(TYPE_MISMATCH).append(value.getClass().getName()).append(" vs ").append(uClass.getName());
                throw new NullChainException(linkLog.toString());
            }
        });
        return next;

    }

    @Override
    public <U> NullChain<U> type(U uClass) {
        NullChainBase<U> next = forkChain();
        next.taskList.add((value)->{
            if (uClass == null) {
                throw new NullChainException(linkLog.append(TYPE_Q).append(TYPE_CLASS_NULL).toString());
            }
            Class<?> aClass = uClass.getClass();
            //优化：只调用一次getClass()，避免在else分支中重复调用
            Class<?> valueClass = value != null ? value.getClass() : null;
            if (aClass.isInstance(value)) {
                linkLog.append(TYPE_ARROW);
                return NullBuild.noEmpty(aClass.cast(value));
            } else {
                linkLog.append(TYPE_Q).append(TYPE_MISMATCH).append(valueClass != null ? valueClass.getName() : "null").append(" vs ").append(aClass.getName());
                throw new NullChainException(linkLog.toString());
            }
        });
        return next;
    }

    @Override
    public NullChain<String> json() {
        NullChainBase<String> next = forkChain();
        next.taskList.add((value)->{
            //如果是字符串直接返回
            if (value instanceof String) {
                linkLog.append(JSON_ARROW);
                return NullBuild.noEmpty(value.toString());
            }
            //如果是NullChain那么需要取出来内容
            if (value instanceof NullChain) {
                value = ((NullChain<?>) value).orElseNull();
                if (value == null) {
                    linkLog.append(JSON_Q);
                    return NullBuild.empty();
                }
            }
            try {
                String json = JSON.toJSONString(value);
                //[]{}[{}] 都是空的
                if (json.equals("[]") ||
                        json.equals("{}") ||
                        json.equals("[{}]") ||
                        json.equals("{\"empty\":false}")// 这个是因为继承了NULLCheck里面的isEmpty方法导致的
                ) {
                    linkLog.append(JSON_Q);
                    return NullBuild.empty();
                }
                linkLog.append(JSON_ARROW);
                return NullBuild.noEmpty(json);
            } catch (Exception e) {
                linkLog.append(JSON_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }

    @Override
    public <U> NullChain<U> fromJson(Class<U> uClass) {
        NullChainBase<U> next = forkChain();
        next.taskList.add((value)->{
            if (uClass == null) {
                throw new NullChainException(linkLog.append(JSON_Q).append(uClass).append(" 不是字符串").toString());
            }
            //判断value是否是字符串
            if (!(value instanceof String)) {
                linkLog.append(JSON_Q);
                throw new NullChainException(linkLog.append(JSON_Q).append(value).append(" 不是字符串").toString());
            }
            try {
                U u = JSON.parseObject(value.toString(), uClass);
                linkLog.append(JSON_ARROW);
                return NullBuild.noEmpty(u);
            } catch (Exception e) {
                linkLog.append(JSON_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <U> NullChain<U> fromJson(U uClass) {
        return fromJson((Class<U>) uClass.getClass());
    }

    @Override
    public NullChain<String> dateFormat(DateFormatEnum dateFormatEnum) {
        NullChainBase<String> next = forkChain();
        next.taskList.add((value)->{
            String string;
            try {
                string = NullDateFormat.toString(value, dateFormatEnum);
            } catch (Exception e) {
                linkLog.append(DATE_FORMAT_Q).append(value).append(" to ").append(dateFormatEnum.getValue()).append(" 失败:").append(e.getMessage());
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (string == null) {
                linkLog.append(DATE_FORMAT_Q).append("转换时间格式失败数据格式不正确");
                throw new NullChainException(linkLog.toString());
            }
            linkLog.append(DATE_FORMAT_ARROW);
            return NullBuild.noEmpty(string);
        });
        return next;
    }

    @Override
    public NullChain<T> dateOffset(DateOffsetEnum offsetEnum, int num, TimeEnum timeEnum) {
        NullChainBase<T> next = forkChain();
        next.taskList.add((value)->{
            T t;
            try {
                t = NullDateFormat.dateOffset((T)value, offsetEnum, num, timeEnum);
            } catch (Exception e) {
                linkLog.append(DATE_OFFSET_Q).append(value).append(" 偏移时间失败:").append(e.getMessage());
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (t == null) {
                linkLog.append(DATE_OFFSET_Q).append("偏移时间失败数据格式不正确");
                throw new NullChainException(linkLog.toString());
            }
            linkLog.append(DATE_OFFSET_ARROW);
            return NullBuild.noEmpty(t);
        });
        return next;
    }

    @Override
    public NullChain<T> dateOffset(DateOffsetEnum controlEnum, TimeEnum timeEnum) {
        return dateOffset(controlEnum, 1, timeEnum);
    }

    @Override
    public NullChain<Integer> dateCompare(Object date) {
        NullChainBase<Integer> next = forkChain();
        next.taskList.add((value)->{
            Integer compare;
            try {
                compare = NullDateFormat.dateCompare(value, date);
            } catch (Exception e) {
                linkLog.append(DATE_COMPARE_Q).append(value).append(" 比较时间失败:").append(e.getMessage());
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (compare == null) {
                linkLog.append(DATE_COMPARE_Q).append("比较时间失败数据格式不正确");
                throw new NullChainException(linkLog.toString());
            }
            linkLog.append(DATE_COMPARE_ARROW);
            return NullBuild.noEmpty(compare);
        });
        return next;
    }

    @Override
    public NullChain<Long> dateBetween(Object date, TimeEnum timeEnum) {
        NullChainBase<Long> next = forkChain();
        next.taskList.add((value)->{
            Long between;
            try {
                between = NullDateFormat.dateBetween(value, date, timeEnum);
            } catch (Exception e) {
                linkLog.append(DATE_BETWEEN_Q).append(value).append(" 计算日期间隔失败:").append(e.getMessage());
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (between == null) {
                linkLog.append(DATE_BETWEEN_Q).append("计算日期间隔失败数据格式不正确");
                throw new NullChainException(linkLog.toString());
            }
            linkLog.append(DATE_BETWEEN_ARROW);
            return NullBuild.noEmpty(between);
        });
        return next;
    }

    @Override
    public NullChain<T> copy() {
        NullChainBase<T> next = forkChain();
        next.taskList.add((value)->{
            try {
                linkLog.append(COPY_ARROW);
                return NullBuild.noEmpty(BeanCopyUtil.copy(value));
            } catch (Exception e) {
                linkLog.append(COPY_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }

    @Override
    public NullChain<T> deepCopy() {
        NullChainBase<T> next = forkChain();
        next.taskList.add((value)->{
            try {
                linkLog.append(DEEP_COPY_ARROW);
                return NullBuild.noEmpty(BeanCopyUtil.deepCopy(value));
            } catch (Exception e) {
                linkLog.append(DEEP_COPY_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }

    @SafeVarargs
    @Override
    public final <U> NullChain<T> pick(NullFun<? super T, ? extends U>... mapper) {
        NullChainBase<T> next = forkChain();
        next.taskList.add((value)->{
            if (Null.is(mapper)) {
                throw new NullChainException(linkLog.append(PICK_PARAM_NULL).toString());
            }
            try {
                T object = (T) value.getClass().newInstance();
                for (NullFun<? super T, ? extends U> function : mapper) {
                    U apply = function.apply((T)value);
                    //跳过空值
                    if (Null.non(apply)) {
                        String field = NullLambdaKit.getFieldName(function);
                        //添加set方法
                        String firstLetter = field.substring(0, 1).toUpperCase();    //将属性的首字母转换为大写
                        String setMethodName = "set" + firstLetter + field.substring(1);
                        // 获取方法对象,将值设置进去；兼容 int 等基础类型 setter
                        Method setter = findSetter(object.getClass(), setMethodName, apply.getClass());
                        setter.invoke(object, apply);
                    }
                }
                linkLog.append(PICK_ARROW);
                return NullBuild.noEmpty(object);
            } catch (Exception e) {
                linkLog.append(PICK_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }

    /**
     * 查找匹配字段值的 setter：优先精确参数类型，其次基础类型包装，最后可赋值类型。
     *
     * @param type     目标类型
     * @param name     方法名
     * @param valueType 值类型
     * @return 匹配的 setter
     * @throws NoSuchMethodException 没有匹配的 setter
     */
    private static Method findSetter(Class<?> type, String name, Class<?> valueType) throws NoSuchMethodException {
        Method primitiveMatch = null;
        Method assignableMatch = null;
        for (Method method : type.getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != 1
                    || Modifier.isStatic(method.getModifiers()) || method.isBridge()) {
                continue;
            }
            Class<?> parameterType = method.getParameterTypes()[0];
            if (parameterType == valueType) {
                return method;
            }
            if (parameterType.isPrimitive()) {
                if (wrapperType(parameterType) == valueType && primitiveMatch == null) {
                    primitiveMatch = method;
                }
            } else if (parameterType.isAssignableFrom(valueType) && assignableMatch == null) {
                assignableMatch = method;
            }
        }
        if (primitiveMatch != null) {
            return primitiveMatch;
        }
        if (assignableMatch != null) {
            return assignableMatch;
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "(" + valueType.getName() + ")");
    }

    /**
     * 返回基础类型对应的包装类型。
     */
    private static Class<?> wrapperType(Class<?> primitiveType) {
        if (primitiveType == int.class) {
            return Integer.class;
        }
        if (primitiveType == long.class) {
            return Long.class;
        }
        if (primitiveType == double.class) {
            return Double.class;
        }
        if (primitiveType == float.class) {
            return Float.class;
        }
        if (primitiveType == short.class) {
            return Short.class;
        }
        if (primitiveType == byte.class) {
            return Byte.class;
        }
        if (primitiveType == char.class) {
            return Character.class;
        }
        if (primitiveType == boolean.class) {
            return Boolean.class;
        }
        return primitiveType;
    }

}
