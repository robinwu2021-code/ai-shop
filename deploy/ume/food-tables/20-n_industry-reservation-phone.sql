-- 目标库 n_industry：预订加电话（TDD-餐饮开业后五项规则 §5）。和私有迁移 V51 相同。
-- 换包之前执行；启动校验要求有这一列，旧包不受影响。还没有在任何共享库执行过，须用户批准后执行。
-- 可以重复执行：列已经在就跳过，打印 skipped。只改表定义，不拷表、不动数据；INSTANT 不支持时直接报错停下，不改用拷表。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @has = (SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'fnb_reservation' AND column_name = 'contact_phone');
SET @sql = IF(@has = 0, 'ALTER TABLE `fnb_reservation`
  ADD COLUMN `contact_phone` varchar(32) DEFAULT NULL COMMENT ''预订人电话，明文；没留为空'' AFTER `contact_ref`,
  MODIFY COLUMN `contact_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT ''预订人姓名'',
  ALGORITHM=INSTANT', 'SELECT ''skipped: contact_phone exists'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
