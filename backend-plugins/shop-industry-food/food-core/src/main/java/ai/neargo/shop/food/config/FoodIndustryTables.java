package ai.neargo.shop.food.config;

import java.util.Set;

/**
 * 行业句柄负责的餐饮表（ADR-068 及修订一、二；TDD-餐饮域迁移新库 §2.4–§2.7）。启动校验与句柄守卫都以它为准。
 *
 * <p>P1 期间，合并（TDD §2.5）尚未完成的旧表也在这里；每完成一组合并，就把旧表换成合并后的新表。
 */
public final class FoodIndustryTables {
    private FoodIndustryTables() {}

    public static final Set<String> NAMES =
            Set.of(
                    // 设计 DDL 里的同名表
                    "fnb_table_area",
                    "fnb_table",
                    "fnb_station",
                    "fnb_kitchen_ticket",
                    "fnb_kds_subscription",
                    "fnb_service_entitlement",
                    "fnb_service_entitlement_event",
                    "fnb_course",
                    "fnb_banquet_attendance_confirmation",
                    "fnb_queue_ticket",
                    "ind_config_revision",
                    "ind_store_policy",
                    "ind_assignment",
                    "ind_store_device",
                    // 厨显：.61 已按独立表建（01-industry-kds.sql）
                    "fnb_kds_voice_command",
                    // 修订一：出品整组
                    "fnb_kitchen_task",
                    // 修订二：占台、换台记录、订位、时段与容量
                    "fnb_table_occupancy",
                    "fnb_table_operation",
                    "fnb_reservation",
                    "fnb_reservation_table",
                    "fnb_service_slot",
                    "fnb_capacity_claim",
                    "fnb_service_calendar",
                    // 合并 ⑥：服务事件并入厨房事件（§2.8 D-1）
                    "fnb_kitchen_event",
                    // P1-2 改名：寄存（原 fnb_bottle_custody、fnb_bottle_movement）
                    "fnb_custody",
                    "fnb_custody_movement",
                    // 要店员处理的点单异常（V42）
                    "fnb_order_exception",
                    // 菜品行分出的份与赠菜（V46）
                    "fnb_order_line_portion",
                    "fnb_line_gift",
                    // 收哪些附加费（TDD-餐饮附加费开关与两张表）
                    "fnb_fee_source_binding",
                    // 预约单预点的菜（TDD-餐饮预约单自动送厨）
                    "fnb_reservation_preorder",
                    // 餐饮打印事实（TDD-餐饮点餐事件与旁路 P2a）
                    "fnb_print_fact",
                    // 餐饮门店通知（TDD-餐饮点餐事件与旁路 P4）
                    "fnb_notice_rule",
                    "fnb_notice_delivery",
                    // 日结（TDD-餐饮日结收尾）
                    "fnb_business_day",
                    "fnb_close_run",
                    "fnb_close_balance",
                    "fnb_close_exception",
                    "fnb_close_adjustment",
                    // 点餐 15 张（TDD-餐饮点餐表换行业库 §2）
                    "fnb_table_token",
                    "fnb_guest_session",
                    // 仅启用外送或渠道时要求，和购物车共用行业事务。
                    "fnb_cart_delivery",
                    "fnb_channel_import_guard",
                    "fnb_channel_order_source",
                    "fnb_channel_party",
                    "fnb_check_cart",
                    "fnb_check_cart_item",
                    "fnb_order_batch",
                    "fnb_order_line",
                    "fnb_order_component",
                    "fnb_core_order_binding",
                    "fnb_core_line_allocation",
                    "fnb_check",
                    "fnb_seat",
                    "fnb_check_batch_membership",
                    "fnb_check_line_membership",
                    "fnb_check_freeze",
                    "fnb_operation_receipt",
                    // 配方草稿（TDD-餐饮点餐表换行业库 §10）
                    "fnb_recipe",
                    "fnb_recipe_line",
                    "fnb_recipe_adjustment");

    /** 已改名的旧表 → 行业库新表。主库里可能还留着旧表（私有迁移建的），校验器不再要求、也不当作未知表。 */
    public static final java.util.Map<String, String> RENAMED =
            java.util.Map.of(
                    "fnb_bottle_custody", "fnb_custody",
                    "fnb_bottle_movement", "fnb_custody_movement");

    /** 合并掉的旧表（TDD §2.5）：并入行业库的新表后退役。主库里可能还留着，校验器不再要求、也不当作未知表。 */
    public static final Set<String> MERGED = Set.of("fnb_dining_entitlement", "fnb_banquet_plan_revision", "fnb_config_revision", "fnb_store_policy",
            "fnb_scheduled_dispatch", "fnb_service_handover", "fnb_service_handover_item",
            "fnb_service_responsibility", "fnb_service_event",
            "fnb_station_runtime", "fnb_kds_event", "fnb_kds_cursor",
            // 代客授权并进会话，点餐设备并进 ind_store_device，防重与操作记录并进 fnb_operation_receipt
            "fnb_identity_authorization", "fnb_identity_operation", "fnb_dining_device", "fnb_business_command",
            "fnb_action_log");

    /**
     * 直接退役的旧表（交易库 n_trade_full 对齐方案 F-1，2026-11-29）：私有迁移建过，生产与测试代码都不读写。
     * 边缘同步旧协议、旧并台关系、寄存旧流水、客房挂账；现金与报表两类设计上有去向，承接时直接写新表。
     */
    public static final Set<String> DROPPED =
            Set.of(
                    "fnb_edge_lease",
                    "fnb_external_mapping",
                    "fnb_integration_exception",
                    "fnb_sync_batch",
                    "fnb_check_relation",
                    "fnb_custody_entry",
                    "fnb_room_charge_intent",
                    "fnb_cash_count",
                    "fnb_cash_entry",
                    "fnb_cash_payment_link",
                    "fnb_cash_shift",
                    "fnb_metric_definition",
                    "fnb_report_run",
                    // 餐饮自带库存账第 1 步退役的 13 张（TDD-餐饮自带库存账退役）：V53 只删除无记录的表，代码已不读写
                    "fnb_stock_sync_config", "fnb_stock_sync_mapping", "fnb_stock_sync_item_state",
                    "fnb_stock_sync_delivery", "fnb_stock_sync_reconciliation", "fnb_stock_sync_difference",
                    "fnb_stock_item", "fnb_stock_balance", "fnb_stock_reservation", "fnb_stock_reservation_item",
                    "fnb_stock_command", "fnb_stock_movement", "fnb_return_stock_disposition",
                    // 出品扣料只认库存服务的生产操作，本地不再留账
                    "fnb_production_consumption", "fnb_production_consumption_line",
                    // 口味加料只写不读；宴会方案行业库里有、代码不用
                    "fnb_order_modifier", "fnb_banquet_plan",
                    // 附加费改成整桌结帐时算，不再记某辆车挂了哪些
                    "fnb_fee_contract_claim");

    /**
     * 并入商品模块的旧表（TDD-餐饮F1商品并入prd）：餐饮经商品模块的端口读写，这些表不再使用。
     * V53 清理空表后，主库里可能还留着，校验器不再要求、也不当作未知表。
     */
    public static final Set<String> MOVED_TO_PRODUCT =
            Set.of("fnb_dish", "fnb_option_group", "fnb_option_group_item", "fnb_dish_option_group",
                    "fnb_sku_station", "fnb_menu", "fnb_menu_store", "fnb_menu_context", "fnb_menu_category",
                    "fnb_menu_item", "fnb_menu_item_sku", "fnb_menu_item_option_group", "fnb_menu_schedule",
                    "fnb_menu_exception", "fnb_sales_restriction", "fnb_sales_quota_claim",
                    "fnb_bundle", "fnb_bundle_group", "fnb_bundle_choice", "fnb_modifier", "fnb_modifier_component");

    public static final Set<String> CHANNEL_BINDINGS = Set.of("fnb_menu_channel_binding");

    /**
     * 渠道餐牌绑定：没开外卖渠道的部署可以没有表，有的话照常校验列。
     * 没有表时清单回空，建、改回 FOOD_FEATURE_NOT_OPEN。
     */
    public static final Set<String> OPTIONAL = CHANNEL_BINDINGS;

    /** 主库里不再要求的旧表：改名的、合并掉的、并入商品模块的与直接退役的。 */
    public static Set<String> retired() {
        var all = new java.util.HashSet<String>(RENAMED.keySet());
        all.addAll(MERGED);
        all.addAll(DROPPED);
        all.addAll(MOVED_TO_PRODUCT);
        return Set.copyOf(all);
    }
}
