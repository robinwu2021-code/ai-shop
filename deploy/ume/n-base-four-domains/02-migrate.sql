-- n_base 四域迁移 · 扩展 + 回填 + 约束（TDD-n_base四域落地 WP1；设计 08-数据库设计）
-- 先跑 01-preflight.sql 并看到 preflight passed。mysql 客户端遇错即停，不要加 --force。
-- 本脚本只增不删：旧列 brand_no 等保留到 04-contract.sql。失败时用 09-rollback.sql 回到执行前。
-- 每节末尾的检查报错 = 该节结果不对，停下排查（检查名见约束名）。
USE `n_base`;
SET SESSION internal_tmp_mem_storage_engine = 'MEMORY';

-- ===== 1 扩展 =====
ALTER TABLE `mch_entity`
  MODIFY COLUMN `status` varchar(16) DEFAULT 'ACTIVE'
    COMMENT '经营状态：ACTIVE 正常 / SUSPENDED 商家停用 / FROZEN 运营冻结 / EVICTED 已清退 / CANCELLED 已注销',
  ADD KEY `idx_entity_management` (`tenant_no`, `management_no`);

CREATE TABLE `mch_chain` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `chain_no` varchar(32) NOT NULL COMMENT '连锁号',
  `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号（mch_group）',
  `brand_no` varchar(32) NOT NULL COMMENT '连锁使用的品牌（mch_brand），须同集团；一个品牌可被多个连锁使用',
  `entity_no` varchar(32) NOT NULL COMMENT '连锁主体：总部兼以连锁名义收款结算的经营主体，须同集团、ACTIVE、进件就绪；更换只经结算指定',
  `name` varchar(100) NOT NULL COMMENT '连锁名',
  `name_key` varchar(100) NOT NULL COMMENT '连锁名规范化值，用于同集团内唯一',
  `status` varchar(10) NOT NULL DEFAULT 'ACTIVE' COMMENT '连锁状态：ACTIVE 启用 / INACTIVE 停用（停用后门店不再视为属于该连锁）',
  `stored_value_status` varchar(10) NOT NULL DEFAULT 'NONE' COMMENT '连锁储值开通状态：NONE 未开通 / ACTIVE 已开通 / SUSPENDED 暂停（自 mch_brand 迁来）',
  `scope_revision` bigint NOT NULL DEFAULT 0 COMMENT '成员门店范围版本，成员变化时递增（自 mch_brand 迁来）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chain_no` (`tenant_no`, `chain_no`),
  UNIQUE KEY `uk_chain_name` (`tenant_no`, `management_no`, `name_key`),
  KEY `ix_chain_brand` (`tenant_no`, `brand_no`),
  KEY `ix_chain_entity` (`tenant_no`, `entity_no`, `status`),
  KEY `ix_chain_group` (`tenant_no`, `management_no`, `status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='连锁：用一个品牌、挂一个经营主体收款结算、统一经营的一组门店';

RENAME TABLE `mch_brand_store_binding` TO `mch_chain_store`;
ALTER TABLE `mch_chain_store`
  ADD COLUMN `chain_no` varchar(32) DEFAULT NULL COMMENT '连锁号（mch_chain）' AFTER `binding_no`,
  MODIFY COLUMN `brand_no` varchar(32) DEFAULT NULL COMMENT '已废弃：改用 chain_no，04-contract 删除',
  ADD KEY `ix_chain_store_chain` (`tenant_no`, `chain_no`, `status`, `store_no`),
  COMMENT = '连锁成员：哪家店从何时到何时属于哪个连锁，一店同时只属于一个连锁';

ALTER TABLE `mch_hq_release`
  ADD COLUMN `chain_no` varchar(32) DEFAULT NULL COMMENT '下发所属连锁' AFTER `entity_no`,
  ADD COLUMN `group_nos` json DEFAULT NULL COMMENT '按分组下发时的分组号' AFTER `store_count`,
  MODIFY COLUMN `brand_no` varchar(32) DEFAULT NULL COMMENT '已废弃：改用 chain_no，04-contract 删除',
  ADD KEY `ix_hq_release_chain` (`chain_no`, `status`);

ALTER TABLE `mch_settlement_designation`
  MODIFY COLUMN `subject_type` varchar(16) NOT NULL COMMENT '指定对象：CHAIN 连锁（连锁主体）/ ISSUER 发行方',
  MODIFY COLUMN `subject_no` varchar(64) NOT NULL COMMENT '连锁号或发行方号';

ALTER TABLE `mch_brand`
  MODIFY COLUMN `legal_entity_no` varchar(32) DEFAULT NULL COMMENT '商标权利人（经营主体号），可空；连锁主体见 mch_chain.entity_no',
  COMMENT = '品牌：对外招牌（名称、标志、商标权利人），不直接关联门店、不管钱';

ALTER TABLE `mch_store`
  MODIFY COLUMN `status` varchar(16) DEFAULT 'ACTIVE'
    COMMENT '生命周期：PENDING_OPEN 待开业 / ACTIVE 在用 / DISABLED 商家停用 / CLOSED 已关店',
  ADD COLUMN `business_state` varchar(8) NOT NULL DEFAULT 'OPEN' COMMENT '营业：OPEN 营业 / PAUSED 停业' AFTER `status`,
  ADD COLUMN `pause_reason` varchar(16) DEFAULT NULL COMMENT '停业原因：OPS 运营 / ENTITY_FROZEN 主体冻结' AFTER `business_state`,
  ADD COLUMN `paused_at` datetime(3) DEFAULT NULL COMMENT '停业时间' AFTER `pause_reason`,
  ADD COLUMN `offline_violation_no` varchar(32) DEFAULT NULL COMMENT '强制下线所挂的违规记录号；空 = 未下线' AFTER `paused_at`;

CREATE TABLE `mch_chain_franchise` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `franchise_no` varchar(32) NOT NULL COMMENT '加盟合约号',
  `chain_no` varchar(32) NOT NULL COMMENT '连锁号',
  `store_no` varchar(32) NOT NULL COMMENT '加盟门店号',
  `franchisee_entity_no` varchar(32) NOT NULL COMMENT '加盟主体（= 门店主体，属另一集团）',
  `franchisee_management_no` varchar(32) NOT NULL COMMENT '加盟主所在集团',
  `status` varchar(10) NOT NULL COMMENT 'INVITED 已邀请 / ACTIVE 生效 / DECLINED 已拒绝 / ENDED 已结束',
  `effective_from` datetime(3) DEFAULT NULL COMMENT '生效时间（接受邀请时写）',
  `effective_to` datetime(3) DEFAULT NULL COMMENT '结束时间；空 = 长期',
  `fee_rule` json DEFAULT NULL COMMENT '费用规则：{"monthlyFee":…, "revenueShareBp":…}',
  `bill_day` tinyint DEFAULT NULL COMMENT '每月出账日 1–28',
  `permissions` json DEFAULT NULL COMMENT '权限开关：{"hqViewMemberDetail":bool, "storeKeepLocalPrice":bool, …}',
  `grant_no` varchar(32) DEFAULT NULL COMMENT '接受时生成的跨集团授权（mch_grant），退出时一并撤销',
  `active_store_no` varchar(32) GENERATED ALWAYS AS (IF(`status` IN ('INVITED','ACTIVE') AND `deleted` = 0, `store_no`, NULL)) STORED COMMENT '生成列：每店至多一条邀请中或生效',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_franchise_no` (`tenant_no`, `franchise_no`),
  UNIQUE KEY `uk_franchise_active` (`tenant_no`, `active_store_no`),
  KEY `ix_franchise_chain` (`tenant_no`, `chain_no`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='加盟合约：只用于跨集团加盟的门店；邀请、接受、结束都在这一行';

CREATE TABLE `mch_store_group` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `group_no` varchar(32) NOT NULL COMMENT '门店分组号',
  `chain_no` varchar(32) NOT NULL COMMENT '所属连锁',
  `name` varchar(64) NOT NULL COMMENT '分组名，连锁内唯一',
  `release_rule` varchar(16) NOT NULL DEFAULT 'UNIFIED' COMMENT '下发规则：UNIFIED 统一价 / FLOAT 浮动 / PROMOTION_ONLY 只下发活动',
  `float_bp` int DEFAULT NULL COMMENT 'FLOAT 时的浮动幅度（万分比，可负）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_group_no` (`tenant_no`, `group_no`),
  UNIQUE KEY `uk_store_group_name` (`tenant_no`, `chain_no`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店分组：只在连锁内，用于下发范围与区域角色';

CREATE TABLE `mch_store_group_member` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `group_no` varchar(32) NOT NULL COMMENT '门店分组号',
  `store_no` varchar(32) NOT NULL COMMENT '门店号（须是该连锁的生效成员）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_group_member` (`tenant_no`, `group_no`, `store_no`),
  KEY `ix_store_group_member_store` (`tenant_no`, `store_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店分组成员（整组覆盖保存，不留历史）';


-- ===== 2 回填 =====
-- 回退用的原值快照（普通表，04-contract 删除）
CREATE TABLE nf_bak_store AS SELECT id, status FROM mch_store;
CREATE TABLE nf_bak_entity AS SELECT id FROM mch_entity WHERE management_no IS NULL;
CREATE TABLE nf_bak_grant AS SELECT id, resource_type FROM mch_grant;
CREATE TABLE nf_bak_designation AS SELECT id, subject_type FROM mch_settlement_designation;
CREATE TABLE nf_bak_setting AS SELECT id FROM mch_store_setting WHERE store_no IS NULL;
START TRANSACTION;

-- 2.1 主体归集团：老板账号即集团所有人（与 StoreRoleGrants#ensureManagement 同规则）；没有集团的老板新建一个
DROP TEMPORARY TABLE IF EXISTS nf_owner;
CREATE TEMPORARY TABLE nf_owner AS
SELECT e.tenant_no, e.entity_no, e.name,
       (SELECT IF(a.user_no IS NOT NULL, CONCAT('USER:', a.user_no), CONCAT('MCH:', a.mch_account_no))
          FROM mch_account a WHERE a.tenant_no = e.tenant_no AND a.entity_no = e.entity_no AND a.is_owner = 1
           AND a.status = 'ACTIVE' AND a.deleted = 0 ORDER BY a.id LIMIT 1) AS owner_actor,
       (SELECT a.mch_account_no FROM mch_account a WHERE a.tenant_no = e.tenant_no AND a.entity_no = e.entity_no
           AND a.is_owner = 1 AND a.status = 'ACTIVE' AND a.deleted = 0 ORDER BY a.id LIMIT 1) AS owner_account
  FROM mch_entity e WHERE e.management_no IS NULL AND e.deleted = 0;
INSERT INTO mch_group (tenant_no, management_no, name, owner_actor_no, status, bootstrap_source_account_no, auth_revision,
                       created_by, updated_by)
SELECT o.tenant_no, CONCAT('MGSMIG', LPAD(MIN(e.id), 12, '0')), MIN(o.name), o.owner_actor, 'ACTIVE', MIN(o.owner_account), 0,
       'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM nf_owner o JOIN mch_entity e ON e.entity_no = o.entity_no
 WHERE o.owner_actor IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM mch_group g WHERE g.tenant_no = o.tenant_no AND g.owner_actor_no = o.owner_actor
                      AND g.status = 'ACTIVE' AND g.deleted = 0)
 GROUP BY o.tenant_no, o.owner_actor;
UPDATE mch_entity e JOIN nf_owner o ON o.entity_no = e.entity_no
   SET e.management_no = (SELECT g.management_no FROM mch_group g WHERE g.tenant_no = o.tenant_no AND g.owner_actor_no = o.owner_actor
                           AND g.status = 'ACTIVE' AND g.deleted = 0 ORDER BY g.id LIMIT 1)
 WHERE e.management_no IS NULL;
-- 没有老板账号的主体回填不出集团：列出来，不阻断（management_no 暂不改 NOT NULL，见 04-contract）
SELECT entity_no, name FROM mch_entity WHERE deleted = 0 AND management_no IS NULL;

-- 2.2 每个品牌生成一个同名连锁，连锁号 = 原品牌号（储值 / 会员 / 营销库存的值不用改）
INSERT INTO mch_chain (tenant_no, chain_no, management_no, brand_no, entity_no, name, name_key, status,
                       stored_value_status, scope_revision, created_by, updated_by)
SELECT b.tenant_no, b.brand_no, b.management_no, b.brand_no, b.legal_entity_no, b.name, b.name_key,
       IF(b.status = 'ACTIVE', 'ACTIVE', 'INACTIVE'), b.stored_value_status, b.scope_revision,
       'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM mch_brand b WHERE b.deleted = 0;
UPDATE mch_chain_store SET chain_no = brand_no WHERE chain_no IS NULL;
UPDATE mch_hq_release SET chain_no = brand_no WHERE chain_no IS NULL;
UPDATE mch_settlement_designation SET subject_type = 'CHAIN' WHERE subject_type = 'GROUP';
INSERT INTO mch_settlement_designation (tenant_no, designation_no, subject_type, subject_no, entity_no, version_index, status,
                                        acceptance, effective_at, created_by, updated_by)
SELECT c.tenant_no, CONCAT('SDMIG', LPAD(c.id, 12, '0')), 'CHAIN', c.chain_no, c.entity_no, 1, 'ACTIVE',
       JSON_OBJECT('source', 'n_base_four_domains', 'note', '迁移生成：第一版 = 原品牌总部主体'),
       CURRENT_TIMESTAMP(3), 'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM mch_chain c
 WHERE NOT EXISTS (SELECT 1 FROM mch_settlement_designation d
                    WHERE d.tenant_no = c.tenant_no AND d.subject_type = 'CHAIN' AND d.subject_no = c.chain_no);

-- 2.3 授权：连锁运营能力码从 BRAND 资源搬到 CHAIN；持 brand.manage 的另配 chain.manage
UPDATE mch_grant SET resource_type = 'CHAIN'
 WHERE resource_type = 'BRAND' AND permission_code IN ('chain.goods.release', 'settlement.designate', 'settlement.accept');
INSERT INTO mch_grant (tenant_no, grant_no, management_no, actor_no, resource_type, resource_no, grant_kind, role_code,
                       permission_code, status, valid_from, valid_to, authority_source_type, authority_source_no, delegatable,
                       authority_snapshot, created_by, updated_by)
SELECT g.tenant_no, CONCAT('GCMIG', LPAD(g.id, 12, '0')), g.management_no, g.actor_no, 'CHAIN', g.resource_no, g.grant_kind,
       g.role_code, 'chain.manage', g.status, g.valid_from, g.valid_to, g.authority_source_type, g.authority_source_no,
       g.delegatable, g.authority_snapshot, 'SYS:n_base_four_domains', 'SYS:n_base_four_domains'
  FROM mch_grant g
 WHERE g.resource_type = 'BRAND' AND g.permission_code = 'brand.manage' AND g.deleted = 0;

-- 2.4 门店状态三维（TDD-门店状态三维拆分 §迁移）
DROP TEMPORARY TABLE IF EXISTS nf_store_before;
CREATE TEMPORARY TABLE nf_store_before AS
SELECT store_no, IF(status = 'ACTIVE' AND IFNULL(deleted, 0) = 0, 1, 0) AS accepting FROM mch_store;
UPDATE mch_store SET
  offline_violation_no = IF(status = 'SUSPENDED' AND IFNULL(operational_review, '') NOT IN ('PENDING', 'REJECTED'), 'LEGACY', offline_violation_no),
  status = CASE
    WHEN status = 'READONLY' AND plan_suspended = 1 THEN 'ACTIVE'
    WHEN status = 'READONLY' THEN 'DISABLED'
    WHEN status = 'SUSPENDED' AND operational_review IN ('PENDING', 'REJECTED') THEN 'PENDING_OPEN'
    WHEN status = 'SUSPENDED' THEN 'ACTIVE'
    ELSE status END
 WHERE status IN ('READONLY', 'SUSPENDED');

COMMIT;

-- ===== 3 生成列与约束 =====
ALTER TABLE `mch_store`
  ADD COLUMN `accepting_orders` tinyint GENERATED ALWAYS AS (
    IF(`status` = 'ACTIVE' AND `business_state` = 'OPEN' AND `offline_violation_no` IS NULL
       AND IFNULL(`plan_suspended`, 0) = 0 AND IFNULL(`deleted`, 0) = 0, 1, 0)) STORED
    COMMENT '能否接新单（生成列）：在用 ∧ 营业 ∧ 未下线 ∧ 非套餐只读' AFTER `offline_violation_no`,
  ADD COLUMN `default_entity_no` varchar(32) GENERATED ALWAYS AS (
    IF(`is_default` = 1 AND IFNULL(`deleted`, 0) = 0 AND `status` <> 'CLOSED', `entity_no`, NULL)) STORED
    COMMENT '生成列：每主体至多一个默认店',
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `store_no` varchar(32) NOT NULL COMMENT '门店号',
  MODIFY COLUMN `entity_no` varchar(32) NOT NULL COMMENT '门店主体：门店自己的交易收款结算的经营主体',
  ADD KEY `idx_store_accepting` (`entity_no`, `accepting_orders`),
  ADD UNIQUE KEY `uk_store_default_entity` (`default_entity_no`),
  ADD CONSTRAINT `ck_store_status` CHECK (`status` IN ('PENDING_OPEN', 'ACTIVE', 'DISABLED', 'CLOSED')),
  ADD CONSTRAINT `ck_store_business_state` CHECK (`business_state` IN ('OPEN', 'PAUSED'));

-- 迁移前后每店能否接单一致（返回行即差异）
SELECT b.store_no, b.accepting AS before_rule, s.accepting_orders AS after_rule
  FROM nf_store_before b JOIN mch_store s ON s.store_no = b.store_no WHERE b.accepting <> s.accepting_orders;
DROP TEMPORARY TABLE IF EXISTS nf_c10; CREATE TEMPORARY TABLE nf_c10 (ok TINYINT, CONSTRAINT nf_ok_store_accepting_unchanged CHECK (ok = 1));
INSERT INTO nf_c10 SELECT COUNT(*) = 0 FROM nf_store_before b JOIN mch_store s ON s.store_no = b.store_no
 WHERE b.accepting <> s.accepting_orders;

ALTER TABLE `mch_entity`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `entity_no` varchar(32) NOT NULL COMMENT '经营主体号';
ALTER TABLE `mch_chain_store` MODIFY COLUMN `chain_no` varchar(32) NOT NULL COMMENT '连锁号（mch_chain）';
ALTER TABLE `mch_hq_release`
  MODIFY COLUMN `chain_no` varchar(32) NOT NULL COMMENT '下发所属连锁',
  ADD UNIQUE KEY `uk_hq_release_no` (`release_no`);
ALTER TABLE `mch_hq_release_store` ADD UNIQUE KEY `uk_hq_release_store` (`release_no`, `store_no`);
ALTER TABLE `mch_settlement_designation`
  ADD COLUMN `active_subject` varchar(80) GENERATED ALWAYS AS (
    IF(`status` = 'ACTIVE' AND `deleted` = 0, CONCAT(`subject_type`, ':', `subject_no`), NULL)) STORED
    COMMENT '生成列：每个连锁 / 发行方至多一条生效',
  ADD UNIQUE KEY `uk_designation_active` (`tenant_no`, `active_subject`),
  ADD CONSTRAINT `ck_designation_subject` CHECK (`subject_type` IN ('CHAIN', 'ISSUER'));
ALTER TABLE `mch_category_license`
  ADD COLUMN `active_key` varchar(80) GENERATED ALWAYS AS (
    IF(`status` IN ('PENDING', 'ACTIVE') AND `deleted` = 0, CONCAT(`entity_no`, ':', `license_code`), NULL)) STORED
    COMMENT '生成列：同主体同授权码至多一条在审或生效',
  ADD UNIQUE KEY `uk_category_license_no` (`license_no`),
  ADD UNIQUE KEY `uk_category_license_active` (`active_key`);
UPDATE mch_store_setting SET store_no = '' WHERE store_no IS NULL;
ALTER TABLE `mch_store_setting`
  MODIFY COLUMN `store_no` varchar(32) NOT NULL DEFAULT '' COMMENT '哪家门店；空串表示主体下各店的默认值',
  ADD UNIQUE KEY `uk_store_setting` (`entity_no`, `store_no`, `domain`, `setting_key`);
ALTER TABLE `mch_store_code`
  ADD COLUMN `active_store_code` varchar(32) GENERATED ALWAYS AS (
    IF(`status` = 'ACTIVE' AND `code_type` = 'STORE', `store_no`, NULL)) STORED COMMENT '生成列：每店至多一个有效门店码',
  ADD UNIQUE KEY `uk_store_code_no` (`code_no`),
  ADD UNIQUE KEY `uk_store_code_token` (`token_hash`),
  ADD UNIQUE KEY `uk_store_code_active` (`active_store_code`);
ALTER TABLE `mch_role` DROP INDEX `uk_mch_role`, ADD UNIQUE KEY `uk_mch_role` (`tenant_no`, `entity_no`, `role_code`);
ALTER TABLE `mch_grant`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '服务端可信租户号',
  MODIFY COLUMN `grant_no` varchar(32) NOT NULL COMMENT '授权号',
  MODIFY COLUMN `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号（被授权方所在集团；跨集团加盟时为连锁所在集团）',
  MODIFY COLUMN `resource_type` varchar(24) NOT NULL
    COMMENT '授权范围：SPACE 集团 / BRAND 品牌资料 / CHAIN 连锁运营 / STORE_GROUP 门店分组 / ENTITY 主体 / STORE 门店 / PAYMENT_MERCHANT 收款商户',
  MODIFY COLUMN `resource_no` varchar(32) NOT NULL COMMENT '范围对象编号',
  MODIFY COLUMN `permission_code` varchar(64) NOT NULL DEFAULT '' COMMENT '授予的权限码（PERMISSION 时有值，否则空串）',
  ADD CONSTRAINT `ck_grant_kind` CHECK ((`grant_kind` = 'ROLE' AND `permission_code` = '')
                                     OR (`grant_kind` = 'PERMISSION' AND `role_code` = ''));
ALTER TABLE `sys_function_point` MODIFY COLUMN `backend_status` varchar(16) NOT NULL
  COMMENT '后端实现状态：DONE 已实现 / UNIMPLEMENTED 未实现（对所有角色隐藏）';
ALTER TABLE `sys_role` ADD CONSTRAINT `ck_sys_role_not_biz` CHECK (`end_code` <> 'BIZ');
ALTER TABLE `sys_role_point` ADD CONSTRAINT `ck_sys_role_point_not_biz` CHECK (`end_code` <> 'BIZ');

-- ===== 4 结果检查 =====
DROP TEMPORARY TABLE IF EXISTS nf_c20; CREATE TEMPORARY TABLE nf_c20 (ok TINYINT, CONSTRAINT nf_ok_every_brand_has_chain CHECK (ok = 1));
INSERT INTO nf_c20 SELECT COUNT(*) = 0 FROM mch_brand b WHERE b.deleted = 0
   AND NOT EXISTS (SELECT 1 FROM mch_chain c WHERE c.tenant_no = b.tenant_no AND c.chain_no = b.brand_no);
DROP TEMPORARY TABLE IF EXISTS nf_c21; CREATE TEMPORARY TABLE nf_c21 (ok TINYINT, CONSTRAINT nf_ok_every_chain_has_designation CHECK (ok = 1));
INSERT INTO nf_c21 SELECT COUNT(*) = 0 FROM mch_chain c WHERE NOT EXISTS (SELECT 1 FROM mch_settlement_designation d
   WHERE d.tenant_no = c.tenant_no AND d.subject_type = 'CHAIN' AND d.subject_no = c.chain_no AND d.status = 'ACTIVE');
SELECT (SELECT COUNT(*) FROM mch_chain) chains, (SELECT COUNT(*) FROM mch_chain_store) members,
       (SELECT COUNT(*) FROM mch_store WHERE accepting_orders = 1) accepting_stores,
       (SELECT COUNT(*) FROM mch_entity WHERE management_no IS NULL AND deleted = 0) entities_without_group;
SELECT 'migrated' AS result;
