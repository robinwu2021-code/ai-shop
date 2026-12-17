-- 扫码篇 M6a（TDD-扫码付款与退款统一 §2.3，ADR-071）：收款码、付款链接也记进收款尝试表。
-- entry 取代 product_code（本迁移起停写，M6d 删列）；terminal_no 对收款码、付款链接为空。DDL：166 由 root 先执行。
ALTER TABLE ord_terminal_payment
  ADD COLUMN `entry` varchar(24) DEFAULT NULL COMMENT '收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR 终端钱包码 / COLLECT_QR 收款码 / COLLECT_LINK 付款链接（ADR-071）' AFTER terminal_no,
  ADD COLUMN `present_as` varchar(8) DEFAULT NULL COMMENT '出示形式：QR / LINK；终端读取型为空（ADR-071）' AFTER `entry`,
  MODIFY COLUMN `terminal_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'near-pay 终端号（宽度同 acq_pay_order.terminal_no）；收款码、付款链接为空（ADR-071）';

UPDATE ord_terminal_payment
   SET `entry` = CASE WHEN product_code = 'WALLET_QR' THEN 'TERMINAL_WALLET_QR' ELSE 'TERMINAL_READER' END
 WHERE `entry` IS NULL;

ALTER TABLE ord_terminal_payment
  MODIFY COLUMN `entry` varchar(24) NOT NULL COMMENT '收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR 终端钱包码 / COLLECT_QR 收款码 / COLLECT_LINK 付款链接（ADR-071）',
  MODIFY COLUMN `product_code` varchar(32) DEFAULT NULL COMMENT '停写（ADR-071：由 entry 取代，M6d 删列）；旧行：空 = CARD，WALLET_QR = 钱包扫码',
  MODIFY COLUMN `attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '收款尝试号（终端 TPA…；收款码、付款链接 SOC…，ADR-071）；即发给 near-pay 的 outOrderNo';
