-- 订单改造 D2（TDD-订单改造D2-门店订单加列与双写）：门店订单带上渠道、付款、履约，从合并支付单抄付款字段，回填。
-- 门店散客零售单的 caller 由 POS 改为 RETAIL：约束同时认两个值（旧包上线期间仍写 POS），回填改成 RETAIL。
-- 投影列（pay_state、pay_stage、progress）与抄来的列用 StoreOrderProjectionSql 的同一段语句算；
-- 旧库的 ord_pay_group 没有 payable_sealed_at、replaces_pay_group_no 两列，这里不抄这两项（交易库由发布脚本 42 做全）。
ALTER TABLE ord_store_order
  ADD COLUMN order_channel varchar(16) NOT NULL DEFAULT 'STORE' COMMENT '下单渠道：STORE 门店、ONLINE 自家线上、PLATFORM 外部平台；建单时写定' AFTER status,
  ADD COLUMN pay_state varchar(20) NOT NULL DEFAULT 'UNPAID' COMMENT '付款状态（页面用，不参与状态机）：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID' AFTER order_channel,
  ADD COLUMN pay_stage varchar(16) NOT NULL DEFAULT 'NONE' COMMENT '待付款的子阶段：NONE 普通、POINTS_PENDING 等积分确认、OFFLINE 等线下付款；付清后为 NONE' AFTER pay_state,
  ADD COLUMN progress varchar(20) NOT NULL DEFAULT 'NONE' COMMENT '履约状态（页面用）：NONE 门店单、NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED' AFTER pay_stage,
  ADD COLUMN pay_summary varchar(64) DEFAULT NULL COMMENT '付款方式摘要：CARD、QR、LINK、CASH，分次用 + 连接' AFTER progress,
  ADD COLUMN checkout_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '启动结帐时间；列表排序、按日期筛' AFTER pay_summary,
  ADD COLUMN currency varchar(8) NOT NULL DEFAULT 'TWD' COMMENT '币种，ISO 4217 代码' AFTER checkout_at,
  ADD COLUMN paid_at bigint DEFAULT NULL COMMENT '付款成功时间（毫秒时间戳）' AFTER currency,
  ADD COLUMN pay_deadline_at bigint DEFAULT NULL COMMENT '付款截止时间（毫秒时间戳），超过自动取消' AFTER paid_at,
  ADD COLUMN payable_sealed_at bigint DEFAULT NULL COMMENT '应付金额封存时间（毫秒时间戳）：发起收款后禁止改价' AFTER pay_deadline_at,
  ADD COLUMN pay_scene varchar(16) DEFAULT NULL COMMENT '下单端：MP_WECHAT、MP_ALIPAY、IOS、ANDROID、H5、POS' AFTER payable_sealed_at,
  ADD COLUMN receipt_provenance varchar(24) DEFAULT NULL COMMENT '收款依据来源：PAY_DOMAIN 支付库回执、MERCHANT_DECLARED 商家自报线下收款' AFTER pay_scene,
  ADD COLUMN offline_confirmed_by varchar(32) DEFAULT NULL COMMENT '线下收款的确认人（B 端操作员编号）' AFTER receipt_provenance,
  ADD COLUMN offline_confirmed_at bigint DEFAULT NULL COMMENT '线下收款的确认时间（毫秒时间戳）' AFTER offline_confirmed_by,
  ADD COLUMN client_order_no varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '客户端（POS/小程序）生成的本地单号，用于对账与离线补传' AFTER offline_confirmed_at,
  ADD COLUMN invoice_timing varchar(16) DEFAULT NULL COMMENT '开票时机：ON_PAY 付款即开、ON_COMPLETE 完成后开、NONE 不开票' AFTER client_order_no,
  ADD COLUMN replaces_store_order_no varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '这张门店订单替代的原门店订单号（原单刷卡结果不明、另开新单）' AFTER invoice_timing,
  ADD COLUMN points_integrated tinyint NOT NULL DEFAULT 0 COMMENT '是否已接入积分抵扣/发放计算：1 是、0 否' AFTER replaces_store_order_no,
  ADD COLUMN ready_at datetime(3) DEFAULT NULL COMMENT '已备好时间（线上订单）；算 progress 的 READY_* 用' AFTER completed_at;

ALTER TABLE ord_pay_group DROP CHECK ck_counter_order_party;
ALTER TABLE ord_pay_group ADD CONSTRAINT ck_counter_order_party CHECK (
        (customer_kind='USER' AND user_no IS NOT NULL AND CHAR_LENGTH(TRIM(user_no))>0
         AND OCTET_LENGTH(user_no)=OCTET_LENGTH(TRIM(user_no)) AND guest_no IS NULL
         AND ((identity_revision IS NOT NULL AND identity_revision>0)
              OR (identity_revision IS NULL AND admission_kind='MANUAL_OFFLINE' AND caller IS NOT NULL AND caller='BEAUTY' AND operation_no IS NOT NULL
        AND entity_no IS NOT NULL AND store_no IS NOT NULL
        AND CHAR_LENGTH(TRIM(operation_no))>0 AND CHAR_LENGTH(TRIM(entity_no))>0
        AND CHAR_LENGTH(TRIM(store_no))>0)))
        OR (customer_kind='GUEST' AND user_no IS NULL AND guest_no IS NOT NULL
            AND CHAR_LENGTH(TRIM(guest_no))>0 AND OCTET_LENGTH(guest_no)=OCTET_LENGTH(TRIM(guest_no))
            AND identity_revision IS NOT NULL AND identity_revision>0 AND admission_kind='MANUAL_OFFLINE' AND caller IS NOT NULL AND caller='BEAUTY' AND operation_no IS NOT NULL
        AND entity_no IS NOT NULL AND store_no IS NOT NULL
        AND CHAR_LENGTH(TRIM(operation_no))>0 AND CHAR_LENGTH(TRIM(entity_no))>0
        AND CHAR_LENGTH(TRIM(store_no))>0) OR (customer_kind='CHANNEL' AND admission_kind='CHANNEL' AND user_no IS NULL
        AND guest_no IS NULL AND identity_revision IS NULL AND caller IS NOT NULL
        AND caller IN ('FOOD','RETAIL') AND entity_no IS NOT NULL AND store_no IS NOT NULL
        AND operation_no IS NOT NULL AND CHAR_LENGTH(TRIM(entity_no))>0
        AND CHAR_LENGTH(TRIM(store_no))>0 AND CHAR_LENGTH(TRIM(operation_no))>0)
        OR (customer_kind='WALK_IN' AND admission_kind='STORE_SALE' AND user_no IS NULL
            AND guest_no IS NULL AND identity_revision IS NULL AND caller IS NOT NULL AND caller IN ('POS','RETAIL')
            AND entity_no IS NOT NULL AND store_no IS NOT NULL AND operation_no IS NOT NULL
            AND client_order_no IS NOT NULL AND CHAR_LENGTH(TRIM(entity_no))>0
            AND CHAR_LENGTH(TRIM(store_no))>0 AND CHAR_LENGTH(TRIM(operation_no))>0
            AND CHAR_LENGTH(TRIM(client_order_no))>0));
ALTER TABLE ord_store_order DROP CHECK ck_counter_sub_party;
ALTER TABLE ord_store_order ADD CONSTRAINT ck_counter_sub_party CHECK (
        (customer_kind='USER' AND user_no IS NOT NULL AND CHAR_LENGTH(TRIM(user_no))>0
         AND OCTET_LENGTH(user_no)=OCTET_LENGTH(TRIM(user_no)) AND guest_no IS NULL
         AND ((identity_revision IS NOT NULL AND identity_revision>0)
              OR (identity_revision IS NULL AND admission_kind='MANUAL_OFFLINE' AND caller IS NOT NULL AND caller='BEAUTY' AND source_operation_no IS NOT NULL
        AND store_no IS NOT NULL AND CHAR_LENGTH(TRIM(store_no))>0
        AND CHAR_LENGTH(TRIM(entity_no))>0 AND CHAR_LENGTH(TRIM(source_operation_no))>0
        AND fulfillment IS NOT NULL AND fulfillment='STORE_VERIFY'
        AND fulfillment_authority IS NOT NULL AND fulfillment_authority='SERVICE_EXECUTION')))
        OR (customer_kind='GUEST' AND user_no IS NULL AND guest_no IS NOT NULL
            AND CHAR_LENGTH(TRIM(guest_no))>0 AND OCTET_LENGTH(guest_no)=OCTET_LENGTH(TRIM(guest_no))
            AND identity_revision IS NOT NULL AND identity_revision>0 AND admission_kind='MANUAL_OFFLINE' AND caller IS NOT NULL AND caller='BEAUTY' AND source_operation_no IS NOT NULL
        AND store_no IS NOT NULL AND CHAR_LENGTH(TRIM(store_no))>0
        AND CHAR_LENGTH(TRIM(entity_no))>0 AND CHAR_LENGTH(TRIM(source_operation_no))>0
        AND fulfillment IS NOT NULL AND fulfillment='STORE_VERIFY'
        AND fulfillment_authority IS NOT NULL AND fulfillment_authority='SERVICE_EXECUTION') OR (customer_kind='CHANNEL' AND admission_kind='CHANNEL' AND user_no IS NULL
        AND guest_no IS NULL AND identity_revision IS NULL AND caller IS NOT NULL
        AND caller IN ('FOOD','RETAIL') AND entity_no IS NOT NULL AND store_no IS NOT NULL
        AND CHAR_LENGTH(TRIM(entity_no))>0 AND CHAR_LENGTH(TRIM(store_no))>0
        AND fulfillment_authority IS NULL AND source_operation_no IS NULL)
        OR (customer_kind='WALK_IN' AND admission_kind='STORE_SALE' AND user_no IS NULL
            AND guest_no IS NULL AND identity_revision IS NULL AND caller IS NOT NULL AND caller IN ('POS','RETAIL')
            AND entity_no IS NOT NULL AND store_no IS NOT NULL AND CHAR_LENGTH(TRIM(entity_no))>0
            AND CHAR_LENGTH(TRIM(store_no))>0 AND fulfillment_authority IS NULL AND source_operation_no IS NULL));

UPDATE ord_pay_group SET caller = 'RETAIL', updated_at = updated_at WHERE caller = 'POS';
UPDATE ord_store_order SET caller = 'RETAIL', updated_at = updated_at WHERE caller = 'POS';
UPDATE ord_store_order SET order_channel = CASE WHEN admission_kind = 'CHANNEL' THEN 'PLATFORM' WHEN admission_kind IN ('STORE_SALE','MANUAL_OFFLINE') THEN 'STORE' WHEN fulfillment IS NULL OR fulfillment IN ('DINE_IN','APPOINTMENT') THEN 'STORE' ELSE 'ONLINE' END, checkout_at = created_at, updated_at = updated_at;
UPDATE ord_store_order s SET currency = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.currency FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.currency END, paid_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.paid_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.paid_at END, pay_deadline_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_deadline_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_deadline_at END, pay_scene = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_scene FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_scene END, receipt_provenance = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.receipt_provenance FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.receipt_provenance END, offline_confirmed_by = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_by FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_by END, offline_confirmed_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_at END, client_order_no = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.client_order_no FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.client_order_no END, invoice_timing = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.invoice_timing FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.invoice_timing END, points_integrated = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.points_integrated FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.points_integrated END, pay_stage = CASE WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN CASE WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN ('WAIT_OFFLINE_PAY','TO_OFF_PAY') THEN 'OFFLINE' WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN ('POINTS_PENDING','TO_POINTS') THEN 'POINTS_PENDING' ELSE 'NONE' END ELSE 'NONE' END, pay_state = CASE WHEN s.order_channel = 'PLATFORM' AND s.status NOT IN ('CANCELLED','REFUNDED') THEN 'PLATFORM_PAID' WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN 'UNPAID' WHEN s.status = 'CANCELLED' AND s.refunded_minor = 0 THEN 'CANCELLED' WHEN s.status = 'REFUNDED' THEN 'REFUNDED' WHEN s.refunded_minor = 0 THEN 'PAID' WHEN s.refunded_minor < s.pay_amount THEN 'PARTIAL_REFUNDED' ELSE 'REFUNDED' END, progress = CASE WHEN s.order_channel = 'STORE' THEN 'NONE' WHEN s.status = 'CANCELLED' OR (s.status = 'REFUNDED' AND s.completed_at IS NULL) THEN 'CANCELLED' WHEN s.status IN ('COMPLETED','REFUNDED') THEN 'DONE' WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN 'NEW' WHEN s.status = 'FULFILLING' AND s.fulfillment IN ('EXPRESS','MERCHANT_DELIVERY','CHANNEL_DELIVERY') THEN 'DELIVERING' WHEN s.ready_at IS NOT NULL AND s.fulfillment IN ('STORE_PICKUP','NEIGHBOR_PICKUP') THEN 'READY_PICKUP' WHEN s.ready_at IS NOT NULL AND s.fulfillment = 'CHANNEL_DELIVERY' THEN 'READY_COURIER' WHEN s.ready_at IS NOT NULL THEN 'READY_SHIP' ELSE 'PREPARING' END, updated_at = s.updated_at;

-- 订单改造 D3：旧行的短写改成长名（状态机 D8，库里只留长名；旧库 status 是 VARCHAR(16)，长名放得下）
UPDATE ord_pay_group SET status = CASE status WHEN 'TO_PAY' THEN 'WAIT_PAY' WHEN 'TO_OFF_PAY' THEN 'WAIT_OFFLINE_PAY' WHEN 'TO_POINTS' THEN 'POINTS_PENDING' END, updated_at = updated_at WHERE status IN ('TO_PAY','TO_OFF_PAY','TO_POINTS');
UPDATE ord_store_order SET status = CASE status WHEN 'TO_PAY' THEN 'WAIT_PAY' WHEN 'TO_FULFILL' THEN 'WAIT_FULFILL' END, updated_at = updated_at WHERE status IN ('TO_PAY','TO_FULFILL');
