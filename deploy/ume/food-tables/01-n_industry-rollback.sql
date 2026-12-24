-- 目标库 n_industry：删掉 01 建的 15 张表。
-- 只在这些表都是 0 行时执行；先跑 README 里的行数核对。任何一张不存在就会停下。

SET NAMES utf8mb4;

DROP TABLE `fnb_operation_receipt`;
DROP TABLE `fnb_check_freeze`;
DROP TABLE `fnb_check_line_membership`;
DROP TABLE `fnb_check_batch_membership`;
DROP TABLE `fnb_seat`;
DROP TABLE `fnb_check`;
DROP TABLE `fnb_core_line_allocation`;
DROP TABLE `fnb_core_order_binding`;
DROP TABLE `fnb_order_component`;
DROP TABLE `fnb_order_line`;
DROP TABLE `fnb_order_batch`;
DROP TABLE `fnb_check_cart_item`;
DROP TABLE `fnb_check_cart`;
DROP TABLE `fnb_guest_session`;
DROP TABLE `fnb_table_token`;
