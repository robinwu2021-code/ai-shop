-- 限量与临时停售（TDD-限量与临时停售 §2.1）：补唯一键和索引，说明列的取值；不加表，不动数据。
-- 没有代码写过 prd_sales_quota；正式库若有手工写进去的重复生效行，加唯一键会失败，上线前先跑设计稿 §3 的检查语句。
ALTER TABLE `prd_sales_quota`
  MODIFY COLUMN `mode` varchar(16) NOT NULL COMMENT '方式：SOLD_OUT 临时停售 / QUOTA 限量 / PREORDER_LIMIT 预订限量',
  MODIFY COLUMN `business_date` date DEFAULT NULL COMMENT '限量算哪一天的；停售为空',
  MODIFY COLUMN `starts_at` datetime(3) NOT NULL COMMENT '从这一刻起生效（含），UTC',
  MODIFY COLUMN `expires_at` datetime(3) DEFAULT NULL COMMENT '到这一刻失效（不含），UTC；空表示直到手动解除',
  MODIFY COLUMN `reserved_qty` decimal(18,6) NOT NULL COMMENT '先占住、还没算卖出的量，初值 0；零售下单直接算卖出，不用这一列',
  MODIFY COLUMN `consumed_qty` decimal(18,6) NOT NULL COMMENT '已卖出的量，初值 0；没付款就取消的会减回来，离线补传可以让它超过总量',
  MODIFY COLUMN `status` varchar(10) NOT NULL COMMENT '状态：ACTIVE 生效 / CLEARED 已解除；过期看 expires_at，不改状态',
  MODIFY COLUMN `reason` varchar(255) NOT NULL COMMENT '设置原因，没填为空串',
  ADD COLUMN `active_key` varchar(160) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` = 'ACTIVE' AND `deleted` = 0 THEN CONCAT_WS('|', `mode`, `store_no`, `sku_no`, COALESCE(CONCAT(`business_date`, ''), ''), COALESCE(`order_source`, ''), COALESCE(`fulfillment`, '')) END) STORED COMMENT '生效中 = 方式|门店|SKU|营业日|来源|履约，解除后为空；配合唯一键保证同一范围的规则至多一条在生效' AFTER `reason`,
  ADD UNIQUE KEY `uk_prd_sales_quota_active_key` (`active_key`),
  ADD KEY `idx_prd_sales_quota_store_no_sku_no_status` (`store_no`, `sku_no`, `status`);
ALTER TABLE `prd_stock_lock`
  MODIFY COLUMN `lock_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '锁单号，等于订单号；QUOTA 行必须为空，库存按它找自己的行',
  MODIFY COLUMN `batch_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'QUOTA 时占用的是哪一单：零售为门店订单号',
  MODIFY COLUMN `fulfillment_ref` varchar(64) DEFAULT NULL COMMENT '所属的门店订单号；QUOTA 行必须为空',
  ADD KEY `idx_prd_stock_lock_batch_no` (`batch_no`);
