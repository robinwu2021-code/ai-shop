-- 首店启用任务之前的积压检查。只读，在 .61 上用只读帐号执行；结果交回看过再启用。
-- 餐饮自己的五个任务只读写 fnb_* 表，这些表是上线时新建的空表，不用查。下面只查与美业、零售共用的。
-- 更全的一份在 backend/scripts/job-backlog-check.sql；这里把 order-auto-close 按商家与来源拆开，并照代码排除不会关的单。
SET @now_ms = CAST(UNIX_TIMESTAMP(NOW(3)) * 1000 AS UNSIGNED);

-- 1a. order-auto-close 第一轮会关掉的单：按商家、门店、来源、方式。库里没有单轮上限，一次全关
SELECT s.entity_no, s.store_no, s.caller, s.order_kind, g.status, COUNT(DISTINCT g.pay_group_no) AS 单数,
       SUM(s.pay_amount) AS 金额分, FROM_UNIXTIME(MIN(g.pay_deadline_at)/1000) AS 最早到期, FROM_UNIXTIME(MAX(g.pay_deadline_at)/1000) AS 最近到期,
       SUM(s.appointment_slot_no IS NOT NULL) AS 占着预约时段
  FROM n_trade_full.ord_pay_group g JOIN n_trade_full.ord_store_order s ON s.pay_group_no = g.pay_group_no AND s.deleted = 0
 WHERE g.deleted = 0 AND g.status IN ('WAIT_PAY','POINTS_PENDING') AND g.pay_deadline_at <= @now_ms
   AND COALESCE(g.admission_kind,'') <> 'MANUAL_OFFLINE'
   AND NOT EXISTS (SELECT 1 FROM n_trade_full.ord_store_order x WHERE x.pay_group_no = g.pay_group_no
                    AND (COALESCE(x.order_kind,'') = 'DINE_BATCH' OR x.inventory_lifecycle_version = 3))
 GROUP BY s.entity_no, s.store_no, s.caller, s.order_kind, g.status ORDER BY 单数 DESC;

-- 1b. 其中占着库存的：第一轮会放回这么多。放回后可售数会变大
SELECT l.status, COUNT(*) AS 占用行 FROM n_trade_full.prd_stock_lock l
  JOIN n_trade_full.ord_pay_group g ON g.pay_group_no = l.lock_no
 WHERE g.deleted = 0 AND g.status IN ('WAIT_PAY','POINTS_PENDING') AND g.pay_deadline_at <= @now_ms AND l.status = 'LOCKED' GROUP BY l.status;

-- 1c. 下单做到一半没了结的（同一个任务先处理它们，一轮 100 笔）
SELECT status, stock_authority, COUNT(*) AS 笔数, MIN(created_at) AS 最早 FROM n_trade_full.ord_create_intent
 WHERE creation_kind = 'LEGACY' AND status IN ('PREPARED','RECOVERING','RECOVERY_REQUIRED') AND next_attempt_at <= @now_ms
 GROUP BY status, stock_authority;

-- 2. industry-transaction-recovery：付款结果没定的行业单（美业、餐饮共用），一轮 200 笔，只查询，不发起收款
SELECT source_system, status, payment_state, COUNT(*) AS 笔数, MIN(created_at) AS 最早 FROM n_trade_full.ord_industry_order_source
 WHERE (next_recovery_at IS NULL OR next_recovery_at <= @now_ms)
   AND (status = 'PREPARED' OR (status = 'BOUND' AND payment_state IN ('OPENING','OPEN','DISPATCHING','READY','UNKNOWN','UNPAID','SUCCESS')))
 GROUP BY source_system, status, payment_state;

-- 3. industry-non-payment-recovery：做到一半的履约与改应收，一轮各 100 笔
SELECT '履约' AS 类, source_system, status, COUNT(*) AS 笔数, MIN(created_at) AS 最早 FROM n_trade_full.ord_fulfillment
 WHERE tenant_no = 'MAIN' AND source_system <> 'SELF' AND status IN ('PENDING','DOING') AND JSON_LENGTH(command_snapshot,'$.lines') > 0 GROUP BY source_system, status
UNION ALL SELECT '改应收', source_system, status, COUNT(*), MIN(created_at) FROM n_trade_full.ord_after_sale
 WHERE type = 'RETURN_DISH' AND status = 'APPLIED' GROUP BY source_system, status;

-- 4. print-lifecycle：没了结的打印任务、占着的打印机、没应用的回执。上线前应当都是 0
SELECT '任务' AS 类, delivery_stage AS 状态, COUNT(*) AS 数 FROM n_service.prn_job
 WHERE delivery_stage NOT IN ('COMPLETED','FAILED','CANCELLED','STALE') GROUP BY delivery_stage
UNION ALL SELECT '打印机被占着', connection_type, COUNT(*) FROM n_service.prn_printer WHERE active_attempt_no IS NOT NULL GROUP BY connection_type
UNION ALL SELECT '回执没应用', attempt_kind, COUNT(*) FROM n_service.prn_attempt WHERE attempt_kind = 'RECEIPT' AND status = 'PENDING' GROUP BY attempt_kind;

-- 5. 没有主库锁表或这张表写不了，任务会全部报错
SELECT COUNT(*) AS 应为1 FROM information_schema.tables WHERE table_schema = 'n_base' AND table_name = 'shedlock';

-- 6. store-order-late-collection-return：待退的逐笔列出，启用后会真的退钱。刷卡机收的不在内
-- LATE 退全额；AMOUNT_MISMATCH 只退多出的部分，这里列的是收到的全额。首店包不退 AMOUNT_MISMATCH，v2 才退
SELECT p.entity_no, p.store_no, p.store_order_no, p.pay_order_no, p.source, p.exception_reason, p.currency, p.amount_minor AS 金额分,
       p.received_at AS 到账
  FROM n_trade_full.ord_payment p
 WHERE p.tenant_no = 'MAIN' AND p.purpose = 'PAY' AND p.deleted = 0 AND p.pay_order_no IS NOT NULL
   AND (p.source IN ('STORE_COLLECT','ONLINE') AND p.exception_reason = 'LATE' OR p.source = 'ONLINE' AND p.exception_reason = 'AMOUNT_MISMATCH')
   AND COALESCE(JSON_LENGTH(p.offline_history),0) < 3
   AND NOT EXISTS (SELECT 1 FROM n_trade_full.ord_payment r WHERE r.tenant_no = 'MAIN' AND r.corrects_record_no = p.record_no
                    AND r.purpose = 'REFUND' AND r.deleted = 0 AND (p.source = 'STORE_COLLECT' OR r.note = 'RETURN'))
   AND NOT EXISTS (SELECT 1 FROM n_trade_full.ord_terminal_payment t WHERE t.tenant_no = 'MAIN' AND t.pay_order_no = p.pay_order_no
                    AND t.terminal_no IS NOT NULL AND t.deleted = 0)
 ORDER BY p.id;
