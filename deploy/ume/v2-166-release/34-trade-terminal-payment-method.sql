-- 34：ord_terminal_payment 加 payment_method（实际付款方式），product_code 改注释（记建尝试时的收款方式）。
--     钱包扫码付（06 号契约 §7.2 定稿 v1）；审查单 docs/technical/审查单-交易库-ord_terminal_payment-付款方式-2026-12-13.md。
--     **未经用户批准不得在 .61 执行**。库：n_trade_full（先 USE n_trade_full，或以它为默认库连接）。
--     只加一个可空列，不改已有列的类型与约束，不加索引，不动数据。
-- 结构与设计 DDL docs/technical/design/schema/ddl/05-n_trade.sql 一致（源：retail-ddl/terminal-payment-tables.sql）。
-- 可重复执行：加列前先查 information_schema，已在就跳过；改注释本身可重复。
-- 前后：旧包不读这一列、不读 product_code 的取值，先执行再换包或换包后再执行都可以；
--     但新包写入付款方式需要这一列，所以**须先于钱包扫码付的新包**。
-- 回退（新包已撤下后）：先跑末尾「回退前核对」，再 ALTER TABLE ord_terminal_payment DROP COLUMN payment_method;
--     product_code 注释可不回退（只是说明文字）。product_code='WALLET_QR' 的行会留下：旧包不读 product_code，
--     会把它们当刷卡单显示（金额、入账不受影响）；payment_method 的值随列一起丢掉。

-- 0. 核对：执行前看库、表与列（应在 n_trade_full；payment_method 应为 0 行）
SELECT DATABASE() AS db;
--    product_code 应为 varchar(32)、可空、默认 NULL、utf8mb4_0900_ai_ci（与 29 号脚本一致）；不一致先停，1b 会报错
SELECT column_name, column_type, is_nullable, column_default, collation_name, column_comment
  FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment'
   AND column_name IN ('product_code', 'pay_channel', 'payment_method');

-- 1. 加列（显式 ALGORITHM=INSTANT：不能即时加列就报错，不会静默重建表）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_terminal_payment' AND column_name = 'payment_method') = 0,
  'ALTER TABLE ord_terminal_payment
     ADD COLUMN `payment_method` varchar(16) DEFAULT NULL COMMENT ''实际付款方式，付款成功后才有：CARD P3 刷卡、APPLE_PAY、GOOGLE_PAY、CARD_WEB 顾客在 H5 页输卡号（near-pay 按成功的产品码映射）'' AFTER `pay_channel`,
     ALGORITHM=INSTANT',
  'SELECT ''ord_terminal_payment 已有 payment_method，跳过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 1b. 只改 product_code 的注释（类型、可空、默认值不变）。与加列分开；显式 ALGORITHM=INSTANT：
--     列定义与上面写的有任何不同（排序规则等）就报错，不会静默重建表
ALTER TABLE ord_terminal_payment
  MODIFY COLUMN `product_code` varchar(32) DEFAULT NULL COMMENT '建尝试时的收款方式：空 = CARD（P3 刷卡，由 near-pay 按终端路由），WALLET_QR = 钱包扫码（near-pay H5 收银台）',
  ALGORITHM=INSTANT;

-- 2. 复核：payment_method varchar(16) 可空、默认 NULL，紧跟 pay_channel；product_code 注释已更新
SELECT column_name, column_type, is_nullable, column_default, column_comment FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'ord_terminal_payment'
   AND column_name IN ('product_code', 'pay_channel', 'payment_method')
 ORDER BY ordinal_position;
-- 3. 既有行不受影响：product_code 仍全为空（刷卡），payment_method 全为空
SELECT COUNT(*) AS total, SUM(product_code IS NOT NULL) AS with_product_code, SUM(payment_method IS NOT NULL) AS with_method
  FROM ord_terminal_payment;

-- 回退前核对（不随本脚本执行；回退时先跑）：有多少行已用到钱包或已记付款方式
-- SELECT SUM(product_code = 'WALLET_QR') AS wallet_attempts, SUM(payment_method IS NOT NULL) AS with_method
--   FROM ord_terminal_payment;
