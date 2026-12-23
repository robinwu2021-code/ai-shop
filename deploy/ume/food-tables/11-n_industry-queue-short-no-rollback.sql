-- 目标库 n_industry：退回 11。display_no 是原来就有的列，不动。
-- 不因为有数据就跳过：每次叫号都另记在 fnb_operation_receipt（QUEUE_CALL、QUEUE_CALL_NEXT、QUEUE_CALL_AGAIN），次数和时间可以数回来。
SET NAMES utf8mb4;

SELECT DATABASE() AS db;
ALTER TABLE `fnb_queue_ticket`
  DROP KEY `uk_queue_ticket_display`,
  DROP COLUMN `last_called_at`,
  DROP COLUMN `call_count`;
