package ai.neargo.shop.realtime;

import java.time.Instant;
import java.util.Map;

/**
 * 发送信息格式 v1（TDD-实时通知模块SSE §2.3.5）：MQ 载荷就是它的 JSON。
 *
 * @param v          格式版本，固定 1
 * @param noticeId   幂等键，同一事实重投得到同一个；≤ 64，{@code [A-Za-z0-9:_-]}
 * @param bizCode    业务代码 {@link RealtimeBiz}
 * @param source     发送方域代码，须与登记表里该业务的归属域一致
 * @param target     目标；{@code null} 取该业务的默认目标
 * @param payload    只有 MESSAGE 类带，其余必须为 {@code null}
 * @param ttlSeconds {@code null} 取登记表默认，上限 3600
 * @param level      {@code NORMAL} / {@code RING}
 */
public record RealtimeNotice(int v, String noticeId, String bizCode, String source, String entityNo,
                             String storeNo, RealtimeTarget target, Map<String, Object> payload,
                             Instant occurredAt, Integer ttlSeconds, String level) {

    public static final int VERSION = 1;
    public static final String LEVEL_NORMAL = "NORMAL";
    public static final String LEVEL_RING = "RING";

    /** REFRESH / TASK：只有信号，没有载荷 */
    public static RealtimeNotice signal(String noticeId, String bizCode, String source, String entityNo,
                                        String storeNo, RealtimeTarget target) {
        return new RealtimeNotice(VERSION, noticeId, bizCode, source, entityNo, storeNo, target, null,
                Instant.now(), null, null);
    }

    /** MESSAGE：带内容，端执行后确认 */
    public static RealtimeNotice message(String noticeId, String bizCode, String source, String entityNo,
                                         String storeNo, RealtimeTarget target, Map<String, Object> payload,
                                         String level) {
        return new RealtimeNotice(VERSION, noticeId, bizCode, source, entityNo, storeNo, target, payload,
                Instant.now(), null, level);
    }

    public RealtimeNotice withTarget(RealtimeTarget value) {
        return new RealtimeNotice(v, noticeId, bizCode, source, entityNo, storeNo, value, payload, occurredAt,
                ttlSeconds, level);
    }

    public RealtimeNotice withTtl(Integer value) {
        return new RealtimeNotice(v, noticeId, bizCode, source, entityNo, storeNo, target, payload, occurredAt,
                value, level);
    }
}
