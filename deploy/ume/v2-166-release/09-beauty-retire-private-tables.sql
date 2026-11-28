-- 目标库 n_trade_v2。美业私有迁移退役（TDD-美业域迁移新库第 15 项）后，删掉 05 建的 30 张：
-- 17 张无代码读写的旧表、12 张与 n_industry 同名的空壳（代码读写行业库那份）、bty_flyway_history。
-- 保留 bty_appointment_operation（预约操作，代码仍经主库读写，随 4-7、4-8 退役）。
-- 前置：部署的包已含第 15 项（不再要求主库有这些表），否则美业启动会被拒。29 张业务表任何一张有数据即整批拒绝（迁移历史 bty_flyway_history 本来就有 12 行，照删）；不加 --force。
-- 回退：用执行前备份恢复，或重新执行 05-beauty-private-schema.sql 中对应的建表与触发器。
CREATE TEMPORARY TABLE beauty_retire_assertion (passed TINYINT NOT NULL CHECK (passed = 1)) ENGINE = InnoDB;
INSERT INTO beauty_retire_assertion SELECT ((SELECT COUNT(*) FROM `bty_action_log`) + (SELECT COUNT(*) FROM `bty_appointment`) + (SELECT COUNT(*) FROM `bty_appointment_arrangement`) + (SELECT COUNT(*) FROM `bty_appointment_assignment`) + (SELECT COUNT(*) FROM `bty_appointment_current`) + (SELECT COUNT(*) FROM `bty_appointment_item`) + (SELECT COUNT(*) FROM `bty_appointment_preparation`) + (SELECT COUNT(*) FROM `bty_appointment_resource_decision`) + (SELECT COUNT(*) FROM `bty_appointment_resource_fence`) + (SELECT COUNT(*) FROM `bty_appointment_resource_intent`) + (SELECT COUNT(*) FROM `bty_arrival_challenge`) + (SELECT COUNT(*) FROM `bty_guest_claim_receipt`) + (SELECT COUNT(*) FROM `bty_reception_operation`) + (SELECT COUNT(*) FROM `bty_service_definition`) + (SELECT COUNT(*) FROM `bty_service_definition_version`) + (SELECT COUNT(*) FROM `bty_service_execution_fence`) + (SELECT COUNT(*) FROM `bty_service_execution_stock_intent`) + (SELECT COUNT(*) FROM `bty_service_participation`) + (SELECT COUNT(*) FROM `bty_service_requirement`) + (SELECT COUNT(*) FROM `bty_service_step`) + (SELECT COUNT(*) FROM `bty_service_submission`) + (SELECT COUNT(*) FROM `bty_service_task`) + (SELECT COUNT(*) FROM `bty_source_allocation_guard`) + (SELECT COUNT(*) FROM `bty_source_observation`) + (SELECT COUNT(*) FROM `bty_store_policy`) + (SELECT COUNT(*) FROM `bty_store_policy_version`) + (SELECT COUNT(*) FROM `bty_trade_binding`) + (SELECT COUNT(*) FROM `bty_work_order`) + (SELECT COUNT(*) FROM `bty_work_order_context`)) = 0;
DROP TABLE `bty_action_log`;
DROP TABLE `bty_appointment`;
DROP TABLE `bty_appointment_arrangement`;
DROP TABLE `bty_appointment_assignment`;
DROP TABLE `bty_appointment_current`;
DROP TABLE `bty_appointment_item`;
DROP TABLE `bty_appointment_preparation`;
DROP TABLE `bty_appointment_resource_decision`;
DROP TABLE `bty_appointment_resource_fence`;
DROP TABLE `bty_appointment_resource_intent`;
DROP TABLE `bty_arrival_challenge`;
DROP TABLE `bty_guest_claim_receipt`;
DROP TABLE `bty_reception_operation`;
DROP TABLE `bty_service_definition`;
DROP TABLE `bty_service_definition_version`;
DROP TABLE `bty_service_execution_fence`;
DROP TABLE `bty_service_execution_stock_intent`;
DROP TABLE `bty_service_participation`;
DROP TABLE `bty_service_requirement`;
DROP TABLE `bty_service_step`;
DROP TABLE `bty_service_submission`;
DROP TABLE `bty_service_task`;
DROP TABLE `bty_source_allocation_guard`;
DROP TABLE `bty_source_observation`;
DROP TABLE `bty_store_policy`;
DROP TABLE `bty_store_policy_version`;
DROP TABLE `bty_trade_binding`;
DROP TABLE `bty_work_order`;
DROP TABLE `bty_work_order_context`;
DROP TABLE `bty_flyway_history`;
