-- 报价存储状态改用设计取值（TDD-T0报价接主干开单 §2.2、§2.3）：
--   READY 且未留用 → ACTIVE；READY 且已留用（retained_ref 非空）→ CONSUMED；SUPERSEDED 不变。
-- 对外 QuoteVO.status 仍是 READY / EXPIRED / SUPERSEDED，换算在 PriceQuoteServiceImpl。
-- ord_price_quote_chk_1 是 V558 第一条无名 CHECK（status IN ('READY','EXPIRED','SUPERSEDED')）在 MySQL 上的名字。
ALTER TABLE ord_price_quote DROP CHECK ord_price_quote_chk_1;

UPDATE ord_price_quote SET status = 'CONSUMED' WHERE status = 'READY' AND retained_ref IS NOT NULL;
UPDATE ord_price_quote SET status = 'ACTIVE' WHERE status = 'READY';

ALTER TABLE ord_price_quote
    ADD CONSTRAINT ck_ord_price_quote_status CHECK (status IN ('ACTIVE', 'CONSUMED', 'SUPERSEDED', 'EXPIRED'));
