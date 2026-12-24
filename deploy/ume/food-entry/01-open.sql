-- 给一家店开通餐饮入口（END_FNB）。库：n_base。步骤与检查见同目录 README.md。
-- 执行前在同一个连接里先设两个变量：SET @store_no='门店号', @operator='执行人';
-- 只加一行，不改方案、不改表。条件不符或已经开着，一行都不加；可以重复执行。
START TRANSACTION;
SET @now := CAST(UNIX_TIMESTAMP(NOW(3)) * 1000 AS SIGNED);
-- 锁住这家店，两个人同时执行也只会加一行
SELECT id INTO @store_id FROM mch_store WHERE tenant_no = 'MAIN' AND store_no = @store_no FOR UPDATE;
INSERT INTO mch_store_end_grant (tenant_no, store_no, end_code, entitlement_code, client_id, period_no, grant_no,
       entitlement_version, schedule_revision, segment_seq, schedule_event_no, operation_ref_no, reason_type,
       start_at, end_at, state, reason, created_by, updated_by)
SELECT s.tenant_no, s.store_no, 'END_FNB', 'END_FNB', 'biz-app', CONCAT('FNB-MANUAL-', @now), REPLACE(UUID(), '-', ''),
       0, 0, 1, 'FNB-MANUAL-OPEN', 'FNB-MANUAL-OPEN', 'OPS_ADJUST',
       @now, NULL, 'ACTIVE', '首店单独开通餐饮入口', @operator, @operator
  FROM mch_store s
 WHERE s.tenant_no = 'MAIN' AND s.store_no = @store_no AND s.deleted = 0
   AND s.status = 'ACTIVE' AND s.business_type_code = 'FOOD' AND s.commerce_model = 'STORE_V1'
   AND @operator IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM mch_store_end_grant g WHERE g.tenant_no = s.tenant_no AND g.store_no = s.store_no
                      AND g.entitlement_code = 'END_FNB' AND g.deleted = 0)
   AND NOT EXISTS (SELECT 1 FROM mch_store_end_grant_revision r WHERE r.tenant_no = s.tenant_no
                      AND r.store_no = s.store_no AND r.entitlement_code = 'END_FNB');
SET @added := ROW_COUNT();
COMMIT;
SELECT IF(@added = 1, 'opened', 'nothing changed, see README') AS result, @store_no AS store_no;
