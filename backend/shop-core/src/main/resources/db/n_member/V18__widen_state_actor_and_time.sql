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

SET @target_table = 'ent_grant', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_instance', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_issue_batch', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_ledger', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_template', @before_types = 'status:varchar(10),review_status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_usage', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'ent_use_intent', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_brand_audience_snapshot', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_favorite', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_level_rule', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_member', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_member_source', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_member_tag', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_reach_log', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_reach_task', @before_types = 'delivery_status:varchar(16),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_segment', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_setting', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_store_profile', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mbr_tag', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mkt_attribution', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mkt_attribution_log', @before_types = 'created_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mkt_attribution_rule', @before_types = 'created_at:datetime,updated_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'mkt_store_visit', @before_types = 'created_at:datetime';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_activity', @before_types = 'status:varchar(10),archived_at:datetime,created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_activity_scope', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_activity_version', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_auto_coupon_rule', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_brand_cost_rule', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_brand_cost_source', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_enrollment', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_group', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_group_member', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_invite', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_platform_subsidy', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_quota', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'pmt_reservation', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'rvw_appeal', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'rvw_review', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'rvw_review_like', @before_types = 'created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_account', @before_types = 'status:varchar(16),created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_entry', @before_types = 'created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_hold_allocation', @before_types = 'created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_issuer', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_issuer_store_access', @before_types = 'status:varchar(10),created_at:datetime,created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_lot', @before_types = 'created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_recharge', @before_types = 'created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

SET @target_table = 'sv_voucher', @before_types = 'created_by:varchar(32),updated_by:varchar(32)';
EXECUTE plan_widen;
PREPARE widen FROM @widen_sql;
EXECUTE widen;
DEALLOCATE PREPARE widen;

DEALLOCATE PREPARE plan_widen;
SET SESSION group_concat_max_len = @old_concat_len;
