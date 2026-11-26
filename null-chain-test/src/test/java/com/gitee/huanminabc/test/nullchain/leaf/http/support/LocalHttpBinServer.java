package com.gitee.huanminabc.test.nullchain.leaf.http.support;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地 httpbin 兼容服务，覆盖 HTTP 测试用到的端点。
 *
 * <p>服务在首次访问 {@link #baseUrl()} 时惰性启动，JVM 退出时关闭。只实现测试断言需要的
 * 响应字段，不追求与 httpbin.org 完全一致。</p>
 */
public final class LocalHttpBinServer {

    private static final Pattern NAME_PATTERN = Pattern.compile("name=\"([^\"]*)\"");
    private static final Pattern FILENAME_PATTERN = Pattern.compile("filename=\"([^\"]*)\"");

    private static volatile String baseUrl;
    private static HttpServer server;
    private static ExecutorService executor;

    private LocalHttpBinServer() {
    }

    public static String baseUrl() {
        if (baseUrl == null) {
            synchronized (LocalHttpBinServer.class) {
                if (baseUrl == null) {
                    start();
                }
            }
        }
        return baseUrl;
    }

    private static void start() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            AtomicInteger counter = new AtomicInteger();
            executor = Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "local-httpbin-" + counter.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });
            server.setExecutor(executor);
            server.createContext("/", LocalHttpBinServer::handle);
            server.start();
            baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Runtime.getRuntime().addShutdownHook(new Thread(LocalHttpBinServer::stop));
        } catch (IOException e) {
            throw new IllegalStateException("启动本地 httpbin 服务失败", e);
        }
    }

    private static synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/status/")) {
                sendStatus(exchange, parsePathInt(path, "/status/", 200));
                return;
            }
            if (path.startsWith("/delay/")) {
                int seconds = parsePathInt(path, "/delay/", 0);
                try {
                    Thread.sleep(seconds * 1000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                path = "/get";
            }
            if (path.startsWith("/redirect/")) {
                Headers headers = exchange.getResponseHeaders();
                headers.set("Location", "/get");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }

            byte[] body = readAll(exchange.getRequestBody());
            Map<String, String> args = parseQuery(exchange.getRequestURI().getRawQuery());
            Map<String, String> requestHeaders = copyHeaders(exchange.getRequestHeaders());
            JSONObject response = new JSONObject();
            response.put("url", requestUrl(exchange, path));
            response.put("args", args);
            response.put("headers", requestHeaders);
            response.put("origin", "127.0.0.1");

            if (path.equals("/cookies") || path.equals("/cookies/set")) {
                response.put("cookies", parseCookies(requestHeaders.get("Cookie")));
            } else if (path.equals("/headers")) {
                response.remove("args");
            } else if (path.equals("/post") || path.equals("/put")) {
                echoBody(response, exchange, body);
            }
            sendJson(exchange, response);
        } catch (Exception e) {
            sendStatus(exchange, 500);
        } finally {
            exchange.close();
        }
    }

    private static void echoBody(JSONObject response, HttpExchange exchange, byte[] body) {
        String text = new String(body, StandardCharsets.UTF_8);
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null) {
            contentType = "";
        }
        String lower = contentType.toLowerCase();
        Map<String, String> form = new LinkedHashMap<>();
        Map<String, String> files = new LinkedHashMap<>();
        if (lower.contains("application/json")) {
            try {
                response.put("json", JSON.parse(text));
            } catch (Exception ignore) {
                // 非合法 JSON 时保持 httpbin 的 data/form 风格
            }
        } else if (lower.contains("application/x-www-form-urlencoded")) {
            form.putAll(parseQuery(text));
        } else if (lower.contains("multipart/form-data")) {
            parseMultipart(contentType, body, form, files);
        }
        response.put("data", text);
        response.put("form", form);
        response.put("files", files);
    }

    private static void parseMultipart(String contentType, byte[] body,
                                       Map<String, String> form, Map<String, String> files) {
        int boundaryIndex = contentType.toLowerCase().indexOf("boundary=");
        if (boundaryIndex < 0) {
            return;
        }
        String boundary = contentType.substring(boundaryIndex + "boundary=".length()).trim();
        if (boundary.startsWith("\"") && boundary.endsWith("\"") && boundary.length() > 1) {
            boundary = boundary.substring(1, boundary.length() - 1);
        }
        String bodyText = new String(body, StandardCharsets.ISO_8859_1);
        String[] parts = bodyText.split(Pattern.quote("--" + boundary));
        for (String part : parts) {
            int headerEnd = part.indexOf("\r\n\r\n");
            if (headerEnd < 0) {
                continue;
            }
            String partHeaders = part.substring(0, headerEnd);
            String content = part.substring(headerEnd + 4);
            if (content.endsWith("\r\n")) {
                content = content.substring(0, content.length() - 2);
            }
            Matcher nameMatcher = NAME_PATTERN.matcher(partHeaders);
            if (!nameMatcher.find()) {
                continue;
            }
            String name = nameMatcher.group(1);
            Matcher fileMatcher = FILENAME_PATTERN.matcher(partHeaders);
            if (fileMatcher.find()) {
                files.put(name, content);
            } else {
                form.put(name, new String(content.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
            }
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> result = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return result;
        }
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int index = pair.indexOf('=');
            String key = index < 0 ? pair : pair.substring(0, index);
            String value = index < 0 ? "" : pair.substring(index + 1);
            try {
                result.put(URLDecoder.decode(key, "UTF-8"), URLDecoder.decode(value, "UTF-8"));
            } catch (Exception ignore) {
                result.put(key, value);
            }
        }
        return result;
    }

    private static Map<String, String> parseCookies(String cookieHeader) {
        Map<String, String> cookies = new LinkedHashMap<>();
        if (cookieHeader == null) {
            return cookies;
        }
        for (String part : cookieHeader.split(";")) {
            int index = part.indexOf('=');
            if (index > 0) {
                cookies.put(part.substring(0, index).trim(), part.substring(index + 1).trim());
            }
        }
        return cookies;
    }

    private static Map<String, String> copyHeaders(Headers headers) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String value = String.join(", ", entry.getValue());
            result.put(entry.getKey(), value);
            // com.sun.net.httpserver 会把自定义头规范成 X-custom-header 这类形式，
            // 同时保留请求方常见的大小写形式，便于测试按 httpbin 风格断言。
            String canonical = canonicalHeaderName(entry.getKey());
            if (!canonical.equals(entry.getKey())) {
                result.put(canonical, value);
            }
        }
        return result;
    }

    private static String canonicalHeaderName(String name) {
        StringBuilder result = new StringBuilder(name.length());
        for (String part : name.split("-")) {
            if (part.isEmpty()) {
                continue;
            }
            if (result.length() > 0) {
                result.append('-');
            }
            result.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                result.append(part.substring(1).toLowerCase());
            }
        }
        return result.toString();
    }

    private static String requestUrl(HttpExchange exchange, String path) {
        String host = exchange.getRequestHeaders().getFirst("Host");
        if (host == null || host.isEmpty()) {
            host = "127.0.0.1:" + exchange.getLocalAddress().getPort();
        }
        String query = exchange.getRequestURI().getRawQuery();
        return "http://" + host + path + (query == null || query.isEmpty() ? "" : "?" + query);
    }

    private static int parsePathInt(String path, String prefix, int defaultValue) {
        try {
            return Integer.parseInt(path.substring(prefix.length()));
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private static byte[] readAll(InputStream inputStream) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static void sendJson(HttpExchange exchange, JSONObject response) throws IOException {
        byte[] bytes = JSON.toJSONString(response).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void sendStatus(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
    }
}
