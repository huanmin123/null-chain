package com.gitee.huanminabc.test.nullchain.core;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.gitee.huanminabc.nullchain.common.NullResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * NullResult 的 JSON 序列化契约测试。
 *
 * <p>验证从 fastjson 1.x 迁移到 fastjson2 后：</p>
 * <ul>
 *   <li>{@code @JSONType(serializeFeatures = WriteMapNullValue)} 仍然输出 null 字段</li>
 *   <li>带 {@code @JSONField(serialize = false)} 的 getter 不会进入 JSON</li>
 * </ul>
 */
public class NullResultJsonTest {

    @Test
    public void testNullDataIsWritten() {
        String json = JSON.toJSONString(NullResult.success());

        assertTrue(json.contains("\"data\":null"), json);
        assertTrue(json.contains("\"success\":true"), json);
        assertFalse(json.contains("\"body\""), json);
        assertFalse(json.contains("\"extBody\""), json);

        // 与 JsonResponseWriter 的实际输出入口保持一致
        String responseJson = JSONObject.toJSONString(NullResult.success());
        assertTrue(responseJson.contains("\"data\":null"), responseJson);
    }

    @Test
    public void testDataIsWritten() {
        String json = JSON.toJSONString(NullResult.success("payload"));

        assertTrue(json.contains("\"data\":\"payload\""), json);
        assertFalse(json.contains("\"body\""), json);
    }
}
