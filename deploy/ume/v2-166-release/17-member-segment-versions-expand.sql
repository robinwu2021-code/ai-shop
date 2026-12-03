-- mbr_segment 版本化（对应 V731，TDD-会员营销库收敛 P3-a）。待用户审批后在 n_member 执行；Flyway 只跑主库，不会自动执行本文件。
-- 代码（cd0316e4a）已部署，缺这两列时一访问人群就会报 Unknown column version_no / is_current。
-- 唯一键必须同时改：旧的 uk_mbr_segment_no 会挡住「改规则新增版本行」。

-- 0. 只读核对（先跑，确认还没有这两列、记下现有唯一键名）
SELECT COLUMN_NAME FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mbr_segment' AND COLUMN_NAME IN ('version_no', 'is_current');
SELECT INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
  FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mbr_segment'
 GROUP BY INDEX_NAME, NON_UNIQUE;
SELECT COUNT(*) AS rows_now FROM mbr_segment;

-- 1. 执行（先备份：mysqldump --no-data 该表结构 + 该表数据）。原唯一键名以第 0 步为准，若不同则改下面两句的名字
ALTER TABLE mbr_segment
    ADD COLUMN version_no INT NOT NULL DEFAULT 1 COMMENT '规则版本号，从 1 起',
    ADD COLUMN is_current TINYINT NULL DEFAULT 1 COMMENT '当前版本为 1，历史版本为 NULL';
DROP INDEX uk_mbr_segment_no ON mbr_segment;
DROP INDEX uk_mbr_segment_name ON mbr_segment;
ALTER TABLE mbr_segment
    ADD UNIQUE KEY uk_mbr_segment_ver (segment_no, version_no),
    ADD UNIQUE KEY uk_mbr_segment_name_cur (tenant_no, entity_no, name, is_current),
    ADD KEY idx_mbr_segment_current (entity_no, is_current);

-- 2. 执行后核对：现有行 version_no=1、is_current=1
SELECT COUNT(*) AS bad FROM mbr_segment WHERE version_no <> 1 OR is_current IS NULL;
