-- 54：多收付款通知表（审查单-交易库-多收付款通知表-2026-12-23；TDD-多收付款通知接收 §4.1）。
-- 库：n_trade_full。**没有执行过；须独立审查后由用户安排执行，先于含本功能的包。**
-- 只新建一张空表，不动任何现有表。可重复执行。结构与模块迁移 V18__payment_exception_notice.sql 相同。
SELECT DATABASE() AS db;
CREATE TABLE IF NOT EXISTS `ord_payment_exception_notice` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `exception_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '支付侧的异常号，一笔多收一个',
  `kind` varchar(16) COLLATE utf8mb4_bin NOT NULL COMMENT '原因：LATE 支付单关闭后才到账、DUPLICATE 同一支付单又付成一笔',
  `store_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `biz_type` varchar(16) COLLATE utf8mb4_bin NOT NULL COMMENT '支付单的业务类型：STORE_ORDER 门店订单、MALL_ORDER 商城单、PAY_GROUP 合并支付、FOOD_CHECK 餐饮先付、BIZ_COLLECT 直接收款',
  `biz_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '业务单号：STORE_ORDER 是门店订单号，BIZ_COLLECT 是收款单号，其余是合并支付单号',
  `pay_order_no` varchar(100) COLLATE utf8mb4_bin NOT NULL COMMENT '支付单号',
  `payment_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '多收的那一笔付款号',
  `exception_amount` bigint NOT NULL COMMENT '多收的这一笔金额（最小货币单位），不是订单金额；只供显示',
  `currency` char(3) COLLATE utf8mb4_bin NOT NULL COMMENT '币种',
  `detected_at` datetime(3) NOT NULL COMMENT '支付侧发现的时间（UTC）',
  `result` varchar(16) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '处理结果：空 待处理、RETURNED 已原路退回、IGNORED 核对后不退',
  `refund_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '支付侧退款单号，已退回才有',
  `closed_at` datetime(3) DEFAULT NULL COMMENT '处理完的时间（UTC）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常、1 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_payment_exception_no` (`tenant_no`, `exception_no`),
  KEY `idx_payment_exception_biz` (`tenant_no`, `biz_no`),
  KEY `idx_payment_exception_pay_order` (`tenant_no`, `pay_order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='多收付款通知：支付侧告知的多收付款与处理结果，只供订单上显示';
SELECT COUNT(*) AS columns_21 FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_payment_exception_notice';
