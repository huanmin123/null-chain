package com.gitee.huanminabc.nullchain.boot;


import com.gitee.huanminabc.nullchain.common.NullBuild;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.registry.NullBeanRegistry;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.tool.NullTool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.util.ClassUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Null上下文注入器 - 自动注册Null链组件到Spring上下文
 * 
 * <p>该类负责在Spring容器刷新时自动扫描和注册带有{@link NullLabel}注解的组件。
 * 注册以所属 {@link ApplicationContext} 为单位：按声明类型作为稳定键，保留容器原始
 * Bean（包含代理），并把工具和任务作为一个批次原子发布到共享注册表。</p>
 *
 * <h3>主要功能：</h3>
 * <ul>
 *   <li>上下文归属：只处理自己所属上下文的刷新事件，父子上下文分别管理</li>
 *   <li>声明类型：优先使用 Bean 定义的声明类型，代理场景回退到目标类/用户类</li>
 *   <li>原子发布：整批冲突检查通过后一次写入，失败保持原状态</li>
 *   <li>生命周期：上下文关闭时只移除自身仍拥有的条目</li>
 * </ul>
 *
 * <h3>支持的类型：</h3>
 * <ul>
 *   <li>{@link NullTool}：工具类组件</li>
 *   <li>{@link NullTask}：任务类组件</li>
 * </ul>
 *
 * <h3>使用方式：</h3>
 * <p>在Spring Bean上添加{@link NullLabel}注解，该注入器会自动处理注册过程。</p>
 *
 * @author huanmin
 * @since 1.0.0
 * @version 2.0.0
 * @see NullLabel Null标签注解
 * @see NullTool Null工具接口
 * @see NullTask Null任务接口
 * @see ApplicationListener Spring应用监听器接口
 */
@Slf4j
public class InjectNullContext implements ApplicationListener<ContextRefreshedEvent>, ApplicationContextAware, DisposableBean {

    private volatile ApplicationContext ownContext;

    private volatile boolean registered;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.ownContext = applicationContext;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        ApplicationContext eventContext = event.getApplicationContext();
        // 只处理自己所属上下文的事件，父监听器不消费子上下文刷新事件
        if (ownContext == null || eventContext != ownContext) {
            return;
        }
        if (registered) {
            return;
        }
        synchronized (this) {
            if (registered) {
                return;
            }
            // 确保内置工具和任务已完成注册
            NullBuild.ensureRegistered();

            Map<String, Object> beansWithAnnotation = eventContext.getBeansWithAnnotation(NullLabel.class);
            Map<String, NullTool<?, ?>> tools = new LinkedHashMap<>();
            Map<String, NullTask<?, ?>> tasks = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : beansWithAnnotation.entrySet()) {
                String beanName = entry.getKey();
                Object bean = entry.getValue();
                Class<?> declaredType = resolveDeclaredType(eventContext, beanName, bean);
                String key = declaredType.getName();
                if (bean instanceof NullTool) {
                    if (tools.containsKey(key)) {
                        throw new NullChainException("同一个声明类型 {} 对应多个 NULL 工具 Bean", key);
                    }
                    tools.put(key, (NullTool<?, ?>) bean);
                } else if (bean instanceof NullTask) {
                    if (tasks.containsKey(key)) {
                        throw new NullChainException("同一个声明类型 {} 对应多个 NULL 任务 Bean", key);
                    }
                    tasks.put(key, (NullTask<?, ?>) bean);
                } else {
                    throw new NullChainException("NULL注解只能用于NULLTool和NULLTask, Bean: {}, 声明类型: {}",
                            beanName, key);
                }
            }

            // 整批发布：冲突检查与写入在注册表同一把锁内完成，失败不保留任何条目
            NullBeanRegistry.getInstance().publish(ownContext, tools, tasks);
            registered = true;
            log.info("NullSpringConfig init: 注册 {} 个工具, {} 个任务", tools.size(), tasks.size());
        }
    }

    /**
     * 解析 Bean 的声明类型，作为注册表的稳定键。
     *
     * <p>优先使用 BeanDefinition 的声明类型，避免已创建的单例代理返回运行时代理类；
     * BeanDefinition 不可用时回退到 AOP 目标类，再回退到用户类。</p>
     */
    private Class<?> resolveDeclaredType(ApplicationContext applicationContext, String beanName, Object bean) {
        try {
            if (applicationContext instanceof ConfigurableApplicationContext) {
                ConfigurableListableBeanFactory beanFactory =
                        ((ConfigurableApplicationContext) applicationContext).getBeanFactory();
                Class<?> declaredType = beanFactory.getBeanDefinition(beanName)
                        .getResolvableType().resolve();
                // 手动注册的单例通常没有声明类型信息，resolve() 会退化为 Object.class；
                // 此时继续回退到代理目标类，避免所有手工单例落到同一个 "java.lang.Object" 键。
                if (declaredType != null && declaredType != Object.class) {
                    return declaredType;
                }
            }
        } catch (RuntimeException ignored) {
            // BeanDefinition 不可用，回退到代理目标类/用户类
        }
        try {
            Class<?> targetClass = AopProxyUtils.ultimateTargetClass(bean);
            if (targetClass != null) {
                return targetClass;
            }
        } catch (RuntimeException ignored) {
            // 回退到用户类
        }
        return ClassUtils.getUserClass(bean.getClass());
    }

    @Override
    public void destroy() {
        // 只移除当前上下文仍拥有的条目，不影响手动、内置、动态或其他上下文的注册
        NullBeanRegistry.getInstance().unregisterOwner(ownContext);
        registered = false;
    }
}
