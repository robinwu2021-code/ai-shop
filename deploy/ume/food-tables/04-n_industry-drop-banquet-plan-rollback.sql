-- 目标库 n_industry：按 .61 现场结构（2026-12-22 只读导出）把 fnb_banquet_plan 建回来。
SET NAMES utf8mb4;

CREATE TABLE `fnb_banquet_plan` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `plan_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '宴会方案编号',
  `reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '关联的预约单号（门店交易库）',
  `menu_snapshot` json NOT NULL COMMENT '确认的菜单版本明细快照',
  `guaranteed_persons` int NOT NULL COMMENT '保底人数',
  `actual_persons` int NOT NULL DEFAULT '0' COMMENT '实到人数',
  `core_quote_ref` varchar(64) NOT NULL COMMENT '合同报价编号',
  `deposit_ref` varchar(64) DEFAULT NULL COMMENT '订金单号（门店交易库）',
  `status` varchar(24) NOT NULL COMMENT '状态：DRAFT 草稿、CONFIRMED 已确认、EXECUTING 执行中、CLOSED 已结束',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_food_1` (`plan_no`),
  KEY `ix_food_audit` (`entity_no`,`created_at`,`id`),
  KEY `ix_food_ref_1` (`entity_no`,`reservation_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='宴会方案：保底人数、菜单、预算，关联预约单';
