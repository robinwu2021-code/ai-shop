package ai.neargo.shop.realtime.core;

import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeTargets;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;
import ai.neargo.shop.realtime.core.inbox.RtInbox;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 路由（TDD-实时通知模块SSE §2.3.3–2.3.4）：一条通知送不送某条连接、送什么帧。纯函数，不碰网络与表。
 */
final class RealtimeRouter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final RealtimeRegistry REGISTRY = RealtimeRegistry.standard();

    private RealtimeRouter() {
    }

    /** REFRESH / TASK：主体门店相同、连接订了这个业务、端代码没被收窄掉、目标对得上 */
    static boolean matches(RealtimeNotice n, RealtimeSubscriber s, Set<String> bizCodes) {
        if (!sameScope(n.entityNo(), n.storeNo(), n.bizCode(), s, bizCodes)) return false;
        var t = n.target();
        if (!t.clientCodes().isEmpty() && !t.clientCodes().contains(s.clientCode())) return false;
        return switch (t.kind()) {
            case RealtimeTargets.STORE -> true;
            // 店员端整店都收、端上按 refs 认领；顾客端只收自己认领的
            case RealtimeTargets.REF -> !customer(s) || !Collections.disjoint(s.refs(), t.values());
            case RealtimeTargets.DEVICE -> s.deviceNo() != null && t.values().contains(s.deviceNo());
            // 设备没报工位（没有设备核实者）时按全店处理：信号多推无害，漏推才有害
            case RealtimeTargets.STATION -> s.stationNos().isEmpty()
                    || !Collections.disjoint(s.stationNos(), t.values());
            case RealtimeTargets.USER -> t.values().contains(s.userNo());
            default -> false;
        };
    }

    /** 收件箱的一行能不能推给这条连接（{@code STORE} 模板与 {@code STORE_ANY} 只看范围与端） */
    static boolean matches(RtInbox row, RealtimeSubscriber s, Set<String> bizCodes) {
        if (!sameScope(row.getEntityNo(), row.getStoreNo(), row.getBizCode(), s, bizCodes)) return false;
        String clients = row.getClientCodes();
        if (clients != null && !clients.isBlank() && !Arrays.asList(clients.split(",")).contains(s.clientCode()))
            return false;
        return switch (row.getTargetKind()) {
            case RealtimeTargets.STORE, RealtimeTargets.STORE_ANY -> true;
            case RealtimeTargets.DEVICE -> row.getTargetRef().equals(s.deviceNo());
            // 消息要占租约，没订这个工位的不能收（和上面的信号不同）
            case RealtimeTargets.STATION -> s.stationNos().contains(row.getTargetRef());
            case RealtimeTargets.USER -> row.getTargetRef().equals(s.userNo());
            case RealtimeInbox.KIND_RECEIVER -> row.getTargetRef().equals(receiver(s));
            default -> false;
        };
    }

    static boolean customer(RealtimeSubscriber s) {
        return REGISTRY.client(s.clientCode()).map(c -> RealtimeRegistry.ENTRY_MP.equals(c.entry())).orElse(false);
    }

    /** 「每一台」展开时的收件人：设备端按设备，不绑设备的按人 */
    static String receiver(RealtimeSubscriber s) {
        return s.deviceNo() != null ? "D:" + s.deviceNo() : "U:" + s.userNo();
    }

    static RealtimeFrame refresh(RealtimeNotice n) {
        var t = n.target();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("v", 1);
        data.put("biz", n.bizCode());
        if (RealtimeTargets.REF.equals(t.kind())) {
            data.put("refs", t.values());
            return RealtimeFrame.of("refresh", data);
        }
        if (RealtimeTargets.STATION.equals(t.kind())) {
            data.put("stationNos", t.values());
            return RealtimeFrame.of("refresh", data);
        }
        return refreshAll(n.bizCode());
    }

    static RealtimeFrame refreshAll(String biz) {
        return RealtimeFrame.merged("refresh", Map.of("v", 1, "biz", biz, "all", true), "R|" + biz);
    }

    static RealtimeFrame task(String biz) {
        return RealtimeFrame.merged("task", Map.of("v", 1, "biz", biz), "T|" + biz);
    }

    static RealtimeFrame message(RtInbox row) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("v", 1);
        data.put("biz", row.getBizCode());
        data.put("inboxNo", row.getInboxNo());
        data.put("noticeId", row.getNoticeId());
        data.put("occurredAt", row.getOccurredAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toString());
        data.put("level", row.getLevel());
        if (row.getPayload() != null)
            data.putAll(JSON.readValue(row.getPayload(), new TypeReference<Map<String, Object>>() { }));
        return RealtimeFrame.of("message", data);
    }

    private static boolean sameScope(String entity, String store, String biz, RealtimeSubscriber s,
                                     Set<String> bizCodes) {
        return entity.equals(s.entityNo()) && store.equals(s.storeNo()) && bizCodes.contains(biz);
    }
}
