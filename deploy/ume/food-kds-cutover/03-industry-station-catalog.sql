-- Run against the same n_industry schema as 01-industry-kds.sql.
-- Keep the directory, policy row lock, routing, audit and request receipt in one InnoDB transaction.

CREATE TABLE IF NOT EXISTS `fnb_sku_station` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
    `tenant_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
    `entity_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
    `created_at` DATETIME(3) NOT NULL COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
    `created_by` VARCHAR(32) NOT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
    `updated_at` DATETIME(3) NOT NULL COMMENT '沿用公共填充',
    `updated_by` VARCHAR(32) NOT NULL COMMENT '沿用公共填充',
    `version` BIGINT NOT NULL DEFAULT 0 COMMENT 'BaseEntity乐观锁',
    `deleted` INT NOT NULL DEFAULT 0 COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
    `sku_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '菜品或配料规格 SKU',
    `station_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '制作工位 Station',
    `task_role` VARCHAR(16) NOT NULL COMMENT 'MAKE / ASSEMBLE / PACK',
    `route_version` BIGINT NOT NULL COMMENT '路由版本 Version',
    `store_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '路由适用门店',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_food_1` (`store_no`, `sku_no`, `station_no`, `task_role`),
    KEY `ix_food_audit` (`entity_no`, `created_at`, `id`),
    KEY `ix_food_store` (`entity_no`, `store_no`, `updated_at`, `id`),
    KEY `ix_food_ref_1` (`entity_no`, `station_no`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='规格工位路由 SKU routing';

CREATE TABLE IF NOT EXISTS `fnb_store_policy` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
    `tenant_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
    `entity_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
    `created_at` DATETIME(3) NOT NULL COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
    `created_by` VARCHAR(32) NOT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
    `updated_at` DATETIME(3) NOT NULL COMMENT '沿用公共填充',
    `updated_by` VARCHAR(32) NOT NULL COMMENT '沿用公共填充',
    `version` BIGINT NOT NULL DEFAULT 0 COMMENT 'BaseEntity乐观锁',
    `deleted` INT NOT NULL DEFAULT 0 COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
    `policy_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '策略号',
    `store_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
    `timezone` VARCHAR(64) NOT NULL COMMENT 'IANA时区',
    `cutover_minute` INT NOT NULL COMMENT '营业日切点',
    `effective_from` DATETIME(3) NOT NULL COMMENT '生效时刻',
    `pay_policy` VARCHAR(16) NOT NULL COMMENT 'PREPAY/POSTPAY',
    `capabilities` JSON NOT NULL COMMENT '能力码集合',
    `settings` JSON NOT NULL COMMENT '版本化限额与审批策略',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_food_1` (`policy_no`),
    UNIQUE KEY `uk_food_2` (`store_no`, `effective_from`),
    KEY `ix_food_audit` (`entity_no`, `created_at`, `id`),
    KEY `ix_food_store` (`entity_no`, `store_no`, `updated_at`, `id`),
    CHECK (`cutover_minute` BETWEEN 0 AND 1439)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店营业策略';

CREATE TABLE IF NOT EXISTS `fnb_action_log` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'BaseEntity自增物理主键，不对外不进URL',
    `tenant_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '沿用BaseEntity，一期MAIN；不是entity_no，不另启租户体系',
    `entity_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '当前主体或业务发生时主体快照，不等于账号和支付商户号',
    `created_at` DATETIME(3) NOT NULL COMMENT '沿用MetaObjectHandler及现有LocalDateTime持久化约定',
    `created_by` VARCHAR(32) NOT NULL COMMENT '当前认证业务键；按现有填充规则，作业SYSTEM',
    `updated_at` DATETIME(3) NOT NULL COMMENT '沿用公共填充',
    `updated_by` VARCHAR(32) NOT NULL COMMENT '沿用公共填充',
    `version` BIGINT NOT NULL DEFAULT 0 COMMENT 'BaseEntity乐观锁',
    `deleted` INT NOT NULL DEFAULT 0 COMMENT 'BaseEntity逻辑删除；签核和事实表禁止业务归档覆盖历史',
    `action_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '编号',
    `store_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店',
    `object_type` VARCHAR(32) NOT NULL COMMENT '对象类型',
    `object_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '对象号',
    `action` VARCHAR(32) NOT NULL COMMENT '动作',
    `operator_no` VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '操作人',
    `request_no` VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '请求',
    `reason` VARCHAR(255) NULL COMMENT '原因',
    `before_ref` VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '前快照指纹',
    `after_ref` VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '后快照指纹',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_food_1` (`action_no`),
    KEY `ix_food_audit` (`entity_no`, `created_at`, `id`),
    KEY `ix_food_store` (`entity_no`, `store_no`, `updated_at`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作审计';

CREATE TABLE IF NOT EXISTS sys_idempotent (
    id BIGINT NOT NULL AUTO_INCREMENT,
    idem_key VARCHAR(128) NOT NULL,
    endpoint VARCHAR(128) NOT NULL,
    user_no VARCHAR(64) DEFAULT NULL,
    request_hash VARCHAR(64) DEFAULT NULL,
    result_json TEXT DEFAULT NULL,
    created_at DATETIME NOT NULL,
    expire_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_key_endpoint (idem_key, endpoint),
    KEY idx_expire (expire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
