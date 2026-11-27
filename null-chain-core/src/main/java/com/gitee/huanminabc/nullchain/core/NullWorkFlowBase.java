package com.gitee.huanminabc.nullchain.core;

import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.jcommon.str.StringUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.*;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.task.NullTaskFactory;
import com.gitee.huanminabc.nullchain.tool.NullTool;
import com.gitee.huanminabc.nullchain.tool.NullToolFactory;
import com.gitee.huanminabc.nullchain.common.NullReflectionKit;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import static com.gitee.huanminabc.nullchain.common.NullLog.*;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

/**
 * Null工作流基础实现类
 * 
 * @param <T> 工作流处理的值的类型
 * @author huanmin
 * @since 1.0.0
 * @version 1.1.1
 */
@Slf4j
public class NullWorkFlowBase<T> extends NullFinalityBase<T> implements NullWorkFlow<T> {

    /**
     * 与 1.1.10/1.1.11 发布版本的自动生成值保持一致，保证旧结果快照可读取。
     */
    private static final long serialVersionUID = -8968142328938858364L;

    public NullWorkFlowBase(StringBuilder linkLog, NullTaskList taskList) {
        super( linkLog, taskList);
    }

    @Override
    public <R> NullChain<R> tool(Class<? extends NullTool<T, R>> tool) {
        return tool(tool, NullConstants.EMPTY_OBJECT_ARRAY);
    }

    @Override
    public <R> NullChain<R> tool(Class<? extends NullTool<T, R>> tool, Object... params) {
        NullChainBase<R> next = forkChain();
        next.taskList.add((value) -> {
            NullTool<T, R> tool1 = NullToolFactory.getTool(tool);
            //如果不存在注册器
            if (tool1 == null) {
                throw new NullChainException(linkLog.append(TOOL_Q).append(tool.getName()).append(" 不存在的转换器").toString());
            }
            try {
                R run = toolRun((T) value, tool1, linkLog, params);
                if (Null.is(run)) {
                    linkLog.append(TOOL_Q);
                    return NullBuild.empty();
                }
                linkLog.append(TOOL_ARROW);
                return NullBuild.noEmpty(run);
            } catch (NullChainCheckException e) {
                throw new NullChainException(e);
            } catch (Exception e) {
                linkLog.append(TOOL_Q).append(tool1.getClass().getName()).append(" 失败: ");
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        });
        return next;
    }


    @Override
    public <R> NullChain<R> task(Class<? extends NullTask<T, R>> task, Object... params) {
        NullChainBase<R> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode nodeTask(Object preValue) throws RuntimeException {
                if (task == null) {
                    throw new NullChainException(linkLog.append(TASK_Q).append("传参不能为空").toString());
                }
                Object o = __task__(preValue,task.getName(), params);
                return (NullTaskList.NullNode) o;
            }
        });
        return next;

    }


    @Override
    public NullChain<?> task(String classPath, Object... params) {
        NullChainBase<?> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode nodeTask(Object preValue) throws RuntimeException {
                if (StringUtil.isEmpty(classPath)) {
                    throw new NullChainException(linkLog.append(TASK_Q).append("传参不能为空").toString());
                }
                Object o = __task__(preValue,classPath, params);
                return (NullTaskList.NullNode) o;
            }
        });
        return next;

    }


    @Override
    public NullChain<Map<String, Object>> task(NullGroupTask nullGroupTask) {
        NullChainBase<Map<String, Object>> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode nodeTask(Object preValue) throws RuntimeException {
                if (Null.isAny(nullGroupTask, ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME)) {
                    throw new NullChainException(linkLog.append(TASK_Q).append("传参不能为空").toString());
                }
                return __task__(preValue,nullGroupTask, ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME);
            }

            @Override
            public String nestedThreadFactoryName() {
                return ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME;
            }
        });
        return next;
    }

    @Override
    public NullChain<Map<String, Object>> task(NullGroupTask nullGroupTask, String threadFactoryName) {
        NullChainBase<Map<String, Object>> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode nodeTask(Object preValue) throws RuntimeException {
                if (Null.isAny(nullGroupTask, threadFactoryName)) {
                    throw new NullChainException(linkLog.append(TASK_Q).append("传参不能为空").toString());
                }
                return __task__(preValue,nullGroupTask, threadFactoryName);
            }

            @Override
            public String nestedThreadFactoryName() {
                return threadFactoryName;
            }
        });
        return next;

    }

    @Override
    public NullChain<?> nfTask(String nfContext, Object... params) {
        NullGroupNfTask.NullTaskInfo nullTaskInfo = NullGroupNfTask.task(nfContext, params);
        return nfTask(nullTaskInfo);
    }

    @Override
    public NullChain<?> nfTask(NullGroupNfTask.NullTaskInfo nullTaskInfo) {
        return nfTask(nullTaskInfo, ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME);
    }


    @Override
    public NullChain<?> nfTask(NullGroupNfTask.NullTaskInfo nullTaskInfo, String threadFactoryName) {
        NullChainBase<?> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode  nodeTask(Object preValue) throws RuntimeException {
                if (Null.isAny(nullTaskInfo, threadFactoryName)) {
                    linkLog.append(NFTASK_Q).append("传参不能为空");
                    throw new NullChainException(linkLog.toString());
                }
                //脚本内容不能是空
                if (Null.is(nullTaskInfo.getNfContext())) {
                    linkLog.append(NFTASK_Q).append("脚本内容不能为空");
                    throw new NullChainException(linkLog.toString());
                }

                try {
                    Object o = __nfTask__(preValue,nullTaskInfo.getNfContext(), threadFactoryName, nullTaskInfo.getLogger(), nullTaskInfo.getParams());
                    if (Null.is(o)) {
                        linkLog.append(NFTASK_Q);
                        return NullBuild.empty();
                    }
                    linkLog.append(NFTASK_ARROW);
                    return NullBuild.noEmpty(o);
                } catch (Exception e) {
                    linkLog.append(NFTASK_Q);
                    throw NullReflectionKit.addRunErrorMessage(e, linkLog);
                }
            }
        });
        return next;

    }


    @Override
    public NullChain<Map<String, Object>> nfTasks(NullGroupNfTask nullGroupNfTask, String threadFactoryName) {
        NullChainBase<Map<String, Object>> next = forkChain();
        next.taskList.add(new NullTaskFunAbs() {
            @Override
            public boolean isHeavyTask() {
                return true;
            }

            @Override
            public NullTaskList.NullNode  nodeTask(Object preValue) throws RuntimeException {
                if (Null.isAny(nullGroupNfTask, threadFactoryName)) {
                    linkLog.append(NFTASKS_Q).append("传参不能为空");
                    throw new NullChainException(linkLog.toString());
                }
                return __nfTasks__(preValue, nullGroupNfTask, threadFactoryName);
            }

            @Override
            public String nestedThreadFactoryName() {
                return threadFactoryName;
            }
        });
        return next;
    }


    /**
     * 执行 Java 任务组。提交前完成键校验和重复预检；等待所有已提交子项结束后，
     * 按输入顺序合并结果。任一子项失败则整组失败，不交付部分结果。
     */
    private NullTaskList.NullNode <Map<String, Object>> __task__(Object preValue,NullGroupTask nullGroupTask, String threadFactoryName) {
        NullGroupTask.NullTaskInfo[] list = nullGroupTask.getList();
        if (list == null) {
            throw new NullChainException(linkLog.append(TASK_Q).append("任务组不能为空").toString());
        }
        Set<String> keys = new LinkedHashSet<>();
        for (NullGroupTask.NullTaskInfo nullTaskInfo : list) {
            if (StringUtil.isEmpty(nullTaskInfo.getTaskName())) {
                linkLog.append(TASK_Q).append("任务名不能为空");
                throw new NullChainException(linkLog.toString());
            }
            if (!keys.add(nullTaskInfo.getTaskName())) {
                throw new NullChainException(linkLog.append(TASK_Q)
                        .append("任务组存在重复任务名: ").append(nullTaskInfo.getTaskName()).toString());
            }
        }
        ExecutorService executor = ThreadFactoryUtil.getExecutorService(threadFactoryName);
        if (executor == null) {
            throw new NullChainException(linkLog.append(TASK_Q)
                    .append("任务组线程池不存在: ").append(threadFactoryName).toString());
        }
        // 保存 linkLog 的快照，为每个并发任务创建独立的副本，避免并发修改问题
        String linkLogSnapshot = linkLog.toString();
        List<String> acceptedKeys = new ArrayList<>();
        List<Future<Object>> futures = new ArrayList<>();
        NullChainException submissionError = null;
        for (NullGroupTask.NullTaskInfo nullTaskInfo : list) {
            String taskName = nullTaskInfo.getTaskName();
            Object[] params = nullTaskInfo.getParams();
            StringBuilder taskLinkLog = new StringBuilder(linkLogSnapshot);
            try {
                NullTask nullTask = getNullTask(taskName);
                if (executor.isShutdown()) {
                    throw new RejectedExecutionException("任务组线程池已关闭: " + threadFactoryName);
                }
                Future<Object> submit = executor.submit(() -> {
                    try {
                        Object run = taskRun((T) preValue, nullTask, taskLinkLog, params);
                        return Null.is(run) ? null : run;
                    } catch (Exception e) {
                        throw new NullChainException(e, taskLinkLog.append(TASK_Q)
                                .append("任务组子项失败: ").append(taskName).toString());
                    }
                });
                acceptedKeys.add(taskName);
                futures.add(submit);
            } catch (Throwable e) {
                submissionError = new NullChainException(e, taskLinkLog.append(TASK_Q)
                        .append("任务组提交失败: ").append(taskName).append(": ").append(e.getMessage()).toString());
                break;
            }
        }
        Map<String, Object> nullChainMap = new LinkedHashMap<>();
        List<Throwable> failures = waitGroupFutures(futures, acceptedKeys, nullChainMap,
                nullGroupTask.getClass().getName(), TASK_Q);
        if (submissionError != null) {
            addSuppressedFailures(submissionError, failures);
            throw submissionError;
        }
        throwGroupFailures(failures, TASK_Q);
        linkLog.append(TASK_ARROW);
        return NullBuild.noEmpty(nullChainMap);
    }

    /**
     * 执行 NF 任务组。规则与 Java 任务组一致：预检键、等待全部已提交项、失败整组失败。
     */
    private NullTaskList.NullNode <Map<String, Object>> __nfTasks__(Object preValue, NullGroupNfTask nullGroupNfTask, String threadFactoryName) {
        NullGroupNfTask.NullTaskInfo[] list = nullGroupNfTask.getList();
        if (list == null) {
            throw new NullChainException(linkLog.append(NFTASKS_Q).append("任务组不能为空").toString());
        }
        Set<String> keys = new LinkedHashSet<>();
        //脚本内容不能是空
        for (NullGroupNfTask.NullTaskInfo nullTaskInfo : list) {
            if (Null.is(nullTaskInfo.getNfContext())) {
                linkLog.append(NFTASKS_Q).append("脚本内容不能为空");
                throw new NullChainException(linkLog.toString());
            }
            if (StringUtil.isEmpty(nullTaskInfo.getKey())) {
                throw new NullChainException(linkLog.append(NFTASKS_Q)
                        .append("任务键不能为空").toString());
            }
            if (!keys.add(nullTaskInfo.getKey())) {
                throw new NullChainException(linkLog.append(NFTASKS_Q)
                        .append("任务组存在重复任务键: ").append(nullTaskInfo.getKey()).toString());
            }
        }
        ExecutorService executor = ThreadFactoryUtil.getExecutorService(threadFactoryName);
        if (executor == null) {
            throw new NullChainException(linkLog.append(NFTASKS_Q)
                    .append("任务组线程池不存在: ").append(threadFactoryName).toString());
        }
        String linkLogSnapshot = linkLog.toString();
        List<String> acceptedKeys = new ArrayList<>();
        List<Future<Object>> futures = new ArrayList<>();
        NullChainException submissionError = null;
        for (NullGroupNfTask.NullTaskInfo nullTaskInfo : list) {
            String key = nullTaskInfo.getKey();
            StringBuilder taskLinkLog = new StringBuilder(linkLogSnapshot);
            try {
                if (executor.isShutdown()) {
                    throw new RejectedExecutionException("任务组线程池已关闭: " + threadFactoryName);
                }
                Future<Object> submit = executor.submit(() -> {
                    try {
                        Object run = __nfTask__(preValue, nullTaskInfo.getNfContext(), threadFactoryName,
                                nullTaskInfo.getLogger(), nullTaskInfo.getParams());
                        return Null.is(run) ? null : run;
                    } catch (Exception e) {
                        throw new NullChainException(e, taskLinkLog.append(NFTASKS_Q)
                                .append("任务组子项失败: ").append(key).toString());
                    }
                });
                acceptedKeys.add(key);
                futures.add(submit);
            } catch (Throwable e) {
                submissionError = new NullChainException(e, taskLinkLog.append(NFTASKS_Q)
                        .append("任务组提交失败: ").append(key).append(": ").append(e.getMessage()).toString());
                break;
            }
        }
        Map<String, Object> nullChainMap = new LinkedHashMap<>();
        List<Throwable> failures = waitGroupFutures(futures, acceptedKeys, nullChainMap,
                nullGroupNfTask.getClass().getName(), NFTASKS_Q);
        if (submissionError != null) {
            addSuppressedFailures(submissionError, failures);
            throw submissionError;
        }
        throwGroupFailures(failures, NFTASKS_Q);
        linkLog.append(NFTASKS_ARROW);
        return NullBuild.noEmpty(nullChainMap);
    }

    /**
     * 按输入顺序等待已提交子项。全部结束时把成功值写入结果；失败收集后由调用方统一报告。
     * 等待被中断时立即恢复中断标志、取消剩余子项并抛出。
     */
    private List<Throwable> waitGroupFutures(List<Future<Object>> futures, List<String> keys,
                                             Map<String, Object> results, String groupName,
                                             String failureMarker) {
        List<Throwable> failures = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                Object run = futures.get(i).get();
                if (!Null.is(run)) {
                    results.put(keys.get(i), run);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                for (int j = i; j < futures.size(); j++) {
                    futures.get(j).cancel(true);
                }
                throw new NullChainException(e, linkLog.append(failureMarker)
                        .append("任务组等待被中断: ").append(groupName).toString());
            } catch (ExecutionException e) {
                failures.add(e.getCause() == null ? e : e.getCause());
            } catch (CancellationException e) {
                failures.add(new NullChainException(e, linkLog.append(failureMarker)
                        .append("任务组子项被取消: ").append(keys.get(i)).toString()));
            }
        }
        return failures;
    }

    /**
     * 按输入顺序报告失败：第一项为主异常，其余作为 suppressed 保留任务标识。
     */
    private void throwGroupFailures(List<Throwable> failures, String failureMarker) {
        if (failures.isEmpty()) {
            return;
        }
        Throwable first = failures.get(0);
        NullChainException main = first instanceof NullChainException
                ? (NullChainException) first
                : new NullChainException(first, linkLog.append(failureMarker).append("任务组子项失败").toString());
        for (int i = 1; i < failures.size(); i++) {
            Throwable failure = failures.get(i);
            NullChainException suppressed = failure instanceof NullChainException
                    ? (NullChainException) failure
                    : new NullChainException(failure, linkLog.append(failureMarker).append("任务组子项失败").toString());
            main.addSuppressed(suppressed);
        }
        throw main;
    }

    private void addSuppressedFailures(Throwable main, List<Throwable> failures) {
        for (Throwable failure : failures) {
            if (failure != main) {
                main.addSuppressed(failure);
            }
        }
    }


    private NullTaskList.NullNode __task__(Object preValue,String classPath, Object... params) {
        NullTask nullTask = getNullTask(classPath);
        try {
            Object run = taskRun((T)preValue, nullTask, linkLog, params);
            if (Null.is(run)) {
                linkLog.append(TASK_Q);
                return NullBuild.empty();
            }
            linkLog.append(TASK_ARROW);
            return NullBuild.noEmpty(run);
        }  catch (Exception e) {
            linkLog.append(TASK_Q).append(TASK_IN);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
    }

    private NullTask getNullTask(String taskName) {
        NullTask nullTask = NullTaskFactory.getTask(taskName);
        if (nullTask == null) {
            //如果没有找到那么尝试加载任务类：先不初始化校验类型，实例化后原子注册
            try {
                nullTask = NullTaskFactory.loadTaskByName(taskName);
            } catch (NullChainException e) {
                throw new NullChainException(e, linkLog.append(TASK_Q).append(taskName)
                        .append(" 任务不存在或加载失败").toString());
            }
        }
        return nullTask;
    }


    private Object __nfTask__(Object preValue,String nfContext, String threadFactoryName, Logger logger, Object[] params) {
        //校验线程池是否存在；平台线程下保持显式池不参与存活回收的语义。
        ThreadFactoryUtil.addExecutorService(threadFactoryName);
        Map<String, Object> mainSystemContext = new HashMap<>();
        // 使用 $ 前缀标识系统变量，避免与用户定义的变量名冲突
        mainSystemContext.put("$threadFactoryName", threadFactoryName);
        mainSystemContext.put("$preValue", preValue);//上一个任务的值
        mainSystemContext.put("$params", params == null ? NullConstants.EMPTY_OBJECT_ARRAY : params);
        return NfMain.run(nfContext, logger, mainSystemContext);
    }


    private  < R> R taskRun(T value, NullTask<T, R> nullTask, StringBuilder linkLog, Object... params) throws Exception {
        Map<String, Object> map = new HashMap<>();
        Object[] objects = params == null ? NullConstants.EMPTY_OBJECT_ARRAY : params;
        //校验参数类型和长度
        NullType nullType = nullTask.checkTypeParams();
        try {
            if (nullType != null) {
                nullType.checkType(objects, map);
            }
        } catch (Exception e) {
            throw new NullChainCheckException(e, linkLog.append(TASK_Q).append(nullTask.getClass().getName()).append(TASK_PARAM_VALIDATION_FAILED).toString());
        }
        NullChain<Object>[] nullChains = NullBuild.arrayToNullChain(objects);
        nullTask.init(value, nullChains, map);
        return nullTask.run(value, nullChains, map);
    }

    private  <R> R toolRun(T value, NullTool<T, R> nullTool, StringBuilder linkLog, Object... params) throws NullChainCheckException {
        Map<String, Object> map = new HashMap<>();
        Object[] objects = params == null ? NullConstants.EMPTY_OBJECT_ARRAY : params;
        //校验参数类型和长度
        NullType nullType = nullTool.checkTypeParams();
        try {
            if (nullType != null) {
                nullType.checkType(objects, map);
            }
        } catch (Exception e) {
            throw new NullChainCheckException(e, linkLog.append(TOOL_Q).append(nullTool.getClass().getName()).append(TOOL_PARAM_VALIDATION_FAILED).toString());
        }
        NullChain<Object>[] nullChains = NullBuild.arrayToNullChain(objects);
        try {
            nullTool.init(value, nullChains, map);
        } catch (Exception e) {
            throw new NullChainCheckException(e, linkLog.append(TOOL_Q).append(nullTool.getClass().getName()).append(TOOL_INIT_FAILED).toString());
        }
        try {
            return nullTool.run(value, nullChains, map);
        } catch (Exception e) {
            throw new NullChainCheckException(e, linkLog.append(TOOL_Q).append(nullTool.getClass().getName()).append(TOOL_RUN_FAILED).toString());
        }

    }

}
