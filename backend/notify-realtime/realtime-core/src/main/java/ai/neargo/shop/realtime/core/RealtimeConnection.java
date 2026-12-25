package ai.neargo.shop.realtime.core;

import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 一条 SSE 连接（写法照收款播报 {@code PaymentCollectionStream.Connection}）：有界队列 + 一个虚拟线程写出。
 * 扇出线程只 {@link #enqueue}，绝不直接写网络；队满或写超时就断开，端重连后补齐。
 */
final class RealtimeConnection {

    private static final Logger log = LoggerFactory.getLogger(RealtimeConnection.class);

    /** 兜底重核可能改它（顾客会话后来挂上了预点单） */
    volatile RealtimeSubscriber subscriber;
    /** 重核：仍有效就给出（可能更新了的）身份，失效给空 */
    final Function<RealtimeSubscriber, Optional<RealtimeSubscriber>> recheck;
    final long openedAt;
    volatile Set<String> bizCodes;

    private final SseEmitter emitter;
    private final long writeTimeoutNanos;
    private final Consumer<RealtimeConnection> onClosed;
    private final ArrayBlockingQueue<RealtimeFrame> pending;
    private final Set<String> pendingKeys = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final Thread writer;
    private volatile long writingSince;

    RealtimeConnection(RealtimeSubscriber subscriber,
                       Function<RealtimeSubscriber, Optional<RealtimeSubscriber>> recheck, Set<String> bizCodes,
                       SseEmitter emitter, RealtimeProperties properties, long openedAt,
                       Consumer<RealtimeConnection> onClosed) {
        this.subscriber = subscriber;
        this.recheck = recheck;
        this.bizCodes = Set.copyOf(bizCodes);
        this.emitter = emitter;
        this.openedAt = openedAt;
        this.writeTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(properties.getWriteTimeoutMs());
        this.onClosed = onClosed;
        this.pending = new ArrayBlockingQueue<>(properties.getQueueCapacity());
        this.writer = Thread.ofVirtual().name("realtime-sse-writer").unstarted(MdcTasks.wrap(this::write));
        emitter.onCompletion(this::stop);
        emitter.onTimeout(this::stop);
        emitter.onError(e -> stop());
    }

    void start() {
        writer.start();
    }

    boolean open() {
        return !closed.get() && !closing.get();
    }

    /** 入队；同键已在队里就吞掉。队满断开 */
    boolean enqueue(RealtimeFrame frame) {
        if (closed.get() || closing.get() && !frame.completeAfter()) return false;
        if (frame.mergeKey() != null && !pendingKeys.add(frame.mergeKey())) return true;
        if (pending.offer(frame)) return true;
        if (frame.mergeKey() != null) pendingKeys.remove(frame.mergeKey());
        abort(new IOException("realtime SSE send queue full"));
        return false;
    }

    /** 写超时检查，由 ticker 调 */
    boolean withinWriteDeadline() {
        long started = writingSince;
        if (started != 0 && System.nanoTime() - started > writeTimeoutNanos) {
            abort(new IOException("realtime SSE write deadline exceeded"));
            return false;
        }
        return !closed.get();
    }

    /** 发一帧收尾（如 {@code access_revoked}）后关流 */
    void finish(String name) {
        if (closing.compareAndSet(false, true)) {
            pending.clear();
            pendingKeys.clear();
            if (!pending.offer(RealtimeFrame.last(name))) abort(new IOException("realtime SSE closing"));
        }
    }

    private void write() {
        try {
            while (!closed.get()) {
                RealtimeFrame frame = pending.take();
                if (frame.mergeKey() != null) pendingKeys.remove(frame.mergeKey());
                if (closing.get() && !frame.completeAfter()) continue;
                writingSince = System.nanoTime();
                emitter.send(frame.name() == null
                        ? SseEmitter.event().comment("heartbeat")
                        : SseEmitter.event().name(frame.name()).data(frame.data()));
                writingSince = 0;
                if (frame.completeAfter()) {
                    emitter.complete();
                    break;
                }
            }
        } catch (IOException | IllegalStateException disconnected) {
            abort(disconnected);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            stop();
        }
    }

    boolean stop() {
        if (!closed.compareAndSet(false, true)) return false;
        pending.clear();
        pendingKeys.clear();
        writer.interrupt();
        onClosed.accept(this);
        return true;
    }

    void abort(Throwable reason) {
        if (!stop()) return;
        log.info("realtime SSE disconnected client={} store={} cause={}", subscriber.clientCode(),
                subscriber.storeNo(), reason.getClass().getSimpleName());
        // 完成时 Spring 要拿发送锁，不能在共享的 ticker / 扇出线程上做
        Thread.ofVirtual().name("realtime-sse-abort").start(MdcTasks.wrap(() -> {
            try {
                emitter.completeWithError(reason);
            } catch (IllegalStateException alreadyCompleting) {
                // 已在完成中
            }
        }));
    }
}
