package com.gitee.huanminabc.nullchain.tool;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.registry.NullBeanRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * @author huanmin
 * @date 2024/11/22
 */
@Slf4j
public class NullToolFactory {

    //注册转换器
    public static void registerTool(Class<? extends NullTool> tool) {
        try {
            String name = tool.getName();
            if (NullBeanRegistry.getInstance().getTool(name) != null) {
                log.warn("注册工具失败: 已经存在工具:{}", name);
                return;
            }
            NullTool nullTool = tool.newInstance();
            NullTool existing = (NullTool) NullBeanRegistry.getInstance().putManualToolIfAbsent(name, nullTool);
            if (existing != nullTool) {
                log.warn("注册工具失败: 已经存在工具:{}", name);
            }
        } catch (Exception | LinkageError e) {
            log.error("注册工具失败: ", e);
        }
    }

    //获取转换器
    public static <T, R> NullTool<T, R> getTool(Class<? extends NullTool<T, R>> clazz) {
        //获取转换器的类型
        String name = clazz.getName();
        //获取转换器
        return (NullTool<T, R>) NullBeanRegistry.getInstance().getTool(name);
    }

    //内部自己使用的注册任务
    public static void __registerTool__(NullTool tool) {
        if (tool == null) {
            throw new NullChainException("工具不能为空");
        }
        String name = tool.getClass().getName();
        NullBeanRegistry.getInstance().putManualTool(name, tool);
    }

}
