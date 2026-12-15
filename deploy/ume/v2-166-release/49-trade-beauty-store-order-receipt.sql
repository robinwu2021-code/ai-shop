-- 49：美业柜台结帐走门店订单通用收款（订单改造 V4，2026-12-15；TDD-订单改造V4-美业结帐）。
--     交易库 ord_manual_service_admission：检查约束 ck_manual_money 多认一种 method='STORE_ORDER'
--     —— 钱经门店订单的刷卡、扫码、付款链接、现金收齐后由交易域自动记的那笔美业收款；币别按门店（任意三位币别码）。
--     原来两种（CNY 现金/转账，TWD 现金且整元）不变。
--   ord_checkout_confirmation：检查约束 ck_checkout_confirm_money 多认「柜台代录（MANUAL_OFFLINE + MERCHANT_RECORDED_IN_PERSON）、
--     任意三位币别、金额 > 0」—— 柜台结帐币别改按门店，刷卡扫码收款不再限整元。顾客自助（LEGACY_FUNDED）仍只认 CNY。
--     **未经用户批准不得在 .61 执行**。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 49-trade-beauty-store-order-receipt.sql   （**需 41 已执行**）。不加 --force。
-- 顺序：**先于含 V4 的新包**（新包收齐门店订单后写 STORE_ORDER 行，旧约束会让整笔入账回滚）；旧包不写这个值，先跑无妨。
-- 可重复执行：ck_manual_money 已含 STORE_ORDER、ck_checkout_confirm_money 已含 CHAR_LENGTH 的打印 skipped。lock_wait_timeout 5 秒。
--     MySQL 改 CHECK 要 DROP + ADD，会按新约束校验全表现有行（现有行都满足原约束，也就满足新约束）。
-- 回退：确认没有 method='STORE_ORDER' 的收款、没有 CNY/TWD 以外或 TWD 非整元的柜台确认后，按 41 号脚本的原定义 DROP + ADD 回去。

SET SESSION lock_wait_timeout = 5;
SELECT DATABASE() AS db;

SET @clause = (SELECT check_clause FROM information_schema.check_constraints
  WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_manual_money');
SET @ddl = IF(@clause IS NOT NULL AND @clause NOT LIKE '%STORE_ORDER%',
  'ALTER TABLE `ord_manual_service_admission` DROP CHECK `ck_manual_money`, ADD CONSTRAINT `ck_manual_money` CHECK (`declared_minor` > 0 AND `receipt_provenance` = ''MANUAL_DECLARATION'' AND ((`currency` = ''CNY'' AND `method` IN (''CASH'', ''OFFLINE_TRANSFER'')) OR (`currency` = ''TWD'' AND `method` = ''CASH'' AND MOD(`declared_minor`, 100) = 0) OR (`method` = ''STORE_ORDER'' AND CHAR_LENGTH(`currency`) = 3)))',
  CONCAT('SELECT ''ck_manual_money 未改：', IF(@clause IS NULL, '本库没有这个约束（41 未执行？）', '已含 STORE_ORDER'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SELECT constraint_name, check_clause FROM information_schema.check_constraints
  WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_manual_money';

SET @clause = (SELECT check_clause FROM information_schema.check_constraints
  WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_checkout_confirm_money');
SET @ddl = IF(@clause IS NOT NULL AND UPPER(@clause) NOT LIKE '%CHAR_LENGTH%',
  'ALTER TABLE `ord_checkout_confirmation` DROP CHECK `ck_checkout_confirm_money`, ADD CONSTRAINT `ck_checkout_confirm_money` CHECK (`amount_minor` >= 0 AND `purpose` = ''ORDINARY_SERVICE_PURCHASE'' AND (`currency` = ''CNY'' OR (`currency` = ''TWD'' AND `amount_minor` > 0 AND MOD(`amount_minor`, 100) = 0 AND `admission_kind` = ''MANUAL_OFFLINE'' AND `purchase_authority` = ''MERCHANT_RECORDED_IN_PERSON'') OR (CHAR_LENGTH(`currency`) = 3 AND `amount_minor` > 0 AND `admission_kind` = ''MANUAL_OFFLINE'' AND `purchase_authority` = ''MERCHANT_RECORDED_IN_PERSON'')))',
  CONCAT('SELECT ''ck_checkout_confirm_money 未改：', IF(@clause IS NULL, '本库没有这个约束（41 未执行？）', '已含柜台任意币别'), ''' AS skipped'));
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SELECT constraint_name, check_clause FROM information_schema.check_constraints
  WHERE constraint_schema = DATABASE() AND constraint_name = 'ck_checkout_confirm_money';
