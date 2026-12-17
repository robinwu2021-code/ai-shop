-- 29：交易库新增 ord_terminal_payment（门店销售单的指定终端收款尝试）。用户 2026-12-10 批准表结构（审查单-交易库-ord_terminal_payment-2026-12-10.md）；
--     在 .61 交易库执行仍需用户另行批准。可重复执行：表已在则跳过。只加表，不改任何已有表。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（源：retail-ddl/terminal-payment-tables.sql）。
-- 回退（仅当无业务数据时）：DROP TABLE ord_terminal_payment;

-- 0. 核对：执行前看表是否已在
SELECT COUNT(*) AS existing FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment';

-- 1. 建表
CREATE TABLE IF NOT EXISTS `ord_terminal_payment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '终端收款尝试号（TPA 开头）；即发给 near-pay 的 outOrderNo',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售主单号',
  `sub_order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售子单号；即发给 near-pay 的 bizNo',
  `terminal_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT 'near-pay 终端号（宽度同 acq_pay_order.terminal_no）',
  `pay_order_no` varchar(100) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'near-pay 支付单号（宽度同 acq_pay_order.pay_order_no）；CREATING 时为空',
  `amount_minor` bigint NOT NULL COMMENT '本次应收（最小货币单位）',
  `currency` char(3) NOT NULL COMMENT '币别',
  `product_code` varchar(32) DEFAULT NULL COMMENT '指定产品码，空 = 由 near-pay 按终端路由',
  `status` varchar(12) NOT NULL COMMENT '状态：CREATING 建单中、PENDING 待刷卡、UNKNOWN 结果待查、CLOSING 撤回中（等 near-pay 确认关单）、EXCEPTION 已付但核对不过（待人工）、RETURNED 异常收款已整笔退回（子单已释放）、SUCCEEDED 已入账、FAILED 建单被明确拒绝、EXPIRED near-pay 确认过期未付、CANCELLED near-pay 确认已关单',
  `active_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` IN ('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION') THEN `sub_order_no` END) STORED COMMENT '未决或待人工时 = 子单号，终态为空；配合唯一键保证一张子单同时只有一笔占用',
  `idem_key` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求的 Idempotency-Key',
  `request_sha256` char(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求体摘要，判定同 key 不同请求',
  `expire_at` datetime(3) NOT NULL COMMENT 'near-pay 支付单过期时间',
  `paid_minor` bigint DEFAULT NULL COMMENT '回查确认的实收',
  `pay_channel` varchar(32) DEFAULT NULL COMMENT '支付通道',
  `channel_trade_no` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '渠道交易号快照',
  `card_brand` varchar(16) DEFAULT NULL COMMENT '卡组织（near-pay 提供后才有）',
  `card_masked` varchar(24) DEFAULT NULL COMMENT 'bin6******last4（near-pay 提供后才有）；不存完整卡号',
  `entry_mode` varchar(16) DEFAULT NULL COMMENT '进卡方式：SWIPE、CHIP、CONTACTLESS',
  `fail_code` varchar(48) DEFAULT NULL COMMENT '失败或异常原因码',
  `last_event_id` varchar(96) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最后应用的结果事件号',
  `operator_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '发起员工编号',
  `settled_at` datetime(3) DEFAULT NULL COMMENT '进入终态的时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_otp_attempt` (`tenant_no`, `attempt_no`),
  UNIQUE KEY `uk_otp_idem` (`tenant_no`, `store_no`, `idem_key`),
  UNIQUE KEY `uk_otp_active` (`tenant_no`, `active_key`),
  UNIQUE KEY `uk_otp_pay_order` (`tenant_no`, `pay_order_no`),
  KEY `idx_otp_sub_order` (`tenant_no`, `sub_order_no`),
  KEY `idx_otp_reconcile` (`status`, `created_at`),
  KEY `idx_otp_store_status` (`tenant_no`, `store_no`, `status`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店销售单的指定终端收款尝试（一次尝试对应一张 near-pay 支付单）';

-- 2. 复核：应有 33 列；唯一索引 5 行（PRIMARY + 4 个 uk_otp_*）
SELECT COUNT(*) AS columns FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment';
SELECT index_name FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND non_unique = 0 GROUP BY index_name;
