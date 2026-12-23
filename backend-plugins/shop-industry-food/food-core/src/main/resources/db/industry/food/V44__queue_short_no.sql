-- 排队短号与叫号次数（docs/technical/TDD-餐饮排队短号与再叫一次.md）。
-- 行业库的 display_no 早就有，只有旧迁移 V10 建的这一张没有；其余与 deploy/ume/food-tables/11 相同。
ALTER TABLE `fnb_queue_ticket`
  ADD COLUMN `call_count` int NOT NULL DEFAULT '0' COMMENT '叫过几次，含第一次；没叫过为 0' AFTER `called_at`,
  ADD COLUMN `last_called_at` datetime(3) DEFAULT NULL COMMENT '最近一次叫号时间；第一次叫号时间在 called_at' AFTER `call_count`,
  ADD COLUMN `display_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '叫号显示号，如 A023' AFTER `seat_request_hash`,
  ADD UNIQUE KEY `uk_queue_ticket_display` (`entity_no`,`store_no`,`business_date`,`display_no`);
UPDATE `fnb_queue_ticket` SET `call_count` = 1, `last_called_at` = `called_at`
 WHERE `called_at` IS NOT NULL AND `call_count` = 0;
