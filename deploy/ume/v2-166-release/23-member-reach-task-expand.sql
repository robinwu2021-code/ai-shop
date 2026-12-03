-- 23：n_member.mbr_reach_task 补齐预约触达与受众冻结列（expand，只加不删）。
-- 背景：D1b（TDD-会员营销库收敛 P6-M1）把触达任务、触达明细的 Mapper 切到会员营销库；代码要用预约触达的
--       request_key / request_hash / delivery_status / scheduled_at / schedule_zone。.61 的 n_member 实表（12-03 逐列核对，26 列）：
--       audience_json 已有（用户确认保留受众条件列）；缺上面 5 列；另有 opened_count、ordered_count、ordered_amount_minor
--       三列 NOT NULL 且无默认值，而代码已不写它们，不处理则每次发送都会插入失败。
-- 处理：5 列只加不删；三个计数列只补默认值 0（不删，删列留到 contract 脚本 16）。
-- 不可重复执行（ADD COLUMN 无 IF NOT EXISTS）。
-- 回退：DROP 本脚本加的 5 列与 uk_mbr_reach_request；三个计数列的默认值可保留。

ALTER TABLE `n_member`.`mbr_reach_task`
  ADD COLUMN `request_key` varchar(64) DEFAULT NULL COMMENT '同主体预约重试键' AFTER `task_no`,
  ADD COLUMN `request_hash` char(64) DEFAULT NULL COMMENT '同键请求内容校验' AFTER `request_key`,
  ADD COLUMN `delivery_status` varchar(16) NOT NULL DEFAULT 'SENT' COMMENT '任务投递状态' AFTER `request_hash`,
  ADD COLUMN `scheduled_at` bigint DEFAULT NULL COMMENT '预约到期时间戳' AFTER `delivery_status`,
  ADD COLUMN `schedule_zone` varchar(64) DEFAULT NULL COMMENT '创建预约时的门店时区' AFTER `scheduled_at`,
  ADD UNIQUE KEY `uk_mbr_reach_request` (`entity_no`, `request_key`),
  MODIFY COLUMN `opened_count` int NOT NULL DEFAULT 0 COMMENT '旧计数列，已不写，待 contract 删除',
  MODIFY COLUMN `ordered_count` int NOT NULL DEFAULT 0 COMMENT '旧计数列，已不写，待 contract 删除',
  MODIFY COLUMN `ordered_amount_minor` bigint NOT NULL DEFAULT 0 COMMENT '旧计数列，已不写，待 contract 删除';

-- 核对（执行前应返回 0 行；执行后应返回 5 行）
SELECT COLUMN_NAME FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME = 'mbr_reach_task'
  AND COLUMN_NAME IN ('request_key','request_hash','delivery_status','scheduled_at','schedule_zone');
