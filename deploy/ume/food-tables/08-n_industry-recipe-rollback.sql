-- 草稿，未批准，不得执行。08 的回退，目标库 n_industry。
-- 先关掉 shop.food.recipes.enabled 再退。任何一张有数据就整份跳过，不删；要删先导出，再由人决定。
SET NAMES utf8mb4;
SELECT DATABASE() AS db;
SET @have = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
             AND table_name IN ('fnb_recipe','fnb_recipe_line','fnb_recipe_adjustment'));
SET @rows = 0;
SET @sql = IF(@have = 3, 'SELECT (SELECT COUNT(*) FROM fnb_recipe) + (SELECT COUNT(*) FROM fnb_recipe_line) + (SELECT COUNT(*) FROM fnb_recipe_adjustment) INTO @rows', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@have = 3 AND @rows = 0, 'DROP TABLE fnb_recipe_adjustment, fnb_recipe_line, fnb_recipe',
  'SELECT ''skipped: missing tables or has data'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
