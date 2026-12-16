-- 51：补交易库缺的 3 列（上线清单 D2，2026-12-16）。
--     审查单 docs/technical/审查单-交易库-售后与订单行补列-2026-12-16.md。**未经用户批准不得在 .61 执行**。
--     ord_after_sale：source_request_key、source_request_hash，加唯一键 uk_after_sale_source_request（source_system, source_request_key）
--     ord_item：coupon_share_minor
-- 为什么：实体 trade.entity.OrdAfterSale 映射了前两列，缺列时售后单整行读取都报错；用券下单写 ord_item.coupon_share_minor，缺列时建单失败。
--         补完列售后仍不能用：申请和查看还要查没建的 ord_points_refund_execution 等表（上线清单 §7）。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 51-trade-after-sale-missing-columns.sql   （必须带库名；不加 --force）
-- 顺序：先于新包；与 39 先后都行（不碰 39 改名的列和索引）。只加可空列，旧包照常跑，可在停写前执行。
-- 可重复执行：已有的列、索引打印 skipped。加列 INSTANT、建索引 INPLACE 且不锁写，做不到就报错，不会静默重建表。
-- 没有照搬 V563 的 CHECK（三列同空或同非空）：线上 source_system 的注释允许 SELF，旧行可能只有它非空；加 CHECK 还要重建表。由代码保证三列一起写。
-- 执行前（只读）：SELECT VERSION();（≥ 8.0.29）；两张表的 TOTAL_ROW_VERSIONS（information_schema.innodb_tables）< 64；没有挂着这两张表的长事务。
-- 回退：一般不用，旧包不受影响。要删列时先回旧包，确认两列都没有数据：
--   SELECT COUNT(*) FROM ord_after_sale WHERE source_request_key IS NOT NULL;  SELECT COUNT(*) FROM ord_item WHERE coupon_share_minor IS NOT NULL;
--   ALTER TABLE ord_after_sale DROP INDEX uk_after_sale_source_request, DROP COLUMN source_request_key, DROP COLUMN source_request_hash;
--   ALTER TABLE ord_item DROP COLUMN coupon_share_minor;

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS target_db;

-- 1. 售后单两列（分开加：上次只加到一半也能接着跑）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_after_sale' AND column_name = 'source_request_key') = 0,
  'ALTER TABLE `ord_after_sale` ADD COLUMN `source_request_key` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''来源请求键（SHA-256）：行业发起的售后按它防重，与 source_system 一起唯一；顾客自助为空'' AFTER `deleted`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.source_request_key 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_after_sale' AND column_name = 'source_request_hash') = 0,
  'ALTER TABLE `ord_after_sale` ADD COLUMN `source_request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''来源请求内容摘要（SHA-256）：同键重放时比对，不同即冲突'' AFTER `source_request_key`, ALGORITHM=INSTANT',
  'SELECT ''ord_after_sale.source_request_hash 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 唯一键（新列全空，空值不冲突）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()
    AND table_name = 'ord_after_sale' AND index_name = 'uk_after_sale_source_request') = 0,
  'ALTER TABLE `ord_after_sale` ADD UNIQUE KEY `uk_after_sale_source_request` (`source_system`, `source_request_key`), ALGORITHM=INPLACE, LOCK=NONE',
  'SELECT ''uk_after_sale_source_request 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. 订单行券分摊
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_item' AND column_name = 'coupon_share_minor') = 0,
  'ALTER TABLE `ord_item` ADD COLUMN `coupon_share_minor` bigint DEFAULT NULL COMMENT ''本行承担的券抵扣（分），下单时写定；没用券或旧单为空'' AFTER `deleted`, ALGORITHM=INSTANT',
  'SELECT ''ord_item.coupon_share_minor 已在，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 复核：3 列、1 个唯一键（2 行）
SELECT table_name, column_name, column_type, is_nullable FROM information_schema.columns
 WHERE table_schema = DATABASE() AND ((table_name = 'ord_after_sale' AND column_name IN ('source_request_key', 'source_request_hash'))
    OR (table_name = 'ord_item' AND column_name = 'coupon_share_minor')) ORDER BY table_name, ordinal_position;
SELECT index_name, seq_in_index, column_name, non_unique FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'ord_after_sale' AND index_name = 'uk_after_sale_source_request' ORDER BY seq_in_index;
