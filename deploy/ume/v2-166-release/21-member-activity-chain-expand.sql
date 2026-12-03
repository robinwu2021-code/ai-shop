-- 21：会员营销库 n_member 的活动链路四张表补齐到字段文档（07-会员营销库）与代码实体的形状（expand，只加不删）。
-- 背景：11ee1ba37（P6-R1 第一部分）把活动、范围、版本、预约、报名的 Mapper 切到 n_member，但 n_member 实表
--       按旧版 ddl/07 建，缺代码要用的列，"uk_" 索引也建成了非唯一；81 自 48c9ee656 起读写这几张表会报缺列。
-- 依据：设计第 4 层字段文档是真源，ddl/07 由字段数据生成（文件头「不要手改」）且未随字段文档更新；
--       字段文档未列而代码与原迁移 V484 要求的 pmt_activity_version.rule_hash，字段文档同步补上。
-- 四张表在 .61 均为 0 行（12-03 查），所以唯一键、NOT NULL 可以直接加。
-- 只加不删：字段文档不再有的旧列（scope 的 activity_no / enrollment_no / entity_no）都可空，留到 contract 再删。
-- rule_snapshot 与 audience_fact_ref 并存：字段文档已改为只存人群快照号（收敛 TDD R9），代码仍写 rule_snapshot，代码切完再 contract。
-- 不可重复执行（ADD COLUMN 无 IF NOT EXISTS）；执行前先跑文末核对，确认列还不存在。
-- 回退：按反序 DROP 本脚本加的列与索引（表为空时无数据风险）。

-- ---- pmt_activity_scope：所属对象模型（owner_type/owner_no），对齐 V722 ----
ALTER TABLE `n_member`.`pmt_activity_scope`
  ADD COLUMN `owner_type` varchar(16) NOT NULL COMMENT 'ACTIVITY 活动 / ENT_TEMPLATE 卡券模板 / ENROLLMENT 活动报名' AFTER `tenant_no`,
  ADD COLUMN `owner_no` varchar(64) NOT NULL COMMENT '所属活动、卡券模板或报名的业务编号' AFTER `owner_type`,
  ADD COLUMN `included` tinyint NOT NULL DEFAULT 1 COMMENT '1 纳入；卡券模板范围可取 0 排除' AFTER `ref_no`,
  ADD COLUMN `sort_no` int NOT NULL DEFAULT 0 COMMENT '同一对象版本内的展示顺序' AFTER `included`,
  ADD COLUMN `audience_fact_ref` varchar(64) DEFAULT NULL COMMENT '仅 SEGMENT：人群快照号（mbr_brand_audience_snapshot）' AFTER `rule_snapshot`,
  ADD COLUMN `activity_version_no` varchar(64) DEFAULT NULL COMMENT '报名当时可核实的平台活动发布版本，其他所属类型为空' AFTER `audience_fact_ref`,
  MODIFY COLUMN `version_no` varchar(64) DEFAULT NULL COMMENT '所属对象的版本标识，按不透明字符串存取',
  MODIFY COLUMN `scope_dimension` varchar(16) NOT NULL COMMENT 'TARGET 适用对象 / AUDIENCE 适用人群',
  MODIFY COLUMN `scope_kind` varchar(24) NOT NULL COMMENT '按所属类型和维度限定',
  MODIFY COLUMN `ref_no` varchar(128) NOT NULL COMMENT '范围对象引用；ALL 固定为 *',
  DROP INDEX `uk_scope`,
  ADD UNIQUE KEY `uk_owner_scope` (`tenant_no`,`owner_type`,`owner_no`,`version_no`,`scope_dimension`,`scope_kind`,`ref_no`),
  ADD KEY `ix_scope_target` (`tenant_no`,`scope_dimension`,`scope_kind`,`ref_no`,`owner_type`),
  ADD CONSTRAINT `ck_scope_owner` CHECK (
    (`owner_type`='ACTIVITY' AND (
      (`scope_dimension`='TARGET' AND `scope_kind` IN ('ALL','STORE','CATEGORY','GOODS')) OR
      (`scope_dimension`='AUDIENCE' AND `scope_kind` IN ('TAG','LEVEL','SOURCE','SEGMENT','NON_MEMBER')))) OR
    (`owner_type`='ENT_TEMPLATE' AND `scope_dimension`='TARGET' AND `scope_kind` IN ('ALL','STORE','BRAND_STORES','CATEGORY','GOODS','SKU')) OR
    (`owner_type`='ENROLLMENT' AND `scope_dimension`='TARGET' AND `scope_kind`='GOODS')),
  ADD CONSTRAINT `ck_scope_all` CHECK (`scope_kind`<>'ALL' OR `ref_no`='*'),
  ADD CONSTRAINT `ck_scope_included` CHECK (`included`=1 OR (`owner_type`='ENT_TEMPLATE' AND `included`=0)),
  ADD CONSTRAINT `ck_scope_activity_version` CHECK (`activity_version_no` IS NULL OR `owner_type`='ENROLLMENT');

-- ---- pmt_activity_version：快照摘要；版本号唯一（原 uk_ 建成了非唯一） ----
ALTER TABLE `n_member`.`pmt_activity_version`
  ADD COLUMN `rule_hash` char(64) NOT NULL COMMENT '规则快照摘要（非授权签名）' AFTER `rule_snapshot`,
  DROP INDEX `uk_activity_version`,
  ADD UNIQUE KEY `uk_activity_version` (`tenant_no`,`version_no`),
  DROP INDEX `uk_activity_revision`,
  ADD UNIQUE KEY `uk_activity_revision` (`tenant_no`,`activity_no`,`version_index`);

-- ---- pmt_reservation：来源幂等键与同键异参检查 ----
ALTER TABLE `n_member`.`pmt_reservation`
  ADD COLUMN `source_key` char(64) NOT NULL COMMENT '稳定源业务与利益项摘要' AFTER `source_decision_no`,
  ADD COLUMN `payload_hash` char(64) NOT NULL COMMENT '同键异参检查' AFTER `source_key`,
  DROP INDEX `uk_reservation`,
  ADD UNIQUE KEY `uk_reservation` (`tenant_no`,`reservation_no`),
  ADD UNIQUE KEY `uk_reserve_source` (`tenant_no`,`reservation_type`,`source_key`);

-- ---- pmt_enrollment：选品对应的报名提交修订号 ----
ALTER TABLE `n_member`.`pmt_enrollment`
  ADD COLUMN `scope_version_no` varchar(64) DEFAULT NULL COMMENT '选品对应的报名提交修订号' AFTER `reject_reason`;

-- 核对：四张表 0 行；新列存在；唯一键 non_unique=0
SELECT table_name, table_rows FROM information_schema.tables
 WHERE table_schema='n_member' AND table_name IN ('pmt_activity_scope','pmt_activity_version','pmt_reservation','pmt_enrollment');
SELECT table_name, index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) cols
  FROM information_schema.statistics
 WHERE table_schema='n_member' AND table_name IN ('pmt_activity_scope','pmt_activity_version','pmt_reservation','pmt_enrollment')
 GROUP BY 1,2,3 ORDER BY 1,2;
