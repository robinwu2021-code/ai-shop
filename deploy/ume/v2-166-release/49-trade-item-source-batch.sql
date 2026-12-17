-- 49：订单行记来源批次（订单改造 V2，2026-12-15；TDD-订单改造V2V3-餐饮结帐与先付）。
--     交易库 ord_item：加 source_batch_no —— 餐饮后付一桌结帐合成一张门店订单，每行记来自哪一次加菜。
--     **未经用户批准不得在 .61 / .166 执行**。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 49-trade-item-source-batch.sql。不加 --force。
-- 顺序：先于「餐饮后付结帐」第一次在新包上使用即可。新包的订单行实体不读这一列（select = false），
--       只在有值时写，所以没跑本脚本的库照常建单、查单，只有餐饮结帐写行时会报缺列。
-- 可重复执行：已有这一列的打印 skipped。lock_wait_timeout 5 秒（只管拿元数据锁）；ALGORITHM=INSTANT。
-- I11（fnb_settlement_item.idx_fsi_store_order，付款成功回写餐饮用）已在脚本 44 第 7 步，不在这里重复。
-- 回退：ALTER TABLE ord_item DROP COLUMN source_batch_no（须先确认新包已回退或不再结帐）。

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;

SET @has_tbl = (SELECT COUNT(*) > 0 FROM information_schema.tables
  WHERE table_schema = DATABASE() AND table_name = 'ord_item');
SET @has_col = (SELECT COUNT(*) > 0 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'source_batch_no');
SET @ddl = IF(@has_tbl = 1 AND @has_col = 0,
  'ALTER TABLE `ord_item` ADD COLUMN `source_batch_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''来源批次：行业结帐汇总行来自哪一次加菜（餐饮 fnb_order_batch.batch_no，订单改造 V2）；其余为空'' AFTER `deleted`, ALGORITHM=INSTANT',
  CONCAT('SELECT ''ord_item.source_batch_no 未加：', IF(@has_col = 1, '已存在', '本库没有这张表'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SELECT column_name, column_type, is_nullable, column_comment FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'ord_item' AND column_name = 'source_batch_no';
