-- 目标库 n_industry：退回 10。哪张表有数据就跳过不删，并打印 skipped；签过的日结没有别处可以恢复。
-- 表不存在时第一条查询就报错停下。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_close_adjustment`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_close_adjustment`',
  'SELECT ''skipped: fnb_close_adjustment has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @used = (SELECT COUNT(*) FROM `fnb_close_exception`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_close_exception`',
  'SELECT ''skipped: fnb_close_exception has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @used = (SELECT COUNT(*) FROM `fnb_close_balance`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_close_balance`',
  'SELECT ''skipped: fnb_close_balance has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @used = (SELECT COUNT(*) FROM `fnb_close_run`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_close_run`',
  'SELECT ''skipped: fnb_close_run has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @used = (SELECT COUNT(*) FROM `fnb_business_day`);
SET @sql = IF(@used = 0, 'DROP TABLE `fnb_business_day`',
  'SELECT ''skipped: fnb_business_day has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
