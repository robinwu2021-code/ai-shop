-- 三业态 Mapper 与字段整改 AC4。每张表最多一次 ALTER，按列名及原类型限定。
-- 状态扩到 24，操作人扩到 64，秒精度补至毫秒。保留排序、空值、默认、自动更新与注释。
-- 兼容存量库缺表及已扩列。只按下面白名单生成，未命中执行 DO 0。
SET @old_concat_len = @@SESSION.group_concat_max_len;
SET SESSION group_concat_max_len = 16384;
PREPARE plan_widen FROM 'SELECT COALESCE(CONCAT(''ALTER TABLE `'', @target_table, ''` '',
  GROUP_CONCAT(CONCAT(''MODIFY COLUMN `'', column_name, ''` '',
    IF(column_type=''datetime'',''datetime(3)'',
      CONCAT(''varchar('', IF(column_name IN (''created_by'',''updated_by''),64,24),
        '') CHARACTER SET '',character_set_name,'' COLLATE '',collation_name)),
    IF(is_nullable=''YES'','' NULL'','' NOT NULL''),
    CASE WHEN column_default IS NULL THEN ''''
         WHEN column_type=''datetime'' AND column_default=''CURRENT_TIMESTAMP'' THEN '' DEFAULT CURRENT_TIMESTAMP(3)''
         ELSE CONCAT('' DEFAULT '',QUOTE(column_default)) END,
    IF(extra LIKE ''%on update CURRENT_TIMESTAMP'','' ON UPDATE CURRENT_TIMESTAMP(3)'',''''),
    '' COMMENT '',QUOTE(column_comment)) ORDER BY ordinal_position SEPARATOR '', '')), ''DO 0'')
INTO @widen_sql
FROM information_schema.columns
WHERE table_schema=DATABASE() AND table_name=@target_table
  AND FIND_IN_SET(CONCAT(column_name,'':'',column_type),@before_types)
  AND (extra='''' OR (column_type=''datetime'' AND extra IN
    (''DEFAULT_GENERATED'',''DEFAULT_GENERATED on update CURRENT_TIMESTAMP'')))';

SET @target_table = 'chn_account', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'chn_catalog_scope', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'chn_connection', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'chn_order', @before_types = 'platform_status:varchar(10),acceptance_status:varchar(10),import_status:varchar(10),fulfillment_status:varchar(10),funding_status:varchar(10),financial_evidence_status:varchar(10),cancel_status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'chn_resource_mapping', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'cmt_arrival_batch', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'cmt_period', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'cmt_pickup_point', @before_types = 'status:varchar(10),archived_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ful_verify_log', @before_types = 'created_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_after_sale', @before_types = 'kitchen_status:varchar(10),refund_status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_business_day', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_cart', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_cash_shift', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_create_intent', @before_types = 'created_at:datetime,updated_at:datetime,reservation_state:varchar(16)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_execution', @before_types = 'state:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_fulfillment', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_fulfillment_unit', @before_types = 'state:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_industry_order_source', @before_types = 'status:varchar(16),created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_offline_draft', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_payment', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_payment_redemption_item', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_payment_resolution', @before_types = 'created_at:datetime,updated_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_pos_hold', @before_types = 'status:varchar(12)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_price_quote', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_price_quote_allocation', @before_types = 'status:varchar(10),review_status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_pricing_definition', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_refund_obligation', @before_types = 'state:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_split_plan', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_split_share', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_status_log', @before_types = 'created_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_store_order', @before_types = 'pay_state:varchar(20)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_terminal_payment', @before_types = 'status:varchar(12)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_terminal_refund', @before_types = 'status:varchar(12)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_visit', @before_types = 'status:varchar(10),service_state:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ord_visit_attendee', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_category', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_goods', @before_types = 'audit_status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_goods_revision', @before_types = 'status:varchar(10),published_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_sales_quota', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_service_definition', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_sku', @before_types = 'cutoff_at:datetime,arrive_at:datetime,status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_sku_barcode', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_spec_dim', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_spec_usage', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_spec_value', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_standard_goods', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_stock_lock', @before_types = 'status:varchar(10),locked_at:datetime,settled_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_store_catalog', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'prd_topic', @before_types = 'status:varchar(16)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'rfq_quote', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'rfq_request', @before_types = 'status:varchar(10)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

DEALLOCATE PREPARE plan_widen;
SET SESSION group_concat_max_len = @old_concat_len;
