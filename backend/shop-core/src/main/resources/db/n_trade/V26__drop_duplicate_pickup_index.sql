-- 自提点和核销码已有同列唯一键。只删重复的普通索引，任一键缺失或定义漂移时跳过。
SET @pickup_duplicate = (
    SELECT COUNT(*) = 2 FROM (
        SELECT index_name
          FROM information_schema.statistics
         WHERE table_schema = DATABASE() AND table_name = 'ord_store_order'
           AND ((index_name = 'idx_pickup_code' AND non_unique = 1)
             OR (index_name = 'uk_ord_sub_order_pickup_no_verify_code' AND non_unique = 0))
         GROUP BY index_name
        HAVING COUNT(*) = 2 AND COUNT(sub_part) = 0
           AND SUM(is_visible = 'YES' AND index_type = 'BTREE' AND collation = 'A') = 2
           AND GROUP_CONCAT(column_name ORDER BY seq_in_index) = 'pickup_no,verify_code'
    ) AS matching_indexes
);
SET @pickup_sql = IF(@pickup_duplicate, 'ALTER TABLE ord_store_order DROP INDEX idx_pickup_code', 'DO 0');
PREPARE pickup_cleanup FROM @pickup_sql;
EXECUTE pickup_cleanup;
DEALLOCATE PREPARE pickup_cleanup;
SET @pickup_sql = NULL, @pickup_duplicate = NULL;
