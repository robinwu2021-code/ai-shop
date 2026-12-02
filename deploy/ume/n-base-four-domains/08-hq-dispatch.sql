-- n_base 四域 · 总部下发（TDD-n_base四域落地 WP5 连锁部分；09-API设计 §5.2 / §5.3 /biz/chain/dispatches*、/biz/chain/store-dispatches*）
-- 在 02-migrate.sql 之后、启动 166 新版本之前执行。mch_hq_release(+_store) 在 .61 上是空表（预检 01 的 releases 计数），只加列、改注释与列宽。
-- 不可重复执行（MySQL 不支持 ADD COLUMN IF NOT EXISTS）；看到 `hq dispatch ready` 即完成。
-- 回退（09-rollback.sql 之前）：
--   ALTER TABLE `mch_hq_release_store` DROP COLUMN `nudged_at`, DROP COLUMN `kept`;
--   ALTER TABLE `mch_hq_release` DROP COLUMN `keep_local_price`, DROP COLUMN `dispatch_scope`, DROP COLUMN `payload`;
USE `n_base`;

ALTER TABLE `mch_hq_release`
  MODIFY COLUMN `release_type` varchar(24) DEFAULT NULL COMMENT '下发的是什么：PRICE 调价 / PRODUCT 新品 / PROMOTION 活动 / MEMBER_RULE 会员规则',
  ADD COLUMN `payload` json DEFAULT NULL COMMENT '下发内容（按 release_type 解释，如调价的 items[{skuNo, price}]）' AFTER `content_ref`,
  ADD COLUMN `dispatch_scope` varchar(8) DEFAULT NULL COMMENT '下发范围：ALL 全部门店 / GROUPS 按分组 / STORES 指定门店' AFTER `payload`,
  ADD COLUMN `keep_local_price` tinyint NOT NULL DEFAULT 0 COMMENT '是否允许门店保留本地价：1 = 套用时可选保留项' AFTER `dispatch_scope`,
  MODIFY COLUMN `released_by` varchar(64) DEFAULT NULL COMMENT '下发人（带前缀的操作人编号）',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';

ALTER TABLE `mch_hq_release_store`
  ADD COLUMN `kept` json DEFAULT NULL COMMENT '门店套用时保留本地的条目（如 SKU 号）' AFTER `fail_reason`,
  ADD COLUMN `nudged_at` datetime DEFAULT NULL COMMENT '总部最近一次催办时间' AFTER `read_at`,
  MODIFY COLUMN `applied_by` varchar(64) DEFAULT NULL COMMENT '谁套用的（带前缀的操作人编号）；自动套用时为空',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';

SELECT 'hq dispatch ready' AS result;
