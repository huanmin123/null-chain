package com.gitee.huanminabc.test.nullchain.leaf.http.support;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolConfig;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 WebSocket 测试服务，覆盖 WebSocket 测试用到的端点。
 *
 * <p>使用 Netty 的 HTTP 编解码与 WebSocket 握手处理器，在随机本地端口启动，
 * 不需要 Node、{@code ws} 或外部网络。服务在首次访问 {@link #baseUrl()} 时惰性启动，
 * JVM 退出时关闭。</p>
 */
public final class LocalWebSocketServer {

    private static final String SUPPORTED_PROTOCOLS = "chat,superchat,notification";
    private static final long NOTIFICATION_INTERVAL_SECONDS = 5;

    private static volatile String baseUrl;
    private static EventLoopGroup bossGroup;
    private static EventLoopGroup workerGroup;
    private static Channel serverChannel;

    private LocalWebSocketServer() {
    }

    public static String baseUrl() {
        if (baseUrl == null) {
            synchronized (LocalWebSocketServer.class) {
                if (baseUrl == null) {
                    start();
                }
            }
        }
        return baseUrl;
    }

    private static void start() {
        bossGroup = new NioEventLoopGroup(1, daemonFactory("local-ws-boss"));
        workerGroup = new NioEventLoopGroup(0, daemonFactory("local-ws-worker"));
        try {
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel channel) {
                            ChannelPipeline pipeline = channel.pipeline();
                            pipeline.addLast(new HttpServerCodec());
                            pipeline.addLast(new HttpObjectAggregator(64 * 1024));
                            pipeline.addLast(new WebSocketServerProtocolHandler(
                                    WebSocketServerProtocolConfig.newBuilder()
                                            .websocketPath("/")
                                            .checkStartsWith(true)
                                            .subprotocols(SUPPORTED_PROTOCOLS)
                                            .allowExtensions(true)
                                            .maxFramePayloadLength(1024 * 1024)
                                            .build()));
                            pipeline.addLast(new TestWebSocketFrameHandler());
                        }
                    });
            ChannelFuture bindFuture = bootstrap.bind("127.0.0.1", 0).sync();
            serverChannel = bindFuture.channel();
            baseUrl = "ws://127.0.0.1:" + ((InetSocketAddress) serverChannel.localAddress()).getPort();
            Runtime.getRuntime().addShutdownHook(new Thread(LocalWebSocketServer::stop));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop();
            throw new IllegalStateException("启动本地 WebSocket 服务被中断", e);
        } catch (RuntimeException e) {
            stop();
            throw new IllegalStateException("启动本地 WebSocket 服务失败", e);
        }
    }

    private static synchronized void stop() {
        Channel channel = serverChannel;
        serverChannel = null;
        if (channel != null) {
            channel.close().syncUninterruptibly();
        }
        if (bossGroup != null) {
            bossGroup.shutdownGracefully(0, 100, TimeUnit.MILLISECONDS);
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully(0, 100, TimeUnit.MILLISECONDS);
            workerGroup = null;
        }
    }

    private static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static final class TestWebSocketFrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {

        private String path = "/ws";
        private String selectedProtocol;
        private ScheduledFuture<?> notificationFuture;

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object event) throws Exception {
            if (event instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
                WebSocketServerProtocolHandler.HandshakeComplete complete =
                        (WebSocketServerProtocolHandler.HandshakeComplete) event;
                this.path = stripQuery(complete.requestUri());
                this.selectedProtocol = complete.selectedSubprotocol();
                sendWelcome(ctx);
                startPeriodicNotifications(ctx);
            }
            super.userEventTriggered(ctx, event);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
            if (frame instanceof TextWebSocketFrame) {
                handleText(ctx, ((TextWebSocketFrame) frame).text());
            } else if (frame instanceof BinaryWebSocketFrame) {
                handleBinary(ctx, ByteBufUtil.getBytes(frame.content()));
            } else if (frame instanceof CloseWebSocketFrame) {
                CloseWebSocketFrame closeFrame = (CloseWebSocketFrame) frame;
                ctx.writeAndFlush(new CloseWebSocketFrame(closeFrame.statusCode(), closeFrame.reasonText()))
                        .addListener(ChannelFutureListener.CLOSE);
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            cancelNotifications();
            super.channelInactive(ctx);
        }

        private void handleText(ChannelHandlerContext ctx, String text) {
            JSONObject json = parseJson(text);
            if (json == null) {
                JSONObject echo = new JSONObject();
                echo.put("type", "echo");
                echo.put("message", text);
                echo.put("timestamp", Instant.now().toString());
                sendText(ctx, echo.toJSONString());
                return;
            }

            String type = json.getString("type");
            if ("ping".equals(type)) {
                if (supportsPong(path)) {
                    sendText(ctx, "{\"type\":\"pong\"}");
                }
                return;
            }
            if ("echo".equals(type)) {
                JSONObject echo = new JSONObject();
                echo.put("type", "echo");
                echo.put("original", json);
                echo.put("timestamp", Instant.now().toString());
                sendText(ctx, echo.toJSONString());
                return;
            }
            if ("close".equals(type)) {
                close(ctx, 1000, "客户端请求关闭");
                return;
            }
            if ("close-abnormal".equals(type)) {
                abort(ctx);
                return;
            }
            if ("close-going-away".equals(type)) {
                close(ctx, 1001, "端点离开");
                return;
            }
            if ("close-server-error".equals(type)) {
                close(ctx, 1011, "服务器错误");
                return;
            }

            JSONObject response = new JSONObject();
            response.put("type", "response");
            response.put("received", json);
            response.put("timestamp", Instant.now().toString());
            sendText(ctx, response.toJSONString());
        }

        private void handleBinary(ChannelHandlerContext ctx, byte[] bytes) {
            String content = new String(bytes, StandardCharsets.UTF_8);
            if ("/ws-heartbeat-binary".equals(path) && "PING".equals(content)) {
                ctx.writeAndFlush(new BinaryWebSocketFrame(
                        ctx.alloc().buffer(4).writeBytes("PONG".getBytes(StandardCharsets.UTF_8))));
                return;
            }
            ctx.writeAndFlush(new BinaryWebSocketFrame(
                    ctx.alloc().buffer(bytes.length).writeBytes(bytes)));
        }

        private void sendWelcome(ChannelHandlerContext ctx) {
            JSONObject welcome = new JSONObject();
            welcome.put("type", "welcome");
            welcome.put("message", "连接成功");
            welcome.put("timestamp", Instant.now().toString());
            welcome.put("protocol", selectedProtocol);
            sendText(ctx, welcome.toJSONString());
        }

        private void startPeriodicNotifications(ChannelHandlerContext ctx) {
            if (!supportsPeriodicNotification(path)) {
                return;
            }
            notificationFuture = ctx.executor().scheduleAtFixedRate(() -> {
                if (!ctx.channel().isActive()) {
                    cancelNotifications();
                    return;
                }
                JSONObject notification = new JSONObject();
                notification.put("type", "notification");
                notification.put("message", "这是一条定期测试消息");
                notification.put("timestamp", Instant.now().toString());
                notification.put("count", System.currentTimeMillis() % 1000);
                sendText(ctx, notification.toJSONString());
            }, NOTIFICATION_INTERVAL_SECONDS, NOTIFICATION_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }

        private void cancelNotifications() {
            ScheduledFuture<?> future = notificationFuture;
            notificationFuture = null;
            if (future != null) {
                future.cancel(false);
            }
        }

        private void sendText(ChannelHandlerContext ctx, String text) {
            if (ctx.channel().isActive()) {
                ctx.channel().writeAndFlush(new TextWebSocketFrame(text));
            }
        }

        private void close(ChannelHandlerContext ctx, int code, String reason) {
            if (ctx.channel().isActive()) {
                ctx.channel().writeAndFlush(new CloseWebSocketFrame(code, reason))
                        .addListener(ChannelFutureListener.CLOSE);
            }
        }

        private void abort(ChannelHandlerContext ctx) {
            ctx.channel().config().setOption(ChannelOption.SO_LINGER, 0);
            ctx.channel().close();
        }

        private JSONObject parseJson(String text) {
            if (text == null) {
                return null;
            }
            String trimmed = text.trim();
            if (!trimmed.startsWith("{")) {
                return null;
            }
            try {
                return JSON.parseObject(trimmed);
            } catch (Exception e) {
                return null;
            }
        }

        private String stripQuery(String uri) {
            if (uri == null || uri.isEmpty()) {
                return "/ws";
            }
            int query = uri.indexOf('?');
            return query >= 0 ? uri.substring(0, query) : uri;
        }

        private boolean supportsPong(String path) {
            return "/ws-heartbeat".equals(path)
                    || "/ws-full".equals(path)
                    || "/ws-heartbeat-binary".equals(path);
        }

        private boolean supportsPeriodicNotification(String path) {
            return !"/ws-heartbeat-timeout".equals(path);
        }
    }
}
