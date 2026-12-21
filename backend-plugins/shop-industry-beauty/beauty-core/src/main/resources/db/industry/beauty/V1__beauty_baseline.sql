-- 美业 Flyway 基线（TDD-美业结账改走零售门店订单 R11；建库只认模块 Flyway，2026-12-10）。
-- 历史表 bty_flyway_history，位置 db/industry/beauty，在行业句柄（n_industry）上执行；由 BeautySchemaCheck 驱动。
-- 内容 = 美业自有的行业表（bty_*、资源预约引擎 rsv_*）按设计 DDL 06-n_industry.sql 原样，加上设计 DDL 不收的五个触发器
-- （原测试夹具 V2__beauty_supplement.sql、.61 的 beauty-industry-cutover/03-triggers.sql 同源）。
-- 行业共用表 ind_store_policy、ind_config_revision、ind_assignment 由餐饮与美业共用，不归美业序列，不在这里建。
-- 已有库（.61 等，表已按设计 DDL 建好）以 baseline 1 接管，只执行之后的版本。本文件发布后不可再改。

CREATE TABLE `bty_service_step` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `step_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '步骤编号',
  `task_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '所属服务任务编号（一个项目的执行）',
  `step_code` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '服务模板里的稳定步骤码（洗、剪、染、吹）',
  `sequence_no` int NOT NULL COMMENT '步骤顺序',
  `status` varchar(10) NOT NULL COMMENT '状态：PENDING 待开始、DOING 进行中、DONE 完成、SKIPPED 跳过',
  `started_at` datetime(3) DEFAULT NULL COMMENT '开始时间',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '结束时间',
  `result_snapshot` json NULL COMMENT '非敏感的执行结果（如色号、时长）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_step_1` (`tenant_no`, `entity_no`, `step_no`),
  UNIQUE KEY `uk_bty_service_step_2` (`tenant_no`, `entity_no`, `task_no`, `step_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务步骤：一个项目的分步进度（洗、剪、染、吹）';

CREATE TABLE `bty_reception_operation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'operation_no',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  `endpoint` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'endpoint',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'action',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'request_hash',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'appointment_no',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'work_order_no',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_kind',
  `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'identity_ref',
  `phase` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '阶段：RECEIVED 已受理、TO_BOOK 待占资源、TO_ARRIVE 待标到店、TO_OPEN 待开单、SUCCEEDED 成功、REJECTED 拒绝',
  `appointment_operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'appointment_operation_no',
  `derived_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'derived_key_hash',
  `frozen_payload` json NOT NULL COMMENT 'frozen_payload',
  `result` json DEFAULT NULL COMMENT 'result',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT 'next_retry_at',
  `lease_until` datetime(3) DEFAULT NULL COMMENT 'lease_until',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'failure_code',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_reception_operation_1` (`tenant_no`,`entity_no`,`operation_no`),
  UNIQUE KEY `uk_bty_reception_operation_2` (`tenant_no`,`entity_no`,`store_no`,`actor_realm`,`actor_kind`,`actor_no`,`endpoint`,`key_hash`),
  KEY `idx_bty_reception_operation_1` (`tenant_no`,`phase`,`next_retry_at`,`lease_until`,`id`),
  KEY `idx_bty_reception_operation_2` (`tenant_no`,`entity_no`,`store_no`,`appointment_no`),
  KEY `idx_bty_reception_operation_3` (`tenant_no`,`entity_no`,`store_no`,`work_order_no`),
  CONSTRAINT `ck_bty_reception_operation_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_reception_operation_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_reception_operation_3` CHECK ((`phase` in (_utf8mb4'RECEIVED',_utf8mb4'TO_BOOK',_utf8mb4'TO_ARRIVE',_utf8mb4'TO_OPEN',_utf8mb4'SUCCEEDED',_utf8mb4'REJECTED'))),
  CONSTRAINT `ck_bty_reception_operation_4` CHECK ((((`identity_kind` is null) and (`identity_ref` is null)) or ((`identity_kind` in (_utf8mb4'USER',_utf8mb4'GUEST')) and (`identity_ref` is not null) and (char_length(`identity_ref`) > 0)))),
  CONSTRAINT `ck_bty_reception_operation_5` CHECK ((((`identity_kind` is null) and (`identity_ref` is null)) or ((`identity_kind` is not null) and (`identity_kind` in (_latin1'USER',_latin1'GUEST')) and (`identity_ref` is not null) and (char_length(`identity_ref`) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='接待操作：到店签到、直客开单的一次受理（防重、阶段推进、恢复租约）';

CREATE TABLE `bty_work_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源预约',
  `customer_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可信客户',
  `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：OPEN 已开单、IN_SERVICE 服务中、FINISHED 服务完成（范围已冻结）、CLOSED 已关单',
  `scope_revision` bigint NOT NULL COMMENT '服务范围版本',
  `scope_frozen` tinyint NOT NULL COMMENT '关闭检查冻结',
  `started_at` datetime(3) DEFAULT NULL COMMENT '实际开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '范围完工',
  `closed_at` datetime(3) DEFAULT NULL COMMENT '关闭',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT 'identity_kind',
  `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT 'identity_ref',
  `source_reception_operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT 'source_reception_operation_no',
  `appointment_arrangement_revision` bigint DEFAULT NULL COMMENT 'appointment_arrangement_revision',
  `frozen_scope` json NULL COMMENT 'frozen_scope',
  `action_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的幂等键摘要：同键重放按它核对，不另建防重表',
  `action_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的参数摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_1` (`tenant_no`,`entity_no`,`work_order_no`),
  UNIQUE KEY `uk_bty_work_order_2` (`tenant_no`,`entity_no`,`appointment_no`),
  KEY `idx_bty_work_order_1` (`tenant_no`,`entity_no`,`store_no`,`status`,`created_at`),
  CONSTRAINT `ck_bty_work_order_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_work_order_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_work_order_3` CHECK ((`scope_revision` >= 0)),
  CONSTRAINT `ck_bty_work_order_4` CHECK (((`finished_at` is null) or ((`started_at` is not null) and (`finished_at` >= `started_at`)))),
  CONSTRAINT `ck_bty_work_order_5` CHECK ((`scope_frozen` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务工单（一对一并入原工单上下文 bty_work_order_context）';

CREATE TABLE `bty_service_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务号',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单',
  `scope_revision` bigint NOT NULL COMMENT '创建范围版本',
  `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规格',
  `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规则',
  `appointment_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行',
  `qty` decimal(18,6) NOT NULL COMMENT '承诺数量',
  `done_qty` decimal(18,6) NOT NULL COMMENT '已做',
  `voided_qty` decimal(18,6) NOT NULL COMMENT '合法未做撤销',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '单位',
  `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：PENDING 待开工、IN_SERVICE 服务中、PAUSED 已暂停、DONE 已完工、VOIDED 已作废',
  `binding_revision` bigint NOT NULL COMMENT '当前来源绑定版本指针',
  `started_at` datetime(3) DEFAULT NULL COMMENT '开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '完工',
  `execution_snapshot` json NOT NULL COMMENT '冻结执行内容',
  `action_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次执行动作（开工、暂停、完成步骤、完工）的幂等键摘要：同键重放按它核对，不另建防重表',
  `action_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次执行动作（开工、暂停、完成步骤、完工）的参数摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_task_1` (`tenant_no`,`entity_no`,`task_no`),
  KEY `idx_bty_service_task_1` (`tenant_no`,`entity_no`,`work_order_no`,`status`),
  KEY `idx_bty_service_task_2` (`tenant_no`,`entity_no`,`status`,`updated_at`),
  CONSTRAINT `ck_bty_service_task_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_task_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_task_3` CHECK ((`qty` > 0)),
  CONSTRAINT `ck_bty_service_task_4` CHECK ((`done_qty` >= 0)),
  CONSTRAINT `ck_bty_service_task_5` CHECK ((`voided_qty` >= 0)),
  CONSTRAINT `ck_bty_service_task_6` CHECK ((`scope_revision` >= 0)),
  CONSTRAINT `ck_bty_service_task_7` CHECK ((`binding_revision` >= 0)),
  CONSTRAINT `ck_bty_service_task_8` CHECK (((`done_qty` + `voided_qty`) <= `qty`)),
  CONSTRAINT `ck_bty_service_task_9` CHECK (((`finished_at` is null) or ((`started_at` is not null) and (`finished_at` >= `started_at`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务任务：工单里可独立执行的一项服务';

CREATE TABLE `bty_service_submission` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提交号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '工单',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'OPEN或ADD或BIND等',
  `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '幂等键摘要',
  `payload_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '参数摘要',
  `status` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'RECEIVED或TO_SOURCE或BOUND或RECOVERING或REJECTED或ACCEPTED',
  `frozen_command` json NOT NULL COMMENT '受控冻结命令',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT '恢复时刻',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '安全错误码',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_submission_1` (`tenant_no`,`entity_no`,`submission_no`),
  UNIQUE KEY `uk_bty_service_submission_2` (`tenant_no`,`entity_no`,`store_no`,`action`,`request_key_hash`),
  KEY `idx_bty_service_submission_1` (`tenant_no`,`entity_no`,`status`,`next_retry_at`),
  CONSTRAINT `ck_bty_service_submission_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_submission_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务提交：工单结账提交与跨域恢复意图';

CREATE TABLE `bty_trade_binding` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `binding_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '绑定号',
  `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '拥有此分配的提交',
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  `binding_revision` bigint NOT NULL COMMENT '绑定版本',
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'STORE_ORDER或SERVICE_USE',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '类型化源业务号',
  `source_line_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '稳定源行引用',
  `source_revision` bigint DEFAULT NULL,
  `qty` decimal(18,6) NOT NULL COMMENT '分配数量',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '单位',
  `source_snapshot_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `guard_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源行数量仲裁',
  `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED',
  `customer_kind` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `identity_revision` bigint DEFAULT NULL,
  `buyer_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_source_revision` bigint DEFAULT NULL,
  `manual_source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_trade_binding_1` (`tenant_no`,`entity_no`,`binding_no`),
  UNIQUE KEY `uk_bty_trade_binding_2` (`tenant_no`,`entity_no`,`task_no`,`binding_revision`,`source_kind`,`source_no`,`source_line_ref`),
  KEY `idx_bty_trade_binding_1` (`tenant_no`,`entity_no`,`source_kind`,`source_no`,`source_line_ref`),
  CONSTRAINT `ck_bty_trade_binding_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_trade_binding_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_trade_binding_3` CHECK ((`qty` > 0)),
  CONSTRAINT `ck_bty_trade_binding_4` CHECK ((`binding_revision` >= 0)),
  CONSTRAINT `ck_bty_trade_binding_5` CHECK ((`source_revision` >= 0)),
  CONSTRAINT `ck_bty_trade_binding_manual_domain` CHECK ((((`admission_kind` = _latin1'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_snapshot_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _latin1'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _latin1'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _latin1'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_snapshot_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='交易绑定：服务任务与交易来源行的数量分配';

CREATE TABLE `bty_source_observation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'Physical key; never public',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT 'Existing tenant',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'Authorized entity',
  `created_at` datetime(3) NOT NULL COMMENT 'Creation time',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Actual actor',
  `updated_at` datetime(3) NOT NULL COMMENT 'Observation update time',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Actual observing actor',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'Local compare-and-set version',
  `deleted` int NOT NULL DEFAULT '0' COMMENT 'Permanent identity; deletion forbidden',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'Canonical owner store',
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'STORE_ORDER only',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'Canonical sub-order number',
  `checkout_caller` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'BEAUTY only',
  `checkout_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'Unique owner revision domain',
  `order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'Canonical ordinary payment root',
  `buyer_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `observation_epoch` bigint NOT NULL DEFAULT '0' COMMENT 'Local monotonic source-call fence',
  `state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'UNKNOWN or READY or BLOCKED',
  `source_revision` bigint DEFAULT NULL COMMENT 'Highest observed owner revision',
  `source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Hash paired with highest owner revision',
  `verified_revision` bigint DEFAULT NULL COMMENT 'Last complete verified owner revision',
  `verified_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Hash paired with verified lines',
  `verified_lines` json DEFAULT NULL COMMENT 'Last verified identity and quantity lines; no money',
  `verified_at` datetime(3) DEFAULT NULL COMMENT 'Last complete owner observation time',
  `observed_at` datetime(3) DEFAULT NULL COMMENT 'Current epoch completion time; null while reading',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'Safe current blocking reason',
  `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED',
  `customer_kind` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `identity_revision` bigint DEFAULT NULL,
  `manual_epoch` bigint DEFAULT NULL,
  `manual_state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_observed_at` datetime(3) DEFAULT NULL,
  `manual_failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_revision` bigint DEFAULT NULL,
  `manual_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_verified_revision` bigint DEFAULT NULL,
  `manual_verified_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_verified_lines` json DEFAULT NULL,
  `manual_verified_at` datetime(3) DEFAULT NULL,
  `manual_admission_revision` bigint DEFAULT NULL,
  `manual_admission_state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_source_observation_1` (`tenant_no`,`entity_no`,`source_kind`,`source_no`),
  UNIQUE KEY `uk_bty_source_observation_2` (`tenant_no`,`entity_no`,`checkout_caller`,`checkout_operation_no`),
  KEY `idx_bty_source_observation_1` (`tenant_no`,`entity_no`,`store_no`,`state`),
  CONSTRAINT `ck_bty_manual_observation_domain` CHECK ((((`admission_kind` = _latin1'LEGACY_FUNDED') and (`buyer_no` is not null) and (`customer_kind` is null) and (`guest_no` is null) and (`identity_revision` is null) and (`manual_epoch` is null) and (`manual_state` is null) and (`manual_observed_at` is null) and (`manual_failure_code` is null) and (`manual_revision` is null) and (`manual_hash` is null) and (`manual_verified_revision` is null) and (`manual_verified_hash` is null) and (`manual_verified_lines` is null) and (`manual_verified_at` is null) and (`manual_admission_revision` is null) and (`manual_admission_state` is null)) or ((`admission_kind` = _latin1'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _latin1'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _latin1'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`manual_epoch` is not null) and (`manual_epoch` > 0) and (`manual_state` is not null) and (`manual_state` in (_latin1'UNKNOWN',_latin1'READY',_latin1'BLOCKED')) and (`state` = _latin1'UNKNOWN') and (`source_revision` is null) and (`source_hash` is null) and (`verified_revision` is null) and (`verified_hash` is null) and (`verified_lines` is null) and (`verified_at` is null)))),
  CONSTRAINT `ck_bty_manual_observation_pair` CHECK ((((`manual_revision` is null) and (`manual_hash` is null)) or ((`manual_revision` is not null) and (`manual_revision` > 0) and (`manual_hash` is not null) and (char_length(`manual_hash`) = 64)))),
  CONSTRAINT `ck_bty_manual_ready` CHECK (((`admission_kind` = _latin1'LEGACY_FUNDED') or ((`manual_state` = _latin1'READY') and (`manual_revision` is not null) and (`manual_verified_revision` is not null) and (`manual_revision` = `manual_verified_revision`) and (`manual_hash` = `manual_verified_hash`) and (`manual_observed_at` is not null) and (`manual_failure_code` is null) and (`manual_admission_revision` is not null) and (`manual_admission_revision` > 0) and (`manual_admission_state` is not null) and (`manual_admission_state` = _latin1'ADMITTED')) or ((`manual_state` in (_latin1'UNKNOWN',_latin1'BLOCKED')) and (`manual_failure_code` is not null) and (char_length(`manual_failure_code`) > 0)))),
  CONSTRAINT `ck_bty_manual_verified_pair` CHECK ((((`manual_verified_revision` is null) and (`manual_verified_hash` is null) and (`manual_verified_lines` is null) and (`manual_verified_at` is null)) or ((`manual_verified_revision` is not null) and (`manual_verified_revision` > 0) and (`manual_verified_hash` is not null) and (char_length(`manual_verified_hash`) = 64) and (`manual_verified_lines` is not null) and (json_type(`manual_verified_lines`) = _latin1'ARRAY') and (json_length(`manual_verified_lines`) > 0) and (json_length(`manual_verified_lines`) <= 20) and (`manual_verified_at` is not null) and (`manual_revision` is not null) and (`manual_verified_revision` <= `manual_revision`) and ((`manual_verified_revision` <> `manual_revision`) or (`manual_verified_hash` = `manual_hash`))))),
  CONSTRAINT `ck_bty_source_observation_1` CHECK (((`version` >= 0) and (`observation_epoch` >= 0))),
  CONSTRAINT `ck_bty_source_observation_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_source_observation_3` CHECK (((`tenant_no` = _utf8mb4'MAIN') and (`source_kind` = _utf8mb4'STORE_ORDER') and (`checkout_caller` = _utf8mb4'BEAUTY'))),
  CONSTRAINT `ck_bty_source_observation_4` CHECK ((`state` in (_utf8mb4'UNKNOWN',_utf8mb4'READY',_utf8mb4'BLOCKED'))),
  CONSTRAINT `ck_bty_source_observation_5` CHECK ((((`source_revision` is null) and (`source_hash` is null)) or ((`source_revision` is not null) and (`source_hash` is not null) and (`source_revision` > 0) and (char_length(`source_hash`) = 64)))),
  CONSTRAINT `ck_bty_source_observation_6` CHECK ((((`verified_revision` is null) and (`verified_hash` is null) and (`verified_lines` is null) and (`verified_at` is null)) or ((`verified_revision` is not null) and (`verified_hash` is not null) and (`verified_lines` is not null) and (`verified_at` is not null) and (`verified_revision` > 0) and (char_length(`verified_hash`) = 64) and (json_type(`verified_lines`) = _utf8mb4'ARRAY') and (json_length(`verified_lines`) > 0) and (json_length(`verified_lines`) <= 20)))),
  CONSTRAINT `ck_bty_source_observation_7` CHECK (((`verified_revision` is null) or ((`source_revision` is not null) and (`verified_revision` <= `source_revision`) and ((`verified_revision` <> `source_revision`) or (`verified_hash` = `source_hash`))))),
  CONSTRAINT `ck_bty_source_observation_8` CHECK ((((`state` = _utf8mb4'READY') and (`observation_epoch` > 0) and (`source_revision` is not null) and (`verified_revision` is not null) and (`source_revision` = `verified_revision`) and (`source_hash` = `verified_hash`) and (`observed_at` is not null) and (`failure_code` is null)) or ((`state` in (_utf8mb4'UNKNOWN',_utf8mb4'BLOCKED')) and (`failure_code` is not null) and (char_length(`failure_code`) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='来源观察：对交易来源（门店子订单）的观察与核验快照';

CREATE TABLE `bty_source_allocation_guard` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `guard_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '仲裁号',
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源类型',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源业务号',
  `source_line_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '稳定来源行',
  `source_revision` bigint DEFAULT NULL,
  `source_qty` decimal(18,6) NOT NULL COMMENT '可信来源数量快照',
  `allocated_qty` decimal(18,6) NOT NULL COMMENT '当前有效分配数量',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '数量单位',
  `source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'LEGACY_FUNDED',
  `customer_kind` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `identity_revision` bigint DEFAULT NULL,
  `buyer_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_source_revision` bigint DEFAULT NULL,
  `manual_source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_source_allocation_guard_1` (`tenant_no`,`entity_no`,`guard_no`),
  UNIQUE KEY `uk_bty_source_allocation_guard_2` (`tenant_no`,`entity_no`,`source_kind`,`source_no`,`source_line_ref`),
  CONSTRAINT `ck_bty_source_allocation_guard_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_source_allocation_guard_3` CHECK ((`source_qty` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_4` CHECK ((`allocated_qty` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_5` CHECK ((`source_revision` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_6` CHECK ((`allocated_qty` <= `source_qty`)),
  CONSTRAINT `ck_bty_source_allocation_guard_manual_domain` CHECK ((((`admission_kind` = _latin1'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _latin1'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _latin1'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _latin1'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='来源分配仲裁：同一来源行的服务分配防超分';

CREATE TABLE `bty_guest_claim_receipt` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `guest_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'guest_no',
  `claim_revision` bigint NOT NULL COMMENT 'claim_revision',
  `user_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'user_no',
  `owner_receipt_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'owner_receipt_hash',
  `recorded_at` datetime(3) NOT NULL COMMENT 'recorded_at',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_guest_claim_receipt_1` (`tenant_no`,`entity_no`,`store_no`,`guest_no`),
  KEY `idx_bty_guest_claim_receipt_1` (`tenant_no`,`entity_no`,`store_no`,`user_no`,`guest_no`),
  CONSTRAINT `ck_bty_guest_claim_receipt_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_guest_claim_receipt_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_guest_claim_receipt_3` CHECK ((`claim_revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='临客认领回执：临客认领到真实账号后的本地记录';

CREATE TABLE `bty_arrival_challenge` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `challenge_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'challenge_no',
  `code` varchar(43) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'code',
  `issued_at` datetime(3) NOT NULL COMMENT 'issued_at',
  `expires_at` datetime(3) NOT NULL COMMENT 'expires_at',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_arrival_challenge_1` (`tenant_no`,`entity_no`,`challenge_no`),
  UNIQUE KEY `uk_bty_arrival_challenge_2` (`tenant_no`,`code`),
  UNIQUE KEY `uk_bty_arrival_challenge_3` (`tenant_no`,`entity_no`,`store_no`,`actor_realm`,`actor_kind`,`actor_no`,`key_hash`),
  KEY `idx_bty_arrival_challenge_1` (`tenant_no`,`entity_no`,`store_no`,`expires_at`),
  CONSTRAINT `ck_bty_arrival_challenge_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_arrival_challenge_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_arrival_challenge_3` CHECK ((`expires_at` > `issued_at`)),
  CONSTRAINT `ck_bty_arrival_challenge_4` CHECK ((char_length(`code`) = 43))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='到店挑战码：店员发出、有时效的一次性到店凭证';

CREATE TABLE `bty_service_execution_fence` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN',
  `created_at` datetime(3) NOT NULL,
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL,
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `deleted` int NOT NULL DEFAULT '0',
  `fence_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `binding_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `execution_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `resource_command_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_line_no` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `binding_revision` bigint NOT NULL,
  `manual_source_revision` bigint NOT NULL,
  `manual_source_epoch` bigint NOT NULL,
  `initial_task_revision` bigint NOT NULL,
  `scope_revision` bigint NOT NULL,
  `unit_ordinal` int NOT NULL,
  `ordered_units` int NOT NULL,
  `attempt_no` int NOT NULL,
  `quantity` int NOT NULL,
  `uom` varchar(8) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'COUNT',
  `manual_source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_intent_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `binding_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `payload_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `execution_snapshot_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `plan_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `resource_command_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `intent_state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_fence_revision` bigint NOT NULL DEFAULT '1',
  `observation_epoch` bigint NOT NULL DEFAULT '0',
  `next_retry_at` datetime(3) DEFAULT NULL,
  `observed_grant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `observed_grant_revision` bigint DEFAULT NULL,
  `observed_grant_state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_intent_revision` bigint DEFAULT NULL,
  `suspension_manual_epoch` bigint DEFAULT NULL,
  `suspension_observation_version` bigint DEFAULT NULL,
  `suspension_observed_revision` bigint DEFAULT NULL,
  `suspension_observed_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_reason` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_proof_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `binding_json` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bsef_task` (`tenant_no`,`entity_no`,`task_no`),
  UNIQUE KEY `uk_bsef_unit` (`tenant_no`,`source_line_no`,`unit_ordinal`),
  UNIQUE KEY `uk_bsef_execution` (`tenant_no`,`execution_no`),
  UNIQUE KEY `uk_bsef_fence` (`tenant_no`,`fence_no`),
  KEY `idx_bsef_source` (`tenant_no`,`entity_no`,`store_no`,`source_operation_no`,`source_no`,`execution_no`),
  KEY `idx_bsef_recovery` (`tenant_no`,`intent_state`,`next_retry_at`,`id`),
  CONSTRAINT `ck_bsef_base` CHECK (((`tenant_no` = _utf8mb4'MAIN') and (`deleted` = 0) and (`version` >= 0) and (`observation_epoch` >= 0) and (`source_kind` = _utf8mb4'STORE_ORDER'))),
  CONSTRAINT `ck_bsef_binding` CHECK ((json_valid(`binding_json`) and (0 <> coalesce(((json_type(`binding_json`) = _utf8mb4'OBJECT') and (json_type(json_extract(`binding_json`,_utf8mb4'$.schema')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.schema')) = _utf8mb4'MANUAL_EXECUTION_V1') and (json_type(json_extract(`binding_json`,_utf8mb4'$.binding')) = _utf8mb4'OBJECT')),0)))),
  CONSTRAINT `ck_bsef_grant` CHECK ((((`observed_grant_no` is null) and (`observed_grant_revision` is null) and (`observed_grant_state` is null)) or ((`observed_grant_no` is not null) and (`observed_grant_revision` > 0) and (`observed_grant_state` in (_utf8mb4'PREPARED',_utf8mb4'TO_SUSPEND',_utf8mb4'STARTED',_utf8mb4'START_SUSP',_utf8mb4'RELEASING',_utf8mb4'RELEASED',_utf8mb4'FULFILLED'))))),
  CONSTRAINT `ck_bsef_hashes` CHECK ((regexp_like(`manual_source_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`source_intent_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`binding_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`payload_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`execution_snapshot_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`plan_hash`,_utf8mb4'^[0-9a-f]{64}$') and regexp_like(`resource_command_hash`,_utf8mb4'^[0-9a-f]{64}$'))),
  CONSTRAINT `ck_bsef_json_attempt_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.attemptNo')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.attemptNo')) = `attempt_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_binding_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.bindingNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.bindingNo')) = `binding_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_binding_revision` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.bindingRevision')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.bindingRevision')) = `binding_revision`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_constants` CHECK ((coalesce(((json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.caller')) = _utf8mb4'BEAUTY') and (json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceFenceRevision')) = _utf8mb4'INTEGER') and (json_extract(`binding_json`,_utf8mb4'$.binding.sourceFenceRevision') = 1)),0) = 1)),
  CONSTRAINT `ck_bsef_json_definition_version_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.definitionVersionNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.definitionVersionNo')) = `definition_version_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_entity_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.scope.entityNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.scope.entityNo')) = `entity_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_execution_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.executionNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.executionNo')) = `execution_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_execution_snapshot_hash` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.executionSnapshotHash')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.executionSnapshotHash')) = `execution_snapshot_hash`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_fence_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceFenceNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceFenceNo')) = `fence_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_initial_task_revision` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.taskRevision')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.taskRevision')) = `initial_task_revision`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_manual_source_epoch` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceEpoch')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceEpoch')) = `manual_source_epoch`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_manual_source_hash` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceHash')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceHash')) = `manual_source_hash`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_manual_source_revision` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceRevision')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceRevision')) = `manual_source_revision`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_order_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.orderNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.orderNo')) = `order_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_payload_hash` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.payloadHash')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.payloadHash')) = `payload_hash`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_plan_hash` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.planHash')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.planHash')) = `plan_hash`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_scope_revision` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.scopeRevision')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.scopeRevision')) = `scope_revision`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_source_line_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceLineNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceLineNo')) = `source_line_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_source_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.subOrderNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.subOrderNo')) = `source_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_source_operation_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.sourceOperationNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.sourceOperationNo')) = `source_operation_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_store_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.scope.storeNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.scope.storeNo')) = `store_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_submission_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.submissionNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.submissionNo')) = `submission_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_task_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.taskNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.taskNo')) = `task_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_tenant_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.scope.tenantNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.scope.tenantNo')) = `tenant_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_unit_ordinal` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.unitOrdinal')) = _utf8mb4'INTEGER') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.unitOrdinal')) = `unit_ordinal`)),0) = 1)),
  CONSTRAINT `ck_bsef_json_work_order_no` CHECK ((coalesce(((json_type(json_extract(`binding_json`,_utf8mb4'$.binding.workOrderNo')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.binding.workOrderNo')) = `work_order_no`)),0) = 1)),
  CONSTRAINT `ck_bsef_revisions` CHECK (((`binding_revision` > 0) and (`manual_source_revision` > 0) and (`manual_source_epoch` > 0) and (`initial_task_revision` >= 0) and (`scope_revision` > 0) and (`source_fence_revision` > 0))),
  CONSTRAINT `ck_bsef_state` CHECK ((`intent_state` in (_utf8mb4'FROZEN',_utf8mb4'TO_EXEC',_utf8mb4'PREP_SEEN',_utf8mb4'REJECTED',_utf8mb4'TO_SUSPEND'))),
  CONSTRAINT `ck_bsef_suspension` CHECK ((((`suspension_intent_revision` is null) and (`suspension_manual_epoch` is null) and (`suspension_observation_version` is null) and (`suspension_observed_revision` is null) and (`suspension_observed_hash` is null) and (`suspension_reason` is null) and (`suspension_proof_hash` is null) and (`intent_state` <> _utf8mb4'TO_SUSPEND')) or ((`suspension_intent_revision` is not null) and (`suspension_manual_epoch` is not null) and (`suspension_observation_version` is not null) and (`suspension_reason` is not null) and (`suspension_proof_hash` is not null) and (`suspension_intent_revision` > 0) and (`suspension_intent_revision` <= `source_fence_revision`) and (`suspension_manual_epoch` >= 0) and (`suspension_observation_version` >= 0) and ((`suspension_observed_revision` is null) or (`suspension_observed_revision` >= 0)) and ((`suspension_observed_hash` is null) or regexp_like(`suspension_observed_hash`,_utf8mb4'^[0-9a-f]{64}$')) and (`suspension_reason` in (_utf8mb4'SOURCE_SUSPENDED',_utf8mb4'SOURCE_REVISION_CONFLICT',_utf8mb4'SOURCE_IDENTITY_MISMATCH',_utf8mb4'SOURCE_QUANTITY_EXCEEDED',_utf8mb4'TASK_CHANGED',_utf8mb4'PERMANENT_UNIT_CONFLICT')) and regexp_like(`suspension_proof_hash`,_utf8mb4'^[0-9a-f]{64}$') and (`intent_state` = _utf8mb4'TO_SUSPEND')))),
  CONSTRAINT `ck_bsef_unit` CHECK (((`ordered_units` between 1 and 999) and (`unit_ordinal` between 1 and `ordered_units`) and (`quantity` = 1) and (`uom` = _utf8mb4'COUNT') and (`attempt_no` = 1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务执行围栏：手工执行来源的永久围栏，不可改、不可删';

CREATE TABLE `bty_service_execution_stock_intent` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN',
  `created_at` datetime(3) NOT NULL,
  `created_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL,
  `updated_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '1',
  `deleted` int NOT NULL DEFAULT '0',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `fence_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `submission_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `execution_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `resource_command_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `attempt_no` int NOT NULL,
  `binding_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `source_intent_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `resource_command_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `plan_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `reference_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `lookup_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `retention_no` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `reference_json` longtext COLLATE utf8mb4_bin NOT NULL,
  `lookup_json` longtext COLLATE utf8mb4_bin NOT NULL,
  `route_no` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `route_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `evidence_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `receipt_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  `evidence_json` longtext COLLATE utf8mb4_bin,
  `receipt_json` longtext COLLATE utf8mb4_bin,
  `evidence_observed_at` datetime(3) DEFAULT NULL,
  `receipt_observed_at` datetime(3) DEFAULT NULL,
  `observation_state` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `pending_reason` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `source_fence_revision` bigint NOT NULL,
  `observation_epoch` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bsesi_task` (`tenant_no`,`entity_no`,`task_no`),
  UNIQUE KEY `uk_bsesi_fence` (`tenant_no`,`fence_no`),
  UNIQUE KEY `uk_bsesi_execution` (`tenant_no`,`execution_no`),
  UNIQUE KEY `uk_bsesi_retention` (`tenant_no`,`retention_no`),
  CONSTRAINT `ck_bsesi_base` CHECK (((`deleted` = 0) and (`version` >= 0) and (`observation_epoch` >= 0) and (`source_fence_revision` > 0) and (`attempt_no` = 1))),
  CONSTRAINT `ck_bsesi_binding_hash` CHECK (regexp_like(`binding_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_evidence_hash` CHECK (((`evidence_hash` is null) or regexp_like(`evidence_hash`,_latin1'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_evidence_json` CHECK (((`evidence_json` is null) or json_valid(`evidence_json`))),
  CONSTRAINT `ck_bsesi_evidence_pair` CHECK ((((`evidence_json` is null) and (`evidence_hash` is null) and (`evidence_observed_at` is null)) or ((`evidence_json` is not null) and (`evidence_hash` is not null) and (`evidence_observed_at` is not null)))),
  CONSTRAINT `ck_bsesi_lookup_hash` CHECK (regexp_like(`lookup_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_lookup_json` CHECK (json_valid(`lookup_json`)),
  CONSTRAINT `ck_bsesi_lookup_reference_hash` CHECK (((json_extract(`lookup_json`,_latin1'$.reference.referenceHash') is not null) and (json_unquote(json_extract(`lookup_json`,_latin1'$.reference.referenceHash')) = `reference_hash`))),
  CONSTRAINT `ck_bsesi_lookup_request_hash` CHECK (((json_extract(`lookup_json`,_latin1'$.requestHash') is not null) and (json_unquote(json_extract(`lookup_json`,_latin1'$.requestHash')) = `request_hash`))),
  CONSTRAINT `ck_bsesi_lookup_retention_no` CHECK (((json_extract(`lookup_json`,_latin1'$.retentionNo') is not null) and (json_unquote(json_extract(`lookup_json`,_latin1'$.retentionNo')) = `retention_no`))),
  CONSTRAINT `ck_bsesi_plan_hash` CHECK (regexp_like(`plan_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_receipt_hash` CHECK (((`receipt_hash` is null) or regexp_like(`receipt_hash`,_latin1'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_receipt_json` CHECK (((`receipt_json` is null) or json_valid(`receipt_json`))),
  CONSTRAINT `ck_bsesi_receipt_pair` CHECK ((((`receipt_json` is null) and (`receipt_hash` is null) and (`receipt_observed_at` is null)) or ((`receipt_json` is not null) and (`receipt_hash` is not null) and (`receipt_observed_at` is not null)))),
  CONSTRAINT `ck_bsesi_ref_attempt_no` CHECK (((json_extract(`reference_json`,_latin1'$.attemptNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.attemptNo')) = `attempt_no`))),
  CONSTRAINT `ck_bsesi_ref_binding_hash` CHECK (((json_extract(`reference_json`,_latin1'$.bindingHash') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.bindingHash')) = `binding_hash`))),
  CONSTRAINT `ck_bsesi_ref_entity_no` CHECK (((json_extract(`reference_json`,_latin1'$.scope.entityNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.scope.entityNo')) = `entity_no`))),
  CONSTRAINT `ck_bsesi_ref_execution_no` CHECK (((json_extract(`reference_json`,_latin1'$.executionNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.executionNo')) = `execution_no`))),
  CONSTRAINT `ck_bsesi_ref_fence_no` CHECK (((json_extract(`reference_json`,_latin1'$.sourceFenceNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.sourceFenceNo')) = `fence_no`))),
  CONSTRAINT `ck_bsesi_ref_plan_hash` CHECK (((json_extract(`reference_json`,_latin1'$.planHash') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.planHash')) = `plan_hash`))),
  CONSTRAINT `ck_bsesi_ref_reference_hash` CHECK (((json_extract(`reference_json`,_latin1'$.referenceHash') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.referenceHash')) = `reference_hash`))),
  CONSTRAINT `ck_bsesi_ref_resource_command_hash` CHECK (((json_extract(`reference_json`,_latin1'$.plannedResourceCommandHash') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.plannedResourceCommandHash')) = `resource_command_hash`))),
  CONSTRAINT `ck_bsesi_ref_resource_command_no` CHECK (((json_extract(`reference_json`,_latin1'$.plannedResourceCommandNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.plannedResourceCommandNo')) = `resource_command_no`))),
  CONSTRAINT `ck_bsesi_ref_source_intent_hash` CHECK (((json_extract(`reference_json`,_latin1'$.sourceIntentHash') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.sourceIntentHash')) = `source_intent_hash`))),
  CONSTRAINT `ck_bsesi_ref_store_no` CHECK (((json_extract(`reference_json`,_latin1'$.scope.storeNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.scope.storeNo')) = `store_no`))),
  CONSTRAINT `ck_bsesi_ref_task_no` CHECK (((json_extract(`reference_json`,_latin1'$.taskNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.taskNo')) = `task_no`))),
  CONSTRAINT `ck_bsesi_ref_tenant_no` CHECK (((json_extract(`reference_json`,_latin1'$.scope.tenantNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.scope.tenantNo')) = `tenant_no`))),
  CONSTRAINT `ck_bsesi_ref_work_order_no` CHECK (((json_extract(`reference_json`,_latin1'$.workOrderNo') is not null) and (json_unquote(json_extract(`reference_json`,_latin1'$.workOrderNo')) = `work_order_no`))),
  CONSTRAINT `ck_bsesi_reference_hash` CHECK (regexp_like(`reference_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_reference_json` CHECK (json_valid(`reference_json`)),
  CONSTRAINT `ck_bsesi_request_hash` CHECK (regexp_like(`request_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_resource_command_hash` CHECK (regexp_like(`resource_command_hash`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_retention_no` CHECK (regexp_like(`retention_no`,_latin1'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_route` CHECK ((((`route_no` is null) and (`route_hash` is null)) or ((`route_no` is not null) and (`route_hash` is not null)))),
  CONSTRAINT `ck_bsesi_route_hash` CHECK (((`route_hash` is null) or regexp_like(`route_hash`,_latin1'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_route_no` CHECK (((`route_no` is null) or regexp_like(`route_no`,_latin1'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_source_intent_hash` CHECK (regexp_like(`source_intent_hash`,_latin1'^[a-f0-9]{64}$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务执行库存意向：执行时的库存原始意向与观察，不可改、不可删';

CREATE TABLE `rsv_resource` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `resource_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号，业务唯一',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '物理资源所在门店；人员（STAFF）可跨店，为空',
  `resource_type` varchar(24) NOT NULL COMMENT '资源类型：STAFF 人员（技师）/ ROOM 房间 / SEAT 座位或桌台 / DEVICE 设备',
  `personnel_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'STAFF 类型对应的人员编号',
  `name` varchar(64) NOT NULL COMMENT '资源名称',
  `capacity` int NOT NULL COMMENT '同一时段可并发占用的上限',
  `status` varchar(10) NOT NULL COMMENT '资源状态：ACTIVE 可约 / SUSPENDED 暂停',
  `open_occupation_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当前未定结束时间的独占占用（指向 rsv_booking 的占用号），如桌台开台未结束',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_mch_resource_store` (`tenant_no`, `entity_no`, `store_no`, `resource_type`, `status`),
  UNIQUE KEY `uk_mch_resource_no` (`tenant_no`, `entity_no`, `resource_no`),
  UNIQUE KEY `uk_mch_resource_personnel` (`tenant_no`, `entity_no`, `personnel_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='资源：可以被预约的东西——技师、房间、设备、桌台';

CREATE TABLE `rsv_schedule_rule` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家经营主体编号',
  `rule_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '班表规则编号，业务唯一',
  `rule_type` varchar(24) DEFAULT NULL COMMENT '规则类型：WEEKLY 每周规则 / LEAVE 请假 / SHIFT_SWAP 调班 / CLOSED 临时歇业 / OVERTIME 加班；后四种为日期例外',
  `resource_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用资源编号；为空表示门店级（整店营业日历）',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '作业门店编号',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `weekday_mask` int DEFAULT NULL COMMENT '适用星期位图，星期一为 bit0 至星期日 bit6；仅 WEEKLY 用',
  `start_minute` int DEFAULT NULL COMMENT '本地开始分钟（0–1439）',
  `end_minute` int DEFAULT NULL COMMENT '本地结束分钟',
  `end_day_offset` int DEFAULT NULL COMMENT '结束跨午夜的天数偏移，0 当天 / 1 次日',
  `valid_from` date DEFAULT NULL COMMENT '规则首个生效日（含）',
  `valid_to` date DEFAULT NULL COMMENT '规则最后生效日（含）',
  `local_date` date DEFAULT NULL COMMENT '例外日期（门店本地日期）；仅日期例外类型用',
  `available` tinyint DEFAULT NULL COMMENT '该时段是否可约：1 可约（如加班、例外营业）/ 0 不可约（如请假、歇业）',
  `intervals` json NULL COMMENT '例外日的多个受限时段数组（一天不止一段时用）',
  `reason` varchar(255) DEFAULT NULL COMMENT '例外原因说明（如病假、设备检修）',
  `status` varchar(10) DEFAULT NULL COMMENT '规则状态：ACTIVE 生效 / INACTIVE 停用',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_mch_schedule_resource` (`tenant_no`, `entity_no`, `resource_no`, `valid_from`),
  KEY `idx_mch_schedule_store` (`tenant_no`, `entity_no`, `store_no`, `status`),
  UNIQUE KEY `uk_mch_schedule_rule_no` (`tenant_no`, `entity_no`, `rule_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='班表：资源什么时候可约，每周规则与日期例外（请假、调班、临时歇业、加班）用类型区分';

CREATE TABLE `rsv_personnel_skill` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `skill_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '服务资格编号，业务唯一',
  `personnel_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '人员编号',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定可服务的门店；为空表示不限门店',
  `goods_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '可服务的项目（商品）编号',
  `sku_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定的规格（SKU）编号；为空表示该商品全部规格',
  `level_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '技能级别编码（如初级、高级、首席）',
  `valid_from` datetime(3) NOT NULL COMMENT '资格生效时间',
  `valid_to` datetime(3) DEFAULT NULL COMMENT '资格到期时间',
  `status` varchar(10) NOT NULL COMMENT '资格状态：PENDING 待核验 / VERIFIED 已核验 / REVOKED 已撤销',
  `verified_by` varchar(32) DEFAULT NULL COMMENT '核验人编号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_mch_personnel_skill_1` (`tenant_no`, `entity_no`, `personnel_no`, `goods_no`, `status`),
  KEY `idx_mch_personnel_skill_2` (`tenant_no`, `entity_no`, `store_no`, `goods_no`, `status`),
  UNIQUE KEY `uk_mch_personnel_skill_1` (`tenant_no`, `entity_no`, `skill_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务资格：这位人员能做哪个商品、什么级别';

CREATE TABLE `rsv_resource_bucket` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家经营主体编号',
  `bucket_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '时段容量编号，业务唯一',
  `resource_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源编号；门店级出餐产能时段为空',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号（门店级产能时段必填）',
  `start_at` datetime(3) DEFAULT NULL COMMENT '时段开始（UTC）',
  `end_at` datetime(3) DEFAULT NULL COMMENT '时段结束（UTC，不含）',
  `order_cutoff_at` datetime(3) DEFAULT NULL COMMENT '该时段的下单截止时刻（餐饮预订出餐用）',
  `dispatch_at` datetime(3) DEFAULT NULL COMMENT '该时段计划出餐或发出时刻',
  `unit` varchar(16) DEFAULT NULL COMMENT '容量计量单位：SLOT 次 / ORDER 单 / PORTION 份',
  `capacity` int NOT NULL DEFAULT 0 COMMENT '时段容量上限',
  `held_qty` int NOT NULL DEFAULT 0 COMMENT '已预留未确认的数量',
  `confirmed_qty` int NOT NULL DEFAULT 0 COMMENT '已确认占用的数量',
  `occupied_qty` int NOT NULL DEFAULT 0 COMMENT '实际正在使用的数量（美业不用、恒为 0：使用中按实际使用段计容量）',
  `cleaning_qty` int NOT NULL DEFAULT 0 COMMENT '清洁整理中的数量（用后暂不可约；美业不建模清洁、恒为 0）',
  `status` varchar(10) DEFAULT NULL COMMENT '时段状态：OPEN 可约 / CLOSED 已关闭',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_resource_bucket_1` (`tenant_no`, `entity_no`, `resource_no`, `end_at`),
  UNIQUE KEY `uk_resource_bucket_1` (`tenant_no`, `entity_no`, `bucket_no`),
  UNIQUE KEY `uk_resource_bucket_2` (`tenant_no`, `entity_no`, `resource_no`, `start_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='时段容量：某个资源某个时段还能约几个';

CREATE TABLE `rsv_booking` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家经营主体编号',
  `hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约占用编号，业务唯一',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '业务门店编号',
  `source_type` varchar(32) DEFAULT NULL COMMENT '为哪类单占的：APPOINTMENT 预约单 / CHECK 到店单（开台台账）',
  `source_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号或到店单号',
  `is_current` tinyint DEFAULT NULL COMMENT '是否为该单当前有效的占用：1 当前 / 0 已被改约替换或终止；同一来源单至多一条为 1',
  `status` varchar(10) DEFAULT NULL COMMENT '占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期',
  `expiration_policy` varchar(32) DEFAULT NULL COMMENT '预留过期方式：LOCAL_TTL 到点自动释放 / SOURCE_COORDINATED 由来源单决定',
  `expires_at` datetime(3) DEFAULT NULL COMMENT '预留截止时刻，确认后保留原值',
  `sharing_mode` varchar(16) DEFAULT NULL COMMENT '占用方式：EXCLUSIVE 独占 / SHARED 拼用（如拼桌）',
  `seats` int NOT NULL DEFAULT 0 COMMENT '占用座位数（桌台占用时填）',
  `replaces_hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约时被替换的旧占用编号',
  `replaced_by_hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约后接替本占用的新占用编号',
  `execution_started_at` datetime(3) DEFAULT NULL COMMENT '实际开始使用时间（到店开始服务或开台）',
  `ended_at` datetime(3) DEFAULT NULL COMMENT '实际结束使用时间',
  `termination_reason` varchar(64) DEFAULT NULL COMMENT '终止原因：CANCELLED 取消 / RESCHEDULED 改约 / NO_SHOW 未到店 / EXPIRED 超时 / REJECTED 资源不可用',
  `terminated_at` datetime(3) DEFAULT NULL COMMENT '实际终止时刻',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `current_key` varchar(64) COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`is_current` = 1) then `source_no` end)) STORED COMMENT '当前占用的仲裁键：当前行等于来源编号，否则为空（取代 mch_booking_owner）',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_booking_hold_2` (`tenant_no`, `entity_no`, `status`, `expires_at`, `id`),
  UNIQUE KEY `uk_booking_hold_1` (`tenant_no`, `entity_no`, `hold_no`),
  UNIQUE KEY `uk_rsv_booking_current` (`tenant_no`, `entity_no`, `store_no`, `source_type`, `current_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='一次预约占用：为哪张预约单或到店单占的、是否当前有效；预留、确认、释放是它的状态';

CREATE TABLE `rsv_booking_unit` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家经营主体编号',
  `unit_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用单元编号，业务唯一',
  `hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约占用编号（rsv_booking）',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `resource_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的资源编号（技师、房间、设备或桌台）；门店级产能占用为空',
  `bucket_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '占用的时段容量编号',
  `start_at` datetime(3) DEFAULT NULL COMMENT '所占时段开始（冗余自时段，便于按资源查日程）',
  `end_at` datetime(3) DEFAULT NULL COMMENT '所占时段结束',
  `qty` int NOT NULL DEFAULT 0 COMMENT '占用份数（正整数）',
  `source_line_ref` varchar(128) DEFAULT NULL COMMENT '对应来源单上的服务行或使用组',
  `status` varchar(10) DEFAULT NULL COMMENT '单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放',
  `released_at` datetime(3) DEFAULT NULL COMMENT '实际释放时间',
  `consumed_at` datetime(3) DEFAULT NULL COMMENT '实际使用（核销）时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_booking_hold_unit_1` (`tenant_no`, `entity_no`, `bucket_no`, `hold_no`),
  KEY `idx_booking_hold_unit_2` (`tenant_no`, `entity_no`, `hold_no`, `released_at`),
  KEY `idx_rsv_booking_unit_resource_start` (`tenant_no`, `entity_no`, `resource_no`, `start_at`),
  UNIQUE KEY `uk_booking_hold_unit_1` (`tenant_no`, `entity_no`, `unit_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='占用的资源时段单元：占了哪个资源的哪一段';

CREATE TABLE `rsv_booking_segment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '租户号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `segment_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '分段编号，业务唯一',
  `occupation_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（即 rsv_booking.hold_no）',
  `logical_demand_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '对应的服务需求（来源单上某一服务行），换人前后不变',
  `previous_segment_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '被本段接替的上一段编号；首段为空',
  `resource_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '本段使用的资源编号',
  `personnel_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本段服务人员编号（资源为人员时）',
  `source_group_ref` varchar(128) NOT NULL COMMENT '来源单上的使用组引用',
  `role_slot` varchar(32) NOT NULL COMMENT '角色位（如主技师、助理、房间）',
  `qty` int NOT NULL COMMENT '本段占用份数',
  `qualification_json` longtext NOT NULL COMMENT '开段时服务资格的快照（技能级别等）',
  `change_reason` varchar(255) DEFAULT NULL COMMENT '换人或换资源的原因',
  `actual_start_at` datetime(3) NOT NULL COMMENT '本段实际开始时间',
  `expected_end_at` datetime(3) NOT NULL COMMENT '本段预计结束时间',
  `actual_end_at` datetime(3) DEFAULT NULL COMMENT '本段实际结束时间',
  `cleaning_from` datetime(3) DEFAULT NULL COMMENT '用后清洁开始时间',
  `cleaning_until` datetime(3) DEFAULT NULL COMMENT '计划清洁结束时间',
  `cleaning_completed_at` datetime(3) DEFAULT NULL COMMENT '清洁实际完成时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_rcs_resource` (`tenant_no`, `entity_no`, `resource_no`, `actual_start_at`),
  UNIQUE KEY `uk_rcs_group` (`tenant_no`, `entity_no`, `occupation_no`, `segment_no`, `logical_demand_no`),
  UNIQUE KEY `uk_rcs_no` (`tenant_no`, `entity_no`, `segment_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约的分段：中途换人、换资源';

CREATE TABLE `bty_appointment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `customer_ref` varchar(64) DEFAULT NULL COMMENT '已识别顾客的引用（会员编号等）',
  `guest_ref` varchar(64) DEFAULT NULL COMMENT '临客资料引用',
  `source` varchar(24) DEFAULT NULL COMMENT '预约来源：ONLINE 线上、PHONE 电话、WALK_IN 到店登记、STAFF 员工代约',
  `status` varchar(10) DEFAULT NULL COMMENT '状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约',
  `start_at` datetime(3) DEFAULT NULL COMMENT '预约开始时间',
  `end_at` datetime(3) DEFAULT NULL COMMENT '预约结束时间',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源占用编号（本库 rsv_booking.hold_no）',
  `policy_version_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '受理时适用的预约规则版本',
  `checked_in_at` datetime(3) DEFAULT NULL COMMENT '签到时间',
  `appointment_kind` varchar(16) DEFAULT NULL COMMENT '预约类型：TABLE 餐饮订位、SERVICE 美业服务预约',
  `party_size` int NOT NULL DEFAULT 0 COMMENT '人数',
  `contact_ref` varchar(64) DEFAULT NULL COMMENT '联系方式的加密存储引用',
  `current_revision` bigint DEFAULT NULL COMMENT '当前生效的预约修订版本号（对应 bty_appointment_revision）',
  `deposit_minor` bigint NOT NULL DEFAULT 0 COMMENT '应收订金（分）；0 表示无需订金，实收见挂在本预约单上的收款记录',
  `currency` varchar(8) DEFAULT NULL COMMENT '订金币种',
  `deposit_status` varchar(10) DEFAULT NULL COMMENT '订金状态：NONE 无、UNPAID 待付、PAID 已付、APPLIED 已抵扣、REFUNDED 已退、FORFEITED 已没收',
  `check_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的到店单号',
  `remark` varchar(255) DEFAULT NULL COMMENT '顾客备注',
  `cancel_reason` varchar(500) DEFAULT NULL COMMENT '取消或爽约原因',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `work_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单（行业库）；预约侧的护栏看这一列',
  `cancel_evidence_ref` varchar(128) DEFAULT NULL COMMENT '取消或爽约的凭证引用（如登记爽约时的证明材料）；没有为空',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_bty_appointment_1` (`tenant_no`, `entity_no`, `store_no`, `start_at`, `status`),
  KEY `idx_bty_appointment_2` (`tenant_no`, `entity_no`, `customer_ref`, `start_at`),
  UNIQUE KEY `uk_bty_appointment_1` (`tenant_no`, `entity_no`, `appointment_no`),
  UNIQUE KEY `uk_bty_appointment_tenant_no_entity_no_work_order_n` (`tenant_no`, `entity_no`, `work_order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约单：时间、顾客、人数、订金、状态；资源占用在本库 rsv_booking';

CREATE TABLE `bty_appointment_item` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_item_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行编号',
  `appointment_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属预约单号',
  `sku_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目或预点菜品的 SKU 编号',
  `definition_version_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目执行定义的版本号',
  `qty` decimal(18,6) NOT NULL DEFAULT 0 COMMENT '数量',
  `uom` varchar(24) DEFAULT NULL COMMENT '单位',
  `sequence_no` int DEFAULT NULL COMMENT '服务先后顺序',
  `requested_personnel_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的服务人员编号',
  `execution_snapshot` json NULL COMMENT '受理时的项目名称、时长等快照',
  `item_kind` varchar(16) DEFAULT NULL COMMENT '行类型：SERVICE 服务项目、PREORDER_DISH 预点菜品',
  `status` varchar(10) DEFAULT NULL COMMENT '状态：DRAFT 草稿、CONFIRMED 已确认、CONVERTED 已转成订单、CANCELLED 已取消',
  `cutoff_at` datetime(3) DEFAULT NULL COMMENT '可修改截止时间',
  `selection_snapshot` json NULL COMMENT '预点菜品的规格、口味选择快照',
  `sub_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店后转成的商家订单号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_bty_appointment_item_1` (`tenant_no`, `entity_no`, `appointment_no`, `sequence_no`),
  UNIQUE KEY `uk_bty_appointment_item_1` (`tenant_no`, `entity_no`, `appointment_item_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约内容：预约的内容';

CREATE TABLE `bty_appointment_revision` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；新约未确认的草稿可为空',
  `arrangement_revision` bigint DEFAULT NULL COMMENT '修订版本号，同一预约单内递增',
  `preview_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '草稿/预览编号',
  `hold_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本版对应的资源占用编号',
  `snapshot` longtext NULL COMMENT '本版完整内容快照：项目、人员、资源',
  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `status` varchar(10) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃',
  `start_at` datetime(3) DEFAULT NULL COMMENT '本版的开始时间',
  `end_at` datetime(3) DEFAULT NULL COMMENT '本版的结束时间',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `party_size` int NOT NULL DEFAULT 0 COMMENT '本版人数',
  `customer_ref` varchar(64) DEFAULT NULL COMMENT '顾客引用',
  `guest_ref` varchar(64) DEFAULT NULL COMMENT '临客资料引用',
  `policy_version_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用的预约规则版本',
  `actor_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '发起本次修订的人员编号',
  `actor_realm` varchar(32) DEFAULT NULL COMMENT '发起方：CONSUMER 顾客、MERCHANT 商家员工、SYSTEM 系统',
  `expires_at` datetime(3) DEFAULT NULL COMMENT '草稿过期时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `change_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有',
  `based_on_revision` bigint DEFAULT NULL COMMENT '草稿基于的预约单版本（bty_appointment.version，新约为 0）；确认时核对预约单仍是这一版',
  `actor_kind` varchar(32) DEFAULT NULL COMMENT '发起人类型（同一发起方下的细分，如店主、员工、顾客本人）',
  `action` varchar(24) DEFAULT NULL COMMENT '这次变更做什么：CREATE 新约、CHANGE 改约、RECEPTION_CHANGE 到店后改、CANCEL 取消、NO_SHOW 爽约',
  `frozen_plan` longtext NULL COMMENT '冻结的资源计划（确认时按它写 rsv_booking）；取消、爽约的修订沿用当前那一版的计划',
  `plan_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源计划摘要，核对回执用',
  `request_key_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同一门店同一动作同一键只受理一次（防重，取代 n_common 统一防重）；系统发起的修订为空',
  `request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规范化请求体摘要：同键重放时比对，不同即冲突',
  `reject_code` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源拒绝或释放的原因码',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_arrangement_1` (`tenant_no`, `entity_no`, `appointment_no`, `arrangement_revision`),
  UNIQUE KEY `uk_bty_appointment_revision_tenant_no_entity_no_preview_no` (`tenant_no`, `entity_no`, `preview_no`),
  UNIQUE KEY `uk_bty_appointment_revision_tenant_no_entity_no_change_no` (`tenant_no`, `entity_no`, `change_no`),
  UNIQUE KEY `uk_bty_appointment_revision_request` (`tenant_no`, `entity_no`, `store_no`, `action`, `request_key_hash`),
  KEY `idx_bty_appointment_revision_expiry` (`tenant_no`, `status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约修订：每次改约一行，记当时的时间、人数、内容和对应的占用；未确认的草稿也是一版';

-- 触发器（含 DELIMITER 块，Flyway 的 MySQL 解析器识别）
-- 一、来源观察的领域守卫触发器
DELIMITER $$
CREATE TRIGGER `trg_bty_source_observation_domain_guard` BEFORE UPDATE ON `bty_source_observation` FOR EACH ROW
BEGIN
    IF OLD.admission_kind='MANUAL_OFFLINE' AND NOT (NEW.admission_kind='MANUAL_OFFLINE' AND (NEW.`id` <=> OLD.`id`) AND (NEW.`tenant_no` <=> OLD.`tenant_no`) AND (NEW.`entity_no` <=> OLD.`entity_no`) AND (NEW.`store_no` <=> OLD.`store_no`) AND (NEW.`source_kind` <=> OLD.`source_kind`) AND (NEW.`source_no` <=> OLD.`source_no`) AND (NEW.`checkout_caller` <=> OLD.`checkout_caller`) AND (NEW.`checkout_operation_no` <=> OLD.`checkout_operation_no`) AND (NEW.`order_no` <=> OLD.`order_no`) AND (NEW.`buyer_no` <=> OLD.`buyer_no`) AND (NEW.`deleted` <=> OLD.`deleted`) AND (NEW.`created_at` <=> OLD.`created_at`) AND (NEW.`created_by` <=> OLD.`created_by`) AND (NEW.`observation_epoch` <=> OLD.`observation_epoch`) AND (NEW.`state` <=> OLD.`state`) AND (NEW.`source_revision` <=> OLD.`source_revision`) AND (NEW.`source_hash` <=> OLD.`source_hash`) AND (NEW.`verified_revision` <=> OLD.`verified_revision`) AND (NEW.`verified_hash` <=> OLD.`verified_hash`) AND (NEW.`verified_lines` <=> OLD.`verified_lines`) AND (NEW.`verified_at` <=> OLD.`verified_at`) AND (NEW.`observed_at` <=> OLD.`observed_at`) AND (NEW.`failure_code` <=> OLD.`failure_code`) AND (NEW.`customer_kind` <=> OLD.`customer_kind`) AND (NEW.`guest_no` <=> OLD.`guest_no`) AND (NEW.`identity_revision` <=> OLD.`identity_revision`)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Immutable beauty manual source domain';
    END IF;
    IF OLD.admission_kind='LEGACY_FUNDED' AND NEW.admission_kind='MANUAL_OFFLINE' AND NOT (OLD.state='UNKNOWN' AND OLD.`source_revision` IS NULL AND OLD.`source_hash` IS NULL AND OLD.`verified_revision` IS NULL AND OLD.`verified_hash` IS NULL AND OLD.`verified_lines` IS NULL AND OLD.`verified_at` IS NULL AND OLD.`manual_epoch` IS NULL AND OLD.`manual_state` IS NULL AND OLD.`manual_observed_at` IS NULL AND OLD.`manual_failure_code` IS NULL AND OLD.`manual_revision` IS NULL AND OLD.`manual_hash` IS NULL AND OLD.`manual_verified_revision` IS NULL AND OLD.`manual_verified_hash` IS NULL AND OLD.`manual_verified_lines` IS NULL AND OLD.`manual_verified_at` IS NULL AND OLD.`manual_admission_revision` IS NULL AND OLD.`manual_admission_state` IS NULL AND (NEW.`id` <=> OLD.`id`) AND (NEW.`tenant_no` <=> OLD.`tenant_no`) AND (NEW.`entity_no` <=> OLD.`entity_no`) AND (NEW.`store_no` <=> OLD.`store_no`) AND (NEW.`source_kind` <=> OLD.`source_kind`) AND (NEW.`source_no` <=> OLD.`source_no`) AND (NEW.`checkout_caller` <=> OLD.`checkout_caller`) AND (NEW.`checkout_operation_no` <=> OLD.`checkout_operation_no`) AND (NEW.`order_no` <=> OLD.`order_no`) AND (NEW.`buyer_no` <=> OLD.`buyer_no`) AND (NEW.`deleted` <=> OLD.`deleted`) AND (NEW.`created_at` <=> OLD.`created_at`) AND (NEW.`created_by` <=> OLD.`created_by`) AND (NEW.`state` <=> OLD.`state`) AND (NEW.`source_revision` <=> OLD.`source_revision`) AND (NEW.`source_hash` <=> OLD.`source_hash`) AND (NEW.`verified_revision` <=> OLD.`verified_revision`) AND (NEW.`verified_hash` <=> OLD.`verified_hash`) AND (NEW.`verified_lines` <=> OLD.`verified_lines`) AND (NEW.`verified_at` <=> OLD.`verified_at`) AND (NEW.`observed_at` <=> OLD.`observed_at`) AND (NEW.`failure_code` <=> OLD.`failure_code`) AND NEW.observation_epoch=OLD.observation_epoch+1 AND NEW.customer_kind='USER' AND NEW.guest_no IS NULL AND NEW.manual_epoch=1 AND NEW.manual_state='UNKNOWN' AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no=OLD.tenant_no AND b.entity_no=OLD.entity_no AND b.source_kind=OLD.source_kind AND b.source_no=OLD.source_no) AND NOT EXISTS (SELECT 1 FROM bty_source_allocation_guard g WHERE g.tenant_no=OLD.tenant_no AND g.entity_no=OLD.entity_no AND g.source_kind=OLD.source_kind AND g.source_no=OLD.source_no)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Ineligible beauty manual source adoption';
    END IF;
END$$
DELIMITER ;

-- 二、执行围栏的触发器
DELIMITER $$
CREATE TRIGGER trg_bsef_immutable BEFORE UPDATE ON bty_service_execution_fence
FOR EACH ROW
BEGIN
    IF NOT (BINARY NEW.id <=> BINARY OLD.id) OR
        NOT (BINARY NEW.tenant_no <=> BINARY OLD.tenant_no) OR
        NOT (BINARY NEW.created_at <=> BINARY OLD.created_at) OR
        NOT (BINARY NEW.created_by <=> BINARY OLD.created_by) OR
        NOT (BINARY NEW.fence_no <=> BINARY OLD.fence_no) OR
        NOT (BINARY NEW.entity_no <=> BINARY OLD.entity_no) OR
        NOT (BINARY NEW.store_no <=> BINARY OLD.store_no) OR
        NOT (BINARY NEW.work_order_no <=> BINARY OLD.work_order_no) OR
        NOT (BINARY NEW.task_no <=> BINARY OLD.task_no) OR
        NOT (BINARY NEW.binding_no <=> BINARY OLD.binding_no) OR
        NOT (BINARY NEW.execution_no <=> BINARY OLD.execution_no) OR
        NOT (BINARY NEW.submission_no <=> BINARY OLD.submission_no) OR
        NOT (BINARY NEW.definition_version_no <=> BINARY OLD.definition_version_no) OR
        NOT (BINARY NEW.resource_command_no <=> BINARY OLD.resource_command_no) OR
        NOT (BINARY NEW.source_no <=> BINARY OLD.source_no) OR
        NOT (BINARY NEW.order_no <=> BINARY OLD.order_no) OR
        NOT (BINARY NEW.source_operation_no <=> BINARY OLD.source_operation_no) OR
        NOT (BINARY NEW.source_kind <=> BINARY OLD.source_kind) OR
        NOT (BINARY NEW.source_line_no <=> BINARY OLD.source_line_no) OR
        NOT (BINARY NEW.binding_revision <=> BINARY OLD.binding_revision) OR
        NOT (BINARY NEW.manual_source_revision <=> BINARY OLD.manual_source_revision) OR
        NOT (BINARY NEW.manual_source_epoch <=> BINARY OLD.manual_source_epoch) OR
        NOT (BINARY NEW.initial_task_revision <=> BINARY OLD.initial_task_revision) OR
        NOT (BINARY NEW.scope_revision <=> BINARY OLD.scope_revision) OR
        NOT (BINARY NEW.unit_ordinal <=> BINARY OLD.unit_ordinal) OR
        NOT (BINARY NEW.ordered_units <=> BINARY OLD.ordered_units) OR
        NOT (BINARY NEW.attempt_no <=> BINARY OLD.attempt_no) OR
        NOT (BINARY NEW.quantity <=> BINARY OLD.quantity) OR
        NOT (BINARY NEW.uom <=> BINARY OLD.uom) OR
        NOT (BINARY NEW.manual_source_hash <=> BINARY OLD.manual_source_hash) OR
        NOT (BINARY NEW.source_intent_hash <=> BINARY OLD.source_intent_hash) OR
        NOT (BINARY NEW.binding_hash <=> BINARY OLD.binding_hash) OR
        NOT (BINARY NEW.payload_hash <=> BINARY OLD.payload_hash) OR
        NOT (BINARY NEW.execution_snapshot_hash <=> BINARY OLD.execution_snapshot_hash) OR
        NOT (BINARY NEW.plan_hash <=> BINARY OLD.plan_hash) OR
        NOT (BINARY NEW.resource_command_hash <=> BINARY OLD.resource_command_hash) OR
        NOT (BINARY NEW.binding_json <=> BINARY OLD.binding_json) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution immutable original';
    END IF;
    IF OLD.suspension_intent_revision IS NOT NULL AND (NOT (BINARY NEW.suspension_intent_revision <=> BINARY OLD.suspension_intent_revision) OR NOT (BINARY NEW.suspension_manual_epoch <=> BINARY OLD.suspension_manual_epoch) OR NOT (BINARY NEW.suspension_observation_version <=> BINARY OLD.suspension_observation_version) OR NOT (BINARY NEW.suspension_observed_revision <=> BINARY OLD.suspension_observed_revision) OR NOT (BINARY NEW.suspension_observed_hash <=> BINARY OLD.suspension_observed_hash) OR NOT (BINARY NEW.suspension_reason <=> BINARY OLD.suspension_reason) OR NOT (BINARY NEW.suspension_proof_hash <=> BINARY OLD.suspension_proof_hash)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Beauty execution suspension is sticky';
    END IF;
END$$

CREATE TRIGGER trg_bsef_no_delete BEFORE DELETE ON bty_service_execution_fence
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution history cannot be deleted';
END$$
DELIMITER ;

-- 三、库存意向的触发器
DELIMITER $$
CREATE TRIGGER trg_bsesi_immutable BEFORE UPDATE ON bty_service_execution_stock_intent
FOR EACH ROW
BEGIN
    IF NOT (BINARY NEW.id <=> BINARY OLD.id) OR
        NOT (BINARY NEW.tenant_no <=> BINARY OLD.tenant_no) OR
        NOT (BINARY NEW.created_at <=> BINARY OLD.created_at) OR
        NOT (BINARY NEW.created_by <=> BINARY OLD.created_by) OR
        NOT (BINARY NEW.entity_no <=> BINARY OLD.entity_no) OR
        NOT (BINARY NEW.store_no <=> BINARY OLD.store_no) OR
        NOT (BINARY NEW.work_order_no <=> BINARY OLD.work_order_no) OR
        NOT (BINARY NEW.task_no <=> BINARY OLD.task_no) OR
        NOT (BINARY NEW.fence_no <=> BINARY OLD.fence_no) OR
        NOT (BINARY NEW.submission_no <=> BINARY OLD.submission_no) OR
        NOT (BINARY NEW.execution_no <=> BINARY OLD.execution_no) OR
        NOT (BINARY NEW.resource_command_no <=> BINARY OLD.resource_command_no) OR
        NOT (BINARY NEW.attempt_no <=> BINARY OLD.attempt_no) OR
        NOT (BINARY NEW.binding_hash <=> BINARY OLD.binding_hash) OR
        NOT (BINARY NEW.source_intent_hash <=> BINARY OLD.source_intent_hash) OR
        NOT (BINARY NEW.resource_command_hash <=> BINARY OLD.resource_command_hash) OR
        NOT (BINARY NEW.plan_hash <=> BINARY OLD.plan_hash) OR
        NOT (BINARY NEW.reference_hash <=> BINARY OLD.reference_hash) OR
        NOT (BINARY NEW.lookup_hash <=> BINARY OLD.lookup_hash) OR
        NOT (BINARY NEW.retention_no <=> BINARY OLD.retention_no) OR
        NOT (BINARY NEW.request_hash <=> BINARY OLD.request_hash) OR
        NOT (BINARY NEW.reference_json <=> BINARY OLD.reference_json) OR
        NOT (BINARY NEW.lookup_json <=> BINARY OLD.lookup_json) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution immutable original';
    END IF;
    IF OLD.route_no IS NOT NULL AND (NOT (BINARY NEW.route_no <=> BINARY OLD.route_no) OR NOT (BINARY NEW.route_hash <=> BINARY OLD.route_hash)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Execution stock route is sticky';
    END IF;
    IF NEW.observation_epoch<>OLD.observation_epoch+1 OR NEW.version<>OLD.version+1 OR OLD.observation_epoch>=9223372036854775806 OR OLD.version>=9223372036854775806 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Execution stock observation CAS required';
    END IF;
END$$

CREATE TRIGGER trg_bsesi_no_delete BEFORE DELETE ON bty_service_execution_stock_intent
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution history cannot be deleted';
END$$
DELIMITER ;
