package com.gitee.huanminabc.nullchain.common;

import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.jcommon.str.StringUtil;
import com.gitee.huanminabc.nullchain.NullCheck;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.core.NullChainBase;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;

import static com.gitee.huanminabc.nullchain.common.NullLog.ASYNC_ARROW;
import static com.gitee.huanminabc.nullchain.common.NullLog.SERIALIZE_NULL_VALUE;

/**
 * Null内核抽象基类
 *
 * @param <T> 内核处理的值的类型
 * @author huanmin
 * @version 1.1.1
 * @since 1.0.0
 */
public class NullKernelAsyncAbstract<T> extends NullKernelAbstract implements NullKernel<T>, Serializable, NullCheck {

    /**
     * 与 1.1.10/1.1.11 发布版本的自动生成值保持一致，保证旧结果快照可读取。
     */
    private static final long serialVersionUID = 7107164403130907684L;

    public NullKernelAsyncAbstract(StringBuilder linkLog, NullTaskList taskList) {
        super(linkLog, taskList);
    }

    //同步转异步
    public NullChain<T> async() {
        NullChainBase<T> next = forkChain();
        async(linkLog, next.taskList);
        return next;
    }

    //带线程池的同步转异步
    public NullChain<T> async(String threadFactoryName) throws NullChainException {
        NullChainBase<T> next = forkChain();
        if (StringUtil.isNotEmpty(threadFactoryName)) {
            // 构造期即写入线程池名称，后续 fork 的分支才能沿用同一线程池；
            // 节点执行时仍会再次设置，兼容直接恢复的旧快照。
            next.taskList.setCurrentThreadFactoryName(threadFactoryName);
        }
        async(linkLog, next.taskList, threadFactoryName);
        return next;
    }

    public static void async(StringBuilder linkLog, NullTaskList taskList) {
        async(linkLog, taskList,null);
    }
    public static void async(StringBuilder linkLog, NullTaskList taskList, String threadFactoryName) {
        taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isAsyncBoundary() {
                return true;
            }

            @Override
            public NullTaskList.NullNode nodeTask(Object value) throws RuntimeException {
                if (StringUtil.isNotEmpty(threadFactoryName)) {
                    ThreadFactoryUtil.addExecutorService(threadFactoryName);
                    taskList.setCurrentThreadFactoryName(threadFactoryName);
                }
                linkLog.append(ASYNC_ARROW);
                NullTaskList.NullNode<Object> objectNullNode = NullBuild.noEmpty(value);
                objectNullNode.async = true; //设置为异步
                return objectNullNode;
            }
        });
    }
}
