-- 进销存独立服务 · 电商套（SHOP）上 ume 前的只读核对。2026-12-03。
-- 只有 SELECT：不建表、不改数据、不授权。在 ume-db61 上用 mysqlw（或只读账号）执行：
--   mysql -N -B --force < 00-readonly-check.sql > check-$(date -u +%Y%m%dT%H%M%SZ).tsv
-- 目的：定电商套的数据源。服务代码按 Flyway V1–V27（inv_flyway_history）建表，共 58 张；
-- 12-01 快照里 n_inventory 是纸面设计的 25 张（含 inv_document、没有 inv_flyway_history / inv_command），两者不兼容。

-- Q1 候选库里每个库：服务代码要的 58 张表有几张、额外的表几张、有没有 Flyway 历史表
SELECT 'Q1' q, table_schema,
       SUM(table_name IN ('inv_audit','inv_business_profile','inv_client_system','inv_command','inv_count_scan','inv_daily_snapshot','inv_demand_leaf','inv_demand_operation','inv_demand_plan','inv_dispatch_adjust','inv_dispatch_claim','inv_dispatch_item','inv_dispatch_target','inv_document_serial','inv_document_target','inv_event_consumed','inv_event_log','inv_event_pending','inv_event_subscription','inv_execution_retention','inv_execution_retention_claim','inv_food_stock_projection','inv_food_stock_sync_receipt','inv_food_stock_sync_session','inv_inbound_line','inv_inbound_order','inv_item','inv_item_ref','inv_item_valuation_history','inv_ledger','inv_location','inv_open_credential','inv_outbound_line','inv_outbound_order','inv_outbox','inv_outbox_delivery','inv_outbox_operation','inv_outbox_stream','inv_owner','inv_paired_transfer','inv_production_operation','inv_refund_restore','inv_reservation','inv_reservation_line','inv_return_receipt','inv_serial','inv_stock_balance','inv_stock_count','inv_stock_count_line','inv_stock_count_operation','inv_stock_episode','inv_stock_hold','inv_stock_lot','inv_supplier','inv_target_ref','inv_transfer_order','inv_uom')) AS code_tables_present,
       SUM(table_name NOT IN ('inv_audit','inv_business_profile','inv_client_system','inv_command','inv_count_scan','inv_daily_snapshot','inv_demand_leaf','inv_demand_operation','inv_demand_plan','inv_dispatch_adjust','inv_dispatch_claim','inv_dispatch_item','inv_dispatch_target','inv_document_serial','inv_document_target','inv_event_consumed','inv_event_log','inv_event_pending','inv_event_subscription','inv_execution_retention','inv_execution_retention_claim','inv_food_stock_projection','inv_food_stock_sync_receipt','inv_food_stock_sync_session','inv_inbound_line','inv_inbound_order','inv_item','inv_item_ref','inv_item_valuation_history','inv_ledger','inv_location','inv_open_credential','inv_outbound_line','inv_outbound_order','inv_outbox','inv_outbox_delivery','inv_outbox_operation','inv_outbox_stream','inv_owner','inv_paired_transfer','inv_production_operation','inv_refund_restore','inv_reservation','inv_reservation_line','inv_return_receipt','inv_serial','inv_stock_balance','inv_stock_count','inv_stock_count_line','inv_stock_count_operation','inv_stock_episode','inv_stock_hold','inv_stock_lot','inv_supplier','inv_target_ref','inv_transfer_order','inv_uom') AND table_name <> 'inv_flyway_history') AS other_tables,
       SUM(table_name = 'inv_flyway_history') AS has_flyway_history,
       SUM(table_rows) AS est_rows
FROM information_schema.TABLES
WHERE table_type = 'BASE TABLE'
  AND (table_schema IN ('n_inventory','ai_shop_ume_inv','inventory_ume_80','inventory_ume_stage','ai_shop_ume_inv_rehearsal')
       OR table_schema LIKE '%inv%')
GROUP BY table_schema ORDER BY table_schema;

-- Q2 各库 Flyway 历史的最高版本与失败条数（没有该表的库会报 1146，--force 继续）
SELECT 'Q2' q, 'ai_shop_ume_inv' db, MAX(CAST(version AS UNSIGNED)), SUM(success = 0) FROM ai_shop_ume_inv.inv_flyway_history;
SELECT 'Q2' q, 'inventory_ume_80' db, MAX(CAST(version AS UNSIGNED)), SUM(success = 0) FROM inventory_ume_80.inv_flyway_history;
SELECT 'Q2' q, 'inventory_ume_stage' db, MAX(CAST(version AS UNSIGNED)), SUM(success = 0) FROM inventory_ume_stage.inv_flyway_history;
SELECT 'Q2' q, 'n_inventory' db, MAX(CAST(version AS UNSIGNED)), SUM(success = 0) FROM n_inventory.inv_flyway_history;

-- Q3 业主与写入方（只看系统、写入方、数量；不读凭证）
SELECT 'Q3' q, 'ai_shop_ume_inv' db, system_code, write_authority, COUNT(*) FROM ai_shop_ume_inv.inv_owner GROUP BY system_code, write_authority;
SELECT 'Q3' q, 'inventory_ume_80' db, system_code, write_authority, COUNT(*) FROM inventory_ume_80.inv_owner GROUP BY system_code, write_authority;
SELECT 'Q3' q, 'inventory_ume_stage' db, system_code, write_authority, COUNT(*) FROM inventory_ume_stage.inv_owner GROUP BY system_code, write_authority;
SELECT 'Q3' q, 'n_inventory' db, COUNT(*) FROM n_inventory.inv_owner;

-- Q4 最近有没有写入（各库流水最新时间），判断 .80 / .81 实际在写哪一个
SELECT 'Q4' q, 'ai_shop_ume_inv' db, MAX(created_at), COUNT(*) FROM ai_shop_ume_inv.inv_ledger;
SELECT 'Q4' q, 'inventory_ume_80' db, MAX(created_at), COUNT(*) FROM inventory_ume_80.inv_ledger;
SELECT 'Q4' q, 'inventory_ume_stage' db, MAX(created_at), COUNT(*) FROM inventory_ume_stage.inv_ledger;
SELECT 'Q4' q, 'n_inventory' db, COUNT(*) FROM n_inventory.inv_ledger;

-- Q5 当前连着这些库的账号与来源（谁在用）
SELECT 'Q5' q, db, user, SUBSTRING_INDEX(host, ':', 1) src, COUNT(*)
FROM information_schema.PROCESSLIST
WHERE db LIKE '%inv%' OR db = 'n_secret'
GROUP BY db, user, src;

-- Q6 哪些账号对这些库有权限（不含密码）
SELECT 'Q6' q, table_schema, grantee, GROUP_CONCAT(privilege_type ORDER BY privilege_type)
FROM information_schema.SCHEMA_PRIVILEGES
WHERE table_schema LIKE '%inv%' OR table_schema = 'n_secret'
GROUP BY table_schema, grantee;

-- Q7 密钥库：系统凭证表在不在、SHOP 有没有已签的系统凭证（只看数量与状态）
SELECT 'Q7' q, table_schema, table_name FROM information_schema.TABLES
WHERE table_schema = 'n_secret' ORDER BY table_name;
