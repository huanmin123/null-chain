package com.gitee.huanminabc.nullchain.leaf.http.websocket;

import com.gitee.huanminabc.jcommon.multithreading.context.AsyncTaskContext;
import com.gitee.huanminabc.jcommon.multithreading.context.AsyncTaskSnapshot;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * WebSocket 控制器
 * 
 * <p>管理 WebSocket 连接和消息队列，提供发送消息、关闭连接等功能。
 * 支持消息队列管理，在网络异常时自动重发待发送的消息。
 * 支持心跳检测机制，定期发送心跳并检测超时。</p>
 * 
 * <p>实现了 {@link AutoCloseable} 接口，支持 try-with-resources 语法自动释放资源：</p>
 * <pre>{@code
 * try (WebSocketController controller = Null.ofHttp("ws://example.com/ws")
 *         .toWebSocket(listener)) {
 *     // 使用 controller
 *     controller.send("Hello");
 * } // 自动调用 close() 释放资源
 * }</pre>
 * 
 * @author huanmin
 * @since 1.1.2
 */
@Slf4j
public class WebSocketController implements AutoCloseable {
    /** 消息队列 */
    private final ConcurrentLinkedQueue<WebSocketMessage> messageQueue = new ConcurrentLinkedQueue<>();
    
    /** 消息队列大小计数器（避免 ConcurrentLinkedQueue.size() 的 O(n) 操作） */
    private final AtomicInteger queueSize = new AtomicInteger(0);
    
    /** 消息队列操作锁（确保检查-添加操作的原子性） */
    private final Object queueLock = new Object();
    
    /** 消息队列最大大小（默认1000，0表示无限制） */
    private volatile int maxQueueSize = 1000;

    /** 队列满时的处理策略 */
    public enum QueueFullPolicy {
        /** 拒绝新消息 */
        REJECT,
        /** 丢弃最旧的消息 */
        DROP_OLDEST
    }
    
    /** 队列满时的处理策略（默认丢弃最旧的消息）
     * -- GETTER --
     *  获取队列满时的处理策略
     * 处理策略
     */
    @Getter
    private volatile QueueFullPolicy queueFullPolicy = QueueFullPolicy.DROP_OLDEST;
    
    /** 连接状态（统一管理，基于此状态计算 isOpen） */
    private volatile WebSocketConnectionState connectionState = WebSocketConnectionState.INITIAL;
    
    /** 内部 WebSocket 实例（由策略类设置）
     * -- SETTER --
     *  设置内部 WebSocket 实例
     * webSocket OkHttp WebSocket 实例
     * -- GETTER --
     *  获取内部 WebSocket 实例
     *  <p>注意：此方法主要用于策略类在重连时关闭旧连接，一般用户不应直接使用。</p>
     *  OkHttp WebSocket 实例，如果未设置则返回 null
     */
    @Setter
    @Getter
    private volatile okhttp3.WebSocket webSocket;
    
    /** 心跳处理器 */
    private volatile WebSocketHeartbeatHandler heartbeatHandler;
    
    /** 心跳间隔（毫秒） */
    @Getter
    private volatile long heartbeatInterval = 30000;
    
    /** 心跳超时时间（毫秒） */
    @Getter
    private volatile long heartbeatTimeout = 10000;
    
    /** 共享的线程池（用于重连任务） */
    private static final ExecutorService SHARED_EXECUTOR = createSharedExecutor();
    
    /** 心跳定时任务执行器（复用，避免频繁创建销毁） */
    private static final ScheduledExecutorService SHARED_HEARTBEAT_EXECUTOR = createSharedHeartbeatExecutor();
    
    /**
     * 创建共享的重连线程池
     * 
     * <p>注意：使用 daemon 线程，JVM 关闭时会自动终止，不需要关闭钩子。
     * 如果需要显式关闭，可以调用 {@link ExecutorService#shutdown()}。</p>
     * 
     * @return 线程池
     */
    private static ExecutorService createSharedExecutor() {
        return Executors.newCachedThreadPool(new ThreadFactory() {
            private final AtomicInteger threadNumber = new AtomicInteger(1);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "WebSocket-Reconnect-" + threadNumber.getAndIncrement());
                t.setDaemon(true); // Daemon 线程，JVM 关闭时自动终止
                return t;
            }
        });
    }
    
    /**
     * 创建共享的心跳执行器
     * 
     * <p>注意：使用 daemon 线程，JVM 关闭时会自动终止，不需要关闭钩子。
     * 如果需要显式关闭，可以调用 {@link ScheduledExecutorService#shutdown()}。</p>
     * 
     * @return 定时任务执行器
     */
    private static ScheduledExecutorService createSharedHeartbeatExecutor() {
        return Executors.newScheduledThreadPool(2, new ThreadFactory() {
            private final AtomicInteger threadNumber = new AtomicInteger(1);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "WebSocket-Heartbeat-" + threadNumber.getAndIncrement());
                t.setDaemon(true); // Daemon 线程，JVM 关闭时自动终止
                return t;
            }
        });
    }
    
    /** 心跳生成/发送线程池（与定时器隔离，避免慢处理器占住共用定时线程） */
    private static final ExecutorService HEARTBEAT_SENDER_EXECUTOR = Executors.newCachedThreadPool(new ThreadFactory() {
        private final AtomicInteger threadNumber = new AtomicInteger(1);
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "WebSocket-Heartbeat-Sender-" + threadNumber.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    });
    
    /** 心跳发送任务 */
    private volatile ScheduledFuture<?> heartbeatSendTask;
    
    /** 心跳超时检测任务 */
    private volatile ScheduledFuture<?> heartbeatTimeoutTask;
    
    /** 当前未决心跳轮次的截止时间（System.nanoTime() 基准，0 表示没有未决轮次） */
    private final AtomicLong heartbeatRoundDeadlineNanos = new AtomicLong(0L);
    
    /** 心跳生成/发送进行中标志（慢处理器不叠加执行） */
    private final AtomicBoolean heartbeatSendInProgress = new AtomicBoolean(false);
    
    /** 心跳轮次代次（启动/停止检测时递增，防止旧发送任务写入新轮次） */
    private final AtomicLong heartbeatEpoch = new AtomicLong(0L);
    
    /** 服务器返回的选中子协议
     * -- SETTER --
     *  设置服务器返回的选中子协议（由策略类调用）
     * -- GETTER --
     *  获取服务器返回的选中子协议
     *  <p>在握手成功后，如果服务器返回了子协议，可以通过此方法获取。</p>
     *  subprotocol 服务器返回的子协议
     * 服务器返回的子协议，如果未设置则返回 null
     */
    @Getter
    @Setter
    private volatile String selectedSubprotocol;
    
    /** 重连触发器（由策略类设置）
     * -- SETTER --
     *  设置重连触发器
     *  <p>由策略类调用，用于在连接关闭后发送消息时触发重连。</p>
     *
     * trigger 重连触发器，当连接关闭后发送消息时会被调用
     */
    private volatile Runnable reconnectTrigger;

    /** WebSocket 生命周期内复用的异步上下文快照 */
    private volatile AsyncTaskSnapshot asyncContextSnapshot;
    
    /** 重连锁（确保重连操作的原子性） */
    private final Object reconnectLock = new Object();
    
    /** 重连计数器（统一管理，避免每次创建新的） */
    private final AtomicInteger reconnectAttempt = new AtomicInteger(0);
    
    /** 重连状态：是否正在重连中 */
    private final AtomicBoolean isReconnecting = new AtomicBoolean(false);
    
    /** 最大重连次数（由策略类设置） */
    @Setter
    private volatile int maxReconnectCount = 0;
    
    /** 重连间隔（毫秒，由策略类设置） */
    @Setter
    private volatile long reconnectInterval = 1000;
    
    /** 心跳超时导致的重连次数（防止死循环） */
    private final AtomicInteger heartbeatTimeoutReconnectCount = new AtomicInteger(0);
    
    /** 心跳超时导致的最大重连次数（默认3次，防止死循环） */
    private static final int MAX_HEARTBEAT_TIMEOUT_RECONNECT = 3;
    
    /** 控制器是否已销毁（防止销毁后继续使用） */
    private final AtomicBoolean destroyed = new AtomicBoolean(false);
    
    /** 连接结束的同步锁（用于等待连接结束） */
    private final CountDownLatch completionLatch = new CountDownLatch(1);
    
    /** 是否已经触发完成信号（确保只触发一次） */
    private final AtomicBoolean completionSignaled = new AtomicBoolean(false);

    /**
     * 检查是否已设置重连触发器
     * 
     * @return 如果已设置返回 true，否则返回 false
     */
    public boolean hasReconnectTrigger() {
        return reconnectTrigger != null;
    }
    
    /**
     * 获取当前重连次数
     * 
     * @return 当前重连次数
     */
    public int getReconnectAttempt() {
        return reconnectAttempt.get();
    }
    
    /**
     * 重置重连计数器
     */
    public void resetReconnectAttempt() {
        reconnectAttempt.set(0);
        isReconnecting.set(false);
        // 注意：不重置心跳超时重连次数，因为这是为了防止死循环的累计计数
    }
    
    /**
     * 重置心跳超时重连计数（在连接成功建立且收到心跳回复后调用）
     */
    public void resetHeartbeatTimeoutReconnectCount() {
        heartbeatTimeoutReconnectCount.set(0);
    }
    
    /**
     * 检查是否正在重连
     * 
     * @return 如果正在重连返回 true，否则返回 false
     */
    public boolean isReconnecting() {
        return isReconnecting.get();
    }
    
    /**
     * 设置重连状态
     * 
     * @param reconnecting 是否正在重连
     * @return 如果状态设置成功返回 true，如果已经在目标状态返回 false
     */
    public boolean setReconnecting(boolean reconnecting) {
        if (reconnecting) {
            // 尝试设置为重连中，如果已经是重连中则返回 false（防止重复重连）
            return isReconnecting.compareAndSet(false, true);
        } else {
            // 取消重连状态
            isReconnecting.set(false);
            return true;
        }
    }
    
    /**
     * 触发重连（统一入口，确保原子性）
     * 
     * <p>此方法确保重连操作的原子性，防止重复触发。</p>
     * 
     * @param reason 触发重连的原因
     * @return 如果成功触发重连返回 true，否则返回 false
     */
    public boolean triggerReconnect(String reason) {
        // 检查控制器是否已销毁
        if (isDestroyed()) {
            log.debug("控制器已销毁，无法触发重连: {}", reason);
            return false;
        }
        
        // 使用同步块确保原子性
        synchronized (reconnectLock) {
            // 再次检查控制器是否已销毁（双重检查）
            if (isDestroyed()) {
                log.debug("控制器已销毁，无法触发重连: {}", reason);
                return false;
            }
            
            // 检查是否正在重连
            if (isReconnecting.get()) {
                log.debug("重连已在进行中，跳过触发: {}", reason);
                return false;
            }
            
            // 检查是否允许重连
            if (maxReconnectCount <= 0) {
                log.debug("未配置重连，跳过触发: {}", reason);
                return false;
            }
            
            // 检查重连触发器是否设置
            Runnable trigger = reconnectTrigger;
            if (trigger == null) {
                log.debug("重连触发器未设置，跳过触发: {}", reason);
                return false;
            }
            
            // 尝试设置重连状态
            if (!setReconnecting(true)) {
                log.debug("无法设置重连状态，可能正在重连: {}", reason);
                return false;
            }
            
            // 触发重连
            log.info("触发重连: {}, 待发送消息数: {}", reason, getPendingMessageCount());
            trigger.run();
            return true;
        }
    }
    
    /**
     * 增加重连次数
     * 
     * @return 增加后的重连次数
     */
    public int incrementReconnectAttempt() {
        return reconnectAttempt.incrementAndGet();
    }
    
    /**
     * 检查是否超过最大重连次数
     * 
     * @return 如果超过最大重连次数返回 true，否则返回 false
     */
    public boolean isReconnectExhausted() {
        return maxReconnectCount > 0 && reconnectAttempt.get() > maxReconnectCount;
    }

    public void bindAsyncContextSnapshot(AsyncTaskSnapshot snapshot) {
        this.asyncContextSnapshot = snapshot;
    }

    public void setReconnectTrigger(Runnable reconnectTrigger) {
        if (reconnectTrigger == null) {
            this.reconnectTrigger = null;
            this.asyncContextSnapshot = null;
            return;
        }
        if (this.asyncContextSnapshot == null) {
            this.asyncContextSnapshot = AsyncTaskContext.capture();
        }
        this.reconnectTrigger = wrapContext(reconnectTrigger);
    }

    public Runnable wrapContext(Runnable task) {
        AsyncTaskSnapshot snapshot = asyncContextSnapshot;
        return snapshot == null ? AsyncTaskContext.wrap(task) : snapshot.wrap(task);
    }

    public void runWithContext(Runnable task) {
        wrapContext(task).run();
    }

    /**
     * 设置连接状态（统一管理）
     * 
     * @param newState 新状态
     */
    public void setConnectionState(WebSocketConnectionState newState) {
        WebSocketConnectionState oldState = this.connectionState;
        if (oldState != newState) {
            this.connectionState = newState;
            log.debug("连接状态变化: {} -> {}", oldState, newState);
            
            // 如果状态变为CLOSED或FAILED，触发完成信号（只触发一次）
            if ((newState == WebSocketConnectionState.CLOSED || newState == WebSocketConnectionState.FAILED) 
                    && completionSignaled.compareAndSet(false, true)) {
                completionLatch.countDown();
                log.debug("连接已结束，触发完成信号，状态: {}", newState);
            }
        }
    }
    
    /**
     * 设置连接状态（兼容旧 API）
     * 
     * @param open 是否打开
     */
    public void setOpen(boolean open) {
        if (open) {
            setConnectionState(WebSocketConnectionState.CONNECTED);
        } else {
            // 只有在非关闭状态时才设置为关闭
            WebSocketConnectionState current = this.connectionState;
            if (current != WebSocketConnectionState.CLOSING && 
                current != WebSocketConnectionState.CLOSED &&
                current != WebSocketConnectionState.FAILED) {
                setConnectionState(WebSocketConnectionState.CLOSED);
            }
        }
    }
    
    /**
     * 获取连接状态
     * 
     * @return 连接状态
     */
    public WebSocketConnectionState getConnectionState() {
        return connectionState;
    }
    
    /**
     * 发送文本消息
     * 
     * <p>如果连接已建立，立即发送；否则将消息加入队列，等待连接建立后发送。</p>
     * 
     * <p>注意：如果连接已关闭，消息会被加入队列，但不会立即发送。
     * 如果配置了重连，会在重连成功后自动发送；否则消息可能丢失。</p>
     * 
     * @param text 文本消息内容
     * @return 如果连接已建立且发送成功返回 true，否则返回 false（消息已加入队列）
     */
    public boolean send(String text) {
        // 检查控制器是否已销毁
        if (isDestroyed()) {
            log.warn("控制器已销毁，无法发送消息");
            return false;
        }
        
        if (text == null) {
            return false;
        }
        
        WebSocketMessage message = WebSocketMessage.text(text);
        
        // 检查队列大小限制
        if (!addToQueue(message)) {
            log.warn("消息队列已满，无法添加新消息");
            return false;
        }
        
        boolean sent = trySend();
        
        // 如果连接已关闭且消息队列不为空，尝试触发重连
        if (!sent && !isOpen() && getPendingMessageCount() > 0 && reconnectTrigger != null) {
            log.debug("连接已关闭，消息已加入队列，待发送消息数: {}", getPendingMessageCount());
            triggerReconnect("连接已关闭，但有待发送消息");
        } else if (!sent && !isOpen()) {
            log.debug("连接已关闭，消息已加入队列，待发送消息数: {}，但未配置重连机制", getPendingMessageCount());
        }
        
        return sent;
    }
    
    /**
     * 发送二进制消息
     * 
     * <p>如果连接已建立，立即发送；否则将消息加入队列，等待连接建立后发送。</p>
     * 
     * <p>注意：如果连接已关闭，消息会被加入队列，但不会立即发送。
     * 如果配置了重连，会在重连成功后自动发送；否则消息可能丢失。</p>
     * 
     * @param bytes 二进制消息内容
     * @return 如果连接已建立且发送成功返回 true，否则返回 false（消息已加入队列）
     */
    public boolean send(byte[] bytes) {
        // 检查控制器是否已销毁
        if (isDestroyed()) {
            log.warn("控制器已销毁，无法发送消息");
            return false;
        }
        
        if (bytes == null) {
            return false;
        }
        
        WebSocketMessage message = WebSocketMessage.binary(bytes);
        
        // 检查队列大小限制
        if (!addToQueue(message)) {
            log.warn("消息队列已满，无法添加新消息");
            return false;
        }
        
        boolean sent = trySend();
        
        // 如果连接已关闭且消息队列不为空，尝试触发重连
        if (!sent && !isOpen() && getPendingMessageCount() > 0 && reconnectTrigger != null) {
            log.debug("连接已关闭，消息已加入队列，待发送消息数: {}", getPendingMessageCount());
            triggerReconnect("连接已关闭，但有待发送消息");
        } else if (!sent && !isOpen()) {
            log.debug("连接已关闭，消息已加入队列，待发送消息数: {}，但未配置重连机制", getPendingMessageCount());
        }
        
        return sent;
    }
    
    /**
     * 将消息添加到队列（处理队列大小限制）
     * 
     * <p>使用同步块确保检查-添加操作的原子性，防止竞态条件。</p>
     * 
     * @param message 消息
     * @return 如果成功添加返回 true，否则返回 false
     */
    private boolean addToQueue(WebSocketMessage message) {
        if (message == null) {
            log.warn("尝试添加 null 消息到队列，忽略");
            return false;
        }
        
        // 使用同步块确保检查-添加操作的原子性
        synchronized (queueLock) {
            // 使用原子计数器检查队列大小，避免 O(n) 的 size() 操作
            int currentSize = queueSize.get();
            
            if (maxQueueSize > 0 && currentSize >= maxQueueSize) {
                // 队列已满，根据策略处理
                if (queueFullPolicy == QueueFullPolicy.DROP_OLDEST) {
                    // 丢弃最旧的消息（原子操作）
                    WebSocketMessage dropped = messageQueue.poll();
                    if (dropped != null) {
                        queueSize.decrementAndGet();
                        log.warn("队列已满（大小: {}），丢弃最旧的消息（类型: {}），添加新消息（类型: {}）", 
                                currentSize, dropped.getType(), message.getType());
                    }
                    // 尝试添加新消息
                    if (messageQueue.offer(message)) {
                        queueSize.incrementAndGet();
                        return true;
                    }
                    log.error("队列已满，丢弃旧消息后仍无法添加新消息，可能发生异常");
                    return false;
                } else {
                    // 拒绝新消息
                    log.warn("队列已满（大小: {}），拒绝新消息（类型: {}），策略: REJECT", 
                            currentSize, message.getType());
                    return false;
                }
            } else {
                // 尝试添加消息
                if (messageQueue.offer(message)) {
                    queueSize.incrementAndGet();
                    log.debug("消息已添加到队列，队列大小: {}, 消息类型: {}", queueSize.get(), message.getType());
                    return true;
                }
                log.error("无法添加消息到队列，可能发生异常");
                return false;
            }
        }
    }
    
    /**
     * 尝试发送队列中的消息
     * 
     * <p>注意：此方法可能被多个线程并发调用，需要保证线程安全。</p>
     * 
     * @return 是否成功发送了消息
     */
    public boolean trySend() {
        // 检查控制器是否已销毁
        if (isDestroyed()) {
            return false;
        }

        // 取队首、发送和出队必须串行，避免并发发送重复消息或误删后继消息。
        synchronized (queueLock) {
            while (!messageQueue.isEmpty()) {
                if (isDestroyed()) {
                    return false;
                }
                okhttp3.WebSocket ws = this.webSocket;
                if (!isOpen() || ws == null) {
                    // 连接已关闭或未建立，停止发送
                    return false;
                }

                WebSocketMessage message = messageQueue.peek();
                if (message == null) {
                    break;
                }

                try {
                    if (!isOpen() || this.webSocket != ws) {
                        return false;
                    }

                    boolean sent = message.getType() == WebSocketMessage.MessageType.TEXT
                            ? ws.send(message.getText())
                            : ws.send(okio.ByteString.of(message.getBytes()));

                    if (!isOpen() || this.webSocket != ws) {
                        return false;
                    }

                    if (sent) {
                        if (messageQueue.remove(message)) {
                            queueSize.decrementAndGet();
                        }
                        log.debug("消息发送成功，队列剩余: {}", queueSize.get());
                        continue;
                    }
                    handleSendFailure(message, null);
                } catch (Exception e) {
                    if (!isOpen() || this.webSocket != ws) {
                        log.debug("连接已关闭，停止发送消息", e);
                        return false;
                    }
                    handleSendFailure(message, e);
                }
                // 发送失败后保留或释放队首，等待下次尝试
                break;
            }
        }

        return messageQueue.isEmpty();
    }

    /**
     * 处理一次实际发送失败。累计三次失败后释放队首并记录原因，否则保留队首等待重试。
     */
    private void handleSendFailure(WebSocketMessage message, Exception cause) {
        int retryCount = message.incrementRetryCount();
        if (message.isRetryExhausted()) {
            if (messageQueue.remove(message)) {
                queueSize.decrementAndGet();
            }
            if (cause == null) {
                log.error("消息发送被底层拒绝，累计失败{}次，释放队首。消息类型: {}, 队列剩余: {}",
                        retryCount, message.getType(), queueSize.get());
            } else {
                log.error("消息发送异常，累计失败{}次，释放队首。消息类型: {}, 异常: {}, 队列剩余: {}",
                        retryCount, message.getType(), cause.getClass().getSimpleName(), queueSize.get(), cause);
            }
        } else if (cause == null) {
            log.warn("消息发送被底层拒绝，重试次数: {}/{}，保留队首。消息类型: {}, 队列剩余: {}",
                    retryCount, WebSocketMessage.getMaxRetryCount(), message.getType(), queueSize.get());
        } else {
            log.warn("消息发送异常，重试次数: {}/{}，保留队首。消息类型: {}, 异常: {}, 队列剩余: {}",
                    retryCount, WebSocketMessage.getMaxRetryCount(), message.getType(),
                    cause.getClass().getSimpleName(), queueSize.get(), cause);
        }
    }
    
    /**
     * 设置消息队列最大大小
     * 
     * @param maxSize 最大大小，0表示无限制
     */
    public void setMaxQueueSize(int maxSize) {
        this.maxQueueSize = maxSize >= 0 ? maxSize : 0;
    }
    
    /**
     * 获取消息队列最大大小
     * 
     * @return 最大大小，0表示无限制
     */
    public int getMaxQueueSize() {
        return maxQueueSize;
    }
    
    /**
     * 设置队列满时的处理策略
     * 
     * @param policy 处理策略
     */
    public void setQueueFullPolicy(QueueFullPolicy policy) {
        this.queueFullPolicy = policy != null ? policy : QueueFullPolicy.DROP_OLDEST;
    }

    /**
     * 启动心跳检测
     * 
     * @param handler 心跳处理器
     * @param interval 心跳间隔（毫秒）
     * @param timeout 超时时间（毫秒）
     */
    public void startHeartbeat(WebSocketHeartbeatHandler handler, long interval, long timeout) {
        if (handler == null) {
            return;
        }
        
        // 停止旧任务后再应用新配置，避免旧任务用新配置误判
        stopHeartbeat();
        
        this.heartbeatHandler = handler;
        this.heartbeatInterval = interval > 0 ? interval : 30000;
        this.heartbeatTimeout = timeout > 0 ? timeout : 10000;
        resetHeartbeatRound();
        
        // 心跳发送 tick：只负责提交，生成/发送在独立线程池执行
        heartbeatSendTask = SHARED_HEARTBEAT_EXECUTOR.scheduleAtFixedRate(wrapContext(() -> {
            try {
                scheduleHeartbeatSend();
            } catch (Exception e) {
                log.error("调度心跳发送异常", e);
            }
        }), heartbeatInterval, heartbeatInterval, TimeUnit.MILLISECONDS);
        
        // 超时检测频率跟随配置，允许配置小于 1 秒的超时时间
        long checkInterval = Math.min(Math.min(heartbeatInterval / 2, heartbeatTimeout / 4), 1000);
        checkInterval = Math.max(checkInterval, 1);
        
        heartbeatTimeoutTask = SHARED_HEARTBEAT_EXECUTOR.scheduleAtFixedRate(wrapContext(() -> {
            try {
                checkHeartbeatTimeout();
            } catch (Exception e) {
                log.error("心跳超时检测异常", e);
            }
        }), checkInterval, checkInterval, TimeUnit.MILLISECONDS);
        
        log.debug("心跳检测已启动，间隔: {}ms, 超时: {}ms, 检测频率: {}ms",
                heartbeatInterval, heartbeatTimeout, checkInterval);
    }
    
    /**
     * 停止心跳检测
     */
    public void stopHeartbeat() {
        if (heartbeatSendTask != null) {
            heartbeatSendTask.cancel(false);
            heartbeatSendTask = null;
        }
        if (heartbeatTimeoutTask != null) {
            heartbeatTimeoutTask.cancel(false);
            heartbeatTimeoutTask = null;
        }
        resetHeartbeatRound();
        // 注意：不再关闭共享执行器，因为它是静态共享的
    }
    
    /**
     * 重置当前心跳轮次（重连或停止检测时调用）
     */
    private void resetHeartbeatRound() {
        heartbeatEpoch.incrementAndGet();
        heartbeatRoundDeadlineNanos.set(0L);
    }
    
    /**
     * 获取共享的线程池（用于重连任务）
     * 
     * @return 共享的线程池
     */
    public static ExecutorService getSharedExecutor() {
        return SHARED_EXECUTOR;
    }
    
    /**
     * 获取共享的心跳执行器（用于定时任务）
     * 
     * @return 共享的心跳执行器
     */
    public static ScheduledExecutorService getSharedHeartbeatExecutor() {
        return SHARED_HEARTBEAT_EXECUTOR;
    }
    
    /**
     * 调度一次心跳发送。
     *
     * <p>有未决轮次或已有生成/发送任务在途时跳过本次 tick，保证同一连接最多一轮待回复。</p>
     */
    private void scheduleHeartbeatSend() {
        if (!isOpen() || webSocket == null || heartbeatHandler == null) {
            return;
        }
        if (heartbeatRoundDeadlineNanos.get() != 0L) {
            log.debug("存在未决心跳轮次，跳过本次发送 tick");
            return;
        }
        if (!heartbeatSendInProgress.compareAndSet(false, true)) {
            log.debug("上一次心跳生成/发送尚未结束，跳过本次发送 tick");
            return;
        }
        
        try {
            HEARTBEAT_SENDER_EXECUTOR.execute(wrapContext(() -> {
                try {
                    sendHeartbeat();
                } catch (Exception e) {
                    log.error("发送心跳异常", e);
                } finally {
                    heartbeatSendInProgress.set(false);
                }
            }));
        } catch (RuntimeException e) {
            heartbeatSendInProgress.set(false);
            log.error("提交心跳发送任务失败", e);
            throw e;
        }
    }
    
    /**
     * 发送心跳消息。
     *
     * <p>只有底层接受发送后才启动本轮回复计时；无消息、生成异常或发送被拒绝时
     * 不启动计时，并通过 error 日志暴露失败。</p>
     */
    private void sendHeartbeat() {
        okhttp3.WebSocket ws = this.webSocket;
        WebSocketHeartbeatHandler handler = this.heartbeatHandler;
        long timeout = this.heartbeatTimeout;
        long epoch = this.heartbeatEpoch.get();
        if (!isOpen() || ws == null || handler == null) {
            return;
        }
        
        Object payload;
        boolean textPayload;
        try {
            // 优先使用文本格式
            String text = handler.generateHeartbeat();
            if (text != null) {
                payload = text;
                textPayload = true;
            } else {
                // 使用二进制格式
                byte[] bytes = handler.generateHeartbeatBytes();
                if (bytes == null) {
                    log.error("心跳处理器未生成任何心跳消息（文本和二进制都返回null），本轮不启动回复计时");
                    return;
                }
                payload = okio.ByteString.of(bytes);
                textPayload = false;
            }
        } catch (Exception e) {
            log.error("生成心跳消息异常，本轮不启动回复计时", e);
            return;
        }
        
        // 生成期间可能发生重连或关闭，旧连接不发送
        if (ws != this.webSocket || !isOpen() || handler != this.heartbeatHandler
                || epoch != this.heartbeatEpoch.get()) {
            log.debug("心跳生成完成时连接或检测轮次已变化，丢弃本次心跳");
            return;
        }
        
        boolean accepted;
        try {
            accepted = textPayload ? ws.send((String) payload) : ws.send((okio.ByteString) payload);
        } catch (Exception e) {
            log.error("发送心跳消息异常，本轮不启动回复计时", e);
            return;
        }
        if (!accepted) {
            log.error("心跳消息被底层拒绝发送（连接可能已关闭），本轮不启动回复计时");
            return;
        }
        
        if (ws != this.webSocket || !isOpen() || epoch != this.heartbeatEpoch.get()) {
            log.debug("心跳发送成功后连接或检测轮次已变化，本轮不启动回复计时");
            return;
        }
        
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        if (heartbeatRoundDeadlineNanos.compareAndSet(0L, deadline)) {
            log.debug("心跳消息已发送（{}），本轮回复超时: {}ms", textPayload ? "文本" : "二进制", timeout);
        }
    }
    
    /** 心跳超时检测锁（防止关闭/重连处理与其他状态变更并发） */
    private final Object heartbeatTimeoutLock = new Object();
    
    /**
     * 检查心跳超时。
     *
     * <p>只对已接受发送的当前轮次计时；deadline 到达后通过 CAS 保证只处理一次。</p>
     */
    private void checkHeartbeatTimeout() {
        long deadline = heartbeatRoundDeadlineNanos.get();
        if (deadline == 0L) {
            return;
        }
        long now = System.nanoTime();
        if (now - deadline < 0) {
            return;
        }
        if (!heartbeatRoundDeadlineNanos.compareAndSet(deadline, 0L)) {
            return;
        }
        if (!isOpen() || heartbeatHandler == null) {
            return;
        }
        
        synchronized (heartbeatTimeoutLock) {
            if (!isOpen()) {
                return;
            }
            WebSocketConnectionState currentState = this.connectionState;
            if (currentState != WebSocketConnectionState.CONNECTED) {
                return;
            }
            // 原子性地更新状态为 CLOSING（表示正在关闭）
            setConnectionState(WebSocketConnectionState.CLOSING);
        }
        
        long timeout = this.heartbeatTimeout;
        log.warn("心跳超时，已超过 {}ms 未收到回复", timeout);
        
        // 检查心跳超时导致的重连次数，防止死循环
        int heartbeatReconnectCount = heartbeatTimeoutReconnectCount.incrementAndGet();
        if (heartbeatReconnectCount > MAX_HEARTBEAT_TIMEOUT_RECONNECT) {
            log.error("心跳超时导致的重连次数已达到上限（{}次），停止重连，避免死循环。"
                    + "可能是服务器不支持心跳或心跳配置不正确。", MAX_HEARTBEAT_TIMEOUT_RECONNECT);
            // 直接关闭连接，不再重连
            setConnectionState(WebSocketConnectionState.CLOSED);
            okhttp3.WebSocket ws = this.webSocket;
            if (ws != null) {
                try {
                    ws.close(1000, "心跳超时次数过多，停止重连");
                } catch (Exception e) {
                    log.debug("关闭连接时发生异常", e);
                }
            }
            stopHeartbeat();
            return;
        }
        
        // 心跳超时后，先关闭当前连接，然后触发重连（如果有重连触发器）
        // 注意：状态已经在上面设置为 CLOSING
        okhttp3.WebSocket ws = this.webSocket;
        if (ws != null) {
            if (this.connectionState == WebSocketConnectionState.CLOSING) {
                try {
                    ws.close(1000, "心跳超时");
                } catch (Exception e) {
                    log.debug("关闭连接时发生异常", e);
                }
            } else {
                log.debug("连接状态已改变，跳过关闭操作: {}", this.connectionState);
            }
        }
        
        // 停止心跳检测
        stopHeartbeat();
        
        // 触发重连（使用统一入口）
        if (triggerReconnect("心跳超时（心跳超时重连次数: " + heartbeatReconnectCount + "/" + MAX_HEARTBEAT_TIMEOUT_RECONNECT + "）")) {
            log.info("心跳超时，已触发重连（心跳超时重连次数: {}/{}）", 
                    heartbeatReconnectCount, MAX_HEARTBEAT_TIMEOUT_RECONNECT);
        } else {
            log.warn("心跳超时，但无法触发重连（可能正在重连或未配置重连机制）");
        }
    }
    
    /**
     * 更新心跳回复时间（由策略类调用）
     * 
     * @param handler 心跳处理器
     */
    public void updateHeartbeatResponseTime(WebSocketHeartbeatHandler handler) {
        updateHeartbeatResponseTime(null, handler);
    }
    
    /**
     * 更新心跳回复时间（由策略类调用）。
     *
     * <p>只有当前连接上的待回复轮次才会被清除；旧连接或没有未决轮次的心跳消息
     * 不产生轮次关联。</p>
     *
     * @param webSocket 收到消息的 WebSocket 实例，null 表示不校验来源
     * @param handler 心跳处理器
     */
    public void updateHeartbeatResponseTime(okhttp3.WebSocket webSocket, WebSocketHeartbeatHandler handler) {
        if (handler == null || handler != this.heartbeatHandler) {
            return;
        }
        if (webSocket != null && webSocket != this.webSocket) {
            log.debug("忽略旧连接的心跳回复");
            return;
        }
        
        long deadline = heartbeatRoundDeadlineNanos.get();
        if (deadline == 0L) {
            log.debug("收到未与待回复轮次关联的心跳回复，忽略");
            return;
        }
        if (heartbeatRoundDeadlineNanos.compareAndSet(deadline, 0L)) {
            log.debug("收到当前连接的心跳回复，清除本轮超时计时");
            
            // 收到心跳回复后，重置心跳超时重连计数（说明心跳机制正常工作）
            // 这样可以避免因为临时网络问题导致的心跳超时累积
            if (heartbeatTimeoutReconnectCount.get() > 0) {
                log.debug("收到心跳回复，重置心跳超时重连计数");
                resetHeartbeatTimeoutReconnectCount();
            }
        }
    }
    
    /**
     * 关闭连接并释放所有资源（无参数版本，使用默认值）
     * 
     * <p>此方法会调用 {@link #close(int, String)} 方法，使用默认的关闭状态码 1000 和原因 "正常关闭"。</p>
     * 
     * <p>实现了 {@link AutoCloseable} 接口，支持 try-with-resources 语法自动释放资源。</p>
     * 
     * @see #close(int, String)
     */
    @Override
    public void close() {
        close(1000, "正常关闭");
    }
    
    /**
     * 关闭连接并释放所有资源
     * 
     * <p>用户手动调用此方法关闭连接后，会完全阻止后续的所有操作（包括自动重连）。
     * 这是设计上的特性：用户主动关闭表示不再需要连接，不应该自动重连。</p>
     * 
     * <p>此方法会：
     * <ul>
     *   <li>清空重连触发器，阻止自动重连</li>
     *   <li>停止所有正在进行的重连任务</li>
     *   <li>停止心跳检测</li>
     *   <li>清空消息队列</li>
     *   <li>关闭 WebSocket 连接</li>
     *   <li>重置所有状态</li>
     *   <li>清空所有引用</li>
     * </ul>
     * </p>
     * 
     * <p>调用此方法后，控制器将不再可用。应该确保不再使用此控制器。</p>
     * 
     * <p>注意：此方法使用 CAS 操作确保只执行一次，多次调用是安全的。</p>
     * 
     * @param code 关闭状态码
     * @param reason 关闭原因
     */
    public void close(int code, String reason) {
        // 使用 CAS 确保只执行一次
        if (!destroyed.compareAndSet(false, true)) {
            log.debug("控制器已经关闭，跳过重复关闭");
            return;
        }
        
        log.info("关闭 WebSocket 连接并释放所有资源: code={}, reason={}", code, reason);
        
        // 阻止重连触发器继续工作（必须在关闭连接前设置）
        reconnectTrigger = null;
        asyncContextSnapshot = null;
        
        // 停止所有正在进行的重连（设置重连状态为 false，防止新的重连）
        setReconnecting(false);
        
        // 停止心跳检测（必须在关闭连接前停止）
        stopHeartbeat();
        
        // 关闭连接（无论当前状态如何，都尝试关闭）
        okhttp3.WebSocket ws = this.webSocket;
        if (ws != null) {
            try {
                ws.close(code, reason);
            } catch (Exception e) {
                log.debug("关闭连接时发生异常", e);
            }
        }
        
        // 更新连接状态为已关闭
        setConnectionState(WebSocketConnectionState.CLOSED);
        
        // 清空消息队列
        int clearedCount;
        synchronized (queueLock) {
            clearedCount = queueSize.getAndSet(0);
            messageQueue.clear();
        }
        if (clearedCount > 0) {
            log.info("连接关闭，清空消息队列，丢弃 {} 条消息", clearedCount);
        }
        
        // 重置状态
        resetReconnectAttempt();
        resetHeartbeatTimeoutReconnectCount();
        
        // 清空引用
        webSocket = null;
        heartbeatHandler = null;
        selectedSubprotocol = null;
        
        log.info("WebSocket 连接已关闭，所有资源已释放");
    }
    
    /**
     * 检查控制器是否已关闭
     * 
     * @return 如果已关闭返回 true，否则返回 false
     */
    public boolean isDestroyed() {
        return destroyed.get();
    }
    
    /**
     * 检查连接是否已打开
     * 
     * <p>基于 connectionState 计算，确保状态一致性。</p>
     * 
     * @return 如果连接已打开返回 true，否则返回 false
     */
    public boolean isOpen() {
        WebSocketConnectionState state = this.connectionState;
        return state == WebSocketConnectionState.CONNECTED;
    }
    
    /**
     * 获取待发送消息数量
     * 
     * @return 待发送消息数量
     */
    public int getPendingMessageCount() {
        // 使用原子计数器，避免 O(n) 的 size() 操作
        return queueSize.get();
    }

    /**
     * 清空消息队列
     * 
     * <p>用于在连接关闭时，如果不需要重连，清空未发送的消息。</p>
     * 
     * @return 清空的消息数量
     */
    public int clearMessageQueue() {
        int clearedCount;
        synchronized (queueLock) {
            clearedCount = queueSize.getAndSet(0);
            messageQueue.clear();
        }
        if (clearedCount > 0) {
            log.debug("清空消息队列，丢弃 {} 条消息", clearedCount);
        }
        return clearedCount;
    }
    
    /**
     * 等待WebSocket连接结束（无限等待）
     * 
     * <p>此方法会阻塞当前线程，直到WebSocket连接结束（状态变为CLOSED或FAILED）。
     * 如果连接已经结束，此方法会立即返回。</p>
     * 
     * <p>使用场景：</p>
     * <ul>
     *   <li>需要同步等待WebSocket连接处理完成</li>
     *   <li>在测试中等待连接结束</li>
     *   <li>需要确保所有消息处理完成后再继续执行</li>
     * </ul>
     * 
     * <p>示例：</p>
     * <pre>{@code
     * WebSocketController controller = Null.ofHttp("ws://example.com/ws")
     *         .toWebSocket(listener);
     * 
     * // 执行其他操作...
     * 
     * // 等待连接结束
     * controller.await();
     * 
     * // 连接已结束，可以安全地继续执行
     * }</pre>
     * 
     * @throws InterruptedException 如果等待过程中线程被中断
     */
    public void await() throws InterruptedException {
        completionLatch.await();
    }
    
    /**
     * 等待WebSocket连接结束（带超时）
     * 
     * <p>此方法会阻塞当前线程，直到WebSocket连接结束（状态变为CLOSED或FAILED）或超时。
     * 如果连接已经结束，此方法会立即返回。</p>
     * 
     * <p>使用场景：</p>
     * <ul>
     *   <li>需要同步等待WebSocket连接处理完成，但不想无限等待</li>
     *   <li>在测试中设置超时时间</li>
     *   <li>需要在一定时间内等待连接结束</li>
     * </ul>
     * 
     * <p>示例：</p>
     * <pre>{@code
     * WebSocketController controller = Null.ofHttp("ws://example.com/ws")
     *         .toWebSocket(listener);
     * 
     * // 执行其他操作...
     * 
     * // 等待连接结束，最多等待30秒
     * boolean completed = controller.await(30, TimeUnit.SECONDS);
     * if (completed) {
     *     System.out.println("连接已结束");
     * } else {
     *     System.out.println("等待超时");
     * }
     * }</pre>
     * 
     * @param timeout 超时时间
     * @param unit 时间单位
     * @return 如果连接在超时前结束返回 true，如果超时返回 false
     * @throws InterruptedException 如果等待过程中线程被中断
     */
    public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return completionLatch.await(timeout, unit);
    }
    
    /**
     * 检查连接是否已结束
     * 
     * <p>连接结束是指状态变为CLOSED或FAILED。</p>
     * 
     * @return 如果连接已结束返回 true，否则返回 false
     */
    public boolean isCompleted() {
        WebSocketConnectionState state = this.connectionState;
        return state == WebSocketConnectionState.CLOSED || state == WebSocketConnectionState.FAILED;
    }

}
