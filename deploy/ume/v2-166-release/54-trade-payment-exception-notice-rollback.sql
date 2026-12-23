-- 54 的回退：删掉多收付款通知表。库：n_trade_full。
-- 只在含本功能的包已经退回旧包之后用：新包的订单详情要读这张表，表不在会报错。
-- 表里已有通知时不删，打印 skipped：支付侧每条只发一次，删了补不回来。
SELECT DATABASE() AS db;
SET @t = (SELECT COUNT(*) FROM information_schema.tables
          WHERE table_schema = DATABASE() AND table_name = 'ord_payment_exception_notice');
SET @n = 0;
SET @sql = IF(@t = 1, 'SELECT COUNT(*) INTO @n FROM ord_payment_exception_notice', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@t = 1 AND @n = 0, 'DROP TABLE ord_payment_exception_notice', 'SELECT ''ord_payment_exception_notice skipped'' AS result');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
