package com.gitee.huanminabc.nullchain.leaf.http;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.annotation.JSONField;
import com.gitee.huanminabc.jcommon.reflect.ClassIdentifyUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.function.NullHttpSupplierEx;
import com.gitee.huanminabc.nullchain.enums.OkHttpPostEnum;
import com.gitee.huanminabc.nullchain.enums.OkHttpResponseEnum;
import com.gitee.huanminabc.nullchain.leaf.http.bo.FileBinary;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.*;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.ResponseStrategy;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.request.FormRequestStrategy;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.request.JsonRequestStrategy;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.request.MultipartRequestStrategy;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.response.*;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import okio.BufferedSink;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.*;
import java.lang.reflect.Field;
import java.net.URLEncoder;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
public class OkHttpBuild {
    public final static ConcurrentHashMap<String, OkHttpClient> okHttpClientConcurrentHashMap = new ConcurrentHashMap<>();
    public final static int LIMIT_MAXIMUM_POOL_SIZE = 1000;
    
    
    /**
     * 请求体构建策略注册表
     */
    private static final List<RequestStrategy> strategies = new ArrayList<>();
    
    /**
     * 响应处理策略注册表
     */
    private static final List<ResponseStrategy> responseStrategies = new ArrayList<>();
    
    static {
        // 注册默认请求体构建策略
        strategies.add(new JsonRequestStrategy());
        strategies.add(new FormRequestStrategy());
        strategies.add(new MultipartRequestStrategy());
        
        // 注册默认响应处理策略
        responseStrategies.add(new StringResponseStrategy());
        responseStrategies.add(new BytesResponseStrategy());
        responseStrategies.add(new InputStreamResponseStrategy());
        responseStrategies.add(new FileDownloadResponseStrategy());
        responseStrategies.add(new JsonResponseStrategy());
        responseStrategies.add(new SSEResponseStrategy());
        responseStrategies.add(new WebSocketResponseStrategy());
    }

    static {
        //默认的OkHttp 实例
        OkHttpBuild.okHttpClientConcurrentHashMap.put(OkHttpBase.DEFAULT_THREAD_FACTORY_NAME, createOkHttpClient(LIMIT_MAXIMUM_POOL_SIZE));
    }

    private static OkHttpClient createOkHttpClient(int maxPoolSize) {
        TrustManager[] trustManagers = OkHttpBuild.buildTrustManagers();
        return new OkHttpClient.Builder()
                //设置连接超时时间 默认是10s
                .connectTimeout(10, TimeUnit.SECONDS)
                //写入超时时间 默认是10s (一般不调整)
                .writeTimeout(10, TimeUnit.SECONDS)
                //读取超时时间 默认是10s (一般不调整)
                .readTimeout(10, TimeUnit.SECONDS)
                //跳过ssl认证(https)
                .sslSocketFactory(OkHttpBuild.createSSLSocketFactory(trustManagers), (X509TrustManager) trustManagers[0])
                .hostnameVerifier((hostName, session) -> true)
                //这个必须开启, 否则在并发的时候就会出现  java.io.IOException: unexpected end of stream on
                .retryOnConnectionFailure(true)
                .connectionPool(new ConnectionPool(maxPoolSize, 10, TimeUnit.MINUTES))
                .build();
    }

    //获取指定的 OkHttpClient
    public static OkHttpClient getOkHttp(String httpName) {
        return okHttpClientConcurrentHashMap.computeIfAbsent(httpName, k -> createOkHttpClient(100));
    }

    /**
     * 普通 HTTP 统一状态检查：仅 2xx 视为成功。
     *
     * <p>非 2xx 关闭响应流并抛出 {@link HttpStatusException}，不参与状态码重试。
     * 204 等 2xx 空 body 由各响应入口按既有空结果契约处理。</p>
     */
    public static void checkResponseStatus(Response response) {
        if (response.isSuccessful()) {
            return;
        }
        HttpStatusException exception = HttpStatusException.from(response);
        response.close();
        throw exception;
    }

    public static boolean downloadFile(String url, String filePath, OkHttpClient okHttpClient, Request.Builder request, int retryCount, long retryInterval) {
        return retry(url, request, retryCount, retryInterval, () -> {
            try (Response response = okHttpClient.newCall(request.build()).execute()) {
                checkResponseStatus(response);
                return downloadOnce(response, filePath);
            }
        });
    }

    /**
     * 将已成功的响应原子写入目标文件。
     *
     * <p>先写目标同目录的临时文件，完整写入后原子替换目标；任何失败都保留原目标并清理临时文件。
     * 目标为符号链接时替换链接目录项，不跟随链接覆盖其指向的文件。</p>
     *
     * <p>流程中的网络/流读写异常按原 IOException 抛出，供调用方重试；本地目录、临时文件和
     * 原子替换失败直接以 {@link NullChainException} 报告，不降级为非原子覆盖。</p>
     */
    public static boolean downloadOnce(Response response, String filePath) throws IOException {
        if (response.body() == null) {
            return false;
        }
        File target = new File(filePath).getAbsoluteFile();
        if (target.isDirectory()) {
            throw new NullChainException("下载目标不能是目录: " + target);
        }
        File parent = target.getParentFile();
        if (parent == null) {
            parent = new File(".").getAbsoluteFile();
        }
        try {
            Files.createDirectories(parent.toPath());
        } catch (IOException e) {
            throw new NullChainException("创建下载目录失败: " + parent, e);
        }

        Path temp = null;
        try {
            try {
                temp = Files.createTempFile(parent.toPath(), ".null-chain-download-", ".part");
            } catch (IOException e) {
                throw new NullChainException("创建下载临时文件失败: " + parent, e);
            }
            try (InputStream inputStream = response.body().byteStream();
                 OutputStream outputStream = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, length);
                }
            }
            try {
                Files.move(temp, target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                temp = null;
            } catch (AtomicMoveNotSupportedException e) {
                throw new NullChainException("目标文件系统不支持原子替换: " + target, e);
            } catch (IOException e) {
                throw new NullChainException("下载文件原子替换失败: " + target, e);
            }
            return true;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // 清理失败不覆盖主异常。
                }
            }
        }
    }

    public static String toStr(String url, OkHttpClient okHttpClient, Request.Builder request, int retryCount, long retryInterval) {
        return retry(url, request, retryCount, retryInterval, () -> {
            try (Response response = okHttpClient.newCall(request.build()).execute()) {
                checkResponseStatus(response);
                if (response.body() == null) {
                    return null;
                }
                return response.body().string();
            }

        });
    }

    /**
     * 获取响应的输入流
     * 注意: 返回的 InputStream 必须由调用方负责关闭,否则会造成资源泄漏
     * 
     * @param url HTTP请求的URL
     * @param okHttpClient OkHttp客户端实例
     * @param request 请求构建器
     * @param retryCount 重试次数
     * @param retryInterval 重试间隔（毫秒）
     * @return 响应体的输入流,如果响应体为空则返回null
     */
    public static InputStream toInputStream(String url, OkHttpClient okHttpClient, Request.Builder request, int retryCount, long retryInterval) {
        return retry(url, request, retryCount, retryInterval, () -> {
            Response response = okHttpClient.newCall(request.build()).execute();
            checkResponseStatus(response);
            if (response.body() == null) {
                // 如果没有响应体,需要关闭response避免资源泄漏
                response.close();
                return null;
            }
            // 返回流,由调用方负责关闭(关闭流会自动关闭response)
            return response.body().byteStream();
        });

    }

    public static byte[] toBytes(String url, OkHttpClient okHttpClient, Request.Builder request, int retryCount, long retryInterval) {
        return retry(url, request, retryCount, retryInterval, () -> {
            try (Response response = okHttpClient.newCall(request.build()).execute()) {
                checkResponseStatus(response);
                if (response.body() == null) {
                    return null;
                }
                return response.body().bytes();
            }
        });
    }

    /**
     * HTTP请求重试机制
     * 
     * <p>提供统一的HTTP请求重试逻辑，支持普通 HTTP 响应处理策略共享使用。
     * 该方法捕获执行块中抛出的所有 {@link IOException}，包括 OkHttp 请求执行、
     * 响应体读取以及调用方放在执行块内的文件 IO 异常。非 IO 异常不会在这里重试。</p>
     * 
     * @param url 请求的URL
     * @param retryCount 重试次数
     * @param retryInterval 基础重试间隔（毫秒），实际间隔为：retryInterval * 当前重试次数
     * @param runnable 执行的HTTP请求操作
     * @param <T> 返回类型
     * @return 请求结果
     * @throws NullChainException 当所有重试都失败时抛出异常
     */
    /**
     * 通用显式重试：调用方指定失败后的重试次数，不套用 HTTP 方法分类。
     *
     * @param url 请求的URL
     * @param retryCount 失败后的重试次数，0 表示只执行一次
     * @param retryInterval 基础重试间隔（毫秒），第 n 次重试前等待 retryInterval * n
     * @param runnable 执行的HTTP请求操作
     * @param <T> 返回类型
     * @return 请求结果
     */
    public static <T> T retry(String url, int retryCount, long retryInterval, NullHttpSupplierEx<T> runnable) {
        return retry(url, null, retryCount, retryInterval, runnable);
    }

    /**
     * 按请求方法执行重试：只有可重放且幂等的 GET、PUT、DELETE 自动重试传输层可恢复失败，
     * POST 等其他请求只执行一次。非 2xx 由状态异常处理，不在这里按状态重试。
     *
     * @param url 请求的URL
     * @param request 请求构建器，为 null 时不限制方法
     * @param retryCount 失败后的重试次数，0 表示只执行一次
     * @param retryInterval 基础重试间隔（毫秒），第 n 次重试前等待 retryInterval * n
     * @param runnable 执行的HTTP请求操作
     * @param <T> 返回类型
     * @return 请求结果
     */
    public static <T> T retry(String url, Request.Builder request, int retryCount, long retryInterval,
                              NullHttpSupplierEx<T> runnable) {
        int retries = Math.max(retryCount, 0);
        if (request != null && !isRetryableMethod(request)) {
            retries = 0;
        }

        IOException lastException = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            if (attempt > 0) {
                if (Thread.currentThread().isInterrupted()) {
                    throw interruptedFailure(url, lastException);
                }
                long delay = retryInterval * attempt;
                if (delay > 0) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new NullChainException(e, url + "重试等待被中断");
                    }
                }
            }
            try {
                return runnable.get();
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted() || !isRetryableIoFailure(e)) {
                    throw new NullChainException(e, url + "请求失败: " + e.getMessage());
                }
                lastException = e;
                if (attempt < retries) {
                    log.warn("{}请求失败，准备第{}次重试", url, attempt + 1, e);
                }
            }
        }
        throw new NullChainException(lastException, url + "重试" + retries + "次后仍然失败");
    }

    private static boolean isRetryableMethod(Request.Builder request) {
        Request built;
        try {
            built = request.build();
        } catch (Throwable ignored) {
            return false;
        }
        String method = built.method();
        return "GET".equals(method) || "PUT".equals(method) || "DELETE".equals(method);
    }

    /**
     * 只重试传输层可恢复的 IO 失败。证书/主机名校验、主动取消、协议或解析错误、
     * 本地文件读写错误不重试。线程中断由调用循环单独检查。
     */
    private static boolean isRetryableIoFailure(IOException error) {
        if (error instanceof javax.net.ssl.SSLException) {
            return false;
        }
        if (error instanceof java.net.ProtocolException) {
            return false;
        }
        if (error instanceof java.io.FileNotFoundException) {
            return false;
        }
        String message = error.getMessage();
        if (message != null && message.toLowerCase(java.util.Locale.ENGLISH).contains("canceled")) {
            return false;
        }
        return true;
    }

    private static NullChainException interruptedFailure(String url, IOException lastException) {
        NullChainException failure = new NullChainException(lastException, url + "重试被中断");
        failure.addSuppressed(new InterruptedException());
        return failure;
    }


    /**
     * 为request添加请求头
     */
    public static void setHeader(Map<String, String> headerMap, Request.Builder request) {
        if (headerMap != null) {
            for (Map.Entry<String, String> entry : headerMap.entrySet()) {
                request.addHeader(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * 构建请求体（使用策略模式）
     * 
     * @param type 请求类型
     * @param value__ 请求数据对象
     * @param requestBuilder 请求构建器，用于添加请求头等
     * @return 构建好的请求体
     * @throws Exception 构建过程中可能出现的异常
     */
    public static RequestBody requestBodyHandel(OkHttpPostEnum type, Object value__, Request.Builder requestBuilder) throws Exception {
        // 查找支持该类型的策略
        RequestStrategy strategy = strategies.stream()
                .filter(s -> s.supports(type))
                .findFirst()
                .orElseThrow(() -> new NullChainException("不支持的请求类型: " + type));
        
        // 如果 value__ 是 Void.TYPE，返回空请求体
        if (value__ == Void.TYPE) {
            return RequestBody.create(MediaType.parse("application/octet-stream"), new byte[0]);
        }
        
        // 使用策略构建请求体
        return strategy.build(value__, requestBuilder);
    }

    /**
     * 将请求体标记为 one-shot，阻止 OkHttp 在连接恢复时自动重放。
     *
     * <p>用于 POST 等非幂等请求。请求体内容仍由原实现写入，仅覆盖
     * {@link RequestBody#isOneShot()} 的默认值。为 null 或已经是 one-shot 时原样返回。</p>
     *
     * @param body 原请求体
     * @return 带 one-shot 标记的请求体
     */
    public static RequestBody oneShotRequestBody(RequestBody body) {
        if (body == null || body.isOneShot()) {
            return body;
        }
        return new OneShotRequestBody(body);
    }

    private static final class OneShotRequestBody extends RequestBody {
        private final RequestBody delegate;

        private OneShotRequestBody(RequestBody delegate) {
            this.delegate = delegate;
        }

        @Override
        public MediaType contentType() {
            return delegate.contentType();
        }

        @Override
        public long contentLength() throws IOException {
            return delegate.contentLength();
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            delegate.writeTo(sink);
        }

        @Override
        public boolean isOneShot() {
            return true;
        }
    }


    /**
     * 生成安全套接字工厂，用于https请求的证书跳过
     */
    public static SSLSocketFactory createSSLSocketFactory(TrustManager[] trustAllCerts) {
        SSLSocketFactory ssfFactory;
        try {
            SSLContext sc = SSLContext.getInstance("SSL");
            sc.init(null, trustAllCerts, new SecureRandom());
            ssfFactory = sc.getSocketFactory();
        } catch (Exception e) {
            throw new NullChainException(e);
        }
        return ssfFactory;
    }

    public static TrustManager[] buildTrustManagers() {
        return new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[]{};
                    }
                }
        };
    }


    /**
     * 将value转化为map
     */
    public static Map<String, Object> valuetoMap(Object v) {
        //如果value 是Void.TYPE
        if (v == Void.TYPE) {
            return new HashMap<>();
        }
        if (!(v instanceof Map)) {
            //如果是数组和集合那么不支持
            if (v instanceof Collection || v.getClass().isArray()) {
                throw new NullChainException("不支持的类型:" + v.getClass().getName());
            }
            //默认会排除掉null的node
            String jsonString = JSON.toJSONString(v);
            //转化为map
            return JSON.parseObject(jsonString);
        }
        return (Map<String, Object>) v;
    }

    public static StringBuilder valueToUrl(String url, Object value) throws UnsupportedEncodingException {
        // 原 query 原样保留，避免已编码的 %xx 被再次编码。
        String baseUrl = url;
        String originalQuery = null;
        int index = url.indexOf("?");
        if (index != -1) {
            baseUrl = url.substring(0, index);
            originalQuery = url.substring(index + 1);
        }

        // 无参 GET/DELETE 必须保留原 query。
        if (value == Void.TYPE) {
            return new StringBuilder(url);
        }

        List<String> encodedPairs = new ArrayList<>();
        if (value instanceof String) {
            String paramValue = (String) value;
            // 去掉多余的 ? 或 & 前缀以及结尾的 &
            if (paramValue.startsWith("?") || paramValue.startsWith("&")) {
                paramValue = paramValue.substring(1);
            }
            if (paramValue.endsWith("&")) {
                paramValue = paramValue.substring(0, paramValue.length() - 1);
            }
            for (String segment : paramValue.split("&", -1)) {
                if (segment.isEmpty()) {
                    continue;
                }
                // 只按第一个 = 拆分，值中的 = 保留并参与编码。
                int equalsIndex = segment.indexOf('=');
                if (equalsIndex < 0) {
                    encodedPairs.add(encode(segment));
                } else {
                    encodedPairs.add(encode(segment.substring(0, equalsIndex))
                            + "=" + encode(segment.substring(equalsIndex + 1)));
                }
            }
        } else {
            Map<String, Object> formMap = valuetoMap(value);
            for (Map.Entry<String, Object> entry : formMap.entrySet()) {
                Object paramValue = entry.getValue();
                // 按现有约定忽略 null 参数，避免空指针并保持参数完整。
                if (entry.getKey() == null || paramValue == null) {
                    continue;
                }
                // 校验 value 必须是基本数据类型和字符串
                if (!ClassIdentifyUtil.isPrimitiveOrWrapperOrString(paramValue.getClass())) {
                    throw new NullChainException(value.getClass() + "内的值类型必须是基本数据类型(包装)或者字符串,不支持:" + paramValue.getClass().getName());
                }
                encodedPairs.add(encode(entry.getKey()) + "=" + encode(paramValue.toString()));
            }
        }

        StringBuilder urlBuilder = new StringBuilder(baseUrl);
        boolean hasOriginalQuery = originalQuery != null && !originalQuery.isEmpty();
        if (!encodedPairs.isEmpty()) {
            urlBuilder.append("?");
            for (int i = 0; i < encodedPairs.size(); i++) {
                if (i > 0) {
                    urlBuilder.append("&");
                }
                urlBuilder.append(encodedPairs.get(i));
            }
            if (hasOriginalQuery) {
                urlBuilder.append("&").append(originalQuery);
            }
        } else if (originalQuery != null) {
            urlBuilder.append("?").append(originalQuery);
        }
        return urlBuilder;
    }

    private static String encode(String value) throws UnsupportedEncodingException {
        return URLEncoder.encode(value, "UTF-8");
    }



    /**
     * 获取字段名：优先使用 @JSONField 的 name，否则使用字段名
     *
     * @param field 字段
     * @return 字段名
     */
    public static String getFieldName(Field field) {
        JSONField jsonField = field.getAnnotation(JSONField.class);
        if (jsonField != null && jsonField.name() != null && !jsonField.name().isEmpty()) {
            return jsonField.name();
        }
        return field.getName();
    }

    /**
     * 判断值是否是文件类型
     * 
     * <p>支持的文件类型包括：</p>
     * <ul>
     *   <li>{@link FileBinary} - 文件二进制数据传输对象</li>
     *   <li>{@link File} - Java文件对象</li>
     *   <li>{@link File}[] - 文件数组</li>
     *   <li>{@link Collection}&lt;{@link File}&gt; - 文件集合</li>
     *   <li>{@link Collection}&lt;{@link FileBinary}&gt; - 文件二进制对象集合</li>
     * </ul>
     * 
     * @param value 要判断的值
     * @return 如果是文件类型返回 true，否则返回 false
     */
    public static boolean isFileType(Object value) {
        if (value == null) {
            return false;
        }
        
        // 支持 FileBinaryDTO
        if (value instanceof FileBinary) {
            return true;
        }
        
        // 支持 File
        if (value instanceof File) {
            return true;
        }
        
        // 支持 File[]
        if (value instanceof File[]) {
            return true;
        }
        
        // 支持 Collection<File> 或 Collection<FileBinaryDTO>
        if (value instanceof Collection) {
            Collection<?> collection = (Collection<?>) value;
            if (collection.isEmpty()) {
                return false;
            }
            Object firstItem = collection.iterator().next();
            return firstItem instanceof File || firstItem instanceof FileBinary;
        }
        
        return false;
    }

    /**
     * 处理HTTP响应（使用策略模式）
     * 
     * @param type 响应类型
     * @param url 请求URL
     * @param okHttpClient OkHttp客户端
     * @param request 请求构建器
     * @param retryCount 重试次数
     * @param retryInterval 重试间隔（毫秒）
     * @param params 额外参数（如文件路径、Class类型、SSE监听器等）
     * @return 处理结果
     * @throws Exception 处理过程中可能出现的异常
     */
    public static Object handleResponse(OkHttpResponseEnum type, String url, OkHttpClient okHttpClient, 
                                       Request.Builder request, int retryCount, long retryInterval, 
                                       Object... params) throws Exception {
        // 查找支持该类型的策略
        ResponseStrategy strategy = responseStrategies.stream()
                .filter(s -> s.supports(type))
                .findFirst()
                .orElseThrow(() -> new NullChainException("不支持的响应类型: " + type));
        
        // 使用策略处理响应
        return strategy.handle(url, okHttpClient, request, retryCount, retryInterval, params);
    }


}
