-- 服务单码（TDD-美业顾客自助付款与加项确认 §2.5）：只加一张表，不碰现有的表。
-- 与换包前的包共存；可以重跑。必须在换包之前执行，否则新包启动核对缺表，起不来。

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `bty_work_order_pass` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `pass_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '码的编号，不是码本身',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '能看的那一张服务单',
  `code_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '码的 SHA-256 摘要，不存原文',
  `issued_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '出码的店员',
  `issued_at` datetime(3) NOT NULL COMMENT '出码时刻（UTC）',
  `expires_at` datetime(3) NOT NULL COMMENT '过了这个时刻还没兑换就作废（UTC）',
  `redeemed_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '兑换的账号，没兑换为空',
  `redeemed_at` datetime(3) DEFAULT NULL COMMENT '兑换时刻（UTC）',
  `access_until` datetime(3) DEFAULT NULL COMMENT '兑换的账号最晚能看到什么时候（UTC），关单更早就到关单为止',
  `revoked_at` datetime(3) DEFAULT NULL COMMENT '收回时刻（UTC），没收回为空',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '1' COMMENT '版本',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_pass_no` (`tenant_no`, `pass_no`),
  UNIQUE KEY `uk_bty_work_order_pass_code` (`code_hash`),
  KEY `idx_bty_work_order_pass_order` (`tenant_no`, `work_order_no`, `redeemed_by`),
  CONSTRAINT `ck_bty_work_order_pass_redeemed` CHECK ((`redeemed_by` IS NULL) = (`redeemed_at` IS NULL) AND (`redeemed_by` IS NULL) = (`access_until` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务单码：店员出示、顾客扫码后能看并付这一张服务单';
