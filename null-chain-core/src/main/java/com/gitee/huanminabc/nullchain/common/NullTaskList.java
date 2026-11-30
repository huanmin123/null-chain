package com.gitee.huanminabc.nullchain.common;

import com.gitee.huanminabc.jcommon.multithreading.context.AsyncTaskContext;
import com.gitee.huanminabc.jcommon.multithreading.context.AsyncTaskSnapshot;
import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.nullchain.common.function.NullTaskFun;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Null任务列表管理类
 *
 * <p>每个普通链对象拥有一个任务列表节点。中间操作基于父节点 {@link #fork()} 生成子节点，
 * 父节点只保留共享前缀并在第一次终结时缓存结果，因此分支之间不会相互污染，同一前缀也只执行一次。</p>
 *
 * <p>执行状态分为未开始、同步执行中、异步执行中、成功和失败。成功结果（包括空结果）可重复读取，
 * 失败保持原始原因；同步终结遇到未完成的异步段时立即拒绝，不启动或消费任何任务。</p>
 *
 * @author huanmin
 * @version 1.1.1
 * @since 1.0.0
 */
@Slf4j
public class NullTaskList implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final Executor CONTEXT_AWARE_COMMON_POOL =
            command -> ForkJoinPool.commonPool().execute(AsyncTaskContext.wrap(command));

    /**
     * 任务组协调线程。组节点会在子任务池上嵌套等待，若当前线程属于同一池，
     * 改由该协调线程只执行组节点，避免占住子任务所需的工作线程。
     */
    private static final AtomicLong GROUP_COORDINATOR_COUNTER = new AtomicLong();
    private static final Executor GROUP_COORDINATOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable,
                "null-chain-group-coordinator-" + GROUP_COORDINATOR_COUNTER.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Null任务节点 - 表示任务执行的结果
     *
     * <p>该类封装了任务执行的结果，包括值本身和是否为空的状态。
     * 它用于在任务链中传递执行结果，确保空值安全。</p>
     *
     * @param <T> 节点值的类型
     */
    public static class NullNode<T> implements Serializable {
        private static final long serialVersionUID = 1L;

        /**
         * 是否为空值，true表示值为null，false表示值不为null
         */
        public boolean isNull;

        /**
         * 当前任务的值
         */
        public T value;

        /**
         * 是否异步执行，true表示开启异步，false表示没有开启（默认）
         */
        public boolean async = false;

        /**
         * 创建一个空的Null节点
         *
         * <p>构造一个表示空值的节点，isNull为true。</p>
         */
        public NullNode() {
            this.isNull = true;
        }

        /**
         * 创建一个非空的Null节点
         *
         * <p>根据给定的值创建一个节点。如果值为null，则isNull为true；否则isNull为false。</p>
         *
         * @param value 节点的值，可以为null
         */
        public NullNode(T value) {
            this.value = value;
            this.isNull = (value == null);
        }

        /**
         * 创建一个Null节点（完整参数）
         *
         * <p>使用指定的值、空值状态和异步标志创建节点。</p>
         *
         * @param value 节点的值
         * @param isNull 是否为空值
         * @param async 是否异步执行
         */
        public NullNode(T value, boolean isNull, boolean async) {
            this.value = value;
            this.isNull = isNull;
            this.async = async;
        }
    }

    /**
     * 收集器，用于收集任务执行过程中的中间结果
     */
    @Getter
    @Setter
    private transient NullCollect collect;

    /**
     * 单任务快路径。普通链每个节点通常只有一个任务，此时不创建 LinkedList；
     * 出现第二个任务后再迁移到 tasks。
     */
    private transient NullTaskFunAbs singleTask;

    /**
     * 任务队列，存储当前分支新增的任务；仅在任务超过一个时创建。
     */
    private transient LinkedList<NullTaskFunAbs> tasks;

    /**
     * 共享前缀。普通链的中间操作创建子节点，前缀只执行一次。
     */
    private transient NullTaskList parent;

    /**
     * 最后一个任务的结果。成功终结后缓存，序列化快照也会保存。
     */
    protected NullNode lastResult;

    /**
     * 最后一个异步任务的执行结果。结果快照不序列化 Future，恢复后重新开始续接。
     */
    transient CompletableFuture<NullNode> lastAsyncFuture;

    /**
     * 当前线程工厂名称，用于获取对应的线程池
     */
    @Setter
    protected String currentThreadFactoryName = ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME;

    /**
     * 执行状态，属于临时状态，不进入序列化快照。
     */
    private transient ExecutionState state;

    /**
     * 失败原因。失败后重复终结抛出同一原因，不重跑已执行节点。
     */
    private transient Throwable failure;

    /**
     * 当前同步执行线程，用于并发终结时等待完成，以及识别同一线程的循环终结。
     */
    private transient Thread syncOwner;

    /**
     * 当前节点或其前缀是否已经跨过异步边界。跨过之后的后缀必须在线程池执行，
     * 不能因为交接 Future 提前完成而落回调用线程。
     */
    private transient volatile boolean asyncExecution;

    /**
     * 已执行任务产生的第一个非空中间值。只有一个历史值时直接保存在字段中，
     * 避免为每个普通链节点创建 ArrayList；出现第二个值后再迁移到 history。
     */
    private transient Object firstHistory;

    /**
     * 已执行任务产生的非空中间值，用于 collect 查询历史节点，不重放任务。
     * 仅在历史值超过一个时创建，首个值保存在 firstHistory。
     */
    private transient List<Object> history;

    private enum ExecutionState {
        NEW,
        RUNNING_SYNC,
        RUNNING_ASYNC,
        SUCCESS,
        FAILED
    }

    /**
     * 同步终结遇到未完成异步段或并发执行状态时抛出。该异常不缓存为链失败，
     * 异步段完成后仍可正常终结。
     */
    private static final class PendingAsyncException extends NullChainException {
        private static final long serialVersionUID = 1L;

        private PendingAsyncException(String message) {
            super(message);
        }
    }

    /**
     * 获取当前线程池
     *
     * <p>根据线程工厂名称获取对应的线程池。如果是默认线程且允许使用ForkJoinPool，
     * 则返回ForkJoinPool.commonPool()，因为这种线程池是共享任务的，基本不会有切换线程带来的性能损失，
     * 只适合快速且短小的任务。</p>
     *
     * @param forkJoinPool 是否允许使用ForkJoinPool
     * @return 线程池实例
     */
    protected Executor getCT(boolean forkJoinPool) {
        //如果是默认线程那么使用工作窃取线程 , 因为这种线程池是共享任务的基本不会有切换线程带来的性能损失,只适合快速且短小的任务
        if (forkJoinPool && ThreadFactoryUtil.DEFAULT_THREAD_FACTORY_NAME.equals(currentThreadFactoryName)) {
            return CONTEXT_AWARE_COMMON_POOL;
        }
        return ThreadFactoryUtil.getExecutorService(currentThreadFactoryName);
    }

    /**
     * 创建一个新的任务列表
     *
     * <p>任务和 collect 历史都延迟创建：首个任务保存在 singleTask，
     * 首个历史值保存在 firstHistory，避免空节点分配无用集合。</p>
     */
    public NullTaskList() {
        // 任务和 history 都延迟创建：首个任务走 singleTask，首个历史值走 firstHistory。
        state = ExecutionState.NEW;
    }

    /**
     * 创建一个共享当前前缀的新分支。前缀节点的结果由其自身缓存，
     * 分支只拥有后续新增任务。
     */
    public NullTaskList fork() {
        NullTaskList child = new NullTaskList();
        child.parent = this;
        child.currentThreadFactoryName = this.currentThreadFactoryName;
        return child;
    }

    /**
     * 恢复结果快照时必须重建临时执行状态。
     * tasks、collect、历史和异步 Future 不进入快照，恢复后由最后一个结果继续。
     */
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        this.singleTask = null;
        this.tasks = null;
        this.parent = null;
        this.collect = null;
        this.lastAsyncFuture = null;
        this.firstHistory = null;
        this.history = null;
        this.failure = null;
        this.state = this.lastResult != null ? ExecutionState.SUCCESS : ExecutionState.NEW;
        this.asyncExecution = false;
    }

    /**
     * 兼容旧快照和并发路径，补齐临时字段与执行状态。
     */
    private void ensureInitialized() {
        if (state == null) {
            state = (lastResult != null && !hasPendingTasks()) ? ExecutionState.SUCCESS : ExecutionState.NEW;
        }
    }

    private boolean hasPendingTasks() {
        return singleTask != null || (tasks != null && !tasks.isEmpty());
    }

    private int pendingTaskCount() {
        return (singleTask == null ? 0 : 1) + (tasks == null ? 0 : tasks.size());
    }

    private void clearPendingTasks() {
        singleTask = null;
        if (tasks != null) {
            tasks.clear();
        }
    }

    /**
     * 添加任务到任务列表
     *
     * <p>将任务添加到任务队列中。如果任务已经是NullTaskFunAbs类型，则直接添加；
     * 否则将其包装为NullTaskFunAbs后添加。</p>
     *
     * @param task 要添加的任务
     */
    public synchronized void add(NullTaskFun task) {
        ensureInitialized();
        NullTaskFunAbs adapted = adapt(task);
        if (tasks != null) {
            tasks.add(adapted);
            return;
        }
        if (singleTask == null) {
            singleTask = adapted;
            return;
        }
        tasks = new LinkedList<>();
        tasks.add(singleTask);
        tasks.add(adapted);
        singleTask = null;
    }

    private static NullTaskFunAbs adapt(NullTaskFun task) {
        if (task instanceof NullTaskFunAbs) {
            return (NullTaskFunAbs) task;
        }
        return new NullTaskFunAbs() {
            @Override
            public NullNode nodeTask(Object value) throws RuntimeException {
                return task.nodeTask(value);
            }
        };
    }

    /**
     * 运行所有任务并返回结果（非异步执行）
     *
     * <p>如果成功结果已经缓存，直接返回缓存值，包括空结果。失败后重复调用抛出同一原因。
     * 依赖未完成异步段的链不允许同步终结，调用时立即拒绝且不消费任务。</p>
     *
     * @param <T> 返回值的类型
     * @return 最后一个任务的结果
     */
    @SuppressWarnings("unchecked")
    public <T> NullNode<T> runTaskAll() {
        synchronized (this) {
            ensureInitialized();
            while (true) {
                if (state == ExecutionState.SUCCESS) {
                    return lastResult;
                }
                if (state == ExecutionState.FAILED) {
                    throw propagate(failure);
                }
                if (state == ExecutionState.RUNNING_ASYNC) {
                    throw new PendingAsyncException("NullChain 的异步结果尚未完成，不能同步终结");
                }
                if (state == ExecutionState.RUNNING_SYNC) {
                    if (syncOwner == Thread.currentThread()) {
                        throw new PendingAsyncException("NullChain 正在当前线程同步执行，不能循环终结");
                    }
                    // 其他线程正在执行同一链：等待其完成，随后复用成功或失败状态。
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new NullChainException(e);
                    }
                    continue;
                }
                if (hasPendingAsync()) {
                    throw new PendingAsyncException("NullChain 包含未执行的异步节点，不能同步终结");
                }
                state = ExecutionState.RUNNING_SYNC;
                syncOwner = Thread.currentThread();
                break;
            }
        }

        try {
            NullNode chain = resolvePrefixResult();
            chain = executeSyncTasks(chain);
            synchronized (this) {
                lastResult = chain;
                state = ExecutionState.SUCCESS;
                syncOwner = null;
                notifyAll();
            }
            return chain;
        } catch (PendingAsyncException e) {
            synchronized (this) {
                if (state == ExecutionState.RUNNING_SYNC) {
                    state = ExecutionState.NEW;
                    syncOwner = null;
                    notifyAll();
                }
            }
            throw e;
        } catch (Throwable e) {
            synchronized (this) {
                failure = e;
                state = ExecutionState.FAILED;
                syncOwner = null;
                notifyAll();
            }
            throw propagate(e);
        }
    }

    /**
     * 运行所有任务并返回结果（支持异步执行）
     *
     * <p>链中没有异步节点时与同步终结一致，回调在调用线程执行。存在异步节点时，
     * 异步标记之后的节点在对应线程池执行，回调在结果完成线程执行。</p>
     *
     * @param <T> 返回值的类型
     * @param supplier 成功回调，接收任务执行结果
     * @param ex 异常回调，接收执行过程中的异常，如果为null则记录日志
     */
    public <T> void runTaskAll(Consumer<NullNode<T>> supplier, Consumer<Throwable> ex) {
        boolean async = hasPendingAsync();
        if (!async) {
            NullNode<T> node;
            try {
                node = runTaskAll();
            } catch (Throwable e) {
                handleTerminalFailure(e, ex, false);
                return;
            }
            try {
                supplier.accept(node);
            } catch (Throwable e) {
                handleTerminalFailure(e, ex, false);
            }
            return;
        }

        CompletableFuture<NullNode> stage;
        try {
            stage = executeAsync();
        } catch (Throwable e) {
            handleTerminalFailure(e, ex, false);
            return;
        }
        // 异步链的终结回调统一投递到线程池，避免结果先完成时回调落回调用线程，
        // 同时保证异步上下文装饰器对回调生效。
        // 装饰器在 Future 完成时由线程池捕获当前线程上下文；若用户回调改写了完成线程的
        // trace 等上下文，该值会污染终结回调。因此在提交时先捕获调用方上下文，回调执行时恢复。
        AsyncTaskSnapshot contextSnapshot = AsyncTaskContext.capture();
        stage.whenCompleteAsync((node, error) -> {
            Runnable callback = contextSnapshot.wrap(() -> {
                if (error != null) {
                    handleTerminalFailure(unwrap(error), ex, true);
                    return;
                }
                try {
                    supplier.accept((NullNode<T>) node);
                } catch (Throwable e) {
                    handleTerminalFailure(e, ex, true);
                }
            });
            callback.run();
        }, getCT(false));
    }

    /**
     * 以独立完成句柄观察当前链值。成功空结果以 {@code null} 完成，失败保留原始原因。
     *
     * <p>返回值是共享计算结果的派生句柄：调用方完成或取消该句柄不会完成、取消
     * 或改写共享计算，也不会影响其他终结回调。</p>
     *
     * @param <T> 链值类型
     * @return 独立观察句柄
     */
    @SuppressWarnings("unchecked")
    public <T> CompletionStage<T> toCompletionStage() {
        CompletableFuture<NullNode> shared = executeAsync();
        CompletableFuture<T> observer = new CompletableFuture<>();
        shared.whenComplete((node, error) -> {
            if (error != null) {
                observer.completeExceptionally(unwrap(error));
            } else if (node == null || node.isNull) {
                observer.complete(null);
            } else {
                observer.complete((T) node.value);
            }
        });
        return observer;
    }

    /**
     * 收集链上已经执行的非空节点。调用前会先完成终结，但不会重放已执行的节点。
     *
     * @return 收集器
     */
    public NullCollect collectAll() {
        runTaskAll();
        NullCollect result = new NullCollect();
        collectHistory(result);
        return result;
    }

    /**
     * 异步执行当前节点并返回最终结果。可安全地由多个分支共享同一前缀。
     */
    private CompletableFuture<NullNode> executeAsync() {
        final NullNode cached;
        final NullTaskList prefix;
        final List<NullTaskFunAbs> localTasks;
        final CompletableFuture<NullNode> result;

        synchronized (this) {
            ensureInitialized();
            if (state == ExecutionState.SUCCESS) {
                return CompletableFuture.completedFuture(lastResult);
            }
            if (state == ExecutionState.FAILED) {
                return failedFuture(failure);
            }
            if (state == ExecutionState.RUNNING_ASYNC) {
                if (lastAsyncFuture != null) {
                    return lastAsyncFuture;
                }
                return failedFuture(new PendingAsyncException("NullChain 的异步结果尚未就绪"));
            }
            if (state == ExecutionState.RUNNING_SYNC) {
                return failedFuture(new PendingAsyncException("NullChain 正在同步执行，不能切换异步终结"));
            }
            state = ExecutionState.RUNNING_ASYNC;
            cached = lastResult;
            prefix = parent;
            localTasks = new ArrayList<>(pendingTaskCount());
            if (singleTask != null) {
                localTasks.add(singleTask);
            }
            if (tasks != null) {
                localTasks.addAll(tasks);
            }
            clearPendingTasks();
            result = new CompletableFuture<>();
            lastAsyncFuture = result;
        }

        // 完成共享 Future 前先写入状态，避免观察者拿到完成值时同步终结仍看到运行中。

        try {
            CompletableFuture<NullNode> startStage;
            boolean prefixAsync = false;
            if (cached != null) {
                startStage = CompletableFuture.completedFuture(cached);
            } else if (prefix != null) {
                startStage = prefix.executeAsync();
                prefixAsync = prefix.asyncExecution;
                if (prefixAsync) {
                    // 后缀继承前缀已跨过异步边界的事实，供后续任务组调度判断。
                    asyncExecution = true;
                }
            } else {
                startStage = CompletableFuture.completedFuture(null);
            }
            CompletableFuture<NullNode> taskStage;
            if (prefixAsync) {
                // 前缀已经异步执行时，后缀必须投递到线程池，避免已完成的 Future
                // 让 thenCompose 在调用线程直接执行。
                taskStage = startStage.thenComposeAsync(
                        start -> runTasksAsync(start, localTasks, 0), getCT(false));
            } else {
                taskStage = startStage.thenCompose(
                        start -> runTasksAsync(start, localTasks, 0));
            }
            taskStage.whenComplete((node, error) -> completeAsyncResult(result, node, error));
        } catch (Throwable e) {
            completeAsyncResult(result, null, e);
        }
        return result;
    }

    /**
     * 先写入共享成功或失败状态，再完成 Future。观察者看到完成值时，
     * 同步终结已经可以读取最终结果，无需等待其他终结回调。
     */
    private void completeAsyncResult(CompletableFuture<NullNode> result, NullNode node, Throwable error) {
        synchronized (this) {
            if (error == null) {
                lastResult = node;
                state = ExecutionState.SUCCESS;
            } else {
                failure = unwrap(error);
                state = ExecutionState.FAILED;
            }
            notifyAll();
        }
        if (error == null) {
            result.complete(node);
        } else {
            result.completeExceptionally(unwrap(error));
        }
    }

    /**
     * 同步执行当前节点的本地任务。
     */
    private NullNode executeSyncTasks(NullNode start) {
        NullNode chain = start;
        while (true) {
            NullTaskFunAbs task;
            synchronized (this) {
                if (singleTask != null) {
                    task = singleTask;
                    singleTask = null;
                } else if (tasks != null && !tasks.isEmpty()) {
                    task = tasks.poll();
                } else {
                    break;
                }
            }
            if (chain != null && chain.isNull && task.preNullEnd()) {
                synchronized (this) {
                    // 空节点之后的普通节点不可达，清掉避免后续分支误执行。
                    clearPendingTasks();
                }
                return chain;
            }
            NullNode next = task.nodeTask(chain == null ? null : chain.value);
            if (next == null) {
                next = new NullNode();
            }
            recordHistory(next.value);
            chain = next;
        }
        return chain != null ? chain : new NullNode();
    }

    /**
     * 异步执行本地任务。未遇到异步标记前在当前线程执行，遇到后切换到对应线程池，
     * 之后的节点在线程池中继续执行。
     */
    private CompletableFuture<NullNode> runTasksAsync(NullNode start, List<NullTaskFunAbs> localTasks, int index) {
        NullNode chain = start;
        int i = index;
        try {
            while (i < localTasks.size()) {
                NullTaskFunAbs task = localTasks.get(i);
                if (chain != null && chain.isNull && task.preNullEnd()) {
                    return CompletableFuture.completedFuture(chain);
                }
                // 组节点会在子任务池上嵌套等待。当前后缀已异步执行且线程池同名时，
                // 交给独立协调线程只执行该节点，目标池线程随即释放给组内子任务。
                String nestedPool = task.nestedThreadFactoryName();
                if (asyncExecution && nestedPool != null && nestedPool.equals(currentThreadFactoryName)) {
                    final NullNode groupStart = chain;
                    final int nextIndex = i + 1;
                    CompletableFuture<NullNode> grouped = CompletableFuture.supplyAsync(
                            () -> executeSingleTask(task, groupStart), GROUP_COORDINATOR);
                    if (nextIndex >= localTasks.size()) {
                        return grouped;
                    }
                    return grouped.thenComposeAsync(
                            node -> runTasksAsync(node, localTasks, nextIndex), getCT(false));
                }
                NullNode next = task.nodeTask(chain == null ? null : chain.value);
                if (next == null) {
                    next = new NullNode();
                }
                recordHistory(next.value);
                chain = next;
                i++;
                if (next.async) {
                    asyncExecution = true;
                    final NullNode asyncStart = next;
                    final int nextIndex = i;
                    Executor executor = getCT(!task.isHeavyTask());
                    CompletableFuture<NullNode> switched =
                            CompletableFuture.supplyAsync(() -> asyncStart, executor);
                    if (nextIndex >= localTasks.size()) {
                        return switched;
                    }
                    Executor nextExecutor = getCT(!localTasks.get(nextIndex).isHeavyTask());
                    return switched.thenComposeAsync(
                            node -> runTasksAsync(node, localTasks, nextIndex), nextExecutor);
                }
            }
            return CompletableFuture.completedFuture(chain != null ? chain : new NullNode());
        } catch (Throwable e) {
            return failedFuture(e);
        }
    }

    /**
     * 在协调线程执行单个组节点，不切换后续任务。
     */
    private NullNode executeSingleTask(NullTaskFunAbs task, NullNode chain) {
        NullNode next = task.nodeTask(chain == null ? null : chain.value);
        if (next == null) {
            next = new NullNode();
        }
        recordHistory(next.value);
        return next;
    }

    /**
     * 解析共享前缀的结果。
     */
    private NullNode resolvePrefixResult() {
        if (lastResult != null) {
            return lastResult;
        }
        NullTaskList prefix = parent;
        if (prefix != null) {
            return prefix.runTaskAll();
        }
        return null;
    }

    /**
     * 是否存在尚未完成的异步段。已成功或失败的节点不再阻塞同步终结。
     */
    private boolean hasPendingAsync() {
        NullTaskList prefix;
        synchronized (this) {
            ensureInitialized();
            if (state == ExecutionState.RUNNING_ASYNC) {
                return true;
            }
            if (state == ExecutionState.SUCCESS || state == ExecutionState.FAILED) {
                return false;
            }
            // 同步执行中的链由同步终结路径等待完成，不按异步段处理。
            if (state == ExecutionState.RUNNING_SYNC) {
                return false;
            }
            if (singleTask != null && singleTask.isAsyncBoundary()) {
                return true;
            }
            if (tasks != null && !tasks.isEmpty()) {
                if (tasks.size() == 1) {
                    if (tasks.getFirst().isAsyncBoundary()) {
                        return true;
                    }
                } else {
                    for (NullTaskFunAbs task : tasks) {
                        if (task.isAsyncBoundary()) {
                            return true;
                        }
                    }
                }
            }
            prefix = parent;
        }
        return prefix != null && prefix.hasPendingAsync();
    }

    /**
     * 记录已执行任务产生的非空节点值。
     */
    private void recordHistory(Object value) {
        if (value == null) {
            return;
        }
        synchronized (this) {
            if (history == null) {
                if (firstHistory == null) {
                    firstHistory = value;
                    return;
                }
                // 第二个值到达时，历史还包含 firstHistory、当前值和 tasks 中的后续节点；
                // 按这个上界一次性给足容量，避免 NullCheck 这类多任务列表反复扩容。
                history = new ArrayList<>(Math.max(2, pendingTaskCount() + 2));
                history.add(firstHistory);
                firstHistory = null;
            }
            history.add(value);
        }
    }

    /**
     * 按前缀到当前节点的顺序汇总历史值。
     */
    private void collectHistory(NullCollect target) {
        NullTaskList prefix;
        Object localFirstHistory;
        List<Object> localHistory;
        synchronized (this) {
            prefix = parent;
            localFirstHistory = firstHistory;
            localHistory = history == null ? null : new ArrayList<>(history);
        }
        if (prefix != null) {
            prefix.collectHistory(target);
        }
        if (localFirstHistory != null) {
            target.add(localFirstHistory);
        }
        if (localHistory != null) {
            for (Object value : localHistory) {
                target.add(value);
            }
        }
    }

    /**
     * 终结回调异常处理：同步路径无异常消费者时直接抛出，异步路径记录日志。
     *
     * <p>异常处理器自身失败时保留原失败和处理器失败两个原因，且不重复调用处理器。</p>
     */
    private void handleTerminalFailure(Throwable error, Consumer<Throwable> ex, boolean async) {
        Throwable cause = unwrap(error);
        if (ex != null) {
            try {
                ex.accept(cause);
                return;
            } catch (Throwable handlerFailure) {
                Throwable observed = unwrap(handlerFailure);
                if (observed != cause) {
                    observed.addSuppressed(cause);
                }
                if (async) {
                    log.error("NullChain 异步异常处理器执行失败: {}", observed.getMessage(), observed);
                    return;
                }
                throw propagate(observed);
            }
        }
        if (async) {
            log.error("NullChain 异步终结失败: {}", cause.getMessage(), cause);
            return;
        }
        throw propagate(cause);
    }

    /**
     * 将失败原因按原类型抛出，保留业务异常和原始 cause。
     */
    private static RuntimeException propagate(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof RuntimeException) {
            throw (RuntimeException) cause;
        }
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        throw new NullChainException(cause);
    }

    /**
     * 去除 CompletableFuture 包装，保留原始异常。
     */
    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static <T> CompletableFuture<T> failedFuture(Throwable error) {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.completeExceptionally(unwrap(error));
        return future;
    }
}
