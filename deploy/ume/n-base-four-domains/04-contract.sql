-- n_base 四域迁移 · 收缩（新版本稳定运行、观察期过后另约窗口执行；执行后 09-rollback 不再可用）
USE `n_base`;
ALTER TABLE `mch_chain_store` DROP INDEX `ix_1`, DROP COLUMN `brand_no`;
ALTER TABLE `mch_hq_release` DROP INDEX `ix_hq_release_brand`, DROP COLUMN `brand_no`;
ALTER TABLE `mch_brand` DROP COLUMN `stored_value_status`, DROP COLUMN `scope_revision`;
DROP TABLE `nf_bak_store`, `nf_bak_entity`, `nf_bak_grant`, `nf_bak_designation`, `nf_bak_setting`;
-- 主体集团全部补齐后再收紧（02-migrate 末尾会列出无老板账号的主体）：
-- ALTER TABLE `mch_entity` MODIFY COLUMN `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号';
SELECT 'contracted' AS result;
