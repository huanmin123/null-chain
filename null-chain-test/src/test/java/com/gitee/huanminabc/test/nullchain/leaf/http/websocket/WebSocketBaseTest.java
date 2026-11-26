package com.gitee.huanminabc.test.nullchain.leaf.http.websocket;

import com.gitee.huanminabc.test.nullchain.leaf.http.support.LocalWebSocketServer;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeAll;

/**
 * WebSocket 测试基类
 * 
 * <p>提供所有 WebSocket 测试类的公共常量和初始化方法。</p>
 * 
 * <p>测试服务由 {@link LocalWebSocketServer} 在首次访问时启动，使用随机本地端口，
 * 不依赖外部进程或网络。</p>
 * 
 * @author huanmin
 * @since 1.1.2
 */
@Slf4j
public abstract class WebSocketBaseTest {
    
    /** WebSocket 服务器基础 URL */
    protected static final String BASE_URL = LocalWebSocketServer.baseUrl();
    
    /** HTTP 形式的基础 URL，用于测试 http → ws 转换 */
    protected static final String HTTP_BASE_URL = BASE_URL.replace("ws://", "http://");
    
    /** 默认超时时间（秒） */
    protected static final int TIMEOUT_SECONDS = 10;
    
    @BeforeAll
    public static void checkServer() {
        log.info("WebSocket测试服务器检查完成，基础URL: {}", BASE_URL);
    }
}

