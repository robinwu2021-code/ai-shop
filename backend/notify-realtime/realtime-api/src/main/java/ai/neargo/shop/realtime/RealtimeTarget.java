package ai.neargo.shop.realtime;

import java.util.List;

/**
 * 一条通知的目标：目标代码 + 值 + 可选的端代码收窄（TDD-实时通知模块SSE §2.3.4）。
 *
 * @param kind 目标代码 {@link RealtimeTargets}
 * @param values 设备号 / 工位号 / 用户号 / 会话号 / 业务对象；{@code STORE}、{@code STORE_ANY} 为空
 * @param clientCodes 只收这些端；空 = 该业务允许的全部端
 */
public record RealtimeTarget(String kind, List<String> values, List<String> clientCodes) {
    public RealtimeTarget {
        values = values == null ? List.of() : List.copyOf(values);
        clientCodes = clientCodes == null ? List.of() : List.copyOf(clientCodes);
    }

    public static RealtimeTarget store(String... clientCodes) {
        return new RealtimeTarget(RealtimeTargets.STORE, List.of(), List.of(clientCodes));
    }

    public static RealtimeTarget storeAny(String... clientCodes) {
        return new RealtimeTarget(RealtimeTargets.STORE_ANY, List.of(), List.of(clientCodes));
    }

    public static RealtimeTarget devices(String... deviceNos) {
        return new RealtimeTarget(RealtimeTargets.DEVICE, List.of(deviceNos), List.of());
    }

    public static RealtimeTarget stations(List<String> stationNos) {
        return new RealtimeTarget(RealtimeTargets.STATION, stationNos, List.of());
    }

    public static RealtimeTarget users(String... userNos) {
        return new RealtimeTarget(RealtimeTargets.USER, List.of(userNos), List.of());
    }

    public static RealtimeTarget sessions(String... sessionNos) {
        return new RealtimeTarget(RealtimeTargets.SESSION, List.of(sessionNos), List.of());
    }

    public static RealtimeTarget refs(List<String> refs) {
        return new RealtimeTarget(RealtimeTargets.REF, refs, List.of());
    }
}
