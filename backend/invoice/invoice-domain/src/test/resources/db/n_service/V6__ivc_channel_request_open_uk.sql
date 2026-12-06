-- 台湾发票 P1 S14（评审 CR-02）：同主体同门店同厂商只许一张未完成的代办单，改由唯一键保证。
-- 原来靠 SELECT ... FOR UPDATE 锁已有行：门店第一次申请时没有行可锁，并发提交在 REPEATABLE READ 下互等间隙锁死锁（500），
-- 在 READ COMMITTED 下两张未完成单都插得进去。open_slot 只在未完成（SUBMITTED / PROCESSING）时为 'Y'，
-- 其余状态为 NULL；唯一键里 NULL 互不冲突，所以已完成、驳回、撤销的单不受限制。
-- 生产 n_service 由 DBA 手工执行本文件的语句。执行前先确认没有重复的未完成单（有则先人工处理）：
--   SELECT tenant_no, entity_no, store_no, channel_code, COUNT(*) FROM ivc_channel_request
--    WHERE status IN ('SUBMITTED','PROCESSING') GROUP BY tenant_no, entity_no, store_no, channel_code HAVING COUNT(*) > 1;
ALTER TABLE `ivc_channel_request` ADD COLUMN `open_slot` char(1) GENERATED ALWAYS AS (CASE WHEN `status` IN ('SUBMITTED','PROCESSING') THEN 'Y' END) STORED COMMENT '未完成占位：SUBMITTED / PROCESSING 时为 Y，其余为空（只为唯一键，应用不写）';
ALTER TABLE `ivc_channel_request` ADD UNIQUE KEY `uk_ivc_channel_request_open` (`tenant_no`, `entity_no`, `store_no`, `channel_code`, `open_slot`);
