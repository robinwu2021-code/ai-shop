-- 目标库 n_industry：删掉 02 建的 4 张表。
-- 只在这些表都是 0 行时执行；先跑 README 里的行数核对。任何一张不存在就会停下。

SET NAMES utf8mb4;

DROP TABLE `fnb_channel_order_source`;
DROP TABLE `fnb_channel_import_guard`;
DROP TABLE `fnb_channel_party`;
DROP TABLE `fnb_cart_delivery`;
