-- 56 的回退：删掉顾客收货地址表。库：n_base。
-- 表里已有地址时不删，打印 skipped：那是顾客自己存的，删了补不回来。
SELECT DATABASE() AS db;
SET @t = (SELECT COUNT(*) FROM information_schema.tables
          WHERE table_schema = DATABASE() AND table_name = 'usr_address');
SET @n = 0;
SET @sql = IF(@t = 1, 'SELECT COUNT(*) INTO @n FROM usr_address', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@t = 1 AND @n = 0, 'DROP TABLE usr_address', 'SELECT ''usr_address skipped'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
