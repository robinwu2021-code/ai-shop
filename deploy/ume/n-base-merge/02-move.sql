-- 由 gen.py 从 tables.tsv 生成，不要手改。搬表：再跑一遍预检，记行数，一条 RENAME TABLE（原子），比对行数。
-- 前提：所有连 n_platform、n_common 的应用已停写；n_base 已建且为空。
-- 方案：docs/technical/TDD-平台基础库与基础能力库合并为n_base.md §2 第一步。
-- 以 DBA 账号执行；mysql 客户端遇错即停，不要加 --force。
-- 检查用的临时表建在 n_base 下（临时表不进 information_schema.tables）；n_base 不存在时第一行就停。
USE `n_base`;

DROP TEMPORARY TABLE IF EXISTS nb_plan;
CREATE TEMPORARY TABLE nb_plan (tbl VARCHAR(64) NOT NULL, src VARCHAR(64) NOT NULL, action VARCHAR(8) NOT NULL, PRIMARY KEY (src, tbl)) ENGINE = InnoDB;
INSERT INTO nb_plan (tbl, src, action) VALUES
  ('agr_agreement_consent', 'n_platform', 'move'),
  ('agr_agreement_version', 'n_platform', 'move'),
  ('auth_ticket', 'n_platform', 'move'),
  ('mch_account', 'n_platform', 'move'),
  ('mch_attendance', 'n_platform', 'move'),
  ('mch_brand', 'n_platform', 'move'),
  ('mch_brand_store_binding', 'n_platform', 'move'),
  ('mch_category_license', 'n_platform', 'move'),
  ('mch_entity', 'n_platform', 'move'),
  ('mch_grant', 'n_platform', 'move'),
  ('mch_group', 'n_platform', 'move'),
  ('mch_hq_release', 'n_platform', 'move'),
  ('mch_hq_release_store', 'n_platform', 'move'),
  ('mch_login_log', 'n_platform', 'move'),
  ('mch_personnel', 'n_platform', 'move'),
  ('mch_personnel_position', 'n_platform', 'move'),
  ('mch_personnel_store', 'n_platform', 'move'),
  ('mch_pos_staff_pin', 'n_platform', 'move'),
  ('mch_qualification', 'n_platform', 'move'),
  ('mch_role', 'n_platform', 'move'),
  ('mch_role_point', 'n_platform', 'move'),
  ('mch_session', 'n_platform', 'move'),
  ('mch_settlement_designation', 'n_platform', 'move'),
  ('mch_store', 'n_platform', 'move'),
  ('mch_store_code', 'n_platform', 'move'),
  ('mch_store_end_grant', 'n_platform', 'move'),
  ('mch_store_fulfillment', 'n_platform', 'move'),
  ('mch_store_service_area', 'n_platform', 'move'),
  ('mch_store_setting', 'n_platform', 'move'),
  ('mch_trusted_device', 'n_platform', 'move'),
  ('ops_login_log', 'n_platform', 'move'),
  ('ops_session', 'n_platform', 'move'),
  ('ops_staff', 'n_platform', 'move'),
  ('usr_account', 'n_platform', 'move'),
  ('usr_guest_session', 'n_platform', 'move'),
  ('usr_identity', 'n_platform', 'move'),
  ('usr_login_log', 'n_platform', 'move'),
  ('usr_person', 'n_platform', 'move'),
  ('usr_session', 'n_platform', 'move'),
  ('sys_api_resource', 'n_common', 'move'),
  ('sys_api_resource_point', 'n_common', 'move'),
  ('sys_approval', 'n_common', 'move'),
  ('sys_audit_log', 'n_common', 'move'),
  ('sys_dict_item', 'n_common', 'move'),
  ('sys_document_number', 'n_common', 'move'),
  ('sys_function', 'n_common', 'move'),
  ('sys_function_point', 'n_common', 'move'),
  ('sys_grant', 'n_common', 'move'),
  ('sys_open_app', 'n_common', 'move'),
  ('sys_open_app_grant', 'n_common', 'move'),
  ('sys_outbox', 'n_common', 'move'),
  ('sys_outbox_attempt', 'n_common', 'move'),
  ('sys_outbox_delivery', 'n_common', 'move'),
  ('sys_outbox_operation', 'n_common', 'move'),
  ('sys_outbox_stream', 'n_common', 'move'),
  ('sys_role', 'n_common', 'move'),
  ('sys_role_point', 'n_common', 'move'),
  ('sys_sequence', 'n_common', 'move'),
  ('sys_setting', 'n_common', 'move'),
  ('sys_event_consumed', 'n_platform', 'move'),
  ('commerce_event_inbox', 'n_platform', 'move'),
  ('commerce_outbox', 'n_platform', 'move'),
  ('mall_catalog_change', 'n_platform', 'move'),
  ('mall_category', 'n_platform', 'move'),
  ('mall_end_entitlement', 'n_platform', 'move'),
  ('mall_product', 'n_platform', 'move'),
  ('mall_sku', 'n_platform', 'move'),
  ('mall_sku_component', 'n_platform', 'move'),
  ('mall_sku_version', 'n_platform', 'move'),
  ('mch_brand_financial_change', 'n_platform', 'move'),
  ('mch_end_schedule_event', 'n_platform', 'move'),
  ('mch_entity_apply', 'n_platform', 'move'),
  ('mch_entity_plan', 'n_platform', 'move'),
  ('mch_operating_entity', 'n_platform', 'move'),
  ('mch_service_area', 'n_platform', 'move'),
  ('mch_service_area_cell', 'n_platform', 'move'),
  ('mch_store_device', 'n_platform', 'archive'),
  ('mch_store_opening_request', 'n_platform', 'move'),
  ('mch_subscription_account', 'n_platform', 'move'),
  ('mch_subscription_conversion', 'n_platform', 'move'),
  ('mch_subscription_conversion_item', 'n_platform', 'move'),
  ('mch_subscription_credit_account', 'n_platform', 'move'),
  ('mch_subscription_credit_ledger', 'n_platform', 'move'),
  ('mch_subscription_credit_lot', 'n_platform', 'move'),
  ('mch_subscription_migration_map', 'n_platform', 'move'),
  ('mch_subscription_period', 'n_platform', 'move'),
  ('mch_subscription_reservation', 'n_platform', 'move'),
  ('mkt_coupon', 'n_platform', 'move'),
  ('payment_collection_receipt', 'n_platform', 'move'),
  ('payment_collection_source', 'n_platform', 'move'),
  ('sys_app_version', 'n_platform', 'move'),
  ('sys_auth_captcha_rate', 'n_platform', 'move'),
  ('sys_auth_captcha_state', 'n_platform', 'move'),
  ('sys_idempotent', 'n_platform', 'move'),
  ('sys_industry_plan', 'n_platform', 'move'),
  ('sys_merchant_plan_def', 'n_platform', 'move'),
  ('sys_ops_staff', 'n_platform', 'archive'),
  ('sys_plan_version_end', 'n_platform', 'move'),
  ('usr_store_favorite', 'n_platform', 'move'),
  ('flyway_schema_history', 'n_common', 'archive'),
  ('pay_form_mapping_version', 'n_common', 'archive'),
  ('pay_platform_product', 'n_common', 'archive'),
  ('sys_api_nonce', 'n_common', 'archive'),
  ('sys_event_consumed', 'n_common', 'archive'),
  ('sys_opskit_cutover_inventory', 'n_common', 'archive'),
  ('sys_opskit_delivery_receipt', 'n_common', 'archive'),
  ('sys_opskit_webhook_receipt', 'n_common', 'archive'),
  ('sys_subject_contact', 'n_common', 'archive'),
  ('sys_subject_material_revision', 'n_common', 'archive'),
  ('sys_subject_material_workspace', 'n_common', 'archive'),
  ('sys_wallet_domain', 'n_common', 'archive'),
  ('sys_wallet_identity', 'n_common', 'archive');

DROP TEMPORARY TABLE IF EXISTS nb_ok_target_exists;
CREATE TEMPORARY TABLE nb_ok_target_exists (passed TINYINT NOT NULL, CONSTRAINT nb_ok_target_exists CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_target_exists SELECT EXISTS (SELECT 1 FROM information_schema.schemata WHERE schema_name = 'n_base');

-- nb_ok_target_empty：不过时下面这条会列出违例
SELECT table_name FROM information_schema.tables WHERE table_schema = 'n_base';
DROP TEMPORARY TABLE IF EXISTS nb_ok_target_empty;
CREATE TEMPORARY TABLE nb_ok_target_empty (passed TINYINT NOT NULL, CONSTRAINT nb_ok_target_empty CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_target_empty SELECT NOT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'n_base');

-- nb_ok_planned_tables_present：不过时下面这条会列出违例
SELECT p.src, p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = p.src AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE t.table_name IS NULL;
DROP TEMPORARY TABLE IF EXISTS nb_ok_planned_tables_present;
CREATE TEMPORARY TABLE nb_ok_planned_tables_present (passed TINYINT NOT NULL, CONSTRAINT nb_ok_planned_tables_present CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_planned_tables_present SELECT NOT EXISTS (SELECT p.src, p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = p.src AND t.table_name = p.tbl AND t.table_type = 'BASE TABLE' WHERE t.table_name IS NULL);

-- nb_ok_no_unplanned_tables：不过时下面这条会列出违例
SELECT t.table_schema, t.table_name, t.table_type FROM information_schema.tables t LEFT JOIN nb_plan p ON p.src = t.table_schema AND p.tbl = t.table_name WHERE t.table_schema IN ('n_platform', 'n_common') AND p.tbl IS NULL;
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_unplanned_tables;
CREATE TEMPORARY TABLE nb_ok_no_unplanned_tables (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_unplanned_tables CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_unplanned_tables SELECT NOT EXISTS (SELECT t.table_schema, t.table_name, t.table_type FROM information_schema.tables t LEFT JOIN nb_plan p ON p.src = t.table_schema AND p.tbl = t.table_name WHERE t.table_schema IN ('n_platform', 'n_common') AND p.tbl IS NULL);

-- nb_ok_no_triggers_on_sources：不过时下面这条会列出违例
SELECT g.trigger_schema, g.trigger_name, g.event_object_table FROM information_schema.triggers g JOIN nb_plan p ON p.src = g.event_object_schema AND p.tbl = g.event_object_table AND p.action = 'move' WHERE g.trigger_name NOT IN ('protect_pay_global_sequence');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_triggers_on_sources;
CREATE TEMPORARY TABLE nb_ok_no_triggers_on_sources (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_triggers_on_sources CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_triggers_on_sources SELECT NOT EXISTS (SELECT g.trigger_schema, g.trigger_name, g.event_object_table FROM information_schema.triggers g JOIN nb_plan p ON p.src = g.event_object_schema AND p.tbl = g.event_object_table AND p.action = 'move' WHERE g.trigger_name NOT IN ('protect_pay_global_sequence'));

-- nb_ok_carried_triggers_present：不过时下面这条会列出违例
SELECT x.name FROM (SELECT 'n_common' AS src, 'sys_sequence' AS tbl, 'protect_pay_global_sequence' AS name) x LEFT JOIN information_schema.triggers g ON g.event_object_schema = x.src AND g.event_object_table = x.tbl AND g.trigger_name = x.name WHERE g.trigger_name IS NULL;
DROP TEMPORARY TABLE IF EXISTS nb_ok_carried_triggers_present;
CREATE TEMPORARY TABLE nb_ok_carried_triggers_present (passed TINYINT NOT NULL, CONSTRAINT nb_ok_carried_triggers_present CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_carried_triggers_present SELECT NOT EXISTS (SELECT x.name FROM (SELECT 'n_common' AS src, 'sys_sequence' AS tbl, 'protect_pay_global_sequence' AS name) x LEFT JOIN information_schema.triggers g ON g.event_object_schema = x.src AND g.event_object_table = x.tbl AND g.trigger_name = x.name WHERE g.trigger_name IS NULL);

-- nb_ok_no_external_views：不过时下面这条会列出违例
SELECT table_schema, table_name FROM information_schema.views WHERE table_schema NOT IN ('n_platform', 'n_common') AND (view_definition LIKE '%n\_platform%' OR view_definition LIKE '%n\_common%');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_external_views;
CREATE TEMPORARY TABLE nb_ok_no_external_views (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_external_views CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_external_views SELECT NOT EXISTS (SELECT table_schema, table_name FROM information_schema.views WHERE table_schema NOT IN ('n_platform', 'n_common') AND (view_definition LIKE '%n\_platform%' OR view_definition LIKE '%n\_common%'));

-- nb_ok_no_external_routines：不过时下面这条会列出违例
SELECT routine_schema, routine_name FROM information_schema.routines WHERE routine_schema NOT IN ('n_platform', 'n_common') AND (routine_definition LIKE '%n\_platform%' OR routine_definition LIKE '%n\_common%');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_external_routines;
CREATE TEMPORARY TABLE nb_ok_no_external_routines (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_external_routines CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_external_routines SELECT NOT EXISTS (SELECT routine_schema, routine_name FROM information_schema.routines WHERE routine_schema NOT IN ('n_platform', 'n_common') AND (routine_definition LIKE '%n\_platform%' OR routine_definition LIKE '%n\_common%'));

-- nb_ok_no_external_triggers：不过时下面这条会列出违例
SELECT trigger_schema, trigger_name FROM information_schema.triggers WHERE trigger_schema NOT IN ('n_platform', 'n_common') AND (action_statement LIKE '%n\_platform%' OR action_statement LIKE '%n\_common%');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_external_triggers;
CREATE TEMPORARY TABLE nb_ok_no_external_triggers (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_external_triggers CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_external_triggers SELECT NOT EXISTS (SELECT trigger_schema, trigger_name FROM information_schema.triggers WHERE trigger_schema NOT IN ('n_platform', 'n_common') AND (action_statement LIKE '%n\_platform%' OR action_statement LIKE '%n\_common%'));

-- nb_ok_no_external_events：不过时下面这条会列出违例
SELECT event_schema, event_name FROM information_schema.events WHERE event_schema NOT IN ('n_platform', 'n_common') AND (event_definition LIKE '%n\_platform%' OR event_definition LIKE '%n\_common%');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_external_events;
CREATE TEMPORARY TABLE nb_ok_no_external_events (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_external_events CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_external_events SELECT NOT EXISTS (SELECT event_schema, event_name FROM information_schema.events WHERE event_schema NOT IN ('n_platform', 'n_common') AND (event_definition LIKE '%n\_platform%' OR event_definition LIKE '%n\_common%'));

DROP TEMPORARY TABLE IF EXISTS nb_ok_common_event_consumed_empty;
CREATE TEMPORARY TABLE nb_ok_common_event_consumed_empty (passed TINYINT NOT NULL, CONSTRAINT nb_ok_common_event_consumed_empty CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_common_event_consumed_empty SELECT NOT EXISTS (SELECT 1 FROM `n_common`.`sys_event_consumed`);

DROP TEMPORARY TABLE IF EXISTS nb_rows_before;
CREATE TEMPORARY TABLE nb_rows_before (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;
INSERT INTO nb_rows_before (tbl, n)
SELECT 'agr_agreement_consent' AS tbl, COUNT(*) AS n FROM `n_platform`.`agr_agreement_consent`
UNION ALL SELECT 'agr_agreement_version' AS tbl, COUNT(*) AS n FROM `n_platform`.`agr_agreement_version`
UNION ALL SELECT 'auth_ticket' AS tbl, COUNT(*) AS n FROM `n_platform`.`auth_ticket`
UNION ALL SELECT 'mch_account' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_account`
UNION ALL SELECT 'mch_attendance' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_attendance`
UNION ALL SELECT 'mch_brand' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_brand`
UNION ALL SELECT 'mch_brand_store_binding' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_brand_store_binding`
UNION ALL SELECT 'mch_category_license' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_category_license`
UNION ALL SELECT 'mch_entity' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_entity`
UNION ALL SELECT 'mch_grant' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_grant`
UNION ALL SELECT 'mch_group' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_group`
UNION ALL SELECT 'mch_hq_release' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_hq_release`
UNION ALL SELECT 'mch_hq_release_store' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_hq_release_store`
UNION ALL SELECT 'mch_login_log' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_login_log`
UNION ALL SELECT 'mch_personnel' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_personnel`
UNION ALL SELECT 'mch_personnel_position' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_personnel_position`
UNION ALL SELECT 'mch_personnel_store' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_personnel_store`
UNION ALL SELECT 'mch_pos_staff_pin' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_pos_staff_pin`
UNION ALL SELECT 'mch_qualification' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_qualification`
UNION ALL SELECT 'mch_role' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_role`
UNION ALL SELECT 'mch_role_point' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_role_point`
UNION ALL SELECT 'mch_session' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_session`
UNION ALL SELECT 'mch_settlement_designation' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_settlement_designation`
UNION ALL SELECT 'mch_store' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store`
UNION ALL SELECT 'mch_store_code' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_code`
UNION ALL SELECT 'mch_store_end_grant' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_end_grant`
UNION ALL SELECT 'mch_store_fulfillment' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_fulfillment`
UNION ALL SELECT 'mch_store_service_area' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_service_area`
UNION ALL SELECT 'mch_store_setting' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_setting`
UNION ALL SELECT 'mch_trusted_device' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_trusted_device`
UNION ALL SELECT 'ops_login_log' AS tbl, COUNT(*) AS n FROM `n_platform`.`ops_login_log`
UNION ALL SELECT 'ops_session' AS tbl, COUNT(*) AS n FROM `n_platform`.`ops_session`
UNION ALL SELECT 'ops_staff' AS tbl, COUNT(*) AS n FROM `n_platform`.`ops_staff`
UNION ALL SELECT 'usr_account' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_account`
UNION ALL SELECT 'usr_guest_session' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_guest_session`
UNION ALL SELECT 'usr_identity' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_identity`
UNION ALL SELECT 'usr_login_log' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_login_log`
UNION ALL SELECT 'usr_person' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_person`
UNION ALL SELECT 'usr_session' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_session`
UNION ALL SELECT 'sys_api_resource' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_api_resource`
UNION ALL SELECT 'sys_api_resource_point' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_api_resource_point`
UNION ALL SELECT 'sys_approval' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_approval`
UNION ALL SELECT 'sys_audit_log' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_audit_log`
UNION ALL SELECT 'sys_dict_item' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_dict_item`
UNION ALL SELECT 'sys_document_number' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_document_number`
UNION ALL SELECT 'sys_function' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_function`
UNION ALL SELECT 'sys_function_point' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_function_point`
UNION ALL SELECT 'sys_grant' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_grant`
UNION ALL SELECT 'sys_open_app' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_open_app`
UNION ALL SELECT 'sys_open_app_grant' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_open_app_grant`
UNION ALL SELECT 'sys_outbox' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_outbox`
UNION ALL SELECT 'sys_outbox_attempt' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_outbox_attempt`
UNION ALL SELECT 'sys_outbox_delivery' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_outbox_delivery`
UNION ALL SELECT 'sys_outbox_operation' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_outbox_operation`
UNION ALL SELECT 'sys_outbox_stream' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_outbox_stream`
UNION ALL SELECT 'sys_role' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_role`
UNION ALL SELECT 'sys_role_point' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_role_point`
UNION ALL SELECT 'sys_sequence' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_sequence`
UNION ALL SELECT 'sys_setting' AS tbl, COUNT(*) AS n FROM `n_common`.`sys_setting`
UNION ALL SELECT 'sys_event_consumed' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_event_consumed`
UNION ALL SELECT 'commerce_event_inbox' AS tbl, COUNT(*) AS n FROM `n_platform`.`commerce_event_inbox`
UNION ALL SELECT 'commerce_outbox' AS tbl, COUNT(*) AS n FROM `n_platform`.`commerce_outbox`
UNION ALL SELECT 'mall_catalog_change' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_catalog_change`
UNION ALL SELECT 'mall_category' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_category`
UNION ALL SELECT 'mall_end_entitlement' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_end_entitlement`
UNION ALL SELECT 'mall_product' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_product`
UNION ALL SELECT 'mall_sku' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_sku`
UNION ALL SELECT 'mall_sku_component' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_sku_component`
UNION ALL SELECT 'mall_sku_version' AS tbl, COUNT(*) AS n FROM `n_platform`.`mall_sku_version`
UNION ALL SELECT 'mch_brand_financial_change' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_brand_financial_change`
UNION ALL SELECT 'mch_end_schedule_event' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_end_schedule_event`
UNION ALL SELECT 'mch_entity_apply' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_entity_apply`
UNION ALL SELECT 'mch_entity_plan' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_entity_plan`
UNION ALL SELECT 'mch_operating_entity' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_operating_entity`
UNION ALL SELECT 'mch_service_area' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_service_area`
UNION ALL SELECT 'mch_service_area_cell' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_service_area_cell`
UNION ALL SELECT 'mch_store_opening_request' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_store_opening_request`
UNION ALL SELECT 'mch_subscription_account' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_account`
UNION ALL SELECT 'mch_subscription_conversion' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_conversion`
UNION ALL SELECT 'mch_subscription_conversion_item' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_conversion_item`
UNION ALL SELECT 'mch_subscription_credit_account' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_credit_account`
UNION ALL SELECT 'mch_subscription_credit_ledger' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_credit_ledger`
UNION ALL SELECT 'mch_subscription_credit_lot' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_credit_lot`
UNION ALL SELECT 'mch_subscription_migration_map' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_migration_map`
UNION ALL SELECT 'mch_subscription_period' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_period`
UNION ALL SELECT 'mch_subscription_reservation' AS tbl, COUNT(*) AS n FROM `n_platform`.`mch_subscription_reservation`
UNION ALL SELECT 'mkt_coupon' AS tbl, COUNT(*) AS n FROM `n_platform`.`mkt_coupon`
UNION ALL SELECT 'payment_collection_receipt' AS tbl, COUNT(*) AS n FROM `n_platform`.`payment_collection_receipt`
UNION ALL SELECT 'payment_collection_source' AS tbl, COUNT(*) AS n FROM `n_platform`.`payment_collection_source`
UNION ALL SELECT 'sys_app_version' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_app_version`
UNION ALL SELECT 'sys_auth_captcha_rate' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_auth_captcha_rate`
UNION ALL SELECT 'sys_auth_captcha_state' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_auth_captcha_state`
UNION ALL SELECT 'sys_idempotent' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_idempotent`
UNION ALL SELECT 'sys_industry_plan' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_industry_plan`
UNION ALL SELECT 'sys_merchant_plan_def' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_merchant_plan_def`
UNION ALL SELECT 'sys_plan_version_end' AS tbl, COUNT(*) AS n FROM `n_platform`.`sys_plan_version_end`
UNION ALL SELECT 'usr_store_favorite' AS tbl, COUNT(*) AS n FROM `n_platform`.`usr_store_favorite`;

DROP TRIGGER `n_common`.`protect_pay_global_sequence`;

RENAME TABLE
  `n_platform`.`agr_agreement_consent` TO `n_base`.`agr_agreement_consent`,
  `n_platform`.`agr_agreement_version` TO `n_base`.`agr_agreement_version`,
  `n_platform`.`auth_ticket` TO `n_base`.`auth_ticket`,
  `n_platform`.`mch_account` TO `n_base`.`mch_account`,
  `n_platform`.`mch_attendance` TO `n_base`.`mch_attendance`,
  `n_platform`.`mch_brand` TO `n_base`.`mch_brand`,
  `n_platform`.`mch_brand_store_binding` TO `n_base`.`mch_brand_store_binding`,
  `n_platform`.`mch_category_license` TO `n_base`.`mch_category_license`,
  `n_platform`.`mch_entity` TO `n_base`.`mch_entity`,
  `n_platform`.`mch_grant` TO `n_base`.`mch_grant`,
  `n_platform`.`mch_group` TO `n_base`.`mch_group`,
  `n_platform`.`mch_hq_release` TO `n_base`.`mch_hq_release`,
  `n_platform`.`mch_hq_release_store` TO `n_base`.`mch_hq_release_store`,
  `n_platform`.`mch_login_log` TO `n_base`.`mch_login_log`,
  `n_platform`.`mch_personnel` TO `n_base`.`mch_personnel`,
  `n_platform`.`mch_personnel_position` TO `n_base`.`mch_personnel_position`,
  `n_platform`.`mch_personnel_store` TO `n_base`.`mch_personnel_store`,
  `n_platform`.`mch_pos_staff_pin` TO `n_base`.`mch_pos_staff_pin`,
  `n_platform`.`mch_qualification` TO `n_base`.`mch_qualification`,
  `n_platform`.`mch_role` TO `n_base`.`mch_role`,
  `n_platform`.`mch_role_point` TO `n_base`.`mch_role_point`,
  `n_platform`.`mch_session` TO `n_base`.`mch_session`,
  `n_platform`.`mch_settlement_designation` TO `n_base`.`mch_settlement_designation`,
  `n_platform`.`mch_store` TO `n_base`.`mch_store`,
  `n_platform`.`mch_store_code` TO `n_base`.`mch_store_code`,
  `n_platform`.`mch_store_end_grant` TO `n_base`.`mch_store_end_grant`,
  `n_platform`.`mch_store_fulfillment` TO `n_base`.`mch_store_fulfillment`,
  `n_platform`.`mch_store_service_area` TO `n_base`.`mch_store_service_area`,
  `n_platform`.`mch_store_setting` TO `n_base`.`mch_store_setting`,
  `n_platform`.`mch_trusted_device` TO `n_base`.`mch_trusted_device`,
  `n_platform`.`ops_login_log` TO `n_base`.`ops_login_log`,
  `n_platform`.`ops_session` TO `n_base`.`ops_session`,
  `n_platform`.`ops_staff` TO `n_base`.`ops_staff`,
  `n_platform`.`usr_account` TO `n_base`.`usr_account`,
  `n_platform`.`usr_guest_session` TO `n_base`.`usr_guest_session`,
  `n_platform`.`usr_identity` TO `n_base`.`usr_identity`,
  `n_platform`.`usr_login_log` TO `n_base`.`usr_login_log`,
  `n_platform`.`usr_person` TO `n_base`.`usr_person`,
  `n_platform`.`usr_session` TO `n_base`.`usr_session`,
  `n_common`.`sys_api_resource` TO `n_base`.`sys_api_resource`,
  `n_common`.`sys_api_resource_point` TO `n_base`.`sys_api_resource_point`,
  `n_common`.`sys_approval` TO `n_base`.`sys_approval`,
  `n_common`.`sys_audit_log` TO `n_base`.`sys_audit_log`,
  `n_common`.`sys_dict_item` TO `n_base`.`sys_dict_item`,
  `n_common`.`sys_document_number` TO `n_base`.`sys_document_number`,
  `n_common`.`sys_function` TO `n_base`.`sys_function`,
  `n_common`.`sys_function_point` TO `n_base`.`sys_function_point`,
  `n_common`.`sys_grant` TO `n_base`.`sys_grant`,
  `n_common`.`sys_open_app` TO `n_base`.`sys_open_app`,
  `n_common`.`sys_open_app_grant` TO `n_base`.`sys_open_app_grant`,
  `n_common`.`sys_outbox` TO `n_base`.`sys_outbox`,
  `n_common`.`sys_outbox_attempt` TO `n_base`.`sys_outbox_attempt`,
  `n_common`.`sys_outbox_delivery` TO `n_base`.`sys_outbox_delivery`,
  `n_common`.`sys_outbox_operation` TO `n_base`.`sys_outbox_operation`,
  `n_common`.`sys_outbox_stream` TO `n_base`.`sys_outbox_stream`,
  `n_common`.`sys_role` TO `n_base`.`sys_role`,
  `n_common`.`sys_role_point` TO `n_base`.`sys_role_point`,
  `n_common`.`sys_sequence` TO `n_base`.`sys_sequence`,
  `n_common`.`sys_setting` TO `n_base`.`sys_setting`,
  `n_platform`.`sys_event_consumed` TO `n_base`.`sys_event_consumed`,
  `n_platform`.`commerce_event_inbox` TO `n_base`.`commerce_event_inbox`,
  `n_platform`.`commerce_outbox` TO `n_base`.`commerce_outbox`,
  `n_platform`.`mall_catalog_change` TO `n_base`.`mall_catalog_change`,
  `n_platform`.`mall_category` TO `n_base`.`mall_category`,
  `n_platform`.`mall_end_entitlement` TO `n_base`.`mall_end_entitlement`,
  `n_platform`.`mall_product` TO `n_base`.`mall_product`,
  `n_platform`.`mall_sku` TO `n_base`.`mall_sku`,
  `n_platform`.`mall_sku_component` TO `n_base`.`mall_sku_component`,
  `n_platform`.`mall_sku_version` TO `n_base`.`mall_sku_version`,
  `n_platform`.`mch_brand_financial_change` TO `n_base`.`mch_brand_financial_change`,
  `n_platform`.`mch_end_schedule_event` TO `n_base`.`mch_end_schedule_event`,
  `n_platform`.`mch_entity_apply` TO `n_base`.`mch_entity_apply`,
  `n_platform`.`mch_entity_plan` TO `n_base`.`mch_entity_plan`,
  `n_platform`.`mch_operating_entity` TO `n_base`.`mch_operating_entity`,
  `n_platform`.`mch_service_area` TO `n_base`.`mch_service_area`,
  `n_platform`.`mch_service_area_cell` TO `n_base`.`mch_service_area_cell`,
  `n_platform`.`mch_store_opening_request` TO `n_base`.`mch_store_opening_request`,
  `n_platform`.`mch_subscription_account` TO `n_base`.`mch_subscription_account`,
  `n_platform`.`mch_subscription_conversion` TO `n_base`.`mch_subscription_conversion`,
  `n_platform`.`mch_subscription_conversion_item` TO `n_base`.`mch_subscription_conversion_item`,
  `n_platform`.`mch_subscription_credit_account` TO `n_base`.`mch_subscription_credit_account`,
  `n_platform`.`mch_subscription_credit_ledger` TO `n_base`.`mch_subscription_credit_ledger`,
  `n_platform`.`mch_subscription_credit_lot` TO `n_base`.`mch_subscription_credit_lot`,
  `n_platform`.`mch_subscription_migration_map` TO `n_base`.`mch_subscription_migration_map`,
  `n_platform`.`mch_subscription_period` TO `n_base`.`mch_subscription_period`,
  `n_platform`.`mch_subscription_reservation` TO `n_base`.`mch_subscription_reservation`,
  `n_platform`.`mkt_coupon` TO `n_base`.`mkt_coupon`,
  `n_platform`.`payment_collection_receipt` TO `n_base`.`payment_collection_receipt`,
  `n_platform`.`payment_collection_source` TO `n_base`.`payment_collection_source`,
  `n_platform`.`sys_app_version` TO `n_base`.`sys_app_version`,
  `n_platform`.`sys_auth_captcha_rate` TO `n_base`.`sys_auth_captcha_rate`,
  `n_platform`.`sys_auth_captcha_state` TO `n_base`.`sys_auth_captcha_state`,
  `n_platform`.`sys_idempotent` TO `n_base`.`sys_idempotent`,
  `n_platform`.`sys_industry_plan` TO `n_base`.`sys_industry_plan`,
  `n_platform`.`sys_merchant_plan_def` TO `n_base`.`sys_merchant_plan_def`,
  `n_platform`.`sys_plan_version_end` TO `n_base`.`sys_plan_version_end`,
  `n_platform`.`usr_store_favorite` TO `n_base`.`usr_store_favorite`;

DELIMITER $$
CREATE TRIGGER `n_base`.`protect_pay_global_sequence` BEFORE UPDATE ON `n_base`.`sys_sequence` FOR EACH ROW
BEGIN
  IF OLD.tenant_no IS NULL AND OLD.scope_kind IS NULL AND OLD.scope_no IS NULL
     AND (BINARY OLD.seq_name='PAY_ORDER_NO' OR LEFT(BINARY OLD.seq_name,18)='PLATFORM_MERCHANT:')
     AND (NEW.next_value IS NULL OR NEW.next_value < OLD.next_value
          OR NOT (BINARY NEW.seq_name <=> BINARY OLD.seq_name) OR NEW.id <> OLD.id
          OR NEW.tenant_no IS NOT NULL OR NEW.scope_kind IS NOT NULL OR NEW.scope_no IS NOT NULL) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Payment number ranges cannot be released or reclassified';
  END IF;
END$$
DELIMITER ;

DROP TEMPORARY TABLE IF EXISTS nb_rows_after;
CREATE TEMPORARY TABLE nb_rows_after (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;
INSERT INTO nb_rows_after (tbl, n)
SELECT 'agr_agreement_consent' AS tbl, COUNT(*) AS n FROM `n_base`.`agr_agreement_consent`
UNION ALL SELECT 'agr_agreement_version' AS tbl, COUNT(*) AS n FROM `n_base`.`agr_agreement_version`
UNION ALL SELECT 'auth_ticket' AS tbl, COUNT(*) AS n FROM `n_base`.`auth_ticket`
UNION ALL SELECT 'mch_account' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_account`
UNION ALL SELECT 'mch_attendance' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_attendance`
UNION ALL SELECT 'mch_brand' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_brand`
UNION ALL SELECT 'mch_brand_store_binding' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_brand_store_binding`
UNION ALL SELECT 'mch_category_license' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_category_license`
UNION ALL SELECT 'mch_entity' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_entity`
UNION ALL SELECT 'mch_grant' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_grant`
UNION ALL SELECT 'mch_group' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_group`
UNION ALL SELECT 'mch_hq_release' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_hq_release`
UNION ALL SELECT 'mch_hq_release_store' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_hq_release_store`
UNION ALL SELECT 'mch_login_log' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_login_log`
UNION ALL SELECT 'mch_personnel' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_personnel`
UNION ALL SELECT 'mch_personnel_position' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_personnel_position`
UNION ALL SELECT 'mch_personnel_store' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_personnel_store`
UNION ALL SELECT 'mch_pos_staff_pin' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_pos_staff_pin`
UNION ALL SELECT 'mch_qualification' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_qualification`
UNION ALL SELECT 'mch_role' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_role`
UNION ALL SELECT 'mch_role_point' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_role_point`
UNION ALL SELECT 'mch_session' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_session`
UNION ALL SELECT 'mch_settlement_designation' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_settlement_designation`
UNION ALL SELECT 'mch_store' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store`
UNION ALL SELECT 'mch_store_code' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_code`
UNION ALL SELECT 'mch_store_end_grant' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_end_grant`
UNION ALL SELECT 'mch_store_fulfillment' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_fulfillment`
UNION ALL SELECT 'mch_store_service_area' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_service_area`
UNION ALL SELECT 'mch_store_setting' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_setting`
UNION ALL SELECT 'mch_trusted_device' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_trusted_device`
UNION ALL SELECT 'ops_login_log' AS tbl, COUNT(*) AS n FROM `n_base`.`ops_login_log`
UNION ALL SELECT 'ops_session' AS tbl, COUNT(*) AS n FROM `n_base`.`ops_session`
UNION ALL SELECT 'ops_staff' AS tbl, COUNT(*) AS n FROM `n_base`.`ops_staff`
UNION ALL SELECT 'usr_account' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_account`
UNION ALL SELECT 'usr_guest_session' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_guest_session`
UNION ALL SELECT 'usr_identity' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_identity`
UNION ALL SELECT 'usr_login_log' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_login_log`
UNION ALL SELECT 'usr_person' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_person`
UNION ALL SELECT 'usr_session' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_session`
UNION ALL SELECT 'sys_api_resource' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_api_resource`
UNION ALL SELECT 'sys_api_resource_point' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_api_resource_point`
UNION ALL SELECT 'sys_approval' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_approval`
UNION ALL SELECT 'sys_audit_log' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_audit_log`
UNION ALL SELECT 'sys_dict_item' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_dict_item`
UNION ALL SELECT 'sys_document_number' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_document_number`
UNION ALL SELECT 'sys_function' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_function`
UNION ALL SELECT 'sys_function_point' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_function_point`
UNION ALL SELECT 'sys_grant' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_grant`
UNION ALL SELECT 'sys_open_app' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_open_app`
UNION ALL SELECT 'sys_open_app_grant' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_open_app_grant`
UNION ALL SELECT 'sys_outbox' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_outbox`
UNION ALL SELECT 'sys_outbox_attempt' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_outbox_attempt`
UNION ALL SELECT 'sys_outbox_delivery' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_outbox_delivery`
UNION ALL SELECT 'sys_outbox_operation' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_outbox_operation`
UNION ALL SELECT 'sys_outbox_stream' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_outbox_stream`
UNION ALL SELECT 'sys_role' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_role`
UNION ALL SELECT 'sys_role_point' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_role_point`
UNION ALL SELECT 'sys_sequence' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_sequence`
UNION ALL SELECT 'sys_setting' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_setting`
UNION ALL SELECT 'sys_event_consumed' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_event_consumed`
UNION ALL SELECT 'commerce_event_inbox' AS tbl, COUNT(*) AS n FROM `n_base`.`commerce_event_inbox`
UNION ALL SELECT 'commerce_outbox' AS tbl, COUNT(*) AS n FROM `n_base`.`commerce_outbox`
UNION ALL SELECT 'mall_catalog_change' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_catalog_change`
UNION ALL SELECT 'mall_category' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_category`
UNION ALL SELECT 'mall_end_entitlement' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_end_entitlement`
UNION ALL SELECT 'mall_product' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_product`
UNION ALL SELECT 'mall_sku' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_sku`
UNION ALL SELECT 'mall_sku_component' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_sku_component`
UNION ALL SELECT 'mall_sku_version' AS tbl, COUNT(*) AS n FROM `n_base`.`mall_sku_version`
UNION ALL SELECT 'mch_brand_financial_change' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_brand_financial_change`
UNION ALL SELECT 'mch_end_schedule_event' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_end_schedule_event`
UNION ALL SELECT 'mch_entity_apply' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_entity_apply`
UNION ALL SELECT 'mch_entity_plan' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_entity_plan`
UNION ALL SELECT 'mch_operating_entity' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_operating_entity`
UNION ALL SELECT 'mch_service_area' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_service_area`
UNION ALL SELECT 'mch_service_area_cell' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_service_area_cell`
UNION ALL SELECT 'mch_store_opening_request' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_store_opening_request`
UNION ALL SELECT 'mch_subscription_account' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_account`
UNION ALL SELECT 'mch_subscription_conversion' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_conversion`
UNION ALL SELECT 'mch_subscription_conversion_item' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_conversion_item`
UNION ALL SELECT 'mch_subscription_credit_account' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_credit_account`
UNION ALL SELECT 'mch_subscription_credit_ledger' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_credit_ledger`
UNION ALL SELECT 'mch_subscription_credit_lot' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_credit_lot`
UNION ALL SELECT 'mch_subscription_migration_map' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_migration_map`
UNION ALL SELECT 'mch_subscription_period' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_period`
UNION ALL SELECT 'mch_subscription_reservation' AS tbl, COUNT(*) AS n FROM `n_base`.`mch_subscription_reservation`
UNION ALL SELECT 'mkt_coupon' AS tbl, COUNT(*) AS n FROM `n_base`.`mkt_coupon`
UNION ALL SELECT 'payment_collection_receipt' AS tbl, COUNT(*) AS n FROM `n_base`.`payment_collection_receipt`
UNION ALL SELECT 'payment_collection_source' AS tbl, COUNT(*) AS n FROM `n_base`.`payment_collection_source`
UNION ALL SELECT 'sys_app_version' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_app_version`
UNION ALL SELECT 'sys_auth_captcha_rate' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_auth_captcha_rate`
UNION ALL SELECT 'sys_auth_captcha_state' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_auth_captcha_state`
UNION ALL SELECT 'sys_idempotent' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_idempotent`
UNION ALL SELECT 'sys_industry_plan' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_industry_plan`
UNION ALL SELECT 'sys_merchant_plan_def' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_merchant_plan_def`
UNION ALL SELECT 'sys_plan_version_end' AS tbl, COUNT(*) AS n FROM `n_base`.`sys_plan_version_end`
UNION ALL SELECT 'usr_store_favorite' AS tbl, COUNT(*) AS n FROM `n_base`.`usr_store_favorite`;

-- nb_ok_rows_unchanged：不过时下面这条会列出违例
SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n;
DROP TEMPORARY TABLE IF EXISTS nb_ok_rows_unchanged;
CREATE TEMPORARY TABLE nb_ok_rows_unchanged (passed TINYINT NOT NULL, CONSTRAINT nb_ok_rows_unchanged CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_rows_unchanged SELECT NOT EXISTS (SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n);

DROP TEMPORARY TABLE IF EXISTS nb_ok_rows_unchanged_total;
CREATE TEMPORARY TABLE nb_ok_rows_unchanged_total (passed TINYINT NOT NULL, CONSTRAINT nb_ok_rows_unchanged_total CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_rows_unchanged_total SELECT (SELECT COUNT(*) FROM nb_rows_after) = 97;

SELECT 'moved' AS result, COUNT(*) AS tables FROM nb_rows_after;
