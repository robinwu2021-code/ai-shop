-- 目标库 n_industry：退回 07。表里有一行就跳过不删，并打印 skipped；异常记录没有别处可以恢复。
-- 表不存在时第一条查询就报错停下。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_order_exception`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_order_exception`',
  'SELECT ''skipped: fnb_order_exception has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
