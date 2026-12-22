-- 回退 V4__field_standard.sql，改回 V3 之后的结构。由 scripts/ddl-standard.py --alter --reverse 生成，外加删掉 trade_paid_amount。
-- 写入过超过旧长度的编号或状态时会报错停下，不会截断。

SET NAMES utf8mb4;

ALTER TABLE `bty_appointment`
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约',
  MODIFY COLUMN `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源占用编号（本库 rsv_booking.hold_no）',
  MODIFY COLUMN `policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '受理时适用的预约规则版本',
  MODIFY COLUMN `currency` varchar(8) DEFAULT NULL COMMENT '订金币种',
  MODIFY COLUMN `deposit_status` varchar(10) DEFAULT NULL COMMENT '订金状态：NONE 无、UNPAID 待付、PAID 已付、APPLIED 已抵扣、REFUNDED 已退、FORFEITED 已没收',
  MODIFY COLUMN `check_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的到店单号',
  MODIFY COLUMN `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单（行业库）；预约侧的护栏看这一列';

ALTER TABLE `bty_appointment_item`
  MODIFY COLUMN `appointment_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行编号',
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约单号',
  MODIFY COLUMN `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目或预点菜品的 SKU 编号',
  MODIFY COLUMN `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目执行定义的版本号',
  MODIFY COLUMN `requested_personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的服务人员编号',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '状态：DRAFT 草稿、CONFIRMED 已确认、CONVERTED 已转成订单、CANCELLED 已取消',
  MODIFY COLUMN `sub_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的商家订单号';

ALTER TABLE `bty_appointment_revision`
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；新约未确认的草稿可为空',
  MODIFY COLUMN `preview_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '草稿/预览编号',
  MODIFY COLUMN `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本版对应的资源占用编号',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃',
  MODIFY COLUMN `policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用的预约规则版本',
  MODIFY COLUMN `change_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有';

ALTER TABLE `bty_arrival_challenge`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  MODIFY COLUMN `challenge_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'challenge_no',
  MODIFY COLUMN `code` varchar(43) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'code',
  MODIFY COLUMN `issued_at` datetime(3) NOT NULL COMMENT 'issued_at',
  MODIFY COLUMN `expires_at` datetime(3) NOT NULL COMMENT 'expires_at',
  MODIFY COLUMN `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  MODIFY COLUMN `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  MODIFY COLUMN `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  MODIFY COLUMN `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash';

ALTER TABLE `bty_guest_claim_receipt`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  MODIFY COLUMN `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'guest_no',
  MODIFY COLUMN `claim_revision` bigint NOT NULL COMMENT 'claim_revision',
  MODIFY COLUMN `user_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'user_no',
  MODIFY COLUMN `owner_receipt_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'owner_receipt_hash',
  MODIFY COLUMN `recorded_at` datetime(3) NOT NULL COMMENT 'recorded_at';

ALTER TABLE `bty_reception_operation`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  MODIFY COLUMN `operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'operation_no',
  MODIFY COLUMN `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  MODIFY COLUMN `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  MODIFY COLUMN `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  MODIFY COLUMN `endpoint` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'endpoint',
  MODIFY COLUMN `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'action',
  MODIFY COLUMN `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash',
  MODIFY COLUMN `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'request_hash',
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'appointment_no',
  MODIFY COLUMN `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'work_order_no',
  MODIFY COLUMN `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_kind',
  MODIFY COLUMN `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_ref',
  MODIFY COLUMN `appointment_operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'appointment_operation_no',
  MODIFY COLUMN `derived_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'derived_key_hash',
  MODIFY COLUMN `frozen_payload` json NOT NULL COMMENT 'frozen_payload',
  MODIFY COLUMN `result` json DEFAULT NULL COMMENT 'result',
  MODIFY COLUMN `next_retry_at` datetime(3) DEFAULT NULL COMMENT 'next_retry_at',
  MODIFY COLUMN `lease_until` datetime(3) DEFAULT NULL COMMENT 'lease_until',
  MODIFY COLUMN `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'failure_code';

ALTER TABLE `bty_service_step`
  MODIFY COLUMN `step_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '步骤编号',
  MODIFY COLUMN `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属服务任务编号（一个项目的执行）',
  MODIFY COLUMN `status` varchar(10) NOT NULL COMMENT '状态：PENDING 待开始、DOING 进行中、DONE 完成、SKIPPED 跳过';

ALTER TABLE `bty_service_submission`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提交号',
  MODIFY COLUMN `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '工单',
  MODIFY COLUMN `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'RECEIVED或TO_SOURCE或BOUND或RECOVERING或REJECTED或ACCEPTED',
  MODIFY COLUMN `store_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售门店订单号（STORE_SALE、APPOINTMENT_PREPAY 送审）',
  MODIFY COLUMN `trade_state` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交易进度：PLACING|UNKNOWN|REJECTED|AWAITING_PAYMENT|CANCELLING|PAID|CANCELLED|REFUNDED',
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约号（APPOINTMENT_PREPAY 送审，此时 work_order_no 可为空）',
  MODIFY COLUMN `quote_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单号；重放建单必须带原试算单',
  MODIFY COLUMN `pay_group_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售支付组号；有值表示按试算建的单，完工要记履约',
  DROP COLUMN `trade_paid_amount`;

ALTER TABLE `bty_service_task`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务号',
  MODIFY COLUMN `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单',
  MODIFY COLUMN `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规格',
  MODIFY COLUMN `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规则',
  MODIFY COLUMN `appointment_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行',
  MODIFY COLUMN `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：PENDING 待开工、IN_SERVICE 服务中、PAUSED 已暂停、DONE 已完工、VOIDED 已作废';

ALTER TABLE `bty_source_allocation_guard`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `guard_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '仲裁号',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED',
  MODIFY COLUMN `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL;

ALTER TABLE `bty_trade_binding`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `binding_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '绑定号',
  MODIFY COLUMN `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '拥有此分配的提交',
  MODIFY COLUMN `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  MODIFY COLUMN `guard_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源行数量仲裁',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED',
  MODIFY COLUMN `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL;

ALTER TABLE `bty_work_order`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
  MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单号',
  MODIFY COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源预约',
  MODIFY COLUMN `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：OPEN 已开单、IN_SERVICE 服务中、FINISHED 服务完成（范围已冻结）、CLOSED 已关单、VOIDED 已作废',
  MODIFY COLUMN `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_kind',
  MODIFY COLUMN `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_ref',
  MODIFY COLUMN `source_reception_operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'source_reception_operation_no',
  MODIFY COLUMN `appointment_arrangement_revision` bigint DEFAULT NULL COMMENT 'appointment_arrangement_revision',
  MODIFY COLUMN `frozen_scope` json DEFAULT NULL COMMENT 'frozen_scope';

ALTER TABLE `rsv_booking`
  MODIFY COLUMN `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约占用编号，业务唯一',
  MODIFY COLUMN `source_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号或到店单号',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期',
  MODIFY COLUMN `replaces_hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约时被替换的旧占用编号',
  MODIFY COLUMN `replaced_by_hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约后接替本占用的新占用编号';

ALTER TABLE `rsv_booking_segment`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  MODIFY COLUMN `segment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '分段编号，业务唯一',
  MODIFY COLUMN `occupation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（即 rsv_booking.hold_no）',
  MODIFY COLUMN `logical_demand_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对应的服务需求（来源单上某一服务行），换人前后不变',
  MODIFY COLUMN `previous_segment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '被本段接替的上一段编号；首段为空',
  MODIFY COLUMN `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '本段使用的资源编号',
  MODIFY COLUMN `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本段服务人员编号（资源为人员时）';

ALTER TABLE `rsv_booking_unit`
  MODIFY COLUMN `unit_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用单元编号，业务唯一',
  MODIFY COLUMN `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约占用编号（rsv_booking）',
  MODIFY COLUMN `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的资源编号（技师、房间、设备或桌台）；门店级产能占用为空',
  MODIFY COLUMN `bucket_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的时段容量编号',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放';

ALTER TABLE `rsv_personnel_skill`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  MODIFY COLUMN `skill_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务资格编号，业务唯一',
  MODIFY COLUMN `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '人员编号',
  MODIFY COLUMN `goods_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可服务的项目（商品）编号',
  MODIFY COLUMN `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定的规格（SKU）编号；为空表示该商品全部规格',
  MODIFY COLUMN `status` varchar(10) NOT NULL COMMENT '资格状态：PENDING 待核验 / VERIFIED 已核验 / REVOKED 已撤销';

ALTER TABLE `rsv_resource`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  MODIFY COLUMN `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号，业务唯一',
  MODIFY COLUMN `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'STAFF 类型对应的人员编号',
  MODIFY COLUMN `status` varchar(10) NOT NULL COMMENT '资源状态：ACTIVE 可约 / SUSPENDED 暂停',
  MODIFY COLUMN `open_occupation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当前未定结束时间的独占占用（指向 rsv_booking 的占用号），如桌台开台未结束';

ALTER TABLE `rsv_resource_bucket`
  MODIFY COLUMN `bucket_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '时段容量编号，业务唯一',
  MODIFY COLUMN `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源编号；门店级出餐产能时段为空',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '时段状态：OPEN 可约 / CLOSED 已关闭';

ALTER TABLE `rsv_schedule_rule`
  MODIFY COLUMN `rule_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '班表规则编号，业务唯一',
  MODIFY COLUMN `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用资源编号；为空表示门店级（整店营业日历）',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '规则状态：ACTIVE 生效 / INACTIVE 停用';
