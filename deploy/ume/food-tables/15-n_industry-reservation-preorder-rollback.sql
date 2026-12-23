-- 目标库 n_industry：退回 15。表里有数据就跳过不删，并打印 skipped。
-- 表不存在时第一条查询就报错停下。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_reservation_preorder`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_reservation_preorder`',
  'SELECT ''skipped: fnb_reservation_preorder has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
