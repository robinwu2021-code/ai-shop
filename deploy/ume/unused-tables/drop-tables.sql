-- 删一批不用的表。**每一批都要用户批准后才能执行**；不在上线停机里做，新包跑稳后再删。
-- 用法：把下面三行填成这一批批准的内容，再执行；不加 --force：
--     mysql --default-character-set=utf8mb4 <库名> < drop-tables.sql
-- 以下任一不符就报 Unknown column 'drop_guard_failed' 中止，一张都不删：
--     当前库不是批准的库；批准的表有不存在的；任何一张有数据；有外键或视图引用这批表。
-- 删之前先 mysqldump 这一批的结构（回退 = 用结构重建；表是空的，没有数据要还原）。
SET @approved_db = '';        -- 例 'n_report'
SET @approved_tables = '';    -- 逗号分隔、不加空格，例 'rpt_event,rpt_metric_daily'
SET @approval = '';           -- 谁、何时、在哪个会话批准

SET SESSION group_concat_max_len = 1048576;
SET @want = IF(@approved_tables = '', 0, 1 + LENGTH(@approved_tables) - LENGTH(REPLACE(@approved_tables, ',', '')));
SELECT COUNT(*), GROUP_CONCAT('`', table_name, '`' ORDER BY table_name),
       GROUP_CONCAT('SELECT ''', table_name, ''' AS t, COUNT(*) AS n FROM `', table_name, '`' ORDER BY table_name SEPARATOR ' UNION ALL ')
  INTO @found, @names, @counts FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND FIND_IN_SET(table_name, @approved_tables) > 0;
SET @rows = -1;
SET @q = IF(@counts IS NULL, 'DO 0', CONCAT('SELECT SUM(n) INTO @rows FROM (', @counts, ') x'));
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
SET @fk = (SELECT COUNT(*) FROM information_schema.key_column_usage WHERE referenced_table_schema = DATABASE()
  AND FIND_IN_SET(referenced_table_name, @approved_tables) > 0
  AND NOT (table_schema = DATABASE() AND FIND_IN_SET(table_name, @approved_tables) > 0));
SET @views = (SELECT COUNT(DISTINCT v.table_schema, v.table_name) FROM information_schema.views v JOIN information_schema.tables t
  ON t.table_schema = DATABASE() AND FIND_IN_SET(t.table_name, @approved_tables) > 0
 WHERE v.view_definition LIKE CONCAT('%`', REPLACE(t.table_name, '_', '\\_'), '`%'));
SELECT DATABASE() AS db, @approved_db AS approved_db, @approval AS approval, @want AS approved, @found AS found, @rows AS total_rows, @fk AS fk_refs, @views AS view_refs;
SET @ok = DATABASE() = @approved_db AND @approval <> '' AND @want > 0 AND @want = @found AND @rows = 0 AND @fk = 0 AND @views = 0;
SET @q = IF(@ok = 1, 'DO 0', 'SELECT drop_guard_failed');
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
SET @q = CONCAT('DROP TABLE ', @names);
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
SELECT COUNT(*) AS left_over FROM information_schema.tables WHERE table_schema = DATABASE() AND FIND_IN_SET(table_name, @approved_tables) > 0;
