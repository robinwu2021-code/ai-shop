-- 仅用于餐饮私有迁移。升级时先停旧写入方，直至迁移结束。分库安装不执行。
-- 仅处理 FoodIndustryTables 的 DROPPED、MERGED、MOVED_TO_PRODUCT。改名的寄存表仍需升级取数。
-- 逐表实际查行（含逻辑删除），任何有数据的表都原样保留，缺表不补。不能用 InnoDB 的估算行数。
SET @food_old_limit = @@SESSION.group_concat_max_len;
SET SESSION group_concat_max_len = 65536;
SELECT GROUP_CONCAT(
    CONCAT('IF(EXISTS(SELECT 1 FROM `', table_name, '`),NULL,''`', table_name, '`'')')
    ORDER BY table_name SEPARATOR ',')
INTO @food_checks
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND engine = 'InnoDB'
  AND CAST(table_name AS BINARY) IN (
      'fnb_edge_lease', 'fnb_external_mapping', 'fnb_integration_exception',
      'fnb_sync_batch', 'fnb_check_relation', 'fnb_custody_entry',
      'fnb_room_charge_intent', 'fnb_cash_count', 'fnb_cash_entry',
      'fnb_cash_payment_link', 'fnb_cash_shift', 'fnb_metric_definition',
      'fnb_report_run', 'fnb_stock_sync_config', 'fnb_stock_sync_mapping',
      'fnb_stock_sync_item_state', 'fnb_stock_sync_delivery', 'fnb_stock_sync_reconciliation',
      'fnb_stock_sync_difference', 'fnb_stock_item', 'fnb_stock_balance',
      'fnb_stock_reservation', 'fnb_stock_reservation_item', 'fnb_stock_command',
      'fnb_stock_movement', 'fnb_return_stock_disposition', 'fnb_production_consumption',
      'fnb_production_consumption_line', 'fnb_order_modifier', 'fnb_banquet_plan',
      'fnb_fee_contract_claim',
      'fnb_dining_entitlement', 'fnb_banquet_plan_revision', 'fnb_config_revision',
      'fnb_store_policy', 'fnb_scheduled_dispatch', 'fnb_service_handover',
      'fnb_service_handover_item', 'fnb_service_responsibility', 'fnb_service_event',
      'fnb_station_runtime', 'fnb_kds_event', 'fnb_kds_cursor',
      'fnb_identity_authorization', 'fnb_identity_operation', 'fnb_dining_device',
      'fnb_business_command', 'fnb_action_log',
      'fnb_dish', 'fnb_option_group', 'fnb_option_group_item',
      'fnb_dish_option_group', 'fnb_sku_station', 'fnb_menu',
      'fnb_menu_store', 'fnb_menu_context', 'fnb_menu_category',
      'fnb_menu_item', 'fnb_menu_item_sku', 'fnb_menu_item_option_group',
      'fnb_menu_schedule', 'fnb_menu_exception', 'fnb_sales_restriction',
      'fnb_sales_quota_claim', 'fnb_bundle', 'fnb_bundle_group',
      'fnb_bundle_choice', 'fnb_modifier', 'fnb_modifier_component'
  );
SET SESSION group_concat_max_len = @food_old_limit;

SET @food_empty = NULL;
SET @food_sql = IF(@food_checks IS NULL, 'DO 0',
    CONCAT('SELECT CONCAT_WS('','',', @food_checks, ') INTO @food_empty'));
PREPARE food_probe FROM @food_sql;
EXECUTE food_probe;
DEALLOCATE PREPARE food_probe;

SET @food_sql = IF(COALESCE(@food_empty, '') = '', 'DO 0', CONCAT('DROP TABLE ', @food_empty));
PREPARE food_retire FROM @food_sql;
EXECUTE food_retire;
DEALLOCATE PREPARE food_retire;
SET @food_sql = NULL, @food_checks = NULL, @food_empty = NULL, @food_old_limit = NULL;
