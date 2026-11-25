package com.gitee.huanminabc.nullchain.leaf.http;

import com.gitee.huanminabc.nullchain.common.NullChainException;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * 普通 HTTP 非 2xx 响应异常。
 *
 * <p>携带状态码、去除凭证、query 和 fragment 的 URL，以及最多 1024 字节的文本响应摘要。
 * 已知 Bearer 令牌和常见敏感字段值替换为 {@code ***}；非文本或读取失败时不携带正文摘要。
 * 脱敏是尽力而为，不保证识别所有敏感字段。该异常不会触发状态码重试。</p>
 */
public class HttpStatusException extends NullChainException {

    private static final long serialVersionUID = 1L;
    private static final int MAX_SNIPPET_BYTES = 1024;

    private static final Pattern SENSITIVE_VALUE = Pattern.compile(
            "(?i)(\"?(?:password|passwd|pwd|token|access_token|refresh_token|authorization|secret|cookie|set-cookie)\"?\\s*[:=]\\s*\"?)([^\",\\s}&]+)");
    private static final Pattern BEARER_VALUE = Pattern.compile("(?i)(Bearer\\s+)\\S+");

    private final int statusCode;
    private final String url;
    private final String bodySnippet;

    public HttpStatusException(int statusCode, String url, String bodySnippet) {
        super(buildMessage(statusCode, url, bodySnippet));
        this.statusCode = statusCode;
        this.url = url;
        this.bodySnippet = bodySnippet;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getUrl() {
        return url;
    }

    public String getBodySnippet() {
        return bodySnippet;
    }

    /**
     * 根据失败响应构造异常。调用方负责关闭响应。
     */
    static HttpStatusException from(Response response) {
        return new HttpStatusException(
                response.code(),
                sanitize(response.request().url()),
                readSnippet(response.body()));
    }

    /**
     * 移除 userinfo、query 和 fragment，避免异常信息泄露凭证和业务参数。
     */
    private static String sanitize(HttpUrl url) {
        if (url == null) {
            return "";
        }
        HttpUrl.Builder builder = url.newBuilder();
        builder.username("");
        builder.password("");
        builder.query(null);
        builder.fragment(null);
        return builder.build().toString();
    }

    /**
     * 只对文本类响应提取有限摘要，并替换常见敏感字段值。二进制或无法解析时省略正文。
     */
    private static String readSnippet(ResponseBody body) {
        if (body == null) {
            return null;
        }
        MediaType contentType = body.contentType();
        if (contentType == null || !isTextual(contentType)) {
            return null;
        }
        try {
            InputStream input = body.byteStream();
            byte[] buffer = new byte[MAX_SNIPPET_BYTES];
            int length = 0;
            while (length < buffer.length) {
                int read = input.read(buffer, length, buffer.length - length);
                if (read < 0) {
                    break;
                }
                length += read;
            }
            if (length == 0) {
                return null;
            }
            String text = new String(buffer, 0, length, contentType.charset(StandardCharsets.UTF_8));
            String redacted = BEARER_VALUE.matcher(text).replaceAll("$1***");
            redacted = SENSITIVE_VALUE.matcher(redacted).replaceAll("$1***");
            return redacted;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isTextual(MediaType contentType) {
        String type = contentType.type();
        String subtype = contentType.subtype();
        return "text".equalsIgnoreCase(type)
                || "json".equalsIgnoreCase(subtype)
                || subtype.toLowerCase().endsWith("+json")
                || "xml".equalsIgnoreCase(subtype)
                || subtype.toLowerCase().endsWith("+xml")
                || "javascript".equalsIgnoreCase(subtype)
                || "x-www-form-urlencoded".equalsIgnoreCase(subtype);
    }

    private static String buildMessage(int statusCode, String url, String bodySnippet) {
        StringBuilder message = new StringBuilder("HTTP ").append(statusCode).append(" for ").append(url);
        if (bodySnippet != null && !bodySnippet.isEmpty()) {
            message.append(": ").append(bodySnippet);
        }
        return message.toString();
    }
}
