-- 美业表按字段标准对齐（TDD-美业库表第一批 §2；标准见 docs/technical/design/数据库设计/02-命名与字段规范.md §3、§4）。
-- 由 scripts/ddl-standard.py --alter 生成，只多一列 trade_paid_amount：下一个包起两列都写，回填和删旧列在后面的迁移里。
-- 编号放宽到 64 位、状态放宽到 24 位、公共列统一、补注释；没有收窄，旧包照跑。
-- 不含三张要删的表：bty_service_execution_fence、bty_service_execution_stock_intent、bty_source_observation。

SET NAMES utf8mb4;

ALTER TABLE `bty_appointment`
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约',
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源占用编号（本库 rsv_booking.hold_no）',
  MODIFY COLUMN `policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '受理时适用的预约规则版本',
  MODIFY COLUMN `currency` char(3) DEFAULT NULL COMMENT '订金币种',
  MODIFY COLUMN `deposit_status` varchar(24) DEFAULT NULL COMMENT '订金状态：NONE 无、UNPAID 待付、PAID 已付、APPLIED 已抵扣、REFUNDED 已退、FORFEITED 已没收',
  MODIFY COLUMN `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的到店单号',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单（行业库）；预约侧的护栏看这一列';

ALTER TABLE `bty_appointment_item`
  MODIFY COLUMN `appointment_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行编号',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约单号',
  MODIFY COLUMN `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目或预点菜品的 SKU 编号',
  MODIFY COLUMN `definition_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目执行定义的版本号',
  MODIFY COLUMN `requested_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的服务人员编号',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '状态：DRAFT 草稿、CONFIRMED 已确认、CONVERTED 已转成订单、CANCELLED 已取消',
  MODIFY COLUMN `sub_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的商家订单号';

ALTER TABLE `bty_appointment_revision`
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；新约未确认的草稿可为空',
  MODIFY COLUMN `preview_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '草稿/预览编号',
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本版对应的资源占用编号',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃',
  MODIFY COLUMN `policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用的预约规则版本',
  MODIFY COLUMN `change_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有';

ALTER TABLE `bty_arrival_challenge`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `challenge_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '挑战码编号',
  MODIFY COLUMN `code` varchar(43) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '一次性到店码，随机生成',
  MODIFY COLUMN `issued_at` datetime(3) NOT NULL COMMENT '发出时间',
  MODIFY COLUMN `expires_at` datetime(3) NOT NULL COMMENT '到期时间',
  MODIFY COLUMN `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码店员编号',
  MODIFY COLUMN `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码人所在的登录端',
  MODIFY COLUMN `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码人账号类型',
  MODIFY COLUMN `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键摘要，同一店员同一键只发一次';

ALTER TABLE `bty_guest_claim_receipt`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '临客号',
  MODIFY COLUMN `claim_revision` bigint NOT NULL COMMENT '认领后的临客登记版本',
  MODIFY COLUMN `user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领到的用户号',
  MODIFY COLUMN `owner_receipt_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领结果的摘要，重放时比对',
  MODIFY COLUMN `recorded_at` datetime(3) NOT NULL COMMENT '记录时间';

ALTER TABLE `bty_reception_operation`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  MODIFY COLUMN `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '接待操作编号',
  MODIFY COLUMN `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人编号',
  MODIFY COLUMN `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人所在的登录端',
  MODIFY COLUMN `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人账号类型',
  MODIFY COLUMN `endpoint` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '受理的接口编号，如 BAPI-032',
  MODIFY COLUMN `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作：CHECK_IN 到店签到、RECEIVE_WALK_IN 直客接待、OPEN_WORK_ORDER 开工单、RECEPTION_EXCEPTION 接待异常处理、CLAIM_GUEST 临客认领',
  MODIFY COLUMN `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键摘要，同一操作人同一接口同一键只受理一次',
  MODIFY COLUMN `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求内容摘要，同键重放时比对',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；没有预约的为空',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '开出的工单号；还没开单为空',
  MODIFY COLUMN `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客身份类型：USER 会员、GUEST 临客',
  MODIFY COLUMN `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客身份引用：用户号或临客号',
  MODIFY COLUMN `appointment_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '推进预约时的预约操作编号',
  MODIFY COLUMN `derived_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '推进后续步骤用的派生请求键摘要',
  MODIFY COLUMN `frozen_payload` json NOT NULL COMMENT '受理时冻结的请求内容，恢复时按它继续',
  MODIFY COLUMN `result` json DEFAULT NULL COMMENT '成功后的结果，重放时原样返回',
  MODIFY COLUMN `next_retry_at` datetime(3) DEFAULT NULL COMMENT '下次重试时间',
  MODIFY COLUMN `lease_until` datetime(3) DEFAULT NULL COMMENT '恢复任务的租约到期时间',
  MODIFY COLUMN `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '失败原因码';

ALTER TABLE `bty_service_step`
  MODIFY COLUMN `step_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '步骤编号',
  MODIFY COLUMN `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属服务任务编号（一个项目的执行）',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '状态：PENDING 待开始、DOING 进行中、DONE 完成、SKIPPED 跳过';

ALTER TABLE `bty_service_submission`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `submission_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提交号',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '工单',
  MODIFY COLUMN `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'RECEIVED或TO_SOURCE或BOUND或RECOVERING或REJECTED或ACCEPTED',
  MODIFY COLUMN `store_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售门店订单号（STORE_SALE、APPOINTMENT_PREPAY 送审）',
  MODIFY COLUMN `trade_state` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交易进度：PLACING|UNKNOWN|REJECTED|AWAITING_PAYMENT|CANCELLING|PAID|CANCELLED|REFUNDED',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约号（APPOINTMENT_PREPAY 送审，此时 work_order_no 可为空）',
  MODIFY COLUMN `quote_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单号；重放建单必须带原试算单',
  MODIFY COLUMN `pay_group_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售支付组号；有值表示按试算建的单，完工要记履约',
  ADD COLUMN `trade_paid_amount` bigint DEFAULT NULL COMMENT '零售已收（观察值，不是资金事实）；取代 trade_paid_minor' AFTER `trade_paid_minor`;

ALTER TABLE `bty_service_task`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务号',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单',
  MODIFY COLUMN `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规格',
  MODIFY COLUMN `definition_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规则',
  MODIFY COLUMN `appointment_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行',
  MODIFY COLUMN `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：PENDING 待开工、IN_SERVICE 服务中、PAUSED 已暂停、DONE 已完工、VOIDED 已作废';

ALTER TABLE `bty_source_allocation_guard`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `guard_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '仲裁号',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED' COMMENT '准入方式：STORE_SALE 零售门店订单；LEGACY_FUNDED、MANUAL_OFFLINE 只在旧行上',
  MODIFY COLUMN `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL;

ALTER TABLE `bty_trade_binding`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `binding_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '绑定号',
  MODIFY COLUMN `submission_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '拥有此分配的提交',
  MODIFY COLUMN `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  MODIFY COLUMN `guard_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源行数量仲裁',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED' COMMENT '准入方式：STORE_SALE 零售门店订单；LEGACY_FUNDED、MANUAL_OFFLINE 只在旧行上',
  MODIFY COLUMN `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL;

ALTER TABLE `bty_work_order`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci,
  MODIFY COLUMN `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  MODIFY COLUMN `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  MODIFY COLUMN `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单号',
  MODIFY COLUMN `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源预约',
  MODIFY COLUMN `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：OPEN 已开单、IN_SERVICE 服务中、FINISHED 服务完成（范围已冻结）、CLOSED 已关单、VOIDED 已作废',
  MODIFY COLUMN `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '开单时的顾客身份类型：USER 会员、GUEST 临客',
  MODIFY COLUMN `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '开单时的顾客身份引用：用户号或临客号',
  MODIFY COLUMN `source_reception_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '开出本工单的接待操作编号',
  MODIFY COLUMN `appointment_arrangement_revision` bigint DEFAULT NULL COMMENT '开单时的预约安排版本；没有预约的为空',
  MODIFY COLUMN `frozen_scope` json DEFAULT NULL COMMENT '开单时冻结的服务范围';

ALTER TABLE `rsv_booking`
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约占用编号，业务唯一',
  MODIFY COLUMN `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号或到店单号',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期',
  MODIFY COLUMN `replaces_hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约时被替换的旧占用编号',
  MODIFY COLUMN `replaced_by_hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约后接替本占用的新占用编号';

ALTER TABLE `rsv_booking_segment`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `segment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '分段编号，业务唯一',
  MODIFY COLUMN `occupation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（即 rsv_booking.hold_no）',
  MODIFY COLUMN `logical_demand_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对应的服务需求（来源单上某一服务行），换人前后不变',
  MODIFY COLUMN `previous_segment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '被本段接替的上一段编号；首段为空',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '本段使用的资源编号',
  MODIFY COLUMN `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本段服务人员编号（资源为人员时）';

ALTER TABLE `rsv_booking_unit`
  MODIFY COLUMN `unit_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用单元编号，业务唯一',
  MODIFY COLUMN `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约占用编号（rsv_booking）',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的资源编号（技师、房间、设备或桌台）；门店级产能占用为空',
  MODIFY COLUMN `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的时段容量编号',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放';

ALTER TABLE `rsv_personnel_skill`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `skill_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务资格编号，业务唯一',
  MODIFY COLUMN `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '人员编号',
  MODIFY COLUMN `goods_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可服务的项目（商品）编号',
  MODIFY COLUMN `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定的规格（SKU）编号；为空表示该商品全部规格',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '资格状态：PENDING 待核验 / VERIFIED 已核验 / REVOKED 已撤销';

ALTER TABLE `rsv_resource`
  MODIFY COLUMN `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号，业务唯一',
  MODIFY COLUMN `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'STAFF 类型对应的人员编号',
  MODIFY COLUMN `status` varchar(24) NOT NULL COMMENT '资源状态：ACTIVE 可约 / SUSPENDED 暂停',
  MODIFY COLUMN `open_occupation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当前未定结束时间的独占占用（指向 rsv_booking 的占用号），如桌台开台未结束';

ALTER TABLE `rsv_resource_bucket`
  MODIFY COLUMN `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '时段容量编号，业务唯一',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源编号；门店级出餐产能时段为空',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '时段状态：OPEN 可约 / CLOSED 已关闭';

ALTER TABLE `rsv_schedule_rule`
  MODIFY COLUMN `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '班表规则编号，业务唯一',
  MODIFY COLUMN `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用资源编号；为空表示门店级（整店营业日历）',
  MODIFY COLUMN `status` varchar(24) DEFAULT NULL COMMENT '规则状态：ACTIVE 生效 / INACTIVE 停用';
