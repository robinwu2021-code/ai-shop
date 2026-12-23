-- 储值迁到会员营销库后，充值的收款与用余额付款都记在门店交易库（TDD-会员储值账本迁入会员营销库 §2.5、§2.7）。
-- 只改取值说明，不改列的类型，不动数据。
ALTER TABLE `ord_payment`
  MODIFY COLUMN `biz_type` varchar(16) DEFAULT NULL COMMENT '收款挂靠对象：ORDER 支付单、SUB_ORDER 商家订单、APPOINTMENT 预约单、VISIT 到店单、SV_RECHARGE 储值充值（预收，不属于任何订单）';

ALTER TABLE `ord_terminal_payment`
  MODIFY COLUMN `attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '收款尝试号（终端 TPA…；收款码、付款链接 SOC…，ADR-071；储值付款 SVT…）；除储值付款外即发给 near-pay 的 outOrderNo',
  MODIFY COLUMN `entry` varchar(24) NOT NULL COMMENT '收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR 终端钱包码 / COLLECT_QR 收款码 / COLLECT_LINK 付款链接 / COLLECT_STANDEE 立牌（ADR-071）/ STORED_VALUE 储值余额（等顾客本人确认）';
