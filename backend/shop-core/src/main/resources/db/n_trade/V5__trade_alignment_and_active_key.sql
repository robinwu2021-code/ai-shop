-- 订单领域 R4（Review 报告 2026-12-17 §5.2 第 4 条）：列注释、列宽与代码实际写入的值对齐。只改注释、一处列宽和一个生成列，不改业务数据。
-- ord_after_sale.status 原来 10 位，代码最长写 19 位（WAIT_OFFLINE_REFUND）。
ALTER TABLE ord_after_sale
  MODIFY COLUMN `status` varchar(24) NOT NULL DEFAULT 'APPLIED' COMMENT '状态：APPLIED 已申请、NEGOTIATING 协商中、WAIT_RETURN 等买家寄回、RETURNING 已寄回、WAIT_RECEIPT 待商家收货确认、REFUNDING 退款中、WAIT_OFFLINE_REFUND 待商家线下退款、OFFLINE_REFUNDED 商家已线下退待买家确认、REFUNDED 已退款、REJECTED 已驳回、ARBITRATING 平台介入、CLOSED 已关闭（撤销或超时）';

-- active_key 不再含 EXCEPTION：已结束的收款晚到账时，同单若另有一笔在收（或已有一笔异常），原来撞唯一键、整笔回滚、钱记不进来。
ALTER TABLE ord_terminal_payment
  MODIFY COLUMN `present_as` varchar(8) DEFAULT NULL COMMENT '出示形式：QR 收款码 / LINK 付款链接 / STANDEE 立牌；终端读取型为空（ADR-071）',
  MODIFY COLUMN `active_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` IN ('CREATING','PENDING','UNKNOWN','CLOSING') THEN `store_order_no` END) STORED COMMENT '未决时 = 门店订单号，其余为空；配合唯一键保证一张门店订单同时只有一笔在收。异常收款（EXCEPTION）可与在收的并存，有异常时由代码在订单锁内挡住新的收款';

ALTER TABLE ord_refund_obligation
  MODIFY COLUMN `kind` varchar(24) DEFAULT NULL COMMENT '义务类型：CASH 退现金、CARD 原路退刷卡、COLLECT 原路退收款码或付款链接、COUPON 退券、POINTS 退还/扣回积分、STORED_VALUE 退储值、ENTITLEMENT 退卡项权益、STOCK 回补库存';

ALTER TABLE ord_store_order
  MODIFY COLUMN `fulfillment` varchar(24) DEFAULT NULL COMMENT '履约方式：EXPRESS 快递、MERCHANT_DELIVERY 商家自送、STORE_PICKUP 到店自提、NEIGHBOR_PICKUP 邻里自提、DINE_IN 堂食、CHANNEL_DELIVERY 外部平台配送、STORE_VERIFY 到店核销服务',
  MODIFY COLUMN `order_kind` varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT '订单类型：NORMAL 业务订单（有商品、服务或结账单）、QUICK_PAY 快捷支付（只输金额收款）、DINE_BATCH 堂食一次下单（加菜一次一单，钱由结账单收）；SERVICE_USE 预留给卡项服务核销单，暂无写入';

ALTER TABLE ord_pay_group
  MODIFY COLUMN `status` varchar(24) NOT NULL DEFAULT 'WAIT_PAY' COMMENT '合并支付单状态：WAIT_PAY 待付款、POINTS_PENDING 待积分确认、WAIT_OFFLINE_PAY 待线下付款、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）、WAIT_CHANNEL_PAY 外部渠道单（钱由外部平台收，不进支付状态机）；旧行可能是同义的短写 TO_PAY、TO_POINTS、TO_OFF_PAY';
