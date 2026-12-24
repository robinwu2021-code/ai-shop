package ai.neargo.shop.spi.food;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
    /** 门店通知：事件 → 按规则（没设过的用默认）生成待播，设备来领。 */
    public static final String NOTICE_HANDLER = "food-notice-v1";
    public static final Map<String, Map<String, Boolean>> DELIVERY_TARGETS = Map.ofEntries(
            entry("DINING_ORDER_ACCEPTED", KITCHEN_ACCEPTED_HANDLER, KDS_HANDLER, TABLE_SYNC_HANDLER, NOTICE_HANDLER),
            entry("DINING_SERVICE_EVENT", KDS_HANDLER, TABLE_SYNC_HANDLER, SHORTAGE_RETURN_HANDLER, NOTICE_HANDLER),
            entry("DINING_CUSTODY_HANDOVER", KDS_HANDLER),
            entry("FOOD_CHECK_CHANGED", KDS_HANDLER, CHECK_SESSIONS_HANDLER, TABLE_SYNC_HANDLER, NOTICE_HANDLER),
            entry("DINING_ORDER_CHANGED", KDS_HANDLER, TABLE_SYNC_HANDLER, NOTICE_HANDLER),
            // M10 P1 补发的三种原来只归档，P3 起由桌面同步消费
            entry("DINING_SETTLEMENT_CHANGED", TABLE_SYNC_HANDLER, NOTICE_HANDLER),
            entry("FOOD_SESSION_CHANGED", TABLE_SYNC_HANDLER, NOTICE_HANDLER),
            entry("FOOD_CART_CHANGED", TABLE_SYNC_HANDLER),
            // M11 先付：同桌看到「等某人付款」
            entry("DINING_ORDER_PLACED", TABLE_SYNC_HANDLER),
            entry("FOOD_PREPAY_TABLE_MOVED", KDS_HANDLER, TABLE_SYNC_HANDLER),
            entry("FOOD_SALES_RESTRICTION_CHANGED", TABLE_SYNC_HANDLER),
            entry("CUSTOMER_CALL", NOTICE_HANDLER),
            entry("FOOD_ORDER_EXCEPTION", NOTICE_HANDLER));

    /** 一种事件投给哪些处理者；餐饮的处理者都是自己管重试的外部流程。 */
    private static Map.Entry<String, Map<String, Boolean>> entry(String type, String... handlers) {
        return Map.entry(type, Stream.of(handlers).collect(Collectors.toUnmodifiableMap(h -> h, h -> true)));
    }

    public static final Set<String> ARCHIVE_ONLY =
            Set.of(
                    "PLATFORM:FOOD_DISH_CHANGED", "PLATFORM:FOOD_STORE_POLICY_PUBLISHED",
                    "PLATFORM:FOOD_CONFIG_PUBLISHED", "PLATFORM:FOOD_SERVICE_CALENDAR_SAVED",
                    "PLATFORM:FOOD_MENU_CHANGED", "PLATFORM:FOOD_MENU_DISABLED");
}
