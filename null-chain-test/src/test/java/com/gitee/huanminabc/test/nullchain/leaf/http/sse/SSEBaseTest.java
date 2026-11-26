package com.gitee.huanminabc.test.nullchain.leaf.http.sse;

import com.gitee.huanminabc.test.nullchain.leaf.http.support.LocalSseServer;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;

/**
 * SSE 测试基类
 * 
 * <p>提供所有 SSE 测试类的公共常量和初始化方法。</p>
 * 
 * <p>测试服务由 {@link LocalSseServer} 在首次访问时启动，使用随机本地端口，
 * 不依赖外部进程或网络。</p>
 * 
 * @author huanmin
 * @since 1.1.4
 */
@Slf4j
public abstract class SSEBaseTest {
    
    /** SSE 服务器基础 URL */
    protected static final String BASE_URL = LocalSseServer.baseUrl();
    
    /** 默认超时时间（秒） */
    protected static final int TIMEOUT_SECONDS = 30;
    
    @BeforeAll
    public static void checkServer() {
        log.info("SSE测试服务器检查完成，基础URL: {}", BASE_URL);
    }
}




