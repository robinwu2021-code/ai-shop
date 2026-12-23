-- 结构已批准（用户 2026-12-23），执行另批，不得自行执行。目标库 n_trade_full。
-- 小数数量只存在这一列（qty 写的是 0），已结束的占用也一样：只要有一行写过就跳过，不删列。
-- 一定要退，先导出 claim_no、claim_qty，再由人决定。
SET NAMES utf8mb4;
SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `prd_stock_lock` WHERE `claim_qty` IS NOT NULL);
SET @sql = IF(@used = 0, 'ALTER TABLE `prd_stock_lock` DROP COLUMN `claim_qty`, ALGORITHM=INSTANT',
  'SELECT ''skipped: claim_qty has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
