package com.gitee.huanminabc.nullchain.registry;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.tool.NullTool;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Null 工具与任务的共享注册表。
 *
 * <p>这是框架内部 API，用于统一管理手动注册、内置注册、动态加载任务以及 Spring 上下文
 * 注册的条目。业务代码不应直接依赖本类，公开入口仍是
 * {@link com.gitee.huanminabc.nullchain.tool.NullToolFactory} 和
 * {@link com.gitee.huanminabc.nullchain.task.NullTaskFactory}。</p>
 *
 * <p>所有条目和归属信息由同一把 {@link ReentrantReadWriteLock} 保护，查询使用读锁，
 * 写入使用写锁；整批发布在单次写锁内完成冲突检查与写入，失败不会留下任何条目。
 * 注册表不向外部暴露可变的内部 Map。</p>
 *
 * <p>Spring 上下文实例作为条目的 owner；手动和内置注册使用 {@link #MANUAL_OWNER}。
 * 动态任务单独保存在 {@code dynamicTasks} 中，可替换手动/内置或先前的动态任务，但不能
 * 覆盖 Spring 上下文拥有的条目。上下文关闭时只移除 owner 身份相同（{@code ==}）的条目，
 * 不影响手动、内置、动态或其他上下文的注册。</p>
 *
 * @author huanmin
 * @since 2.0.0
 */
public final class NullBeanRegistry {

    /**
     * 手动注册与内置注册的归属哨兵。
     */
    public static final Object MANUAL_OWNER = new Owner("manual");

    /**
     * 动态任务冲突诊断中使用的归属哨兵。动态任务实际保存在独立的
     * {@code dynamicTasks} 映射中，不参与按 owner 清理。
     */
    public static final Object DYNAMIC_OWNER = new Owner("dynamic");

    private static final NullBeanRegistry INSTANCE = new NullBeanRegistry();

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Lock readLock = lock.readLock();
    private final Lock writeLock = lock.writeLock();

    private final Map<String, NullTool<?, ?>> tools = new HashMap<>();
    private final Map<String, NullTask<?, ?>> tasks = new HashMap<>();
    private final Map<String, NullTask<?, ?>> dynamicTasks = new HashMap<>();
    private final Map<String, Object> toolOwners = new HashMap<>();
    private final Map<String, Object> taskOwners = new HashMap<>();

    private NullBeanRegistry() {
    }

    /**
     * 获取进程内唯一的注册表实例。
     *
     * @return 注册表实例
     */
    public static NullBeanRegistry getInstance() {
        return INSTANCE;
    }

    /**
     * 按名称查询工具。
     *
     * @param name 工具类的全限定名
     * @return 已注册的工具，不存在时返回 {@code null}
     */
    public NullTool<?, ?> getTool(String name) {
        readLock.lock();
        try {
            return tools.get(name);
        } finally {
            readLock.unlock();
        }
    }

    /**
     * 按名称查询任务。动态加载的任务优先，其次是手动、内置和 Spring 注册的任务。
     *
     * @param name 任务类的全限定名
     * @return 已注册的任务，不存在时返回 {@code null}
     */
    public NullTask<?, ?> getTask(String name) {
        readLock.lock();
        try {
            NullTask<?, ?> dynamicTask = dynamicTasks.get(name);
            if (dynamicTask != null) {
                return dynamicTask;
            }
            return tasks.get(name);
        } finally {
            readLock.unlock();
        }
    }

    /**
     * 仅当名称未被占用时注册手动工具。
     *
     * @param name 工具类的全限定名
     * @param tool 工具实例
     * @return 本次注册的实例；名称已存在时返回已有实例
     */
    public NullTool<?, ?> putManualToolIfAbsent(String name, NullTool<?, ?> tool) {
        writeLock.lock();
        try {
            NullTool<?, ?> existing = tools.get(name);
            if (existing != null) {
                return existing;
            }
            tools.put(name, tool);
            toolOwners.put(name, MANUAL_OWNER);
            return tool;
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 严格注册手动工具，名称已存在时抛出异常。
     *
     * @param name 工具类的全限定名
     * @param tool 工具实例
     */
    public void putManualTool(String name, NullTool<?, ?> tool) {
        writeLock.lock();
        try {
            if (tools.containsKey(name)) {
                throw new NullChainException("已经存在工具:{}", name);
            }
            tools.put(name, tool);
            toolOwners.put(name, MANUAL_OWNER);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 仅当名称未被占用时注册手动任务。
     *
     * @param name 任务类的全限定名
     * @param task 任务实例
     * @return 本次注册的实例；名称已存在（含动态任务）时返回已有实例
     */
    public NullTask<?, ?> putManualTaskIfAbsent(String name, NullTask<?, ?> task) {
        writeLock.lock();
        try {
            NullTask<?, ?> existing = dynamicTasks.get(name);
            if (existing != null) {
                return existing;
            }
            existing = tasks.get(name);
            if (existing != null) {
                return existing;
            }
            tasks.put(name, task);
            taskOwners.put(name, MANUAL_OWNER);
            return task;
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 严格注册手动任务，名称已存在（含动态任务）时抛出异常。
     *
     * @param name 任务类的全限定名
     * @param task 任务实例
     */
    public void putManualTask(String name, NullTask<?, ?> task) {
        writeLock.lock();
        try {
            if (tasks.containsKey(name) || dynamicTasks.containsKey(name)) {
                throw new NullChainException("已经存在任务:{}", name);
            }
            tasks.put(name, task);
            taskOwners.put(name, MANUAL_OWNER);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 注册或替换动态任务。手动、内置和已有动态任务允许被可信字节码原子替换；
     * Spring 上下文拥有的同名任务不可覆盖。
     *
     * @param name 任务类的全限定名
     * @param task 任务实例
     */
    public void putDynamicTask(String name, NullTask<?, ?> task) {
        writeLock.lock();
        try {
            if (tasks.containsKey(name) && taskOwners.get(name) != MANUAL_OWNER) {
                throw new NullChainException("动态任务 {} 与 Spring 注册任务冲突", name);
            }
            // 动态任务单列保存，不写入 taskOwners；手动/内置条目保留原 owner，
            // 仅由 dynamicTasks 的优先级遮蔽，仍参与 Spring 冲突检查。
            dynamicTasks.put(name, task);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 整批发布某个 owner 的工具和任务。
     *
     * <p>先在同一把写锁内完成全部冲突检查：同 owner 的已有键幂等跳过，其他 owner
     * （手动、内置、动态或其他上下文）占用同键时抛出 {@link NullChainException}。
     * 全部通过后才写入条目，失败不会留下任何条目。</p>
     *
     * @param owner    Spring 上下文等归属对象
     * @param newTools 待发布工具，键为声明类型的全限定名
     * @param newTasks 待发布任务，键为声明类型的全限定名
     */
    public void publish(Object owner, Map<String, ? extends NullTool<?, ?>> newTools,
                        Map<String, ? extends NullTask<?, ?>> newTasks) {
        if (owner == null) {
            throw new NullChainException("注册归属 owner 不能为空");
        }
        writeLock.lock();
        try {
            if (newTools != null) {
                for (Map.Entry<String, ? extends NullTool<?, ?>> entry : newTools.entrySet()) {
                    String name = entry.getKey();
                    NullTool<?, ?> existing = tools.get(name);
                    if (existing != null && toolOwners.get(name) != owner) {
                        throw new NullChainException("工具 {} 已被 {} 占用, 当前注册归属 {}",
                                name, toolOwners.get(name), owner);
                    }
                }
            }
            if (newTasks != null) {
                for (Map.Entry<String, ? extends NullTask<?, ?>> entry : newTasks.entrySet()) {
                    String name = entry.getKey();
                    if (dynamicTasks.containsKey(name)) {
                        throw new NullChainException("任务 {} 已被 {} 占用, 当前注册归属 {}",
                                name, DYNAMIC_OWNER, owner);
                    }
                    NullTask<?, ?> existing = tasks.get(name);
                    if (existing != null && taskOwners.get(name) != owner) {
                        throw new NullChainException("任务 {} 已被 {} 占用, 当前注册归属 {}",
                                name, taskOwners.get(name), owner);
                    }
                }
            }
            if (newTools != null) {
                for (Map.Entry<String, ? extends NullTool<?, ?>> entry : newTools.entrySet()) {
                    String name = entry.getKey();
                    if (!tools.containsKey(name)) {
                        tools.put(name, entry.getValue());
                        toolOwners.put(name, owner);
                    }
                }
            }
            if (newTasks != null) {
                for (Map.Entry<String, ? extends NullTask<?, ?>> entry : newTasks.entrySet()) {
                    String name = entry.getKey();
                    if (!tasks.containsKey(name)) {
                        tasks.put(name, entry.getValue());
                        taskOwners.put(name, owner);
                    }
                }
            }
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 移除某个 owner 仍拥有的工具和任务条目。仅按 owner 身份（{@code ==}）判断，
     * 不影响手动、内置、动态或其他上下文的条目。
     *
     * @param owner 归属对象
     */
    public void unregisterOwner(Object owner) {
        if (owner == null) {
            return;
        }
        writeLock.lock();
        try {
            Iterator<Map.Entry<String, Object>> toolIterator = toolOwners.entrySet().iterator();
            while (toolIterator.hasNext()) {
                Map.Entry<String, Object> entry = toolIterator.next();
                if (entry.getValue() == owner) {
                    tools.remove(entry.getKey());
                    toolIterator.remove();
                }
            }
            Iterator<Map.Entry<String, Object>> taskIterator = taskOwners.entrySet().iterator();
            while (taskIterator.hasNext()) {
                Map.Entry<String, Object> entry = taskIterator.next();
                if (entry.getValue() == owner) {
                    tasks.remove(entry.getKey());
                    taskIterator.remove();
                }
            }
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * 判断任务键是否已被手动、内置、Spring 或动态任务占用。
     *
     * @param name 任务类的全限定名
     * @return 已占用返回 {@code true}
     */
    public boolean containsTaskKey(String name) {
        readLock.lock();
        try {
            return tasks.containsKey(name) || dynamicTasks.containsKey(name);
        } finally {
            readLock.unlock();
        }
    }

    /**
     * 可读的 owner 哨兵。
     */
    private static final class Owner {
        private final String name;

        private Owner(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
