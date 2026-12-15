-- 删一个整库（旧库）。**每个库单独由用户批准**；先完成整库 mysqldump 并验过能还原，再执行。
-- 旧库里有历史数据，所以不要求 0 行，而是要求与批准时看到的表数、总行数完全一致：有人还在写就会对不上。
--     mysql --default-character-set=utf8mb4 < drop-database.sql （不带库名，不加 --force）
-- 任一不符报 Unknown column 'drop_guard_failed' 中止：不在允许的旧库名单里；表数或总行数变了；还有连接在用这个库；别的库的视图或外键引用它。
SET @approved_db = '';          -- ai_shop_ume / n_trade_v2 / n_trade_retail / n_trade_ddl_shadow_20261128 之一
SET @approved_table_count = -1; -- 核对 SQL 给出的表数
SET @approved_total_rows = -1;  -- 核对 SQL 给出的总行数
SET @backup_file = '';          -- 备份文件路径与校验和
SET @approval = '';             -- 谁、何时、在哪个会话批准

SET SESSION group_concat_max_len = 16777216;
SELECT COUNT(*), GROUP_CONCAT('SELECT COUNT(*) AS n FROM `', table_schema, '`.`', table_name, '`' SEPARATOR ' UNION ALL ')
  INTO @tables, @counts FROM information_schema.tables WHERE table_schema = @approved_db AND table_type = 'BASE TABLE';
SET @rows = 0;
SET @q = IF(@counts IS NULL, 'DO 0', CONCAT('SELECT SUM(n) INTO @rows FROM (', @counts, ') x'));
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
SET @conns = (SELECT COUNT(*) FROM performance_schema.processlist WHERE db = @approved_db AND id <> CONNECTION_ID());
SET @refs = (SELECT COUNT(*) FROM information_schema.views WHERE table_schema <> @approved_db AND view_definition LIKE CONCAT('%`', @approved_db, '`%'))
          + (SELECT COUNT(*) FROM information_schema.key_column_usage WHERE referenced_table_schema = @approved_db AND table_schema <> @approved_db);
SELECT @approved_db AS db, @approval AS approval, @backup_file AS backup_file, @tables AS tables_now, @rows AS rows_now, @conns AS connections, @refs AS outside_refs;
SET @ok = @approved_db IN ('ai_shop_ume', 'n_trade_v2', 'n_trade_retail', 'n_trade_ddl_shadow_20261128') AND @approval <> '' AND @backup_file <> ''
  AND @tables = @approved_table_count AND @rows = @approved_total_rows AND @conns = 0 AND @refs = 0;
SET @q = IF(@ok = 1, 'DO 0', 'SELECT drop_guard_failed');
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
SET @q = CONCAT('DROP DATABASE `', @approved_db, '`');
PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
