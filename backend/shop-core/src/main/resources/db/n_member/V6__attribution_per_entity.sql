-- 归因改成一个人在每个主体下一条（库-11，TDD-会员营销通用能力-归因邀请与迁表 §2.1）。
-- 用户 2026-12-22 定：一个顾客可以同时归因给多家店。此前 uk_user 只有顾客编号，扫 B 店的码会顶掉 A 店的归因。
-- 只带邀请人或渠道的归因没有商家：存空串，不存空值，空值不参与唯一比较，会挡不住重复。
UPDATE `mkt_attribution` SET `entity_no` = '' WHERE `entity_no` IS NULL;

ALTER TABLE `mkt_attribution`
  MODIFY COLUMN `entity_no` varchar(32) NOT NULL DEFAULT '' COMMENT '归因所属的商家主体；空串 = 只带邀请人或渠道，不属于任何一家店',
  DROP INDEX `uk_user`,
  ADD UNIQUE KEY `uk_user_entity` (`user_no`, `entity_no`);
