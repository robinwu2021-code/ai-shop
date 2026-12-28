-- 仅供隔离回放已发布的迁移，验证旧表名与键。禁止作为现行部署脚本使用。

CREATE TABLE `pmt_command_dedup` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `operation_kind` varchar(64) NOT NULL COMMENT '指令类型，如 ACTIVITY_PUBLISH、ACTIVITY_STATUS、ACTIVITY_OPS_STOP',
  `request_key` varchar(64) NOT NULL COMMENT '调用方重试键',
  `payload_hash` char(64) NOT NULL COMMENT '同键请求内容校验',
  `resource_no` varchar(64) NOT NULL COMMENT '指令作用的活动号',
  `result_status` varchar(24) NOT NULL COMMENT 'PENDING / COMPLETED',
  `response_snapshot` text DEFAULT NULL COMMENT '已完成指令的回复，重试时原样返回',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `created_at` datetime(3) NOT NULL COMMENT '创建时间',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `created_by` varchar(64) NOT NULL COMMENT '创建人',
  `updated_by` varchar(64) NOT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_command` (`tenant_no`, `operation_kind`, `request_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='指令防重：活动版本发布与治理的幂等记录，与活动改动同库同事务（暂留技术表，2026-12-03 用户确认）';
