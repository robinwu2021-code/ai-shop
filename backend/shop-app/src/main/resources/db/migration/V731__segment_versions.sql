-- 人群规则版本化（expand）：改规则 = 新增一行版本，旧版本行不再修改，供活动与预约触达冻结引用。
-- is_current 只有当前版本为 1，其余为 NULL（NULL 不参与唯一键，所以同名唯一只约束当前版本）。
ALTER TABLE mbr_segment
    ADD COLUMN version_no INT NOT NULL DEFAULT 1 COMMENT '规则版本号，从 1 起',
    ADD COLUMN is_current TINYINT NULL DEFAULT 1 COMMENT '当前版本为 1，历史版本为 NULL';

DROP INDEX uk_mbr_segment_no ON mbr_segment;
DROP INDEX uk_mbr_segment_name ON mbr_segment;
ALTER TABLE mbr_segment
    ADD UNIQUE KEY uk_mbr_segment_ver (segment_no, version_no),
    ADD UNIQUE KEY uk_mbr_segment_name_cur (tenant_no, entity_no, name, is_current),
    ADD KEY idx_mbr_segment_current (entity_no, is_current);
