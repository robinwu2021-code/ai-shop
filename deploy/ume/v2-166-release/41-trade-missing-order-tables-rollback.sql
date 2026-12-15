-- 41 回退：只删空表，有数据的表不删（打印 skipped）。**未经用户批准不得在 .61 执行**。
-- mysql --default-character-set=utf8mb4 n_trade_full < 41-trade-missing-order-tables-rollback.sql

-- ord_create_intent
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_create_intent'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_create_intent', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_create_intent', 'SELECT ''ord_create_intent 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_industry_order_source
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_industry_order_source'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_industry_order_source', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_industry_order_source', 'SELECT ''ord_industry_order_source 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_checkout_operation
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_checkout_operation'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_checkout_operation', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_checkout_operation', 'SELECT ''ord_checkout_operation 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_checkout_quote
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_checkout_quote'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_checkout_quote', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_checkout_quote', 'SELECT ''ord_checkout_quote 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_checkout_confirmation
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_checkout_confirmation'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_checkout_confirmation', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_checkout_confirmation', 'SELECT ''ord_checkout_confirmation 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_checkout_line
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_checkout_line'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_checkout_line', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_checkout_line', 'SELECT ''ord_checkout_line 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_checkout_payment_request
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_checkout_payment_request'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_checkout_payment_request', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_checkout_payment_request', 'SELECT ''ord_checkout_payment_request 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_manual_service_admission
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_manual_service_admission'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_manual_service_admission', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_manual_service_admission', 'SELECT ''ord_manual_service_admission 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ord_manual_service_admission_action
SET @n = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'ord_manual_service_admission_action'); SET @rows = NULL;
SET @sql = IF(@n = 1, 'SELECT COUNT(*) INTO @rows FROM ord_manual_service_admission_action', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = IF(@n = 1 AND @rows = 0, 'DROP TABLE ord_manual_service_admission_action', 'SELECT ''ord_manual_service_admission_action 不存在或非空，未删'' AS skipped');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
