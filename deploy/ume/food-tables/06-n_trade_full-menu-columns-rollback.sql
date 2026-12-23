-- 草稿，未批准，不得执行。小数数量只存在这一列（qty 写的是 0），已结束的占用也一样，所以要先确认一行都没有：
--   SELECT COUNT(*) FROM prd_stock_lock WHERE claim_qty IS NOT NULL;
-- 结果必须是 0；不是 0 时不要回退。一定要退，先导出 claim_no、claim_qty。
SET SESSION lock_wait_timeout = 5;
ALTER TABLE `prd_stock_lock` DROP COLUMN `claim_qty`;
