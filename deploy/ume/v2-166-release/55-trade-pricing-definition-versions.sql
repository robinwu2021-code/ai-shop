-- 55：计价定义换键与加列（审查单-交易库-计价定义换键与加列-2026-12-23）。
-- 库：n_trade_full。**结构用户 2026-12-24 已批准；在正式库执行还没有批准，没有执行过。先改表，再换包。**
-- 语句与审查单 §3、模块迁移 V22__pricing_definition_versions.sql 逐字相同。表里有数据、或已经执行过，会报错停下。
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
                WHEN @c <> 0 THEN 'SELECT 1 FROM `STOP_already_applied`'
                WHEN @n <> 0 THEN 'SELECT 1 FROM `STOP_table_not_empty`'
                ELSE 'DO 0' END;
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
ALTER TABLE `ord_pricing_definition`
  MODIFY COLUMN `template_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '定义编号：系统生成，同一定义的各版共用',
  MODIFY COLUMN `version_no` bigint NOT NULL COMMENT '版本号，同一定义内从 1 递增',
  MODIFY COLUMN `status` varchar(10) COLLATE utf8mb4_bin NOT NULL COMMENT '版本状态：DRAFT 草稿、ACTIVE 生效、DISABLED 停用；同一范围至多一版 ACTIVE',
  MODIFY COLUMN `definition_kind` varchar(24) COLLATE utf8mb4_bin NOT NULL COMMENT '定义类型：TEMPLATE 行业计价模板、STORE_CONFIG 门店计价配置、FEE_RULE 费用规则（服务费、餐位费、包装费）、FREIGHT 运费模板、MANUAL_PRICE 人工改价权限',
  MODIFY COLUMN `scope_type` varchar(16) NOT NULL COMMENT '适用范围：PLATFORM 平台、INDUSTRY 行业、ENTITY 商家主体、STORE 门店',
  MODIFY COLUMN `industry_code` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '适用行业：RETAIL 零售、FOOD 餐饮、BEAUTY 美业；不分行业为空串',
  MODIFY COLUMN `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '适用商家主体编号；范围不到主体为空串',
  MODIFY COLUMN `store_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '适用门店编号；范围不到门店为空串',
  MODIFY COLUMN `template_code` varchar(64) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '范围内的业务码：模板编码、费用规则号；门店配置为空串',
  MODIFY COLUMN `content` json NOT NULL COMMENT '定义内容：模板规则、门店覆盖项与生效结果、费用规则、改价额度等，按类型各有结构',
  MODIFY COLUMN `engine_spec_version` varchar(64) DEFAULT NULL COMMENT '计价引擎规格版本',
  MODIFY COLUMN `rule_catalog_version` varchar(64) DEFAULT NULL COMMENT '规则目录版本（64 位摘要）',
  MODIFY COLUMN `seed_version` varchar(64) DEFAULT NULL COMMENT '平台初始种子版本（行业模板首次下发时）',
  ADD COLUMN `revision_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '这一版的编号，报价头的 store_revision_no、template_revision_no 存的就是它' AFTER `version_no`,
  ADD COLUMN `active_flag` tinyint GENERATED ALWAYS AS (CASE WHEN `status` = 'ACTIVE' AND `deleted` = 0 THEN 1 END) STORED COMMENT '生效的那一版 = 1，其余为空；配合唯一键保证同一范围至多一版生效' AFTER `status`,
  DROP INDEX `uk_ord_pricing_template_no`,
  DROP INDEX `uk_ord_pricing_template_code`,
  ADD UNIQUE KEY `uk_ord_pricing_definition_version` (`tenant_no`, `template_no`, `version_no`),
  ADD UNIQUE KEY `uk_ord_pricing_definition_revision` (`tenant_no`, `revision_no`),
  ADD UNIQUE KEY `uk_ord_pricing_definition_scope` (`tenant_no`, `definition_kind`, `industry_code`, `entity_no`, `store_no`, `template_code`, `version_no`),
  ADD UNIQUE KEY `uk_ord_pricing_definition_active` (`tenant_no`, `definition_kind`, `industry_code`, `entity_no`, `store_no`, `template_code`, `active_flag`),
  ADD CONSTRAINT `ck_ord_pricing_definition_status` CHECK (`status` IN ('DRAFT', 'ACTIVE', 'DISABLED'));
SELECT COUNT(*) AS new_columns_2 FROM information_schema.columns WHERE table_schema = DATABASE()
 AND table_name = 'ord_pricing_definition' AND column_name IN ('revision_no', 'active_flag');
SELECT COUNT(DISTINCT index_name) AS new_unique_keys_4 FROM information_schema.statistics WHERE table_schema = DATABASE()
 AND table_name = 'ord_pricing_definition' AND index_name LIKE 'uk_ord_pricing_definition_%' AND non_unique = 0;
