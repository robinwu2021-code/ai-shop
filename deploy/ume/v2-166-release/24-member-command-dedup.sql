-- 24：n_member 建 pmt_command_dedup（活动版本发布与治理的指令防重，随活动改动同库同事务）。
-- 背景：D2（TDD-会员营销库收敛 P6-M1 之后）把 ActivityVersionServiceImpl、ActivityGovernanceServiceImpl 的事务切到会员营销库，
--       防重记录必须与活动改动同库；设计清单原定不建表，用户 2026-12-03 确认暂留。主库那份不动，指令类型不重叠。
-- 只建表：IF NOT EXISTS，可重复执行。
-- 回退：DROP TABLE `n_member`.`pmt_command_dedup`（回退前确认没有未完成的发布）。

CREATE TABLE IF NOT EXISTS `n_member`.`pmt_command_dedup` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `operation_kind` varchar(64) NOT NULL,
  `request_key` varchar(64) NOT NULL,
  `payload_hash` char(64) NOT NULL,
  `resource_no` varchar(64) NOT NULL,
  `result_status` varchar(24) NOT NULL,
  `response_snapshot` text DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 0,
  `deleted` tinyint NOT NULL DEFAULT 0,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  `created_by` varchar(64) NOT NULL,
  `updated_by` varchar(64) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_command` (`tenant_no`, `operation_kind`, `request_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='指令防重：活动版本发布与治理的幂等记录';

-- 核对（执行后应返回 1 行）
SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME = 'pmt_command_dedup';
