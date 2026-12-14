-- 32：交易库新增 ord_terminal_refund（门店销售单的终端退款尝试，TDD-POS统一登录与角色权限 S-7）。
--     表结构待用户批准（审查单-交易库-ord_terminal_refund-2026-12-13.md）；在 .61 交易库执行另需用户批准。
--     可重复执行：表已在则跳过。只加表，不改任何已有表。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（源：retail-ddl/terminal-payment-tables.sql）。
-- 回退（仅当无业务数据时）：DROP TABLE ord_terminal_refund;

-- 0. 核对：执行前看表是否已在
SELECT COUNT(*) AS existing FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund';

-- 1. 建表
CREATE TABLE IF NOT EXISTS `ord_terminal_refund` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `refund_attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '终端退款尝试号（TRA 开头）；即发给 near-pay 的 outRefundNo',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售主单号',
  `sub_order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售子单号',
  `payment_attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '原终端收款尝试号（ord_terminal_payment.attempt_no）',
  `pay_order_no` varchar(100) COLLATE utf8mb4_bin NOT NULL COMMENT 'near-pay 原支付单号',
  `refund_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'near-pay 退款单号（也是终端刷卡信封 AAD 的 requestNo）；预建成功前为空',
  `kind_requested` varchar(8) NOT NULL COMMENT '申请的方式：AUTO / VOID / REFUND，RETURN 退回异常收款（向 near-pay 以 AUTO 预建）',
  `kind` varchar(8) DEFAULT NULL COMMENT 'near-pay 判定的方式：VOID 撤销（不刷卡）/ REFUND 退款',
  `need_card` tinyint DEFAULT NULL COMMENT '执行时是否要刷原卡',
  `amount_minor` bigint NOT NULL COMMENT '退款金额（最小货币单位）',
  `currency` char(3) NOT NULL COMMENT '币别',
  `reason` varchar(128) DEFAULT NULL COMMENT '退款原因（店员填写）',
  `status` varchar(12) NOT NULL COMMENT '状态：PREPARING 预建中、UNKNOWN 预建结果待查、PREPARED 待终端执行、PROCESSING 执行中、SUCCEEDED 已退、FAILED 预建被拒或执行失败、EXPIRED 过期未执行',
  `operator_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '申请人员工号（mch_account_no）',
  `approver_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '店长员工号（凭授权单时）；申请人自己有退款权限时为空',
  `grant_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '核销的店长授权单号（mch_manager_grant.grant_no）',
  `idem_key` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求的 Idempotency-Key',
  `request_sha256` char(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求体摘要，判定同 key 不同请求',
  `expire_at` datetime(3) DEFAULT NULL COMMENT 'near-pay 预建单的执行时限',
  `fail_code` varchar(48) DEFAULT NULL COMMENT '失败原因码',
  `settled_at` datetime(3) DEFAULT NULL COMMENT '进入终态的时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_otr_attempt` (`tenant_no`, `refund_attempt_no`),
  UNIQUE KEY `uk_otr_idem` (`tenant_no`, `store_no`, `idem_key`),
  UNIQUE KEY `uk_otr_refund` (`tenant_no`, `refund_no`),
  KEY `idx_otr_order` (`tenant_no`, `order_no`),
  KEY `idx_otr_reconcile` (`status`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店销售单的终端退款尝试（一次尝试对应一张 near-pay 预建退款单）';

-- 2. 复核：应有 31 列；唯一索引 4 行（PRIMARY + 3 个 uk_otr_*）
SELECT COUNT(*) AS columns FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund';
SELECT index_name FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND non_unique = 0 GROUP BY index_name;
