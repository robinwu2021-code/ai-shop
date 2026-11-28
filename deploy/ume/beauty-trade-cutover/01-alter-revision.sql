-- .61 n_trade_v2 预约修订补列（TDD-美业域迁移新库 §2.6 第 4–6 项，4-11）。由 gen.py 生成，不要手改。
-- run.sh 只在变更号列还没有时执行；现有数据保留（新列都可空，在途闸门是生成列）。
ALTER TABLE `ord_appointment_revision`
  ADD COLUMN `change_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有' AFTER `deleted`,
  ADD COLUMN `based_on_revision` bigint DEFAULT NULL COMMENT '草稿基于的预约单版本（ord_appointment.version，新约为 0）；转在途与许可时核对预约单仍是这一版' AFTER `change_no`,
  ADD COLUMN `actor_kind` varchar(32) DEFAULT NULL COMMENT '发起人类型（同一发起方下的细分，如店主、员工、顾客本人）' AFTER `based_on_revision`,
  ADD COLUMN `action` varchar(24) DEFAULT NULL COMMENT '这次变更做什么：CREATE 新约、CHANGE 改约、RECEPTION_CHANGE 到店后改、CANCEL 取消、NO_SHOW 爽约' AFTER `actor_kind`,
  ADD COLUMN `frozen_plan` longtext COMMENT '冻结的资源计划（原样作资源命令载荷）；取消、爽约的修订沿用当前那一版的计划' AFTER `action`,
  ADD COLUMN `plan_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源计划摘要，核对回执用' AFTER `frozen_plan`,
  ADD COLUMN `reject_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源拒绝或释放的原因码' AFTER `plan_hash`,
  ADD COLUMN `next_retry_at` datetime(3) DEFAULT NULL COMMENT '在途或待释放时下次重试时刻；后台按它扫描，用行锁抢占' AFTER `reject_code`,
  ADD COLUMN `applying_key` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`status` in (_utf8mb4'APPLYING',_utf8mb4'RELEASING')) then `appointment_no` end)) STORED COMMENT '同一预约只有一个变更在途的闸门：在途或待释放时等于预约单号，否则为空' AFTER `next_retry_at`,
  ADD UNIQUE KEY `uk_ord_appointment_revision_tenant_no_entity_no_preview_no` (`tenant_no`,`entity_no`,`preview_no`),
  ADD UNIQUE KEY `uk_ord_appointment_revision_tenant_no_entity_no_change_no` (`tenant_no`,`entity_no`,`change_no`),
  ADD UNIQUE KEY `uk_ord_appointment_revision_tenant_no_entity_no_applying_key` (`tenant_no`,`entity_no`,`applying_key`),
  ADD KEY `idx_ord_appointment_revision_tenant_no_status_next_retry_a` (`tenant_no`,`status`,`next_retry_at`);
