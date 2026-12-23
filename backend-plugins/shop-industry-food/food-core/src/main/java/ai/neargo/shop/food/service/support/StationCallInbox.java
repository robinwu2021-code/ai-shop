package ai.neargo.shop.food.service.support;

import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeMailbox;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTarget;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 工位语音投到通用收件箱（TDD-餐饮外带叫号与播报改用收件箱 §2.3）。指令表仍是工位操作的记录；
 * 旧的厨显经 {@code voice:claim} 领之前先到这里占住同一条，免得新旧两边各播一次。
 */
public final class StationCallInbox {
    private static final Logger LOG = LoggerFactory.getLogger(StationCallInbox.class);

    /** 旧接口能不能发这条：没有顾忌、别人正拿着、已经有结果 */
    public enum Taken { FREE, BUSY, PLAYED, NOT_PLAYED, UNKNOWN }

    private final Supplier<RealtimeMailbox> port;

    public StationCallInbox(Supplier<RealtimeMailbox> port) {
        this.port = port;
    }

    private RealtimeMailbox inbox() {
        var inbox = port.get();
        return inbox != null && inbox.enabled() ? inbox : null;
    }

    /** 指令已经提交；投不进去只记日志，旧接口照样领得到 */
    public void post(String entity, String store, String station, String commandNo, String device, String text,
            Instant at) {
        var inbox = inbox();
        if (inbox == null) return;
        try {
            inbox.post(new RealtimeNotice(RealtimeNotice.VERSION, id(commandNo), RealtimeBiz.FOOD_STATION_CALL,
                    "FOOD", entity, store, RealtimeTarget.devices(device),
                    Map.of("text", text, "voiceText", text, "action", "CALL", "targetRef", station), at, null,
                    RealtimeNotice.LEVEL_RING));
        } catch (RuntimeException unavailable) {
            LOG.warn("[餐饮] 工位语音 {} 没能投进收件箱，只能由旧接口领：{}", commandNo, unavailable.toString());
        }
    }

    public Taken take(String entity, String store, String actor, String device, String commandNo, Instant now) {
        var inbox = inbox();
        if (inbox == null) return Taken.FREE;
        var rows = inbox.ofNotice(entity, store, id(commandNo));
        if (rows.isEmpty()) return Taken.FREE;
        var row = rows.getFirst();
        if ("ACKED".equals(row.status()))
            return Set.of("PLAYED", "SHOWN").contains(row.result()) ? Taken.PLAYED : Taken.NOT_PLAYED;
        // 过期前有人领走过却没回执，说不准播了没有，不再播；从没人领过的照旧由旧接口播
        if ("EXPIRED".equals(row.status()) || !row.expiresAt().isAfter(now))
            return row.attempts() > 0 ? Taken.UNKNOWN : Taken.FREE;
        var reader = new RealtimeSubscriber(RealtimeClients.KDS, entity, store, actor, device, Set.of());
        return inbox.claim(reader, Set.of(RealtimeBiz.FOOD_STATION_CALL), id(commandNo), 1).isEmpty()
                ? Taken.BUSY : Taken.FREE;
    }

    /** 旧接口有了结果（含等不到回执）：收件箱里的这一条不再给别人 */
    public void close(String entity, String store, String commandNo, String status) {
        var inbox = inbox();
        if (inbox == null) return;
        var rows = inbox.ofNotice(entity, store, id(commandNo));
        if (rows.isEmpty()) return;
        // 租约已过、确认不上的直接撤掉
        if ("UNKNOWN".equals(status) || !inbox.ack(entity, store, rows.getFirst().inboxNo(),
                rows.getFirst().leaseToken(), "PLAYED".equals(status) ? "PLAYED" : "FAILED"))
            inbox.withdraw(entity, store, id(commandNo));
    }

    private static String id(String commandNo) {
        return "KCMD:" + commandNo;
    }
}
