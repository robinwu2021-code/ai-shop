-- 订单领域 C1（TDD-统一订单-订单类型与快捷支付，2026-12-16）：订单类型必填，按类型分列表和统计；终端退款按订单号查。
-- 餐饮后付的点菜单（库存口径 3）标 DINE_BATCH：钱由结账单收，统计不能再算一次；其余旧单一律 NORMAL（旧的快捷收银分不出来）。
-- 外部渠道单也写库存口径 3，但它是真实成交，按 admission_kind 排除，标 NORMAL。
-- 不分批：上线时 ord_store_order 只有几十行（2026-12-17 线上 68 行）。以后在大库上重放，先按 id 分批执行两条 UPDATE，再跑本脚本。
UPDATE ord_store_order SET order_kind = 'DINE_BATCH', updated_at = updated_at
 WHERE order_kind IS NULL AND caller = 'FOOD' AND inventory_lifecycle_version = 3
   AND COALESCE(admission_kind, '') <> 'CHANNEL';
UPDATE ord_store_order SET order_kind = 'NORMAL', updated_at = updated_at WHERE order_kind IS NULL;

ALTER TABLE ord_store_order
  MODIFY COLUMN `order_kind` varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT '订单类型：NORMAL 业务订单（有商品、服务或结账单）、QUICK_PAY 快捷支付（只输金额收款）、DINE_BATCH 堂食一次下单（加菜一次一单，钱由结账单收）、SERVICE_USE 卡项服务核销单',
  MODIFY COLUMN `invoice_timing` varchar(16) DEFAULT NULL COMMENT '开票时机：ON_PAID 付款即开、MANUAL 手动开、LATER 稍后开；空表示跟门店开票设定',
  ADD KEY `idx_store_kind_time` (`tenant_no`, `store_no`, `order_channel`, `order_kind`, `checkout_at`, `id`);

ALTER TABLE ord_terminal_refund ADD KEY `idx_otr_store_order` (`tenant_no`, `store_order_no`);

-- 统一退款按订单查最近一次、按订单收尾（D1）
ALTER TABLE ord_refund_obligation ADD KEY `idx_refund_obligation_store_order` (`store_order_no`, `id`);

-- 退款落账按「被更正的收款行」关联，都在锁着订单的事务里跑
ALTER TABLE ord_payment ADD KEY `idx_payment_corrects` (`tenant_no`, `corrects_record_no`);

ALTER TABLE ord_terminal_payment
  MODIFY COLUMN `entry` varchar(24) NOT NULL COMMENT '收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR 终端钱包码 / COLLECT_QR 收款码 / COLLECT_LINK 付款链接 / COLLECT_STANDEE 立牌（ADR-071）',
  MODIFY COLUMN `status` varchar(12) NOT NULL COMMENT '状态：CREATING 建单中、PENDING 待刷卡、UNKNOWN 结果待查、CLOSING 撤回中（等 near-pay 确认关单）、EXCEPTION 已付但核对不过（待人工）、RETURNED 异常收款已整笔退回（子单已释放）、SUCCEEDED 已入账、FAILED 建单被明确拒绝、EXPIRED near-pay 确认过期未付、CANCELLED near-pay 确认已关单、REPLACED 已换码（被新的一笔取代）';
