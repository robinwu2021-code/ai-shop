-- 30：ord_terminal_payment 加 4 列（卡资料来源、授权码、付款时间、已退累计）。P3 刷卡任务书 S-6 / S-8；
--     审查单 docs/technical/审查单-交易库-ord_terminal_payment-加列-2026-12-11.md。
--     **未经用户批准不得在 .61 执行**。只加可空列 / 有默认值的列，不改已有列的类型与约束，不加索引。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（源：retail-ddl/terminal-payment-tables.sql）。
-- 可重复执行：每列先查 information_schema，已在就跳过。
-- 回退（仅当这些列无业务数据时）：ALTER TABLE ord_terminal_payment DROP COLUMN auth_code, DROP COLUMN card_source,
--     DROP COLUMN paid_at, DROP COLUMN refunded_minor;

-- 0. 核对：执行前看表与列
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment'
   AND column_name IN ('auth_code', 'card_source', 'paid_at', 'refunded_minor');

-- 1. 加列（显式 ALGORITHM=INSTANT：不能即时加列就报错，不会静默重建表）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_terminal_payment' AND column_name = 'auth_code') = 0,
  'ALTER TABLE ord_terminal_payment
     ADD COLUMN `auth_code` varchar(16) DEFAULT NULL COMMENT ''发卡行授权码（蓝新 Auth；near-pay 提供后才有）'' AFTER `entry_mode`,
     ADD COLUMN `card_source` varchar(8) DEFAULT NULL COMMENT ''卡资料与授权码的来源：QUERY 回查 near-pay、EVENT 取自结果推送（回查尚未返回这些字段时）'' AFTER `auth_code`,
     ADD COLUMN `paid_at` datetime(3) DEFAULT NULL COMMENT ''near-pay 确认付款成功的时间'' AFTER `card_source`,
     ADD COLUMN `refunded_minor` bigint NOT NULL DEFAULT 0 COMMENT ''已退金额累计（终端发起的撤销 / 退款，按 REFUND_SUCCEEDED 回查后入账）'' AFTER `paid_at`,
     ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment 已有新列，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 1b. 只改两列注释（类型、可空、默认值与 29 号一致）。与加列分开，避免整条 ALTER 退成重建表。可重复执行
ALTER TABLE ord_terminal_payment
  MODIFY COLUMN `card_masked` varchar(24) DEFAULT NULL COMMENT '卡号遮罩 **** last4（near-pay 提供后才有）；不存 BIN 与完整卡号',
  MODIFY COLUMN `entry_mode` varchar(16) DEFAULT NULL COMMENT '进卡方式：CHIP、CONTACTLESS、SWIPE、MANUAL';

-- 2. 复核
SELECT column_name, column_type, is_nullable, column_default FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment'
   AND column_name IN ('card_masked', 'entry_mode', 'auth_code', 'card_source', 'paid_at', 'refunded_minor')
 ORDER BY ordinal_position;
