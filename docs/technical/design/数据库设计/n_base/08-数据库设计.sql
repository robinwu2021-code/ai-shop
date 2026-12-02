-- n_base 四个域的目标结构与迁移（设计稿，2026-12-02）
-- 说明：docs/technical/design/数据库设计/n_base/08-数据库设计.md
-- 前提：n_platform + n_common 已合并为 n_base（deploy/ume/n-base-merge）。
-- 分三批执行，每批先跑「预检」，预检任何一条返回行就停，不要往下跑。
--   第一批 扩展：只加表、加列、加可空列，旧代码照跑。
--   第二批 回填：数据搬到新列 / 新表；加约束（唯一键、NOT NULL、CHECK）。
--   第三批 收缩：新代码全部上线并观察后，删旧列（brand_no 等）。
-- 本文件是设计稿：正式迁移按各 TDD 拆成编号脚本，列名以 .61 现场 SHOW CREATE TABLE 再核一遍。

USE `n_base`;

-- =====================================================================
-- 第一批 扩展
-- =====================================================================

-- ---------- 1.1 经营主体：集团归属、退出状态 ----------
-- management_no 设计 DDL 已有（可空），代码未写；此处只补索引。status 取值扩展只改注释。
ALTER TABLE `mch_entity`
  MODIFY COLUMN `status` varchar(16) DEFAULT 'ACTIVE'
    COMMENT '经营状态：ACTIVE 正常 / SUSPENDED 商家停用 / FROZEN 运营冻结 / EVICTED 已清退（终态）/ CANCELLED 已注销（终态）',
  ADD KEY `idx_entity_management` (`tenant_no`, `management_no`);

-- ---------- 1.2 连锁（新） ----------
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

-- ---------- 1.3 连锁成员：品牌门店归属改挂连锁 ----------
RENAME TABLE `mch_brand_store_binding` TO `mch_chain_store`;
ALTER TABLE `mch_chain_store`
  ADD COLUMN `chain_no` varchar(32) DEFAULT NULL COMMENT '连锁号（mch_chain）；回填后 NOT NULL' AFTER `binding_no`,
  MODIFY COLUMN `brand_no` varchar(32) DEFAULT NULL COMMENT '已废弃：改用 chain_no，第三批删除',
  ADD KEY `ix_chain_store_chain` (`tenant_no`, `chain_no`, `status`, `store_no`),
  COMMENT = '连锁成员：哪家店从何时到何时属于哪个连锁，一店同时只属于一个连锁';

-- ---------- 1.4 总部下发、结算指定改挂连锁 ----------
ALTER TABLE `mch_hq_release`
  ADD COLUMN `chain_no` varchar(32) DEFAULT NULL COMMENT '下发所属连锁；回填后 NOT NULL' AFTER `entity_no`,
  MODIFY COLUMN `brand_no` varchar(32) DEFAULT NULL COMMENT '已废弃：改用 chain_no，第三批删除',
  ADD KEY `ix_hq_release_chain` (`chain_no`, `status`);
ALTER TABLE `mch_settlement_designation`
  MODIFY COLUMN `subject_type` varchar(16) NOT NULL
    COMMENT '指定对象：CHAIN 连锁（连锁主体）/ ISSUER 发行方；旧值 GROUP 迁为 CHAIN',
  MODIFY COLUMN `subject_no` varchar(64) NOT NULL COMMENT '连锁号或发行方号';

-- ---------- 1.5 品牌瘦身：先改注释，列在第三批删 ----------
ALTER TABLE `mch_brand`
  MODIFY COLUMN `legal_entity_no` varchar(32) DEFAULT NULL COMMENT '商标权利人（经营主体号），可空；有值须同集团。连锁主体见 mch_chain.entity_no',
  MODIFY COLUMN `stored_value_status` varchar(10) NOT NULL DEFAULT 'NONE' COMMENT '已废弃：迁到 mch_chain，第三批删除',
  MODIFY COLUMN `scope_revision` bigint NOT NULL DEFAULT 0 COMMENT '已废弃：迁到 mch_chain，第三批删除',
  COMMENT = '品牌：对外招牌（名称、标志、商标权利人），不直接关联门店、不管钱';

-- ---------- 1.6 门店状态三维（TDD-门店状态三维拆分） ----------
ALTER TABLE `mch_store`
  MODIFY COLUMN `status` varchar(16) DEFAULT 'ACTIVE'
    COMMENT '生命周期：PENDING_OPEN 待开业 / ACTIVE 在用 / DISABLED 商家停用 / CLOSED 已关店（终态）；旧值 READONLY、SUSPENDED 在第二批迁走',
  ADD COLUMN `business_state` varchar(8) NOT NULL DEFAULT 'OPEN' COMMENT '营业：OPEN 营业 / PAUSED 停业' AFTER `status`,
  ADD COLUMN `pause_reason` varchar(16) DEFAULT NULL COMMENT '停业原因：OPS 运营 / ENTITY_FROZEN 主体冻结（B 端开放后加 MERCHANT）' AFTER `business_state`,
  ADD COLUMN `paused_at` datetime(3) DEFAULT NULL COMMENT '停业时间' AFTER `pause_reason`,
  ADD COLUMN `offline_violation_no` varchar(32) DEFAULT NULL COMMENT '强制下线所挂的违规记录号；空 = 未下线' AFTER `paused_at`;

-- =====================================================================
-- 第二批 回填 + 约束
-- =====================================================================

-- ---------- 2.0 预检：任何一条返回行都要先处理，不要往下跑 ----------
-- a 品牌没有总部主体，无法生成连锁主体（人工补 legal_entity_no 或指定连锁主体）
SELECT tenant_no, brand_no, name FROM mch_brand WHERE deleted = 0 AND legal_entity_no IS NULL;
-- b 主体回填不出集团（见 2.1；先跑 2.1 再查）
-- c 各唯一键的存量重复
SELECT entity_no, COUNT(*) FROM mch_store WHERE is_default = 1 AND deleted = 0 GROUP BY entity_no HAVING COUNT(*) > 1;
SELECT entity_no, license_code, COUNT(*) FROM mch_category_license
 WHERE deleted = 0 AND status IN ('PENDING','ACTIVE') GROUP BY entity_no, license_code HAVING COUNT(*) > 1;
SELECT license_no, COUNT(*) FROM mch_category_license GROUP BY license_no HAVING COUNT(*) > 1;
SELECT code_no, COUNT(*) FROM mch_store_code GROUP BY code_no HAVING COUNT(*) > 1;
SELECT token_hash, COUNT(*) FROM mch_store_code WHERE token_hash IS NOT NULL GROUP BY token_hash HAVING COUNT(*) > 1;
SELECT store_no, COUNT(*) FROM mch_store_code WHERE status = 'ACTIVE' AND code_type = 'STORE' GROUP BY store_no HAVING COUNT(*) > 1;
SELECT entity_no, IFNULL(store_no,''), domain, setting_key, COUNT(*) FROM mch_store_setting
 GROUP BY entity_no, IFNULL(store_no,''), domain, setting_key HAVING COUNT(*) > 1;
SELECT release_no, COUNT(*) FROM mch_hq_release GROUP BY release_no HAVING COUNT(*) > 1;
SELECT release_no, store_no, COUNT(*) FROM mch_hq_release_store GROUP BY release_no, store_no HAVING COUNT(*) > 1;
SELECT subject_type, subject_no, COUNT(*) FROM mch_settlement_designation
 WHERE status = 'ACTIVE' AND deleted = 0 GROUP BY subject_type, subject_no HAVING COUNT(*) > 1;
SELECT tenant_no, entity_no, role_code, COUNT(*) FROM mch_role GROUP BY tenant_no, entity_no, role_code HAVING COUNT(*) > 1;
-- d 身份列空值
SELECT 'mch_entity' t, id FROM mch_entity WHERE entity_no IS NULL OR tenant_no IS NULL
UNION ALL SELECT 'mch_store', id FROM mch_store WHERE store_no IS NULL OR entity_no IS NULL OR tenant_no IS NULL
UNION ALL SELECT 'mch_grant', id FROM mch_grant WHERE grant_no IS NULL OR management_no IS NULL OR resource_type IS NULL OR resource_no IS NULL OR tenant_no IS NULL;
-- e B 端数据误入运营表
SELECT 'sys_role' t, id FROM sys_role WHERE end_code = 'BIZ' UNION ALL SELECT 'sys_role_point', id FROM sys_role_point WHERE end_code = 'BIZ';
-- f 授权行的角色码 / 权限码不是「二选一」
SELECT id, grant_kind, role_code, permission_code FROM mch_grant
 WHERE NOT ((grant_kind = 'ROLE' AND permission_code = '') OR (grant_kind = 'PERMISSION' AND role_code = ''));

-- ---------- 2.1 主体回填集团（G02） ----------
-- 规则：集团所有人账号的登录身份 = 主体老板账号的登录身份 → 该主体属于该集团。
UPDATE mch_entity e
  JOIN mch_account oa ON oa.entity_no = e.entity_no AND oa.is_owner = 1 AND oa.deleted = 0
  JOIN mch_account ga ON ga.login_user_no = oa.login_user_no AND ga.deleted = 0
  JOIN mch_group g ON g.owner_actor_no = CONCAT('MCH:', ga.mch_account_no) AND g.deleted = 0
   SET e.management_no = g.management_no
 WHERE e.management_no IS NULL;
-- 回填不出的人工定，清单为空后才能加 NOT NULL：
SELECT entity_no, name FROM mch_entity WHERE deleted = 0 AND management_no IS NULL;

-- ---------- 2.2 连锁存量：每个品牌生成一个同名连锁，连锁号 = 原品牌号 ----------
-- 储值 / 会员 / 营销库里存的「品牌号」值因此不用改（列名改为 chain_no 随各库另做，G48）。
INSERT INTO mch_chain (tenant_no, chain_no, management_no, brand_no, entity_no, name, name_key,
                       status, stored_value_status, scope_revision, created_by, updated_by)
SELECT b.tenant_no, b.brand_no, b.management_no, b.brand_no, b.legal_entity_no,
       b.name, b.name_key, IF(b.status = 'INACTIVE', 'INACTIVE', 'ACTIVE'),
       b.stored_value_status, b.scope_revision, 'SYS:n_base_chain_split', 'SYS:n_base_chain_split'
  FROM mch_brand b
 WHERE b.deleted = 0 AND b.legal_entity_no IS NOT NULL;

UPDATE mch_chain_store s JOIN mch_chain c ON c.tenant_no = s.tenant_no AND c.brand_no = s.brand_no
   SET s.chain_no = c.chain_no WHERE s.chain_no IS NULL;
UPDATE mch_hq_release r JOIN mch_chain c ON c.brand_no = r.brand_no
   SET r.chain_no = c.chain_no WHERE r.chain_no IS NULL;
UPDATE mch_settlement_designation d JOIN mch_chain c ON c.tenant_no = d.tenant_no AND c.brand_no = d.subject_no
   SET d.subject_type = 'CHAIN', d.subject_no = c.chain_no WHERE d.subject_type = 'GROUP';
-- 每个连锁要有一条生效的结算指定（第一版 = 连锁主体，视为已确认）
INSERT INTO mch_settlement_designation (tenant_no, designation_no, subject_type, subject_no, entity_no,
                                        version_index, status, acceptance, effective_at, created_by, updated_by)
SELECT c.tenant_no, CONCAT('SD', RIGHT(c.chain_no, 30)), 'CHAIN', c.chain_no, c.entity_no, 1, 'ACTIVE',
       JSON_OBJECT('source', 'n_base_chain_split', 'note', '迁移生成：第一版 = 原品牌总部主体'),
       CURRENT_TIMESTAMP(3), 'SYS:n_base_chain_split', 'SYS:n_base_chain_split'
  FROM mch_chain c
 WHERE NOT EXISTS (SELECT 1 FROM mch_settlement_designation d
                    WHERE d.tenant_no = c.tenant_no AND d.subject_type = 'CHAIN' AND d.subject_no = c.chain_no);

-- 授权：连锁能力码从 BRAND 资源搬到 CHAIN；brand.manage 另配一条 chain.manage，保持原有能力
UPDATE mch_grant g JOIN mch_chain c ON c.tenant_no = g.tenant_no AND c.brand_no = g.resource_no
   SET g.resource_type = 'CHAIN', g.resource_no = c.chain_no
 WHERE g.resource_type = 'BRAND' AND g.permission_code IN ('chain.goods.release', 'settlement.designate');
INSERT INTO mch_grant (tenant_no, grant_no, management_no, actor_no, resource_type, resource_no, grant_kind,
                       role_code, permission_code, status, valid_from, valid_to, authority_source_type,
                       authority_source_no, delegatable, authority_snapshot, created_by, updated_by)
SELECT g.tenant_no, CONCAT('GC', RIGHT(g.grant_no, 30)), g.management_no, g.actor_no, 'CHAIN', c.chain_no, g.grant_kind,
       g.role_code, 'chain.manage', g.status, g.valid_from, g.valid_to, g.authority_source_type,
       g.authority_source_no, g.delegatable, g.authority_snapshot, 'SYS:n_base_chain_split', 'SYS:n_base_chain_split'
  FROM mch_grant g JOIN mch_chain c ON c.tenant_no = g.tenant_no AND c.brand_no = g.resource_no
 WHERE g.resource_type = 'BRAND' AND g.permission_code = 'brand.manage' AND g.deleted = 0;

-- 连锁拆分校验：三条都应为 0
SELECT COUNT(*) AS brand_without_chain FROM mch_brand b
 WHERE b.deleted = 0 AND NOT EXISTS (SELECT 1 FROM mch_chain c WHERE c.tenant_no = b.tenant_no AND c.brand_no = b.brand_no);
SELECT COUNT(*) AS member_without_chain FROM mch_chain_store WHERE chain_no IS NULL;
SELECT COUNT(*) AS release_without_chain FROM mch_hq_release WHERE chain_no IS NULL;

-- ---------- 2.3 门店状态回填（TDD-门店状态三维拆分 §2 迁移） ----------
-- 迁移前快照：旧规则下能接单的门店
CREATE TEMPORARY TABLE nb_store_before AS
SELECT store_no, (status = 'ACTIVE') AS accepting FROM mch_store WHERE deleted = 0;

UPDATE mch_store SET
  offline_violation_no = IF(status = 'SUSPENDED', CONCAT('LEGACY-', store_no), offline_violation_no),
  status = CASE
    WHEN status = 'READONLY' AND plan_suspended = 1 THEN 'ACTIVE'
    WHEN status = 'READONLY' THEN 'DISABLED'
    WHEN status = 'SUSPENDED' AND operational_review IN ('PENDING', 'REJECTED') THEN 'PENDING_OPEN'
    WHEN status = 'SUSPENDED' THEN 'ACTIVE'
    ELSE status END
WHERE status IN ('READONLY', 'SUSPENDED');
-- LEGACY-* 由应用脚本按 mch_violation（STORE_OFFLINE、该店最近一条）换成真实违规号。

ALTER TABLE `mch_store`
  ADD COLUMN `accepting_orders` tinyint GENERATED ALWAYS AS (
    IF(`status` = 'ACTIVE' AND `business_state` = 'OPEN' AND `offline_violation_no` IS NULL
       AND IFNULL(`plan_suspended`, 0) = 0 AND `deleted` = 0, 1, 0)) STORED
    COMMENT '能否接新单（生成列）：在用 ∧ 营业 ∧ 未下线 ∧ 非套餐只读' AFTER `offline_violation_no`,
  ADD COLUMN `default_entity_no` varchar(32) GENERATED ALWAYS AS (
    IF(`is_default` = 1 AND `deleted` = 0 AND `status` <> 'CLOSED', `entity_no`, NULL)) STORED
    COMMENT '生成列：每主体至多一个默认店',
  ADD KEY `idx_store_accepting` (`entity_no`, `accepting_orders`),
  ADD UNIQUE KEY `uk_store_default_entity` (`default_entity_no`),
  ADD CONSTRAINT `ck_store_status` CHECK (`status` IN ('PENDING_OPEN', 'ACTIVE', 'DISABLED', 'CLOSED')),
  ADD CONSTRAINT `ck_store_business_state` CHECK (`business_state` IN ('OPEN', 'PAUSED'));

-- 对比：迁移前后每店能否接单应一致（返回行即差异，整批停并回滚本节）
SELECT b.store_no, b.accepting AS before_rule, s.accepting_orders AS after_rule
  FROM nb_store_before b JOIN mch_store s ON s.store_no = b.store_no
 WHERE b.accepting <> s.accepting_orders;

-- ---------- 2.4 约束批 ----------
ALTER TABLE `mch_entity`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL COMMENT '租户号',
  MODIFY COLUMN `entity_no` varchar(32) NOT NULL COMMENT '经营主体号，全平台唯一',
  MODIFY COLUMN `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号（mch_group）';
ALTER TABLE `mch_store`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL COMMENT '租户号',
  MODIFY COLUMN `store_no` varchar(32) NOT NULL COMMENT '门店号，业务键，关店后不复用',
  MODIFY COLUMN `entity_no` varchar(32) NOT NULL COMMENT '门店主体：门店自己的交易收款结算的经营主体';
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
ALTER TABLE `mch_qualification` MODIFY COLUMN `qual_no` varchar(64) NOT NULL COMMENT '资质单号，平台内部唯一';
UPDATE mch_store_setting SET store_no = '' WHERE store_no IS NULL;
ALTER TABLE `mch_store_setting`
  MODIFY COLUMN `store_no` varchar(32) NOT NULL DEFAULT '' COMMENT '哪家门店；空串表示主体下各店的默认值',
  ADD UNIQUE KEY `uk_store_setting` (`entity_no`, `store_no`, `domain`, `setting_key`);
ALTER TABLE `mch_store_code`
  ADD COLUMN `active_store_code` varchar(32) GENERATED ALWAYS AS (
    IF(`status` = 'ACTIVE' AND `code_type` = 'STORE', `store_no`, NULL)) STORED
    COMMENT '生成列：每店至多一个有效门店码',
  ADD UNIQUE KEY `uk_store_code_no` (`code_no`),
  ADD UNIQUE KEY `uk_store_code_token` (`token_hash`),
  ADD UNIQUE KEY `uk_store_code_active` (`active_store_code`);
ALTER TABLE `mch_role` DROP INDEX `uk_mch_role`, ADD UNIQUE KEY `uk_mch_role` (`tenant_no`, `entity_no`, `role_code`);
ALTER TABLE `mch_grant`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  MODIFY COLUMN `grant_no` varchar(32) NOT NULL COMMENT '授权号',
  MODIFY COLUMN `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号',
  MODIFY COLUMN `resource_type` varchar(24) NOT NULL
    COMMENT '授权范围类型：SPACE 商户集团 / BRAND 品牌资料 / CHAIN 连锁运营 / ENTITY 主体 / STORE 门店 / PAYMENT_MERCHANT 收款商户（STORE_GROUP 待定）',
  MODIFY COLUMN `resource_no` varchar(32) NOT NULL COMMENT '范围对象编号',
  MODIFY COLUMN `permission_code` varchar(64) NOT NULL COMMENT '授予的权限码（grant_kind=PERMISSION 时有值，否则空串）',
  ADD CONSTRAINT `ck_grant_kind` CHECK ((`grant_kind` = 'ROLE' AND `permission_code` = '')
                                     OR (`grant_kind` = 'PERMISSION' AND `role_code` = ''));
ALTER TABLE `mch_role_point` MODIFY COLUMN `perm_code` varchar(64) NOT NULL COMMENT '权限码，取自功能点目录';
ALTER TABLE `sys_api_resource_point` MODIFY COLUMN `perm_code` varchar(64) NOT NULL COMMENT '该接口涉及的一个权限码';
ALTER TABLE `sys_function_point` MODIFY COLUMN `backend_status` varchar(16) NOT NULL
  COMMENT '后端实现状态：DONE 已实现 / UNIMPLEMENTED 未实现（对所有角色隐藏）';
ALTER TABLE `sys_role` ADD CONSTRAINT `ck_sys_role_not_biz` CHECK (`end_code` <> 'BIZ');
ALTER TABLE `sys_role_point` ADD CONSTRAINT `ck_sys_role_point_not_biz` CHECK (`end_code` <> 'BIZ');

-- =====================================================================
-- 第三批 收缩（新代码全部上线、观察期过后）
-- =====================================================================
-- ALTER TABLE `mch_chain_store` DROP COLUMN `brand_no`;
-- ALTER TABLE `mch_hq_release` DROP COLUMN `brand_no`;
-- ALTER TABLE `mch_brand` DROP COLUMN `stored_value_status`, DROP COLUMN `scope_revision`;
-- ALTER TABLE `ops_staff` DROP COLUMN `roles`;
-- DROP TABLE `mch_service_area_cell`;      -- 读侧确认不再查后
-- DROP TABLE `mch_service_area`;           -- 并入 mch_store_service_area 并核对后
-- DROP TABLE `mch_operating_entity`;       -- 并入 mch_entity 后（G41）

-- =====================================================================
-- 第一批补：加盟合约与门店分组（05 §4.3 / §4.4，2026-12-02 已定）
-- =====================================================================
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
