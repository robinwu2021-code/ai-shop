-- 储值付款借用使用意图：同一笔付款只能有一行，防重靠唯一键，所以租户号和意图号都不能空。
UPDATE `ent_use_intent` SET `tenant_no` = 'MAIN' WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_use_intent`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `operation_no` varchar(32) NOT NULL COMMENT '使用意图号，即预占引用',
  MODIFY COLUMN `source_type` varchar(24) DEFAULT NULL COMMENT '来源类型：ORDER 订单 / EXCHANGE 兑换 / SERVICE 服务单 / ACTIVITY 活动领取 / CENTER 领券中心 / STORED_VALUE_PAY 储值付款',
  MODIFY COLUMN `instance_no` varchar(64) DEFAULT NULL COMMENT '被使用的卡券实例号；一次意图对应一张卡券，储值付款存账户号',
  ADD COLUMN `pay_amount` bigint DEFAULT NULL COMMENT '储值付款金额；用券为空' AFTER `currency`,
  DROP INDEX `ix_use_operation`,
  ADD UNIQUE KEY `uk_use_operation` (`tenant_no`, `operation_no`);

-- 储值余额记在 sv_*，卡券实例和流水里没有储值
ALTER TABLE `ent_grant`
  MODIFY COLUMN `principal_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*',
  MODIFY COLUMN `bonus_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*';
ALTER TABLE `ent_instance`
  MODIFY COLUMN `principal_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*',
  MODIFY COLUMN `bonus_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*',
  MODIFY COLUMN `held_principal_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*',
  MODIFY COLUMN `held_bonus_minor` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*';
ALTER TABLE `ent_ledger`
  MODIFY COLUMN `principal_delta` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*',
  MODIFY COLUMN `bonus_delta` bigint DEFAULT NULL COMMENT '不用：储值余额记在 sv_*';
