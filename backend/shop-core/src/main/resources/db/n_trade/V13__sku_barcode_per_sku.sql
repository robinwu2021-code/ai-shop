-- 零售 G01（TDD-按码找商品 §2.1）：条码表开始使用。
-- 商品归属门店（ADR-031）：同一主体两家店卖同一瓶水是两个 SKU、同一个国际码，所以唯一键从「主体 + 条码」改成「SKU + 条码」。
ALTER TABLE prd_sku_barcode
  DROP INDEX `uk_prd_sku_barcode_entity_no_barcode`,
  ADD UNIQUE KEY `uk_prd_sku_barcode_sku_no_barcode` (`sku_no`, `barcode`),
  ADD KEY `idx_prd_sku_barcode_entity_no_barcode` (`entity_no`, `barcode`);

-- 存量：SKU 上已有的条码各成一行主码。一个 SKU 每个市场一行，取编号最小的在用行（写入时最先落的是本市场）。
INSERT INTO prd_sku_barcode
  (tenant_no, entity_no, goods_no, sku_no, barcode, pack_level, pack_qty, is_primary, source, status, created_by)
SELECT s.tenant_no, s.entity_no, s.goods_no, s.sku_no, TRIM(s.barcode), 'UNIT', 1, 1, 'MANUAL', 'ACTIVE', 'SYS:V13'
FROM prd_sku s
JOIN (SELECT MIN(id) AS id FROM prd_sku WHERE deleted = 0 GROUP BY sku_no) first_row ON first_row.id = s.id
WHERE TRIM(s.barcode) <> ''
  AND NOT EXISTS (SELECT 1 FROM prd_sku_barcode b WHERE b.sku_no = s.sku_no AND b.barcode = TRIM(s.barcode));
