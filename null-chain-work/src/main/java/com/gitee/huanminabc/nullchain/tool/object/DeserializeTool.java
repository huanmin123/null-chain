package com.gitee.huanminabc.nullchain.tool.object;

import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.tool.NullTool;
import java.util.Map;

import java.io.ByteArrayInputStream;
import java.io.ObjectInputStream;

/**
 * 简要描述
 *
 * @Author: huanmin
 * @Date: 2025/3/24 22:20
 * @Version: 1.0
 * @Description: 文件作用详细描述....
 */
public class DeserializeTool implements NullTool<byte[],Object> {
    @Override
    public Object run(byte[] preValue, NullChain<?>[] params, Map<String, Object> context) throws Exception {
        // 反序列化：流由 try-with-resources 关闭，异常与 cause 原样向上抛出。
        // 序列化过滤策略沿用 JVM 已配置的 jdk.serialFilter，本工具不额外放宽或收紧。
        try (ByteArrayInputStream arrayInputStream = new ByteArrayInputStream(preValue);
             ObjectInputStream ois = new ObjectInputStream(arrayInputStream)) {
            return ois.readObject();
        }
    }
}
