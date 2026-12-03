-- 28：n_member 给裂变迁入统一活动补结构（TDD-会员营销库收敛 P6-F）。待用户审批后在 n_member 执行；可重复执行。
-- 背景：裂变活动改为 pmt_activity 的一行（trigger_type = FISSION），邀请台账改存 pmt_invite。
--   pmt_activity 需要 inviter_reward_count、invitee_reward_count（设计已有，.61 已在）；
--   pmt_invite 需要设计的 20 列，另加 tenant_no、device_id、phone_tail、is_new_user、reward_error 五列与「同一活动同一被邀请人」唯一键（用户 12-03 确认「补列」）。
-- 修订（12-03 16:40Z 后）：.61 上 pmt_invite 早已按旧设计建好（20 列、0 行），第一版只有 CREATE IF NOT EXISTS，整表跳过、什么都没改。
--   本版改为「补齐」：表不在就建；表在就逐列补缺的列、没有唯一键就建；三个编号列按代码改为 NOT NULL varchar(64)。
-- 代码已改走会员营销句柄；旧表 mkt_fission_campaign、mkt_fission_invite 不动、不搬数据（联调阶段）。
-- 回退（仅当无业务数据时）：
--   表是本脚本建的：DROP TABLE pmt_invite;
--   表原已在：ALTER TABLE pmt_invite DROP INDEX uk_pmt_invite_invitee, DROP INDEX idx_pmt_invite_inviter, DROP INDEX idx_pmt_invite_invitee_user,
--     DROP COLUMN tenant_no, DROP COLUMN device_id, DROP COLUMN phone_tail, DROP COLUMN is_new_user, DROP COLUMN reward_error;
--     三个编号列改回 varchar(32) DEFAULT NULL（或按执行前备份还原）。

-- 0. 核对：执行前看两列、一表、表内行数，以及三个编号列有没有空值（有空值则第 4 步会失败，先停下来）
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_activity'
   AND column_name IN ('inviter_reward_count', 'invitee_reward_count');
SELECT COUNT(*) AS columns FROM information_schema.columns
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

-- 2. 表不在就按完整结构建（25 列）；表已在则跳过，由第 3、4、5 步补齐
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

-- 3. 表原已在时：逐列补五列（在就跳过）
SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND column_name = 'tenant_no');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD COLUMN tenant_no varchar(32) NOT NULL DEFAULT ''MAIN'' COMMENT ''租户号'' AFTER id',
  'SELECT ''tenant_no 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND column_name = 'device_id');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD COLUMN device_id varchar(64) DEFAULT NULL COMMENT ''被邀请人设备号，新客判定因子 DEVICE'' AFTER invalid_reason',
  'SELECT ''device_id 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND column_name = 'phone_tail');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD COLUMN phone_tail varchar(8) DEFAULT NULL COMMENT ''被邀请人手机号后四位，新客判定因子 PHONE'' AFTER device_id',
  'SELECT ''phone_tail 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND column_name = 'is_new_user');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD COLUMN is_new_user tinyint NOT NULL DEFAULT 1 COMMENT ''是否新客：1 是 / 0 否（非新客照样落行、不发奖）'' AFTER phone_tail',
  'SELECT ''is_new_user 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND column_name = 'reward_error');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD COLUMN reward_error varchar(255) DEFAULT NULL COMMENT ''发奖失败原因（券停用、预算耗尽）'' AFTER is_new_user',
  'SELECT ''reward_error 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 三个编号列按代码对齐为 NOT NULL varchar(64)（代码每行都写这三列；用户号最长 64）。
--    先看空值：下面这条必须返回 0；不为 0 则停下，不要执行本步的 MODIFY。重复执行无副作用。
SELECT COUNT(*) AS null_numbers FROM pmt_invite
 WHERE activity_no IS NULL OR inviter_user_no IS NULL OR invitee_user_no IS NULL;
ALTER TABLE pmt_invite
  MODIFY COLUMN activity_no varchar(64) NOT NULL COMMENT '属于哪个活动（pmt_activity.activity_no）',
  MODIFY COLUMN inviter_user_no varchar(64) NOT NULL COMMENT '邀请人',
  MODIFY COLUMN invitee_user_no varchar(64) NOT NULL COMMENT '被邀请人';

-- 5. 唯一键与两个查询索引（没有才建）
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND index_name = 'uk_pmt_invite_invitee');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD UNIQUE KEY uk_pmt_invite_invitee (tenant_no, activity_no, invitee_user_no)',
  'SELECT ''uk_pmt_invite_invitee 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.statistics
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND index_name = 'idx_pmt_invite_inviter');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD KEY idx_pmt_invite_inviter (activity_no, inviter_user_no)',
  'SELECT ''idx_pmt_invite_inviter 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.statistics
              WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND index_name = 'idx_pmt_invite_invitee_user');
SET @sql := IF(@has = 0,
  'ALTER TABLE pmt_invite ADD KEY idx_pmt_invite_invitee_user (invitee_user_no)',
  'SELECT ''idx_pmt_invite_invitee_user 已在，跳过''');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 6. 执行后核对：pmt_activity 两列在；pmt_invite 25 列，五个新列都在；三个编号列 NOT NULL varchar(64)；唯一键在。
--    不对齐、可接受：.61 实表 version 为 int（设计 bigint），status 可为空 —— 代码不受影响，不改。
SELECT column_name FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_activity'
   AND column_name IN ('inviter_reward_count', 'invitee_reward_count');
SELECT COUNT(*) AS columns FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite';
SELECT column_name, column_type, is_nullable FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite'
   AND column_name IN ('tenant_no', 'device_id', 'phone_tail', 'is_new_user', 'reward_error',
                       'activity_no', 'inviter_user_no', 'invitee_user_no')
 ORDER BY ordinal_position;
SELECT index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'pmt_invite' AND index_name LIKE '%pmt_invite%'
 GROUP BY index_name;
