-- 会员营销库目标形态第二批：金额列统一 _amount（库-14，docs/technical/TDD-会员营销库目标形态.md，2026-12-24）。
-- 只改列名，都是整数分，值与类型不变；没有约束要核对。ent_* 里标「不用」的几列一并改，免得留两种写法。
--
-- 由 root 执行，和换包在同一次停机里做：旧程序认不得新列名，新程序认不得旧列名。
-- 每张表一条 ALTER；中途断了从没执行的那张表接着跑。查还剩哪些没改：
-- 核对：SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND (column_name LIKE '%\_minor' OR column_name IN ('principal_delta', 'bonus_delta')) ORDER BY table_name, column_name;

ALTER TABLE `mbr_member`
  RENAME COLUMN `total_spent_minor` TO `total_spent_amount`,
  RENAME COLUMN `d90_spent_minor` TO `d90_spent_amount`;

ALTER TABLE `mbr_store_profile`
  RENAME COLUMN `total_spent_minor` TO `total_spent_amount`,
  RENAME COLUMN `d90_spent_minor` TO `d90_spent_amount`;

ALTER TABLE `pmt_activity`
  RENAME COLUMN `trigger_amount_minor` TO `trigger_amount`,
  RENAME COLUMN `benefit_amount_minor` TO `benefit_amount`,
  RENAME COLUMN `budget_minor` TO `budget_amount`,
  RENAME COLUMN `budget_used_minor` TO `budget_used_amount`,
  CHANGE COLUMN `enroll_reserved_minor` `enroll_reserved_amount` bigint DEFAULT NULL COMMENT '已通过的报名占掉的平台预算，不超过 budget_amount';

ALTER TABLE `pmt_enrollment`
  RENAME COLUMN `platform_max_minor` TO `platform_max_amount`,
  RENAME COLUMN `merchant_max_minor` TO `merchant_max_amount`;

ALTER TABLE `pmt_group`
  RENAME COLUMN `group_price_minor` TO `group_price_amount`,
  RENAME COLUMN `origin_price_minor` TO `origin_price_amount`;

ALTER TABLE `pmt_quota`
  RENAME COLUMN `budget_limit_minor` TO `budget_limit_amount`,
  RENAME COLUMN `budget_held_minor` TO `budget_held_amount`,
  RENAME COLUMN `budget_used_minor` TO `budget_used_amount`,
  RENAME COLUMN `outstanding_minor` TO `outstanding_amount`,
  RENAME COLUMN `max_paid_minor` TO `max_paid_amount`,
  RENAME COLUMN `max_bonus_minor` TO `max_bonus_amount`;

ALTER TABLE `pmt_reservation`
  RENAME COLUMN `budget_minor` TO `budget_amount`;

ALTER TABLE `ent_template`
  RENAME COLUMN `benefit_cap_minor` TO `benefit_cap_amount`,
  RENAME COLUMN `min_amount_minor` TO `min_amount`,
  RENAME COLUMN `paid_amount_minor` TO `paid_amount`,
  RENAME COLUMN `bonus_amount_minor` TO `bonus_amount`;

ALTER TABLE `ent_issue_batch`
  RENAME COLUMN `max_exposure_minor` TO `max_exposure_amount`;

ALTER TABLE `ent_grant`
  RENAME COLUMN `principal_minor` TO `principal_amount`,
  RENAME COLUMN `bonus_minor` TO `bonus_amount`,
  RENAME COLUMN `actual_amount_minor` TO `actual_amount`;

ALTER TABLE `ent_instance`
  RENAME COLUMN `principal_minor` TO `principal_amount`,
  RENAME COLUMN `bonus_minor` TO `bonus_amount`,
  RENAME COLUMN `held_principal_minor` TO `held_principal_amount`,
  RENAME COLUMN `held_bonus_minor` TO `held_bonus_amount`;

ALTER TABLE `ent_ledger`
  RENAME COLUMN `principal_delta` TO `principal_delta_amount`,
  RENAME COLUMN `bonus_delta` TO `bonus_delta_amount`,
  RENAME COLUMN `after_principal_minor` TO `after_principal_amount`,
  RENAME COLUMN `after_bonus_minor` TO `after_bonus_amount`;

ALTER TABLE `ent_use_intent`
  RENAME COLUMN `discount_minor` TO `discount_amount`,
  CHANGE COLUMN `reversed_discount_minor` `reversed_discount_amount` bigint DEFAULT NULL COMMENT '累计已回补折扣，不超过 discount_amount';

ALTER TABLE `ent_usage`
  RENAME COLUMN `amount_minor` TO `amount`;

ALTER TABLE `mbr_reach_log`
  RENAME COLUMN `ordered_amount_minor` TO `ordered_amount`;

ALTER TABLE `pmt_brand_cost_source`
  RENAME COLUMN `total_minor` TO `total_amount`;
