-- 不用的表：线上只读核对（清理清单-不用的表-2026-12-15）。**跑之前须用户批准**；.61（3307）与 166 的支付库各跑一遍。只有 SELECT。
-- 帐号要能读 information_schema、performance_schema，否则连接与最后访问会缺。
SET SESSION TRANSACTION READ ONLY;
SELECT @@hostname AS host, @@port AS port, VERSION() AS version,
       (SELECT variable_value FROM performance_schema.global_status WHERE variable_name = 'Uptime') AS uptime_seconds;

-- 1. 候选表在哪个库、估计行数、最后写入（update_time 重启后会清空，为空不代表没写过）、实例启动以来的读写次数
--    table_rows 是估计值；要删的那一批，drop-tables.sql 会再用 COUNT(*) 精确核对。
SELECT t.table_schema, t.table_name, t.table_rows AS rows_estimate, t.create_time, t.update_time,
       COALESCE(i.count_read, 0) AS reads_since_start, COALESCE(i.count_write, 0) AS writes_since_start
  FROM information_schema.tables t
  LEFT JOIN performance_schema.table_io_waits_summary_by_table i ON i.object_schema = t.table_schema AND i.object_name = t.table_name
 WHERE t.table_name IN ('acq_subscription','acq_subscription_bill','agr_agreement_consent','agr_agreement_version','cnt_content','file_media_asset','file_short_link','geo_community','ind_commission_rule','led_account','mbr_customer_profile','mbr_organization','mch_attendance','mch_brand_store_binding','mch_store_code','mch_store_setting','mer_account_candidate','notify_faq','notify_store_recipient','notify_store_setting','pay_admission_policy','pay_cash_entry','pay_cash_shift','pay_channel_balance_snapshot','pay_channel_bill','pay_channel_bill_line','pay_channel_observation','pay_channel_operation_intent','pay_channel_return_ref','pay_checkout_session','pay_collection_policy_item','pay_exception','pay_fee_tier','pay_fee_tier_rate','pay_merchant_product','pay_merchant_store_link','pay_onboarding_version','pay_payout_account','pay_pos_configuration','pay_pos_configuration_profile','pay_product_capability','pay_refund_review_rule','pay_store_fee_tier','pay_subscription','pay_subscription_bill','pay_transaction','plan_end_entitlement','plan_industry_plan','plan_version_end','pts_account','pts_agreement','pts_entry','pts_fund_balance','pts_fund_evidence','pts_funds_authority','pts_grant','pts_payout_ticket','pts_pool_request','pts_position','pts_receivable','pts_receivable_alloc','pts_record','pts_redemption','pts_refund_prepare','pts_refund_reserve','pts_statement','pts_statement_line','pts_type','pts_voucher','rpt_daily_expectation','rpt_event','rpt_funds_daily_refund','rpt_metric_daily','rpt_metric_definition','rpt_publication_revision','rpt_source_checkpoint','stl_settlement_line','sub_account','sub_conversion','sub_conversion_item','sub_credit_account','sub_credit_ledger','sub_credit_lot','sub_period','sub_reservation','sv_hold_allocation','sv_issuer','sv_issuer_store_access','sys_open_app','sys_open_app_grant','sys_outbox_attempt','usr_guest_session')
   AND t.table_schema NOT IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128')
 ORDER BY 1, 2;

-- 2. 四个旧库与备份表：表数、估计行数、最后写入
SELECT table_schema, COUNT(*) AS tables_n, SUM(table_rows) AS rows_estimate, MAX(update_time) AS last_write
  FROM information_schema.tables WHERE table_schema IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128') GROUP BY 1;
SELECT table_schema, table_name, table_rows AS rows_estimate, create_time FROM information_schema.tables WHERE table_name LIKE 'bak\_20261215\_%';

-- 3. 谁还连着旧库（现在）；启动以来谁访问过旧库里的表（读写次数）；哪些帐号有旧库的权限
SELECT user, SUBSTRING_INDEX(host, ':', 1) AS client, db, COUNT(*) AS n FROM performance_schema.processlist
 WHERE db IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128') GROUP BY 1, 2, 3;
SELECT object_schema, SUM(count_read) AS reads_n, SUM(count_write) AS writes_n FROM performance_schema.table_io_waits_summary_by_table
 WHERE object_schema IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128') GROUP BY 1;
SELECT grantee, table_schema, COUNT(*) AS privileges_n FROM information_schema.schema_privileges
 WHERE table_schema IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128') GROUP BY 1, 2;

-- 4. 外键、视图引用
SELECT table_schema, table_name, constraint_name, referenced_table_schema, referenced_table_name FROM information_schema.key_column_usage
 WHERE referenced_table_name IN ('acq_subscription','acq_subscription_bill','agr_agreement_consent','agr_agreement_version','cnt_content','file_media_asset','file_short_link','geo_community','ind_commission_rule','led_account','mbr_customer_profile','mbr_organization','mch_attendance','mch_brand_store_binding','mch_store_code','mch_store_setting','mer_account_candidate','notify_faq','notify_store_recipient','notify_store_setting','pay_admission_policy','pay_cash_entry','pay_cash_shift','pay_channel_balance_snapshot','pay_channel_bill','pay_channel_bill_line','pay_channel_observation','pay_channel_operation_intent','pay_channel_return_ref','pay_checkout_session','pay_collection_policy_item','pay_exception','pay_fee_tier','pay_fee_tier_rate','pay_merchant_product','pay_merchant_store_link','pay_onboarding_version','pay_payout_account','pay_pos_configuration','pay_pos_configuration_profile','pay_product_capability','pay_refund_review_rule','pay_store_fee_tier','pay_subscription','pay_subscription_bill','pay_transaction','plan_end_entitlement','plan_industry_plan','plan_version_end','pts_account','pts_agreement','pts_entry','pts_fund_balance','pts_fund_evidence','pts_funds_authority','pts_grant','pts_payout_ticket','pts_pool_request','pts_position','pts_receivable','pts_receivable_alloc','pts_record','pts_redemption','pts_refund_prepare','pts_refund_reserve','pts_statement','pts_statement_line','pts_type','pts_voucher','rpt_daily_expectation','rpt_event','rpt_funds_daily_refund','rpt_metric_daily','rpt_metric_definition','rpt_publication_revision','rpt_source_checkpoint','stl_settlement_line','sub_account','sub_conversion','sub_conversion_item','sub_credit_account','sub_credit_ledger','sub_credit_lot','sub_period','sub_reservation','sv_hold_allocation','sv_issuer','sv_issuer_store_access','sys_open_app','sys_open_app_grant','sys_outbox_attempt','usr_guest_session')
    OR referenced_table_schema IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128');
SELECT table_schema, table_name FROM information_schema.views
 WHERE view_definition REGEXP '`(ai_shop_ume|n_trade_v2|n_trade_retail|n_trade_ddl_shadow_20261128)`';
