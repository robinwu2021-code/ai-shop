-- 会员营销库补默认值：5 张表的租户号改成非空、默认 MAIN；另外 42 列补上默认值
-- （代码-14 分库验收查出，TDD-会员营销库目标形态）。
-- 程序建行时没写的列靠库里的默认值，旧主库都有，V1 的设计结构漏了。已经出错的是
-- pmt_activity 的 tenant_no、owner：商家在 B 端建的活动这两列是空的，报价找不到、也不认，活动进行中却一单都不减。
-- 其余各列一并补上，以后程序漏写也不会存成空值。
--
-- 执行前先跑下面的核对。第 1 条查出来的活动执行后会开始生效，先让业务看过，不该再用的先结束；
-- 第 2、3 条应当没有结果，有就先处理重复的行。
-- 核对：SELECT activity_no, entity_no, name, start_at, end_at FROM pmt_activity WHERE (tenant_no IS NULL OR owner IS NULL) AND status = 'RUNNING';
-- 核对：SELECT owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no, COUNT(*) FROM pmt_activity_scope WHERE version_no IS NOT NULL AND ref_no IS NOT NULL GROUP BY IFNULL(tenant_no, 'MAIN'), owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no HAVING COUNT(*) > 1;
-- 核对：SELECT user_no, favorite_type, goods_no, COUNT(*) FROM mbr_favorite WHERE goods_no IS NOT NULL GROUP BY IFNULL(tenant_no, 'MAIN'), user_no, favorite_type, goods_no HAVING COUNT(*) > 1;

-- 一、租户号
UPDATE `pmt_activity` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `pmt_activity` MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

UPDATE `pmt_activity_scope` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `pmt_activity_scope` MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

UPDATE `mbr_favorite` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `mbr_favorite` MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

UPDATE `pmt_brand_cost_rule` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `pmt_brand_cost_rule` MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

UPDATE `sv_issuer_store_access` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `sv_issuer_store_access` MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

-- 二、商家活动里空着会算错的列
UPDATE `pmt_activity` SET `owner` = 'MERCHANT', `updated_at` = `updated_at` WHERE `owner` IS NULL;
UPDATE `pmt_activity` SET `quota_used` = 0, `updated_at` = `updated_at` WHERE `quota_used` IS NULL;
UPDATE `pmt_activity` SET `budget_used_amount` = 0, `updated_at` = `updated_at` WHERE `budget_used_amount` IS NULL;

-- 三、默认值。只改默认值，不动存量、不重建表
ALTER TABLE `ent_instance`
  ALTER COLUMN `asset_seq` SET DEFAULT 0,
  ALTER COLUMN `reserved_units` SET DEFAULT 0;
ALTER TABLE `ent_issue_batch`
  ALTER COLUMN `failed_count` SET DEFAULT 0,
  ALTER COLUMN `issued_count` SET DEFAULT 0,
  ALTER COLUMN `pending_count` SET DEFAULT 0,
  ALTER COLUMN `skipped_count` SET DEFAULT 0;
ALTER TABLE `ent_ledger`
  ALTER COLUMN `reserved_delta` SET DEFAULT 0,
  ALTER COLUMN `units_delta` SET DEFAULT 0;
ALTER TABLE `ent_template`
  ALTER COLUMN `issue_paused` SET DEFAULT 0;
ALTER TABLE `ent_use_intent`
  ALTER COLUMN `reversed_discount_amount` SET DEFAULT 0,
  ALTER COLUMN `reversed_units` SET DEFAULT 0;
ALTER TABLE `mbr_member`
  ALTER COLUMN `d90_order_count` SET DEFAULT 0,
  ALTER COLUMN `d90_spent_amount` SET DEFAULT 0,
  ALTER COLUMN `order_count` SET DEFAULT 0,
  ALTER COLUMN `reach_opt_out` SET DEFAULT 0,
  ALTER COLUMN `status` SET DEFAULT 'ACTIVE',
  ALTER COLUMN `total_spent_amount` SET DEFAULT 0;
ALTER TABLE `mbr_member_source`
  ALTER COLUMN `is_first` SET DEFAULT 0;
ALTER TABLE `mbr_reach_log`
  ALTER COLUMN `channel` SET DEFAULT 'PUSH',
  ALTER COLUMN `outcome` SET DEFAULT 'SENT';
ALTER TABLE `mbr_reach_task`
  ALTER COLUMN `matched_count` SET DEFAULT 0,
  ALTER COLUMN `pushed_count` SET DEFAULT 0,
  ALTER COLUMN `sent_count` SET DEFAULT 0,
  ALTER COLUMN `skipped_count` SET DEFAULT 0;
ALTER TABLE `mbr_segment`
  ALTER COLUMN `last_count` SET DEFAULT 0;
ALTER TABLE `mbr_setting`
  ALTER COLUMN `auto_join_on_order` SET DEFAULT 1,
  ALTER COLUMN `member_scope` SET DEFAULT 'ENTITY';
ALTER TABLE `mbr_tag`
  ALTER COLUMN `status` SET DEFAULT 'ACTIVE',
  ALTER COLUMN `tag_type` SET DEFAULT 'MCH';
ALTER TABLE `pmt_activity`
  ALTER COLUMN `budget_used_amount` SET DEFAULT 0,
  ALTER COLUMN `enroll_reserved_amount` SET DEFAULT 0,
  ALTER COLUMN `owner` SET DEFAULT 'MERCHANT',
  ALTER COLUMN `quota_used` SET DEFAULT 0,
  ALTER COLUMN `scene` SET DEFAULT 'ORDER',
  ALTER COLUMN `schedule_type` SET DEFAULT 'ONE_OFF',
  ALTER COLUMN `status` SET DEFAULT 'DRAFT';
ALTER TABLE `pmt_enrollment`
  ALTER COLUMN `quota_used` SET DEFAULT 0,
  ALTER COLUMN `status` SET DEFAULT 'SUBMITTED';
ALTER TABLE `pmt_group`
  ALTER COLUMN `joined_count` SET DEFAULT 0,
  ALTER COLUMN `min_count` SET DEFAULT 2,
  ALTER COLUMN `origin_price_amount` SET DEFAULT 0,
  ALTER COLUMN `status` SET DEFAULT 'OPEN';
