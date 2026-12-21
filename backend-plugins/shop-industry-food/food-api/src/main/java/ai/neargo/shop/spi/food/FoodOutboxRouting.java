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
    public static final Map<String, Map<String, Boolean>> DELIVERY_TARGETS =
            Map.of(
                    "DINING_ORDER_ACCEPTED",
                            Map.of(
                                    KITCHEN_ACCEPTED_HANDLER,
                                    true,
                                    "food-kds-business-events-v1",
                                    true),
                    "DINING_SERVICE_EVENT",
                            Map.of("food-kds-business-events-v1", true),
                    "DINING_CUSTODY_HANDOVER", Map.of("food-kds-business-events-v1", true),
                    "FOOD_CHECK_CHANGED",
                            Map.of("food-kds-business-events-v1", true, CHECK_SESSIONS_HANDLER, true),
                    "DINING_ORDER_CHANGED", Map.of("food-kds-business-events-v1", true));
    public static final Set<String> ARCHIVE_ONLY =
            Set.of(
                    "PLATFORM:FOOD_DISH_CHANGED", "PLATFORM:FOOD_STORE_POLICY_PUBLISHED",
                    "PLATFORM:FOOD_CONFIG_PUBLISHED", "PLATFORM:FOOD_SERVICE_CALENDAR_SAVED",
                    "PLATFORM:FOOD_MENU_CHANGED", "PLATFORM:FOOD_MENU_DISABLED",
                    // M10 P1 先补发：打印、同步推送、通知的消费者做出来时从这里移到 DELIVERY_TARGETS
                    "PLATFORM:DINING_SETTLEMENT_CHANGED", "PLATFORM:FOOD_SESSION_CHANGED",
                    "PLATFORM:FOOD_CART_CHANGED");
}
