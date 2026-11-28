-- 连锁在平台基础库补的表（连锁-交接 §3.1 D3），结构与 .61 n_platform 实际一致（2026-11-29 核对）。
-- 由 scripts/gen-retail-ddl.py 并进 01-n_platform.sql，接在 mch_hq_release_store 之后。

CREATE TABLE `mch_settlement_designation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `designation_no` varchar(32) NOT NULL COMMENT '结算指定编号',
  `subject_type` varchar(16) NOT NULL COMMENT '指定对象：GROUP 连锁（组级默认）/ ISSUER 发行方（例外）',
  `subject_no` varchar(64) NOT NULL COMMENT '连锁号（品牌号）或发行方号',
  `entity_no` varchar(32) NOT NULL COMMENT '结算主体',
  `version_index` int NOT NULL COMMENT '同一对象的版本序号，从 1 递增',
  `status` varchar(10) NOT NULL COMMENT '状态：DRAFT 草稿 / ACTIVE 生效 / SUPERSEDED 已被取代',
  `acceptance` json DEFAULT NULL COMMENT '被指定主体的确认依据（确认人、时间、授权来源）',
  `override_reason` varchar(255) DEFAULT NULL COMMENT '发行方与连锁默认不同时的原因',
  `effective_at` datetime(3) DEFAULT NULL COMMENT '生效时间（UTC）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_designation_no` (`tenant_no`, `designation_no`),
  UNIQUE KEY `uk_designation_version` (`tenant_no`, `subject_type`, `subject_no`, `version_index`),
  KEY `ix_designation_entity` (`tenant_no`, `entity_no`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='结算指定：连锁或发行方统一结算到哪个主体，带版本与主体确认';
