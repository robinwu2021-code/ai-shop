-- 由 gen.py 从 tables.tsv 生成，不要手改。回退：n_base 的表原样搬回 n_platform、n_common。
-- 前提：所有连 n_base 的应用已停；n_base 里没有清单外的新表（有就先人工处理）。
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

-- nb_ok_base_has_all_moved：不过时下面这条会列出违例
SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_base' AND t.table_name = p.tbl WHERE p.action = 'move' AND t.table_name IS NULL;
DROP TEMPORARY TABLE IF EXISTS nb_ok_base_has_all_moved;
CREATE TEMPORARY TABLE nb_ok_base_has_all_moved (passed TINYINT NOT NULL, CONSTRAINT nb_ok_base_has_all_moved CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_base_has_all_moved SELECT NOT EXISTS (SELECT p.tbl FROM nb_plan p LEFT JOIN information_schema.tables t ON t.table_schema = 'n_base' AND t.table_name = p.tbl WHERE p.action = 'move' AND t.table_name IS NULL);

-- nb_ok_base_has_no_strays：不过时下面这条会列出违例
SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action = 'move' WHERE t.table_schema = 'n_base' AND p.tbl IS NULL;
DROP TEMPORARY TABLE IF EXISTS nb_ok_base_has_no_strays;
CREATE TEMPORARY TABLE nb_ok_base_has_no_strays (passed TINYINT NOT NULL, CONSTRAINT nb_ok_base_has_no_strays CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_base_has_no_strays SELECT NOT EXISTS (SELECT t.table_name FROM information_schema.tables t LEFT JOIN nb_plan p ON p.tbl = t.table_name AND p.action = 'move' WHERE t.table_schema = 'n_base' AND p.tbl IS NULL);

-- nb_ok_sources_free：不过时下面这条会列出违例
SELECT p.src, p.tbl FROM nb_plan p JOIN information_schema.tables t ON t.table_schema = p.src AND t.table_name = p.tbl WHERE p.action = 'move';
DROP TEMPORARY TABLE IF EXISTS nb_ok_sources_free;
CREATE TEMPORARY TABLE nb_ok_sources_free (passed TINYINT NOT NULL, CONSTRAINT nb_ok_sources_free CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_sources_free SELECT NOT EXISTS (SELECT p.src, p.tbl FROM nb_plan p JOIN information_schema.tables t ON t.table_schema = p.src AND t.table_name = p.tbl WHERE p.action = 'move');

-- nb_ok_no_triggers_on_base：不过时下面这条会列出违例
SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = 'n_base' AND trigger_name NOT IN ('protect_pay_global_sequence');
DROP TEMPORARY TABLE IF EXISTS nb_ok_no_triggers_on_base;
CREATE TEMPORARY TABLE nb_ok_no_triggers_on_base (passed TINYINT NOT NULL, CONSTRAINT nb_ok_no_triggers_on_base CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_no_triggers_on_base SELECT NOT EXISTS (SELECT trigger_name FROM information_schema.triggers WHERE event_object_schema = 'n_base' AND trigger_name NOT IN ('protect_pay_global_sequence'));

DROP TEMPORARY TABLE IF EXISTS nb_rows_before;
CREATE TEMPORARY TABLE nb_rows_before (tbl VARCHAR(64) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;
INSERT INTO nb_rows_before (tbl, n)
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

DROP TRIGGER `n_base`.`protect_pay_global_sequence`;

RENAME TABLE
  `n_base`.`agr_agreement_consent` TO `n_platform`.`agr_agreement_consent`,
  `n_base`.`agr_agreement_version` TO `n_platform`.`agr_agreement_version`,
  `n_base`.`auth_ticket` TO `n_platform`.`auth_ticket`,
  `n_base`.`mch_account` TO `n_platform`.`mch_account`,
  `n_base`.`mch_attendance` TO `n_platform`.`mch_attendance`,
  `n_base`.`mch_brand` TO `n_platform`.`mch_brand`,
  `n_base`.`mch_brand_store_binding` TO `n_platform`.`mch_brand_store_binding`,
  `n_base`.`mch_category_license` TO `n_platform`.`mch_category_license`,
  `n_base`.`mch_entity` TO `n_platform`.`mch_entity`,
  `n_base`.`mch_grant` TO `n_platform`.`mch_grant`,
  `n_base`.`mch_group` TO `n_platform`.`mch_group`,
  `n_base`.`mch_hq_release` TO `n_platform`.`mch_hq_release`,
  `n_base`.`mch_hq_release_store` TO `n_platform`.`mch_hq_release_store`,
  `n_base`.`mch_login_log` TO `n_platform`.`mch_login_log`,
  `n_base`.`mch_personnel` TO `n_platform`.`mch_personnel`,
  `n_base`.`mch_personnel_position` TO `n_platform`.`mch_personnel_position`,
  `n_base`.`mch_personnel_store` TO `n_platform`.`mch_personnel_store`,
  `n_base`.`mch_pos_staff_pin` TO `n_platform`.`mch_pos_staff_pin`,
  `n_base`.`mch_qualification` TO `n_platform`.`mch_qualification`,
  `n_base`.`mch_role` TO `n_platform`.`mch_role`,
  `n_base`.`mch_role_point` TO `n_platform`.`mch_role_point`,
  `n_base`.`mch_session` TO `n_platform`.`mch_session`,
  `n_base`.`mch_settlement_designation` TO `n_platform`.`mch_settlement_designation`,
  `n_base`.`mch_store` TO `n_platform`.`mch_store`,
  `n_base`.`mch_store_code` TO `n_platform`.`mch_store_code`,
  `n_base`.`mch_store_end_grant` TO `n_platform`.`mch_store_end_grant`,
  `n_base`.`mch_store_fulfillment` TO `n_platform`.`mch_store_fulfillment`,
  `n_base`.`mch_store_service_area` TO `n_platform`.`mch_store_service_area`,
  `n_base`.`mch_store_setting` TO `n_platform`.`mch_store_setting`,
  `n_base`.`mch_trusted_device` TO `n_platform`.`mch_trusted_device`,
  `n_base`.`ops_login_log` TO `n_platform`.`ops_login_log`,
  `n_base`.`ops_session` TO `n_platform`.`ops_session`,
  `n_base`.`ops_staff` TO `n_platform`.`ops_staff`,
  `n_base`.`usr_account` TO `n_platform`.`usr_account`,
  `n_base`.`usr_guest_session` TO `n_platform`.`usr_guest_session`,
  `n_base`.`usr_identity` TO `n_platform`.`usr_identity`,
  `n_base`.`usr_login_log` TO `n_platform`.`usr_login_log`,
  `n_base`.`usr_person` TO `n_platform`.`usr_person`,
  `n_base`.`usr_session` TO `n_platform`.`usr_session`,
  `n_base`.`sys_api_resource` TO `n_common`.`sys_api_resource`,
  `n_base`.`sys_api_resource_point` TO `n_common`.`sys_api_resource_point`,
  `n_base`.`sys_approval` TO `n_common`.`sys_approval`,
  `n_base`.`sys_audit_log` TO `n_common`.`sys_audit_log`,
  `n_base`.`sys_dict_item` TO `n_common`.`sys_dict_item`,
  `n_base`.`sys_document_number` TO `n_common`.`sys_document_number`,
  `n_base`.`sys_function` TO `n_common`.`sys_function`,
  `n_base`.`sys_function_point` TO `n_common`.`sys_function_point`,
  `n_base`.`sys_grant` TO `n_common`.`sys_grant`,
  `n_base`.`sys_open_app` TO `n_common`.`sys_open_app`,
  `n_base`.`sys_open_app_grant` TO `n_common`.`sys_open_app_grant`,
  `n_base`.`sys_outbox` TO `n_common`.`sys_outbox`,
  `n_base`.`sys_outbox_attempt` TO `n_common`.`sys_outbox_attempt`,
  `n_base`.`sys_outbox_delivery` TO `n_common`.`sys_outbox_delivery`,
  `n_base`.`sys_outbox_operation` TO `n_common`.`sys_outbox_operation`,
  `n_base`.`sys_outbox_stream` TO `n_common`.`sys_outbox_stream`,
  `n_base`.`sys_role` TO `n_common`.`sys_role`,
  `n_base`.`sys_role_point` TO `n_common`.`sys_role_point`,
  `n_base`.`sys_sequence` TO `n_common`.`sys_sequence`,
  `n_base`.`sys_setting` TO `n_common`.`sys_setting`,
  `n_base`.`sys_event_consumed` TO `n_platform`.`sys_event_consumed`,
  `n_base`.`commerce_event_inbox` TO `n_platform`.`commerce_event_inbox`,
  `n_base`.`commerce_outbox` TO `n_platform`.`commerce_outbox`,
  `n_base`.`mall_catalog_change` TO `n_platform`.`mall_catalog_change`,
  `n_base`.`mall_category` TO `n_platform`.`mall_category`,
  `n_base`.`mall_end_entitlement` TO `n_platform`.`mall_end_entitlement`,
  `n_base`.`mall_product` TO `n_platform`.`mall_product`,
  `n_base`.`mall_sku` TO `n_platform`.`mall_sku`,
  `n_base`.`mall_sku_component` TO `n_platform`.`mall_sku_component`,
  `n_base`.`mall_sku_version` TO `n_platform`.`mall_sku_version`,
  `n_base`.`mch_brand_financial_change` TO `n_platform`.`mch_brand_financial_change`,
  `n_base`.`mch_end_schedule_event` TO `n_platform`.`mch_end_schedule_event`,
  `n_base`.`mch_entity_apply` TO `n_platform`.`mch_entity_apply`,
  `n_base`.`mch_entity_plan` TO `n_platform`.`mch_entity_plan`,
  `n_base`.`mch_operating_entity` TO `n_platform`.`mch_operating_entity`,
  `n_base`.`mch_service_area` TO `n_platform`.`mch_service_area`,
  `n_base`.`mch_service_area_cell` TO `n_platform`.`mch_service_area_cell`,
  `n_base`.`mch_store_opening_request` TO `n_platform`.`mch_store_opening_request`,
  `n_base`.`mch_subscription_account` TO `n_platform`.`mch_subscription_account`,
  `n_base`.`mch_subscription_conversion` TO `n_platform`.`mch_subscription_conversion`,
  `n_base`.`mch_subscription_conversion_item` TO `n_platform`.`mch_subscription_conversion_item`,
  `n_base`.`mch_subscription_credit_account` TO `n_platform`.`mch_subscription_credit_account`,
  `n_base`.`mch_subscription_credit_ledger` TO `n_platform`.`mch_subscription_credit_ledger`,
  `n_base`.`mch_subscription_credit_lot` TO `n_platform`.`mch_subscription_credit_lot`,
  `n_base`.`mch_subscription_migration_map` TO `n_platform`.`mch_subscription_migration_map`,
  `n_base`.`mch_subscription_period` TO `n_platform`.`mch_subscription_period`,
  `n_base`.`mch_subscription_reservation` TO `n_platform`.`mch_subscription_reservation`,
  `n_base`.`mkt_coupon` TO `n_platform`.`mkt_coupon`,
  `n_base`.`payment_collection_receipt` TO `n_platform`.`payment_collection_receipt`,
  `n_base`.`payment_collection_source` TO `n_platform`.`payment_collection_source`,
  `n_base`.`sys_app_version` TO `n_platform`.`sys_app_version`,
  `n_base`.`sys_auth_captcha_rate` TO `n_platform`.`sys_auth_captcha_rate`,
  `n_base`.`sys_auth_captcha_state` TO `n_platform`.`sys_auth_captcha_state`,
  `n_base`.`sys_idempotent` TO `n_platform`.`sys_idempotent`,
  `n_base`.`sys_industry_plan` TO `n_platform`.`sys_industry_plan`,
  `n_base`.`sys_merchant_plan_def` TO `n_platform`.`sys_merchant_plan_def`,
  `n_base`.`sys_plan_version_end` TO `n_platform`.`sys_plan_version_end`,
  `n_base`.`usr_store_favorite` TO `n_platform`.`usr_store_favorite`;

DELIMITER $$
CREATE TRIGGER `n_common`.`protect_pay_global_sequence` BEFORE UPDATE ON `n_common`.`sys_sequence` FOR EACH ROW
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

-- nb_ok_rows_unchanged：不过时下面这条会列出违例
SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n;
DROP TEMPORARY TABLE IF EXISTS nb_ok_rows_unchanged;
CREATE TEMPORARY TABLE nb_ok_rows_unchanged (passed TINYINT NOT NULL, CONSTRAINT nb_ok_rows_unchanged CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_rows_unchanged SELECT NOT EXISTS (SELECT b.tbl, b.n AS before_rows, a.n AS after_rows FROM nb_rows_before b LEFT JOIN nb_rows_after a ON a.tbl = b.tbl WHERE a.n IS NULL OR a.n <> b.n);

DROP TEMPORARY TABLE IF EXISTS nb_ok_rows_unchanged_total;
CREATE TEMPORARY TABLE nb_ok_rows_unchanged_total (passed TINYINT NOT NULL, CONSTRAINT nb_ok_rows_unchanged_total CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO nb_ok_rows_unchanged_total SELECT (SELECT COUNT(*) FROM nb_rows_after) = 97;

SELECT 'rolled back' AS result, COUNT(*) AS tables FROM nb_rows_after;
