-- 目标库 n_trade_full：删掉 03 建的 8 张表。
-- 只在这些表都是 0 行时执行；先跑 README 里的行数核对。任何一张不存在就会停下。

SET NAMES utf8mb4;

DROP TABLE `fnb_return_action`;
DROP TABLE `fnb_business_share_plan`;
DROP TABLE `fnb_return_amendment`;
DROP TABLE `fnb_return_item`;
DROP TABLE `fnb_return`;
DROP TABLE `fnb_charge_intent`;
DROP TABLE `fnb_settlement_item`;
DROP TABLE `fnb_settlement`;
