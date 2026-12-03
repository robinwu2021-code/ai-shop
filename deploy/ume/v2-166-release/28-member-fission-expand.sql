-- 28：n_member 给裂变迁入统一活动补结构（TDD-会员营销库收敛 P6-F）。待用户审批后在 n_member 执行；可重复执行。
-- 背景：裂变活动改为 pmt_activity 的一行（trigger_type = FISSION），邀请台账改存 pmt_invite。
--   pmt_activity 缺 inviter_reward_count、invitee_reward_count（设计已有，现网可能没有）；
--   pmt_invite 按设计建，另补 tenant_no、device_id、phone_tail、is_new_user、reward_error 五列与「同一活动同一被邀请人」唯一键（用户 12-03 确认「补列」）。
-- 代码已改走会员营销句柄；旧表 mkt_fission_campaign、mkt_fission_invite 不动、不搬数据（联调阶段）。
-- 回退：DROP TABLE pmt_invite;  ALTER TABLE pmt_activity DROP COLUMN inviter_reward_count, DROP COLUMN invitee_reward_count;（仅当无业务数据时）

-- 0. 核对：执行前看两列、一表是否已在
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_activity'
   AND column_name IN ('inviter_reward_count', 'invitee_reward_count');
SELECT table_name FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite';

-- 1. pmt_activity 补两列（已在的跳过）
SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_activity' AND column_name = 'inviter_reward_count');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_activity ADD COLUMN inviter_reward_count int DEFAULT NULL COMMENT ''FISSION：邀请人得几份奖励''',
  'SELECT ''inviter_reward_count 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_activity' AND column_name = 'invitee_reward_count');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_activity ADD COLUMN invitee_reward_count int DEFAULT NULL COMMENT ''FISSION：被邀请人得几份奖励''',
  'SELECT ''invitee_reward_count 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 建 pmt_invite（已在则跳过，转去第 3 步逐列核对）
CREATE TABLE IF NOT EXISTS `pmt_invite` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `invite_no` varchar(32) DEFAULT NULL COMMENT '邀请编号',
  `activity_no` varchar(64) NOT NULL COMMENT '属于哪个活动（pmt_activity.activity_no）',
  `activity_version_no` int DEFAULT NULL COMMENT '按活动的哪一版规则算',
  `inviter_user_no` varchar(64) NOT NULL COMMENT '邀请人',
  `invitee_user_no` varchar(64) NOT NULL COMMENT '被邀请人',
  `store_no` varchar(64) DEFAULT NULL COMMENT '在哪家门店发生',
  `status` varchar(10) NOT NULL COMMENT '状态：INVITED 已邀请 / QUALIFIED 已达成 / REWARDED 已发奖励 / INVALID 无效',
  `qualify_order_no` varchar(64) DEFAULT NULL COMMENT '使邀请达成的那一单（被邀请人首单）',
  `qualified_at` datetime(3) DEFAULT NULL COMMENT '达成时间',
  `reward_type` varchar(16) DEFAULT NULL COMMENT '奖励类型：COUPON 券 / POINTS 积分',
  `reward_ref` varchar(64) DEFAULT NULL COMMENT '发出的奖励的编号，如券模板号',
  `rewarded_at` datetime(3) DEFAULT NULL COMMENT '发奖励的时间',
  `invalid_reason` varchar(255) DEFAULT NULL COMMENT '判为无效的原因，如 NOT_NEW_USER 非新客',
  `device_id` varchar(64) DEFAULT NULL COMMENT '被邀请人设备号，新客判定因子 DEVICE',
  `phone_tail` varchar(8) DEFAULT NULL COMMENT '被邀请人手机号后四位，新客判定因子 PHONE',
  `is_new_user` tinyint NOT NULL DEFAULT 1 COMMENT '是否新客：1 是 / 0 否（非新客照样落行、不发奖）',
  `reward_error` varchar(255) DEFAULT NULL COMMENT '发奖失败原因（券停用、预算耗尽）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pmt_invite_invitee` (`tenant_no`, `activity_no`, `invitee_user_no`),
  KEY `idx_pmt_invite_inviter` (`activity_no`, `inviter_user_no`),
  KEY `idx_pmt_invite_invitee_user` (`invitee_user_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='裂变邀请：谁邀请了谁、是否达成、奖励发了没有';

-- 3. 执行后核对：pmt_activity 两列都在；pmt_invite 26 列、唯一键在
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_activity'
   AND column_name IN ('inviter_reward_count', 'invitee_reward_count');
SELECT COUNT(*) AS columns FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite';
SELECT index_name FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND index_name = 'uk_pmt_invite_invitee';
