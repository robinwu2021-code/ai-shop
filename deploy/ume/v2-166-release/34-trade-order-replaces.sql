-- 34：ord_order 加 replaces_order_no 与索引（22 号 D2：保留原单另开新单时，新单记它替代了哪张原单）。
--     审查单 docs/technical/审查单-交易库-ord_order-replaces_order_no-2026-12-14.md。
--     **未经用户批准不得在 .61 执行**。只加可空列与一个普通索引，不改已有列。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（scripts/gen-retail-ddl.py ADD_COLUMNS / NAMED_INDEX）。
-- 可重复执行：先查 information_schema，已在就跳过。
-- 回退（仅当该列无业务数据时）：ALTER TABLE ord_order DROP INDEX idx_order_replaces, DROP COLUMN replaces_order_no;

-- 0. 核对
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'replaces_order_no';

-- 1. 加列（INSTANT：不能即时加列就报错，不静默重建表）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_order' AND column_name = 'replaces_order_no') = 0,
  'ALTER TABLE ord_order
     ADD COLUMN `replaces_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''这张门店销售单替代的原单号（OD）：原单刷卡结果不明、保留原单另开新单时由收银端带上；原单之后才付成功的那笔判为异常收款 DUPLICATE_AFTER_REORDER'' AFTER `deleted`,
     ALGORITHM=INSTANT',
  'SELECT ''ord_order 已有 replaces_order_no，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 加索引（在线 INPLACE，不锁写）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()
    AND table_name = 'ord_order' AND index_name = 'idx_order_replaces') = 0,
  'ALTER TABLE ord_order ADD KEY `idx_order_replaces` (`tenant_no`, `store_no`, `replaces_order_no`), ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''idx_order_replaces 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. 复核
SELECT column_name, column_type, is_nullable, column_default FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_order' AND column_name = 'replaces_order_no';
SHOW INDEX FROM ord_order WHERE Key_name = 'idx_order_replaces';
