-- 34：ord_order 加 replaces_order_no 与索引（22 号 D2：保留原单另开新单时，新单记它替代了哪张原单）。
--     审查单 docs/technical/审查单-交易库-ord_order-replaces_order_no-2026-12-14.md。
--     **未经用户批准不得在 .61 执行**。只加可空列与一个普通索引，不改已有列。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（scripts/gen-retail-ddl.py ADD_COLUMNS / NAMED_INDEX）。
-- 可重复执行：先查 information_schema，已在就跳过。
-- 目标库：.61 **n_trade_full**（.81 交易句柄所指）。脚本靠 DATABASE() 定位，执行时命令行必须带库名：
--     mysql --default-character-set=utf8mb4 n_trade_full < 34-trade-order-replaces.sql （不加 --force）
-- 顺序：**先执行本脚本，再换新包**。新包里由设计 DDL 生成的实体 ai.neargo.shop.store.entity.OrdOrder 含这一列（OrderPlacementPortImpl 整行读 ord_order），门店销售单下单、刷卡入账也按列名查它，没加列会报 Unknown column。
--     门店销售单走的旧实体 ai.neargo.shop.trade.entity.OrdOrder 不带这一列，有意按列名字符串读写（StoreOrderServiceImpl、StoreTerminalPaymentServiceImpl）；2026-12-14 按 27 号文档 §11.1 第 5 项补注，脚本内容未改。
-- 执行前（只读）：SELECT VERSION();（须 ≥ 8.0.29，INSTANT 才能在任意位置加列；更低版本会直接报错，不会重建表）
--   SELECT TOTAL_ROW_VERSIONS FROM information_schema.innodb_tables WHERE name='n_trade_full/ord_order';（须 < 64）
--   SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_trade_full' AND table_name='ord_order' AND column_name='deleted';（须为 1）
--   SHOW PROCESSLIST;（不能有挂着 ord_order 的长事务：加列、建索引首尾都要短暂拿元数据锁）
-- 回退：**先回旧包**，确认 SELECT COUNT(*) FROM ord_order WHERE replaces_order_no IS NOT NULL 为 0，再
--   ALTER TABLE ord_order DROP INDEX idx_order_replaces, DROP COLUMN replaces_order_no;

-- 拿不到元数据锁 5 秒就放弃，不让后面的读写排队
SET SESSION lock_wait_timeout = 5;

-- 0. 核对（第一行应为 n_trade_full）
SELECT DATABASE() AS target_db;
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
