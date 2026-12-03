-- 27：n_member 建归因留痕与归因规则两张表（TDD-会员营销库收敛 P6-A）。待用户审批后在 n_member 执行；可重复执行。
-- 背景：81 主库 n_base 没有 mkt_attribution_log、mkt_attribution_rule，归因写入与运营端归因规则、获客看板报表不存在。
-- 用户 12-03 确认：归因留痕不进统一审计，放会员营销库（获客看板按门店分组计数）；归因规则按设计清单本就是会员营销库保留表。
-- 代码（AttributionLogMapper、AttributionRuleMapper）已改走会员营销句柄；本脚本只建表，不搬旧库数据（联调阶段）。
-- 回退：DROP TABLE mkt_attribution_log; DROP TABLE mkt_attribution_rule;（仅当两表无业务数据时）

-- 0. 核对：执行前看两表是否已在（已在则 CREATE 跳过，转去第 2 步逐列核对）
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN ('mkt_attribution_log', 'mkt_attribution_rule');

-- 1. 建表
CREATE TABLE IF NOT EXISTS `mkt_attribution_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `user_no` varchar(64) NOT NULL COMMENT '被归因的用户',
  `entity_no` varchar(64) DEFAULT NULL COMMENT '店铺码来源时的商家主体号',
  `store_no` varchar(64) DEFAULT NULL COMMENT '店铺码来源时的门店号',
  `inviter_no` varchar(64) DEFAULT NULL COMMENT '邀请来源时的邀请人',
  `channel` varchar(64) DEFAULT NULL COMMENT '渠道来源时的渠道码',
  `source` varchar(16) NOT NULL COMMENT '来源：STORE_CODE 店铺码 / INVITER 邀请 / CHANNEL 渠道',
  `decision` varchar(16) NOT NULL COMMENT '判定：CREATED 新建归属 / REPLACED 覆盖 / KEPT 保留原归属',
  `prev_source` varchar(16) DEFAULT NULL COMMENT '被覆盖或被保留的原来源',
  `prev_ref` varchar(64) DEFAULT NULL COMMENT '原来源的引用号',
  `reason` varchar(128) DEFAULT NULL COMMENT '判定原因',
  `at` bigint NOT NULL COMMENT '发生时间（毫秒）',
  `trace_no` varchar(64) DEFAULT NULL COMMENT '链路号',
  `device_id` varchar(64) DEFAULT NULL COMMENT '设备号（风控）',
  `ip` varchar(64) DEFAULT NULL COMMENT 'IP（风控）',
  `order_no` varchar(64) DEFAULT NULL COMMENT '回填的首单号',
  `risk_signals` varchar(255) DEFAULT NULL COMMENT '风控信号',
  `created_at` datetime NOT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_user_at` (`user_no`, `at`),
  KEY `idx_attr_log_store` (`entity_no`, `store_no`, `at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='归因留痕：每次归因判定一行（含保留原归属的），运营端归因轨迹与门店获客看板由此计算';

CREATE TABLE IF NOT EXISTS `mkt_attribution_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `rule_key` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '规则键，当前只有 MAIN',
  `priority` varchar(64) NOT NULL DEFAULT 'STORE_CODE,INVITER,CHANNEL' COMMENT '来源优先级，逗号分隔',
  `window_days` int NOT NULL DEFAULT 30 COMMENT '归属有效天数',
  `conflict_policy` varchar(16) NOT NULL DEFAULT 'OVERWRITE' COMMENT '冲突策略：KEEP_FIRST / OVERWRITE / ASK_USER',
  `new_user_factors` varchar(32) NOT NULL DEFAULT 'DEVICE,PHONE' COMMENT '新用户判定因子，逗号分隔',
  `created_at` datetime NOT NULL COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime NOT NULL COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 / 1 已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_attr_rule_key` (`rule_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='归因规则：来源优先级、归属有效期、冲突策略';

-- 2. 执行后核对：两表都在，列数分别为 19、13
SELECT table_name, COUNT(*) AS columns FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name IN ('mkt_attribution_log', 'mkt_attribution_rule')
 GROUP BY table_name;
