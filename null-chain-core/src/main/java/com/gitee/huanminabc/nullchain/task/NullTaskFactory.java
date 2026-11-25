package com.gitee.huanminabc.nullchain.task;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullTaskClassLoader;
import com.gitee.huanminabc.nullchain.registry.NullBeanRegistry;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedInputStream;
import java.io.File;
import java.nio.file.Files;

/**
 * @author huanmin
 * @date 2024/11/22
 */
@Slf4j
public class NullTaskFactory {

    /**
     * 获取已注册的任务。
     *
     * @param clazzName 任务类的全限定名
     * @return 已注册的任务，不存在时返回 {@code null}
     */
    public static NullTask getTask(String clazzName) {
        return (NullTask) NullBeanRegistry.getInstance().getTask(clazzName);
    }

    /**
     * 以不初始化方式加载并校验任务类。
     *
     * <p>先使用线程上下文类加载器（TCCL），加载失败时回退到
     * {@link NullTaskFactory} 自身的类加载器。类加载与类型校验均不会触发类的静态初始化，
     * 因此可以用于在允许初始化前确认目标类型。</p>
     *
     * @param className 任务类的全限定名
     * @return 校验通过的任务类型
     * @throws NullChainException 类不存在、加载失败或类型不是 {@link NullTask}，保留原始 cause
     */
    public static Class<?> checkTaskClass(String className) {
        if (className == null || className.trim().isEmpty()) {
            throw new NullChainException("任务类名不能为空");
        }
        ClassLoader ownClassLoader = NullTaskFactory.class.getClassLoader();
        ClassLoader contextClassLoader = Thread.currentThread().getContextClassLoader();
        ClassLoader firstClassLoader = contextClassLoader != null ? contextClassLoader : ownClassLoader;
        Class<?> taskClass;
        try {
            taskClass = loadClassWithoutInit(className, firstClassLoader);
        } catch (ClassNotFoundException | LinkageError firstFailure) {
            if (firstClassLoader == ownClassLoader) {
                throw new NullChainException(firstFailure, "任务类 {} 加载失败", className);
            }
            try {
                taskClass = loadClassWithoutInit(className, ownClassLoader);
            } catch (ClassNotFoundException | LinkageError secondFailure) {
                secondFailure.addSuppressed(firstFailure);
                throw new NullChainException(secondFailure, "任务类 {} 加载失败", className);
            }
        }
        if (!NullTask.class.isAssignableFrom(taskClass)) {
            throw new NullChainException(new ClassCastException(className + " 不是 NullTask 的实现"),
                    "类 {} 不是任务,没有实现 NullTask", className);
        }
        return taskClass;
    }

    /**
     * 按类名加载任务实例。先查询已注册任务；未命中时以不初始化方式加载并校验类型，
     * 再实例化并原子注册。并发场景下如果其他线程已经注册同名任务，返回已存在的实例。
     *
     * <p>类名来自可信制品，调用方负责在传入前核验来源。</p>
     *
     * @param className 任务类的全限定名
     * @return 已注册或新注册的任务实例
     * @throws NullChainException 类不存在、不是任务类型或实例化失败，保留原始 cause
     */
    public static NullTask loadTaskByName(String className) {
        NullTask existing = getTask(className);
        if (existing != null) {
            return existing;
        }
        Class<?> taskClass = checkTaskClass(className);
        NullTask task;
        try {
            task = (NullTask) taskClass.newInstance();
        } catch (Exception | LinkageError e) {
            throw new NullChainException(e, "任务 {} 实例化失败", className);
        }
        return (NullTask) NullBeanRegistry.getInstance().putManualTaskIfAbsent(className, task);
    }

    //注册任务
    public static void registerTask(Class<? extends NullTask> task) {
        try {
            String name = task.getName();
            if (getTask(name) != null) {
                log.warn("注册任务失败: 已经存在任务:{}", name);
                return;
            }
            NullTask nullTask = task.newInstance();
            NullTask existing = (NullTask) NullBeanRegistry.getInstance().putManualTaskIfAbsent(name, nullTask);
            if (existing != nullTask) {
                log.warn("注册任务失败: 已经存在任务:{}", name);
            }
        } catch (Exception | LinkageError e) {
            log.error("注册任务失败 :", e);
        }
    }


    /**
     * @param className 类的全限定名 com.xxx.xxx.ClassName
     * @param data      类的字节码
     * @throws NullChainException 字节码为空、类定义失败、类型不是任务或实例化失败，保留原始 cause
     */
    public static void loadTaskClass(String className, byte[] data) {
        if (data == null || data.length == 0) {
            throw new NullChainException("{}字节码为空", className);
        }
        Class<?> aClass;
        try {
            aClass = new NullTaskClassLoader().findClass(className, data);
        } catch (Exception | LinkageError e) {
            throw new NullChainException(e, "加载任务类 {} 失败", className);
        }
        //判断类型是NULLTask的子类
        if (!NullTask.class.isAssignableFrom(aClass)) {
            throw new NullChainException(new ClassCastException(className + " 不是 NullTask 的实现"),
                    "类 {} 不是任务,没有实现 NullTask", className);
        }
        NullTask task;
        try {
            task = (NullTask) aClass.newInstance();
        } catch (Exception | LinkageError e) {
            throw new NullChainException(e, "任务 {} 实例化失败", className);
        }
        //注册成功才算加载完成，失败时保留原有注册
        NullBeanRegistry.getInstance().putDynamicTask(className, task);
    }

    /**
     * 通过文件路径加载任务
     *
     * @param className 类的全限定名 com.xxx.xxx.ClassName
     * @param filePath  类的路径
     * @throws NullChainException 文件不存在、读取失败或任务加载失败，保留原始 cause
     */
    public static void loadTaskClass(String className, String filePath) {
        File read = new File(filePath);
        //判断文件是否存在
        if (!read.exists()) {
            throw new NullChainException("文件不存在:" + filePath);
        }
        byte[] data = new byte[(int) read.length()];
        try (BufferedInputStream fis = new BufferedInputStream(Files.newInputStream(read.toPath()))) {
            int read1 = fis.read(data);
            if (read1 != data.length) {
                throw new NullChainException("读取文件失败:" + filePath);
            }
        } catch (NullChainException e) {
            throw e;
        } catch (Exception e) {
            throw new NullChainException(e, "读取任务类文件 {} 失败", filePath);
        }
        loadTaskClass(className, data);
    }


    //注册任务 ,内部使用
    public static void __registerTask__(NullTask task) {
        if (task == null) {
            throw new NullChainException("任务不能为空");
        }
        String name = task.getClass().getName();
        NullBeanRegistry.getInstance().putManualTask(name, task);
    }

    private static Class<?> loadClassWithoutInit(String className, ClassLoader classLoader) throws ClassNotFoundException {
        return Class.forName(className, false, classLoader);
    }

}
