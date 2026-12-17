-- 44：订单页、现金标签、收款推送、餐饮回写的索引（订单改造 D4，2026-12-15；订单调用链与查询方案 §6）。
--     交易库 ord_store_order：I1 idx_store_channel_time、I2 idx_store_channel_paystate、I3 idx_store_progress；
--     交易库 ord_payment：I5 idx_payment_store_order、I6 idx_payment_store_method_time；
--     payment_collection_receipt：I7 idx_collection_store；fnb_settlement_item：I11 idx_fsi_store_order。
--     I4（门店订单按结账操作号去重）要等 operation_no 落到门店订单上（K3），本脚本不建；I8–I10 在 near-pay（12-21）。
--     **未经用户批准不得在 .61 执行**。
-- 目标库：哪张表在哪个库就对哪个库跑一遍，每步先看本库有没有这张表、这些列，没有就打印 skipped：
--     mysql --default-character-set=utf8mb4 n_trade_full < 44-trade-order-page-indexes.sql   （I1–I3、I5、I6，**需 42 已执行**）
--     再对存放 payment_collection_receipt、fnb_settlement_item 的库各跑一遍（I7、I11）。不加 --force。
-- 只加索引，不改数据：ALGORITHM=INPLACE、LOCK=NONE，建索引期间读写照常；已存在的跳过，可重复执行。
--     新旧包都不依赖这些索引（只影响查询快慢），先跑后跑都行。lock_wait_timeout 5 秒（只管拿元数据锁）。
-- 旧索引 idx_sub_order_store、idx_entity_status 本脚本**不删**：要先确认报表不用它们（见 README）。
-- 回退：ALTER TABLE … DROP INDEX …（逐条）。

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;

-- 1. I1 ord_store_order.idx_store_channel_time
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 5 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name IN ('tenant_no','store_no','order_channel','checkout_at','id'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_store_channel_time');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_store_order` ADD INDEX `idx_store_channel_time` (`tenant_no`, `store_no`, `order_channel`, `checkout_at`, `id`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_store_order.idx_store_channel_time 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. I2 ord_store_order.idx_store_channel_paystate
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 6 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name IN ('tenant_no','store_no','order_channel','pay_state','checkout_at','id'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_store_channel_paystate');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_store_order` ADD INDEX `idx_store_channel_paystate` (`tenant_no`, `store_no`, `order_channel`, `pay_state`, `checkout_at`, `id`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_store_order.idx_store_channel_paystate 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. I3 ord_store_order.idx_store_progress
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 5 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND column_name IN ('tenant_no','store_no','progress','created_at','id'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_store_order' AND index_name = 'idx_store_progress');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_store_order` ADD INDEX `idx_store_progress` (`tenant_no`, `store_no`, `progress`, `created_at`, `id`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_store_order.idx_store_progress 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. I5 ord_payment.idx_payment_store_order
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 2 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name IN ('tenant_no','store_order_no'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_payment_store_order');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_payment` ADD INDEX `idx_payment_store_order` (`tenant_no`, `store_order_no`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_payment.idx_payment_store_order 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. I6 ord_payment.idx_payment_store_method_time
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 5 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND column_name IN ('tenant_no','store_no','method','received_at','id'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'ord_payment' AND index_name = 'idx_payment_store_method_time');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `ord_payment` ADD INDEX `idx_payment_store_method_time` (`tenant_no`, `store_no`, `method`, `received_at`, `id`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''ord_payment.idx_payment_store_method_time 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. I7 payment_collection_receipt.idx_collection_store
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 3 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'payment_collection_receipt' AND column_name IN ('entity_no','store_no','created_at'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'payment_collection_receipt' AND index_name = 'idx_collection_store');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `payment_collection_receipt` ADD INDEX `idx_collection_store` (`entity_no`, `store_no`, `created_at`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''payment_collection_receipt.idx_collection_store 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 7. I11 fnb_settlement_item.idx_fsi_store_order
SET @has_cols = (SELECT COUNT(DISTINCT column_name) = 1 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'fnb_settlement_item' AND column_name IN ('store_order_no'));
SET @has_idx = (SELECT COUNT(*) > 0 FROM information_schema.statistics
  WHERE table_schema = DATABASE() AND table_name = 'fnb_settlement_item' AND index_name = 'idx_fsi_store_order');
SET @ddl = IF(@has_cols = 1 AND @has_idx = 0,
  'ALTER TABLE `fnb_settlement_item` ADD INDEX `idx_fsi_store_order` (`store_order_no`), ALGORITHM=INPLACE, LOCK=NONE',
  CONCAT('SELECT ''fnb_settlement_item.idx_fsi_store_order 未建：', IF(@has_idx = 1, '已存在', '本库没有这张表或缺列'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 核对：本库里这几个索引
SELECT table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
  FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND index_name IN ('idx_store_channel_time','idx_store_channel_paystate','idx_store_progress','idx_payment_store_order','idx_payment_store_method_time','idx_collection_store','idx_fsi_store_order')
 GROUP BY table_name, index_name ORDER BY table_name, index_name;
