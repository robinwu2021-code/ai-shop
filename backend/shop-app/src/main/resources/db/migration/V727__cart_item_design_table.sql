-- =====================================================================
-- V727 购物车行改用门店交易库的设计表名（TDD-零售域对齐门店交易库 §2.12 R2a）
--
-- 1. trd_cart_item 改名为 ord_cart_item（设计 05-n_trade.sql）。RENAME 在 MySQL 是原子的、不拷数据。
-- 2. 补业务唯一键 cart_item_no：新行由应用按 BizKey.CART_ITEM 生成；
--    存量行按主键回填（CRT + 20 位主键），保证唯一，不与应用生成的编号相撞（应用编号第 4 位起是日期）。
--
-- 刻意没做的：设计里的车头 cart_no、座位、道次、选配、添加人是堂食点单用的，零售车行不用，这里不加。
-- 设计库（.61 n_trade_full）按设计 DDL 直接建表，不跑本迁移。
-- =====================================================================

ALTER TABLE trd_cart_item RENAME TO ord_cart_item;

ALTER TABLE ord_cart_item
    ADD COLUMN cart_item_no VARCHAR(32) DEFAULT NULL COMMENT '购物车行号，业务唯一';

UPDATE ord_cart_item SET cart_item_no = CONCAT('CRT', LPAD(CAST(id AS CHAR), 20, '0')) WHERE cart_item_no IS NULL;

CREATE UNIQUE INDEX uk_ord_cart_item_cart_item_no ON ord_cart_item (cart_item_no);
