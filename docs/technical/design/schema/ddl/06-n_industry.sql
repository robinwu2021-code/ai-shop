-- 行业库 n_industry：建库建表（零售域第二段定稿，ADR-068）。由 scripts/gen-retail-ddl.py 生成，不要手改。
-- 基础：ai-shop-slim 字段草案生成的 06-n_industry.sql；加上从交易库移来的 5 张与美业服务执行的 9 张（B3、A6）；
-- 餐饮（TDD-餐饮域迁移新库）：门店设备从平台库搬来，厨显订阅精简，厨房事件取代厨显事件；
-- 制作任务、占台、换台记录、订位、订位占桌、时段、容量占用、营业日历按 ADR-068 修订一、二归行业库；
-- 资源预约 rsv_* 与美业预约单 bty_appointment*（原交易库 ord_appointment*）按 ADR-068 修订三归行业库。

CREATE DATABASE IF NOT EXISTS `n_industry` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `n_industry`;

CREATE TABLE `fnb_table_area` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `area_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '桌区编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店内桌区编码',
  `name` varchar(64) NOT NULL COMMENT '桌区名称（大厅、包间、露台）',
  `sort_no` int NOT NULL COMMENT '排序',
  `status` varchar(24) NOT NULL COMMENT '状态：ACTIVE 启用、DISABLED 停用',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`area_no`),
  UNIQUE KEY `uk_food_2` (`store_no`,`code`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='区域：大厅、包间、露台';

CREATE TABLE `fnb_table` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '桌台编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `area_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属桌区编号',
  `code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店内桌台编码（如 A01）',
  `name` varchar(64) NOT NULL COMMENT '展示名称',
  `capacity` int NOT NULL COMMENT '座位数',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '对应门店交易库里可预约资源的编号',
  `sort_no` int NOT NULL COMMENT '排序',
  `status` varchar(24) NOT NULL COMMENT '启用状态：ACTIVE 启用、DISABLED 停用',
  `turnover_state` varchar(24) NOT NULL COMMENT '翻台状态：IDLE 空闲、IN_USE 用餐中、TO_CLEAN 待清台',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`table_no`),
  UNIQUE KEY `uk_food_2` (`store_no`,`code`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`area_no`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='桌台：编号、座位数、状态（空闲、用餐、待清）';

CREATE TABLE `fnb_table_occupancy` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
  `created_by` varchar(64) DEFAULT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '沿用公共填充',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '沿用公共填充',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'BaseEntity乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
  `occupancy_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用号',
  `table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '桌号',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预点单编号；先付后吃的占用没有预点单，为空',
  `source_kind` varchar(16) NOT NULL DEFAULT 'CHECK' COMMENT '谁占的：CHECK 预点单、PREPAY 先付后吃',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源编号：预点单编号，或先付的第一张批次编号',
  `seats` int NOT NULL COMMENT '占座数；先付后吃不问人数，按桌台座位数填',
  `started_at` datetime(3) NOT NULL COMMENT '开始',
  `ended_at` datetime(3) DEFAULT NULL COMMENT '结束',
  `end_reason` varchar(24) DEFAULT NULL COMMENT '结束原因：CLEARED 清台、MOVED 换桌或并桌、RELEASED 放台、EXPIRED 用餐时长到了、COMPENSATED 开台没成功；进行中为空',
  `open_prepay_table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `source_kind` = 'PREPAY' AND `ended_at` IS NULL AND `deleted` = 0 THEN `table_no` END) VIRTUAL COMMENT '自动算出：先付占用进行中时等于桌台编号；用来保证每桌只有一行',
  `resource_claim_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源仲裁号',
  `sharing_mode` varchar(16) NOT NULL DEFAULT 'EXCLUSIVE' COMMENT 'EXCLUSIVE / SHARED; occupancy arbitration mode, not a payment state',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`occupancy_no`),
  UNIQUE KEY `uk_table_occupancy_open_prepay` (`entity_no`,`open_prepay_table_no`),
  KEY `ix_table_occupancy_open` (`ended_at`,`started_at`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`table_no`,`id`),
  KEY `ix_food_ref_2` (`entity_no`,`check_no`,`id`),
  CONSTRAINT `ck_fnb_occupancy_sharing_mode` CHECK ((`sharing_mode` in (_latin1'EXCLUSIVE',_latin1'SHARED'))),
  CONSTRAINT `ck_fnb_table_occupancy_source` CHECK ((`source_kind` = 'CHECK' AND `check_no` IS NOT NULL) OR (`source_kind` = 'PREPAY' AND `check_no` IS NULL AND `source_no` IS NOT NULL)),
  CONSTRAINT `ck_fnb_table_occupancy_end` CHECK (`end_reason` IS NULL OR `ended_at` IS NOT NULL),
  CONSTRAINT `fnb_table_occupancy_chk_1` CHECK ((`seats` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='桌台占用：每占用一次一行，结束后留作历史，不删行；桌台现在的状态在 fnb_table';

CREATE TABLE `fnb_table_operation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
  `created_by` varchar(64) DEFAULT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '沿用公共填充',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '沿用公共填充',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'BaseEntity乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可恢复操作号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `kind` varchar(24) NOT NULL COMMENT 'TRANSFER / COMBINE_TABLES / SHARE_TABLE / MERGE_SERVICE / SPLIT_SERVICE / CLEAR',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源台账',
  `target_check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '目标台账',
  `request_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '幂等键',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '参数哈希',
  `expected_versions` json NOT NULL COMMENT '受控台账/桌台版本集合',
  `target_scope` json NOT NULL COMMENT '桌台/人数/座位配置，不包含资金迁移',
  `resource_operation_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源仲裁操作引用',
  `status` varchar(24) NOT NULL COMMENT 'PREPARED / CLAIMING / APPLIED / RECOVERING / FAILED',
  `reason` varchar(255) NOT NULL COMMENT '原因',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`operation_no`),
  UNIQUE KEY `uk_food_2` (`store_no`,`kind`,`request_key`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`check_no`,`id`),
  KEY `ix_food_ref_2` (`entity_no`,`target_check_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='桌台协作操作意图 Table operation';

CREATE TABLE `fnb_reservation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
  `created_by` varchar(64) DEFAULT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '沿用公共填充',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '沿用公共填充',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'BaseEntity乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
  `reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `resource_hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '共享占位号',
  `buyer_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '真实顾客',
  `contact_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '加密联系方式引用',
  `party_size` int NOT NULL COMMENT '人数',
  `start_at` datetime(3) NOT NULL COMMENT '开始',
  `end_at` datetime(3) NOT NULL COMMENT '结束',
  `status` varchar(24) NOT NULL COMMENT 'HELD/CONFIRMED/ARRIVED/CANCELLED/NO_SHOW',
  `deposit_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '核心订金引用',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '转开台结果',
  `request_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键，同一门店同一键只受理一次',
  `request_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求内容摘要，同键重放时比对',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`reservation_no`),
  UNIQUE KEY `uk_reservation_request` (`entity_no`,`store_no`,`request_key`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`check_no`,`id`),
  KEY `ix_reservation_window` (`entity_no`,`store_no`,`status`,`end_at`,`start_at`),
  CONSTRAINT `fnb_reservation_chk_1` CHECK ((`party_size` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约';

CREATE TABLE `fnb_reservation_table` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '订位编号',
  `table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '桌台编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_reservation_table` (`entity_no`,`reservation_no`,`table_no`,`deleted`),
  KEY `ix_reservation_table_conflict` (`entity_no`,`store_no`,`table_no`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='FOOD local bounded table reservation membership';

CREATE TABLE `fnb_service_slot` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `slot_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '出餐时段编号',
  `starts_at` datetime(3) NOT NULL COMMENT '开始时间',
  `ends_at` datetime(3) NOT NULL COMMENT '结束时间',
  `order_cutoff_at` datetime(3) NOT NULL COMMENT '下单截止时间',
  `dispatch_at` datetime(3) NOT NULL COMMENT '下厨时间',
  `capacity` decimal(18,6) NOT NULL COMMENT '可接数量',
  `reserved_qty` decimal(18,6) NOT NULL COMMENT '已占用数量',
  `consumed_qty` decimal(18,6) NOT NULL COMMENT '已消耗数量',
  `unit` varchar(16) NOT NULL COMMENT '数量单位',
  `status` varchar(24) NOT NULL COMMENT '状态',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_service_slot` (`slot_no`),
  KEY `ix_food_slot_schedule` (`entity_no`,`store_no`,`starts_at`),
  CONSTRAINT `fnb_service_slot_chk_1` CHECK (((`capacity` > 0) and (`reserved_qty` >= 0) and (`consumed_qty` >= 0) and ((`reserved_qty` + `consumed_qty`) <= `capacity`))),
  CONSTRAINT `fnb_service_slot_chk_2` CHECK (((`order_cutoff_at` <= `dispatch_at`) and (`dispatch_at` <= `starts_at`) and (`starts_at` < `ends_at`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='出餐时段与可接数量';

CREATE TABLE `fnb_capacity_claim` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `claim_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用编号',
  `slot_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '出餐时段编号',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用来源编号',
  `quantity` decimal(18,6) NOT NULL COMMENT '占用数量',
  `status` varchar(24) NOT NULL COMMENT '状态：RESERVED 已占用、CONSUMED 已消耗、RELEASED 已释放',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '下单批次编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_capacity_claim` (`claim_no`),
  UNIQUE KEY `uk_food_capacity_source` (`entity_no`,`store_no`,`source_no`),
  UNIQUE KEY `uk_food_capacity_batch` (`entity_no`,`store_no`,`batch_no`),
  CONSTRAINT `fnb_capacity_claim_chk_1` CHECK (((`quantity` > 0) and (`status` in (_utf8mb4'RESERVED',_utf8mb4'CONSUMED',_utf8mb4'RELEASED'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='出餐时段的数量占用';

CREATE TABLE `fnb_service_calendar` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
  `created_by` varchar(64) DEFAULT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '沿用公共填充',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '沿用公共填充',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'BaseEntity乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
  `calendar_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `local_date` date NOT NULL COMMENT '门店日期',
  `mode` varchar(16) NOT NULL COMMENT 'OPEN/CLOSED',
  `intervals` json NOT NULL COMMENT '受限营业时段数组',
  `policy_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '生效策略',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`calendar_no`),
  UNIQUE KEY `uk_food_2` (`store_no`,`local_date`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`policy_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮接单日历例外';

CREATE TABLE `fnb_station` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `station_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工位编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `name` varchar(64) NOT NULL COMMENT '工位名称',
  `station_type` varchar(24) NOT NULL COMMENT '工位类型',
  `enabled` tinyint NOT NULL COMMENT '是否启用：1 是，0 否',
  `runtime_status` varchar(24) DEFAULT NULL COMMENT '当前运行状态：RUNNING 出品中、PAUSED 暂停；空即 RUNNING（开停写在工位上，D-2）',
  `published_revision_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已发布的配置修订编号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`station_no`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`published_revision_no`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工位：热菜、凉菜、吧台、打荷，含当前运行状态';

CREATE TABLE `fnb_kitchen_ticket` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `ticket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '出品单号',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '下单批次号（一次点单），关联门店交易库到店单的点单批次',
  `kind` varchar(16) DEFAULT NULL COMMENT '出品类型：MAKE 正常制作、REMAKE 重做',
  `original_ticket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '重做时指向原出品单',
  `dispatch_at` datetime(3) DEFAULT NULL COMMENT '定时出品的计划下达时间，空为立即下达',
  `dispatch_attempts` int DEFAULT NULL COMMENT '定时下达已尝试次数',
  `last_error` varchar(64) DEFAULT NULL COMMENT '最近一次下达失败原因码',
  `status` varchar(24) DEFAULT NULL COMMENT '状态：SCHEDULED 定时待下达、QUEUED 排队中、ACTIVE 制作中、CLOSED 已完结',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `dispatch_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '下达防重键（接单事件、定时出品）',
  `next_attempt_at` datetime(3) DEFAULT NULL COMMENT '定时下达的下次尝试时刻（认领租约、失败重试），空为无待下达',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`ticket_no`),
  UNIQUE KEY `uk_kitchen_ticket_dispatch_key` (`dispatch_key`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`batch_no`,`id`),
  KEY `ix_kitchen_ticket_dispatch_due` (`next_attempt_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='出品单：一次下单拆到厨房的一张单，含定时出品';

CREATE TABLE `fnb_kitchen_task` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
  `created_by` varchar(64) DEFAULT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '沿用公共填充',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '沿用公共填充',
  `version` bigint NOT NULL DEFAULT '0' COMMENT 'BaseEntity乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务号',
  `ticket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '下达单',
  `food_line_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '菜品行',
  `component_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '套餐组件',
  `station_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工位',
  `route_version` bigint NOT NULL COMMENT '路由版本',
  `qty` decimal(18,6) NOT NULL COMMENT '目标量',
  `making_qty` decimal(18,6) NOT NULL COMMENT '制作量',
  `ready_qty` decimal(18,6) NOT NULL COMMENT '出品量',
  `served_qty` decimal(18,6) NOT NULL COMMENT '上菜量',
  `void_qty` decimal(18,6) NOT NULL COMMENT '撤销量',
  `status` varchar(24) NOT NULL COMMENT 'HELD/QUEUED/MAKING/READY/SERVED/VOIDED',
  `task_part_key` varchar(96) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '非空源行/组件稳定键',
  `task_role` varchar(16) NOT NULL COMMENT 'MAKE / ASSEMBLE / PACK',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`task_no`),
  UNIQUE KEY `uk_food_2` (`ticket_no`,`task_part_key`,`station_no`,`task_role`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`food_line_no`,`id`),
  KEY `ix_food_ref_2` (`entity_no`,`component_no`,`id`),
  KEY `ix_food_ref_3` (`entity_no`,`station_no`,`id`),
  CONSTRAINT `fnb_kitchen_task_chk_1` CHECK ((`qty` > 0)),
  CONSTRAINT `fnb_kitchen_task_chk_2` CHECK ((`making_qty` >= 0)),
  CONSTRAINT `fnb_kitchen_task_chk_3` CHECK ((`ready_qty` >= 0)),
  CONSTRAINT `fnb_kitchen_task_chk_4` CHECK ((`served_qty` >= 0)),
  CONSTRAINT `fnb_kitchen_task_chk_5` CHECK ((`void_qty` >= 0)),
  CONSTRAINT `fnb_kitchen_task_chk_6` CHECK ((`served_qty` <= `ready_qty`)),
  CONSTRAINT `fnb_kitchen_task_chk_7` CHECK ((`ready_qty` <= `qty`)),
  CONSTRAINT `fnb_kitchen_task_chk_8` CHECK ((`making_qty` <= `qty`)),
  CONSTRAINT `fnb_kitchen_task_chk_9` CHECK ((`void_qty` <= `qty`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工位制作任务';

CREATE TABLE `ind_store_device` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '设备所属主体号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '设备所在门店号',
  `device_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '设备号',
  `device_type` varchar(16) NOT NULL COMMENT '设备类型：ORDER_SCREEN 点餐屏、KDS 厨显、CALL_SCREEN 叫号屏、OFFLINE_POS 离线收银',
  `display_name` varchar(64) NOT NULL COMMENT '设备显示名，如「热菜厨显 1 号」',
  `serial_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '设备硬件序列号或厂商机身号',
  `platform` varchar(24) DEFAULT NULL COMMENT '运行平台：WINDOWS、ANDROID、LINUX、MACOS',
  `software_version` varchar(32) DEFAULT NULL COMMENT '设备上运行的软件版本',
  `status` varchar(24) NOT NULL COMMENT '设备状态：PAIRING 配对中、ACTIVE 在用、SUSPENDED 停用、REVOKED 已吊销',
  `generation` bigint NOT NULL DEFAULT '0' COMMENT '设备代数，重新配对或换机时递增',
  `credential_hash` varbinary(64) DEFAULT NULL COMMENT '设备访问凭据的哈希（设备凭据登录时用）',
  `credential_version` int DEFAULT NULL COMMENT '设备凭据版本，轮换时递增',
  `enrollment_expires_at` datetime(3) DEFAULT NULL COMMENT '配对码有效期',
  `signer_key_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '离线收银签名密钥号',
  `signer_public_key` varchar(128) DEFAULT NULL COMMENT '离线收银签名公钥',
  `signer_public_key_hash` char(64) DEFAULT NULL COMMENT '签名公钥摘要',
  `challenge_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '联网后核验挑战号',
  `challenge_expires_at` datetime(3) DEFAULT NULL COMMENT '核验挑战的过期时间',
  `write_lease_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '离线写入授权（租约）号',
  `write_lease_expires_at` datetime(3) DEFAULT NULL COMMENT '离线写入授权到期时间',
  `write_accepted_through` bigint DEFAULT NULL COMMENT '已被接收的离线单据序号上限',
  `last_seen_at` datetime(3) DEFAULT NULL COMMENT '最后在线时间',
  `revoked_at` datetime(3) DEFAULT NULL COMMENT '吊销时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_device_no` (`device_no`),
  KEY `ix_store_device_store` (`entity_no`,`store_no`,`device_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店设备：点餐屏、厨显、叫号屏、离线收银的登记与状态；屏用店员账号登录，设备在册且在用才能连';

CREATE TABLE `fnb_kds_subscription` (
  `subscription_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `device_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `actor_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `stations` varchar(4000) NOT NULL,
  `device_version` bigint NOT NULL,
  `expires_at` datetime(3) NOT NULL,
  `status` varchar(16) NOT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `requested_by` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `request_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `request_hash` varchar(64) NOT NULL,
  `revoke_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `revoke_reason` varchar(255) DEFAULT NULL,
  `revoked_by` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  PRIMARY KEY (`subscription_no`),
  UNIQUE KEY `uk_kds_grant` (`entity_no`,`store_no`,`requested_by`,`request_key`),
  KEY `ix_kds_device` (`entity_no`,`store_no`,`device_no`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `fnb_kitchen_event` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `event_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '事件编号',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '制作任务编号',
  `event_type` varchar(24) NOT NULL COMMENT '厨房动作：START 开始制作、READY 出品、SERVE 上菜、HOLD 叫停、FIRE 起菜、URGE 催菜、VOID 划菜、LOSS 损耗、HANDOVER 打包交接、MATERIAL_SUPPLEMENT 补料、MATERIAL_WASTE 废料',
  `qty` decimal(18,6) NOT NULL COMMENT '本次涉及数量',
  `ready_loss_qty` decimal(24,6) DEFAULT NULL COMMENT '损耗时其中已做好的数量；空为旧数据，整笔按成品损耗',
  `operation_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作防重键',
  `source_request_hash` varchar(64) DEFAULT NULL COMMENT '来源请求摘要，重放时比对同键异参',
  `reason` varchar(255) DEFAULT NULL COMMENT '原因（催菜、划菜、损耗）',
  `inventory_doc_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '损耗对应的库存出库凭据编号',
  `custody_snapshot` text COMMENT '打包交接时定格的原始行与接收范围',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，即动作发生时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '操作人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kitchen_event_no` (`event_no`),
  UNIQUE KEY `uk_kitchen_event_operation` (`operation_key`),
  KEY `ix_kitchen_event_task` (`entity_no`,`task_no`,`id`),
  KEY `ix_kitchen_event_audit` (`entity_no`,`created_at`,`id`),
  CONSTRAINT `fnb_kitchen_event_chk_qty` CHECK ((`qty` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='厨房事件：厨房动作的事实（开始、出品、上菜、叫停、催菜、划菜、损耗、交接），报表、耗料、日结、退货回库都读它';

CREATE TABLE `fnb_kds_voice_command` (
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `station_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工位编号',
  `command_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '语音指令编号',
  `action` varchar(16) NOT NULL COMMENT '动作',
  `status` varchar(24) NOT NULL COMMENT '状态',
  `source_version` bigint NOT NULL COMMENT '发起时工位的版本号',
  `reason` varchar(255) NOT NULL COMMENT '原因',
  `device_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '目标设备编号',
  `voice_text` varchar(128) DEFAULT NULL COMMENT '播报内容',
  `requested_by` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发起人',
  `request_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键，同一发起人同一键只受理一次',
  `request_hash` varchar(64) NOT NULL COMMENT '请求内容摘要，同键重放时比对',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `claim_actor` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '领取人',
  `lease_token` varchar(64) DEFAULT NULL COMMENT '领取令牌',
  `lease_until` datetime(3) DEFAULT NULL COMMENT '领取到期时间',
  `response_code` varchar(64) DEFAULT NULL COMMENT '设备回执码',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`command_no`),
  UNIQUE KEY `uk_kds_voice_key` (`entity_no`,`store_no`,`requested_by`,`request_key`),
  KEY `ix_kds_voice_delivery` (`entity_no`,`store_no`,`device_no`,`status`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='厨显语音指令';

CREATE TABLE `fnb_service_entitlement` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `entitlement_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '人头权益编号',
  `entitlement_kind` varchar(16) DEFAULT NULL COMMENT '权益类型：ITEM 限量单品、BUFFET 自助放题',
  `form_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属到店单号（门店交易库）',
  `attendee_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '到店单内的就餐人编号',
  `person_class` varchar(16) DEFAULT NULL COMMENT '人群类别：ADULT 成人、CHILD 儿童、OTHER 其他',
  `persons` int NOT NULL DEFAULT '0' COMMENT '放题权益覆盖的人数',
  `goods_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '可吃的商品编号',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '可吃的 SKU 编号',
  `menu_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '对应的菜单项编号',
  `unit` varchar(16) DEFAULT NULL COMMENT '计量单位',
  `granted_qty` decimal(24,6) NOT NULL DEFAULT '0.000000' COMMENT '可点数量上限',
  `consumed_qty` decimal(24,6) NOT NULL DEFAULT '0.000000' COMMENT '已点数量',
  `valid_from` datetime(3) DEFAULT NULL COMMENT '开始可用时间（入场时间）',
  `valid_until` datetime(3) DEFAULT NULL COMMENT '截止时间',
  `rule_snapshot` json DEFAULT NULL COMMENT '放题频控、宽限与超时费用规则快照',
  `status` varchar(24) DEFAULT NULL COMMENT '状态：ACTIVE 可用、EXPIRED 已到期、CLOSED 已关闭',
  `owner_snapshot` longtext COMMENT '权益归属快照（就餐人、席位）',
  `quote_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '产生该权益的报价编号',
  `quote_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '报价内容摘要，核对权益与报价一致',
  `source_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源内容摘要',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fnb_service_entitlement_attendee` (`entity_no`,`store_no`,`form_no`,`attendee_no`,`sku_no`),
  UNIQUE KEY `uk_fnb_service_entitlement_no` (`entitlement_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='人头权益：每人可以吃什么、限几份、到几点';

CREATE TABLE `fnb_service_entitlement_event` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `event_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '消耗事件编号',
  `form_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '到店单号',
  `entitlement_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '扣在哪项人头权益上',
  `event_kind` varchar(16) NOT NULL COMMENT '事件类型：CONSUME 消耗、RESTORE 退回（退菜）、ADJUST 人工调整',
  `quantity` decimal(24,6) NOT NULL COMMENT '本次数量',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '点单批次号',
  `food_line_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '对应的点菜行编号（门店交易库）',
  `quote_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '计价报价编号',
  `quote_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '报价内容摘要',
  `evidence_snapshot` longtext NOT NULL COMMENT '消耗依据快照',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人编号',
  `reason` varchar(255) NOT NULL COMMENT '调整或退回原因',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fnb_service_entitlement_event_no` (`event_no`),
  UNIQUE KEY `uk_fnb_service_entitlement_original_line` (`entity_no`,`store_no`,`event_kind`,`batch_no`,`food_line_no`),
  KEY `ix_fnb_service_entitlement_form` (`entity_no`,`store_no`,`form_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='权益消耗事件：每次点了多少，扣在哪项权益上';

CREATE TABLE `fnb_course` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `course_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '道次编号',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属台账（到店单）号',
  `name` varchar(64) NOT NULL COMMENT '道次名（前菜、主菜、甜品）',
  `sequence_no` int NOT NULL COMMENT '上菜顺序',
  `status` varchar(24) NOT NULL COMMENT '状态：HELD 暂缓、FIRED 已起菜、CLOSED 已上齐',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`course_no`),
  UNIQUE KEY `uk_food_2` (`check_no`,`sequence_no`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='上菜道次：前菜、主菜、甜品，控制上菜顺序';

CREATE TABLE `fnb_banquet_attendance_confirmation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `form_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '到店单号',
  `confirmation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '到场确认编号',
  `plan_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '宴会方案编号',
  `form_version` bigint NOT NULL COMMENT '确认时到店单的版本',
  `actual_persons` int NOT NULL COMMENT '实到人数',
  `roster_snapshot` longtext NOT NULL COMMENT '到场名单快照',
  `roster_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '名单内容摘要',
  `quote_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '据实到人数重算的结算报价编号',
  `quote_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '报价内容摘要',
  `quote_snapshot` longtext NOT NULL COMMENT '结算报价快照',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '确认人编号',
  `reason` varchar(255) NOT NULL COMMENT '确认或调整说明',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fnb_banquet_attendance_no` (`confirmation_no`),
  UNIQUE KEY `uk_fnb_banquet_attendance_plan` (`entity_no`,`store_no`,`form_no`,`plan_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='宴会到场确认：实到人数与名单，结算依据';

CREATE TABLE `ind_store_policy` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属主体编号',
  `policy_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '策略编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `industry_code` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '行业：FNB 餐饮、BEAUTY 美业',
  `timezone` varchar(32) DEFAULT NULL COMMENT '门店 IANA 时区',
  `cutover_minute` int DEFAULT NULL COMMENT '营业日切点（距零点的分钟数）',
  `pay_policy` varchar(16) DEFAULT NULL COMMENT '付款方式：PREPAY 先付后吃、POSTPAY 先吃后付（餐饮）',
  `capabilities` json DEFAULT NULL COMMENT '门店开启的行业能力码集合',
  `current_policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当前生效的策略修订号，指向 ind_config_revision',
  `status` varchar(24) DEFAULT NULL COMMENT '状态：ACTIVE 启用、INACTIVE 停用',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_store_policy_1` (`tenant_no`,`entity_no`,`policy_no`),
  UNIQUE KEY `uk_ind_store_policy_store_industry` (`tenant_no`,`entity_no`,`store_no`,`industry_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店的行业经营策略：餐饮的切日与先付后付，美业的可约天数与取消规则。两个行业共用';

CREATE TABLE `ind_config_revision` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属主体编号',
  `policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '修订编号',
  `config_kind` varchar(24) DEFAULT NULL COMMENT '配置类型：STORE_POLICY 门店经营策略、STATION 工位路由、BANQUET_PLAN 宴会方案、MENU 菜单、BUNDLE 套餐、OPTION_GROUP 选项组、MODIFIER 加料',
  `policy_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '被修订的配置编号（策略号、工位号、宴会方案号等，按配置类型解释）',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `revision_index` int DEFAULT NULL COMMENT '同一配置内单调递增的修订序号',
  `previous_revision_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '上一修订编号',
  `booking_ahead_days` int DEFAULT NULL COMMENT '美业门店可提前预约天数',
  `cancel_rule` json DEFAULT NULL COMMENT '美业预约取消规则',
  `allowed_modes` json DEFAULT NULL COMMENT '已获准的营业模式集合',
  `definition_snapshot` json DEFAULT NULL COMMENT '本修订的完整配置内容（工位路由、宴会方案、餐饮策略设置等）',
  `scope_store_nos` json DEFAULT NULL COMMENT '本修订适用的门店集合（主体级配置）',
  `schema_version` int DEFAULT NULL COMMENT '配置内容结构版本',
  `snapshot_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '配置内容摘要',
  `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同主体同门店同配置类型同一键只受理一次（防重，取代 n_common 统一防重）；不用此防重的写入为空',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规范化请求体摘要：同键不同请求体判冲突',
  `effective_at` datetime(3) DEFAULT NULL COMMENT '计划生效时间',
  `status` varchar(24) DEFAULT NULL COMMENT '状态：SCHEDULED 待生效、EFFECTIVE 已生效、CANCELLED 已取消',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '修订人编号',
  `reason` varchar(255) DEFAULT NULL COMMENT '修订原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_store_policy_version_1` (`tenant_no`,`entity_no`,`policy_version_no`),
  UNIQUE KEY `uk_bty_store_policy_version_2` (`tenant_no`,`entity_no`,`policy_no`,`revision_index`),
  UNIQUE KEY `uk_ind_config_revision_request` (`tenant_no`,`entity_no`,`store_no`,`config_kind`,`request_key_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='行业配置的修订：门店经营策略、工位路由、宴会方案的版本';

CREATE TABLE `bty_service_aftersale` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `aftersale_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '售后号，业务唯一',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务工单编号',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提售后的那一项服务任务',
  `store_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '要退款的零售门店订单号；补做为空',
  `handling` varchar(24) NOT NULL COMMENT '处理方式：REFUND 退款、REDO 补做',
  `reason` varchar(200) NOT NULL COMMENT '申请原因，只给店里看',
  `images` json NOT NULL COMMENT '照片的素材键数组，没有为 []',
  `status` varchar(24) NOT NULL COMMENT '进度：APPLIED 已申请、REFUNDING 退款中、REFUND_FAILED 没退成、REFUNDED 已退、REDO_PENDING 待补做、REDO_DONE 已补做、CLOSED 不再处理；谁批的、为什么没批看审批单',
  `currency` char(3) DEFAULT NULL COMMENT '币种；补做为空',
  `applied_amount` bigint NOT NULL DEFAULT '0' COMMENT '申请退的金额，最小货币单位',
  `refund_amount` bigint NOT NULL DEFAULT '0' COMMENT '同意退的金额，最小货币单位；还没批准为 0',
  `refunded_amount` bigint NOT NULL DEFAULT '0' COMMENT '实际已退的金额，最小货币单位',
  `refund_basis` varchar(24) DEFAULT NULL COMMENT '怎么向零售退：AMOUNT 按金额、LINE 按份（开了工一点没做）',
  `refund_attempt` int NOT NULL DEFAULT '0' COMMENT '第几次向零售退款；与售后号一起组成退款请求键',
  `refund_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次的零售退款号；还没得到答复为空',
  `failure_code` varchar(64) DEFAULT NULL COMMENT '最近一次没退成的原因码',
  `close_reason` varchar(200) DEFAULT NULL COMMENT '没退成之后不再处理的原因，给申请人看；没批的原因看审批单',
  `checked_at` datetime(3) DEFAULT NULL COMMENT '最近一次查看退款结果的时刻（UTC），恢复任务按它挑',
  `redone_at` datetime(3) DEFAULT NULL COMMENT '补做完成的时刻（UTC）',
  `redone_by` varchar(64) DEFAULT NULL COMMENT '点「已补做」的人',
  `redo_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '补做排的那笔预约，这笔预约的原项目不收钱；没排过为空，重排时改成新的一笔',
  `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '申请的请求键摘要',
  `payload_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '申请的参数摘要',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '申请人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 否 / 1 是',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_aftersale_no` (`tenant_no`,`entity_no`,`aftersale_no`),
  UNIQUE KEY `uk_bty_service_aftersale_request` (`tenant_no`,`entity_no`,`store_no`,`request_key_hash`),
  UNIQUE KEY `uk_bty_service_aftersale_redo` (`tenant_no`,`entity_no`,`redo_appointment_no`),
  KEY `idx_bty_service_aftersale_store` (`tenant_no`,`entity_no`,`store_no`,`status`,`id`),
  KEY `idx_bty_service_aftersale_task` (`tenant_no`,`entity_no`,`work_order_no`,`task_no`),
  KEY `idx_bty_service_aftersale_due` (`tenant_no`,`status`,`checked_at`),
  CONSTRAINT `ck_bty_service_aftersale_amount` CHECK (((`applied_amount` >= 0) and (`refund_amount` >= 0) and (`refunded_amount` between 0 and `refund_amount`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='美业服务售后：对做过的一项服务退款或补做的申请与进度';

CREATE TABLE `bty_service_step` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `step_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '步骤编号',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属服务任务编号（一个项目的执行）',
  `step_code` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '服务模板里的稳定步骤码（洗、剪、染、吹）',
  `sequence_no` int NOT NULL COMMENT '步骤顺序',
  `status` varchar(24) NOT NULL COMMENT '状态：PENDING 待开始、DOING 进行中、DONE 完成、SKIPPED 跳过',
  `started_at` datetime(3) DEFAULT NULL COMMENT '开始时间',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '结束时间',
  `result_snapshot` json NULL COMMENT '非敏感的执行结果（如色号、时长）',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_step_1` (`tenant_no`, `entity_no`, `step_no`),
  UNIQUE KEY `uk_bty_service_step_2` (`tenant_no`, `entity_no`, `task_no`, `step_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务步骤：一个项目的分步进度（洗、剪、染、吹）';

CREATE TABLE `ind_assignment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `assignment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '指派编号',
  `target_type` varchar(24) DEFAULT NULL COMMENT '指派对象类型：VISIT 到店单、ITEM 订单行、UNIT 履约单元、APPOINTMENT_ITEM 预约项目行、TASK 美业服务任务',
  `target_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '指派对象编号',
  `assignment_kind` varchar(16) DEFAULT NULL COMMENT '指派性质：PLANNED 预约计划安排、ACTUAL 实际服务、RESPONSIBLE 负责人（如看台服务员）',
  `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '负责人员编号；资源池安排时可暂空',
  `role_code` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '业务角色：TECHNICIAN 技师、ASSISTANT 助理、WAITER 服务员、GUIDE 导购',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '使用的资源（房间、床位、工位）编号',
  `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源占用编号',
  `appointment_revision` bigint DEFAULT NULL COMMENT '对应的预约修订版本（计划安排时）',
  `planned_start_at` datetime(3) DEFAULT NULL COMMENT '计划开始时间',
  `planned_end_at` datetime(3) DEFAULT NULL COMMENT '计划结束时间',
  `started_at` datetime(3) DEFAULT NULL COMMENT '实际开始负责时间',
  `ended_at` datetime(3) DEFAULT NULL COMMENT '实际结束负责时间；空表示仍在负责',
  `previous_assignment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交接时被替换的上一条指派编号',
  `handover_reason` varchar(255) DEFAULT NULL COMMENT '交接原因',
  `status` varchar(24) DEFAULT NULL COMMENT '状态：PENDING 待接收、ACTIVE 生效、ENDED 已结束、REJECTED 交接被拒、CANCELLED 已取消',
  `skill_snapshot` json DEFAULT NULL COMMENT '资格匹配依据快照（技能、等级、规则版本）',
  `designated` tinyint DEFAULT NULL COMMENT '是否顾客指定：1 是、0 否（影响提成）',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常、1 已删除',
  `employment_assignment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '人员当时有效的门店任职号（美业服务参与）',
  `planned_assignment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '对应的预约计划安排号（美业服务参与）',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `handover_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交接单号：同一次交接的各条指派',
  `source_hash` char(64) DEFAULT NULL COMMENT '发起交接时对象的来源摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ind_assignment_assignment_n` (`assignment_no`),
  KEY `idx_ind_assignment_target_type_target_no` (`target_type`,`target_no`),
  KEY `idx_ind_assignment_entity_no_store_no_planned_star` (`entity_no`,`store_no`,`planned_start_at`),
  KEY `ix_ind_assignment_handover` (`entity_no`,`handover_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='人员指派与交接：谁在负责这张到店单、这个服务任务；美业服务参与、餐饮服务交接与责任都记在这里，交接就是换一条';

CREATE TABLE `ind_guest_registration` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记所属门店',
  `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '散客号，对外标识',
  `display_name` varchar(80) DEFAULT NULL COMMENT '散客自报的称呼',
  `contact_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '联系方式密文（AES-GCM），不存明文',
  `claim_token_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领令牌的摘要，认领时比对',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：REGISTERED 已登记、CLAIMED 已认领',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人编号',
  `actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '登记人账号类型：MCH 商户账号、USR 平台账号',
  `claimed_user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '认领到的账号；未认领为空',
  `claimed_at` datetime(3) DEFAULT NULL COMMENT '认领时间；未认领为空',
  `claim_actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员编号；未认领为空',
  `claim_actor_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办认领的店员账号类型；未认领为空',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '登记时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '登记版本：已登记为 1，已认领为 2',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常、1 已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ind_guest_registration_no` (`tenant_no`,`guest_no`),
  KEY `idx_ind_guest_registration_claim` (`tenant_no`,`claimed_user_no`,`status`,`entity_no`,`store_no`,`guest_no`),
  CONSTRAINT `ck_ind_guest_registration_status` CHECK (
    (`status` = 'REGISTERED' AND `version` = 1 AND `claimed_user_no` IS NULL AND `claimed_at` IS NULL
      AND `claim_actor_no` IS NULL AND `claim_actor_kind` IS NULL)
    OR (`status` = 'CLAIMED' AND `version` = 2 AND `claimed_user_no` IS NOT NULL AND `claimed_at` IS NOT NULL
      AND `claim_actor_no` IS NOT NULL AND `claim_actor_kind` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='散客登记与一次性认领';

CREATE TABLE `fnb_queue_ticket` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `ticket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '排队号单据编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `business_date` date NOT NULL COMMENT '取号营业日',
  `party_size` int NOT NULL COMMENT '人数',
  `contact_ref` varchar(64) DEFAULT NULL COMMENT '联系方式的加密存储引用，不存明文',
  `status` varchar(24) NOT NULL COMMENT '状态：WAITING 等待中、CALLED 已叫号、SEATING 入座中、SEATED 已入座、CANCELLED 已取消、NO_SHOW 过号',
  `called_at` datetime(3) DEFAULT NULL COMMENT '实际叫号时间',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '入座后生成的到店单号',
  `seat_request` json DEFAULT NULL COMMENT '入座时的开台请求快照（桌台、人数等）',
  `seat_actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '办理入座的员工编号',
  `queue_category` varchar(16) DEFAULT NULL COMMENT '队列类别：按桌型/人数段或服务项目区分，如 SMALL 小桌、LARGE 大桌、VIP',
  `display_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '叫号显示号，如 A023',
  `user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '线上取号顾客的用户编号；现场取号为空',
  `source` varchar(16) DEFAULT NULL COMMENT '取号方式：ONSITE 现场取号、ONLINE 线上取号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `request_key` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '取号请求防重键',
  `request_hash` char(64) DEFAULT NULL COMMENT '取号请求摘要',
  `seat_request_hash` char(64) DEFAULT NULL COMMENT '入座请求摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`ticket_no`),
  UNIQUE KEY `uk_queue_ticket_display` (`entity_no`,`store_no`,`business_date`,`display_no`),
  UNIQUE KEY `uk_queue_ticket_request` (`entity_no`,`store_no`,`request_key`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`check_no`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='排队号：取号、叫号、过号，入座后关联到店单';

CREATE TABLE `fnb_custody` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `custody_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '寄存单号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `owner_ref` varchar(64) NOT NULL COMMENT '寄存顾客的引用（会员编号等）',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '寄存物品的 SKU 编号',
  `goods_name` varchar(255) DEFAULT NULL COMMENT '寄存物品名称快照',
  `custody_kind` varchar(16) DEFAULT NULL COMMENT '寄存类型：WINE 存酒、PRODUCT 客装产品、TREATMENT 疗程用品',
  `unit` varchar(16) NOT NULL COMMENT '单位（瓶、毫升、支）',
  `deposited_qty` decimal(18,6) NOT NULL DEFAULT '0.000000' COMMENT '存入总量',
  `remaining_qty` decimal(18,6) NOT NULL COMMENT '剩余量',
  `expires_at` datetime(3) NOT NULL COMMENT '到期时间',
  `status` varchar(24) NOT NULL COMMENT '状态：ACTIVE 寄存中、CLOSED 已取完或已过期处理',
  `source_sub_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '产生寄存的商家订单号（未喝完的酒、未用完的疗程）',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注（存放位置、标记）',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`custody_no`),
  KEY `idx_fnb_bottle_owner` (`tenant_no`,`entity_no`,`store_no`,`owner_ref`,`id`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_store` (`entity_no`,`store_no`,`updated_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='顾客寄存：存了什么、剩多少、何时过期';

CREATE TABLE `fnb_custody_movement` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `movement_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '寄存流水编号',
  `custody_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '所属寄存单号',
  `action` varchar(24) DEFAULT NULL COMMENT '变动类型：DEPOSIT 存入、WITHDRAW 取用、EXPIRE 过期处理、LOSS 损耗、ADJUST 盘点调整',
  `quantity` decimal(20,6) NOT NULL DEFAULT '0.000000' COMMENT '变动数量（正数）',
  `remaining_qty` decimal(20,6) NOT NULL DEFAULT '0.000000' COMMENT '变动后剩余量',
  `unit` varchar(16) DEFAULT NULL COMMENT '单位',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '经办员工编号',
  `recipient_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '取用人编号（代取时与寄存人不同）',
  `reason` varchar(255) DEFAULT NULL COMMENT '变动原因',
  `original_receipt_ref` varchar(128) DEFAULT NULL COMMENT '取用凭据引用（签字、照片）',
  `result_snapshot` longtext COMMENT '变动结果快照',
  `visit_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '取用时所在的到店单号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `key_hash` varchar(64) NOT NULL COMMENT '寄存动作防重键摘要',
  `request_hash` varchar(64) NOT NULL COMMENT '寄存动作请求摘要',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fnb_bottle_movement_no` (`movement_no`),
  UNIQUE KEY `uk_custody_movement_key` (`tenant_no`,`entity_no`,`store_no`,`key_hash`),
  KEY `idx_fnb_bottle_movement_owner` (`tenant_no`,`entity_no`,`store_no`,`custody_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='寄存流水：存入、取用、过期处理';

CREATE TABLE `ind_commission_rule` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用门店编号；空表示主体下所有门店',
  `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '提成规则编号：同一规则的各版共用',
  `version_no` bigint DEFAULT NULL COMMENT '版本号，同一规则内递增',
  `status` varchar(24) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、ACTIVE 生效、DISABLED 停用',
  `effective_from` datetime(3) DEFAULT NULL COMMENT '生效开始时间',
  `effective_to` datetime(3) DEFAULT NULL COMMENT '生效结束时间；空表示长期',
  `name` varchar(128) DEFAULT NULL COMMENT '规则名称',
  `industry_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用行业：RETAIL、FOOD、BEAUTY',
  `role_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用角色：GUIDE 导购、WAITER 服务员、TECHNICIAN 技师、ASSISTANT 助理',
  `target_scope` varchar(16) DEFAULT NULL COMMENT '适用商品范围：ALL 全部、CATEGORY 类目、GOODS 商品、SKU 规格、CARD 售卡',
  `target_refs` json NULL COMMENT '范围内的类目/商品/SKU 编号列表',
  `basis` varchar(16) DEFAULT NULL COMMENT '计算基数：SALE_AMOUNT 成交额、PAID_AMOUNT 实收额、QUANTITY 件数、SERVICE_COUNT 服务次数',
  `calc_mode` varchar(16) DEFAULT NULL COMMENT '计算方式：RATE 按比例、FIXED 固定额、TIERED 阶梯',
  `rate_bp` int DEFAULT NULL COMMENT '提成比例（万分比），按比例时用',
  `fixed_minor` bigint NOT NULL DEFAULT 0 COMMENT '每单位固定提成（分），固定额时用',
  `currency` char(3) DEFAULT NULL COMMENT '币种',
  `tiers` json NULL COMMENT '阶梯定义：各档门槛与比例/金额',
  `designated_bonus_bp` int DEFAULT NULL COMMENT '顾客指定时的额外加成（万分比）',
  `priority` int DEFAULT NULL COMMENT '多条规则同时命中时的优先级，数值大者优先',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ind_commission_rule_rule_no_version_no` (`rule_no`, `version_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='提成规则：按什么算、多少；每行一版，带生效起止，提成按当时那一版算。提成在行业库计提，不进账务结算库（只管支付收款）';

CREATE TABLE `bty_reception_operation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '接待操作编号',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人编号',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人所在的登录端',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人账号类型',
  `endpoint` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '受理的接口编号，如 BAPI-032',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '动作：CHECK_IN 到店签到、RECEIVE_WALK_IN 直客接待、OPEN_WORK_ORDER 开工单、RECEPTION_EXCEPTION 接待异常处理、REGISTER_GUEST 散客登记、CLAIM_GUEST 临客认领',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键摘要，同一操作人同一接口同一键只受理一次',
  `request_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求内容摘要，同键重放时比对',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；没有预约的为空',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '开出的工单号；还没开单为空',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客身份类型：USER 会员、GUEST 临客',
  `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客身份引用：用户号或临客号',
  `phase` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '阶段：RECEIVED 已受理、TO_BOOK 待占资源、TO_ARRIVE 待标到店、TO_OPEN 待开单、SUCCEEDED 成功、REJECTED 拒绝',
  `appointment_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '推进预约时的预约操作编号',
  `derived_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '推进后续步骤用的派生请求键摘要',
  `frozen_payload` json NOT NULL COMMENT '受理时冻结的请求内容，恢复时按它继续',
  `result` json DEFAULT NULL COMMENT '成功后的结果，重放时原样返回',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT '下次重试时间',
  `lease_until` datetime(3) DEFAULT NULL COMMENT '恢复任务的租约到期时间',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '失败原因码',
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='接待操作：到店签到、直客开单的一次受理（防重、阶段推进、恢复租约）';

CREATE TABLE `bty_work_order` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来自哪张预约；不经预约开的工单为空。唯一键只约束有预约的行',
  `customer_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可信客户',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：OPEN 已开单、IN_SERVICE 服务中、FINISHED 服务完成（范围已冻结）、CLOSED 已关单、VOIDED 已作废',
  `scope_revision` bigint NOT NULL COMMENT '服务范围版本',
  `scope_frozen` tinyint NOT NULL COMMENT '关闭检查冻结',
  `started_at` datetime(3) DEFAULT NULL COMMENT '实际开始',
  `finished_at` datetime(3) DEFAULT NULL COMMENT '范围完工',
  `closed_at` datetime(3) DEFAULT NULL COMMENT '关闭',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '开单时的顾客身份类型：USER 会员、GUEST 临客',
  `identity_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '开单时的顾客身份引用：用户号或临客号',
  `source_reception_operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '开出本工单的接待操作编号',
  `appointment_arrangement_revision` bigint DEFAULT NULL COMMENT '开单时的预约安排版本；没有预约的为空',
  `frozen_scope` json NULL COMMENT '开单时冻结的服务范围',
  `action_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的幂等键摘要：同键重放按它核对，不另建防重表',
  `action_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次关单的参数摘要',
  `goods` json DEFAULT NULL COMMENT '随单买的商品：[{lineRef 订单行标识, skuNo, quantity}]；没有为空。名称、价格、库存都看零售',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_1` (`tenant_no`,`entity_no`,`work_order_no`),
  UNIQUE KEY `uk_bty_work_order_2` (`tenant_no`,`entity_no`,`appointment_no`),
  KEY `idx_bty_work_order_1` (`tenant_no`,`entity_no`,`store_no`,`status`,`created_at`),
  CONSTRAINT `ck_bty_work_order_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_work_order_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_work_order_3` CHECK ((`scope_revision` >= 0)),
  CONSTRAINT `ck_bty_work_order_4` CHECK (((`finished_at` is null) or ((`started_at` is not null) and (`finished_at` >= `started_at`)))),
  CONSTRAINT `ck_bty_work_order_5` CHECK ((`scope_frozen` in (0,1)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务工单（一对一并入原工单上下文 bty_work_order_context）';

CREATE TABLE `bty_service_task` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务号',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工单',
  `scope_revision` bigint NOT NULL COMMENT '创建范围版本',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规格',
  `definition_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '规则',
  `appointment_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约项目行',
  `qty` decimal(18,6) NOT NULL COMMENT '承诺数量',
  `done_qty` decimal(18,6) NOT NULL COMMENT '已做',
  `voided_qty` decimal(18,6) NOT NULL COMMENT '合法未做撤销',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '单位',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '状态：PENDING 待开工、IN_SERVICE 服务中、PAUSED 已暂停、DONE 已完工、VOIDED 已作废',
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务任务：工单里可独立执行的一项服务';

CREATE TABLE `bty_service_submission` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `submission_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '提交号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '工单',
  `action` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'OPEN或ADD或BIND等',
  `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '幂等键摘要',
  `payload_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '参数摘要',
  `status` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT 'RECEIVED或TO_SOURCE或BOUND或RECOVERING或REJECTED或ACCEPTED',
  `frozen_command` json NOT NULL COMMENT '受控冻结命令',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT '恢复时刻',
  `failure_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '安全错误码',
  `store_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售门店订单号（STORE_SALE、APPOINTMENT_PREPAY 送审）',
  `trade_state` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交易进度：PLACING|UNKNOWN|REJECTED|AWAITING_PAYMENT|CANCELLING|PAID|CANCELLED|REFUNDED',
  `trade_paid_amount` bigint DEFAULT NULL COMMENT '零售已收金额，最小货币单位（观察值，不是资金事实）；不经零售订单的旧送审为空',
  `trade_observed_at` datetime(3) DEFAULT NULL COMMENT '最近一次观察零售订单的时刻',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约号（APPOINTMENT_PREPAY 送审，此时 work_order_no 可为空）',
  `quote_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单号；重放建单必须带原试算单',
  `quote_digest` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售试算单的确认摘要',
  `quote_expires_at` datetime(3) DEFAULT NULL COMMENT '试算单到期时刻（UTC）；过期后零售不会再按它建单',
  `pay_group_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售支付组号；有值表示按试算建的单，完工要记履约',
  `fulfilled_qty` decimal(20,6) DEFAULT NULL COMMENT '已向零售记到的累计完成份数；小于已完工份数就要补记',
  `fulfilled_version` bigint DEFAULT NULL COMMENT '最近一次报履约后的零售子单版本；零售现在的版本与它不同（部分退款等）就要重报，让零售再判能否完成',
  `fulfilled_at` datetime(3) DEFAULT NULL COMMENT '零售订单已完成或已终结的时刻（UTC）；有值就不再记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_service_submission_1` (`tenant_no`,`entity_no`,`submission_no`),
  UNIQUE KEY `uk_bty_service_submission_2` (`tenant_no`,`entity_no`,`store_no`,`action`,`request_key_hash`),
  KEY `idx_bty_service_submission_1` (`tenant_no`,`entity_no`,`status`,`next_retry_at`),
  KEY `idx_bty_service_submission_store_order` (`tenant_no`,`entity_no`,`store_order_no`),
  KEY `idx_bty_service_submission_appointment` (`tenant_no`,`entity_no`,`appointment_no`),
  KEY `idx_bty_service_submission_fulfillment` (`tenant_no`,`trade_state`,`fulfilled_at`,`trade_observed_at`),
  KEY `idx_bty_submission_prepay` (`tenant_no`,`work_order_no`,`action`,`trade_state`,`trade_observed_at`),
  CONSTRAINT `ck_bty_service_submission_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_service_submission_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_service_submission_trade` CHECK (((`trade_state` is null) or (`trade_state` in (_latin1'PLACING',_latin1'UNKNOWN',_latin1'REJECTED',_latin1'AWAITING_PAYMENT',_latin1'CANCELLING',_latin1'PAID',_latin1'CANCELLED',_latin1'REFUNDED'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务提交：工单结账提交与跨域恢复意图';

CREATE TABLE `bty_trade_binding` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `binding_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '绑定号',
  `submission_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '拥有此分配的提交',
  `task_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '任务',
  `binding_revision` bigint NOT NULL COMMENT '绑定版本',
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源类型：STORE_ORDER 零售门店订单',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '类型化源业务号',
  `source_line_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '稳定源行引用',
  `qty` decimal(18,6) NOT NULL COMMENT '分配数量',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '单位',
  `guard_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源行数量仲裁',
  `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '准入方式：STORE_SALE 零售门店订单',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_trade_binding_1` (`tenant_no`,`entity_no`,`binding_no`),
  UNIQUE KEY `uk_bty_trade_binding_2` (`tenant_no`,`entity_no`,`task_no`,`binding_revision`,`source_kind`,`source_no`,`source_line_ref`),
  KEY `idx_bty_trade_binding_1` (`tenant_no`,`entity_no`,`source_kind`,`source_no`,`source_line_ref`),
  KEY `idx_bty_binding_submission` (`tenant_no`,`entity_no`,`submission_no`),
  CONSTRAINT `ck_bty_trade_binding_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_trade_binding_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_trade_binding_3` CHECK ((`qty` > 0)),
  CONSTRAINT `ck_bty_trade_binding_4` CHECK ((`binding_revision` >= 0)),
  CONSTRAINT `ck_bty_trade_binding_admission` CHECK (((`admission_kind` = 'STORE_SALE') and (`source_kind` = 'STORE_ORDER')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='交易绑定：服务任务与交易来源行的数量分配';

CREATE TABLE `bty_source_allocation_guard` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `guard_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '仲裁号',
  `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源类型：STORE_ORDER 零售门店订单',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源业务号',
  `source_line_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '稳定来源行',
  `source_qty` decimal(18,6) NOT NULL COMMENT '可信来源数量快照',
  `allocated_qty` decimal(18,6) NOT NULL COMMENT '当前有效分配数量',
  `uom` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '数量单位',
  `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '准入方式：STORE_SALE 零售门店订单',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_source_allocation_guard_1` (`tenant_no`,`entity_no`,`guard_no`),
  UNIQUE KEY `uk_bty_source_allocation_guard_2` (`tenant_no`,`entity_no`,`source_kind`,`source_no`,`source_line_ref`),
  CONSTRAINT `ck_bty_source_allocation_guard_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_2` CHECK ((`deleted` in (0,1))),
  CONSTRAINT `ck_bty_source_allocation_guard_3` CHECK ((`source_qty` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_4` CHECK ((`allocated_qty` >= 0)),
  CONSTRAINT `ck_bty_source_allocation_guard_6` CHECK ((`allocated_qty` <= `source_qty`)),
  CONSTRAINT `ck_bty_source_allocation_guard_admission` CHECK (((`admission_kind` = 'STORE_SALE') and (`source_kind` = 'STORE_ORDER')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='来源分配仲裁：同一来源行的服务分配防超分';

CREATE TABLE `bty_guest_claim_receipt` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `guest_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '临客号',
  `claim_revision` bigint NOT NULL COMMENT '认领后的临客登记版本',
  `user_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领到的用户号',
  `owner_receipt_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '认领结果的摘要，重放时比对',
  `recorded_at` datetime(3) NOT NULL COMMENT '记录时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_guest_claim_receipt_1` (`tenant_no`,`entity_no`,`store_no`,`guest_no`),
  KEY `idx_bty_guest_claim_receipt_1` (`tenant_no`,`entity_no`,`store_no`,`user_no`,`guest_no`),
  CONSTRAINT `ck_bty_guest_claim_receipt_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_guest_claim_receipt_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_guest_claim_receipt_3` CHECK ((`claim_revision` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='临客认领回执：临客认领到真实账号后的本地记录';

CREATE TABLE `bty_customer_allergy` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '顾客身份：USER 账号、GUEST 散客',
  `identity_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '用户号或散客号',
  `content_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '过敏提醒密文（AES-GCM），不存明文',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '第一次填的人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '最后改的人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '版本，每改一次加一',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '固定为 0：删除是删掉整行，不打标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_customer_allergy_identity` (`tenant_no`, `entity_no`, `identity_kind`, `identity_ref`),
  CONSTRAINT `ck_bty_customer_allergy_kind` CHECK (`identity_kind` IN ('USER', 'GUEST'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='顾客的过敏提醒，一位顾客在一个主体里一行';

CREATE TABLE `bty_work_order_pass` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `pass_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '码的编号，不是码本身',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '能看的那一张服务单',
  `code_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '码的 SHA-256 摘要，不存原文',
  `issued_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '出码的店员',
  `issued_at` datetime(3) NOT NULL COMMENT '出码时刻（UTC）',
  `expires_at` datetime(3) NOT NULL COMMENT '过了这个时刻还没兑换就作废（UTC）',
  `redeemed_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '兑换的账号，没兑换为空',
  `redeemed_at` datetime(3) DEFAULT NULL COMMENT '兑换时刻（UTC）',
  `access_until` datetime(3) DEFAULT NULL COMMENT '兑换的账号最晚能看到什么时候（UTC），关单更早就到关单为止',
  `revoked_at` datetime(3) DEFAULT NULL COMMENT '收回时刻（UTC），没收回为空',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '版本',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_work_order_pass_no` (`tenant_no`, `pass_no`),
  UNIQUE KEY `uk_bty_work_order_pass_code` (`code_hash`),
  KEY `idx_bty_work_order_pass_order` (`tenant_no`, `work_order_no`, `redeemed_by`),
  CONSTRAINT `ck_bty_work_order_pass_redeemed` CHECK ((`redeemed_by` IS NULL) = (`redeemed_at` IS NULL) AND (`redeemed_by` IS NULL) = (`access_until` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='服务单码：店员出示、顾客扫码后能看并付这一张服务单';

CREATE TABLE `bty_item_proposal` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
  `proposal_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '待确认加项号',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加到哪一张服务单',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务单所属的预约',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加的服务',
  `goods_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '要加的服务所属商品，显示名称用',
  `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '店员指定的技师，没指定为空',
  `requested_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的技师，没指定为空',
  `start_at` datetime(3) DEFAULT NULL COMMENT '店员指定的开始时间（UTC），没指定为空，接在正在做的后面',
  `price_minor` bigint NOT NULL COMMENT '顾客看到的价格，最小货币单位',
  `currency` char(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '币种',
  `added_minutes` int NOT NULL COMMENT '顾客看到的增加分钟数',
  `planned_end_at` datetime(3) NOT NULL COMMENT '发起时预计这一项做完的时刻（UTC）',
  `status` varchar(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'PENDING 等确认、CONFIRMED 已加、DECLINED 不加、EXPIRED 过期、WITHDRAWN 店员收回',
  `open_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '等确认时填服务单号，其余为空：一张服务单同时只有一条',
  `expires_at` datetime(3) NOT NULL COMMENT '过了这个时刻没确认就作废（UTC）',
  `decided_kind` varchar(16) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT 'CUSTOMER 顾客本人、STAFF 店员；没处理或过期为空',
  `decided_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '谁确认、拒绝或收回的',
  `decided_at` datetime(3) DEFAULT NULL COMMENT '处理时刻（UTC）',
  `confirm_reason` varchar(16) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT '店员代确认的原因：VERBAL、NO_PHONE、OTHER',
  `confirm_note` varchar(200) DEFAULT NULL COMMENT '店员代确认的说明',
  `request_key_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '发起请求的防重键摘要',
  `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '发起请求的内容摘要',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '版本',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_item_proposal_no` (`tenant_no`, `proposal_no`),
  UNIQUE KEY `uk_bty_item_proposal_open` (`tenant_no`, `open_key`),
  UNIQUE KEY `uk_bty_item_proposal_request` (`tenant_no`, `request_key_hash`),
  KEY `idx_bty_item_proposal_order` (`tenant_no`, `work_order_no`, `id`),
  CONSTRAINT `ck_bty_item_proposal_status` CHECK (`status` IN ('PENDING','CONFIRMED','DECLINED','EXPIRED','WITHDRAWN')),
  CONSTRAINT `ck_bty_item_proposal_open` CHECK ((`status` = 'PENDING') = (`open_key` IS NOT NULL)),
  CONSTRAINT `ck_bty_item_proposal_decided` CHECK ((`status` IN ('CONFIRMED','DECLINED','WITHDRAWN')) = (`decided_by` IS NOT NULL) AND (`decided_by` IS NULL) = (`decided_kind` IS NULL) AND (`decided_by` IS NULL) = (`decided_at` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='待确认的加项：店员发起、顾客同意后才加到服务单';

CREATE TABLE `bty_arrival_challenge` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '物理自增主键，不对外',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿当前租户上下文；不另启租户体系',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体范围；不等于租户',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时刻',
  `created_by` varchar(64) DEFAULT NULL COMMENT '实际操作者业务引用',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新操作者',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '沿BaseEntity；事实表禁止删除或软删覆盖',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `challenge_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '挑战码编号',
  `code` varchar(43) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '一次性到店码，随机生成',
  `issued_at` datetime(3) NOT NULL COMMENT '发出时间',
  `expires_at` datetime(3) NOT NULL COMMENT '到期时间',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码店员编号',
  `actor_realm` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码人所在的登录端',
  `actor_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '发码人账号类型',
  `key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键摘要，同一店员同一键只发一次',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_arrival_challenge_1` (`tenant_no`,`entity_no`,`challenge_no`),
  UNIQUE KEY `uk_bty_arrival_challenge_2` (`tenant_no`,`code`),
  UNIQUE KEY `uk_bty_arrival_challenge_3` (`tenant_no`,`entity_no`,`store_no`,`actor_realm`,`actor_kind`,`actor_no`,`key_hash`),
  KEY `idx_bty_arrival_challenge_1` (`tenant_no`,`entity_no`,`store_no`,`expires_at`),
  CONSTRAINT `ck_bty_arrival_challenge_1` CHECK ((`version` >= 0)),
  CONSTRAINT `ck_bty_arrival_challenge_2` CHECK ((`deleted` = 0)),
  CONSTRAINT `ck_bty_arrival_challenge_3` CHECK ((`expires_at` > `issued_at`)),
  CONSTRAINT `ck_bty_arrival_challenge_4` CHECK ((char_length(`code`) = 43))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='到店挑战码：店员发出、有时效的一次性到店凭证';

CREATE TABLE `rsv_resource` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号，业务唯一',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '物理资源所在门店；人员（STAFF）可跨店，为空',
  `resource_type` varchar(24) NOT NULL COMMENT '资源类型：STAFF 人员（技师）/ ROOM 房间 / SEAT 座位或桌台 / DEVICE 设备',
  `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '技师对应的人员编号；房间、座位、设备为空。唯一键只约束技师',
  `name` varchar(64) NOT NULL COMMENT '资源名称',
  `capacity` int NOT NULL COMMENT '同一时段可并发占用的上限',
  `status` varchar(24) NOT NULL COMMENT '资源状态：ACTIVE 可约 / SUSPENDED 暂停',
  `open_occupation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当前未定结束时间的独占占用（指向 rsv_booking 的占用号），如桌台开台未结束',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '班表规则编号，业务唯一',
  `rule_type` varchar(24) DEFAULT NULL COMMENT '规则类型：WEEKLY 每周规则 / LEAVE 请假 / SHIFT_SWAP 调班 / CLOSED 临时歇业 / OVERTIME 加班；后四种为日期例外',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用资源编号；为空表示门店级（整店营业日历）',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '作业门店编号',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `weekday_mask` int DEFAULT NULL COMMENT '适用星期位图，星期一为 bit0 至星期日 bit6；仅 WEEKLY 用',
  `start_minute` int NOT NULL COMMENT '本地开始分钟（0–1439）',
  `end_minute` int NOT NULL COMMENT '本地结束分钟',
  `end_day_offset` int DEFAULT NULL COMMENT '结束跨午夜的天数偏移，0 当天 / 1 次日',
  `valid_from` date NOT NULL COMMENT '规则首个生效日（含）；请假、停约的第一天',
  `valid_to` date DEFAULT NULL COMMENT '规则最后生效日（含）；请假、停约的最后一天，每周规则没有截止日为空',
  `local_date` date DEFAULT NULL COMMENT '单日例外的日期；美业不用、恒为空：请假、停约用 valid_from～valid_to 记首末日。按每周规则取班时只取本列为空的行',
  `available` tinyint DEFAULT NULL COMMENT '该时段是否可约：1 可约（如加班、例外营业）/ 0 不可约（如请假、歇业）',
  `intervals` json NULL COMMENT '例外日的多个受限时段数组（一天不止一段时用）',
  `reason` varchar(255) DEFAULT NULL COMMENT '例外原因说明（如病假、设备检修）',
  `status` varchar(24) NOT NULL COMMENT '规则状态：ACTIVE 生效 / INACTIVE 停用',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `skill_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '服务资格编号，业务唯一',
  `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '人员编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定可服务的门店；为空表示本主体各店通用',
  `goods_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '可服务的项目（商品）编号',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '限定的规格（SKU）编号；为空表示该商品全部规格',
  `level_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '技能级别编码（如初级、高级、首席）',
  `valid_from` datetime(3) NOT NULL COMMENT '资格生效时间',
  `valid_to` datetime(3) DEFAULT NULL COMMENT '资格到期时间',
  `status` varchar(24) NOT NULL COMMENT '资格状态：PENDING 待核验 / VERIFIED 已核验 / REVOKED 已撤销',
  `verified_by` varchar(32) DEFAULT NULL COMMENT '核验人编号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '时段容量编号，业务唯一',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '资源编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号；技师可跨店，他的时段容量为空',
  `start_at` datetime(3) NOT NULL COMMENT '时段开始（UTC）',
  `end_at` datetime(3) NOT NULL COMMENT '时段结束（UTC，不含）',
  `order_cutoff_at` datetime(3) DEFAULT NULL COMMENT '该时段的下单截止时刻（餐饮预订出餐用）',
  `dispatch_at` datetime(3) DEFAULT NULL COMMENT '该时段计划出餐或发出时刻',
  `unit` varchar(16) DEFAULT NULL COMMENT '容量计量单位：SLOT 次 / ORDER 单 / PORTION 份',
  `capacity` int NOT NULL DEFAULT 0 COMMENT '时段容量上限',
  `held_qty` int NOT NULL DEFAULT 0 COMMENT '已预留未确认的数量',
  `confirmed_qty` int NOT NULL DEFAULT 0 COMMENT '已确认占用的数量',
  `occupied_qty` int NOT NULL DEFAULT 0 COMMENT '实际正在使用的数量（美业不用、恒为 0：使用中按实际使用段计容量）',
  `cleaning_qty` int NOT NULL DEFAULT 0 COMMENT '清洁整理中的数量（用后暂不可约；美业不建模清洁、恒为 0）',
  `status` varchar(24) NOT NULL COMMENT '时段状态：OPEN 可约 / CLOSED 已关闭',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约占用编号，业务唯一',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '业务门店编号',
  `source_type` varchar(32) NOT NULL COMMENT '为哪类单占的：APPOINTMENT 预约单 / CHECK 到店单（开台台账）',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约单号或到店单号',
  `is_current` tinyint DEFAULT NULL COMMENT '是否为该单当前有效的占用：1 当前 / 0 已被改约替换或终止；同一来源单至多一条为 1',
  `status` varchar(24) NOT NULL COMMENT '占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期',
  `expiration_policy` varchar(32) DEFAULT NULL COMMENT '预留过期方式：LOCAL_TTL 到点自动释放 / SOURCE_COORDINATED 由来源单决定',
  `expires_at` datetime(3) DEFAULT NULL COMMENT '预留截止时刻，确认后保留原值',
  `sharing_mode` varchar(16) DEFAULT NULL COMMENT '占用方式：EXCLUSIVE 独占 / SHARED 拼用（如拼桌）',
  `seats` int NOT NULL DEFAULT 0 COMMENT '占用座位数（桌台占用时填）',
  `replaces_hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约时被替换的旧占用编号',
  `replaced_by_hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '改约后接替本占用的新占用编号',
  `execution_started_at` datetime(3) DEFAULT NULL COMMENT '实际开始使用时间（到店开始服务或开台）',
  `ended_at` datetime(3) DEFAULT NULL COMMENT '实际结束使用时间',
  `termination_reason` varchar(64) DEFAULT NULL COMMENT '终止原因：CANCELLED 取消 / RESCHEDULED 改约 / NO_SHOW 未到店 / EXPIRED 超时 / REJECTED 资源不可用',
  `terminated_at` datetime(3) DEFAULT NULL COMMENT '实际终止时刻',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `current_key` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`is_current` = 1) then `source_no` end)) STORED COMMENT '当前占用的仲裁键：当前行等于来源编号，否则为空；唯一键只约束当前行',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `unit_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用单元编号，业务唯一',
  `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（rsv_booking）',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用的资源编号（技师、房间、设备或桌台）',
  `bucket_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '占用的时段容量编号',
  `start_at` datetime(3) NOT NULL COMMENT '所占时段开始（冗余自时段，便于按资源查日程）',
  `end_at` datetime(3) NOT NULL COMMENT '所占时段结束',
  `qty` int NOT NULL DEFAULT 0 COMMENT '占用份数（正整数）',
  `source_line_ref` varchar(128) DEFAULT NULL COMMENT '对应来源单上的服务行或使用组',
  `status` varchar(24) NOT NULL COMMENT '单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放',
  `released_at` datetime(3) DEFAULT NULL COMMENT '实际释放时间',
  `consumed_at` datetime(3) DEFAULT NULL COMMENT '实际使用（核销）时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家经营主体编号',
  `segment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '分段编号，业务唯一',
  `occupation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约占用编号（即 rsv_booking.hold_no）',
  `logical_demand_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对应的服务需求（来源单上某一服务行），换人前后不变',
  `previous_segment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '被本段接替的上一段编号；首段为空',
  `resource_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '本段使用的资源编号',
  `personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本段服务人员编号（资源为人员时）',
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
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `source_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段所属有效预约占用的来源单号',
  `resource_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段当前有效资源的技师号，区别于开段快照',
  PRIMARY KEY (`id`),
  KEY `idx_rcs_busy` (`tenant_no`,`entity_no`,`resource_no`,(COALESCE(GREATEST(actual_end_at,IF(cleaning_from IS NULL,actual_end_at,cleaning_completed_at)),CAST('9999-12-31 23:59:59.999' AS DATETIME(3))))) INVISIBLE,
  KEY `idx_rcs_overdue` (`tenant_no`,`deleted`,`actual_end_at`,`expected_end_at` DESC,`id`,`entity_no`,`source_appointment_no`,`resource_personnel_no`,`source_group_ref`) INVISIBLE,
  KEY `idx_rcs_resource` (`tenant_no`, `entity_no`, `resource_no`, `actual_start_at`),
  UNIQUE KEY `uk_rcs_group` (`tenant_no`, `entity_no`, `occupation_no`, `segment_no`, `logical_demand_no`),
  UNIQUE KEY `uk_rcs_no` (`tenant_no`, `entity_no`, `segment_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约的分段：中途换人、换资源';

CREATE TABLE `bty_appointment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约单号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `customer_ref` varchar(64) DEFAULT NULL COMMENT '已识别顾客的引用（会员编号等）',
  `guest_ref` varchar(64) DEFAULT NULL COMMENT '临客资料引用',
  `source` varchar(24) DEFAULT NULL COMMENT '预约来源：ONLINE 线上、PHONE 电话、WALK_IN 到店登记、STAFF 员工代约',
  `status` varchar(24) NOT NULL COMMENT '状态：HELD 占位待确认、CONFIRMED 已确认、ARRIVED 已到店、IN_SERVICE 服务中、COMPLETED 已完成、CANCELLED 已取消、NO_SHOW 爽约',
  `start_at` datetime(3) NOT NULL COMMENT '预约开始时间',
  `end_at` datetime(3) NOT NULL COMMENT '预约结束时间',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源占用编号（本库 rsv_booking.hold_no）',
  `policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '受理时适用的预约规则版本',
  `checked_in_at` datetime(3) DEFAULT NULL COMMENT '签到时间',
  `party_size` int NOT NULL DEFAULT 0 COMMENT '人数',
  `current_revision` bigint DEFAULT NULL COMMENT '当前生效的预约修订版本号（对应 bty_appointment_revision）',
  `remark` varchar(255) DEFAULT NULL COMMENT '顾客备注',
  `cancel_reason` varchar(500) DEFAULT NULL COMMENT '取消或爽约原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `work_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单号；还没开单、或开的单撤销后为空。唯一键只约束已开单的行',
  `cancel_evidence_ref` varchar(128) DEFAULT NULL COMMENT '取消或爽约的凭证引用（如登记爽约时的证明材料）；没有为空',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_item_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预约项目行编号',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属预约单号',
  `sku_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目或预点菜品的 SKU 编号',
  `definition_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '服务项目执行定义的版本号',
  `qty` decimal(18,6) NOT NULL DEFAULT 0 COMMENT '数量',
  `uom` varchar(24) DEFAULT NULL COMMENT '单位',
  `sequence_no` int DEFAULT NULL COMMENT '服务先后顺序',
  `requested_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客指定的服务人员编号',
  `execution_snapshot` json NULL COMMENT '受理时的项目名称、时长等快照',
  `status` varchar(24) NOT NULL COMMENT '状态：CONFIRMED 已确认、CANCELLED 已取消',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号，沿用现有租户上下文',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号（业务发生时的主体快照，不等于账号或支付商户号）',
  `appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约单号；新约未确认的草稿可为空',
  `arrangement_revision` bigint DEFAULT NULL COMMENT '修订版本号，同一预约单内递增',
  `preview_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '草稿/预览编号；现在每次修订都写，允许为空是给早先没有预览号的行。唯一键只约束有编号的行',
  `hold_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '本版对应的资源占用编号',
  `snapshot` longtext NULL COMMENT '本版完整内容快照：项目、人员、资源',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `status` varchar(24) NOT NULL COMMENT '版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃',
  `start_at` datetime(3) NOT NULL COMMENT '本版的开始时间',
  `end_at` datetime(3) NOT NULL COMMENT '本版的结束时间',
  `timezone` varchar(32) DEFAULT NULL COMMENT '业务时区',
  `party_size` int NOT NULL DEFAULT 0 COMMENT '本版人数',
  `customer_ref` varchar(64) DEFAULT NULL COMMENT '顾客引用',
  `guest_ref` varchar(64) DEFAULT NULL COMMENT '临客资料引用',
  `policy_version_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用的预约规则版本',
  `actor_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '发起本次修订的人员编号',
  `actor_realm` varchar(32) DEFAULT NULL COMMENT '发起方：CONSUMER 顾客、MERCHANT 商家员工、SYSTEM 系统',
  `expires_at` datetime(3) DEFAULT NULL COMMENT '草稿过期时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `change_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有',
  `based_on_revision` bigint DEFAULT NULL COMMENT '草稿基于的预约单版本（bty_appointment.version，新约为 0）；确认时核对预约单仍是这一版',
  `actor_kind` varchar(32) DEFAULT NULL COMMENT '发起人类型（同一发起方下的细分，如店主、员工、顾客本人）',
  `action` varchar(24) DEFAULT NULL COMMENT '这次变更做什么：CREATE 新约、CHANGE 改约、RECEPTION_CHANGE 到店后改、CANCEL 取消、NO_SHOW 爽约',
  `frozen_plan` longtext NULL COMMENT '冻结的资源计划（确认时按它写 rsv_booking）；取消、爽约的修订沿用当前那一版的计划',
  `plan_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源计划摘要，核对回执用',
  `request_key_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同一门店同一动作同一键只受理一次；还没受理的草稿、系统发起的修订为空。唯一键只约束有键的行',
  `request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规范化请求体摘要：同键重放时比对，不同即冲突',
  `reject_code` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源拒绝或释放的原因码',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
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

-- 餐饮打印事实（TDD-餐饮点餐事件与旁路 P2a）
CREATE TABLE `fnb_print_fact` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `print_fact_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '打印事实编号（交给打印中心的 factNo）',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `source_type` varchar(32) NOT NULL COMMENT '来源类型：KITCHEN_RELEASE 出品、KITCHEN_ADDITION 加菜、FOOD_SETTLEMENT 结帐、FOOD_BILL 预结',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源单号：出品为批次号，结帐与预结为结帐单号',
  `station_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '出品工位；整单类为空串',
  `scene` varchar(32) NOT NULL COMMENT '打印场景：KITCHEN、KITCHEN_ADD、CHECKOUT、PRE_BILL',
  `trigger_type` varchar(48) NOT NULL COMMENT '触发类型，见打印场景目录',
  `biz_revision` varchar(32) NOT NULL COMMENT '业务版本；同一来源同一工位只冻结一次',
  `snapshot` mediumtext NOT NULL COMMENT '冻结的打印文档（规范化 JSON，按文本存：JSON 列会重排键，摘要就对不上）',
  `snapshot_hash` char(64) NOT NULL COMMENT '文档 SHA-256',
  `occurred_at` datetime(3) NOT NULL COMMENT '业务发生时间（UTC）',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，即冻结时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '操作人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_print_fact_no` (`print_fact_no`),
  UNIQUE KEY `uk_print_fact_source` (`entity_no`,`source_type`,`source_no`,`station_no`,`biz_revision`),
  KEY `ix_print_fact_scan` (`entity_no`,`store_no`,`source_type`,`created_at`,`print_fact_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮打印事实：出品单、加菜单、结帐单、预结单冻结的打印文档，打印中心按它出纸与补印';

-- 八、餐饮门店通知（TDD-餐饮点餐事件与旁路 P4，12-21）：门店设定哪些事件播给谁，事件来时生成待播，设备领取、播完确认。
CREATE TABLE `fnb_notice_rule` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `event_type` varchar(48) NOT NULL COMMENT '事件类型，如 DINING_SETTLEMENT_CHANGED',
  `action` varchar(32) NOT NULL COMMENT '事件动作，如 SETTLED；受理事件为 ACCEPTED',
  `target_kind` varchar(16) NOT NULL COMMENT '播给谁：CASHIER 收银、WAITER 服务员、STATION 工位',
  `target_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '目标：工位号或设备号；收银、服务员为空串表示任一台',
  `template` varchar(255) NOT NULL COMMENT '文案模板，{字段} 取事件里的同名字段，另有 {tableLabel}',
  `voice` tinyint NOT NULL DEFAULT 1 COMMENT '是否语音播报：1 是，0 只显示',
  `enabled` tinyint NOT NULL DEFAULT 1 COMMENT '是否启用',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '操作人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notice_rule` (`entity_no`,`store_no`,`event_type`,`action`,`target_kind`,`target_ref`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮门店通知规则：哪些事件播给谁、用什么文案';

CREATE TABLE `fnb_notice_delivery` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `delivery_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '待播编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `source_event_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源事件号；同一事件同一目标只一条',
  `target_kind` varchar(16) NOT NULL COMMENT '播给谁：CASHIER、WAITER、STATION',
  `target_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '工位号或设备号；空串为任一台',
  `text` varchar(255) NOT NULL COMMENT '按模板生成的文案',
  `voice` tinyint NOT NULL DEFAULT 1 COMMENT '是否语音播报',
  `status` varchar(24) NOT NULL COMMENT 'PENDING 待播、CLAIMED 已领取、DONE 已播、EXPIRED 过期',
  `lease_token` varchar(64) DEFAULT NULL COMMENT '领取凭证，确认时核对',
  `lease_until` datetime(3) DEFAULT NULL COMMENT '领取有效到；过了别的设备可以再领',
  `claim_device_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近领取的设备',
  `result` varchar(16) DEFAULT NULL COMMENT '确认结果：PLAYED 已播、NOT_PLAYED 没播',
  `expires_at` datetime(3) NOT NULL COMMENT '过期时刻，过期不播',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '操作人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notice_delivery_no` (`delivery_no`),
  UNIQUE KEY `uk_notice_delivery_source` (`source_event_no`,`target_kind`,`target_ref`),
  KEY `ix_notice_delivery_claim` (`entity_no`,`store_no`,`status`,`expires_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮门店待播通知：设备领取、播完确认，过期不播';

CREATE TABLE `fnb_operation_receipt` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作编号',
  `object_type` varchar(32) NOT NULL COMMENT '对象种类：CHECK 预点单、ORDER_BATCH 批次、RESERVATION 订位、QUEUE 排队、IDENTITY 代客与设备等',
  `object_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对象编号；动手前还没有对象时填操作人编号，如代客入座',
  `action` varchar(32) NOT NULL COMMENT '动作，如 OPEN_CHECK、CANCEL_PLACEMENT',
  `request_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键，或请求键的摘要',
  `request_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求内容摘要；同一个键内容不同则拒绝',
  `result_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '做完之后内容的摘要',
  `result_json` mediumtext DEFAULT NULL COMMENT '第一次的结果原文，重送时要返回原结果的动作才填，不含凭证明文；先插入、做完再补',
  `operator_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人',
  `reason` varchar(255) DEFAULT NULL COMMENT '原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_operation_receipt_no` (`operation_no`),
  UNIQUE KEY `uk_operation_receipt_request` (`entity_no`,`store_no`,`object_type`,`object_no`,`action`,`request_no`),
  KEY `ix_operation_receipt_request` (`entity_no`,`store_no`,`object_type`,`action`,`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮操作的防重记录：和业务同一个事务写，同一操作重送时不再做一次；留痕另写平台审计日志';

CREATE TABLE `fnb_return_action` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作编号',
  `return_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '退菜单编号',
  `action` varchar(32) NOT NULL COMMENT '动作：CANCEL 撤回、REJECT 拒绝、HANDLED 厨房处理',
  `request_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求键，或请求键的摘要',
  `request_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求内容摘要；同一个键内容不同则拒绝',
  `result_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '做完之后内容的摘要',
  `operator_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人',
  `reason` varchar(255) DEFAULT NULL COMMENT '原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_return_action_no` (`operation_no`),
  UNIQUE KEY `uk_return_action_request` (`entity_no`,`store_no`,`return_no`,`action`,`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='退菜单的操作记录与防重：撤回、拒绝、厨房处理各一条，和退菜单同一个事务写';

CREATE TABLE `fnb_order_exception` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `exception_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '异常编号',
  `kind` varchar(32) NOT NULL COMMENT '种类：KITCHEN_OVERDUE 受理超过一小时没进厨房、SHORTAGE_UNREFUNDED 缺货停做没退成钱、REFUNDED_ELSEWHERE 在订单中心直接退了款',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源编号：没进厨房的是批次编号，缺货的是厨房停做事件编号，直接退款的是退款单编号',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '批次编号；后付整张结账单被退款时为空',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预点单编号；先付后吃的为空',
  `table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '桌台编号；外带的为空',
  `status` varchar(24) NOT NULL COMMENT '状态：CHECKING 还分不清是不是直接退款，系统再核对；OPEN 待处理；HANDLED 已处理',
  `detail_json` mediumtext NOT NULL COMMENT '发生时的事实原文：停做的菜与数量、退不了的原因、退款金额；不放顾客姓名、电话',
  `resolution` varchar(24) DEFAULT NULL COMMENT '怎么处理的：SEND_KITCHEN 补送厨房、COOKED 店员确认已用别的方式送厨、RETURN 转退菜、RETRY 再退一次、CLOSE 结束、AUTO 系统发现已解决；待处理为空',
  `return_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '转成的退菜单编号',
  `handled_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '处理人；系统处理的填 SYSTEM',
  `handled_at` datetime(3) DEFAULT NULL COMMENT '处理时间',
  `handled_reason` varchar(255) DEFAULT NULL COMMENT '处理时填的原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_exception_no` (`exception_no`),
  UNIQUE KEY `uk_order_exception_source` (`entity_no`,`store_no`,`kind`,`source_no`),
  KEY `ix_order_exception_status` (`entity_no`,`store_no`,`status`,`id`),
  KEY `ix_order_exception_checking` (`status`,`updated_at`),
  CONSTRAINT `ck_fnb_order_exception_status` CHECK ((`status` IN ('CHECKING','OPEN') AND `resolution` IS NULL AND `handled_by` IS NULL AND `handled_at` IS NULL AND `return_no` IS NULL) OR (`status` = 'HANDLED' AND `resolution` IS NOT NULL AND `handled_by` IS NOT NULL AND `handled_at` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='要店员处理的点单异常：同一来源一行，处理后留作历史；核对后不是异常的逻辑删除';

CREATE TABLE `fnb_order_line_portion` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `portion_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '份编号',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '批次编号',
  `food_line_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '菜品行编号',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '这一份现在归哪张预点单',
  `qty` decimal(18,6) NOT NULL COMMENT '这一份有几件；分出来时按还剩的算，之后退掉的不减',
  `line_amount` bigint NOT NULL COMMENT '这一份的应收，分出来时冻结，最小货币单位',
  `currency` char(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '币种',
  `status` varchar(24) NOT NULL COMMENT '状态：ACTIVE 在用、REPLACED 又拆过，已换成新的两份',
  `from_portion_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '从哪一份拆出来的；直接从菜品行分出来的为空',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '哪次操作分出来的，对应操作记录编号',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_line_portion_no` (`portion_no`),
  KEY `ix_line_portion_batch` (`entity_no`,`batch_no`,`status`),
  KEY `ix_line_portion_line` (`entity_no`,`food_line_no`,`status`),
  KEY `ix_line_portion_check` (`entity_no`,`check_no`,`status`),
  CONSTRAINT `ck_fnb_order_line_portion_1` CHECK (`qty` > 0 AND `line_amount` >= 0 AND `status` IN ('ACTIVE','REPLACED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='菜品行分出的一份：各自归一桌、各自能赠送；没分过的菜没有行，分过的正好铺满还剩的数量';

CREATE TABLE `fnb_line_gift` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `gift_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '赠菜编号',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '赠送时在哪张预点单上',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '批次编号',
  `food_line_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '菜品行编号',
  `portion_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '赠的是哪一份，见 fnb_order_line_portion',
  `active_portion_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '赠送有效时等于 portion_no，撤销后为空；保证一份只赠一次',
  `business_date` date NOT NULL COMMENT '这批菜的营业日',
  `qty` decimal(18,6) NOT NULL COMMENT '赠送几件',
  `gift_amount` bigint NOT NULL COMMENT '免掉多少，最小货币单位',
  `currency` char(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '币种',
  `reason` varchar(255) NOT NULL COMMENT '赠送原因',
  `operator_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '谁赠的',
  `approver_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '当场授权的店长；操作人自己有权限时为空',
  `grant_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '店长授权单编号',
  `operation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '哪次操作，对应操作记录编号',
  `status` varchar(24) NOT NULL COMMENT '状态：ACTIVE 有效、REVOKED 已撤销',
  `revoked_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '谁撤销的',
  `revoked_at` datetime(3) DEFAULT NULL COMMENT '撤销时间',
  `revoke_reason` varchar(255) DEFAULT NULL COMMENT '撤销原因',
  `revoke_approver_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '撤销时当场授权的店长',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_line_gift_no` (`gift_no`),
  UNIQUE KEY `uk_line_gift_active` (`entity_no`,`active_portion_no`),
  KEY `ix_line_gift_check` (`entity_no`,`check_no`,`id`),
  KEY `ix_line_gift_batch` (`entity_no`,`batch_no`),
  KEY `ix_line_gift_day` (`entity_no`,`store_no`,`business_date`,`id`),
  CONSTRAINT `ck_fnb_line_gift_1` CHECK (`qty` > 0 AND `gift_amount` >= 0),
  CONSTRAINT `ck_fnb_line_gift_2` CHECK ((`status` = 'ACTIVE' AND `active_portion_no` IS NOT NULL AND `active_portion_no` = `portion_no` AND `revoked_by` IS NULL AND `revoked_at` IS NULL) OR (`status` = 'REVOKED' AND `active_portion_no` IS NULL AND `revoked_by` IS NOT NULL AND `revoked_at` IS NOT NULL AND `revoke_reason` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='赠菜记录：赠了哪一份、免了多少、谁赠谁授权；撤销后留作历史';

-- 仅维护未结束的使用段。
DELIMITER $$
CREATE TRIGGER bty_segment_scope_bi BEFORE INSERT ON rsv_booking_segment FOR EACH ROW
BEGIN
  IF NEW.actual_end_at IS NOT NULL OR NEW.deleted=1 THEN
    SET NEW.source_appointment_no=NULL, NEW.resource_personnel_no=NULL;
  ELSE
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.occupation_no AND source_type='APPOINTMENT' AND deleted=0 FOR SHARE);
    SET NEW.resource_personnel_no=(SELECT personnel_no FROM rsv_resource WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no AND deleted=0 FOR SHARE);
  END IF;
END$$

CREATE TRIGGER bty_segment_scope_bu BEFORE UPDATE ON rsv_booking_segment FOR EACH ROW
BEGIN
  IF NEW.actual_end_at IS NOT NULL OR NEW.deleted=1 THEN
    SET NEW.source_appointment_no=NULL, NEW.resource_personnel_no=NULL;
  ELSEIF OLD.actual_end_at IS NOT NULL OR OLD.deleted=1 OR OLD.tenant_no<>NEW.tenant_no
      OR OLD.entity_no<>NEW.entity_no OR OLD.occupation_no<>NEW.occupation_no OR OLD.resource_no<>NEW.resource_no THEN
    SET NEW.source_appointment_no=(SELECT source_no FROM rsv_booking WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND hold_no=NEW.occupation_no AND source_type='APPOINTMENT' AND deleted=0 FOR SHARE);
    SET NEW.resource_personnel_no=(SELECT personnel_no FROM rsv_resource WHERE tenant_no=NEW.tenant_no
      AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no AND deleted=0 FOR SHARE);
  END IF;
END$$

CREATE TRIGGER bty_booking_segment_ai AFTER INSERT ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=IF(NEW.deleted=0 AND NEW.source_type='APPOINTMENT',NEW.source_no,NULL), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND occupation_no=NEW.hold_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_booking_segment_au AFTER UPDATE ON rsv_booking FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.hold_no <=> NEW.hold_no);
  IF moved THEN
    UPDATE rsv_booking_segment SET source_appointment_no=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND occupation_no=OLD.hold_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR OLD.source_type<>NEW.source_type OR OLD.source_no<>NEW.source_no THEN
    UPDATE rsv_booking_segment SET source_appointment_no=IF(NEW.deleted=0 AND NEW.source_type='APPOINTMENT',NEW.source_no,NULL), updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND occupation_no=NEW.hold_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
END$$

CREATE TRIGGER bty_booking_segment_ad AFTER DELETE ON rsv_booking FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET source_appointment_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND occupation_no=OLD.hold_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_resource_segment_ai AFTER INSERT ON rsv_resource FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET resource_personnel_no=IF(NEW.deleted=0,NEW.personnel_no,NULL), updated_at=updated_at
  WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

CREATE TRIGGER bty_resource_segment_au AFTER UPDATE ON rsv_resource FOR EACH ROW
BEGIN
  DECLARE moved BOOLEAN;
  SET moved=OLD.tenant_no<>NEW.tenant_no OR NOT (OLD.entity_no <=> NEW.entity_no) OR NOT (OLD.resource_no <=> NEW.resource_no);
  IF moved THEN
    UPDATE rsv_booking_segment SET resource_personnel_no=NULL, updated_at=updated_at
    WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND resource_no=OLD.resource_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
  IF moved OR OLD.deleted<>NEW.deleted OR NOT (OLD.personnel_no <=> NEW.personnel_no) THEN
    UPDATE rsv_booking_segment SET resource_personnel_no=IF(NEW.deleted=0,NEW.personnel_no,NULL), updated_at=updated_at
    WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND resource_no=NEW.resource_no
      AND actual_end_at IS NULL AND deleted=0;
  END IF;
END$$

CREATE TRIGGER bty_resource_segment_ad AFTER DELETE ON rsv_resource FOR EACH ROW
BEGIN
  UPDATE rsv_booking_segment SET resource_personnel_no=NULL, updated_at=updated_at
  WHERE tenant_no=OLD.tenant_no AND entity_no=OLD.entity_no AND resource_no=OLD.resource_no
    AND actual_end_at IS NULL AND deleted=0;
END$$

DELIMITER ;

DELIMITER $$
-- 调用方已有事务时不提交、不回滚。自动提交时先设置下一笔隔离级别。
-- 若外部使用了显式 START TRANSACTION 但未切换自动提交，SET TRANSACTION 返回 1568，此时沿用外部事务。
CREATE PROCEDURE bty_current_binding(IN p_entity VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    IN p_store VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin, IN p_order VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin)
READS SQL DATA SQL SECURITY INVOKER
BEGIN
  DECLARE validOrder BOOLEAN;
  DECLARE started BOOLEAN DEFAULT FALSE;
  DECLARE caller_active BOOLEAN DEFAULT FALSE;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    IF started THEN ROLLBACK; END IF;
    RESIGNAL;
  END;
  IF @@autocommit THEN
    BEGIN
      DECLARE CONTINUE HANDLER FOR 1568 SET caller_active=TRUE;
      SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
    END;
    IF NOT caller_active THEN
      START TRANSACTION READ ONLY;
      SET started=TRUE;
    END IF;
  END IF;
  SELECT EXISTS (SELECT 1 FROM bty_work_order WHERE tenant_no='MAIN' AND entity_no=p_entity
             AND store_no=p_store AND work_order_no=p_order AND deleted=0) INTO validOrder;
  IF validOrder THEN
    SELECT /*+ JOIN_FIXED_ORDER() JOIN_INDEX(t idx_bty_service_task_1) JOIN_INDEX(b uk_bty_trade_binding_2) */
           b.* FROM bty_service_task t
    JOIN bty_trade_binding b ON b.tenant_no=t.tenant_no AND b.entity_no=t.entity_no
      AND b.task_no=t.task_no AND b.binding_revision=t.binding_revision AND b.deleted=0
    JOIN bty_service_submission s ON s.tenant_no=b.tenant_no AND s.entity_no=b.entity_no
      AND s.submission_no=b.submission_no AND s.deleted=0 AND s.store_no=p_store
      AND s.work_order_no=t.work_order_no
    WHERE t.tenant_no='MAIN' AND t.entity_no=p_entity AND t.deleted=0 AND t.work_order_no=p_order
    ORDER BY b.source_no,b.source_line_ref,b.task_no,b.binding_no;
  ELSE
    SELECT * FROM bty_trade_binding WHERE FALSE;
  END IF;
  IF started THEN COMMIT; END IF;
END$$
DELIMITER ;

DELIMITER $$
-- 未挂单预付与已挂单候选互斥。每批最多 100 个键，按时间与主键续取。
-- 先按父记录筛选，再从本批键检查任务版本，最后只读入选送审的完整行。
CREATE PROCEDURE bty_due(IN p_before DATETIME(6), IN p_open DATETIME(6), IN p_up DATETIME(6), IN p_limit INT)
READS SQL DATA SQL SECURITY INVOKER
BEGIN
  DECLARE started BOOLEAN DEFAULT FALSE;
  DECLARE caller_active BOOLEAN DEFAULT FALSE;
  DECLARE candidates JSON;
  DECLARE valid_ids JSON DEFAULT JSON_ARRAY();
  DECLARE page_ids JSON;
  DECLARE stamp DATETIME(3);
  DECLARE next_stamp DATETIME(3);
  DECLARE last_id BIGINT UNSIGNED DEFAULT 0;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    IF started THEN ROLLBACK; END IF;
    RESIGNAL;
  END;
  IF @@autocommit THEN
    BEGIN
      DECLARE CONTINUE HANDLER FOR 1568 SET caller_active=TRUE;
      SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
    END;
    IF NOT caller_active THEN
      START TRANSACTION READ ONLY;
      SET started=TRUE;
    END IF;
  END IF;
  IF p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 100 THEN SET p_limit=0; END IF;
  scan_page: WHILE JSON_LENGTH(valid_ids)<p_limit DO
    SELECT JSON_ARRAYAGG(JSON_ARRAY(d.id,d.entity_no,d.submission_no,d.work_order_no)),MAX(d.trade_observed_at)
      INTO candidates,next_stamp
    FROM (
      SELECT s.id,s.entity_no,s.submission_no,s.work_order_no,s.trade_observed_at
      FROM bty_work_order w JOIN bty_service_submission s ON s.tenant_no=w.tenant_no
        AND s.entity_no=w.entity_no AND s.work_order_no=w.work_order_no
      WHERE w.tenant_no='MAIN' AND w.deleted=0 AND w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE')
        AND w.created_at>=p_open AND s.deleted=0 AND s.trade_state='PAID' AND s.trade_observed_at<=p_before
        AND s.action IN ('APPOINTMENT_PREPAY','STORE_SALE')
        AND (stamp IS NULL OR (s.trade_observed_at,s.id)>(stamp,last_id))
      UNION ALL
      SELECT s.id,s.entity_no,s.submission_no,s.work_order_no,s.trade_observed_at
      FROM bty_service_submission s
      WHERE s.tenant_no='MAIN' AND s.deleted=0 AND s.work_order_no IS NULL
        AND s.action='APPOINTMENT_PREPAY' AND s.trade_state='PAID' AND s.trade_observed_at<=p_before
        AND (stamp IS NULL OR (s.trade_observed_at,s.id)>(stamp,last_id))
        AND (EXISTS (SELECT 1 FROM bty_work_order w WHERE w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
             AND w.appointment_no=s.appointment_no AND w.store_no=s.store_no AND w.deleted=0
             AND w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'))
          OR (s.trade_observed_at<=p_up AND EXISTS (SELECT 1 FROM bty_appointment a WHERE a.tenant_no=s.tenant_no
             AND a.entity_no=s.entity_no AND a.appointment_no=s.appointment_no AND a.deleted=0 AND a.status='CONFIRMED')))
      ORDER BY trade_observed_at,id LIMIT 100
    ) d;
    IF candidates IS NULL THEN LEAVE scan_page; END IF;

    SELECT JSON_ARRAYAGG(c.id) INTO page_ids
    FROM JSON_TABLE(candidates,'$[*]' COLUMNS (
      id BIGINT UNSIGNED PATH '$[0]', entity_no VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[1]',
      submission_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[2]',
      work_order_no VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PATH '$[3]')) c
    WHERE c.work_order_no IS NULL OR EXISTS (
      SELECT 1 FROM bty_trade_binding b JOIN bty_service_task t ON t.tenant_no=b.tenant_no
        AND t.entity_no=b.entity_no AND t.task_no=b.task_no AND t.binding_revision=b.binding_revision AND t.deleted=0
      WHERE b.tenant_no='MAIN' AND b.entity_no=c.entity_no AND b.submission_no=c.submission_no
        AND b.deleted=0 AND t.work_order_no=c.work_order_no AND t.status='PENDING');
    IF page_ids IS NOT NULL THEN SET valid_ids=JSON_MERGE_PRESERVE(valid_ids,page_ids); END IF;
    IF JSON_LENGTH(candidates)<100 OR JSON_LENGTH(valid_ids)>=p_limit THEN LEAVE scan_page; END IF;
    SET stamp=next_stamp;
    SELECT MAX(s.id) INTO last_id FROM bty_service_submission s
      JOIN JSON_TABLE(candidates,'$[*]' COLUMNS (id BIGINT UNSIGNED PATH '$[0]')) c ON c.id=s.id
      WHERE s.trade_observed_at=stamp;
  END WHILE;
  SELECT s.* FROM bty_service_submission s JOIN JSON_TABLE(valid_ids,'$[*]' COLUMNS (
    id BIGINT UNSIGNED PATH '$')) v ON s.id=v.id
  WHERE s.tenant_no='MAIN' ORDER BY s.trade_observed_at,s.id LIMIT p_limit;
  IF started THEN COMMIT; END IF;
END$$
DELIMITER ;
