-- 目标库 n_industry：退回 13。哪张表里有一行就跳过不删，并打印 skipped；没有别处可以恢复。
-- 表不存在时第一条查询就报错停下。有数据时旧代码不认份，不能只退代码。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_line_gift`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_line_gift`',
  'SELECT ''skipped: fnb_line_gift has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @used = (SELECT COUNT(*) FROM `fnb_order_line_portion`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_order_line_portion`',
  'SELECT ''skipped: fnb_order_line_portion has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
