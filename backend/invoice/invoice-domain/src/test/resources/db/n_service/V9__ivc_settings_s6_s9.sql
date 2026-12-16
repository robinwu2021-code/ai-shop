-- 发票设置优化（TDD-发票设置优化-S1至S14-2026-12-15）。生产 n_service 由 DBA 手工执行本文件的语句：先换上新包，再执行。
--
-- S6：门店设定加「顾客没给载具或统编时」。NULL = PRINT，旧行不用回填。
ALTER TABLE `ivc_store_setting` ADD COLUMN `no_buyer_action` varchar(16) DEFAULT NULL COMMENT '顾客没给载具或统编时：PRINT 印证明联 / DONATE 捐赠 / ASK 每次询问（自动开票时按 PRINT）；空 = PRINT';
ALTER TABLE `ivc_store_setting` ADD COLUMN `donate_code` varchar(16) DEFAULT NULL COMMENT '捐赠爱心码（3–7 位数字），DONATE 时有值';
ALTER TABLE `ivc_store_setting` ADD CONSTRAINT `ck_ivc_store_setting_no_buyer` CHECK (`no_buyer_action` IS NULL OR `no_buyer_action` IN ('PRINT','DONATE','ASK'));
--
-- S9：代办改按主体，一个主体每家厂商只许一张未完成的单（不再分门店）；store_no 保留为送出门店。
-- 执行前先确认没有跨门店重复的未完成单（有则先人工撤回或驳回多余的）：
--   SELECT tenant_no, entity_no, channel_code, COUNT(*) FROM ivc_channel_request
--    WHERE status IN ('SUBMITTED','PROCESSING') GROUP BY tenant_no, entity_no, channel_code HAVING COUNT(*) > 1;
ALTER TABLE `ivc_channel_request` DROP INDEX `uk_ivc_channel_request_open`;
ALTER TABLE `ivc_channel_request` ADD UNIQUE KEY `uk_ivc_channel_request_open` (`tenant_no`, `entity_no`, `channel_code`, `open_slot`);
