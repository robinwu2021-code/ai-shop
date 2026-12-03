-- 23：n_member.mbr_reach_task 补齐预约触达与受众冻结列（expand，只加不删）。
-- 背景：D1b（TDD-会员营销库收敛 P6-M1）把触达任务、触达明细的 Mapper 切到会员营销库；代码要用预约触达的
--       request_key / request_hash / delivery_status / scheduled_at / schedule_zone，以及冻结受众项 audience_json
--       （用户 2026-12-03 确认保留受众条件列，不改用品牌人群快照）。按旧版 ddl/07 建的 n_member 缺这些列。
-- 前置：先跑文末核对，确认列还不存在；表在执行前应为 0 行或已核对（delivery_status、audience_json 的默认值见下）。
-- 只加不删：audience_fact_ref 保留；mbr_reach_task 旧计数列在主库旧表里，不在 n_member，无需处理。
-- 不可重复执行（ADD COLUMN 无 IF NOT EXISTS）。
-- 回退：DROP 本脚本加的列与 uk_mbr_reach_request。

ALTER TABLE `n_member`.`mbr_reach_task`
  ADD COLUMN `request_key` varchar(64) DEFAULT NULL COMMENT '同主体预约重试键' AFTER `task_no`,
  ADD COLUMN `request_hash` char(64) DEFAULT NULL COMMENT '同键请求内容校验' AFTER `request_key`,
  ADD COLUMN `delivery_status` varchar(16) NOT NULL DEFAULT 'SENT' COMMENT '任务投递状态' AFTER `request_hash`,
  ADD COLUMN `scheduled_at` bigint DEFAULT NULL COMMENT '预约到期时间戳' AFTER `delivery_status`,
  ADD COLUMN `schedule_zone` varchar(64) DEFAULT NULL COMMENT '创建预约时的门店时区' AFTER `scheduled_at`,
  ADD COLUMN `audience_json` text NOT NULL COMMENT '发送或预约那一刻冻结的受众项' AFTER `schedule_zone`,
  ADD UNIQUE KEY `uk_mbr_reach_request` (`entity_no`, `request_key`);

-- 核对（执行前应只返回 0 行；执行后应返回 6 行）
SELECT COLUMN_NAME FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME = 'mbr_reach_task'
  AND COLUMN_NAME IN ('request_key','request_hash','delivery_status','scheduled_at','schedule_zone','audience_json');
