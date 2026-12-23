-- 目标库 n_industry：排队号加叫号次数、最近叫号时间，短号同店同营业日不重复。和私有迁移 V44 相同，只是 display_no 这里早就有。
-- 用法与核对见同目录 README.md。改表稿，还没有在任何共享库执行过。
SET NAMES utf8mb4;

ALTER TABLE `fnb_queue_ticket`
  ADD COLUMN `call_count` int NOT NULL DEFAULT '0' COMMENT '叫过几次，含第一次；没叫过为 0' AFTER `called_at`,
  ADD COLUMN `last_called_at` datetime(3) DEFAULT NULL COMMENT '最近一次叫号时间；第一次叫号时间在 called_at' AFTER `call_count`,
  ADD UNIQUE KEY `uk_queue_ticket_display` (`entity_no`,`store_no`,`business_date`,`display_no`);

UPDATE `fnb_queue_ticket` SET `call_count` = 1, `last_called_at` = `called_at`, `updated_at` = `updated_at`
 WHERE `called_at` IS NOT NULL AND `call_count` = 0;
