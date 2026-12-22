package ai.neargo.shop.realtime;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import tools.jackson.databind.json.JsonMapper;

/**
 * 发送与接收共用的一套校验（TDD-实时通知模块SSE §2.3.5）：发送工具先校一遍（不合格的根本不进 MQ），
 * 接收端再校一遍（不信任 MQ 上的任何东西）。
 */
public final class RealtimeNoticeRules {

    public static final int MAX_TTL_SECONDS = 3600;
    public static final int MAX_PAYLOAD_BYTES = 4096;
    private static final Pattern NOTICE_ID = Pattern.compile("[A-Za-z0-9:_-]{1,64}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RealtimeRegistry registry;

    public RealtimeNoticeRules(RealtimeRegistry registry) {
        this.registry = registry;
    }

    /** 补默认值：目标取登记表的默认目标，有效期取登记表默认、封顶 3600 秒 */
    public RealtimeNotice normalize(RealtimeNotice n) {
        var spec = registry.biz(n.bizCode()).orElse(null);
        if (spec == null) return n;
        RealtimeNotice out = n;
        if (out.target() == null && spec.defaultTarget() != null)
            out = out.withTarget(new RealtimeTarget(spec.defaultTarget(), List.of(), List.of()));
        int ttl = out.ttlSeconds() == null ? spec.ttlSeconds() : out.ttlSeconds();
        return out.withTtl(Math.min(Math.max(ttl, 1), MAX_TTL_SECONDS));
    }

    /** 合格返回空；不合格返回拒收原因。{@code now} 用于判过期 */
    public Optional<RejectReason> check(RealtimeNotice n, Instant now) {
        if (n.v() != RealtimeNotice.VERSION) return Optional.of(RejectReason.VERSION);
        if (n.noticeId() == null || !NOTICE_ID.matcher(n.noticeId()).matches()
                || blankOrLong(n.entityNo()) || blankOrLong(n.storeNo()) || n.occurredAt() == null
                || n.source() == null || n.source().isBlank())
            return Optional.of(RejectReason.FIELDS);
        if (n.level() != null && !RealtimeNotice.LEVEL_NORMAL.equals(n.level())
                && !RealtimeNotice.LEVEL_RING.equals(n.level()))
            return Optional.of(RejectReason.FIELDS);
        var spec = registry.biz(n.bizCode()).orElse(null);
        if (spec == null) return Optional.of(RejectReason.UNKNOWN_BIZ);
        if (!spec.anySource() && !spec.source().equals(n.source())) return Optional.of(RejectReason.SOURCE_MISMATCH);
        RealtimeTarget t = n.target();
        if (t == null || !spec.targets().contains(t.kind())) return Optional.of(RejectReason.TARGET_NOT_ALLOWED);
        int limit = registry.targetLimit(t.kind());
        if (limit == 0 ? !t.values().isEmpty()
                : t.values().isEmpty() || t.values().size() > limit
                        || t.values().stream().anyMatch(RealtimeNoticeRules::blankOrLong64))
            return Optional.of(RejectReason.TARGET_VALUES);
        if (!spec.clients().containsAll(t.clientCodes())) return Optional.of(RejectReason.CLIENT_NOT_ALLOWED);
        var payloadCheck = checkPayload(spec, n.payload());
        if (payloadCheck.isPresent()) return payloadCheck;
        int ttl = n.ttlSeconds() == null ? spec.ttlSeconds() : n.ttlSeconds();
        if (n.occurredAt().plusSeconds(Math.min(ttl, MAX_TTL_SECONDS)).isBefore(now))
            return Optional.of(RejectReason.EXPIRED);
        return Optional.empty();
    }

    private static Optional<RejectReason> checkPayload(RealtimeRegistry.BizSpec spec, Map<String, Object> payload) {
        if (spec.deliveryClass() != DeliveryClass.MESSAGE)
            return payload == null ? Optional.empty() : Optional.of(RejectReason.PAYLOAD_SHAPE);
        if (payload == null) return Optional.of(RejectReason.PAYLOAD_SHAPE);
        var fields = spec.payload();
        for (String key : payload.keySet())
            if (fields.stream().noneMatch(f -> f.name().equals(key))) return Optional.of(RejectReason.PAYLOAD_SHAPE);
        for (var f : fields) {
            Object value = payload.get(f.name());
            if (value == null) {
                if (f.required()) return Optional.of(RejectReason.PAYLOAD_SHAPE);
                continue;
            }
            if (f.list()) {
                if (!(value instanceof List<?> list) || list.size() > f.max()
                        || list.stream().anyMatch(i -> !(i instanceof String)))
                    return Optional.of(RejectReason.PAYLOAD_SHAPE);
            } else if (!(value instanceof String s) || s.isBlank() && f.required() || s.length() > f.max()) {
                return Optional.of(RejectReason.PAYLOAD_SHAPE);
            }
        }
        if (JSON.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES)
            return Optional.of(RejectReason.PAYLOAD_TOO_LARGE);
        return Optional.empty();
    }

    private static boolean blankOrLong(String s) {
        return s == null || s.isBlank() || s.length() > 32;
    }

    private static boolean blankOrLong64(String s) {
        return s == null || s.isBlank() || s.length() > 64;
    }
}
