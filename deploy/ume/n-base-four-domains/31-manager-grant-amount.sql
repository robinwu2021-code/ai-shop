-- 目标库 n_base：店长授权单加减额（审查单-平台库-店长授权单加减额-2026-12-26）。和迁移 V13 相同。
-- 必须在换包之前执行：新包签发授权单会写这一列，没有它，退款、赠菜的授权也一起失败。旧包不受影响。
-- 结构已审查；须用户另外批准后执行。回退（换回旧包之后）：ALTER TABLE `mch_manager_grant` DROP COLUMN `amount_minor`;
-- 可以重复执行：列已经在就跳过，打印 skipped。只改表定义，不拷表、不动数据；INSTANT 不支持时直接报错停下，不改用拷表。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @has = (SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'mch_manager_grant' AND column_name = 'amount_minor');
SET @sql = IF(@has = 0, 'ALTER TABLE `mch_manager_grant`
  ADD COLUMN `amount_minor` bigint DEFAULT NULL COMMENT ''批准的减额上限，最小货币单位；空=没绑单号与减额'' AFTER `order_no`,
  MODIFY COLUMN `order_no` varchar(64) DEFAULT NULL COMMENT ''绑定的单号（餐饮打折：帐单、批次或购物车号）；离线补报为关联单号'',
  ALGORITHM=INSTANT', 'SELECT ''skipped: amount_minor exists'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
