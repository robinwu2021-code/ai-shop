package ai.neargo.shop.realtime;

import java.util.Set;

/**
 * 一条连接的身份（建连时核实，之后定期重核）：授权 SPI 按它判断能不能收某个业务。
 *
 * @param deviceNo   设备端的设备号；{@code MERCHANT_APP} 为空
 * @param stationNos 设备订阅的工位（由 {@link RealtimeDeviceVerifier} 给）
 * @param refs       顾客端认领的业务对象（由 {@link RealtimeSessionVerifier} 给，如 {@code CHECK:<checkNo>}）；
 *                   店员端为空，表示整店
 */
public record RealtimeSubscriber(String clientCode, String entityNo, String storeNo, String userNo,
                                 String deviceNo, Set<String> stationNos, Set<String> refs) {
    public RealtimeSubscriber {
        stationNos = stationNos == null ? Set.of() : Set.copyOf(stationNos);
        refs = refs == null ? Set.of() : Set.copyOf(refs);
    }

    /** 店员端（没有顾客认领范围） */
    public RealtimeSubscriber(String clientCode, String entityNo, String storeNo, String userNo,
                              String deviceNo, Set<String> stationNos) {
        this(clientCode, entityNo, storeNo, userNo, deviceNo, stationNos, Set.of());
    }
}
