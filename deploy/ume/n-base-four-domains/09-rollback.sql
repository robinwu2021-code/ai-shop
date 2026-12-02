-- n_base 四域迁移 · 回退到 02-migrate 执行前（04-contract 执行后不可用）
-- 前提：所有连 n_base 的新版本应用已停，换回旧版本 jar 后再启动。连锁 / 加盟 / 分组表里迁移后新写的数据会丢（先导出）。
USE `n_base`;

DROP TEMPORARY TABLE IF EXISTS nf_r1; CREATE TEMPORARY TABLE nf_r1 (ok TINYINT, CONSTRAINT nf_ok_backups_present CHECK (ok = 1));
INSERT INTO nf_r1 SELECT COUNT(*) = 5 FROM information_schema.tables WHERE table_schema = 'n_base'
  AND table_name IN ('nf_bak_store','nf_bak_entity','nf_bak_grant','nf_bak_designation','nf_bak_setting');

-- 约束与生成列
ALTER TABLE `sys_role_point` DROP CHECK `ck_sys_role_point_not_biz`;
ALTER TABLE `sys_role` DROP CHECK `ck_sys_role_not_biz`;
ALTER TABLE `mch_grant` DROP CHECK `ck_grant_kind`;
ALTER TABLE `mch_role` DROP INDEX `uk_mch_role`, ADD UNIQUE KEY `uk_mch_role` (`entity_no`, `role_code`);
ALTER TABLE `mch_store_code` DROP INDEX `uk_store_code_active`, DROP INDEX `uk_store_code_token`, DROP INDEX `uk_store_code_no`, DROP COLUMN `active_store_code`;
ALTER TABLE `mch_store_setting` DROP INDEX `uk_store_setting`, MODIFY COLUMN `store_no` varchar(32) DEFAULT NULL;
UPDATE mch_store_setting s JOIN nf_bak_setting b ON b.id = s.id SET s.store_no = NULL;
ALTER TABLE `mch_category_license` DROP INDEX `uk_category_license_active`, DROP INDEX `uk_category_license_no`, DROP COLUMN `active_key`;
ALTER TABLE `mch_settlement_designation` DROP CHECK `ck_designation_subject`, DROP INDEX `uk_designation_active`, DROP COLUMN `active_subject`;
ALTER TABLE `mch_hq_release_store` DROP INDEX `uk_hq_release_store`;
ALTER TABLE `mch_store` DROP CHECK `ck_store_status`, DROP CHECK `ck_store_business_state`,
  DROP INDEX `uk_store_default_entity`, DROP INDEX `idx_store_accepting`,
  DROP COLUMN `default_entity_no`, DROP COLUMN `accepting_orders`;

-- 数据
START TRANSACTION;
UPDATE mch_store s JOIN nf_bak_store b ON b.id = s.id SET s.status = b.status;
UPDATE mch_grant g JOIN nf_bak_grant b ON b.id = g.id SET g.resource_type = b.resource_type;
DELETE FROM mch_grant WHERE grant_no LIKE 'GCMIG%';
DELETE FROM mch_settlement_designation WHERE designation_no LIKE 'SDMIG%';
UPDATE mch_settlement_designation d JOIN nf_bak_designation b ON b.id = d.id SET d.subject_type = b.subject_type;
UPDATE mch_entity e JOIN nf_bak_entity b ON b.id = e.id SET e.management_no = NULL;
DELETE FROM mch_group WHERE management_no LIKE 'MGSMIG%';
COMMIT;

-- 结构
ALTER TABLE `mch_store` DROP COLUMN `offline_violation_no`, DROP COLUMN `paused_at`, DROP COLUMN `pause_reason`, DROP COLUMN `business_state`;
ALTER TABLE `mch_hq_release` DROP INDEX `uk_hq_release_no`, DROP INDEX `ix_hq_release_chain`, DROP COLUMN `group_nos`, DROP COLUMN `chain_no`,
  MODIFY COLUMN `brand_no` varchar(32) NOT NULL;
ALTER TABLE `mch_chain_store` DROP INDEX `ix_chain_store_chain`, DROP COLUMN `chain_no`, MODIFY COLUMN `brand_no` varchar(32) NOT NULL;
RENAME TABLE `mch_chain_store` TO `mch_brand_store_binding`;
ALTER TABLE `mch_entity` DROP INDEX `idx_entity_management`;
DROP TABLE `mch_store_group_member`, `mch_store_group`, `mch_chain_franchise`, `mch_chain`;
DROP TABLE `nf_bak_store`, `nf_bak_entity`, `nf_bak_grant`, `nf_bak_designation`, `nf_bak_setting`;
-- 留下的无害差异：列宽放大（status 16、permission_code 64、backend_status 16）、NOT NULL 收紧、表 / 列注释。旧代码兼容。
SELECT 'rolled back' AS result;
