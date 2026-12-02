-- 交易域旧库迁移核对（只读）。2026-12-02，交易域三业态对齐专题（docs/technical/交易开发清单/10-关联/商品到订单-三业态.md）。
-- 只有 SELECT，不建表、不改数据、不授权；用只读账号执行即可（没有只读账号就用 mysqlw，但仍只跑本文件）。
-- 执行：mysql -N -B --force < 01-readonly-verify.sql > verify-$(date -u +%Y%m%dT%H%M%SZ).tsv ，把输出文件放回本目录。
-- 三个库：ai_shop_ume（旧主库）、n_trade_v2（.80 交易句柄所连的过渡库）、n_trade_full（设计库，.81 交易句柄）。

-- Q1 表在哪个库、估算行数（information_schema.TABLES.TABLE_ROWS 对 InnoDB 是估算值，只用来找「有数据的旧表」）
SELECT 'Q1' AS q, t.table_name,
       MAX(CASE WHEN t.table_schema = 'ai_shop_ume'  THEN t.table_rows END) AS ume_rows,
       MAX(CASE WHEN t.table_schema = 'n_trade_v2'   THEN t.table_rows END) AS v2_rows,
       MAX(CASE WHEN t.table_schema = 'n_trade_full' THEN t.table_rows END) AS full_rows
FROM information_schema.TABLES t
WHERE t.table_schema IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_full')
  AND t.table_type = 'BASE TABLE'
  AND t.table_name IN (
  'bty_appointment_operation','bty_service_execution_fence','bty_service_execution_stock_intent','bty_service_st
  ep','bty_service_submission','bty_service_task','bty_work_order','chn_account','chn_catalog_scope','chn_connec
  tion','chn_order','chn_resource_mapping','cmt_arrival_batch','cmt_community','cmt_community_apply','cmt_period
  ','cmt_pickup_point','fnb_bundle','fnb_bundle_choice','fnb_bundle_group','fnb_business_share_plan','fnb_cart_d
  elivery','fnb_charge_intent','fnb_check','fnb_check_batch_membership','fnb_check_cart','fnb_check_cart_item','
  fnb_check_line_membership','fnb_close_adjustment','fnb_close_balance','fnb_close_exception','fnb_close_run','f
  nb_core_line_allocation','fnb_core_order_binding','fnb_custody','fnb_custody_movement','fnb_dish','fnb_dish_op
  tion_group','fnb_kitchen_event','fnb_kitchen_task','fnb_kitchen_ticket','fnb_menu','fnb_menu_category','fnb_me
  nu_channel_binding','fnb_menu_context','fnb_menu_exception','fnb_menu_item','fnb_menu_item_option_group','fnb_
  menu_item_sku','fnb_menu_schedule','fnb_menu_store','fnb_modifier','fnb_modifier_component','fnb_option_group'
  ,'fnb_option_group_item','fnb_order_batch','fnb_order_component','fnb_order_line','fnb_order_modifier','fnb_pr
  oduction_consumption','fnb_production_consumption_line','fnb_recipe','fnb_recipe_adjustment','fnb_recipe_line'
  ,'fnb_return','fnb_return_amendment','fnb_return_item','fnb_return_stock_disposition','fnb_seat','fnb_settleme
  nt','fnb_settlement_item','fnb_station','fnb_table','fnb_table_area','fnb_table_occupancy','fnb_table_operatio
  n','fnb_table_token','ful_batch','ful_freight_template','ful_group_pickup','ful_shortage_report','ful_verify_l
  og','ind_assignment','ind_config_revision','ind_store_policy','ivc_allowance','ivc_buyer_preference','ivc_invo
  ice','ivc_invoice_application','ivc_invoice_application_event','ivc_invoice_application_revision','ivc_invoice
  _line','ivc_number_range','ivc_regime_profile','ivc_store_item','ivc_store_setting','ivc_transmission','ivc_tr
  ansmission_attempt','mch_booking_hold','mch_booking_hold_unit','mch_booking_owner','mch_resource','mch_resourc
  e_bucket','mch_resource_command','mch_resource_occupation','mch_resource_occupation_bucket','mch_resource_occu
  pation_segment','mch_resource_occupation_unit','mch_schedule_change_log','mch_schedule_rule','ord_after_sale',
  'ord_after_sale_item','ord_appointment','ord_appointment_command','ord_appointment_item','ord_appointment_revi
  sion','ord_business_day','ord_cart','ord_cart_item','ord_channel_admission_guard','ord_channel_after_sale','or
  d_channel_after_sale_line','ord_channel_fulfillment_evidence','ord_channel_funding_history','ord_channel_impor
  t','ord_channel_policy','ord_channel_preparation','ord_channel_quote','ord_checkout_confirmation','ord_checkou
  t_line','ord_checkout_operation','ord_checkout_payment_request','ord_checkout_quote','ord_create_intent','ord_
  ent_authorization','ord_ent_order_use','ord_ent_payment_seal','ord_ent_service_order','ord_ent_source_decision
  ','ord_execution','ord_fulfillment','ord_fulfillment_unit','ord_industry_amendment','ord_industry_amendment_li
  ne','ord_industry_fulfillment','ord_industry_fulfillment_progress','ord_industry_order_source','ord_invoice_da
  ta_fill','ord_invoice_request','ord_item','ord_item_component','ord_legacy_coupon_checkout','ord_manual_price_
  adjustment','ord_manual_price_policy','ord_manual_service_admission','ord_manual_service_admission_action','or
  d_offline_draft','ord_offline_record','ord_offline_record_event','ord_order','ord_payment','ord_payment_redemp
  tion_item','ord_payment_resolution','ord_points_refund_binding','ord_points_refund_execution','ord_points_refu
  nd_retry','ord_pos_activity_line','ord_price_quote','ord_price_quote_allocation','ord_price_quote_line','ord_p
  ricing_definition','ord_pricing_funding_source','ord_pricing_template','ord_pricing_template_revision','ord_re
  fund_coupon_scope','ord_refund_execution','ord_refund_obligation','ord_service_execution','ord_service_executi
  on_action','ord_service_execution_unit','ord_shipment','ord_split_plan','ord_split_share','ord_store_collectio
  n','ord_sub_order','ord_visit','ord_visit_attendee','ord_visit_line','prd_bundle_choice','prd_bundle_group','p
  rd_catalog_item','prd_catalog_item_sku','prd_catalog_schedule','prd_category','prd_execution_retention','prd_e
  xecution_retention_route','prd_fulfillment_requirement','prd_goods','prd_goods_revision','prd_sales_quota','pr
  d_sellable_rule','prd_service_definition','prd_sku','prd_sku_barcode','prd_spec_dim','prd_spec_usage','prd_spe
  c_value','prd_standard_goods','prd_stock_lock','prd_stock_restore','prd_stock_sync_log','prd_store_catalog','p
  rd_store_category','prd_store_sku','prd_store_stock_sync','prd_topic','prd_topic_goods','rfq_quote','rfq_reque
  st','rfq_request_interest','rsv_booking','rsv_booking_segment','rsv_booking_unit','rsv_personnel_skill','rsv_r
  esource','rsv_resource_bucket','rsv_schedule_rule','stl_payment','stl_payment_operation','stl_payment_order_gu
  ard')
GROUP BY t.table_name
ORDER BY t.table_name;

-- Q2 精确行数：交易主干与美业预约（三个库都有同名表的前提下；某库没有该表时这一句会报 1146，`--force` 让它报错后继续，全是只读语句，不影响数据）
SELECT 'Q2', 'ord_order',      (SELECT COUNT(*) FROM ai_shop_ume.ord_order),      (SELECT COUNT(*) FROM n_trade_v2.ord_order),      (SELECT COUNT(*) FROM n_trade_full.ord_order);
SELECT 'Q2', 'ord_sub_order',  (SELECT COUNT(*) FROM ai_shop_ume.ord_sub_order),  (SELECT COUNT(*) FROM n_trade_v2.ord_sub_order),  (SELECT COUNT(*) FROM n_trade_full.ord_sub_order);
SELECT 'Q2', 'ord_item',       (SELECT COUNT(*) FROM ai_shop_ume.ord_item),       (SELECT COUNT(*) FROM n_trade_v2.ord_item),       (SELECT COUNT(*) FROM n_trade_full.ord_item);
SELECT 'Q2', 'ord_after_sale', (SELECT COUNT(*) FROM ai_shop_ume.ord_after_sale), (SELECT COUNT(*) FROM n_trade_v2.ord_after_sale), (SELECT COUNT(*) FROM n_trade_full.ord_after_sale);
SELECT 'Q2', 'prd_goods',      (SELECT COUNT(*) FROM ai_shop_ume.prd_goods),      (SELECT COUNT(*) FROM n_trade_v2.prd_goods),      (SELECT COUNT(*) FROM n_trade_full.prd_goods);
SELECT 'Q2', 'prd_sku',        (SELECT COUNT(*) FROM ai_shop_ume.prd_sku),        (SELECT COUNT(*) FROM n_trade_v2.prd_sku),        (SELECT COUNT(*) FROM n_trade_full.prd_sku);
SELECT 'Q2', 'prd_store_sku',  (SELECT COUNT(*) FROM ai_shop_ume.prd_store_sku),  (SELECT COUNT(*) FROM n_trade_v2.prd_store_sku),  (SELECT COUNT(*) FROM n_trade_full.prd_store_sku);
SELECT 'Q2', 'ord_payment',     NULL,                                              (SELECT COUNT(*) FROM n_trade_v2.ord_payment),    (SELECT COUNT(*) FROM n_trade_full.ord_payment);
SELECT 'Q2', 'ord_offline_record', (SELECT COUNT(*) FROM ai_shop_ume.ord_offline_record), NULL, NULL;
SELECT 'Q2', 'ord_appointment', NULL,                                              (SELECT COUNT(*) FROM n_trade_v2.ord_appointment), (SELECT COUNT(*) FROM n_trade_full.ord_appointment);
SELECT 'Q2', 'rsv_booking',     NULL,                                              (SELECT COUNT(*) FROM n_trade_v2.rsv_booking),     (SELECT COUNT(*) FROM n_trade_full.rsv_booking);

-- Q3 业务单号差集：旧库 / 过渡库有、设计库没有的（> 0 即未迁移）
SELECT 'Q3', 'ume→full ord_order',     COUNT(*) FROM ai_shop_ume.ord_order o     LEFT JOIN n_trade_full.ord_order f     ON f.order_no = o.order_no         WHERE f.order_no IS NULL;
SELECT 'Q3', 'v2→full ord_order',      COUNT(*) FROM n_trade_v2.ord_order o      LEFT JOIN n_trade_full.ord_order f     ON f.order_no = o.order_no         WHERE f.order_no IS NULL;
SELECT 'Q3', 'ume→full ord_sub_order', COUNT(*) FROM ai_shop_ume.ord_sub_order o LEFT JOIN n_trade_full.ord_sub_order f ON f.sub_order_no = o.sub_order_no WHERE f.sub_order_no IS NULL;
SELECT 'Q3', 'v2→full ord_sub_order',  COUNT(*) FROM n_trade_v2.ord_sub_order o  LEFT JOIN n_trade_full.ord_sub_order f ON f.sub_order_no = o.sub_order_no WHERE f.sub_order_no IS NULL;
SELECT 'Q3', 'ume→full ord_after_sale',COUNT(*) FROM ai_shop_ume.ord_after_sale o LEFT JOIN n_trade_full.ord_after_sale f ON f.after_sale_no = o.after_sale_no WHERE f.after_sale_no IS NULL;
SELECT 'Q3', 'ume→full prd_goods',     COUNT(*) FROM ai_shop_ume.prd_goods o     LEFT JOIN n_trade_full.prd_goods f     ON f.goods_no = o.goods_no         WHERE f.goods_no IS NULL;
SELECT 'Q3', 'v2→full prd_goods',      COUNT(*) FROM n_trade_v2.prd_goods o      LEFT JOIN n_trade_full.prd_goods f     ON f.goods_no = o.goods_no         WHERE f.goods_no IS NULL;
SELECT 'Q3', 'v2→full prd_store_sku',  COUNT(*) FROM n_trade_v2.prd_store_sku o  LEFT JOIN n_trade_full.prd_store_sku f ON f.store_no = o.store_no AND f.sku_no = o.sku_no AND f.market = o.market WHERE f.sku_no IS NULL;
SELECT 'Q3', 'v2→full ord_payment',    COUNT(*) FROM n_trade_v2.ord_payment o    LEFT JOIN n_trade_full.ord_payment f   ON f.entity_no = o.entity_no AND f.source = o.source AND f.request_key = o.request_key WHERE f.request_key IS NULL;
SELECT 'Q3', 'v2→full ord_appointment',COUNT(*) FROM n_trade_v2.ord_appointment o LEFT JOIN n_trade_full.ord_appointment f ON f.tenant_no = o.tenant_no AND f.entity_no = o.entity_no AND f.appointment_no = o.appointment_no WHERE f.appointment_no IS NULL;

-- Q4 谁还连着旧库 / 过渡库（看来源主机，判断 .80/.81/166 各实例实际用哪个库）
SELECT 'Q4', db, SUBSTRING_INDEX(host, ':', 1) AS client, user, COUNT(*) AS conns
FROM information_schema.PROCESSLIST
WHERE db IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_full', 'n_platform')
GROUP BY db, client, user ORDER BY db, client;
