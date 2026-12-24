-- 草稿，未批准，不得执行。审查单：09-审查单.md
-- 目标库 n_industry；建配方 3 张空表，不改已有的表。打开餐饮之前执行，启动校验要求这三张表。
-- 表已存在就停下（1050），不会悄悄跳过。
SET NAMES utf8mb4;
SELECT DATABASE() AS db;

CREATE TABLE `fnb_recipe` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `recipe_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '配方编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `sku_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '哪个销售规格的配方',
  `recipe_code` varchar(32) NOT NULL COMMENT '同一规格下的配方代号，默认 DEFAULT',
  `yield_qty` decimal(18,6) NOT NULL COMMENT '按这份配方做一次的产出数量，大于 0',
  `yield_unit` varchar(16) NOT NULL COMMENT '产出单位',
  `config_version` bigint NOT NULL COMMENT '配方内容版本，内容每改一次加 1',
  `published_revision_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最近一次发布生效的修订号；没发布过为空',
  `status` varchar(24) NOT NULL COMMENT '状态：DRAFT 草稿 / ACTIVE 已发布 / DISABLED 已停用',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_recipe_no` (`recipe_no`),
  UNIQUE KEY `uk_recipe_sku` (`store_no`,`sku_no`,`recipe_code`),
  KEY `ix_recipe_store` (`entity_no`,`store_no`,`recipe_no`),
  CONSTRAINT `ck_recipe_yield` CHECK (`yield_qty` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='菜品配方：一个规格做一份要用多少原料；发布后按修订冻结，这里是可改的工作稿';

CREATE TABLE `fnb_recipe_line` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `line_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '原料行编号',
  `recipe_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属配方',
  `item_ref` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '原料，进销存的货品编号',
  `qty` decimal(18,6) NOT NULL COMMENT '每次产出的净用量，大于 0',
  `unit` varchar(16) NOT NULL COMMENT '用量单位，取进销存货品的单位',
  `conversion_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '单位换算的依据；现在都为空',
  `loss_rate` decimal(12,6) NOT NULL COMMENT '损耗比例，0 到 1（不含 1）',
  `material_definition_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '保存时原料资料的摘要；发布时用来发现原料改过',
  `sort_no` int NOT NULL COMMENT '显示顺序',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_recipe_line_no` (`line_no`),
  UNIQUE KEY `uk_recipe_line_recipe` (`recipe_no`,`line_no`),
  CONSTRAINT `ck_recipe_line_qty` CHECK (`qty` > 0),
  CONSTRAINT `ck_recipe_line_loss` CHECK (`loss_rate` >= 0 AND `loss_rate` < 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='配方的原料行';

CREATE TABLE `fnb_recipe_adjustment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `adjustment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '调整编号',
  `recipe_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属配方',
  `option_item_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '选了哪个口味或规格选项时生效',
  `target_line_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '调整哪一行原料',
  `action` varchar(16) NOT NULL COMMENT '怎么调：SET 改成 / ADD 增加 / REMOVE 不用',
  `qty` decimal(18,6) DEFAULT NULL COMMENT '改成或增加的数量，不小于 0；REMOVE 时为空',
  `unit` varchar(16) NOT NULL COMMENT '单位，与原料行相同',
  `sort_no` int NOT NULL COMMENT '显示顺序，不小于 0',
  `option_identity_hash` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '保存时选项内容的摘要；发布时用来发现选项改过',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_recipe_adjustment_no` (`adjustment_no`),
  UNIQUE KEY `uk_recipe_adjustment_target` (`recipe_no`,`option_item_no`,`target_line_no`),
  CONSTRAINT `ck_recipe_adjustment_qty` CHECK ((`action` = 'REMOVE' AND `qty` IS NULL) OR (`action` IN ('SET','ADD') AND `qty` IS NOT NULL AND `qty` >= 0)),
  CONSTRAINT `ck_recipe_adjustment_sort` CHECK (`sort_no` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='选了某个选项时，配方原料怎么跟着变';
