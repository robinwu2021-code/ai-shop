-- 与 deploy/ume/food-tables/11-n_industry-queue-short-no.sql 同一段（私有迁移 V44）
ALTER TABLE `fnb_queue_ticket`
  ADD COLUMN `call_count` int NOT NULL DEFAULT '0' COMMENT '叫过几次，含第一次；没叫过为 0' AFTER `called_at`,
  ADD COLUMN `last_called_at` datetime(3) DEFAULT NULL COMMENT '最近一次叫号时间；第一次叫号时间在 called_at' AFTER `call_count`,
  ADD UNIQUE KEY `uk_queue_ticket_display` (`entity_no`,`store_no`,`business_date`,`display_no`);

UPDATE `fnb_queue_ticket` SET `call_count` = 1, `last_called_at` = `called_at`, `updated_at` = `updated_at`
 WHERE `called_at` IS NOT NULL AND `call_count` = 0;
