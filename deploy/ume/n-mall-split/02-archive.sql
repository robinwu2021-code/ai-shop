-- 由 gen.py 从 tables.tsv 生成，不要手改。归档：n_mall 现有 30 张旧表整批移到 n_mall_archive，不删数据。只执行一次。
-- 审查单：docs/technical/审查单-商城从n_base搬到n_mall-2026-12-15.md。
-- 以 DBA 账号执行；mysql 客户端遇错即停，不要加 --force。
USE `n_mall_archive`;
-- 有没结束的事务占着表时，等 60 秒就报错停下（缺省会等一年）
SET SESSION lock_wait_timeout = 60;

DROP TEMPORARY TABLE IF EXISTS nb_plan;
CREATE TEMPORARY TABLE nb_plan (tbl VARCHAR(64) NOT NULL, action VARCHAR(8) NOT NULL, PRIMARY KEY (action, tbl)) ENGINE = InnoDB;
INSERT INTO nb_plan (tbl, action) VALUES
  ('mall_category', 'move'),
  ('mall_end_entitlement', 'move'),
  ('sys_industry_plan', 'move'),
  ('sys_plan_version_end', 'move'),
  ('mall_product', 'move'),
  ('mall_sku', 'move'),
  ('mall_sku_version', 'move'),
  ('mall_sku_component', 'move'),
  ('mall_catalog_change', 'move'),
  ('mall_order', 'move'),
  ('mall_order_item', 'move'),
  ('mall_order_component', 'move'),
  ('mall_offline_payment', 'move'),
  ('mall_offline_evidence', 'move'),
  ('mall_payment_ref', 'move'),
  ('mall_fulfillment_task', 'move'),
  ('mall_shipment', 'move'),
  ('mall_shipment_item', 'move'),
  ('mall_refund', 'move'),
  ('mall_refund_item', 'move'),
  ('mch_subscription_account', 'move'),
  ('mch_subscription_period', 'move'),
  ('mch_subscription_reservation', 'move'),
  ('mch_subscription_conversion', 'move'),
  ('mch_subscription_conversion_item', 'move'),
  ('mch_subscription_credit_account', 'move'),
  ('mch_subscription_credit_lot', 'move'),
  ('mch_subscription_credit_ledger', 'move'),
  ('commerce_event_inbox', 'move'),
  ('commerce_outbox', 'move'),
  ('mall_recovery_cursor', 'stay'),
  ('mch_subscription_migration_map', 'stay'),
  ('mch_store_end_grant', 'stay'),
  ('mch_end_schedule_event', 'stay'),
  ('mch_entity_plan', 'stay'),
  ('sys_merchant_plan_def', 'stay'),
  ('mall_category', 'archive'),
  ('mall_fulfillment_task', 'archive'),
  ('mall_offline_evidence', 'archive'),
  ('mall_offline_payment', 'archive'),
  ('mall_order', 'archive'),
  ('mall_order_component', 'archive'),
  ('mall_order_item', 'archive'),
  ('mall_payment_ref', 'archive'),
  ('mall_product', 'archive'),
  ('mall_refund', 'archive'),
  ('mall_refund_item', 'archive'),
  ('mall_shipment', 'archive'),
  ('mall_shipment_item', 'archive'),
  ('mall_sku', 'archive'),
  ('mall_sku_component', 'archive'),
  ('mall_sku_version', 'archive'),
  ('plan_end_entitlement', 'archive'),
  ('plan_industry_plan', 'archive'),
  ('plan_version_end', 'archive'),
  ('sub_account', 'archive'),
  ('sub_conversion', 'archive'),
  ('sub_conversion_item', 'archive'),
  ('sub_credit_account', 'archive'),
  ('sub_credit_ledger', 'archive'),
  ('sub_credit_lot', 'archive'),
  ('sub_period', 'archive'),
  ('sub_reservation', 'archive'),
  ('mall_store_writer', 'archive'),
  ('mall_store_writer_change', 'archive'),
  ('mall_store_writer_ticket', 'archive');

DROP TEMPORARY TABLE IF EXISTS nm_ok_archive_exists;
CREATE TEMPORARY TABLE nm_ok_archive_exists (passed TINYINT NOT NULL, CONSTRAINT nm_ok_archive_exists CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_archive_exists SELECT EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = 'n_mall_archive');

-- nm_ok_archive_empty：不过时下面这条会列出违例
SELECT table_name FROM information_schema.tables WHERE table_schema = 'n_mall_archive';
DROP TEMPORARY TABLE IF EXISTS nm_ok_archive_empty;
CREATE TEMPORARY TABLE nm_ok_archive_empty (passed TINYINT NOT NULL, CONSTRAINT nm_ok_archive_empty CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_archive_empty SELECT NOT EXISTS (SELECT table_name FROM information_schema.tables WHERE table_schema = 'n_mall_archive');

-- nm_ok_old_tables_present：不过时下面这条会列出违例
SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_mall' AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE p.action = 'archive' AND t.table_name IS NULL;
DROP TEMPORARY TABLE IF EXISTS nm_ok_old_tables_present;
CREATE TEMPORARY TABLE nm_ok_old_tables_present (passed TINYINT NOT NULL, CONSTRAINT nm_ok_old_tables_present CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_old_tables_present SELECT NOT EXISTS (SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_mall' AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE p.action = 'archive' AND t.table_name IS NULL);

-- nm_ok_no_unplanned_old_tables：不过时下面这条会列出违例
SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action = 'archive' WHERE t.table_schema = 'n_mall' AND p.tbl IS NULL;
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_unplanned_old_tables;
CREATE TEMPORARY TABLE nm_ok_no_unplanned_old_tables (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_unplanned_old_tables CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_unplanned_old_tables SELECT NOT EXISTS (SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action = 'archive' WHERE t.table_schema = 'n_mall' AND p.tbl IS NULL);

-- nm_ok_no_old_triggers：不过时下面这条会列出违例
SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = 'n_mall';
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_old_triggers;
CREATE TEMPORARY TABLE nm_ok_no_old_triggers (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_old_triggers CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_old_triggers SELECT NOT EXISTS (SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = 'n_mall');

-- nm_ok_no_old_refs：不过时下面这条会列出违例
SELECT 'views' AS kind, table_schema AS db, table_name AS name FROM information_schema.views WHERE table_schema = 'n_mall' OR INSTR(view_definition, 'n_mall') > 0 UNION ALL SELECT 'routines' AS kind, routine_schema AS db, routine_name AS name FROM information_schema.routines WHERE routine_schema = 'n_mall' OR INSTR(routine_definition, 'n_mall') > 0 UNION ALL SELECT 'triggers' AS kind, trigger_schema AS db, trigger_name AS name FROM information_schema.triggers WHERE trigger_schema = 'n_mall' OR INSTR(action_statement, 'n_mall') > 0 UNION ALL SELECT 'events' AS kind, event_schema AS db, event_name AS name FROM information_schema.events WHERE event_schema = 'n_mall' OR INSTR(event_definition, 'n_mall') > 0;
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_old_refs;
CREATE TEMPORARY TABLE nm_ok_no_old_refs (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_old_refs CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_old_refs SELECT NOT EXISTS (SELECT 'views' AS kind, table_schema AS db, table_name AS name FROM information_schema.views WHERE table_schema = 'n_mall' OR INSTR(view_definition, 'n_mall') > 0 UNION ALL SELECT 'routines' AS kind, routine_schema AS db, routine_name AS name FROM information_schema.routines WHERE routine_schema = 'n_mall' OR INSTR(routine_definition, 'n_mall') > 0 UNION ALL SELECT 'triggers' AS kind, trigger_schema AS db, trigger_name AS name FROM information_schema.triggers WHERE trigger_schema = 'n_mall' OR INSTR(action_statement, 'n_mall') > 0 UNION ALL SELECT 'events' AS kind, event_schema AS db, event_name AS name FROM information_schema.events WHERE event_schema = 'n_mall' OR INSTR(event_definition, 'n_mall') > 0);

-- nm_ok_moving_tables_present：不过时下面这条会列出违例
SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_base' AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE p.action = 'move' AND t.table_name IS NULL;
DROP TEMPORARY TABLE IF EXISTS nm_ok_moving_tables_present;
CREATE TEMPORARY TABLE nm_ok_moving_tables_present (passed TINYINT NOT NULL, CONSTRAINT nm_ok_moving_tables_present CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_moving_tables_present SELECT NOT EXISTS (SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_base' AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE p.action = 'move' AND t.table_name IS NULL);

-- nm_ok_no_triggers：不过时下面这条会列出违例
SELECT g.trigger_name, g.event_object_table FROM information_schema.triggers g JOIN nb_plan p ON p.tbl = g.event_object_table AND p.action = 'move' WHERE g.event_object_schema = 'n_base';
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_triggers;
CREATE TEMPORARY TABLE nm_ok_no_triggers (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_triggers CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_triggers SELECT NOT EXISTS (SELECT g.trigger_name, g.event_object_table FROM information_schema.triggers g JOIN nb_plan p ON p.tbl = g.event_object_table AND p.action = 'move' WHERE g.event_object_schema = 'n_base');

-- nm_ok_no_unplanned_tables：不过时下面这条会列出违例
SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action IN ('move', 'stay') WHERE t.table_schema = 'n_base' AND p.tbl IS NULL AND (t.table_name LIKE 'mall\_%' OR t.table_name LIKE 'mch\_subscription\_%' OR t.table_name LIKE 'commerce\_%');
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_unplanned_tables;
CREATE TEMPORARY TABLE nm_ok_no_unplanned_tables (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_unplanned_tables CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_unplanned_tables SELECT NOT EXISTS (SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action IN ('move', 'stay') WHERE t.table_schema = 'n_base' AND p.tbl IS NULL AND (t.table_name LIKE 'mall\_%' OR t.table_name LIKE 'mch\_subscription\_%' OR t.table_name LIKE 'commerce\_%'));

-- nm_ok_no_views：不过时下面这条会列出违例
SELECT DISTINCT x.table_schema, x.table_name FROM information_schema.views x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.view_definition, p.tbl) > 0 WHERE x.table_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema');
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_views;
CREATE TEMPORARY TABLE nm_ok_no_views (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_views CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_views SELECT NOT EXISTS (SELECT DISTINCT x.table_schema, x.table_name FROM information_schema.views x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.view_definition, p.tbl) > 0 WHERE x.table_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema'));

-- nm_ok_no_routines：不过时下面这条会列出违例
SELECT DISTINCT x.routine_schema, x.routine_name FROM information_schema.routines x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.routine_definition, p.tbl) > 0 WHERE x.routine_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema');
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_routines;
CREATE TEMPORARY TABLE nm_ok_no_routines (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_routines CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_routines SELECT NOT EXISTS (SELECT DISTINCT x.routine_schema, x.routine_name FROM information_schema.routines x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.routine_definition, p.tbl) > 0 WHERE x.routine_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema'));

-- nm_ok_no_trigger_refs：不过时下面这条会列出违例
SELECT DISTINCT x.trigger_schema, x.trigger_name FROM information_schema.triggers x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.action_statement, p.tbl) > 0 WHERE x.trigger_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema');
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_trigger_refs;
CREATE TEMPORARY TABLE nm_ok_no_trigger_refs (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_trigger_refs CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_trigger_refs SELECT NOT EXISTS (SELECT DISTINCT x.trigger_schema, x.trigger_name FROM information_schema.triggers x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.action_statement, p.tbl) > 0 WHERE x.trigger_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema'));

-- nm_ok_no_events：不过时下面这条会列出违例
SELECT DISTINCT x.event_schema, x.event_name FROM information_schema.events x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.event_definition, p.tbl) > 0 WHERE x.event_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema');
DROP TEMPORARY TABLE IF EXISTS nm_ok_no_events;
CREATE TEMPORARY TABLE nm_ok_no_events (passed TINYINT NOT NULL, CONSTRAINT nm_ok_no_events CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_no_events SELECT NOT EXISTS (SELECT DISTINCT x.event_schema, x.event_name FROM information_schema.events x JOIN nb_plan p ON p.action = 'move' AND INSTR(x.event_definition, p.tbl) > 0 WHERE x.event_schema NOT IN ('sys', 'mysql', 'information_schema', 'performance_schema'));

DROP TEMPORARY TABLE IF EXISTS nb_rows_before;
CREATE TEMPORARY TABLE nb_rows_before (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;
INSERT INTO nb_rows_before (tbl, n)
SELECT 'mall_category' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_category`
UNION ALL SELECT 'mall_fulfillment_task' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_fulfillment_task`
UNION ALL SELECT 'mall_offline_evidence' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_offline_evidence`
UNION ALL SELECT 'mall_offline_payment' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_offline_payment`
UNION ALL SELECT 'mall_order' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_order`
UNION ALL SELECT 'mall_order_component' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_order_component`
UNION ALL SELECT 'mall_order_item' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_order_item`
UNION ALL SELECT 'mall_payment_ref' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_payment_ref`
UNION ALL SELECT 'mall_product' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_product`
UNION ALL SELECT 'mall_refund' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_refund`
UNION ALL SELECT 'mall_refund_item' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_refund_item`
UNION ALL SELECT 'mall_shipment' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_shipment`
UNION ALL SELECT 'mall_shipment_item' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_shipment_item`
UNION ALL SELECT 'mall_sku' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_sku`
UNION ALL SELECT 'mall_sku_component' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_sku_component`
UNION ALL SELECT 'mall_sku_version' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_sku_version`
UNION ALL SELECT 'plan_end_entitlement' AS tbl, COUNT(*) AS n FROM `n_mall`.`plan_end_entitlement`
UNION ALL SELECT 'plan_industry_plan' AS tbl, COUNT(*) AS n FROM `n_mall`.`plan_industry_plan`
UNION ALL SELECT 'plan_version_end' AS tbl, COUNT(*) AS n FROM `n_mall`.`plan_version_end`
UNION ALL SELECT 'sub_account' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_account`
UNION ALL SELECT 'sub_conversion' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_conversion`
UNION ALL SELECT 'sub_conversion_item' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_conversion_item`
UNION ALL SELECT 'sub_credit_account' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_credit_account`
UNION ALL SELECT 'sub_credit_ledger' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_credit_ledger`
UNION ALL SELECT 'sub_credit_lot' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_credit_lot`
UNION ALL SELECT 'sub_period' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_period`
UNION ALL SELECT 'sub_reservation' AS tbl, COUNT(*) AS n FROM `n_mall`.`sub_reservation`
UNION ALL SELECT 'mall_store_writer' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_store_writer`
UNION ALL SELECT 'mall_store_writer_change' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_store_writer_change`
UNION ALL SELECT 'mall_store_writer_ticket' AS tbl, COUNT(*) AS n FROM `n_mall`.`mall_store_writer_ticket`;

RENAME TABLE
  `n_mall`.`mall_category` TO `n_mall_archive`.`mall_category`,
  `n_mall`.`mall_fulfillment_task` TO `n_mall_archive`.`mall_fulfillment_task`,
  `n_mall`.`mall_offline_evidence` TO `n_mall_archive`.`mall_offline_evidence`,
  `n_mall`.`mall_offline_payment` TO `n_mall_archive`.`mall_offline_payment`,
  `n_mall`.`mall_order` TO `n_mall_archive`.`mall_order`,
  `n_mall`.`mall_order_component` TO `n_mall_archive`.`mall_order_component`,
  `n_mall`.`mall_order_item` TO `n_mall_archive`.`mall_order_item`,
  `n_mall`.`mall_payment_ref` TO `n_mall_archive`.`mall_payment_ref`,
  `n_mall`.`mall_product` TO `n_mall_archive`.`mall_product`,
  `n_mall`.`mall_refund` TO `n_mall_archive`.`mall_refund`,
  `n_mall`.`mall_refund_item` TO `n_mall_archive`.`mall_refund_item`,
  `n_mall`.`mall_shipment` TO `n_mall_archive`.`mall_shipment`,
  `n_mall`.`mall_shipment_item` TO `n_mall_archive`.`mall_shipment_item`,
  `n_mall`.`mall_sku` TO `n_mall_archive`.`mall_sku`,
  `n_mall`.`mall_sku_component` TO `n_mall_archive`.`mall_sku_component`,
  `n_mall`.`mall_sku_version` TO `n_mall_archive`.`mall_sku_version`,
  `n_mall`.`plan_end_entitlement` TO `n_mall_archive`.`plan_end_entitlement`,
  `n_mall`.`plan_industry_plan` TO `n_mall_archive`.`plan_industry_plan`,
  `n_mall`.`plan_version_end` TO `n_mall_archive`.`plan_version_end`,
  `n_mall`.`sub_account` TO `n_mall_archive`.`sub_account`,
  `n_mall`.`sub_conversion` TO `n_mall_archive`.`sub_conversion`,
  `n_mall`.`sub_conversion_item` TO `n_mall_archive`.`sub_conversion_item`,
  `n_mall`.`sub_credit_account` TO `n_mall_archive`.`sub_credit_account`,
  `n_mall`.`sub_credit_ledger` TO `n_mall_archive`.`sub_credit_ledger`,
  `n_mall`.`sub_credit_lot` TO `n_mall_archive`.`sub_credit_lot`,
  `n_mall`.`sub_period` TO `n_mall_archive`.`sub_period`,
  `n_mall`.`sub_reservation` TO `n_mall_archive`.`sub_reservation`,
  `n_mall`.`mall_store_writer` TO `n_mall_archive`.`mall_store_writer`,
  `n_mall`.`mall_store_writer_change` TO `n_mall_archive`.`mall_store_writer_change`,
  `n_mall`.`mall_store_writer_ticket` TO `n_mall_archive`.`mall_store_writer_ticket`;

DROP TEMPORARY TABLE IF EXISTS nb_rows_after;
CREATE TEMPORARY TABLE nb_rows_after (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;
INSERT INTO nb_rows_after (tbl, n)
SELECT 'mall_category' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_category`
UNION ALL SELECT 'mall_fulfillment_task' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_fulfillment_task`
UNION ALL SELECT 'mall_offline_evidence' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_offline_evidence`
UNION ALL SELECT 'mall_offline_payment' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_offline_payment`
UNION ALL SELECT 'mall_order' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_order`
UNION ALL SELECT 'mall_order_component' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_order_component`
UNION ALL SELECT 'mall_order_item' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_order_item`
UNION ALL SELECT 'mall_payment_ref' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_payment_ref`
UNION ALL SELECT 'mall_product' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_product`
UNION ALL SELECT 'mall_refund' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_refund`
UNION ALL SELECT 'mall_refund_item' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_refund_item`
UNION ALL SELECT 'mall_shipment' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_shipment`
UNION ALL SELECT 'mall_shipment_item' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_shipment_item`
UNION ALL SELECT 'mall_sku' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_sku`
UNION ALL SELECT 'mall_sku_component' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_sku_component`
UNION ALL SELECT 'mall_sku_version' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_sku_version`
UNION ALL SELECT 'plan_end_entitlement' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`plan_end_entitlement`
UNION ALL SELECT 'plan_industry_plan' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`plan_industry_plan`
UNION ALL SELECT 'plan_version_end' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`plan_version_end`
UNION ALL SELECT 'sub_account' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_account`
UNION ALL SELECT 'sub_conversion' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_conversion`
UNION ALL SELECT 'sub_conversion_item' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_conversion_item`
UNION ALL SELECT 'sub_credit_account' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_credit_account`
UNION ALL SELECT 'sub_credit_ledger' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_credit_ledger`
UNION ALL SELECT 'sub_credit_lot' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_credit_lot`
UNION ALL SELECT 'sub_period' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_period`
UNION ALL SELECT 'sub_reservation' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`sub_reservation`
UNION ALL SELECT 'mall_store_writer' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_store_writer`
UNION ALL SELECT 'mall_store_writer_change' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_store_writer_change`
UNION ALL SELECT 'mall_store_writer_ticket' AS tbl, COUNT(*) AS n FROM `n_mall_archive`.`mall_store_writer_ticket`;

-- nm_ok_rows_unchanged：不过时下面这条会列出违例
SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n;
DROP TEMPORARY TABLE IF EXISTS nm_ok_rows_unchanged;
CREATE TEMPORARY TABLE nm_ok_rows_unchanged (passed TINYINT NOT NULL, CONSTRAINT nm_ok_rows_unchanged CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_rows_unchanged SELECT NOT EXISTS (SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n);

DROP TEMPORARY TABLE IF EXISTS nm_ok_rows_unchanged_total;
CREATE TEMPORARY TABLE nm_ok_rows_unchanged_total (passed TINYINT NOT NULL, CONSTRAINT nm_ok_rows_unchanged_total CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nm_ok_rows_unchanged_total SELECT (SELECT COUNT(*) FROM nb_rows_after) = 30;

SELECT 'archived' AS result, COUNT(*) AS tables FROM nb_rows_after;
