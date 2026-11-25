package com.gitee.huanminabc.test.nullchain.leaf.http;

import com.alibaba.fastjson2.annotation.JSONField;
import com.gitee.huanminabc.nullchain.enums.OkHttpPostEnum;
import com.gitee.huanminabc.nullchain.leaf.http.bo.FileBinary;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.request.JsonRequestStrategy;
import lombok.Data;
import okhttp3.Request;
import okhttp3.RequestBody;
import okio.Buffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JsonRequestStrategy 的本地契约测试，不依赖外部 HTTP 服务。
 */
public class JsonRequestStrategyTest {

    @Data
    public static class RequestData {
        @JSONField(name = "user_name")
        private String userName;
        private Integer age;
        private FileBinary file;
    }

    @Test
    public void testBuildJsonBodyExcludesFileFieldsAndKeepsJsonFieldName() throws Exception {
        RequestData data = new RequestData();
        data.setUserName("huanmin");
        data.setAge(30);
        data.setFile(new FileBinary("a.txt", "content".getBytes(), "text/plain"));

        JsonRequestStrategy strategy = new JsonRequestStrategy();
        RequestBody body = strategy.build(data, new Request.Builder().url("http://localhost/"));
        Buffer buffer = new Buffer();
        body.writeTo(buffer);
        String json = buffer.readUtf8();

        assertTrue(strategy.supports(OkHttpPostEnum.JSON));
        assertTrue(json.contains("\"user_name\":\"huanmin\""), json);
        assertTrue(json.contains("\"age\":30"), json);
        assertFalse(json.contains("\"file\""), json);
        assertFalse(json.contains("\"userName\""), json);
    }
}
