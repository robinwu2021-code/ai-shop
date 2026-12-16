-- 扫码篇 AS-4（TDD-扫码付款与退款统一，2026-12-16）：门店代收行记 near-pay 收款入口；退款行沿用原收款行。
ALTER TABLE ord_payment ADD COLUMN `pay_entry` varchar(32) DEFAULT NULL COMMENT 'near-pay 收款入口：CARD_TERMINAL 终端刷卡 / SCAN_CUSTOMER 扫顾客付款码 / SHOW_QR 显示收款码 / STATIC_QR 门店固定码 / PAY_LINK 付款链接 / ONLINE_CHECKOUT 线上结帐（门店代收行；扫码篇 AS-4，退款行沿用原收款行）' AFTER offline_history;
