-- 已有库可能手工改过键。只有完整、可见且排序相同的替代键均存在才清理。
-- verify_code 单列全局唯一，NULL 本来就允许重复。取货点仍有 pickup_no,status 前缀。
SET @order_keys_ok = (
    SELECT COUNT(*) = 5 FROM (
        SELECT index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
        FROM information_schema.statistics
        WHERE table_schema=DATABASE() AND table_name='ord_store_order'
        GROUP BY index_name,non_unique
        HAVING COUNT(*)=COUNT(column_name) AND COUNT(sub_part)=0
           AND SUM(is_visible='YES' AND index_type='BTREE' AND collation='A')=COUNT(*)
    ) AS keys_found
    WHERE (index_name,non_unique,cols) IN (
        ('idx_entity_status',1,'entity_no,status'),
        ('idx_sub_order_entity_recv',1,'entity_no,status,created_at'),
        ('uk_ord_sub_order_pickup_no_verify_code',0,'pickup_no,verify_code'),
        ('uk_verify_code',0,'verify_code'),
        ('idx_sub_pickup_status',1,'pickup_no,status'))
);
SET @trim_order_keys = IF(@order_keys_ok,
    'ALTER TABLE ord_store_order DROP INDEX idx_entity_status, DROP INDEX uk_ord_sub_order_pickup_no_verify_code',
    'DO 0');
PREPARE order_key_cleanup FROM @trim_order_keys;
EXECUTE order_key_cleanup;
DEALLOCATE PREPARE order_key_cleanup;
SET @order_keys_ok=NULL, @trim_order_keys=NULL;
