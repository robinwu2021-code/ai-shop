-- 目标库 n_industry：退回 05。已有先付占用（check_no 为空）时会报错停下，不会丢数据。
SET NAMES utf8mb4;

ALTER TABLE `fnb_table_occupancy`
  DROP CHECK `ck_fnb_table_occupancy_source`,
  DROP CHECK `ck_fnb_table_occupancy_end`,
  DROP KEY `uk_table_occupancy_open_prepay`,
  DROP KEY `ix_table_occupancy_open`,
  DROP COLUMN `open_prepay_table_no`,
  DROP COLUMN `end_reason`,
  DROP COLUMN `source_no`,
  DROP COLUMN `source_kind`,
  MODIFY COLUMN `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '台账号',
  MODIFY COLUMN `seats` int NOT NULL COMMENT '占座数',
  COMMENT = '占桌关系';
