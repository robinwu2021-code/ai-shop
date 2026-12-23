package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeMailbox;
import ai.neargo.shop.realtime.RealtimeMailbox.Message;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTarget;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 门店提醒投到通用收件箱（TDD-餐饮外带叫号与播报改用收件箱 §2.2），以及没换版的端经旧接口领、确认收件箱里的提醒。
 * 新推送与旧接口抢的是同一行租约，一条提醒只会到一边手里。
 */
public final class NoticeInbox {
    private static final Set<String> CODES = Set.of(RealtimeBiz.FOOD_REMINDER);
    /** 设备类型 → 端代码 */
    private static final Map<String, String> CLIENTS = Map.of("OFFLINE_POS", RealtimeClients.CASHIER_POS,
            "ORDER_SCREEN", RealtimeClients.WAITER_POS, "KDS", RealtimeClients.KDS,
            "CALL_SCREEN", RealtimeClients.CALL_SCREEN);

    private final Supplier<RealtimeMailbox> port;

    public NoticeInbox(Supplier<RealtimeMailbox> port) {
        this.port = port;
    }

    /** 本进程有收件箱而且开着；没有就走餐饮自己的待播表 */
    public boolean enabled() {
        var inbox = port.get();
        return inbox != null && inbox.enabled();
    }

    /** 给谁：种类 {@code CASHIER}、{@code WAITER}、{@code STATION}，{@code ref} 空是任一台 */
    public record Audience(String kind, String ref) { }

    /** 念不念由 {@code voice} 定，不念的只显示 */
    public record Content(String text, boolean voice, String eventType, String action) { }

    /** @return 新落了没有；重投的、已过时效的是 {@code false}。落不下就抛，由发件箱重试 */
    public boolean post(String entity, String store, String source, Audience to, Content content, Instant happened) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("text", content.text());
        if (content.voice()) payload.put("voiceText", content.text());
        payload.put("eventType", content.eventType());
        payload.put("action", content.action());
        payload.put("audience", to.kind());
        payload.put("targetRef", to.ref());
        return port.get().post(new RealtimeNotice(RealtimeNotice.VERSION,
                prefix(source) + FoodCommandFingerprint.hash(to.kind(), to.ref()).substring(0, 8),
                RealtimeBiz.FOOD_REMINDER, "FOOD", entity, store, target(to), payload, happened, null,
                RealtimeNotice.LEVEL_RING)) > 0;
    }

    /** 这个来源的提醒还没播的都不播了 */
    public void withdraw(String entity, String store, String source) {
        port.get().withdraw(entity, store, prefix(source));
    }

    /** 旧接口来领：只给提醒，叫号与工位语音不从这里出 */
    public List<NoticeVO> claim(String entity, String store, String actor, String deviceNo, String deviceType,
            Set<String> stations, int limit) {
        var reader = new RealtimeSubscriber(CLIENTS.getOrDefault(deviceType, deviceType), entity, store, actor,
                deviceNo, stations);
        return port.get().claim(reader, CODES, null, limit).stream().map(NoticeInbox::notice).toList();
    }

    /** 旧接口来确认；凭证不对、租约已过、换了结果都是冲突，和待播表一样 */
    public NoticeVO acknowledge(String entity, String store, AckReq req) {
        var inbox = port.get();
        if (inbox.find(entity, store, req.deliveryNo()).filter(m -> CODES.contains(m.bizCode())).isEmpty())
            throw BizException.of(ErrorCode.NOT_FOUND);
        if (!inbox.ack(entity, store, req.deliveryNo(), req.leaseToken(),
                "NOT_PLAYED".equals(req.result()) ? "FAILED" : req.result()))
            throw BizException.of(ErrorCode.CONFLICT);
        return notice(inbox.find(entity, store, req.deliveryNo()).orElseThrow());
    }

    /** 来源编号最长 64，加上目标就超过通知号的长度，所以取哈希 */
    private static String prefix(String source) {
        return "FN:" + FoodCommandFingerprint.hash(source).substring(0, 32) + ":";
    }

    private static RealtimeTarget target(Audience to) {
        if ("STATION".equals(to.kind())) return RealtimeTarget.stations(List.of(to.ref()));
        if (!to.ref().isEmpty()) return RealtimeTarget.devices(to.ref());
        return RealtimeTarget.storeAny("CASHIER".equals(to.kind())
                ? RealtimeClients.CASHIER_POS : RealtimeClients.WAITER_POS);
    }

    private static NoticeVO notice(Message m) {
        var p = m.payload();
        String status = switch (m.status()) {
            case "DELIVERED" -> "CLAIMED";
            case "ACKED" -> "DONE";
            default -> m.status();
        };
        return new NoticeVO(m.inboxNo(), (String) p.get("audience"), (String) p.get("targetRef"),
                (String) p.get("text"), p.get("voiceText") != null, status, m.leaseToken(),
                m.leaseUntil() == null ? null : m.leaseUntil().toString(), m.expiresAt().toString(),
                (String) p.get("eventType"));
    }
}
