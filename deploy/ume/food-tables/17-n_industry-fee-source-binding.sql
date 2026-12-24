-- 目标库 n_industry：门店或某张桌收哪些附加费（TDD-餐饮附加费开关与两张表）。打开 shop.food.fees.enabled 之前执行。
-- 用法与核对见同目录 README.md。方案稿，待审查；没有在任何共享库执行过，不得自行执行。
SET NAMES utf8mb4;

CREATE TABLE `fnb_fee_source_binding` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `binding_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '绑定编号',
  `binding_scope` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '收在哪里：* = 全店，否则等于预点单号；同一规则在一个范围里只有一条',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '只收这张桌时的预点单号；全店为空',
  `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '零售的附加费规则编号；金额、比例、税别都在零售',
  `revision_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '绑定时的规则版本；整桌结帐按现行版本算，只作记录',
  `kind` varchar(24) NOT NULL COMMENT '种类：SERVICE 服务费、TEA 茶位、MINIMUM 低消差额、PACKAGING 打包费、HOTPOT 锅底',
  `unit` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '计费单位，与规则一致，如 TABLE、PERSON',
  `package_quantity` decimal(18,6) DEFAULT NULL COMMENT '打包费每单收几个；其他种类为空',
  `basis_source_refs` json DEFAULT NULL COMMENT '锅底挂在哪几道菜上（购物车行号）；其他种类为空',
  `waiver_evidence` varchar(255) DEFAULT NULL COMMENT '免收的依据；为空就照收',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否在收：0 = 停，1 = 收；某张桌设 0 表示这桌不收全店的这一项',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fee_source_binding_no` (`binding_no`),
  UNIQUE KEY `uk_fee_source_binding_scope` (`entity_no`,`store_no`,`binding_scope`,`rule_no`),
  CONSTRAINT `ck_fnb_fee_source_binding_kind` CHECK (`kind` IN ('SERVICE','TEA','MINIMUM','PACKAGING','HOTPOT')),
  CONSTRAINT `ck_fnb_fee_source_binding_scope` CHECK (`binding_scope` = IFNULL(`check_no`,'*')),
  CONSTRAINT `ck_fnb_fee_source_binding_qty` CHECK ((`kind` = 'PACKAGING' AND `package_quantity` IS NOT NULL AND `package_quantity` > 0) OR (`kind` <> 'PACKAGING' AND `package_quantity` IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='附加费绑定：门店或某张桌收哪几条附加费规则；不存金额';
