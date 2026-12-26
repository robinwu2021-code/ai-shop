-- 目标库 n_industry：退回 21。有一笔预订写了备注就跳过不删，并打印 skipped；没有别处可以恢复。
-- 列不存在时第一条查询就报错停下。先换回旧包再执行：新包的启动校验要求有这一列。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_reservation` WHERE `note` IS NOT NULL);
SET @sql = IF(@used = 0, 'ALTER TABLE `fnb_reservation` DROP COLUMN `note`',
  'SELECT ''skipped: note has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
