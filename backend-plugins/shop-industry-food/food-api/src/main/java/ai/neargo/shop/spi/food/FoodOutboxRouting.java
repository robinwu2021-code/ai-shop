package ai.neargo.shop.spi.food;

import java.util.Map;
import java.util.Set;

/**
 * Explicit source routing; fact-only archival never stands in for a downstream notification
 * receipt.
 */
public final class FoodOutboxRouting {
    private FoodOutboxRouting() {}

    public static final String STOCK_SYNC_HANDLER = "food-stock-sync-v1";
    public static final String KITCHEN_ACCEPTED_HANDLER = "food-kitchen-accepted-v1";
    public static final String PRODUCTION_HANDLER = "food-production-consumption-v1";
    /** 入桌一侧：预点单不在桌上了（已关、作废、合并）就撤它的顾客会话。 */
    public static final String CHECK_SESSIONS_HANDLER = "food-check-closed-sessions-v1";
    /** 桌面同步（TDD-餐饮点餐事件与旁路 P3）：事件 → 受影响的桌 → 推送连接刷新；只发信号，不写库。 */
    public static final String TABLE_SYNC_HANDLER = "food-table-sync-v1";
    /** 改单一侧：厨房缺货停做 → 自动生成待批准的退菜。 */
    public static final String SHORTAGE_RETURN_HANDLER = "food-shortage-return-v1";
    private static final String KDS_HANDLER = "food-kds-business-events-v1";
    public static final Map<String, Map<String, Boolean>> DELIVERY_TARGETS =
            Map.of(
                    "DINING_ORDER_ACCEPTED",
                            Map.of(KITCHEN_ACCEPTED_HANDLER, true, KDS_HANDLER, true, TABLE_SYNC_HANDLER, true),
                    "DINING_SERVICE_EVENT",
                            Map.of(KDS_HANDLER, true, TABLE_SYNC_HANDLER, true, SHORTAGE_RETURN_HANDLER, true),
                    "DINING_CUSTODY_HANDOVER", Map.of(KDS_HANDLER, true),
                    "FOOD_CHECK_CHANGED",
                            Map.of(KDS_HANDLER, true, CHECK_SESSIONS_HANDLER, true, TABLE_SYNC_HANDLER, true),
                    "DINING_ORDER_CHANGED", Map.of(KDS_HANDLER, true, TABLE_SYNC_HANDLER, true),
                    // M10 P1 补发的三种原来只归档，P3 起由桌面同步消费
                    "DINING_SETTLEMENT_CHANGED", Map.of(TABLE_SYNC_HANDLER, true),
                    "FOOD_SESSION_CHANGED", Map.of(TABLE_SYNC_HANDLER, true),
                    "FOOD_CART_CHANGED", Map.of(TABLE_SYNC_HANDLER, true),
                    // M11 先付：同桌看到「等某人付款」
                    "DINING_ORDER_PLACED", Map.of(TABLE_SYNC_HANDLER, true));
    public static final Set<String> ARCHIVE_ONLY =
            Set.of(
                    "PLATFORM:FOOD_DISH_CHANGED", "PLATFORM:FOOD_STORE_POLICY_PUBLISHED",
                    "PLATFORM:FOOD_CONFIG_PUBLISHED", "PLATFORM:FOOD_SERVICE_CALENDAR_SAVED",
                    "PLATFORM:FOOD_MENU_CHANGED", "PLATFORM:FOOD_MENU_DISABLED",
                    // 店员提醒只在嵌入部署消费，独立部署只归档
                    "PLATFORM:FOOD_ORDER_EXCEPTION");
}
