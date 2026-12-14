-- 37：只改注释。交易库 6 个状态 / 用途列的注释跟上代码（27 号文档 §11.1 第 3 项，2026-12-14）：
--     ord_order.status、ord_sub_order.status 按 TradeStates 的库内短值重写；ord_payment.purpose 加 REFUND、
--     refund_no 按门店终端退款流水的用法重写；ord_terminal_payment.status 加 RETURNED；ord_terminal_refund.kind_requested 加 RETURN。
--     审查单 docs/technical/审查单-交易库-状态注释对齐-2026-12-14.md。**未经用户批准不得在 .61 执行**。
-- 目标库：.61 **n_trade_full**。脚本靠 DATABASE() 定位，执行时命令行必须带库名：
--     mysql --default-character-set=utf8mb4 n_trade_full < 37-trade-status-comments.sql （不加 --force）
-- 不改类型、可空、默认值、排序规则，不动数据、不加索引；与 10 / 29 / 32 号脚本和设计 DDL 05-n_trade.sql 的列定义逐字一致。
-- 闸门：第 0 步逐列比对线上定义（类型、可空、默认值、排序规则），6 列全对上才执行第 1–6 步，否则每步只打印 skipped。
--     每条另带 ALGORITHM=INSTANT：类型、可空、排序规则不同直接报错，不会静默重建表。
-- 锁：INSTANT 仍要短暂拿元数据锁；lock_wait_timeout 设 5 秒，遇长事务就报错退出（只是注释，事后重跑即可）。
--     执行前（只读）：SELECT * FROM information_schema.innodb_trx;（不该有挂着这几张表的长事务）
-- 可重复执行；与包无关（新旧包都不读注释），任何时候执行都可以。
-- 回退：不需要（只是说明文字）；要回退就按 10 / 29 / 32 号脚本的旧版注释再 MODIFY 一次。

SET SESSION lock_wait_timeout = 5;

-- 0. 核对：库应为 n_trade_full；下表应有 6 行、每行 matches 都为 1；@ok 为 1 才会改
SELECT DATABASE() AS db;
SELECT c.table_name, c.column_name, c.column_type, c.is_nullable, c.column_default, c.collation_name,
       (c.column_type = e.t AND c.is_nullable = e.n AND c.column_default <=> e.d AND c.collation_name = e.c) AS matches
  FROM information_schema.columns c
  JOIN (SELECT 'ord_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_sub_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_payment' AS tb, 'purpose' AS cn, 'varchar(16)' AS t, 'YES' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_payment' AS tb, 'refund_no' AS cn, 'varchar(32)' AS t, 'YES' AS n, NULL AS d, 'utf8mb4_bin' AS c
        UNION ALL SELECT 'ord_terminal_payment' AS tb, 'status' AS cn, 'varchar(12)' AS t, 'NO' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_terminal_refund' AS tb, 'kind_requested' AS cn, 'varchar(8)' AS t, 'NO' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c) e ON e.tb = c.table_name AND e.cn = c.column_name
 WHERE c.table_schema = DATABASE()
 ORDER BY c.table_name, c.column_name;
SET @ok = (SELECT COUNT(*) = 6 FROM information_schema.columns c
  JOIN (SELECT 'ord_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_sub_order' AS tb, 'status' AS cn, 'varchar(10)' AS t, 'NO' AS n, 'WAIT_PAY' AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_payment' AS tb, 'purpose' AS cn, 'varchar(16)' AS t, 'YES' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_payment' AS tb, 'refund_no' AS cn, 'varchar(32)' AS t, 'YES' AS n, NULL AS d, 'utf8mb4_bin' AS c
        UNION ALL SELECT 'ord_terminal_payment' AS tb, 'status' AS cn, 'varchar(12)' AS t, 'NO' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c
        UNION ALL SELECT 'ord_terminal_refund' AS tb, 'kind_requested' AS cn, 'varchar(8)' AS t, 'NO' AS n, NULL AS d, 'utf8mb4_0900_ai_ci' AS c) e ON e.tb = c.table_name AND e.cn = c.column_name
 WHERE c.table_schema = DATABASE()
   AND c.column_type = e.t AND c.is_nullable = e.n AND c.column_default <=> e.d AND c.collation_name = e.c);
SELECT @ok AS all_six_match;

-- 1. ord_order.status（定义取自 10-trade-full-create.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_order MODIFY COLUMN `status` varchar(10) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''支付单状态：WAIT_PAY 待付款（旧行可能是同义的 TO_PAY）、TO_POINTS 待积分确认、TO_OFF_PAY 待线下付款、TO_CH_PAY 待渠道付款（预留，暂无写入）、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_order.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. ord_sub_order.status（定义取自 10-trade-full-create.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_sub_order MODIFY COLUMN `status` varchar(10) NOT NULL DEFAULT ''WAIT_PAY'' COMMENT ''子订单状态：WAIT_PAY 待付款（旧行可能是同义的 TO_PAY）、TO_FULFILL 已付款待履约、FULFILLING 履约中、COMPLETED 已完成（门店销售单付清即完成）、CANCELLED 已取消、CLOSED 售后关闭（旧值，暂无写入）、REFUNDED 已全额退款'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_sub_order.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. ord_payment.purpose（定义取自 10-trade-full-create.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_payment MODIFY COLUMN `purpose` varchar(16) DEFAULT NULL COMMENT ''用途：PAY 付款、DEPOSIT 订金、DEPOSIT_APPLY 订金抵扣、AR_TRANSFER 转挂账、REFUND 门店终端退款（负数金额；note 记 VOID 撤销 / REFUND 退款 / RETURN 退回异常收款）'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_payment.purpose 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. ord_payment.refund_no（定义取自 10-trade-full-create.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_payment MODIFY COLUMN `refund_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''near-pay 退款单号（purpose=REFUND 的行；与 request_key 相同，超过 32 位时只写 request_key）'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_payment.refund_no 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. ord_terminal_payment.status（定义取自 29-trade-terminal-payment.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_terminal_payment MODIFY COLUMN `status` varchar(12) NOT NULL COMMENT ''状态：CREATING 建单中、PENDING 待刷卡、UNKNOWN 结果待查、CLOSING 撤回中（等 near-pay 确认关单）、EXCEPTION 已付但核对不过（待人工）、RETURNED 异常收款已整笔退回（子单已释放）、SUCCEEDED 已入账、FAILED 建单被明确拒绝、EXPIRED near-pay 确认过期未付、CANCELLED near-pay 确认已关单'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_terminal_payment.status 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. ord_terminal_refund.kind_requested（定义取自 32-trade-terminal-refund.sql）
SET @ddl = IF(@ok = 1, 'ALTER TABLE ord_terminal_refund MODIFY COLUMN `kind_requested` varchar(8) NOT NULL COMMENT ''申请的方式：AUTO / VOID / REFUND，RETURN 退回异常收款（向 near-pay 以 AUTO 预建）'', ALGORITHM=INSTANT',
  'SELECT ''列定义与预期不符，ord_terminal_refund.kind_requested 未改'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 7. 复核：定义不变、注释已更新
SELECT table_name, column_name, column_type, is_nullable, column_default, collation_name, column_comment
  FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND (table_name, column_name) IN (('ord_order','status'),('ord_sub_order','status'),('ord_payment','purpose'),
        ('ord_payment','refund_no'),('ord_terminal_payment','status'),('ord_terminal_refund','kind_requested'))
 ORDER BY table_name, column_name;
