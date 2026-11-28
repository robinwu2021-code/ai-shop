-- 目标库 n_trade_v2（v2 主数据源）。美业私有迁移 V1–V11（含 V9.1）执行后的结果：30 张私有表、5 个触发器、迁移历史。
-- 生成：本机 MySQL 9.7 空库上以 BeautySchemaValidator 的 migrate 模式执行冻结脚本 db/industry/beauty，再 mysqldump（结构 + 触发器 + 历史行），去掉 DEFINER 与会话设置。
-- 不用 CREATE TABLE LIKE：美业启动校验逐个比对 CHECK 约束名，LIKE 会改名（本机演练实测被拒）。历史校验和与旧库 ai_shop_ume.bty_flyway_history 逐版一致（只差基线行）。
-- 多数表已退役或迁到 n_industry，这里只建空表以满足私有迁移校验；预约操作 bty_appointment_operation 代码仍经主库读写。
-- 前置：目标库无 bty_ 开头的表。含 DELIMITER 块，用 mysql 客户端执行。回退：DROP 本文件建的 31 张表（触发器随表删除）。

CREATE TABLE `bty_action_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `action_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `aggregate_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '业务对象类型',
  `aggregate_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对象号',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作',
  `operator_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '实际操作者',
  `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '相关业务人员',
  `expected_revision` bigint NOT NULL COMMENT '原版本',
  `result_revision` bigint NOT NULL COMMENT '新版本',
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '原因',
  `safe_snapshot` json DEFAULT NULL COMMENT '脱敏前后差异',
  `request_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '关联请求',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_action_log_1` (`tenant_no`,`entity_no`,`action_no`),
  KEY `idx_bty_action_log_1` (`tenant_no`,`entity_no`,`aggregate_type`,`aggregate_no`,`created_at`),
  CONSTRAINT `ck_bty_action_log_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_action_log_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='行业动作与关键业务证据';
CREATE TABLE `bty_appointment` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `customer_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已识别客户引用',
  `guest_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '受控临客资料引用',
  `source` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'ONLINE或PHONE或WALK_IN或STAFF',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约状态',
  `start_at` datetime(3) NOT NULL COMMENT '服务开始',
  `end_at` datetime(3) NOT NULL COMMENT '服务结束',
  `timezone` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '业务时区',
  `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源凭证',
  `policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '受理规则',
  `checked_in_at` datetime(3) DEFAULT NULL COMMENT '签到',
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'work_order_no',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_1` (`tenant_no`,`entity_no`,`appointment_no`),
  UNIQUE KEY `uk_bty_appointment_work_order` (`tenant_no`,`entity_no`,`work_order_no`),
  KEY `idx_bty_appointment_1` (`tenant_no`,`entity_no`,`store_no`,`start_at`,`status`),
  KEY `idx_bty_appointment_2` (`tenant_no`,`entity_no`,`customer_ref`,`start_at`),
  CONSTRAINT `ck_bty_appointment_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_appointment_3` CHECK ((`end_at` > `start_at`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='预约单';
CREATE TABLE `bty_appointment_arrangement` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'appointment_no',
  `arrangement_revision` bigint NOT NULL COMMENT 'arrangement_revision',
  `preview_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'preview_no',
  `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'hold_no',
  `snapshot` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'snapshot',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_arrangement_1` (`tenant_no`,`entity_no`,`appointment_no`,`arrangement_revision`),
  CONSTRAINT `ck_bty_appointment_arrangement_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_arrangement_2` CHECK ((`deleted` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_assignment` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `planned_assignment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '安排号',
  `appointment_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '项目行',
  `appointment_revision` bigint NOT NULL COMMENT '安排对应预约修订',
  `requirement_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '需求',
  `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '确认人员，资源池可暂未指定',
  `resource_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '已承诺资源或合法资源池',
  `hold_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '持有',
  `start_at` datetime(3) NOT NULL COMMENT '预计开始',
  `end_at` datetime(3) NOT NULL COMMENT '预计结束',
  `skill_snapshot` json NOT NULL COMMENT '资格匹配依据',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_assignment_1` (`tenant_no`,`entity_no`,`planned_assignment_no`),
  KEY `idx_bty_appointment_assignment_1` (`tenant_no`,`entity_no`,`appointment_item_no`,`appointment_revision`,`requirement_no`,`resource_no`),
  CONSTRAINT `ck_bty_appointment_assignment_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_assignment_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_appointment_assignment_3` CHECK ((`appointment_revision` >= 0)),
  CONSTRAINT `ck_bty_appointment_assignment_4` CHECK ((`end_at` > `start_at`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='预约确认人员安排历史';
CREATE TABLE `bty_appointment_current` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'appointment_no',
  `arrangement_revision` bigint NOT NULL COMMENT 'arrangement_revision',
  `operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'operation_no',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_current_1` (`tenant_no`,`entity_no`,`appointment_no`),
  CONSTRAINT `ck_bty_appointment_current_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_current_2` CHECK ((`deleted` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `appointment_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '项目行号',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约',
  `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '项目规格',
  `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '执行版本',
  `qty` decimal(18,6) NOT NULL COMMENT '数量',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '单位',
  `sequence_no` int NOT NULL COMMENT '顺序',
  `requested_personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定人员',
  `execution_snapshot` json NOT NULL COMMENT '受理项目与时长快照',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_item_1` (`tenant_no`,`entity_no`,`appointment_item_no`),
  KEY `idx_bty_appointment_item_1` (`tenant_no`,`entity_no`,`appointment_no`,`sequence_no`),
  CONSTRAINT `ck_bty_appointment_item_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_item_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_appointment_item_3` CHECK ((`qty` > 0)),
  CONSTRAINT `ck_bty_appointment_item_4` CHECK ((`sequence_no` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='预约项目行';
CREATE TABLE `bty_appointment_operation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'operation_no',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'key_hash',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'request_hash',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'appointment_no',
  `preview_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'preview_no',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'action',
  `state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'state',
  `accept_payload` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'accept_payload',
  `receipt` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin COMMENT 'receipt',
  `result` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin COMMENT 'result',
  `next_retry_at` datetime(3) NOT NULL COMMENT 'next_retry_at',
  `lease_until` datetime(3) DEFAULT NULL COMMENT 'lease_until',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_operation_1` (`tenant_no`,`entity_no`,`operation_no`),
  UNIQUE KEY `uk_bty_appointment_operation_2` (`tenant_no`,`entity_no`,`store_no`,`actor_realm`,`actor_kind`,`actor_no`,`key_hash`),
  CONSTRAINT `ck_bty_appointment_operation_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_operation_2` CHECK ((`deleted` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_preparation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `preview_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'preview_no',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'store_no',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_no',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_realm',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'actor_kind',
  `customer_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'customer_ref',
  `guest_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'guest_ref',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'appointment_no',
  `expected_revision` bigint NOT NULL COMMENT 'expected_revision',
  `policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'policy_version_no',
  `start_at` datetime(3) NOT NULL COMMENT 'start_at',
  `end_at` datetime(3) NOT NULL COMMENT 'end_at',
  `timezone` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'timezone',
  `frozen_plan` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'frozen_plan',
  `plan_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'plan_hash',
  `snapshot` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'snapshot',
  `expires_at` datetime(3) NOT NULL COMMENT 'expires_at',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_preparation_1` (`tenant_no`,`entity_no`,`preview_no`),
  CONSTRAINT `ck_bty_appointment_preparation_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_preparation_2` CHECK ((`deleted` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_resource_decision` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `intent_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'intent_no',
  `command_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'command_no',
  `decision_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'decision_no',
  `fence_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'fence_no',
  `fence_revision` bigint NOT NULL COMMENT 'fence_revision',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_resource_decision_1` (`tenant_no`,`entity_no`,`intent_no`),
  UNIQUE KEY `uk_bty_appointment_resource_decision_2` (`tenant_no`,`entity_no`,`command_no`),
  UNIQUE KEY `uk_bty_appointment_resource_decision_3` (`tenant_no`,`entity_no`,`decision_no`),
  CONSTRAINT `ck_bty_appointment_resource_decision_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_resource_decision_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_appointment_resource_decision_3` CHECK ((`fence_revision` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_resource_fence` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `fence_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '栅栏号',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '永久唯一预约根',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `active_intent_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '活动意图；显式置空释放，禁止删行释放',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_resource_fence_1` (`tenant_no`,`entity_no`,`fence_no`),
  UNIQUE KEY `uk_bty_appointment_resource_fence_2` (`tenant_no`,`entity_no`,`appointment_no`),
  UNIQUE KEY `uk_bty_appointment_resource_fence_3` (`tenant_no`,`entity_no`,`active_intent_no`),
  CONSTRAINT `ck_bty_appointment_resource_fence_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_resource_fence_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_appointment_resource_intent` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `intent_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '意图号',
  `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约根',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `command_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '共用命令号',
  `source_revision` bigint NOT NULL COMMENT '来源预约版本',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源动作',
  `command_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '完整命令摘要',
  `plan_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '原始计划字节摘要',
  `frozen_plan` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '保留原始UTF8字节；不能用JSON列归一化',
  `phase_code` int NOT NULL COMMENT '0准备1许可2拒绝3已对账',
  `initiated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发起主体',
  `decision_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源决定',
  `issued_at` datetime(3) DEFAULT NULL COMMENT '许可起始',
  `valid_until` datetime(3) DEFAULT NULL COMMENT '许可截止；不是栅栏释放条件',
  `terminal_code` int DEFAULT NULL COMMENT '1成功2拒绝',
  `terminal_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '权威终态摘要',
  `reason_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '拒绝安全原因；拒绝不携带许可窗口，终态保留原决定',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_appointment_resource_intent_1` (`tenant_no`,`entity_no`,`intent_no`),
  UNIQUE KEY `uk_bty_appointment_resource_intent_2` (`tenant_no`,`entity_no`,`command_no`),
  CONSTRAINT `ck_bty_appointment_resource_intent_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_appointment_resource_intent_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_appointment_resource_intent_3` CHECK ((`source_revision` >= 0)),
  CONSTRAINT `ck_bty_appointment_resource_intent_4` CHECK ((`phase_code` in (0,1,2,3))),
  CONSTRAINT `ck_bty_appointment_resource_intent_5` CHECK ((json_valid(`frozen_plan`) and (length(`frozen_plan`) <= 65536))),
  CONSTRAINT `ck_bty_appointment_resource_intent_6` CHECK ((((`phase_code` = 0) and (`decision_no` is null) and (`reason_code` is null) and (`issued_at` is null) and (`valid_until` is null)) or ((`phase_code` in (1,3)) and (`decision_no` is not null) and (`reason_code` is null) and (`issued_at` is not null) and (`valid_until` is not null) and (`valid_until` > `issued_at`)) or ((`phase_code` in (2,3)) and (`decision_no` is not null) and (`reason_code` is not null) and (`issued_at` is null) and (`valid_until` is null)))),
  CONSTRAINT `ck_bty_appointment_resource_intent_7` CHECK ((((`phase_code` in (0,1,2)) and (`terminal_code` is null) and (`terminal_hash` is null)) or ((`phase_code` = 3) and (`terminal_code` is not null) and (`terminal_code` in (1,2)) and (`terminal_hash` is not null)))),
  CONSTRAINT `ck_bty_appointment_resource_intent_8` CHECK (((`terminal_code` is null) or (`terminal_code` = 2) or (`reason_code` is null)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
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
  `phase` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'phase',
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
  CONSTRAINT `ck_bty_reception_operation_3` CHECK ((`phase` in (_utf8mb4'RECEIVED',_utf8mb4'RESOURCE_PENDING',_utf8mb4'ARRIVAL_PENDING',_utf8mb4'OPEN_PENDING',_utf8mb4'SUCCEEDED',_utf8mb4'REJECTED'))),
  CONSTRAINT `ck_bty_reception_operation_4` CHECK ((((`identity_kind` is null) and (`identity_ref` is null)) or ((`identity_kind` in (_utf8mb4'USER',_utf8mb4'GUEST')) and (`identity_ref` is not null) and (char_length(`identity_ref`) > 0)))),
  CONSTRAINT `ck_bty_reception_operation_5` CHECK ((((`identity_kind` is null) and (`identity_ref` is null)) or ((`identity_kind` is not null) and (`identity_kind` in (_utf8mb4'USER',_utf8mb4'GUEST')) and (`identity_ref` is not null) and (char_length(`identity_ref`) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE `bty_service_definition` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `definition_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '定义号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规格',
  `current_definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '版本',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'ACTIVE或INACTIVE',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_definition_1` (`tenant_no`,`entity_no`,`definition_no`),
  UNIQUE KEY `uk_bty_service_definition_2` (`tenant_no`,`entity_no`,`store_no`,`sku_no`),
  CONSTRAINT `ck_bty_service_definition_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_definition_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='项目执行定义头';
CREATE TABLE `bty_service_definition_version` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '版本号',
  `definition_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '定义',
  `revision_index` int NOT NULL COMMENT '序号',
  `duration_min_snapshot` int NOT NULL COMMENT '受理用商品时长快照',
  `buffer_before_min` int NOT NULL COMMENT '前缓冲',
  `buffer_after_min` int NOT NULL COMMENT '后缓冲',
  `steps_template` json NOT NULL COMMENT '含稳定step_code与顺序的步骤模板',
  `notes` json NOT NULL COMMENT '项目注意事项',
  `schema_version` int NOT NULL COMMENT '结构版本',
  `snapshot_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_definition_version_1` (`tenant_no`,`entity_no`,`definition_version_no`),
  UNIQUE KEY `uk_bty_service_definition_version_2` (`tenant_no`,`entity_no`,`definition_no`,`revision_index`),
  CONSTRAINT `ck_bty_service_definition_version_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_definition_version_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_definition_version_3` CHECK ((`duration_min_snapshot` > 0)),
  CONSTRAINT `ck_bty_service_definition_version_4` CHECK ((`revision_index` > 0)),
  CONSTRAINT `ck_bty_service_definition_version_5` CHECK ((`schema_version` > 0)),
  CONSTRAINT `ck_bty_service_definition_version_6` CHECK ((`buffer_before_min` >= 0)),
  CONSTRAINT `ck_bty_service_definition_version_7` CHECK ((`buffer_after_min` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='受理用服务规则版本';
CREATE TABLE `bty_service_execution_fence` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN',
  `created_at` datetime(3) NOT NULL,
  `created_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL,
  `updated_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL,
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
  `intent_state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `source_fence_revision` bigint NOT NULL DEFAULT '1',
  `observation_epoch` bigint NOT NULL DEFAULT '0',
  `next_retry_at` datetime(3) DEFAULT NULL,
  `observed_grant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `observed_grant_revision` bigint DEFAULT NULL,
  `observed_grant_state` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_intent_revision` bigint DEFAULT NULL,
  `suspension_manual_epoch` bigint DEFAULT NULL,
  `suspension_observation_version` bigint DEFAULT NULL,
  `suspension_observed_revision` bigint DEFAULT NULL,
  `suspension_observed_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_reason` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `suspension_proof_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `binding_json` longtext COLLATE utf8mb4_bin NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bsef_task` (`tenant_no`,`entity_no`,`task_no`),
  UNIQUE KEY `uk_bsef_unit` (`tenant_no`,`source_line_no`,`unit_ordinal`),
  UNIQUE KEY `uk_bsef_execution` (`tenant_no`,`execution_no`),
  UNIQUE KEY `uk_bsef_fence` (`tenant_no`,`fence_no`),
  KEY `idx_bsef_source` (`tenant_no`,`entity_no`,`store_no`,`source_operation_no`,`source_no`,`execution_no`),
  KEY `idx_bsef_recovery` (`tenant_no`,`intent_state`,`next_retry_at`,`id`),
  CONSTRAINT `ck_bsef_base` CHECK (((`tenant_no` = _utf8mb4'MAIN') and (`deleted` = 0) and (`version` >= 0) and (`observation_epoch` >= 0) and (`source_kind` = _utf8mb4'STORE_ORDER'))),
  CONSTRAINT `ck_bsef_binding` CHECK ((json_valid(`binding_json`) and (0 <> coalesce(((json_type(`binding_json`) = _utf8mb4'OBJECT') and (json_type(json_extract(`binding_json`,_utf8mb4'$.schema')) = _utf8mb4'STRING') and (json_unquote(json_extract(`binding_json`,_utf8mb4'$.schema')) = _utf8mb4'MANUAL_EXECUTION_V1') and (json_type(json_extract(`binding_json`,_utf8mb4'$.binding')) = _utf8mb4'OBJECT')),0)))),
  CONSTRAINT `ck_bsef_grant` CHECK ((((`observed_grant_no` is null) and (`observed_grant_revision` is null) and (`observed_grant_state` is null)) or ((`observed_grant_no` is not null) and (`observed_grant_revision` > 0) and (`observed_grant_state` in (_utf8mb4'PREPARED',_utf8mb4'SUSPEND_REQUESTED',_utf8mb4'STARTED',_utf8mb4'STARTED_SUSPENDED',_utf8mb4'RELEASING',_utf8mb4'RELEASED',_utf8mb4'FULFILLED'))))),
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
  CONSTRAINT `ck_bsef_state` CHECK ((`intent_state` in (_utf8mb4'FROZEN',_utf8mb4'EXECUTION_PENDING',_utf8mb4'PREPARED_OBSERVED',_utf8mb4'REJECTED',_utf8mb4'SUSPEND_REQUESTED'))),
  CONSTRAINT `ck_bsef_suspension` CHECK ((((`suspension_intent_revision` is null) and (`suspension_manual_epoch` is null) and (`suspension_observation_version` is null) and (`suspension_observed_revision` is null) and (`suspension_observed_hash` is null) and (`suspension_reason` is null) and (`suspension_proof_hash` is null) and (`intent_state` <> _utf8mb4'SUSPEND_REQUESTED')) or ((`suspension_intent_revision` is not null) and (`suspension_manual_epoch` is not null) and (`suspension_observation_version` is not null) and (`suspension_reason` is not null) and (`suspension_proof_hash` is not null) and (`suspension_intent_revision` > 0) and (`suspension_intent_revision` <= `source_fence_revision`) and (`suspension_manual_epoch` >= 0) and (`suspension_observation_version` >= 0) and ((`suspension_observed_revision` is null) or (`suspension_observed_revision` >= 0)) and ((`suspension_observed_hash` is null) or regexp_like(`suspension_observed_hash`,_utf8mb4'^[0-9a-f]{64}$')) and (`suspension_reason` in (_utf8mb4'SOURCE_SUSPENDED',_utf8mb4'SOURCE_REVISION_CONFLICT',_utf8mb4'SOURCE_IDENTITY_MISMATCH',_utf8mb4'SOURCE_QUANTITY_EXCEEDED',_utf8mb4'TASK_CHANGED',_utf8mb4'PERMANENT_UNIT_CONFLICT')) and regexp_like(`suspension_proof_hash`,_utf8mb4'^[0-9a-f]{64}$') and (`intent_state` = _utf8mb4'SUSPEND_REQUESTED')))),
  CONSTRAINT `ck_bsef_unit` CHECK (((`ordered_units` between 1 and 999) and (`unit_ordinal` between 1 and `ordered_units`) and (`quantity` = 1) and (`uom` = _utf8mb4'COUNT') and (`attempt_no` = 1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='Permanent beauty manual execution source fence';
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_0900_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 */ /*!50003 TRIGGER `trg_bsef_immutable` BEFORE UPDATE ON `bty_service_execution_fence` FOR EACH ROW BEGIN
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
END */;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_0900_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 */ /*!50003 TRIGGER `trg_bsef_no_delete` BEFORE DELETE ON `bty_service_execution_fence` FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution history cannot be deleted';
END */;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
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
  `observation_state` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `pending_reason` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `source_fence_revision` bigint NOT NULL,
  `observation_epoch` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bsesi_task` (`tenant_no`,`entity_no`,`task_no`),
  UNIQUE KEY `uk_bsesi_fence` (`tenant_no`,`fence_no`),
  UNIQUE KEY `uk_bsesi_execution` (`tenant_no`,`execution_no`),
  UNIQUE KEY `uk_bsesi_retention` (`tenant_no`,`retention_no`),
  CONSTRAINT `ck_bsesi_base` CHECK (((`deleted` = 0) and (`version` >= 0) and (`observation_epoch` >= 0) and (`source_fence_revision` > 0) and (`attempt_no` = 1))),
  CONSTRAINT `ck_bsesi_binding_hash` CHECK (regexp_like(`binding_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_evidence_hash` CHECK (((`evidence_hash` is null) or regexp_like(`evidence_hash`,_utf8mb4'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_evidence_json` CHECK (((`evidence_json` is null) or json_valid(`evidence_json`))),
  CONSTRAINT `ck_bsesi_evidence_pair` CHECK ((((`evidence_json` is null) and (`evidence_hash` is null) and (`evidence_observed_at` is null)) or ((`evidence_json` is not null) and (`evidence_hash` is not null) and (`evidence_observed_at` is not null)))),
  CONSTRAINT `ck_bsesi_lookup_hash` CHECK (regexp_like(`lookup_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_lookup_json` CHECK (json_valid(`lookup_json`)),
  CONSTRAINT `ck_bsesi_lookup_reference_hash` CHECK (((json_extract(`lookup_json`,_utf8mb4'$.reference.referenceHash') is not null) and (json_unquote(json_extract(`lookup_json`,_utf8mb4'$.reference.referenceHash')) = `reference_hash`))),
  CONSTRAINT `ck_bsesi_lookup_request_hash` CHECK (((json_extract(`lookup_json`,_utf8mb4'$.requestHash') is not null) and (json_unquote(json_extract(`lookup_json`,_utf8mb4'$.requestHash')) = `request_hash`))),
  CONSTRAINT `ck_bsesi_lookup_retention_no` CHECK (((json_extract(`lookup_json`,_utf8mb4'$.retentionNo') is not null) and (json_unquote(json_extract(`lookup_json`,_utf8mb4'$.retentionNo')) = `retention_no`))),
  CONSTRAINT `ck_bsesi_plan_hash` CHECK (regexp_like(`plan_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_receipt_hash` CHECK (((`receipt_hash` is null) or regexp_like(`receipt_hash`,_utf8mb4'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_receipt_json` CHECK (((`receipt_json` is null) or json_valid(`receipt_json`))),
  CONSTRAINT `ck_bsesi_receipt_pair` CHECK ((((`receipt_json` is null) and (`receipt_hash` is null) and (`receipt_observed_at` is null)) or ((`receipt_json` is not null) and (`receipt_hash` is not null) and (`receipt_observed_at` is not null)))),
  CONSTRAINT `ck_bsesi_ref_attempt_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.attemptNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.attemptNo')) = `attempt_no`))),
  CONSTRAINT `ck_bsesi_ref_binding_hash` CHECK (((json_extract(`reference_json`,_utf8mb4'$.bindingHash') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.bindingHash')) = `binding_hash`))),
  CONSTRAINT `ck_bsesi_ref_entity_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.scope.entityNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.scope.entityNo')) = `entity_no`))),
  CONSTRAINT `ck_bsesi_ref_execution_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.executionNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.executionNo')) = `execution_no`))),
  CONSTRAINT `ck_bsesi_ref_fence_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.sourceFenceNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.sourceFenceNo')) = `fence_no`))),
  CONSTRAINT `ck_bsesi_ref_plan_hash` CHECK (((json_extract(`reference_json`,_utf8mb4'$.planHash') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.planHash')) = `plan_hash`))),
  CONSTRAINT `ck_bsesi_ref_reference_hash` CHECK (((json_extract(`reference_json`,_utf8mb4'$.referenceHash') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.referenceHash')) = `reference_hash`))),
  CONSTRAINT `ck_bsesi_ref_resource_command_hash` CHECK (((json_extract(`reference_json`,_utf8mb4'$.plannedResourceCommandHash') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.plannedResourceCommandHash')) = `resource_command_hash`))),
  CONSTRAINT `ck_bsesi_ref_resource_command_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.plannedResourceCommandNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.plannedResourceCommandNo')) = `resource_command_no`))),
  CONSTRAINT `ck_bsesi_ref_source_intent_hash` CHECK (((json_extract(`reference_json`,_utf8mb4'$.sourceIntentHash') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.sourceIntentHash')) = `source_intent_hash`))),
  CONSTRAINT `ck_bsesi_ref_store_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.scope.storeNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.scope.storeNo')) = `store_no`))),
  CONSTRAINT `ck_bsesi_ref_task_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.taskNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.taskNo')) = `task_no`))),
  CONSTRAINT `ck_bsesi_ref_tenant_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.scope.tenantNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.scope.tenantNo')) = `tenant_no`))),
  CONSTRAINT `ck_bsesi_ref_work_order_no` CHECK (((json_extract(`reference_json`,_utf8mb4'$.workOrderNo') is not null) and (json_unquote(json_extract(`reference_json`,_utf8mb4'$.workOrderNo')) = `work_order_no`))),
  CONSTRAINT `ck_bsesi_reference_hash` CHECK (regexp_like(`reference_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_reference_json` CHECK (json_valid(`reference_json`)),
  CONSTRAINT `ck_bsesi_request_hash` CHECK (regexp_like(`request_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_resource_command_hash` CHECK (regexp_like(`resource_command_hash`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_retention_no` CHECK (regexp_like(`retention_no`,_utf8mb4'^[a-f0-9]{64}$')),
  CONSTRAINT `ck_bsesi_route` CHECK ((((`route_no` is null) and (`route_hash` is null)) or ((`route_no` is not null) and (`route_hash` is not null)))),
  CONSTRAINT `ck_bsesi_route_hash` CHECK (((`route_hash` is null) or regexp_like(`route_hash`,_utf8mb4'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_route_no` CHECK (((`route_no` is null) or regexp_like(`route_no`,_utf8mb4'^[a-f0-9]{64}$'))),
  CONSTRAINT `ck_bsesi_source_intent_hash` CHECK (regexp_like(`source_intent_hash`,_utf8mb4'^[a-f0-9]{64}$'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='Permanent execution stock original and observation companion';
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_0900_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 */ /*!50003 TRIGGER `trg_bsesi_immutable` BEFORE UPDATE ON `bty_service_execution_stock_intent` FOR EACH ROW BEGIN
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
END */;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_0900_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 */ /*!50003 TRIGGER `trg_bsesi_no_delete` BEFORE DELETE ON `bty_service_execution_stock_intent` FOR EACH ROW BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Manual execution history cannot be deleted';
END */;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
CREATE TABLE `bty_service_participation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `participation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '参与号',
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  `personnel_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '实际人员',
  `assignment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '有效门店任职',
  `planned_assignment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '原计划安排',
  `role_code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '技师或助理等业务角色',
  `occupation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际资源占用',
  `started_at` datetime(3) NOT NULL COMMENT '参与开始',
  `ended_at` datetime(3) DEFAULT NULL COMMENT '参与结束',
  `handover_from_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '前一参与段',
  `reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交接理由',
  `qualification_snapshot` json NOT NULL COMMENT '开工资格与规则版本',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_participation_1` (`tenant_no`,`entity_no`,`participation_no`),
  KEY `idx_bty_service_participation_1` (`tenant_no`,`entity_no`,`personnel_no`,`started_at`),
  KEY `idx_bty_service_participation_2` (`tenant_no`,`entity_no`,`task_no`,`started_at`),
  CONSTRAINT `ck_bty_service_participation_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_participation_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_participation_3` CHECK (((`ended_at` is null) or (`ended_at` >= `started_at`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='实际服务人员参与段';
CREATE TABLE `bty_service_requirement` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `requirement_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '需求号',
  `definition_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '版本',
  `role_code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '执行角色',
  `resource_type` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所需资源',
  `skill_goods_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '技能项目',
  `qty` int NOT NULL COMMENT '需求量',
  `sequence_no` int NOT NULL COMMENT '任务顺序',
  `offset_min` int NOT NULL COMMENT '相对开始偏移',
  `duration_min` int NOT NULL COMMENT '占用时长',
  `selection_rule` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '指定或任意合格',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_requirement_1` (`tenant_no`,`entity_no`,`requirement_no`),
  KEY `idx_bty_service_requirement_1` (`tenant_no`,`entity_no`,`definition_version_no`,`sequence_no`),
  CONSTRAINT `ck_bty_service_requirement_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_requirement_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_requirement_3` CHECK ((`qty` > 0)),
  CONSTRAINT `ck_bty_service_requirement_4` CHECK ((`duration_min` > 0)),
  CONSTRAINT `ck_bty_service_requirement_5` CHECK ((`sequence_no` >= 0)),
  CONSTRAINT `ck_bty_service_requirement_6` CHECK ((`offset_min` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务资源需求明细';
CREATE TABLE `bty_service_step` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `step_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '步骤号',
  `task_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  `step_code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '模板稳定步骤码',
  `sequence_no` int NOT NULL COMMENT '顺序',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'PENDING或IN_PROGRESS或DONE或SKIPPED',
  `started_at` datetime(3) DEFAULT NULL COMMENT '开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '结束',
  `result_snapshot` json DEFAULT NULL COMMENT '非敏感执行结果',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_step_1` (`tenant_no`,`entity_no`,`step_no`),
  UNIQUE KEY `uk_bty_service_step_2` (`tenant_no`,`entity_no`,`task_no`,`step_code`),
  CONSTRAINT `ck_bty_service_step_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_step_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_step_3` CHECK ((`sequence_no` >= 0)),
  CONSTRAINT `ck_bty_service_step_4` CHECK (((`finished_at` is null) or ((`started_at` is not null) and (`finished_at` >= `started_at`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='任务步骤实例';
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
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'RECEIVED或SOURCE_PENDING或BOUND或RECOVERING或REJECTED',
  `frozen_command` json NOT NULL COMMENT '受控冻结命令',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT '恢复时刻',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '安全错误码',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_submission_1` (`tenant_no`,`entity_no`,`submission_no`),
  UNIQUE KEY `uk_bty_service_submission_2` (`tenant_no`,`entity_no`,`store_no`,`action`,`request_key_hash`),
  KEY `idx_bty_service_submission_1` (`tenant_no`,`entity_no`,`status`,`next_retry_at`),
  CONSTRAINT `ck_bty_service_submission_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_submission_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='业务提交与跨域恢复意图';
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
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'PENDING等',
  `binding_revision` bigint NOT NULL COMMENT '当前来源绑定版本指针',
  `started_at` datetime(3) DEFAULT NULL COMMENT '开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '完工',
  `execution_snapshot` json NOT NULL COMMENT '冻结执行内容',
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='可独立执行服务任务';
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
  CONSTRAINT `ck_bty_source_allocation_guard_manual_domain` CHECK ((((`admission_kind` = _utf8mb4'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _utf8mb4'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _utf8mb4'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _utf8mb4'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='来源行服务分配仲裁';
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
  `state` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'UNKNOWN or READY or BLOCKED',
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
  `manual_state` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_observed_at` datetime(3) DEFAULT NULL,
  `manual_failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_revision` bigint DEFAULT NULL,
  `manual_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_verified_revision` bigint DEFAULT NULL,
  `manual_verified_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `manual_verified_lines` json DEFAULT NULL,
  `manual_verified_at` datetime(3) DEFAULT NULL,
  `manual_admission_revision` bigint DEFAULT NULL,
  `manual_admission_state` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_source_observation_1` (`tenant_no`,`entity_no`,`source_kind`,`source_no`),
  UNIQUE KEY `uk_bty_source_observation_2` (`tenant_no`,`entity_no`,`checkout_caller`,`checkout_operation_no`),
  KEY `idx_bty_source_observation_1` (`tenant_no`,`entity_no`,`store_no`,`state`),
  CONSTRAINT `ck_bty_manual_observation_domain` CHECK ((((`admission_kind` = _utf8mb4'LEGACY_FUNDED') and (`buyer_no` is not null) and (`customer_kind` is null) and (`guest_no` is null) and (`identity_revision` is null) and (`manual_epoch` is null) and (`manual_state` is null) and (`manual_observed_at` is null) and (`manual_failure_code` is null) and (`manual_revision` is null) and (`manual_hash` is null) and (`manual_verified_revision` is null) and (`manual_verified_hash` is null) and (`manual_verified_lines` is null) and (`manual_verified_at` is null) and (`manual_admission_revision` is null) and (`manual_admission_state` is null)) or ((`admission_kind` = _utf8mb4'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _utf8mb4'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _utf8mb4'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`manual_epoch` is not null) and (`manual_epoch` > 0) and (`manual_state` is not null) and (`manual_state` in (_utf8mb4'UNKNOWN',_utf8mb4'READY',_utf8mb4'BLOCKED')) and (`state` = _utf8mb4'UNKNOWN') and (`source_revision` is null) and (`source_hash` is null) and (`verified_revision` is null) and (`verified_hash` is null) and (`verified_lines` is null) and (`verified_at` is null)))),
  CONSTRAINT `ck_bty_manual_observation_pair` CHECK ((((`manual_revision` is null) and (`manual_hash` is null)) or ((`manual_revision` is not null) and (`manual_revision` > 0) and (`manual_hash` is not null) and (char_length(`manual_hash`) = 64)))),
  CONSTRAINT `ck_bty_manual_ready` CHECK (((`admission_kind` = _utf8mb4'LEGACY_FUNDED') or ((`manual_state` = _utf8mb4'READY') and (`manual_revision` is not null) and (`manual_verified_revision` is not null) and (`manual_revision` = `manual_verified_revision`) and (`manual_hash` = `manual_verified_hash`) and (`manual_observed_at` is not null) and (`manual_failure_code` is null) and (`manual_admission_revision` is not null) and (`manual_admission_revision` > 0) and (`manual_admission_state` is not null) and (`manual_admission_state` = _utf8mb4'ADMITTED')) or ((`manual_state` in (_utf8mb4'UNKNOWN',_utf8mb4'BLOCKED')) and (`manual_failure_code` is not null) and (char_length(`manual_failure_code`) > 0)))),
  CONSTRAINT `ck_bty_manual_verified_pair` CHECK ((((`manual_verified_revision` is null) and (`manual_verified_hash` is null) and (`manual_verified_lines` is null) and (`manual_verified_at` is null)) or ((`manual_verified_revision` is not null) and (`manual_verified_revision` > 0) and (`manual_verified_hash` is not null) and (char_length(`manual_verified_hash`) = 64) and (`manual_verified_lines` is not null) and (json_type(`manual_verified_lines`) = _utf8mb4'ARRAY') and (json_length(`manual_verified_lines`) > 0) and (json_length(`manual_verified_lines`) <= 20) and (`manual_verified_at` is not null) and (`manual_revision` is not null) and (`manual_verified_revision` <= `manual_revision`) and ((`manual_verified_revision` <> `manual_revision`) or (`manual_verified_hash` = `manual_hash`))))),
  CONSTRAINT `ck_bty_source_observation_1` CHECK (((`version` >= 0) and (`observation_epoch` >= 0))),
  CONSTRAINT `ck_bty_source_observation_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_source_observation_3` CHECK (((`tenant_no` = _utf8mb4'MAIN') and (`source_kind` = _utf8mb4'STORE_ORDER') and (`checkout_caller` = _utf8mb4'BEAUTY'))),
  CONSTRAINT `ck_bty_source_observation_4` CHECK ((`state` in (_utf8mb4'UNKNOWN',_utf8mb4'READY',_utf8mb4'BLOCKED'))),
  CONSTRAINT `ck_bty_source_observation_5` CHECK ((((`source_revision` is null) and (`source_hash` is null)) or ((`source_revision` is not null) and (`source_hash` is not null) and (`source_revision` > 0) and (char_length(`source_hash`) = 64)))),
  CONSTRAINT `ck_bty_source_observation_6` CHECK ((((`verified_revision` is null) and (`verified_hash` is null) and (`verified_lines` is null) and (`verified_at` is null)) or ((`verified_revision` is not null) and (`verified_hash` is not null) and (`verified_lines` is not null) and (`verified_at` is not null) and (`verified_revision` > 0) and (char_length(`verified_hash`) = 64) and (json_type(`verified_lines`) = _utf8mb4'ARRAY') and (json_length(`verified_lines`) > 0) and (json_length(`verified_lines`) <= 20)))),
  CONSTRAINT `ck_bty_source_observation_7` CHECK (((`verified_revision` is null) or ((`source_revision` is not null) and (`verified_revision` <= `source_revision`) and ((`verified_revision` <> `source_revision`) or (`verified_hash` = `source_hash`))))),
  CONSTRAINT `ck_bty_source_observation_8` CHECK ((((`state` = _utf8mb4'READY') and (`observation_epoch` > 0) and (`source_revision` is not null) and (`verified_revision` is not null) and (`source_revision` = `verified_revision`) and (`source_hash` = `verified_hash`) and (`observed_at` is not null) and (`failure_code` is null)) or ((`state` in (_utf8mb4'UNKNOWN',_utf8mb4'BLOCKED')) and (`failure_code` is not null) and (char_length(`failure_code`) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
/*!50003 SET @saved_cs_client      = @@character_set_client */ ;
/*!50003 SET @saved_cs_results     = @@character_set_results */ ;
/*!50003 SET @saved_col_connection = @@collation_connection */ ;
/*!50003 SET character_set_client  = utf8mb4 */ ;
/*!50003 SET character_set_results = utf8mb4 */ ;
/*!50003 SET collation_connection  = utf8mb4_0900_ai_ci */ ;
/*!50003 SET @saved_sql_mode       = @@sql_mode */ ;
/*!50003 SET sql_mode              = 'ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION' */ ;
DELIMITER ;;
/*!50003 CREATE*/ /*!50017 */ /*!50003 TRIGGER `trg_bty_source_observation_domain_guard` BEFORE UPDATE ON `bty_source_observation` FOR EACH ROW BEGIN
    IF OLD.admission_kind='MANUAL_OFFLINE' AND NOT (NEW.admission_kind='MANUAL_OFFLINE' AND (NEW.`id` <=> OLD.`id`) AND (NEW.`tenant_no` <=> OLD.`tenant_no`) AND (NEW.`entity_no` <=> OLD.`entity_no`) AND (NEW.`store_no` <=> OLD.`store_no`) AND (NEW.`source_kind` <=> OLD.`source_kind`) AND (NEW.`source_no` <=> OLD.`source_no`) AND (NEW.`checkout_caller` <=> OLD.`checkout_caller`) AND (NEW.`checkout_operation_no` <=> OLD.`checkout_operation_no`) AND (NEW.`order_no` <=> OLD.`order_no`) AND (NEW.`buyer_no` <=> OLD.`buyer_no`) AND (NEW.`deleted` <=> OLD.`deleted`) AND (NEW.`created_at` <=> OLD.`created_at`) AND (NEW.`created_by` <=> OLD.`created_by`) AND (NEW.`observation_epoch` <=> OLD.`observation_epoch`) AND (NEW.`state` <=> OLD.`state`) AND (NEW.`source_revision` <=> OLD.`source_revision`) AND (NEW.`source_hash` <=> OLD.`source_hash`) AND (NEW.`verified_revision` <=> OLD.`verified_revision`) AND (NEW.`verified_hash` <=> OLD.`verified_hash`) AND (NEW.`verified_lines` <=> OLD.`verified_lines`) AND (NEW.`verified_at` <=> OLD.`verified_at`) AND (NEW.`observed_at` <=> OLD.`observed_at`) AND (NEW.`failure_code` <=> OLD.`failure_code`) AND (NEW.`customer_kind` <=> OLD.`customer_kind`) AND (NEW.`guest_no` <=> OLD.`guest_no`) AND (NEW.`identity_revision` <=> OLD.`identity_revision`)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Immutable beauty manual source domain';
    END IF;
    IF OLD.admission_kind='LEGACY_FUNDED' AND NEW.admission_kind='MANUAL_OFFLINE' AND NOT (OLD.state='UNKNOWN' AND OLD.`source_revision` IS NULL AND OLD.`source_hash` IS NULL AND OLD.`verified_revision` IS NULL AND OLD.`verified_hash` IS NULL AND OLD.`verified_lines` IS NULL AND OLD.`verified_at` IS NULL AND OLD.`manual_epoch` IS NULL AND OLD.`manual_state` IS NULL AND OLD.`manual_observed_at` IS NULL AND OLD.`manual_failure_code` IS NULL AND OLD.`manual_revision` IS NULL AND OLD.`manual_hash` IS NULL AND OLD.`manual_verified_revision` IS NULL AND OLD.`manual_verified_hash` IS NULL AND OLD.`manual_verified_lines` IS NULL AND OLD.`manual_verified_at` IS NULL AND OLD.`manual_admission_revision` IS NULL AND OLD.`manual_admission_state` IS NULL AND (NEW.`id` <=> OLD.`id`) AND (NEW.`tenant_no` <=> OLD.`tenant_no`) AND (NEW.`entity_no` <=> OLD.`entity_no`) AND (NEW.`store_no` <=> OLD.`store_no`) AND (NEW.`source_kind` <=> OLD.`source_kind`) AND (NEW.`source_no` <=> OLD.`source_no`) AND (NEW.`checkout_caller` <=> OLD.`checkout_caller`) AND (NEW.`checkout_operation_no` <=> OLD.`checkout_operation_no`) AND (NEW.`order_no` <=> OLD.`order_no`) AND (NEW.`buyer_no` <=> OLD.`buyer_no`) AND (NEW.`deleted` <=> OLD.`deleted`) AND (NEW.`created_at` <=> OLD.`created_at`) AND (NEW.`created_by` <=> OLD.`created_by`) AND (NEW.`state` <=> OLD.`state`) AND (NEW.`source_revision` <=> OLD.`source_revision`) AND (NEW.`source_hash` <=> OLD.`source_hash`) AND (NEW.`verified_revision` <=> OLD.`verified_revision`) AND (NEW.`verified_hash` <=> OLD.`verified_hash`) AND (NEW.`verified_lines` <=> OLD.`verified_lines`) AND (NEW.`verified_at` <=> OLD.`verified_at`) AND (NEW.`observed_at` <=> OLD.`observed_at`) AND (NEW.`failure_code` <=> OLD.`failure_code`) AND NEW.observation_epoch=OLD.observation_epoch+1 AND NEW.customer_kind='USER' AND NEW.guest_no IS NULL AND NEW.manual_epoch=1 AND NEW.manual_state='UNKNOWN' AND NOT EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no=OLD.tenant_no AND b.entity_no=OLD.entity_no AND b.source_kind=OLD.source_kind AND b.source_no=OLD.source_no) AND NOT EXISTS (SELECT 1 FROM bty_source_allocation_guard g WHERE g.tenant_no=OLD.tenant_no AND g.entity_no=OLD.entity_no AND g.source_kind=OLD.source_kind AND g.source_no=OLD.source_no)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Ineligible beauty manual source adoption';
    END IF;
END */;;
DELIMITER ;
/*!50003 SET sql_mode              = @saved_sql_mode */ ;
/*!50003 SET character_set_client  = @saved_cs_client */ ;
/*!50003 SET character_set_results = @saved_cs_results */ ;
/*!50003 SET collation_connection  = @saved_col_connection */ ;
CREATE TABLE `bty_store_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `policy_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '政策号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `current_policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前版本',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'ACTIVE或INACTIVE',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_store_policy_1` (`tenant_no`,`entity_no`,`policy_no`),
  UNIQUE KEY `uk_bty_store_policy_2` (`tenant_no`,`entity_no`,`store_no`),
  CONSTRAINT `ck_bty_store_policy_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_store_policy_2` CHECK ((`deleted` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='美业门店政策头';
CREATE TABLE `bty_store_policy_version` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL COMMENT '创建时刻',
  `created_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` int NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `policy_version_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '版本号',
  `policy_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '政策',
  `revision_index` int NOT NULL COMMENT '版本序号',
  `booking_ahead_days` int NOT NULL COMMENT '预约窗口',
  `cancel_rule` json NOT NULL COMMENT '取消规则',
  `allowed_modes` json NOT NULL COMMENT '已获准营业模式',
  `effective_at` datetime(3) NOT NULL COMMENT '生效',
  `schema_version` int NOT NULL COMMENT '规则结构版本',
  `snapshot_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_store_policy_version_1` (`tenant_no`,`entity_no`,`policy_version_no`),
  UNIQUE KEY `uk_bty_store_policy_version_2` (`tenant_no`,`entity_no`,`policy_no`,`revision_index`),
  CONSTRAINT `ck_bty_store_policy_version_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_store_policy_version_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_store_policy_version_3` CHECK ((`revision_index` > 0)),
  CONSTRAINT `ck_bty_store_policy_version_4` CHECK ((`schema_version` > 0)),
  CONSTRAINT `ck_bty_store_policy_version_5` CHECK ((`booking_ahead_days` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='不可变政策版本';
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
  CONSTRAINT `ck_bty_trade_binding_manual_domain` CHECK ((((`admission_kind` = _utf8mb4'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_snapshot_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _utf8mb4'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _utf8mb4'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _utf8mb4'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_snapshot_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务来源行数量分配';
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
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'OPEN等',
  `scope_revision` bigint NOT NULL COMMENT '服务范围版本',
  `scope_frozen` tinyint NOT NULL COMMENT '关闭检查冻结',
  `started_at` datetime(3) DEFAULT NULL COMMENT '实际开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '范围完工',
  `closed_at` datetime(3) DEFAULT NULL COMMENT '关闭',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_1` (`tenant_no`,`entity_no`,`work_order_no`),
  UNIQUE KEY `uk_bty_work_order_2` (`tenant_no`,`entity_no`,`appointment_no`),
  KEY `idx_bty_work_order_1` (`tenant_no`,`entity_no`,`store_no`,`status`,`created_at`),
  CONSTRAINT `ck_bty_work_order_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_work_order_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_work_order_3` CHECK ((`scope_revision` >= 0)),
  CONSTRAINT `ck_bty_work_order_4` CHECK (((`finished_at` is null) or ((`started_at` is not null) and (`finished_at` >= `started_at`)))),
  CONSTRAINT `ck_bty_work_order_5` CHECK ((`scope_frozen` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='服务工单';
CREATE TABLE `bty_work_order_context` (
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
  `work_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'work_order_no',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'identity_kind',
  `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'identity_ref',
  `source_reception_operation_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'source_reception_operation_no',
  `appointment_arrangement_revision` bigint DEFAULT NULL COMMENT 'appointment_arrangement_revision',
  `frozen_scope` json NOT NULL COMMENT 'frozen_scope',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_context_1` (`tenant_no`,`entity_no`,`work_order_no`),
  KEY `idx_bty_work_order_context_1` (`tenant_no`,`entity_no`,`store_no`,`identity_kind`,`identity_ref`),
  KEY `idx_bty_work_order_context_2` (`tenant_no`,`entity_no`,`store_no`,`source_reception_operation_no`),
  CONSTRAINT `ck_bty_work_order_context_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_work_order_context_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_work_order_context_3` CHECK ((`identity_kind` in (_utf8mb4'USER',_utf8mb4'GUEST'))),
  CONSTRAINT `ck_bty_work_order_context_4` CHECK (((`appointment_arrangement_revision` is null) or (`appointment_arrangement_revision` > 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;



CREATE TABLE `bty_flyway_history` (
  `installed_rank` int NOT NULL,
  `version` varchar(50) DEFAULT NULL,
  `description` varchar(200) NOT NULL,
  `type` varchar(20) NOT NULL,
  `script` varchar(1000) NOT NULL,
  `checksum` int DEFAULT NULL,
  `installed_by` varchar(100) NOT NULL,
  `installed_on` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `execution_time` int NOT NULL,
  `success` tinyint(1) NOT NULL,
  PRIMARY KEY (`installed_rank`),
  KEY `bty_flyway_history_s_idx` (`success`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (1,'1','beauty p1 tables','SQL','V1__beauty_p1_tables.sql',-2139921768,'root','2026-11-28 21:52:55',282,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (2,'2','beauty appointment resource fence','SQL','V2__beauty_appointment_resource_fence.sql',89233043,'root','2026-11-28 21:52:55',24,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (3,'3','beauty appointment business','SQL','V3__beauty_appointment_business.sql',1761810780,'root','2026-11-28 21:52:55',39,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (4,'4','beauty appointment resource decision','SQL','V4__beauty_appointment_resource_decision.sql',-333919983,'root','2026-11-28 21:52:55',13,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (5,'5','beauty reception work order','SQL','V5__beauty_reception_work_order.sql',-1247647173,'root','2026-11-28 21:52:55',49,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (6,'6','beauty reception identity guard','SQL','V6__beauty_reception_identity_guard.sql',-996646010,'root','2026-11-28 21:52:55',30,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (7,'7','beauty appointment assignment units','SQL','V7__beauty_appointment_assignment_units.sql',-1208882332,'root','2026-11-28 21:52:55',9,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (8,'8','beauty source observation','SQL','V8__beauty_source_observation.sql',-507325468,'root','2026-11-28 21:52:55',13,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (9,'9','beauty manual source observation','SQL','V9__beauty_manual_source_observation.sql',1352387920,'root','2026-11-28 21:52:55',86,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (10,'9.1','beauty appointment work order no','SQL','V9_1__beauty_appointment_work_order_no.sql',-922105755,'root','2026-11-28 21:52:55',22,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (11,'10','beauty service execution fence','SQL','V10__beauty_service_execution_fence.sql',1472641557,'root','2026-11-28 21:52:55',71,1);
INSERT INTO `bty_flyway_history` (`installed_rank`, `version`, `description`, `type`, `script`, `checksum`, `installed_by`, `installed_on`, `execution_time`, `success`) VALUES (12,'11','beauty service execution stock intent','SQL','V11__beauty_service_execution_stock_intent.sql',-2039014345,'root','2026-11-28 21:52:56',25,1);


