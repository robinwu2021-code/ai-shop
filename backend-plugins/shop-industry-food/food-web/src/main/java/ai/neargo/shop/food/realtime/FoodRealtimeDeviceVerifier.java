package ai.neargo.shop.food.realtime;

import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.realtime.RealtimeDeviceVerifier;
import ai.neargo.shop.realtime.RealtimeRegistry;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 设备核对（TDD-实时通知模块SSE §2.9）：门店设备台账在餐饮（{@code ind_store_device}）。设备须本店在册、在用，
 * 类型与端代码登记的一致（收银机 {@code OFFLINE_POS}、点单屏 {@code ORDER_SCREEN}、厨显 {@code KDS}、叫号屏
 * {@code CALL_SCREEN}）；厨显给出它订阅的工位。嵌入与独立部署都经 {@link FoodKdsService#list} 读，不直接碰表。
 */
public class FoodRealtimeDeviceVerifier implements RealtimeDeviceVerifier {

    private static final String ACTIVE = "ACTIVE";

    private final Supplier<FoodKdsService> devices;
    private final RealtimeRegistry registry = RealtimeRegistry.standard();

    /** @param devices 本进程的设备服务（嵌入为核心实现、独立部署为远程客户端）；没有餐饮时给 {@code null}，一律不过 */
    public FoodRealtimeDeviceVerifier(Supplier<FoodKdsService> devices) {
        this.devices = devices;
    }

    @Override
    public Optional<Set<String>> verify(String entityNo, String storeNo, String deviceNo, String clientCode) {
        String type = registry.client(clientCode).map(c -> c.deviceType()).orElse(null);
        FoodKdsService service = devices.get();
        if (type == null || service == null) return Optional.empty();
        return service.list(entityNo, storeNo).stream()
                .filter(d -> deviceNo.equals(d.deviceNo()) && ACTIVE.equals(d.status()) && type.equals(d.deviceType()))
                .findFirst()
                .map(d -> Set.copyOf(d.stationNos()));
    }
}
