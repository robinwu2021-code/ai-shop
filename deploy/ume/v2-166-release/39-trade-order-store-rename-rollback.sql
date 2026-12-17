-- 39 回退：把 39-trade-order-store-rename.sql 的改名改回去。**未经用户批准不得在 .61 执行**。
-- 本文件由 python3 scripts/order_store_rename.py deploy --rollback 生成。
-- 顺序：**先回旧包（停写）→ 执行本脚本**。可重复执行。
-- **新包开始建单后不能再退回旧包。** 新包建的单店零售单没有合并支付单（pay_group_no 为空），旧包按主单查单，
--     查不到这些单，也就收不了款、退不了款。执行前先核对，任何一项不为 0 就不要执行本脚本，改为修好新包继续用：
--       SELECT (SELECT COUNT(*) FROM ord_store_order WHERE pay_group_no IS NULL) AS new_sales,
--              (SELECT COUNT(*) FROM ord_terminal_payment WHERE pay_group_no IS NULL) AS new_terminal_payments,
--              (SELECT COUNT(*) FROM ord_terminal_refund WHERE pay_group_no IS NULL) AS new_terminal_refunds;
--     mysql --default-character-set=utf8mb4 n_trade_full < 39-trade-order-store-rename-rollback.sql

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS target_db;

-- 表 ord_store_order → ord_sub_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_store_order') = 1 AND (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order') = 0,
  'RENAME TABLE `ord_store_order` TO `ord_sub_order`',
  'SELECT ''ord_store_order 已改名，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 表 ord_pay_group → ord_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_pay_group') = 1 AND (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_order') = 0,
  'RENAME TABLE `ord_pay_group` TO `ord_order`',
  'SELECT ''ord_pay_group 已改名，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_order` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_order.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'replaces_pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'replaces_order_no') = 0,
  'ALTER TABLE `ord_order` RENAME COLUMN `replaces_pay_group_no` TO `replaces_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_order.replaces_pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND index_name = 'uk_pay_group_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND index_name = 'uk_order_no') = 0,
  'ALTER TABLE `ord_order` RENAME INDEX `uk_pay_group_no` TO `uk_order_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_order.uk_pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND index_name = 'idx_pay_group_replaces') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND index_name = 'idx_order_replaces') = 0,
  'ALTER TABLE `ord_order` RENAME INDEX `idx_pay_group_replaces` TO `idx_order_replaces`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_order.idx_pay_group_replaces 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_sub_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_sub_order` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_sub_order.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_sub_order` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_sub_order.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND index_name = 'idx_pay_group') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND index_name = 'idx_order') = 0,
  'ALTER TABLE `ord_sub_order` RENAME INDEX `idx_pay_group` TO `idx_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_sub_order.idx_pay_group 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND index_name = 'uk_store_order_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_sub_order' AND index_name = 'uk_sub_order_no') = 0,
  'ALTER TABLE `ord_sub_order` RENAME INDEX `uk_store_order_no` TO `uk_sub_order_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_sub_order.uk_store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_item` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_item.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_item` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_item.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_pay_group') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_order') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `idx_pay_group` TO `idx_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.idx_pay_group 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_store_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'idx_sub_order') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `idx_store_order` TO `idx_sub_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.idx_store_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'uk_ord_item_store_order_no_line_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND index_name = 'uk_ord_item_sub_order_no_line_no') = 0,
  'ALTER TABLE `ord_item` RENAME INDEX `uk_ord_item_store_order_no_line_no` TO `uk_ord_item_sub_order_no_line_no`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_item.uk_ord_item_store_order_no_line_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_payment
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_payment` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_payment.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_payment` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_payment.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_offline_record_pay_group') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_offline_record_order') = 0,
  'ALTER TABLE `ord_payment` RENAME INDEX `idx_offline_record_pay_group` TO `idx_offline_record_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_payment.idx_offline_record_pay_group 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_price_quote_allocation
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_price_quote_allocation` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_price_quote_allocation.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_price_quote_allocation' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_price_quote_allocation` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_price_quote_allocation.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_terminal_payment
SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'store_order_no') = 1,
  'ALTER TABLE `ord_terminal_payment` DROP INDEX `uk_otp_active`',
  'SELECT ''uk_otp_active 已删或无需改，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'active_key') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 0,
  'ALTER TABLE `ord_terminal_payment` DROP COLUMN `active_key`',
  'SELECT ''active_key 已删，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'idx_otp_store_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'idx_otp_sub_order') = 0,
  'ALTER TABLE `ord_terminal_payment` RENAME INDEX `idx_otp_store_order` TO `idx_otp_sub_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_terminal_payment.idx_otp_store_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND column_name = 'active_key') = 0,
  'ALTER TABLE `ord_terminal_payment` ADD COLUMN `active_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` IN (''CREATING'',''PENDING'',''UNKNOWN'',''CLOSING'',''EXCEPTION'') THEN `sub_order_no` END) STORED COMMENT ''未决或待人工时 = 子单号，终态为空；配合唯一键保证一张子单同时只有一笔占用'' AFTER `status`',
  'SELECT ''active_key 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment' AND index_name = 'uk_otp_active') = 0,
  'ALTER TABLE `ord_terminal_payment` ADD UNIQUE KEY `uk_otp_active` (`tenant_no`, `active_key`)',
  'SELECT ''uk_otp_active 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_terminal_refund
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_refund.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_refund.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND index_name = 'idx_otr_pay_group') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_refund' AND index_name = 'idx_otr_order') = 0,
  'ALTER TABLE `ord_terminal_refund` RENAME INDEX `idx_otr_pay_group` TO `idx_otr_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_terminal_refund.idx_otr_pay_group 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_fulfillment
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND index_name = 'ix_industry_fulfillment_store') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment' AND index_name = 'ix_industry_fulfillment_sub') = 0,
  'ALTER TABLE `ord_fulfillment` RENAME INDEX `ix_industry_fulfillment_store` TO `ix_industry_fulfillment_sub`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_fulfillment.ix_industry_fulfillment_store 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_fulfillment_unit
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_fulfillment_unit` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment_unit.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_fulfillment_unit` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_fulfillment_unit.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- biz_print_fact
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `biz_print_fact` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''biz_print_fact.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'biz_print_fact' AND column_name = 'order_no') = 0,
  'ALTER TABLE `biz_print_fact` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''biz_print_fact.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_after_sale
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'order_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `pay_group_no` TO `order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'replacement_store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND column_name = 'replacement_sub_order_no') = 0,
  'ALTER TABLE `ord_after_sale` RENAME COLUMN `replacement_store_order_no` TO `replacement_sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.replacement_store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND index_name = 'idx_store_order') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND index_name = 'idx_sub_order') = 0,
  'ALTER TABLE `ord_after_sale` RENAME INDEX `idx_store_order` TO `idx_sub_order`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_after_sale.idx_store_order 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_after_sale_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_after_sale_item` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale_item.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND index_name = 'idx_ord_after_sale_item_store') = 1 AND (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale_item' AND index_name = 'idx_ord_after_sale_item_sub') = 0,
  'ALTER TABLE `ord_after_sale_item` RENAME INDEX `idx_ord_after_sale_item_store` TO `idx_ord_after_sale_item_sub`, ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''ord_after_sale_item.idx_ord_after_sale_item_store 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_refund_obligation
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_refund_obligation' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_refund_obligation' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_refund_obligation` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_refund_obligation.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_appointment_item
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_appointment_item' AND column_name = 'store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'ord_appointment_item' AND column_name = 'sub_order_no') = 0,
  'ALTER TABLE `ord_appointment_item` RENAME COLUMN `store_order_no` TO `sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_appointment_item.store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- chn_order
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_store_order_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_sub_order_no') = 0,
  'ALTER TABLE `chn_order` RENAME COLUMN `core_store_order_no` TO `core_sub_order_no`, ALGORITHM=INSTANT',
  'SELECT ''chn_order.core_store_order_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_pay_group_no') = 1 AND (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'chn_order' AND column_name = 'core_order_ref') = 0,
  'ALTER TABLE `chn_order` RENAME COLUMN `core_pay_group_no` TO `core_order_ref`, ALGORITHM=INSTANT',
  'SELECT ''chn_order.core_pay_group_no 已改名或不存在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;


-- 复核：应有 ord_order、ord_sub_order，没有 ord_pay_group、ord_store_order
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN ('ord_order','ord_sub_order','ord_pay_group','ord_store_order');
SHOW CREATE TABLE ord_terminal_payment;
