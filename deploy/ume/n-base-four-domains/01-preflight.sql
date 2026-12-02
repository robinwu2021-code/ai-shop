-- n_base 四域迁移 · 只读预检（TDD-n_base四域落地 WP1；设计 docs/technical/design/数据库设计/n_base/08）
-- 前提：n-base-merge 已执行（n_base 有 97 张表）。任何一项不过就报错停下，不改任何业务表。
-- 每项 = 一张带具名 CHECK 的临时表；报错信息里的约束名就是检查名，前一条 SELECT 列出具体行。
USE `n_base`;

-- a 已经跑过（mch_chain 已存在）
SELECT table_name FROM information_schema.tables WHERE table_schema='n_base' AND table_name IN ('mch_chain','mch_chain_store','mch_chain_franchise','mch_store_group','mch_store_group_member');
DROP TEMPORARY TABLE IF EXISTS nf_c1; CREATE TEMPORARY TABLE nf_c1 (ok TINYINT, CONSTRAINT nf_ok_not_yet_migrated CHECK (ok = 1));
INSERT INTO nf_c1 SELECT COUNT(*) = 0 FROM information_schema.tables WHERE table_schema='n_base'
  AND table_name IN ('mch_chain','mch_chain_store','mch_chain_franchise','mch_store_group','mch_store_group_member');

-- b 合库已完成
DROP TEMPORARY TABLE IF EXISTS nf_c2; CREATE TEMPORARY TABLE nf_c2 (ok TINYINT, CONSTRAINT nf_ok_merge_done CHECK (ok = 1));
INSERT INTO nf_c2 SELECT COUNT(*) = 4 FROM information_schema.tables WHERE table_schema='n_base'
  AND table_name IN ('mch_brand','mch_brand_store_binding','mch_store','sys_role');

-- c 品牌必须有总部主体（它将成为连锁主体）
SELECT tenant_no, brand_no, name FROM mch_brand WHERE deleted = 0 AND legal_entity_no IS NULL;
DROP TEMPORARY TABLE IF EXISTS nf_c3; CREATE TEMPORARY TABLE nf_c3 (ok TINYINT, CONSTRAINT nf_ok_brand_has_hq_entity CHECK (ok = 1));
INSERT INTO nf_c3 SELECT COUNT(*) = 0 FROM mch_brand WHERE deleted = 0 AND legal_entity_no IS NULL;

-- d 身份列空值（回填后要改 NOT NULL）
SELECT 'mch_entity' t, id FROM mch_entity WHERE entity_no IS NULL OR tenant_no IS NULL
UNION ALL SELECT 'mch_store', id FROM mch_store WHERE store_no IS NULL OR entity_no IS NULL OR tenant_no IS NULL
UNION ALL SELECT 'mch_grant', id FROM mch_grant WHERE grant_no IS NULL OR management_no IS NULL OR resource_type IS NULL OR resource_no IS NULL OR tenant_no IS NULL;
DROP TEMPORARY TABLE IF EXISTS nf_c4; CREATE TEMPORARY TABLE nf_c4 (ok TINYINT, CONSTRAINT nf_ok_identity_not_null CHECK (ok = 1));
INSERT INTO nf_c4 SELECT (SELECT COUNT(*) FROM mch_entity WHERE entity_no IS NULL OR tenant_no IS NULL)
  + (SELECT COUNT(*) FROM mch_store WHERE store_no IS NULL OR entity_no IS NULL OR tenant_no IS NULL)
  + (SELECT COUNT(*) FROM mch_grant WHERE grant_no IS NULL OR management_no IS NULL OR resource_type IS NULL OR resource_no IS NULL OR tenant_no IS NULL) = 0;

-- e 将要加的唯一键：存量不得重复
SELECT 'default_store' k, entity_no FROM mch_store WHERE is_default = 1 AND deleted = 0 AND status <> 'CLOSED' GROUP BY entity_no HAVING COUNT(*) > 1
UNION ALL SELECT 'license_active', CONCAT(entity_no, ':', license_code) FROM mch_category_license WHERE deleted = 0 AND status IN ('PENDING','ACTIVE') GROUP BY entity_no, license_code HAVING COUNT(*) > 1
UNION ALL SELECT 'license_no', license_no FROM mch_category_license GROUP BY license_no HAVING COUNT(*) > 1
UNION ALL SELECT 'code_no', code_no FROM mch_store_code GROUP BY code_no HAVING COUNT(*) > 1
UNION ALL SELECT 'code_token', token_hash FROM mch_store_code WHERE token_hash IS NOT NULL GROUP BY token_hash HAVING COUNT(*) > 1
UNION ALL SELECT 'code_active', store_no FROM mch_store_code WHERE status = 'ACTIVE' AND code_type = 'STORE' GROUP BY store_no HAVING COUNT(*) > 1
UNION ALL SELECT 'setting', k FROM (SELECT CONCAT(entity_no, ':', IFNULL(store_no, ''), ':', domain, ':', setting_key) k FROM mch_store_setting) x GROUP BY k HAVING COUNT(*) > 1
UNION ALL SELECT 'release_no', release_no FROM mch_hq_release WHERE release_no IS NOT NULL GROUP BY release_no HAVING COUNT(*) > 1
UNION ALL SELECT 'release_store', CONCAT(release_no, ':', store_no) FROM mch_hq_release_store GROUP BY release_no, store_no HAVING COUNT(*) > 1
UNION ALL SELECT 'designation_active', CONCAT(subject_type, ':', subject_no) FROM mch_settlement_designation WHERE status = 'ACTIVE' AND deleted = 0 GROUP BY subject_type, subject_no HAVING COUNT(*) > 1
UNION ALL SELECT 'role', CONCAT(tenant_no, ':', entity_no, ':', role_code) FROM mch_role GROUP BY tenant_no, entity_no, role_code HAVING COUNT(*) > 1;
DROP TEMPORARY TABLE IF EXISTS nf_c5; CREATE TEMPORARY TABLE nf_c5 (ok TINYINT, CONSTRAINT nf_ok_no_duplicate_keys CHECK (ok = 1));
INSERT INTO nf_c5 SELECT
    (SELECT COUNT(*) FROM (SELECT entity_no FROM mch_store WHERE is_default = 1 AND deleted = 0 AND status <> 'CLOSED' GROUP BY entity_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_category_license WHERE deleted = 0 AND status IN ('PENDING','ACTIVE') GROUP BY entity_no, license_code HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_category_license GROUP BY license_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_store_code GROUP BY code_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_store_code WHERE token_hash IS NOT NULL GROUP BY token_hash HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_store_code WHERE status = 'ACTIVE' AND code_type = 'STORE' GROUP BY store_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT k FROM (SELECT CONCAT(entity_no, ':', IFNULL(store_no, ''), ':', domain, ':', setting_key) k FROM mch_store_setting) y GROUP BY k HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_hq_release WHERE release_no IS NOT NULL GROUP BY release_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_hq_release_store GROUP BY release_no, store_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_settlement_designation WHERE status = 'ACTIVE' AND deleted = 0 GROUP BY subject_type, subject_no HAVING COUNT(*) > 1) x)
  + (SELECT COUNT(*) FROM (SELECT 1 FROM mch_role GROUP BY tenant_no, entity_no, role_code HAVING COUNT(*) > 1) x) = 0;

-- f B 端数据误入运营表；授权行角色码 / 权限码不是二选一
SELECT 'sys_role' t, id FROM sys_role WHERE end_code = 'BIZ' UNION ALL SELECT 'sys_role_point', id FROM sys_role_point WHERE end_code = 'BIZ'
UNION ALL SELECT 'mch_grant', id FROM mch_grant WHERE NOT ((grant_kind = 'ROLE' AND permission_code = '') OR (grant_kind = 'PERMISSION' AND role_code = ''));
DROP TEMPORARY TABLE IF EXISTS nf_c6; CREATE TEMPORARY TABLE nf_c6 (ok TINYINT, CONSTRAINT nf_ok_role_tables_clean CHECK (ok = 1));
INSERT INTO nf_c6 SELECT (SELECT COUNT(*) FROM sys_role WHERE end_code = 'BIZ') + (SELECT COUNT(*) FROM sys_role_point WHERE end_code = 'BIZ')
  + (SELECT COUNT(*) FROM mch_grant WHERE NOT ((grant_kind = 'ROLE' AND permission_code = '') OR (grant_kind = 'PERMISSION' AND role_code = ''))) = 0;

-- g 门店旧状态只有已知值
SELECT status, COUNT(*) FROM mch_store GROUP BY status;
DROP TEMPORARY TABLE IF EXISTS nf_c7; CREATE TEMPORARY TABLE nf_c7 (ok TINYINT, CONSTRAINT nf_ok_store_status_known CHECK (ok = 1));
INSERT INTO nf_c7 SELECT COUNT(*) = 0 FROM mch_store WHERE status IS NULL OR status NOT IN ('PENDING_OPEN','ACTIVE','READONLY','SUSPENDED','CLOSED');

-- 只读信息：将受影响的行数
SELECT (SELECT COUNT(*) FROM mch_brand WHERE deleted = 0) brands, (SELECT COUNT(*) FROM mch_brand_store_binding) bindings,
       (SELECT COUNT(*) FROM mch_hq_release) releases, (SELECT COUNT(*) FROM mch_settlement_designation) designations,
       (SELECT COUNT(*) FROM mch_entity WHERE management_no IS NULL AND deleted = 0) entities_without_group;
SELECT 'preflight passed' AS result;
