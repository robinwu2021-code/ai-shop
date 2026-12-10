-- 美业行业库收尾：租户号不可空、当前占用唯一键带租户、单元按资源时间的索引、桶计数注释
-- （TDD-美业预约收口行业库 §2.11，清单 P1-4 / #10 M2 M3 M6）。
-- 目标：.61 n_industry 的美业自有 7 张表；共用表 ind_* 不动（餐饮也写，另与餐饮对齐）。
-- **2026-12-10 已在 .61 执行（见 README）。** 排在 01-action-columns.sql 之后；与新包的先后无硬依赖（新包写入都带租户），建议同一次部署先执行。
-- 执行前先跑 README「执行前核对」；本文件只适用于 12-05 按旧结构建的库（核对结果见 README）。

-- 1) 存量空租户补成 MAIN（12-05 从交易库复制的配置行可能带 NULL；美业写入一直带 MAIN）

UPDATE `bty_appointment` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `bty_appointment_item` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `bty_appointment_revision` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `rsv_resource_bucket` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `rsv_booking` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `rsv_booking_unit` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;
UPDATE `rsv_schedule_rule` SET `tenant_no`='MAIN' WHERE `tenant_no` IS NULL;

-- 2) 租户号不可空，默认 MAIN（与 bty_* 其余表一致）
ALTER TABLE `bty_appointment`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文';
ALTER TABLE `bty_appointment_item`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文';
ALTER TABLE `bty_appointment_revision`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文';
ALTER TABLE `rsv_resource_bucket`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY `occupied_qty` int NOT NULL DEFAULT 0 COMMENT '实际正在使用的数量（美业不用、恒为 0：使用中按实际使用段计容量）',
  MODIFY `cleaning_qty` int NOT NULL DEFAULT 0 COMMENT '清洁整理中的数量（用后暂不可约；美业不建模清洁、恒为 0）';
ALTER TABLE `rsv_booking`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  DROP INDEX `uk_rsv_booking_entity_no_store_no_source_type_current_k`,
  ADD UNIQUE KEY `uk_rsv_booking_current` (`tenant_no`, `entity_no`, `store_no`, `source_type`, `current_key`);
ALTER TABLE `rsv_booking_unit`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  ADD KEY `idx_rsv_booking_unit_resource_start` (`tenant_no`, `entity_no`, `resource_no`, `start_at`);
ALTER TABLE `rsv_schedule_rule`
  MODIFY `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号';
