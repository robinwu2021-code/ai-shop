-- 待交付单元按门店列「还没做的」（TDD-付清后按商品种类交接 §3.4，行业认领端口）。
-- 已交付的行只增不减，没有这个索引，列一次要翻完这家店卖过的每一份。只加索引，不动列和数据。
ALTER TABLE `ord_fulfillment_unit`
  ADD KEY `idx_seu_open` (`tenant_no`, `entity_no`, `store_no`, `state`);
