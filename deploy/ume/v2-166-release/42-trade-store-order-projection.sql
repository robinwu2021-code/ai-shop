-- 42：门店订单加列、回填（订单改造 D2，2026-12-15；TDD-订单改造D2-门店订单加列与双写）。
--     ord_store_order 加 19 列：下单渠道 order_channel、投影列 pay_state / pay_stage / progress、付款方式摘要 pay_summary、
--     启动结帐时间 checkout_at、已备好时间 ready_at，以及从合并支付单 ord_pay_group 抄来的 12 项付款字段。
--     回填：零售收银单 caller POS → RETAIL（两张表）；order_channel、checkout_at（= created_at）；
--     replaces_store_order_no（按合并支付单的 replaces_pay_group_no 找，那张单只有一张门店订单时才填）；收款纪录 ord_payment.store_order_no 能对上的补上；最后整表跑一遍刷新语句
--     （与代码 StoreOrderProjectionSql.SET 逐字相同，测试核对）。回填都不改 updated_at。**未经用户批准不得在 .61 执行**。
-- 目标库：.61 **n_trade_full**，且 **39 号脚本已执行**（表名已是 ord_store_order / ord_pay_group）。
--     mysql --default-character-set=utf8mb4 n_trade_full < 42-trade-store-order-projection.sql （不加 --force）
-- 顺序：先跑本脚本再上新包（新包写这些列）；旧包照常能跑（新列都有默认值，旧包不写；caller 旧包仍写 POS，
--     交易库上没有约束拦它，新包上线后再跑一次第 2 步即可）。
-- 可重复执行：加列逐列判断，已存在的跳过；order_channel、checkout_at 只在本次刚加列时回填（不覆盖新包写的值）；
--     其余回填本身就是幂等的。每条加列带 ALGORITHM=INSTANT，做不到直接报错，不会重建表。lock_wait_timeout 5 秒。
-- 回退：新列旧包不读，留着无害；要删按 1.x 倒序 ALTER TABLE ord_store_order DROP COLUMN …；caller 改回
--     UPDATE ord_pay_group / ord_store_order SET caller='POS', updated_at=updated_at WHERE caller='RETAIL' AND admission_kind='STORE_SALE'。

SET SESSION lock_wait_timeout = 5;

-- 0. 核对：库应为 n_trade_full；下面要用到的 30 列都在才继续（@ok = 1）
SELECT DATABASE() AS db;
SET @ok = (SELECT COUNT(*) = 30 FROM information_schema.columns c
  JOIN (SELECT 'ord_store_order' AS tb, 'status' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'completed_at' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'created_at' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'pay_group_no' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'refunded_minor' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'pay_amount' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'fulfillment' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'admission_kind' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'caller' AS cn UNION ALL SELECT 'ord_store_order' AS tb, 'updated_at' AS cn UNION ALL SELECT 'ord_pay_group', 'currency' UNION ALL SELECT 'ord_pay_group', 'paid_at' UNION ALL SELECT 'ord_pay_group', 'pay_deadline_at' UNION ALL SELECT 'ord_pay_group', 'payable_sealed_at' UNION ALL SELECT 'ord_pay_group', 'pay_scene' UNION ALL SELECT 'ord_pay_group', 'receipt_provenance' UNION ALL SELECT 'ord_pay_group', 'offline_confirmed_by' UNION ALL SELECT 'ord_pay_group', 'offline_confirmed_at' UNION ALL SELECT 'ord_pay_group', 'client_order_no' UNION ALL SELECT 'ord_pay_group', 'invoice_timing' UNION ALL SELECT 'ord_pay_group', 'points_integrated' UNION ALL SELECT 'ord_pay_group', 'replaces_pay_group_no' UNION ALL SELECT 'ord_pay_group', 'status' UNION ALL SELECT 'ord_pay_group', 'caller' UNION ALL SELECT 'ord_pay_group', 'updated_at' UNION ALL SELECT 'ord_payment', 'biz_type' UNION ALL SELECT 'ord_payment', 'biz_no' UNION ALL SELECT 'ord_payment', 'store_order_no' UNION ALL SELECT 'ord_payment', 'pay_group_no' UNION ALL SELECT 'ord_payment', 'updated_at') e ON e.tb = c.table_name AND e.cn = c.column_name
 WHERE c.table_schema = DATABASE());
SELECT @ok AS columns_present;
SET @fresh = (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'order_channel');
SELECT @fresh AS adding_columns_now;

-- 1.1 order_channel
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'order_channel'),
  'ALTER TABLE ord_store_order ADD COLUMN `order_channel` varchar(16) NOT NULL DEFAULT ''STORE'' COMMENT ''下单渠道：STORE 门店、ONLINE 自家线上、PLATFORM 外部平台；建单时写定'' AFTER `status`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.order_channel 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.2 pay_state
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'pay_state'),
  'ALTER TABLE ord_store_order ADD COLUMN `pay_state` varchar(20) NOT NULL DEFAULT ''UNPAID'' COMMENT ''付款状态（页面用，不参与状态机）：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID'' AFTER `order_channel`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.pay_state 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.3 pay_stage
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'pay_stage'),
  'ALTER TABLE ord_store_order ADD COLUMN `pay_stage` varchar(16) NOT NULL DEFAULT ''NONE'' COMMENT ''待付款的子阶段：NONE 普通、POINTS_PENDING 等积分确认、OFFLINE 等线下付款；付清后为 NONE'' AFTER `pay_state`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.pay_stage 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.4 progress
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'progress'),
  'ALTER TABLE ord_store_order ADD COLUMN `progress` varchar(20) NOT NULL DEFAULT ''NONE'' COMMENT ''履约状态（页面用）：NONE 门店单、NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED'' AFTER `pay_stage`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.progress 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.5 pay_summary
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'pay_summary'),
  'ALTER TABLE ord_store_order ADD COLUMN `pay_summary` varchar(64) DEFAULT NULL COMMENT ''付款方式摘要：CARD、QR、LINK、CASH，分次用 + 连接'' AFTER `progress`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.pay_summary 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.6 checkout_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'checkout_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `checkout_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT ''启动结帐时间；列表排序、按日期筛'' AFTER `pay_summary`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.checkout_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.7 currency
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'currency'),
  'ALTER TABLE ord_store_order ADD COLUMN `currency` varchar(8) NOT NULL DEFAULT ''TWD'' COMMENT ''币种，ISO 4217 代码'' AFTER `checkout_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.currency 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.8 paid_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'paid_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `paid_at` bigint DEFAULT NULL COMMENT ''付款成功时间（毫秒时间戳）'' AFTER `currency`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.paid_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.9 pay_deadline_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'pay_deadline_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `pay_deadline_at` bigint DEFAULT NULL COMMENT ''付款截止时间（毫秒时间戳），超过自动取消'' AFTER `paid_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.pay_deadline_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.10 payable_sealed_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'payable_sealed_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `payable_sealed_at` bigint DEFAULT NULL COMMENT ''应付金额封存时间（毫秒时间戳）：发起收款后禁止改价'' AFTER `pay_deadline_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.payable_sealed_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.11 pay_scene
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'pay_scene'),
  'ALTER TABLE ord_store_order ADD COLUMN `pay_scene` varchar(16) DEFAULT NULL COMMENT ''下单端：MP_WECHAT、MP_ALIPAY、IOS、ANDROID、H5、POS'' AFTER `payable_sealed_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.pay_scene 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.12 receipt_provenance
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'receipt_provenance'),
  'ALTER TABLE ord_store_order ADD COLUMN `receipt_provenance` varchar(24) DEFAULT NULL COMMENT ''收款依据来源：PAY_DOMAIN 支付库回执、MERCHANT_DECLARED 商家自报线下收款'' AFTER `pay_scene`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.receipt_provenance 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.13 offline_confirmed_by
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'offline_confirmed_by'),
  'ALTER TABLE ord_store_order ADD COLUMN `offline_confirmed_by` varchar(32) DEFAULT NULL COMMENT ''线下收款的确认人（B 端操作员编号）'' AFTER `receipt_provenance`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.offline_confirmed_by 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.14 offline_confirmed_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'offline_confirmed_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `offline_confirmed_at` bigint DEFAULT NULL COMMENT ''线下收款的确认时间（毫秒时间戳）'' AFTER `offline_confirmed_by`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.offline_confirmed_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.15 client_order_no
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'client_order_no'),
  'ALTER TABLE ord_store_order ADD COLUMN `client_order_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''客户端（POS/小程序）生成的本地单号，用于对账与离线补传'' AFTER `offline_confirmed_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.client_order_no 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.16 invoice_timing
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'invoice_timing'),
  'ALTER TABLE ord_store_order ADD COLUMN `invoice_timing` varchar(16) DEFAULT NULL COMMENT ''开票时机：ON_PAY 付款即开、ON_COMPLETE 完成后开、NONE 不开票'' AFTER `client_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.invoice_timing 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.17 replaces_store_order_no
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'replaces_store_order_no'),
  'ALTER TABLE ord_store_order ADD COLUMN `replaces_store_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''这张门店订单替代的原门店订单号（原单刷卡结果不明、另开新单）'' AFTER `invoice_timing`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.replaces_store_order_no 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.18 points_integrated
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'points_integrated'),
  'ALTER TABLE ord_store_order ADD COLUMN `points_integrated` tinyint NOT NULL DEFAULT 0 COMMENT ''是否已接入积分抵扣/发放计算：1 是、0 否'' AFTER `replaces_store_order_no`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.points_integrated 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
-- 1.19 ready_at
SET @ddl = IF(@ok = 1 AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'ord_store_order' AND column_name = 'ready_at'),
  'ALTER TABLE ord_store_order ADD COLUMN `ready_at` datetime(3) DEFAULT NULL COMMENT ''已备好时间（线上订单）；算 progress 的 READY_* 用'' AFTER `completed_at`, ALGORITHM=INSTANT',
  'SELECT ''ord_store_order.ready_at 已存在或闸门未过，未加'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 零售收银单 caller：POS → RETAIL
SET @ddl = IF(@ok = 1, 'UPDATE ord_pay_group SET caller = ''RETAIL'', updated_at = updated_at WHERE caller = ''POS''', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF(@ok = 1, 'UPDATE ord_store_order SET caller = ''RETAIL'', updated_at = updated_at WHERE caller = ''POS''', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. 下单渠道、启动结帐时间（只在本次刚加列时）
SET @ddl = IF(@ok = 1 AND @fresh = 1, 'UPDATE ord_store_order SET order_channel = CASE WHEN admission_kind = ''CHANNEL'' THEN ''PLATFORM'' WHEN admission_kind IN (''STORE_SALE'',''MANUAL_OFFLINE'') THEN ''STORE'' WHEN fulfillment IS NULL OR fulfillment IN (''DINE_IN'',''APPOINTMENT'') THEN ''STORE'' ELSE ''ONLINE'' END, checkout_at = created_at, updated_at = updated_at', 'SELECT ''列不是本次加的，order_channel / checkout_at 不回填'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 替代的原门店订单号
SET @ddl = IF(@ok = 1, 'UPDATE ord_store_order s JOIN ord_pay_group g ON g.pay_group_no = s.pay_group_no JOIN (SELECT pay_group_no, MIN(store_order_no) AS so FROM ord_store_order GROUP BY pay_group_no HAVING COUNT(*) = 1) r ON r.pay_group_no = g.replaces_pay_group_no SET s.replaces_store_order_no = r.so, s.updated_at = s.updated_at WHERE g.replaces_pay_group_no IS NOT NULL AND s.replaces_store_order_no IS NULL', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4b. 收款纪录的门店订单号：挂在门店订单上的取 biz_no；挂在合并支付单上、而那张单只有一张门店订单的取那一张。
--     订金挂在预约单、到店单上的留空（不改必填，见 TDD §5），第 6 步列出仍为空的行数
SET @ddl = IF(@ok = 1, 'UPDATE ord_payment SET store_order_no = biz_no, updated_at = updated_at WHERE store_order_no IS NULL AND biz_type = ''SUB_ORDER'' AND biz_no IS NOT NULL', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF(@ok = 1, 'UPDATE ord_payment p JOIN (SELECT pay_group_no, MIN(store_order_no) AS so FROM ord_store_order WHERE deleted = 0 GROUP BY pay_group_no HAVING COUNT(*) = 1) one ON one.pay_group_no = p.pay_group_no SET p.store_order_no = one.so, p.updated_at = p.updated_at WHERE p.store_order_no IS NULL', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. 投影列与抄来的列（整表）
SET @ddl = IF(@ok = 1, 'UPDATE ord_store_order s SET currency = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.currency FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.currency END, paid_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.paid_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.paid_at END, pay_deadline_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_deadline_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_deadline_at END, payable_sealed_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.payable_sealed_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.payable_sealed_at END, pay_scene = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_scene FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_scene END, receipt_provenance = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.receipt_provenance FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.receipt_provenance END, offline_confirmed_by = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_by FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_by END, offline_confirmed_at = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_at END, client_order_no = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.client_order_no FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.client_order_no END, invoice_timing = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.invoice_timing FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.invoice_timing END, points_integrated = CASE WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.points_integrated FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.points_integrated END, pay_stage = CASE WHEN s.status IN (''WAIT_PAY'',''TO_PAY'') THEN CASE WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN (''WAIT_OFFLINE_PAY'',''TO_OFF_PAY'') THEN ''OFFLINE'' WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN (''POINTS_PENDING'',''TO_POINTS'') THEN ''POINTS_PENDING'' ELSE ''NONE'' END ELSE ''NONE'' END, pay_state = CASE WHEN s.order_channel = ''PLATFORM'' AND s.status NOT IN (''CANCELLED'',''REFUNDED'') THEN ''PLATFORM_PAID'' WHEN s.status IN (''WAIT_PAY'',''TO_PAY'') THEN ''UNPAID'' WHEN s.status = ''CANCELLED'' AND s.refunded_minor = 0 THEN ''CANCELLED'' WHEN s.status = ''REFUNDED'' THEN ''REFUNDED'' WHEN s.refunded_minor = 0 THEN ''PAID'' WHEN s.refunded_minor < s.pay_amount THEN ''PARTIAL_REFUNDED'' ELSE ''REFUNDED'' END, progress = CASE WHEN s.order_channel = ''STORE'' THEN ''NONE'' WHEN s.status = ''CANCELLED'' OR (s.status = ''REFUNDED'' AND s.completed_at IS NULL) THEN ''CANCELLED'' WHEN s.status IN (''COMPLETED'',''REFUNDED'') THEN ''DONE'' WHEN s.status IN (''WAIT_PAY'',''TO_PAY'') THEN ''NEW'' WHEN s.status = ''FULFILLING'' AND s.fulfillment IN (''EXPRESS'',''MERCHANT_DELIVERY'',''CHANNEL_DELIVERY'') THEN ''DELIVERING'' WHEN s.ready_at IS NOT NULL AND s.fulfillment IN (''STORE_PICKUP'',''NEIGHBOR_PICKUP'') THEN ''READY_PICKUP'' WHEN s.ready_at IS NOT NULL AND s.fulfillment = ''CHANNEL_DELIVERY'' THEN ''READY_COURIER'' WHEN s.ready_at IS NOT NULL THEN ''READY_SHIP'' ELSE ''PREPARING'' END, updated_at = s.updated_at', 'SELECT ''闸门未过'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. 核对：各值的分布；没有合并支付单的门店订单（抄的列保持默认）
SELECT order_channel, pay_state, pay_stage, progress, caller, COUNT(*) AS n FROM ord_store_order WHERE deleted = 0
 GROUP BY order_channel, pay_state, pay_stage, progress, caller ORDER BY n DESC;
SELECT COUNT(*) AS store_orders_without_pay_group FROM ord_store_order s
 WHERE NOT EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no);
SELECT biz_type, purpose, COUNT(*) AS payments_without_store_order FROM ord_payment WHERE store_order_no IS NULL GROUP BY biz_type, purpose;
SELECT COUNT(*) AS pay_groups_without_store_order FROM ord_pay_group g
 WHERE NOT EXISTS (SELECT 1 FROM ord_store_order s WHERE s.pay_group_no = g.pay_group_no);
