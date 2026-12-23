-- 目标库 n_industry：退回 08。还有没补做完的库存（stock_next_at 不为空）就跳过不删，并打印 skipped。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
SET @used = (SELECT COUNT(*) FROM `fnb_order_batch` WHERE `stock_next_at` IS NOT NULL);
SET @sql = IF(@used = 0,
  'ALTER TABLE `fnb_order_batch` DROP CHECK `ck_fnb_order_batch_stock`, DROP KEY `ix_order_batch_stock`, DROP COLUMN `stock_next_at`, DROP COLUMN `stock_change_no`, DROP COLUMN `stock_status`',
  'SELECT ''skipped: fnb_order_batch has pending stock work'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
