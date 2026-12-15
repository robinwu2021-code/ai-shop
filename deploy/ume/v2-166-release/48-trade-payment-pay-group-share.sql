-- 48：合并支付单付款按门店订单分摊（订单改造 K4，2026-12-15；TDD-订单改造K4-多店合并支付分摊）。
--     交易库 ord_payment：唯一键 uk_ord_payment_pay_order_no 由 (pay_order_no) 改为 (pay_order_no, store_order_no)
--     —— 一张合并支付的收款单要记 N 行（各门店订单各一行，同一个支付单号）。
--     **未经用户批准不得在 .61 执行**。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 48-trade-payment-pay-group-share.sql   （**需 39 已执行**）。不加 --force。
-- 顺序：**先于含 K4 的新包**（新包付款成功写 N 行，旧唯一键会让第二行插不进、只告警）；旧包只写一行，先跑无妨。
-- 可重复执行：已是两列的打印 skipped。lock_wait_timeout 5 秒（只管拿元数据锁）；在线 DDL（INPLACE、LOCK=NONE）。
-- 回退：唯一键改回 (pay_order_no)，须先确认没有同一支付单号的多行（SELECT pay_order_no FROM ord_payment
--       WHERE pay_order_no IS NOT NULL GROUP BY pay_order_no HAVING COUNT(*) > 1）。

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;

SET @cols = (SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'uk_ord_payment_pay_order_no');
SET @ddl = IF(@cols = 'pay_order_no',
  'ALTER TABLE `ord_payment` DROP INDEX `uk_ord_payment_pay_order_no`, ADD UNIQUE KEY `uk_ord_payment_pay_order_no` (`pay_order_no`, `store_order_no`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''uk_ord_payment_pay_order_no 未改：', IFNULL(CONCAT('现为 ', @cols), '本库没有这个唯一键'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SELECT index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'uk_ord_payment_pay_order_no'
  GROUP BY index_name;
