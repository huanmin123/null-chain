package com.gitee.huanminabc.nullchain.leaf.http;

import com.alibaba.fastjson2.JSONObject;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.leaf.http.sse.DataDecoder;
import com.gitee.huanminabc.nullchain.leaf.http.sse.EventMessage;
import com.gitee.huanminabc.nullchain.leaf.http.sse.SSEController;
import com.gitee.huanminabc.nullchain.leaf.http.sse.SSEEventListener;
import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketController;
import com.gitee.huanminabc.nullchain.leaf.http.websocket.WebSocketEventListener;

import java.io.InputStream;
/**
 * HTTP结果链接口 - 提供HTTP请求结果处理功能
 * 
 * <p>该接口定义了HTTP请求结果的处理方法，包括字符串、字节数组、输入流、文件下载等。
 * 支持多种结果格式的获取，提供灵活的结果处理方式。</p>
 *
 * <p><strong>默认重试：</strong>普通 HTTP 终结方法会默认走统一重试机制，
 * 默认重试 3 次、基础间隔 100 毫秒，可通过
 * {@link OkHttpConfigChain#retryCount(int)} 和 {@link OkHttpConfigChain#retryInterval(long)}
 * 调整；{@code retryCount(0)} 表示关闭重试，只执行一次。</p>
 *
 * <p><strong>异常范围：</strong>普通 HTTP 重试捕获 OkHttp 请求执行、响应体读取和相关文件读写过程中
 * 抛出的所有 {@link java.io.IOException}。参数校验、JSON 解析、监听器回调等非 IO 异常不会进入普通
 * HTTP 重试流程。SSE 与 WebSocket 使用同一组重试配置，但分别表示 SSE 连接重试和 WebSocket 自动重连。</p>
 * 
 * <h3>主要功能：</h3>
 * <ul>
 *   <li>字符串结果：获取HTTP响应的字符串内容</li>
 *   <li>字节数组结果：获取HTTP响应的字节数组</li>
 *   <li>输入流结果：获取HTTP响应的输入流</li>
 *   <li>文件下载：将HTTP响应下载到指定文件路径</li>
 * </ul>
 * 
 * @author huanmin
 * @since 1.0.0
 * @version 1.1.1
 */
public interface OkHttpResultChain {


    /**
     * 下载文件到指定路径
     * 
     * <p>该方法用于将HTTP响应内容下载到指定的文件路径。
     * 适用于下载文件、图片、文档等二进制内容。</p>
     *
     * <p>默认启用普通 HTTP 重试。请求执行、响应体读取和文件写入过程中抛出的
     * {@link java.io.IOException} 都会触发重试。</p>
     * 
     * @param filePath 文件保存路径
     * @return true表示下载成功，false表示下载失败
     * 
     * @example
     * <pre>{@code
     * boolean success = Null.ofHttp("https://example.com/file.pdf")
     *     .get()
     *     .downloadFile("/path/to/download/file.pdf");  // 下载文件到指定路径
     * }</pre>
     */
    NullChain<Boolean> downloadFile(String filePath);
    
    /**
     * 获取返回的字节数组
     * 
     * <p>该方法用于获取HTTP响应的字节数组内容。
     * 适用于处理二进制数据、图片、文件等。</p>
     *
     * <p>默认启用普通 HTTP 重试。请求执行或响应体读取过程中抛出的
     * {@link java.io.IOException} 会触发重试。</p>
     * 
     * @return 包含字节数组的Null链，如果响应为空则返回空链
     * 
     * @example
     * <pre>{@code
     * byte[] data = Null.ofHttp("https://example.com/image.jpg")
     *     .get()
     *     .toBytes()  // 获取图片的字节数组
     *     .orElse(new byte[0]);  // 如果为空则返回空数组
     * }</pre>
     */
    NullChain<byte[]> toBytes();

    /**
     * 获取返回的输入流
     * 
     * <p>该方法用于获取HTTP响应的输入流，适用于处理大文件或流式数据。
     * 调用者需要负责关闭输入流。</p>
     *
     * <p>默认启用普通 HTTP 重试。重试只覆盖获取响应输入流之前的请求执行阶段；
     * 方法返回后的流读取异常由调用者处理，不会再回到本方法重试。</p>
     * 
     * @return 包含输入流的Null链，如果响应为空则返回空链
     * 
     * @example
     * <pre>{@code
     * InputStream stream = Null.ofHttp("https://example.com/large-file.zip")
     *     .get()
     *     .toInputStream()  // 获取大文件的输入流
     *     .orElseNull();
     * if (stream != null) {
     *     try (stream) {
     *         // 处理流数据
     *     }
     * }
     * }</pre>
     */
    NullChain<InputStream> toInputStream();

    /**
     * 获取返回的字符串
     * 
     * <p>该方法用于获取HTTP响应的字符串内容，适用于处理文本数据、JSON、XML等。
     * 这是最常用的结果获取方法。</p>
     *
     * <p>默认启用普通 HTTP 重试。请求执行或响应体读取过程中抛出的
     * {@link java.io.IOException} 会触发重试。</p>
     * 
     * @return 包含字符串的Null链
     * 
     * @example
     * <pre>{@code
     * String response = Null.ofHttp("https://api.example.com/users")
     *     .get()
     *     .toSTR()  // 获取API响应的字符串
     *     .orElse("请求失败");
     * }</pre>
     */
    NullChain<String> toSTR();

    /**
     * 获取返回的字符串并转换为指定类型的对象
     * 
     * <p>该方法用于获取HTTP响应的字符串内容，并通过JSON反序列化转换为指定类型的对象。
     * 适用于处理JSON格式的API响应。</p>
     *
     * <p>默认启用普通 HTTP 重试。重试只覆盖请求执行和响应体读取阶段；
     * JSON 反序列化异常属于非 IO 异常，不会触发重试。</p>
     * 
     * @param <R> 目标对象类型
     * @param clazz 目标类型的Class对象
     * @return 包含目标类型对象的Null链
     * 
     * @example
     * <pre>{@code
     * User user = Null.ofHttp("https://api.example.com/user/1")
     *     .get()
     *     .toFromJson(User.class)  // 将JSON响应转换为User对象
     *     .orElseNull();
     * }</pre>
     */
    <R> NullChain<R> toFromJson(Class<R> clazz);


    /**
     * 处理 SSE (Server-Sent Events) 流式响应（自定义解码器）
     * 
     * <p>该方法用于处理 HTTP 响应为 SSE 流的情况。如果响应 Content-Type 为 text/event-stream，
     * 则按照 SSE 协议解析并触发相应的事件回调；如果响应不是 SSE 格式，则触发非 SSE 响应回调。</p>
     *
     * <p>默认使用 {@link OkHttpConfigChain#retryCount(int)} 和
     * {@link OkHttpConfigChain#retryInterval(long)} 作为 SSE 连接重试配置。
     * SSE 的重试由异步连接流程处理，错误通过监听器回调返回。</p>
     * 
     * <h3>使用说明：</h3>
     * <ul>
     *   <li>SSE 流：会调用 {@link SSEEventListener#onOpen()}、{@link SSEEventListener#onEvent(EventMessage)}、
     *       {@link SSEEventListener#onComplete()} 等方法</li>
     *   <li>非 SSE 响应：会调用 {@link SSEEventListener#onNonSseResponse(String, String)} 方法，
     *       避免与 SSE 事件混淆</li>
     *   <li>错误处理：通过 {@link SSEEventListener#onError(int, int, String, Throwable)} 回调</li>
     *   <li>主动终止：用户可以通过 {@link EventMessage#terminate()} 方法主动终止流，
     *       终止后会触发 {@link SSEEventListener#onInterrupt()} 回调</li>
     * </ul>
     * 
     * <h3>主动终止功能：</h3>
     * <p>在处理事件时，如果发现结果不符合预期，可以通过 {@link EventMessage#terminate()} 方法主动终止流。
     * 终止后会在读取完当前行后停止，并触发 {@link SSEEventListener#onInterrupt()} 回调。</p>
     * 
     * @param <T> SSE 数据解码后的类型
     * @param listener SSE 事件监听器，处理各种 SSE 事件
     * @param decoder 数据解码器，将原始字符串解码为泛型对象
     * 
     * @example
     * <pre>{@code
     * // 使用 JSON 解码器
     * import com.alibaba.fastjson2.JSONObject;
     * import com.gitee.huanminabc.nullchain.leaf.http.sse.DataDecoder;
     * 
     * Null.ofHttp("https://api.example.com/sse")
     *     .get()
     *     .toSSE(new SSEEventListener<JSONObject>() {
     *         public void onEvent(EventMessage<JSONObject> msg) {
     *             JSONObject data = msg.getData();
     *             if (data != null) {
     *                 System.out.println("收到事件: " + data.getString("content"));
     *                 
     *                 // 如果发现结果不对，可以主动终止
     *                 if (shouldStop(data)) {
     *                     msg.terminate();  // 终止流
     *                 }
     *             }
     *         }
     *         
     *         public void onInterrupt() {
     *             // 流被用户主动终止时的回调
     *             System.out.println("SSE 流已被用户终止");
     *         }
     *         // ... 其他回调方法
     *     }, DataDecoder.jsonDecoder());  // 使用 JSON 解码器
     * }</pre>
     */
    <T> SSEController toSSE(SSEEventListener<T> listener, DataDecoder<T> decoder);
    SSEController toSSEText(SSEEventListener<String> listener);
    SSEController toSSEJson(SSEEventListener<JSONObject> listener);

    /**
     * 处理 WebSocket 连接
     * 
     * <p>该方法用于建立 WebSocket 连接，提供自定义事件监听器接口。
     * 支持智能重连机制：区分消息重发（有消息队列时）和连接重连（无消息队列时）。</p>
     *
     * <p>默认使用 {@link OkHttpConfigChain#retryCount(int)} 和
     * {@link OkHttpConfigChain#retryInterval(long)} 作为 WebSocket 自动重连配置。
     * WebSocket 连接是异步的，连接失败或断开后的错误通过监听器回调返回。</p>
     * 
     * <h3>使用说明：</h3>
     * <ul>
     *   <li>连接建立：会调用 {@link WebSocketEventListener#onOpen(WebSocketController)}</li>
     *   <li>接收消息：会调用 {@link WebSocketEventListener#onMessage(WebSocketController, String)} 或
     *       {@link WebSocketEventListener#onMessage(WebSocketController, byte[])}</li>
     *   <li>错误处理：通过 {@link WebSocketEventListener#onError(WebSocketController, Throwable, String)} 回调</li>
     *   <li>连接关闭：通过 {@link WebSocketEventListener#onClose(WebSocketController, int, String)} 回调</li>
     *   <li>自动重连：使用全局的 retryCount 和 retryInterval 配置</li>
     * </ul>
     * 
     * @param listener WebSocket 事件监听器，处理各种 WebSocket 事件
     * @return WebSocketController 实例，可用于发送消息和关闭连接
     * 
     * @example
     * <pre>{@code
     * WebSocketController controller = Null.ofHttp("ws://example.com/ws")
     *     .retryCount(3)        // 重连3次
     *     .retryInterval(1000)  // 间隔1秒
     *     .toWebSocket(new WebSocketEventListener() {
     *         @Override
     *         public void onOpen(WebSocketController controller) {
     *             controller.send("Hello Server");
     *         }
     *         
     *         @Override
     *         public void onMessage(WebSocketController controller, String text) {
     *             System.out.println("收到: " + text);
     *             controller.send("Reply: " + text);
     *         }
     *         
     *         // ... 其他回调方法
     *     });
     * 
     * // 后续可以继续发送消息
     * controller.send("Later message");
     * }</pre>
     */
    WebSocketController toWebSocket(WebSocketEventListener listener);

}
