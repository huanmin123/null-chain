package com.gitee.huanminabc.test.nullchain.leaf.http;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.leaf.http.HttpStatusException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 普通 HTTP 2xx/非 2xx 状态契约测试，使用本地回环服务，不依赖外网。
 */
public class NullHttpStatusTest {

    private static HttpServer server;
    private static String baseUrl;
    private static final AtomicInteger NOT_FOUND_HITS = new AtomicInteger();
    private static final AtomicInteger ERROR_HITS = new AtomicInteger();

    @BeforeAll
    public static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> respond(exchange, 200, "text/plain", "hello"));
        server.createContext("/notfound", exchange -> {
            NOT_FOUND_HITS.incrementAndGet();
            respond(exchange, 404, "text/plain; charset=utf-8",
                    "missing?token=secret&password=p");
        });
        server.createContext("/error", exchange -> {
            ERROR_HITS.incrementAndGet();
            respond(exchange, 500, "text/plain; charset=utf-8", "server error");
        });
        server.createContext("/nocontent", exchange -> respond(exchange, 204, "text/plain", ""));
        server.createContext("/json", exchange -> respond(exchange, 200, "application/json", "{\"name\":\"n\"}"));
        server.createContext("/echo", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            respond(exchange, 200, "text/plain; charset=utf-8", query == null ? "" : query);
        });
        server.createContext("/file", exchange -> respond(exchange, 200,
                "application/octet-stream", "file-content"));
        server.createContext("/truncated", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, 100);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write("short".getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    public static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @BeforeEach
    public void resetHits() {
        NOT_FOUND_HITS.set(0);
        ERROR_HITS.set(0);
    }

    @Test
    public void successResponseShouldBeReadNormally() {
        assertEquals("hello", Null.ofHttp(baseUrl + "/ok").get().toSTR().get());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8),
                Null.ofHttp(baseUrl + "/ok").get().toBytes().get());
    }

    @Test
    public void notFoundShouldThrowHttpStatusExceptionWithSanitizedDetails() {
        HttpStatusException error = assertThrows(HttpStatusException.class,
                () -> Null.ofHttp(baseUrl + "/notfound?token=query-secret").get().toSTR().get());

        assertEquals(404, error.getStatusCode());
        assertTrue(error.getUrl().startsWith(baseUrl + "/notfound"), error.getUrl());
        assertFalse(error.getUrl().contains("token=query-secret"), error.getUrl());
        assertNotNull(error.getBodySnippet());
        assertTrue(error.getBodySnippet().contains("missing"), error.getBodySnippet());
        assertFalse(error.getBodySnippet().contains("secret"), error.getBodySnippet());
        assertFalse(error.getBodySnippet().contains("password=p"), error.getBodySnippet());
        assertEquals(1, NOT_FOUND_HITS.get(), "非 2xx 不应按状态码重试");
    }

    @Test
    public void serverErrorShouldThrowForBytesAndInputStream() {
        assertThrows(HttpStatusException.class,
                () -> Null.ofHttp(baseUrl + "/error").get().toBytes().get());
        assertThrows(HttpStatusException.class,
                () -> Null.ofHttp(baseUrl + "/error").get().toInputStream().get());
        assertEquals(2, ERROR_HITS.get(), "每次调用只应发送一次请求");
    }

    @Test
    public void serverErrorShouldThrowForJsonEntry() {
        HttpStatusException error = assertThrows(HttpStatusException.class,
                () -> Null.ofHttp(baseUrl + "/error").get().toFromJson(TestPayload.class).get());

        assertEquals(500, error.getStatusCode());
        assertTrue(error.getBodySnippet().contains("server error"));
    }

    @Test
    public void downloadFailureShouldNotTouchExistingFile() throws Exception {
        Path target = Files.createTempFile("null-chain-download-", ".bin");
        try {
            byte[] original = "original-content".getBytes(StandardCharsets.UTF_8);
            Files.write(target, original);

            assertThrows(HttpStatusException.class,
                    () -> Null.ofHttp(baseUrl + "/notfound").get().downloadFile(target.toString()).get());

            assertArrayEquals(original, Files.readAllBytes(target));
        } finally {
            Files.deleteIfExists(target);
        }
    }

    @Test
    public void noContentResponseShouldKeepEmptyResultContract() {
        assertNull(Null.ofHttp(baseUrl + "/nocontent").get().toSTR().orElseNull());
    }

    @Test
    public void jsonSuccessShouldBeParsed() {
        TestPayload payload = Null.ofHttp(baseUrl + "/json").get().toFromJson(TestPayload.class).get();
        assertEquals("n", payload.getName());
    }

    @Test
    public void noArgGetAndDeleteShouldPreserveOriginalQuery() {
        assertEquals("raw=a%26b",
                Null.ofHttp(baseUrl + "/echo?raw=a%26b").get().toSTR().get());
        assertEquals("x=1",
                Null.ofHttp(baseUrl + "/echo?x=1").del().toSTR().get());
    }

    @Test
    public void stringParamsShouldKeepEqualsSignAndOriginalQuery() {
        // 用 Object 变量避免命中 ofHttp(String httpName, String url) 重载。
        Object params = "a=b=c&v=x%26y";
        String query = Null.ofHttp(baseUrl + "/echo?orig=1", params)
                .get().toSTR().get();

        assertTrue(query.contains("a=b%3Dc"), query);
        assertTrue(query.contains("v=x%2526y"), query);
        assertTrue(query.contains("orig=1"), query);
    }

    @Test
    public void mapParamsShouldIgnoreNullAndEncodeRawValues() {
        Map<String, Object> params = new HashMap<>();
        params.put("nullValue", null);
        params.put("raw", "a&b=c");

        String query = Null.ofHttp(baseUrl + "/echo?orig=2", params).get().toSTR().get();

        assertFalse(query.contains("nullValue"), query);
        assertTrue(query.contains("raw=a%26b%3Dc"), query);
        assertTrue(query.contains("orig=2"), query);
    }

    @Test
    public void successfulDownloadShouldWriteCompleteTarget() throws Exception {
        Path dir = Files.createTempDirectory("null-chain-download-ok-");
        Path target = dir.resolve("nested/file.bin");
        try {
            Boolean result = Null.ofHttp(baseUrl + "/file").get()
                    .downloadFile(target.toString()).get();

            assertTrue(result);
            assertArrayEquals("file-content".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(target));
            assertNoTempFiles(dir);
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    public void interruptedDownloadShouldPreserveExistingTargetAndCleanTemp() throws Exception {
        Path dir = Files.createTempDirectory("null-chain-download-fail-");
        Path target = dir.resolve("file.bin");
        try {
            byte[] original = "original".getBytes(StandardCharsets.UTF_8);
            Files.write(target, original);

            assertThrows(RuntimeException.class, () -> Null.ofHttp(baseUrl + "/truncated")
                    .retryCount(0).get().downloadFile(target.toString()).get());

            assertArrayEquals(original, Files.readAllBytes(target));
            assertNoTempFiles(dir);
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    public void downloadShouldReplaceSymbolicLinkEntryWithoutTouchingTargetFile() throws Exception {
        Path dir = Files.createTempDirectory("null-chain-download-link-");
        Path real = dir.resolve("real.bin");
        Path link = dir.resolve("link.bin");
        try {
            byte[] original = "real-content".getBytes(StandardCharsets.UTF_8);
            Files.write(real, original);
            try {
                Files.createSymbolicLink(link, real.getFileName());
            } catch (UnsupportedOperationException | IOException e) {
                return;
            }

            Null.ofHttp(baseUrl + "/file").get().downloadFile(link.toString()).get();

            assertFalse(Files.isSymbolicLink(link), "应替换符号链接目录项");
            assertArrayEquals(original, Files.readAllBytes(real), "链接指向的原文件不应被覆盖");
            assertArrayEquals("file-content".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(link));
        } finally {
            deleteRecursively(dir);
        }
    }

    private static void assertNoTempFiles(Path dir) throws IOException {
        try (java.util.stream.Stream<Path> files = Files.walk(dir)) {
            assertTrue(files.noneMatch(path -> path.getFileName().toString().startsWith(".null-chain-download-")),
                    "临时文件应已清理");
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (java.util.stream.Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        }
    }

    public static class TestPayload {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
