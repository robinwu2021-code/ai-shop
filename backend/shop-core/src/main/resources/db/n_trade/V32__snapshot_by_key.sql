-- 门店无覆盖记录时省掉逐个 SKU 探测和类目补读。入口使用商品库只读可重复读事务。
-- 对已使用覆盖价的门店仍按覆盖行决定可见、库存、价格及变更时间，类目由 Java 在同一快照内补齐。
DELIMITER $$
CREATE PROCEDURE prd_snapshot_by_key(
    IN p_tenant VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_entity VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_store VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_market VARCHAR(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
    IN p_goods JSON, IN p_include_gone BOOLEAN,
    IN p_after VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_limit INT)
SQL SECURITY INVOKER READS SQL DATA
BEGIN
    DECLARE has_rows BOOLEAN;
    -- 只查门店索引的首行。其他市场或已删除的记录至多使查询选择通用分支。
    SET has_rows = EXISTS(SELECT 1 FROM prd_store_sku WHERE store_no=p_store);
    IF NOT has_rows AND @@session.transaction_isolation='REPEATABLE-READ' AND @@autocommit=0 THEN
        -- 先限定本店商品并取一次类目，再按商品、市场、租户读取 SKU 覆盖索引。
        SELECT /*+ JOIN_PREFIX(g,c,s) JOIN_INDEX(s idx_goods) NO_BNL(c) */
               s.sku_no,g.goods_no,g.title,NULL AS store_price,s.price AS sku_price,s.barcode,NULL AS stock,
               g.duration_min,g.category_no,
               CASE WHEN g.deleted=0 AND s.deleted=0 AND g.on_sale=1 AND g.audit_status='APPROVED'
                    AND s.status='ACTIVE' THEN 0 ELSE 1 END AS gone,
               GREATEST(g.updated_at,s.updated_at) AS changed_at,c.name AS category_name
          FROM prd_goods g
          JOIN prd_sku s ON g.tenant_no=s.tenant_no AND g.goods_no=s.goods_no
          LEFT JOIN prd_category c ON c.category_no=g.category_no AND c.deleted=0
         WHERE s.tenant_no=p_tenant AND g.entity_no=p_entity AND s.market=p_market AND g.store_no=p_store
           AND (p_after IS NULL OR s.sku_no>p_after)
           AND (p_goods IS NULL OR RTRIM(g.goods_no) MEMBER OF (p_goods))
        HAVING p_include_gone OR gone=0
         ORDER BY s.sku_no LIMIT p_limit;
    ELSE
        SELECT s.sku_no,g.goods_no,g.title,ss.price AS store_price,s.price AS sku_price,s.barcode,
               ss.sellable_qty AS stock,g.duration_min,g.category_no,
               CASE WHEN g.deleted=0 AND s.deleted=0 AND g.on_sale=1 AND g.audit_status='APPROVED'
                    AND s.status='ACTIVE' AND (ss.on_sale IS NULL OR ss.on_sale=1) THEN 0 ELSE 1 END AS gone,
               GREATEST(g.updated_at,s.updated_at,COALESCE(ss.updated_at,s.updated_at)) AS changed_at,
               NULL AS category_name
          FROM prd_goods g
          JOIN prd_sku s ON g.tenant_no=s.tenant_no AND g.goods_no=s.goods_no
          LEFT JOIN prd_store_sku ss ON ss.tenant_no=s.tenant_no AND ss.store_no=p_store
               AND ss.sku_no=s.sku_no AND ss.market=s.market AND ss.deleted=0
         WHERE s.tenant_no=p_tenant AND g.entity_no=p_entity AND s.market=p_market
           AND (g.store_no=p_store OR ss.sku_no IS NOT NULL)
           AND (p_after IS NULL OR s.sku_no>p_after)
           AND (p_goods IS NULL OR RTRIM(g.goods_no) MEMBER OF (p_goods))
        HAVING p_include_gone OR gone=0
         ORDER BY s.sku_no LIMIT p_limit;
    END IF;
END$$
DELIMITER ;
