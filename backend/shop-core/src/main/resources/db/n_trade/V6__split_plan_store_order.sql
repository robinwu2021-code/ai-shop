-- 餐饮点餐 M9 步骤 6：分帐方案挂门店订单号（审查单-分帐方案挂门店订单号-2026-12-21，独立审查有条件通过，用户 12-21 批准）。
-- 两张表此前没有任何代码读写，线上应为空表；执行前确认 SELECT COUNT(*) FROM ord_split_plan = 0。
ALTER TABLE ord_split_plan
  ADD COLUMN `store_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '分帐的门店订单号；零售门店销售单与餐饮结帐建的门店订单都写' AFTER `check_no`,
  ADD COLUMN `active_store_order_no` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` = 'CONFIRMED' THEN `store_order_no` END) STORED COMMENT '已确认时 = 门店订单号，其余为空；配合唯一键保证一张门店订单只有一个已确认方案' AFTER `store_order_no`,
  MODIFY COLUMN `check_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '分摊的到店单号（餐饮结帐单号）；零售门店销售单为空',
  ADD UNIQUE KEY `uk_split_plan_active` (`tenant_no`, `active_store_order_no`),
  ADD KEY `ix_split_plan_store_order` (`store_order_no`, `status`),
  ADD CONSTRAINT `ck_split_plan_owner` CHECK (`check_no` IS NOT NULL OR `store_order_no` IS NOT NULL),
  COMMENT = '分帐方案：一张门店订单（或到店单）怎么分开付';
ALTER TABLE ord_split_share
  ADD KEY `ix_split_share_plan` (`plan_no`);
