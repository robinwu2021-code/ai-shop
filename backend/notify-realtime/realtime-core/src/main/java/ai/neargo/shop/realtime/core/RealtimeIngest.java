package ai.neargo.shop.realtime.core;

import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNoticeRules;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RejectReason;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 统一接收（TDD-实时通知模块SSE §2.2）：校验 → 去重（10 分钟内同 {@code noticeId}）→ 交给 {@link RealtimeHub} 路由。
 * 不信任 MQ 上的任何东西：发送工具校过的这里再校一遍。
 */
@Component
public class RealtimeIngest {

    private static final Logger log = LoggerFactory.getLogger(RealtimeIngest.class);
    private static final long DEDUP_MILLIS = 10 * 60 * 1000L;
    private static final int DEDUP_SIZE = 20_000;

    /** 接收结果 */
    public record Result(String result, RejectReason reason) {
        static final Result ACCEPTED = new Result("ACCEPTED", null);
        static final Result DUPLICATE = new Result("DUPLICATE", null);
        static final Result DISABLED = new Result("DISABLED", null);
    }

    private final RealtimeNoticeRules rules = new RealtimeNoticeRules(RealtimeRegistry.standard());
    private final RealtimeHub hub;
    private final RealtimeProperties properties;
    private final Clock clock;
    private final Map<String, Long> seen = new LinkedHashMap<>(256, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > DEDUP_SIZE;
        }
    };

    @Autowired
    public RealtimeIngest(RealtimeHub hub, RealtimeProperties properties) {
        this(hub, properties, Clock.systemUTC());
    }

    RealtimeIngest(RealtimeHub hub, RealtimeProperties properties, Clock clock) {
        this.hub = hub;
        this.properties = properties;
        this.clock = clock;
    }

    public Result receive(RealtimeNotice raw) {
        if (!properties.isEnabled()) return Result.DISABLED;
        RealtimeNotice n = rules.normalize(raw);
        var rejected = rules.check(n, clock.instant());
        if (rejected.isPresent()) {
            log.warn("realtime notice rejected biz={} noticeId={} reason={}", n.bizCode(), n.noticeId(),
                    rejected.get());
            return new Result("REJECTED", rejected.get());
        }
        long now = clock.millis();
        synchronized (seen) {
            Long at = seen.get(n.noticeId());
            if (at != null && now - at < DEDUP_MILLIS) return Result.DUPLICATE;
            seen.put(n.noticeId(), now);
        }
        hub.deliver(n);
        return Result.ACCEPTED;
    }
}
