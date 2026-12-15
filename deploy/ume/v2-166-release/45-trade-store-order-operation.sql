-- 45：零售单店不再建合并支付单（订单改造 K3，2026-12-15；TDD-订单改造第3波后半-零售单店不建合并支付单）。
--     交易库 ord_store_order：加 operation_no 并从唯一对应的合并支付单回填；加唯一键 uk_store_client_no、索引 I4 idx_store_operation；
--     ord_terminal_payment、ord_terminal_refund（以及仍为 NOT NULL 的 ord_store_order）：pay_group_no 改为可空（单店门店订单没有合并支付单）。
--     **未经用户批准不得在 .61 执行**。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 45-trade-store-order-operation.sql   （**需 42 已执行**）。不加 --force。
-- 顺序：**先于含 K3 的新包**（新包建单写 operation_no、按 uk_store_client_no 兜并发）；旧包不读这些列，先跑无妨。
-- 可重复执行：每步先看列、索引在不在，已做的打印 skipped。lock_wait_timeout 5 秒（只管拿元数据锁）。
-- 本地单号有重复时不建唯一键，打印重复的组数，要人工处理后重跑。
-- 回退：DROP INDEX uk_store_client_no、idx_store_operation；DROP COLUMN operation_no；两张终端表的 pay_group_no 改回 NOT NULL（须先确认没有空值）。

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;

-- 1. ord_store_order.operation_no
SET @has_tbl = (SELECT COUNT(*) > 0 FROM information_schema.tables
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order');
SET @has_col = (SELECT COUNT(*) > 0 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'operation_no');
SET @ddl = IF(@has_tbl = 1 AND @has_col = 0,
  'ALTER TABLE `ord_store_order` ADD COLUMN `operation_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''建单操作号：零售为建单幂等键的摘要，同一操作只建一张单（订单改造 K3，从 ord_pay_group 搬来）'' AFTER `replaces_store_order_no`, ALGORITHM=INSTANT',
  CONCAT('SELECT ''ord_store_order.operation_no 未加：', IF(@has_col = 1, '已存在', '本库没有这张表'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 回填：合并支付单下只有这一张门店订单时抄 operation_no（多店的说不清，留空）；不改 updated_at
SET @has_col = (SELECT COUNT(*) > 0 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'operation_no');
SET @dml = IF(@has_col = 1,
  'UPDATE ord_store_order s JOIN ord_pay_group g ON g.tenant_no = s.tenant_no AND g.pay_group_no = s.pay_group_no
     JOIN (SELECT pay_group_no FROM ord_store_order WHERE pay_group_no IS NOT NULL GROUP BY pay_group_no HAVING COUNT(*) = 1) one
       ON one.pay_group_no = s.pay_group_no
   SET s.operation_no = g.operation_no, s.updated_at = s.updated_at
   WHERE s.operation_no IS NULL AND g.operation_no IS NOT NULL',
  'SELECT ''operation_no 回填跳过：没有这一列'' AS skipped');
PREPARE s FROM @dml; EXECUTE s; SET @backfilled = ROW_COUNT(); DEALLOCATE PREPARE s;
SELECT @backfilled AS operation_no_backfilled;

-- 3. 唯一键 uk_store_client_no：先查重复
SET @dups = (SELECT COUNT(*) FROM (SELECT 1 FROM ord_store_order WHERE client_order_no IS NOT NULL
  GROUP BY tenant_no, store_no, client_order_no HAVING COUNT(*) > 1) d);
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'uk_store_client_no');
SET @ddl = IF(@has_tbl = 1 AND @has_idx = 0 AND @dups = 0,
  'ALTER TABLE `ord_store_order` ADD UNIQUE KEY `uk_store_client_no` (`tenant_no`, `store_no`, `client_order_no`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_store_order.uk_store_client_no 未建：', IF(@has_idx = 1, '已存在',
    IF(@dups > 0, CONCAT('本地单号重复 ', @dups, ' 组，人工处理后重跑'), '本库没有这张表')), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. I4 idx_store_operation
SET @has_col = (SELECT COUNT(*) > 0 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'operation_no');
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_store_operation');
SET @ddl = IF(@has_col = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_store_order` ADD INDEX `idx_store_operation` (`tenant_no`, `store_no`, `operation_no`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_store_order.idx_store_operation 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. 终端收款尝试 pay_group_no 可空
SET @nullable = (SELECT is_nullable FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'pay_group_no');
SET @ddl = IF(@nullable = 'NO',
  'ALTER TABLE `ord_terminal_payment` MODIFY COLUMN `pay_group_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''合并支付单号；单店门店订单为空（订单改造 K3）'', ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_terminal_payment.pay_group_no 未改：', IF(@nullable = 'YES', '已可空', '本库没有这张表'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. 终端退款尝试 pay_group_no 可空
SET @nullable = (SELECT is_nullable FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'pay_group_no');
SET @ddl = IF(@nullable = 'NO',
  'ALTER TABLE `ord_terminal_refund` MODIFY COLUMN `pay_group_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''合并支付单号；单店门店订单为空（订单改造 K3）'', ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_terminal_refund.pay_group_no 未改：', IF(@nullable = 'YES', '已可空', '本库没有这张表'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 7. 门店订单 pay_group_no 可空（设计库本来就可空；旧链或测试库若还是 NOT NULL 就放宽，长度、排序规则、注释照旧）
SELECT is_nullable, column_type, collation_name, column_comment INTO @nullable, @ctype, @coll, @cmt
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'pay_group_no';
SET @ddl = IF(@nullable = 'NO',
  CONCAT('ALTER TABLE `ord_store_order` MODIFY COLUMN `pay_group_no` ', @ctype,
    IF(@coll IS NULL, '', CONCAT(' COLLATE ', @coll)), ' DEFAULT NULL COMMENT ', QUOTE(@cmt), ', ALGORITHM=INPLACE, LOCK=NONE'),
  CONCAT('SELECT ''ord_store_order.pay_group_no 未改：', IF(@nullable = 'YES', '已可空', '本库没有这张表'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
