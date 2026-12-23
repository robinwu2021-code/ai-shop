package ai.neargo.shop.food.realtime;

import ai.neargo.shop.realtime.RealtimeAuthorizer;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.util.Set;

/**
 * 餐饮业务代码的授权（TDD-实时通知模块SSE §2.9、§9 第二步）。端 × 业务的矩阵已由登记表收窄，这里只补餐饮自己的判断：
 *
 * <ul>
 *   <li>顾客端：只给 {@code FOOD_TABLE} 与 {@code FOOD_MENU}，且会话核对给出了认领范围（预点单 / 桌）；</li>
 *   <li>设备端：设备已由 {@link FoodRealtimeDeviceVerifier} 核过在册在用、类型对得上，矩阵里有的都给；</li>
 *   <li>商家 App：只有 {@code FOOD_TABLE} 与 {@code FOOD_MENU}，入口已认过本店与 {@code biz:receive}；信号只带单号桌号，
 *       收到后拉视图仍按原权限。</li>
 * </ul>
 */
public class FoodRealtimeAuthorizer implements RealtimeAuthorizer {

    static final Set<String> CODES = Set.of(RealtimeBiz.FOOD_KITCHEN, RealtimeBiz.FOOD_STATION, RealtimeBiz.FOOD_QUEUE,
            RealtimeBiz.FOOD_TABLE, RealtimeBiz.FOOD_MENU, RealtimeBiz.FOOD_NOTICE, RealtimeBiz.FOOD_VOICE,
            RealtimeBiz.FOOD_REMINDER, RealtimeBiz.FOOD_STATION_CALL, RealtimeBiz.FOOD_PICKUP_CALL);

    private static final Set<String> CUSTOMER_CODES = Set.of(RealtimeBiz.FOOD_TABLE, RealtimeBiz.FOOD_MENU);

    private final RealtimeRegistry registry = RealtimeRegistry.standard();

    @Override
    public Set<String> bizCodes() {
        return CODES;
    }

    @Override
    public boolean allow(RealtimeSubscriber subscriber, String bizCode) {
        if (!CODES.contains(bizCode)) return false;
        var client = registry.client(subscriber.clientCode()).orElse(null);
        if (client == null) return false;
        if (RealtimeRegistry.ENTRY_MP.equals(client.entry()))
            return CUSTOMER_CODES.contains(bizCode) && !subscriber.refs().isEmpty();
        if (client.device()) return subscriber.deviceNo() != null;
        return RealtimeRegistry.ENTRY_BIZ.equals(client.entry());
    }
}
