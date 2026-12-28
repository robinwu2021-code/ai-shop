-- 历史合库前脚本，仅作记录，不在现行库执行。平台换表第 2 步补充（backend/shop-app/src/test/resources/db/n_base/V2__platform_supplement.sql，115 条）里 .61 上还没满足的 103 条。
-- 生成：2026-11-28 22:2xZ 只读拉取 n_platform 列与索引后逐条判定（逐条结果见 07-platform-supplement-report.tsv）；6 条唯一键已等效存在，配对的 6 条「删旧索引」一并跳过，否则会删掉现有唯一约束。
-- 前置：industry-release/03-store-role-backfill.sql 先执行（20 行授权的 permission_code 为空，本文件把它改成非空）。数据核对：待加唯一键均无重复（人员按账号的 1 组为 NULL，唯一键不拦）。
-- MySQL DDL 逐条提交，不加 --force；中途失败先按 report 重新判定再续跑。
ALTER TABLE `usr_session` DROP INDEX `uk_usr_session_token`;
ALTER TABLE `usr_session` ADD UNIQUE KEY `uk_usr_session_token_hash` (`token_hash`);
ALTER TABLE `mch_session` DROP INDEX `uk_mch_session_token`;
ALTER TABLE `mch_session` ADD UNIQUE KEY `uk_mch_session_token_hash` (`token_hash`);
ALTER TABLE `auth_ticket` DROP INDEX `uk_login_ticket_hash`;
ALTER TABLE `auth_ticket` ADD UNIQUE KEY `uk_auth_ticket_ticket_hash` (`ticket_hash`);
ALTER TABLE `usr_guest_session` ADD UNIQUE KEY `uk_usr_guest_session_token_hash` (`token_hash`);
ALTER TABLE `usr_guest_session` ADD UNIQUE KEY `uk_usr_guest_session_session_no` (`session_no`);
ALTER TABLE `mch_group` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_entity` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_qualification` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_category_license` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_device` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_fulfillment` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_brand` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_brand_store_binding` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel_store` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel_position` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_account` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_pos_staff_pin` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `auth_ticket` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_role` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_role_point` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_grant` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_end_grant` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `agr_agreement_version` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `agr_agreement_consent` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_person` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_account` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_identity` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_guest_session` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `ops_staff` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_role` ALTER COLUMN `builtin` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `verified` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `breach_count` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_entity` ALTER COLUMN `service_scope` SET DEFAULT 'COMMUNITY';
ALTER TABLE `mch_entity` ALTER COLUMN `points_enabled` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `points_forced` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `fulfillment_reach` SET DEFAULT 'PICKUP';
ALTER TABLE `mch_entity` ALTER COLUMN `funds_mode` SET DEFAULT 'AGGREGATED';
ALTER TABLE `mch_entity` ALTER COLUMN `is_agri_producer` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `biz_qualification` SET DEFAULT 'UNREGISTERED';
ALTER TABLE `mch_entity` ALTER COLUMN `market` SET DEFAULT 'CN';
ALTER TABLE `mch_entity` ALTER COLUMN `self_operated` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `is_default` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_store` ALTER COLUMN `delivery_radius_m` SET DEFAULT 3000;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_min_order_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_fee_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_free_threshold_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `business_mode` SET DEFAULT 'SELF_OPERATED';
ALTER TABLE `mch_store` ALTER COLUMN `plan_suspended` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `rating` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `rating_count` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_goods` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_service` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_speed` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `address_verified` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `offline_pay_enabled` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `cod_enabled` SET DEFAULT 0;
ALTER TABLE `mch_personnel` DROP INDEX `uk_mch_personnel_1`;
ALTER TABLE `mch_personnel` ADD UNIQUE KEY `uk_mch_personnel_personnel_no` (`tenant_no`, `entity_no`, `personnel_no`);
ALTER TABLE `mch_personnel` ADD UNIQUE KEY `uk_mch_personnel_account` (`tenant_no`, `entity_no`, `mch_account_no`);
ALTER TABLE `mch_store_service_area` MODIFY COLUMN `channel` varchar(24) NOT NULL DEFAULT '' COMMENT '只对哪种履约方式生效：空串 = 对本店所有方式生效（基础覆盖面，排除与不限只写在这一层）；填了方式 = 该方式在「部分」口径下的收窄子集；NEIGHBOR_PICKUP 配 PICKUP_POINT = 邻里自提点';
ALTER TABLE `mch_store_service_area` DROP INDEX `uk_service_area_no`;
ALTER TABLE `mch_store_service_area` ADD UNIQUE KEY `uk_store_service_area_no` (`area_no`);
ALTER TABLE `mch_store_service_area` DROP INDEX `uk_service_area_store`;
ALTER TABLE `mch_store_service_area` ADD UNIQUE KEY `uk_store_service_area_item` (`tenant_no`, `store_no`, `channel`, `level`, `ref_code`);
ALTER TABLE `mch_store_service_area` ALTER COLUMN `source` SET DEFAULT 'SELF';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `mode` SET DEFAULT 'INCLUDE';
CREATE TABLE `mch_service_area_cell` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `area_no` varchar(32) NOT NULL COMMENT '所属范围项号（mch_store_service_area.area_no）',
  `entity_no` varchar(32) NOT NULL COMMENT '主体号，冗余',
  `store_no` varchar(32) NOT NULL COMMENT '门店号，冗余',
  `channel` varchar(24) NOT NULL DEFAULT '' COMMENT '所属范围行的 channel，冗余（空串 = 基础覆盖面）',
  `mode` varchar(16) NOT NULL COMMENT '所属范围行的覆盖方向 INCLUDE / EXCLUDE，冗余',
  `cell_id` varchar(32) NOT NULL COMMENT 'S2 网格号',
  `s2_level` tinyint NOT NULL COMMENT 'S2 层级',
  `boundary` tinyint NOT NULL DEFAULT 0 COMMENT '1 = 边界格，命中后还要按多边形精确判',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sac_area_cell` (`area_no`, `cell_id`),
  KEY `idx_sac_cell` (`cell_id`)
) COMMENT='门店服务范围的多边形网格：由多边形范围行派生，可达判定按网格命中';
ALTER TABLE `mch_grant` MODIFY COLUMN `actor_no` varchar(64) NOT NULL COMMENT '被授权人：B 端账号号或 C 端用户号，带前缀（MCH: / USER:）';
ALTER TABLE `mch_grant` MODIFY COLUMN `role_code` varchar(32) NOT NULL DEFAULT '' COMMENT '授予的角色码（grant_kind=ROLE 时有值，PERMISSION 行为空串）';
ALTER TABLE `mch_grant` MODIFY COLUMN `permission_code` varchar(32) NOT NULL DEFAULT '' COMMENT '授予的权限码（grant_kind=PERMISSION 时有值，ROLE 行为空串）';
ALTER TABLE `mch_grant` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_grant` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_grant` ALTER COLUMN `delegatable` SET DEFAULT 0;
ALTER TABLE `mch_grant` DROP INDEX `uk_2`;
ALTER TABLE `mch_grant` ADD UNIQUE KEY `uk_mch_grant_item` (`tenant_no`, `management_no`, `actor_no`, `resource_type`, `resource_no`, `grant_kind`, `role_code`, `permission_code`);
ALTER TABLE `mch_group` MODIFY COLUMN `owner_actor_no` varchar(64) NOT NULL COMMENT '集团的有效所有人（老板）：带前缀的操作人编号（MCH: / USER:）';
ALTER TABLE `mch_group` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_group` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_group` ALTER COLUMN `auth_revision` SET DEFAULT 0;
ALTER TABLE `mch_brand` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_brand` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_brand_store_binding` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_brand_store_binding` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
CREATE TABLE `mch_brand_financial_change` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `change_no` varchar(32) NOT NULL COMMENT '变更单号',
  `management_no` varchar(32) NOT NULL COMMENT '商户集团号',
  `store_no` varchar(32) NOT NULL COMMENT '门店号',
  `from_brand_no` varchar(32) DEFAULT NULL COMMENT '原品牌号（入连锁时为空）',
  `to_brand_no` varchar(32) DEFAULT NULL COMMENT '新品牌号（退连锁时为空）',
  `original_actor_no` varchar(64) NOT NULL COMMENT '发起人（带前缀的操作人编号）',
  `command_key` varchar(64) NOT NULL COMMENT '发起命令的幂等键',
  `command_hash` char(64) NOT NULL COMMENT '发起命令内容摘要',
  `source_snapshot` json NOT NULL COMMENT '发起时冻结的成员事实',
  `pay_prepare_snapshot` json DEFAULT NULL COMMENT '支付侧准备回执',
  `status` varchar(16) NOT NULL COMMENT '状态：PREPARING 准备中 / PAY_PREPARED 支付已准备 / COMPLETED 完成 / REJECTED 驳回',
  `in_flight_store_no` varchar(32) DEFAULT NULL COMMENT '在途（准备中、支付已准备）时为门店号，结束时清空；唯一键保证一店同时只一单在途',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_brand_financial_change` (`tenant_no`, `change_no`),
  UNIQUE KEY `uk_brand_financial_change_command` (`tenant_no`, `original_actor_no`, `command_key`),
  UNIQUE KEY `uk_brand_financial_change_store` (`tenant_no`, `in_flight_store_no`)
) COMMENT='储值开通后的门店入退连锁：与支付侧两阶段变更成员的中间状态与回执';
ALTER TABLE `mch_brand` ALTER COLUMN `stored_value_status` SET DEFAULT 'NONE';
ALTER TABLE `mch_brand_store_binding` ADD COLUMN `admission_basis` varchar(16) NOT NULL DEFAULT 'LEGACY' COMMENT '入连锁的准入依据：ENTITLEMENT 持有连锁权益 / LEGACY 旧模型门店' AFTER `change_no`;
ALTER TABLE `ops_staff` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `ops_staff` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `ops_staff` ALTER COLUMN `must_change_password` SET DEFAULT 0;
ALTER TABLE `ops_staff` ALTER COLUMN `second_factor_exempt` SET DEFAULT 0;
CREATE TABLE `mch_operating_entity` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `operating_entity_no` varchar(32) NOT NULL COMMENT '经营主体号',
  `owner_user_no` varchar(32) NOT NULL COMMENT '所属 C 端账号的用户号',
  `name` varchar(100) NOT NULL COMMENT '经营主体名称',
  `market` varchar(8) NOT NULL COMMENT '市场：CN / TW / AE，须与账号市场一致',
  `legal_subject_no` varchar(32) DEFAULT NULL COMMENT '挂的证照主体号（mch_entity.entity_no），空表示还没挂',
  `status` varchar(16) NOT NULL COMMENT '状态：ENABLED 启用 / DISABLED 停用',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_operating_entity_no` (`tenant_no`, `operating_entity_no`),
  KEY `ix_operating_entity_owner` (`tenant_no`, `owner_user_no`)
) COMMENT='经营主体：账号名下的经营单位，可选挂证照主体';
ALTER TABLE `mch_entity` ADD COLUMN `pay_observed_request_no` varchar(64) DEFAULT NULL COMMENT '资料投影：最近观察到的提交请求号（只读副本的待查依据）' AFTER `pay_registration_no`;
ALTER TABLE `mch_entity` ADD COLUMN `pay_observed_actor` varchar(64) DEFAULT NULL COMMENT '资料投影：最近观察到的提交操作人' AFTER `pay_observed_request_no`;
ALTER TABLE `mch_entity` ADD COLUMN `pay_next_check_at` bigint NOT NULL DEFAULT 0 COMMENT '资料投影：上次向支付侧核对的时刻（epoch 毫秒），轮询按它排先后' AFTER `pay_observed_actor`;
