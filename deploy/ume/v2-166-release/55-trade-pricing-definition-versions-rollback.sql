-- 55 的回退（审查单 §4）。库：n_trade_full。
-- **先退回旧包，再执行**：新包报价要读新列。表里有一行数据就报错停下：旧的唯一键存不下多版，也存不下两家店的配置。
SELECT DATABASE() AS db;
SET @t = (SELECT COUNT(*) FROM information_schema.tables
          WHERE table_schema = DATABASE() AND table_name = 'ord_pricing_definition');
SET @c = (SELECT COUNT(*) FROM information_schema.columns
          WHERE table_schema = DATABASE() AND table_name = 'ord_pricing_definition' AND column_name = 'revision_no');
SET @n = -1;
SET @sql = IF(@t = 1, 'SELECT COUNT(*) INTO @n FROM ord_pricing_definition', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SELECT @t AS table_exists, @c AS already_changed, @n AS row_count;
-- 不该执行时故意去读一张不存在的表，让脚本在这里报错停下；报错里的表名就是原因。不要带 --force 执行。
SET @sql = CASE WHEN @t <> 1 THEN 'SELECT 1 FROM `STOP_table_missing`'
                WHEN @c <> 1 THEN 'SELECT 1 FROM `STOP_not_applied`'
                WHEN @n <> 0 THEN 'SELECT 1 FROM `STOP_table_not_empty`'
                ELSE 'DO 0' END;
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
ALTER TABLE `ord_pricing_definition`
  DROP CHECK `ck_ord_pricing_definition_status`,
  DROP INDEX `uk_ord_pricing_definition_active`,
  DROP INDEX `uk_ord_pricing_definition_scope`,
  DROP INDEX `uk_ord_pricing_definition_revision`,
  DROP INDEX `uk_ord_pricing_definition_version`,
  DROP COLUMN `active_flag`,
  DROP COLUMN `revision_no`,
  MODIFY COLUMN `template_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '定义编号：同一定义的各版共用',
  MODIFY COLUMN `version_no` bigint DEFAULT NULL COMMENT '版本号，同一定义内递增',
  MODIFY COLUMN `status` varchar(10) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、ACTIVE 生效、DISABLED 停用',
  MODIFY COLUMN `definition_kind` varchar(24) DEFAULT NULL COMMENT '定义类型：TEMPLATE 行业计价模板、STORE_CONFIG 门店计价配置、FEE_RULE 费用规则（服务费、餐位费、包装费）、FREIGHT 运费模板、MANUAL_PRICE 人工改价权限',
  MODIFY COLUMN `scope_type` varchar(16) DEFAULT NULL COMMENT '适用范围：PLATFORM 平台、INDUSTRY 行业、ENTITY 商家主体、STORE 门店',
  MODIFY COLUMN `industry_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用行业：RETAIL 零售、FOOD 餐饮、BEAUTY 美业',
  MODIFY COLUMN `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用商家主体编号（范围为主体或门店时）',
  MODIFY COLUMN `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '适用门店编号（范围为门店时）',
  MODIFY COLUMN `template_code` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '模板编码（行业模板的业务码）',
  MODIFY COLUMN `content` json NULL COMMENT '定义内容：模板规则、门店覆盖项、费用规则、运费首重续重与超区规则、改价额度与最低应付比例等，按类型各有结构',
  MODIFY COLUMN `engine_spec_version` varchar(32) DEFAULT NULL COMMENT '计价引擎规格版本',
  MODIFY COLUMN `rule_catalog_version` varchar(32) DEFAULT NULL COMMENT '规则目录版本',
  MODIFY COLUMN `seed_version` varchar(32) DEFAULT NULL COMMENT '平台初始种子版本（行业模板首次下发时）',
  ADD UNIQUE KEY `uk_ord_pricing_template_code` (`tenant_no`, `industry_code`, `template_code`),
  ADD UNIQUE KEY `uk_ord_pricing_template_no` (`tenant_no`, `template_no`);
