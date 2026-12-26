-- 预订加备注（docs/technical/TDD-餐饮开业后五项规则.md §10.3）。
ALTER TABLE `fnb_reservation`
  ADD COLUMN `note` varchar(200) DEFAULT NULL COMMENT '预订备注，如过敏、儿童椅；没写为空' AFTER `contact_phone`;
