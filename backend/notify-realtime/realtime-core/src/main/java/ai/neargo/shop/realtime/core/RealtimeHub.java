package ai.neargo.shop.realtime.core;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.observability.MdcTasks;
import ai.neargo.shop.realtime.DeliveryClass;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTargets;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;
import ai.neargo.shop.realtime.core.inbox.RtInbox;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 本实例上的全部连接（TDD-实时通知模块SSE §2.7–2.8）：建连、把一条通知投给本地匹配的连接、
 * 每实例一个 ticker 做心跳 / 写超时 / 重核 / 兜底 / 收件箱重推与过期。
 *
 * <p>连接只在本实例内存里，不需要粘性会话；每个实例都订了同一条广播，各投各的。
 */
@Component
public class RealtimeHub implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RealtimeHub.class);

    private final RealtimeRegistry registry = RealtimeRegistry.standard();
    private final RealtimeProperties properties;
    private final RealtimeAccess access;
    private final RealtimeInbox inbox;
    private final Supplier<SseEmitter> emitters;
    private final Set<RealtimeConnection> connections = ConcurrentHashMap.newKeySet();
    private final Set<String> expanded = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService ticker =
            Executors.newSingleThreadScheduledExecutor(new CustomizableThreadFactory("realtime-sse-"));
    private long lastFallback = System.nanoTime();

    @Autowired
    public RealtimeHub(RealtimeProperties properties, RealtimeAccess access, RealtimeInbox inbox) {
        this(properties, access, inbox, () -> new SseEmitter(0L));
    }

    RealtimeHub(RealtimeProperties properties, RealtimeAccess access, RealtimeInbox inbox,
                Supplier<SseEmitter> emitters) {
        this.properties = properties;
        this.access = access;
        this.inbox = inbox;
        this.emitters = emitters;
        long beat = Math.max(1, properties.getHeartbeatSeconds());
        ticker.scheduleWithFixedDelay(this::tick, beat, beat, TimeUnit.SECONDS);
    }

    /** 建连：推 {@code ready}、每个 REFRESH 业务一帧全量、每个 TASK 业务一帧提醒，再补收件箱 */
    public SseEmitter open(RealtimeSubscriber s, LoginUser user, String bearer, Set<String> bizCodes) {
        return open(s, bizCodes, x -> access.revalidate(user, bearer, x));
    }

    /**
     * 建连（通用）：{@code recheck} 在兜底时重核身份，给空即推 {@code access_revoked} 后断开；
     * 给出的新身份（如顾客认领范围变了）从此生效。
     */
    public SseEmitter open(RealtimeSubscriber s, Set<String> bizCodes,
                           Function<RealtimeSubscriber, Optional<RealtimeSubscriber>> recheck) {
        if (connections.size() >= properties.getMaxConnections())
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        evictOverflow(s);
        SseEmitter emitter = emitters.get();
        var c = new RealtimeConnection(s, recheck, bizCodes, emitter, properties, System.nanoTime(),
                connections::remove);
        Map<String, Object> ready = new LinkedHashMap<>();
        ready.put("v", 1);
        ready.put("serverNow", Instant.now().toString());
        ready.put("storeNo", s.storeNo());
        ready.put("clientCode", s.clientCode());
        if (s.deviceNo() != null) ready.put("deviceNo", s.deviceNo());
        ready.put("bizCodes", List.copyOf(bizCodes));
        ready.put("heartbeatSeconds", properties.getHeartbeatSeconds());
        c.enqueue(RealtimeFrame.of("ready", ready));
        catchUp(c);
        connections.add(c);
        c.start();
        if (hasMessages(c)) ticker.execute(MdcTasks.wrap(() -> pump(s.entityNo(), s.storeNo())));
        return emitter;
    }

    /** MQ 收到一条（已校验、已去重）：REFRESH / TASK 直接入匹配连接的队列；MESSAGE 落收件箱后按店推 */
    public void deliver(RealtimeNotice n) {
        var spec = registry.biz(n.bizCode()).orElseThrow();
        switch (spec.deliveryClass()) {
            case REFRESH -> {
                forMatching(n, RealtimeRouter.refresh(n));
                rescope(n);
            }
            case TASK -> forMatching(n, RealtimeRouter.task(n.bizCode()));
            case MESSAGE -> {
                inbox.store(n);
                pump(n.entityNo(), n.storeNo());
            }
            case FEED -> log.warn("realtime FEED is not routed here biz={}", n.bizCode());
        }
    }

    private void forMatching(RealtimeNotice n, RealtimeFrame frame) {
        for (var c : connections)
            if (c.open() && RealtimeRouter.matches(n, c.subscriber, c.bizCodes)) c.enqueue(frame);
    }

    /**
     * 顾客端认领范围跟着变：同一条信号里带了还没认领的对象（如入桌时挂上的预点单），马上重核一次，
     * 否则要等下一轮兜底，刚入桌那段时间会漏掉只按单号发的刷新。
     */
    private void rescope(RealtimeNotice n) {
        for (var c : connections) {
            var refs = c.subscriber.refs();
            if (c.open() && !refs.isEmpty() && RealtimeRouter.matches(n, c.subscriber, c.bizCodes)
                    && !refs.containsAll(n.target().values())) ticker.execute(MdcTasks.wrap(() -> recheck(c)));
        }
    }

    /** 重核身份并换上新的认领范围与授权；不过即推 {@code access_revoked} 后断开 */
    private boolean recheck(RealtimeConnection c) {
        if (!c.open()) return false;
        Optional<RealtimeSubscriber> now;
        try {
            now = c.recheck.apply(c.subscriber);
        } catch (RuntimeException e) {
            now = Optional.empty();
        }
        if (now.isEmpty()) {
            c.finish("access_revoked");
            return false;
        }
        c.subscriber = now.get();
        c.bizCodes = access.grant(c.subscriber, c.bizCodes);
        return true;
    }

    /** 收件箱：本店可推的行，抢到租约就推给本实例上匹配的连接 */
    void pump(String entity, String store) {
        List<RealtimeConnection> local = new ArrayList<>();
        for (var c : connections)
            if (c.open() && c.subscriber.entityNo().equals(entity) && c.subscriber.storeNo().equals(store)
                    && hasMessages(c)) local.add(c);
        if (local.isEmpty()) return;
        List<RtInbox> rows = inbox.open(entity, store);
        boolean grew = false;
        for (var row : rows) {
            if (!RealtimeTargets.STORE.equals(row.getTargetKind())) continue;
            for (var c : local) {
                if (!RealtimeRouter.matches(row, c.subscriber, c.bizCodes)) continue;
                String receiver = RealtimeRouter.receiver(c.subscriber);
                if (expanded.add(row.getId() + "|" + receiver)) {
                    inbox.expand(row, receiver);
                    grew = true;
                }
            }
        }
        if (expanded.size() > 50_000) expanded.clear();
        if (grew) rows = inbox.open(entity, store);
        for (var row : rows) {
            if (RealtimeTargets.STORE.equals(row.getTargetKind())) continue;
            List<RealtimeConnection> to = new ArrayList<>();
            for (var c : local) if (RealtimeRouter.matches(row, c.subscriber, c.bizCodes)) to.add(c);
            if (to.isEmpty()) continue;
            // 任一台：全店的，或订了这个工位的
            if (RealtimeTargets.STORE_ANY.equals(row.getTargetKind())
                    || RealtimeTargets.STATION.equals(row.getTargetKind()))
                to = List.of(to.get(ThreadLocalRandom.current().nextInt(to.size())));
            if (!inbox.claim(row, RealtimeRouter.receiver(to.get(0).subscriber), properties.getMessageLeaseSeconds()))
                continue;
            var frame = RealtimeRouter.message(row);
            to.forEach(c -> c.enqueue(frame));
        }
    }

    void tick() {
        if (!properties.isEnabled()) return;
        try {
            for (var c : connections) if (c.withinWriteDeadline()) c.enqueue(RealtimeFrame.HEARTBEAT);
            if (System.nanoTime() - lastFallback < TimeUnit.SECONDS.toNanos(properties.getFallbackSeconds())) return;
            lastFallback = System.nanoTime();
            fallback();
        } catch (RuntimeException e) {
            log.warn("realtime SSE tick failed: {}", e.getClass().getSimpleName());
        }
    }

    /** 兜底：重核身份 → 补 REFRESH 全量与 TASK 提醒 → 收件箱重推 → 过期作废 */
    void fallback() {
        Map<List<String>, Boolean> stores = new HashMap<>();
        for (var c : connections) {
            if (!recheck(c)) continue;
            catchUp(c);
            if (hasMessages(c)) stores.put(List.of(c.subscriber.entityNo(), c.subscriber.storeNo()), true);
        }
        for (var key : stores.keySet()) pump(key.get(0), key.get(1));
        inbox.expire();
    }

    private void catchUp(RealtimeConnection c) {
        for (String biz : c.bizCodes) {
            var spec = registry.biz(biz).orElseThrow();
            if (spec.deliveryClass() == DeliveryClass.REFRESH) c.enqueue(RealtimeRouter.refreshAll(biz));
            else if (spec.deliveryClass() == DeliveryClass.TASK) c.enqueue(RealtimeRouter.task(biz));
        }
    }

    private boolean hasMessages(RealtimeConnection c) {
        return c.bizCodes.stream().anyMatch(b -> registry.biz(b)
                .map(spec -> spec.deliveryClass() == DeliveryClass.MESSAGE).orElse(false));
    }

    /** 同一身份（人 + 店 + 端 + 设备）超过上限时，踢掉最早那条 */
    private void evictOverflow(RealtimeSubscriber s) {
        List<RealtimeConnection> same = new ArrayList<>();
        for (var c : connections)
            if (c.open() && c.subscriber.userNo().equals(s.userNo()) && c.subscriber.storeNo().equals(s.storeNo())
                    && c.subscriber.clientCode().equals(s.clientCode())
                    && java.util.Objects.equals(c.subscriber.deviceNo(), s.deviceNo())) same.add(c);
        same.sort(Comparator.comparingLong(c -> c.openedAt));
        for (int i = 0; i <= same.size() - properties.getMaxPerIdentity(); i++) same.get(i).finish("replaced");
    }

    int size() {
        return connections.size();
    }

    @Override
    public void destroy() {
        ticker.shutdownNow();
        for (var c : connections) c.abort(new IOException("realtime SSE service closed"));
    }
}
