package ai.neargo.shop.realtime;

import java.util.Set;

/**
 * 一条连接的身份（建连时核实，之后定期重核）：授权 SPI 按它判断能不能收某个业务。
 *
 * @param deviceNo   设备端的设备号；{@code MERCHANT_APP} 为空
 * @param stationNos 设备订阅的工位（由 {@link RealtimeDeviceVerifier} 给）
 */
public record RealtimeSubscriber(String clientCode, String entityNo, String storeNo, String userNo,
                                 String deviceNo, Set<String> stationNos) {
    public RealtimeSubscriber {
        stationNos = stationNos == null ? Set.of() : Set.copyOf(stationNos);
    }
}
