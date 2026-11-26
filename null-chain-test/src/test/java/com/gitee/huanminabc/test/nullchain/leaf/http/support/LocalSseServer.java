package com.gitee.huanminabc.test.nullchain.leaf.http.support;

import com.alibaba.fastjson2.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 SSE 测试服务，覆盖 SSE 测试用到的端点。
 *
 * <p>使用原始 {@link ServerSocket} 而不是 JDK {@code HttpServer}，因为重连用例需要
 * 在发送若干事件后以 TCP RST 强制断开连接，模拟真实网络中断；{@code HttpServer}
 * 只能优雅关闭，客户端会按正常流结束处理而不会触发重连。</p>
 *
 * <p>服务在首次访问 {@link #baseUrl()} 时惰性启动，JVM 退出时关闭。</p>
 */
public final class LocalSseServer {

    private static final int EVENT_INTERVAL_MILLIS = 150;
    private static final int HEADER_READ_TIMEOUT_MILLIS = 10000;

    private static volatile String baseUrl;
    private static volatile ServerSocket serverSocket;
    private static ExecutorService executor;

    private LocalSseServer() {
    }

    public static String baseUrl() {
        if (baseUrl == null) {
            synchronized (LocalSseServer.class) {
                if (baseUrl == null) {
                    start();
                }
            }
        }
        return baseUrl;
    }

    private static void start() {
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress("127.0.0.1", 0));
            serverSocket = socket;
            AtomicInteger counter = new AtomicInteger();
            executor = Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "local-sse-" + counter.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });
            Thread acceptThread = new Thread(() -> acceptLoop(socket), "local-sse-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            baseUrl = "http://127.0.0.1:" + socket.getLocalPort();
            Runtime.getRuntime().addShutdownHook(new Thread(LocalSseServer::stop));
        } catch (IOException e) {
            throw new IllegalStateException("启动本地 SSE 服务失败", e);
        }
    }

    private static synchronized void stop() {
        ServerSocket socket = serverSocket;
        serverSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignore) {
            }
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private static void acceptLoop(ServerSocket socket) {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                executor.execute(() -> handle(client));
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    // 单个连接异常不应终止接受循环
                    continue;
                }
                return;
            } catch (RuntimeException e) {
                // 线程池已关闭时退出
                return;
            }
        }
    }

    private static void handle(Socket socket) {
        try (Socket client = socket) {
            client.setSoTimeout(HEADER_READ_TIMEOUT_MILLIS);
            InputStream input = client.getInputStream();
            OutputStream output = client.getOutputStream();

            String requestLine = readLine(input);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] requestParts = requestLine.split(" ");
            if (requestParts.length < 2) {
                writeText(output, 400, "text/plain; charset=utf-8", "Bad Request");
                return;
            }
            String path = requestParts[1];
            int queryIndex = path.indexOf('?');
            if (queryIndex >= 0) {
                path = path.substring(0, queryIndex);
            }

            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(input)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }
            discardRequestBody(input, headers);

            if ("/sse".equals(path)) {
                streamEvents(client, output, 0, "randomJsonEvent", false, true);
            } else if ("/sse-text".equals(path)) {
                streamTextEvents(client, output);
            } else if ("/sse-reconnect".equals(path)) {
                String lastEventId = headers.get("last-event-id");
                int startId = 0;
                boolean firstConnection = true;
                if (lastEventId != null && !lastEventId.trim().isEmpty()) {
                    try {
                        startId = Integer.parseInt(lastEventId.trim());
                    } catch (NumberFormatException ignore) {
                        startId = 0;
                    }
                    firstConnection = false;
                }
                streamEvents(client, output, startId, "reconnectEvent", firstConnection, true);
            } else if ("/sse-disconnect".equals(path)) {
                streamEvents(client, output, 0, "disconnectEvent", true, false);
            } else if ("/non-sse".equals(path)) {
                JSONObject response = new JSONObject();
                response.put("message", "这是一个非SSE响应");
                response.put("type", "json");
                response.put("timestamp", String.valueOf(System.currentTimeMillis()));
                writeText(output, 200, "application/json; charset=utf-8", response.toJSONString());
            } else if (path.startsWith("/nonexistent")) {
                writeText(output, 404, "text/plain; charset=utf-8",
                        "Not Found: The requested resource does not exist.");
            } else if ("/error-500".equals(path)) {
                writeText(output, 500, "text/plain; charset=utf-8", "Internal Server Error");
            } else if ("/error-401".equals(path)) {
                writeText(output, 401, "text/plain; charset=utf-8", "Unauthorized");
            } else {
                writeText(output, 200, "text/html; charset=utf-8",
                        "<html><body><h1>SSE 测试服务器运行中</h1></body></html>");
            }
        } catch (IOException ignored) {
            // 客户端主动断开或连接被重置均视为正常结束
        } catch (RuntimeException ignored) {
            // 单个请求失败不影响其他连接
        }
    }

    private static void streamEvents(Socket socket, OutputStream output, int startId,
                                     String eventName, boolean disconnectAfterThree,
                                     boolean jsonPayload) throws IOException {
        writeSseHeaders(output);
        int id = startId;
        int sent = 0;
        while (true) {
            id++;
            sent++;
            String data = jsonPayload ? jsonPayload(id) : "消息 " + id;
            writeEvent(output, id, eventName, data);
            if (disconnectAfterThree && sent >= 3) {
                sleep(100);
                // 以 RST 断开，客户端读取时会得到 IOException，从而触发自动重连
                abort(socket);
                return;
            }
            sleep(EVENT_INTERVAL_MILLIS);
        }
    }

    private static void streamTextEvents(Socket socket, OutputStream output) throws IOException {
        writeSseHeaders(output);
        int id = 0;
        while (true) {
            id++;
            writeEvent(output, id, "textEvent",
                    "这是第 " + id + " 条文本消息 - " + System.currentTimeMillis());
            sleep(EVENT_INTERVAL_MILLIS);
        }
    }

    private static String jsonPayload(int id) {
        JSONObject data = new JSONObject();
        data.put("id", id);
        data.put("timestamp", String.valueOf(System.currentTimeMillis()));
        data.put("message", "消息 " + id);
        data.put("type", id % 2 == 0 ? "info" : "success");
        data.put("value", id % 100);
        data.put("status", id % 2 == 0 ? "active" : "inactive");
        return data.toJSONString();
    }

    private static void writeSseHeaders(OutputStream output) throws IOException {
        String headers = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/event-stream; charset=utf-8\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Connection: close\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "\r\n";
        output.write(headers.getBytes(StandardCharsets.ISO_8859_1));
        output.flush();
    }

    private static void writeEvent(OutputStream output, int id, String event, String data) throws IOException {
        String frame = "id: " + id + "\n"
                + "event: " + event + "\n"
                + "data: " + data + "\n\n";
        output.write(frame.getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private static void abort(Socket socket) {
        try {
            socket.setSoLinger(true, 0);
        } catch (SocketException ignore) {
        }
        try {
            socket.close();
        } catch (IOException ignore) {
        }
    }

    private static void writeText(OutputStream output, int status, String contentType, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        output.write(headers.getBytes(StandardCharsets.ISO_8859_1));
        output.write(bytes);
        output.flush();
    }

    private static String reason(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 404:
                return "Not Found";
            case 500:
                return "Internal Server Error";
            default:
                return "Response";
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = input.read()) != -1) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                buffer.write(b);
            }
        }
        if (b == -1 && buffer.size() == 0) {
            return null;
        }
        return new String(buffer.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void discardRequestBody(InputStream input, Map<String, String> headers) throws IOException {
        String transferEncoding = headers.get("transfer-encoding");
        if (transferEncoding != null && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            while (true) {
                String sizeLine = readLine(input);
                if (sizeLine == null) {
                    return;
                }
                int semicolon = sizeLine.indexOf(';');
                String sizeText = semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine;
                int size;
                try {
                    size = Integer.parseInt(sizeText.trim(), 16);
                } catch (NumberFormatException e) {
                    return;
                }
                if (size == 0) {
                    String trailer;
                    while ((trailer = readLine(input)) != null && !trailer.isEmpty()) {
                        // 丢弃 trailer
                    }
                    return;
                }
                skipFully(input, size + 2);
            }
        }
        String contentLength = headers.get("content-length");
        if (contentLength != null) {
            try {
                skipFully(input, Integer.parseInt(contentLength.trim()));
            } catch (NumberFormatException ignore) {
            }
        }
    }

    private static void skipFully(InputStream input, int count) throws IOException {
        int remaining = count;
        byte[] buffer = new byte[1024];
        while (remaining > 0) {
            int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
            if (read < 0) {
                return;
            }
            remaining -= read;
        }
    }

    private static void sleep(int millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("SSE 服务线程被中断", e);
        }
    }
}
