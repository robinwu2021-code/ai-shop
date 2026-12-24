-- 撤回 01-open.sql 开通的餐饮入口。库：n_base。只动那份脚本加的行，商城正式开通的不受影响。
-- 执行前在同一个连接里先设两个变量：SET @store_no='门店号', @operator='执行人';
-- 行留着作记录，标成已撤销、已删除；之后可以再开。
UPDATE mch_store_end_grant
   SET state = 'REVOKED', deleted = 1, revoked_at = CAST(UNIX_TIMESTAMP(NOW(3)) * 1000 AS SIGNED),
       updated_by = @operator, version = version + 1
 WHERE tenant_no = 'MAIN' AND store_no = @store_no AND entitlement_code = 'END_FNB'
   AND operation_ref_no = 'FNB-MANUAL-OPEN' AND deleted = 0 AND @operator IS NOT NULL;
SELECT IF(ROW_COUNT() = 1, 'closed', 'nothing changed') AS result, @store_no AS store_no;
