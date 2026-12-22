-- 目标库 n_industry：桌台占用表补「先付也留历史」要用的列。
-- 用法与核对见同目录 README.md。改表稿，还没有在任何共享库执行过。
SET NAMES utf8mb4;

ALTER TABLE `fnb_table_occupancy`
  MODIFY COLUMN `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预点单编号；先付后吃的占用没有预点单，为空',
  MODIFY COLUMN `seats` int NOT NULL COMMENT '占座数；先付后吃不问人数，按桌台座位数填',
  ADD COLUMN `source_kind` varchar(16) NOT NULL DEFAULT 'CHECK' COMMENT '谁占的：CHECK 预点单、PREPAY 先付后吃' AFTER `check_no`,
  ADD COLUMN `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源编号：预点单编号，或先付的第一张批次编号' AFTER `source_kind`,
  ADD COLUMN `end_reason` varchar(24) DEFAULT NULL COMMENT '结束原因：CLEARED 清台、MOVED 换桌或并桌、RELEASED 放台、EXPIRED 用餐时长到了、COMPENSATED 开台没成功；进行中为空' AFTER `ended_at`,
  ADD COLUMN `open_prepay_table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `source_kind` = 'PREPAY' AND `ended_at` IS NULL AND `deleted` = 0 THEN `table_no` END) VIRTUAL COMMENT '自动算出：先付占用进行中时等于桌台编号；用来保证每桌只有一行' AFTER `end_reason`,
  ADD UNIQUE KEY `uk_table_occupancy_open_prepay` (`entity_no`, `open_prepay_table_no`),
  ADD KEY `ix_table_occupancy_open` (`ended_at`, `started_at`),
  ADD CONSTRAINT `ck_fnb_table_occupancy_source` CHECK ((`source_kind` = 'CHECK' AND `check_no` IS NOT NULL) OR (`source_kind` = 'PREPAY' AND `check_no` IS NULL AND `source_no` IS NOT NULL)),
  ADD CONSTRAINT `ck_fnb_table_occupancy_end` CHECK (`end_reason` IS NULL OR `ended_at` IS NOT NULL),
  COMMENT = '桌台占用：每占用一次一行，结束后留作历史，不删行；桌台现在的状态在 fnb_table';
