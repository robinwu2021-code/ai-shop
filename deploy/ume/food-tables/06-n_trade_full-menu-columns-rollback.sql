-- 草稿，未批准，不得执行。回退前先确认没有小数占用：
--   SELECT COUNT(*) FROM prd_stock_lock WHERE claim_qty IS NOT NULL AND status='LOCKED';
-- 结果必须是 0；不是 0 时不要回退，否则占用数量会丢。
ALTER TABLE `prd_stock_lock` DROP COLUMN `claim_qty`;
