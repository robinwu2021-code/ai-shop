-- 19：美业的预约操作表 bty_appointment_operation 建到门店交易库 n_trade_full（81 现行交易库），取代 13 号（13 没执行，作废）。
-- 原因：75499fe45 起，这张表走交易句柄（TDD-美业清理旧库链接与旧代码 AC2），81 交易句柄连 n_trade_full，里面没有它；
--       缺表时美业只告警、照常启动，但取消、爽约、旧预约的接待与执行读取、预约/接待恢复扫描会报「表不存在」。
-- 过渡表：属防重（美业-预约功能 Y9），防重方案定后退役。结构照 .61 n_trade_v2 原样（与 beauty-core 测试脚本 db/n_trade/V2 一致），空表。
-- 不用 CREATE TABLE LIKE：LIKE 会改掉 CHECK 约束名（见 README「本机演练」）。
-- 可重复执行（IF NOT EXISTS）。回退：DROP TABLE n_trade_full.bty_appointment_operation;（确认 0 行后）
CREATE TABLE IF NOT EXISTS `n_trade_full`.`bty_appointment_operation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'operation_no',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'request_hash',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'appointment_no',
  `preview_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'preview_no',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'action',
  `state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'state',
  `accept_payload` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'accept_payload',
  `receipt` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin COMMENT 'receipt',
  `result` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin COMMENT 'result',
  `next_retry_at` datetime(3) NOT NULL COMMENT 'next_retry_at',
  `lease_until` datetime(3) DEFAULT NULL COMMENT 'lease_until',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_operation_1` (`tenant_no`,`entity_no`,`operation_no`),
  UNIQUE KEY `uk_bty_appointment_operation_2` (`tenant_no`,`entity_no`,`store_no`,`actor_realm`,`actor_kind`,`actor_no`,`key_hash`),
  CONSTRAINT `ck_bty_appointment_operation_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_operation_2` CHECK ((`deleted` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
