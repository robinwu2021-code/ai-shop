-- 39：订单改名 D1a —— ord_sub_order → ord_store_order（门店订单），ord_order → ord_pay_group（合并支付单），
--     sub_order_no → store_order_no，指向主单的 order_no → pay_group_no，带旧称呼的索引一起改名。
--     设计 docs/technical/TDD-订单改名D1a-表与列.md。**未经用户批准不得在 .61 执行**。
-- 本文件由 python3 scripts/order_store_rename.py deploy 生成，清单只在那个脚本里；改清单后重新生成，不要手改。
-- 目标库：.61 **n_trade_full**（.81 交易句柄所指）。脚本靠 DATABASE() 定位，命令行必须带库名：
--     mysql --default-character-set=utf8mb4 n_trade_full < 39-trade-order-store-rename.sql （不加 --force）
-- 可重复执行：每一步先查 information_schema，已改过就跳过；中途失败修好后从头重跑。
-- 顺序：**停 .81 交易写入（维护窗口）→ 执行本脚本 → 换新包**。改名后旧包读不到表；新包读不到旧表。不能先换包。
-- 时长：改表名、改列名、改索引名只动元数据；ord_terminal_payment 的生成列 active_key 依赖 sub_order_no，
--     MySQL 不许直接改名，要先删 uk_otp_active 与 active_key、改名后再加回（STORED 列会整表重建，现有 27 行，秒级）。
--     删掉到加回之间唯一键不在，所以必须在停写的窗口里跑。
-- 执行前（只读）：SELECT VERSION();（须 ≥ 8.0.29）；SHOW PROCESSLIST;（不能有挂着这些表的长事务）
-- 回退：**先回旧包**，再执行 39-trade-order-store-rename-rollback.sql。

SET SESSION lock_wait_timeout = 5;

-- 0. 核对（第一行应为 n_trade_full）
SELECT DATABASE() AS target_db;
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN ('ord_order','ord_sub_order','ord_pay_group','ord_store_order');

-- 表 ord_sub_order → ord_store_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order') = 1 AND (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_store_order') = 0,
  'RENAME TABLE `ord_sub_order` TO `ord_store_order`',
  'SELECT ''ord_sub_order 已改名，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 表 ord_order → ord_pay_group
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_order') = 1 AND (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group') = 0,
  'RENAME TABLE `ord_order` TO `ord_pay_group`',
  'SELECT ''ord_order 已改名，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_pay_group
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_pay_group` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_pay_group.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND column_name = 'replaces_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND column_name = 'replaces_pay_group_no') = 0,
  'ALTER TABLE `ord_pay_group` RENAME COLUMN `replaces_order_no` TO `replaces_pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_pay_group.replaces_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND index_name = 'uk_order_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND index_name = 'uk_pay_group_no') = 0,
  'ALTER TABLE `ord_pay_group` RENAME INDEX `uk_order_no` TO `uk_pay_group_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_pay_group.uk_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND index_name = 'idx_order_replaces') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group' AND index_name = 'idx_pay_group_replaces') = 0,
  'ALTER TABLE `ord_pay_group` RENAME INDEX `idx_order_replaces` TO `idx_pay_group_replaces`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_pay_group.idx_order_replaces 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_store_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_store_order` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_store_order` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_pay_group') = 0,
  'ALTER TABLE `ord_store_order` RENAME INDEX `idx_order` TO `idx_pay_group`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_store_order.idx_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'uk_sub_order_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'uk_store_order_no') = 0,
  'ALTER TABLE `ord_store_order` RENAME INDEX `uk_sub_order_no` TO `uk_store_order_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_store_order.uk_sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_item` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_item.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_item` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_item.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_pay_group') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `idx_order` TO `idx_pay_group`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.idx_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_sub_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_store_order') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `idx_sub_order` TO `idx_store_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.idx_sub_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'uk_ord_item_sub_order_no_line_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'uk_ord_item_store_order_no_line_no') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `uk_ord_item_sub_order_no_line_no` TO `uk_ord_item_store_order_no_line_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.uk_ord_item_sub_order_no_line_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_payment
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_payment` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_payment.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_payment` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_payment.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_offline_record_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_offline_record_pay_group') = 0,
  'ALTER TABLE `ord_payment` RENAME INDEX `idx_offline_record_order` TO `idx_offline_record_pay_group`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_payment.idx_offline_record_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_price_quote_allocation
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_price_quote_allocation` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_price_quote_allocation.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_price_quote_allocation` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_price_quote_allocation.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_terminal_payment
SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'sub_order_no') = 1,
  'ALTER TABLE `ord_terminal_payment` DROP INDEX `uk_otp_active`',
  'SELECT ''uk_otp_active 已删或无需改，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'active_key') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 0,
  'ALTER TABLE `ord_terminal_payment` DROP COLUMN `active_key`',
  'SELECT ''active_key 已删，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'idx_otp_sub_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'idx_otp_store_order') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME INDEX `idx_otp_sub_order` TO `idx_otp_store_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_terminal_payment.idx_otp_sub_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'active_key') = 0,
  'ALTER TABLE `ord_terminal_payment` ADD COLUMN `active_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` IN (''CREATING'',''PENDING'',''UNKNOWN'',''CLOSING'',''EXCEPTION'') THEN `store_order_no` END) STORED COMMENT ''未决或待人工时 = 子单号，终态为空；配合唯一键保证一张子单同时只有一笔占用'' AFTER `status`',
  'SELECT ''active_key 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 0,
  'ALTER TABLE `ord_terminal_payment` ADD UNIQUE KEY `uk_otp_active` (`tenant_no`, `active_key`)',
  'SELECT ''uk_otp_active 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_terminal_refund
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_refund.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_refund.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND index_name = 'idx_otr_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND index_name = 'idx_otr_pay_group') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME INDEX `idx_otr_order` TO `idx_otr_pay_group`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_terminal_refund.idx_otr_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_fulfillment
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND index_name = 'ix_industry_fulfillment_sub') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND index_name = 'ix_industry_fulfillment_store') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME INDEX `ix_industry_fulfillment_sub` TO `ix_industry_fulfillment_store`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_fulfillment.ix_industry_fulfillment_sub 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_fulfillment_unit
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_fulfillment_unit` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment_unit.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_fulfillment_unit` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment_unit.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- biz_print_fact
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `biz_print_fact` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''biz_print_fact.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `biz_print_fact` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''biz_print_fact.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_after_sale
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'pay_group_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `order_no` TO `pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'replacement_sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'replacement_store_order_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `replacement_sub_order_no` TO `replacement_store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.replacement_sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND index_name = 'idx_sub_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND index_name = 'idx_store_order') = 0,
  'ALTER TABLE `ord_after_sale` RENAME INDEX `idx_sub_order` TO `idx_store_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_after_sale.idx_sub_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_after_sale_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_after_sale_item` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale_item.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND index_name = 'idx_ord_after_sale_item_sub') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND index_name = 'idx_ord_after_sale_item_store') = 0,
  'ALTER TABLE `ord_after_sale_item` RENAME INDEX `idx_ord_after_sale_item_sub` TO `idx_ord_after_sale_item_store`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_after_sale_item.idx_ord_after_sale_item_sub 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_refund_obligation
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_refund_obligation' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_refund_obligation' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_refund_obligation` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_refund_obligation.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_appointment_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_appointment_item' AND column_name = 'sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_appointment_item' AND column_name = 'store_order_no') = 0,
  'ALTER TABLE `ord_appointment_item` RENAME COLUMN `sub_order_no` TO `store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_appointment_item.sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- chn_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_sub_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_store_order_no') = 0,
  'ALTER TABLE `chn_order` RENAME COLUMN `core_sub_order_no` TO `core_store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''chn_order.core_sub_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_order_ref') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_pay_group_no') = 0,
  'ALTER TABLE `chn_order` RENAME COLUMN `core_order_ref` TO `core_pay_group_no`, ALGORITHM=INSTANT',
  'SELECT ''chn_order.core_order_ref 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;


-- 复核：下面一句应为空（这些表里不再有旧列名）
SELECT table_name, column_name FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name IN ('ord_pay_group','ord_store_order','ord_item','ord_payment','ord_price_quote_allocation','ord_terminal_payment',
                      'ord_terminal_refund','ord_fulfillment','ord_fulfillment_unit','biz_print_fact','ord_after_sale',
                      'ord_after_sale_item','ord_refund_obligation','ord_appointment_item','chn_order')
   AND column_name IN ('sub_order_no','order_no','replacement_sub_order_no','core_sub_order_no','core_order_ref','replaces_order_no');
SHOW CREATE TABLE ord_terminal_payment;
SELECT COUNT(*) AS store_orders FROM ord_store_order;
SELECT COUNT(*) AS pay_groups FROM ord_pay_group;
