-- 预订加电话（docs/technical/TDD-餐饮开业后五项规则.md §5）；姓名那一列的旧说明写「加密引用」，实际一直是明文姓名，一起改对。
ALTER TABLE `fnb_reservation`
  ADD COLUMN `contact_phone` varchar(32) DEFAULT NULL COMMENT '预订人电话，明文；没留为空' AFTER `contact_ref`,
  MODIFY COLUMN `contact_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预订人姓名';
