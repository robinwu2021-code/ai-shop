-- 订单改名 D1a（docs/technical/TDD-订单改名D1a-表与列.md）：
--   ord_sub_order → ord_store_order（门店订单），ord_order → ord_pay_group（合并支付单）；
--   sub_order_no → store_order_no，指向主单的 order_no → pay_group_no。
-- 只改旧库里有的表；交易库 n_trade_full 由 deploy/ume/v2-166-release/39-trade-order-store-rename.sql 改（.81/.166 不跑本序列）。
-- 索引随列自动跟上，旧库的索引名保留不改。

ALTER TABLE ord_order RENAME TO ord_pay_group;
ALTER TABLE ord_pay_group RENAME COLUMN order_no TO pay_group_no;

ALTER TABLE ord_sub_order RENAME TO ord_store_order;
ALTER TABLE ord_store_order RENAME COLUMN sub_order_no TO store_order_no;
ALTER TABLE ord_store_order RENAME COLUMN order_no TO pay_group_no;

ALTER TABLE ord_item RENAME COLUMN sub_order_no TO store_order_no;
ALTER TABLE ord_item RENAME COLUMN order_no TO pay_group_no;

ALTER TABLE ord_after_sale RENAME COLUMN sub_order_no TO store_order_no;
ALTER TABLE ord_after_sale RENAME COLUMN order_no TO pay_group_no;

ALTER TABLE ord_after_sale_item RENAME COLUMN sub_order_no TO store_order_no;

ALTER TABLE biz_print_fact RENAME COLUMN order_no TO pay_group_no;
ALTER TABLE biz_print_fact RENAME COLUMN sub_order_no TO store_order_no;

-- 取值（SUB_ORDER → STORE_ORDER 等）不在本次改，见 TDD §2.3。
