-- 会员营销库 24 个毫秒时间列换成 datetime(3)，存 UTC（库-14 第三批，TDD-会员营销库目标形态）。
-- 存量按毫秒换算，不丢；从固定起点相加，不受会话时区影响。更新时间不动。接口仍收发毫秒。
-- 新旧程序不能同时跑：停机，执行脚本，换包，再启动。
-- 每张表四步：旧列改名、加新列、换算、去旧列并把索引加回。中途报错时前面的表已改好，从报错那一步起接着跑。
-- 执行前先跑下面的核对，应当没有结果；有结果说明值不是正常的毫秒时间，换算会报错。
-- 核对：SELECT 'mbr_member.first_order_at' AS col, COUNT(*) AS n FROM `mbr_member` WHERE `first_order_at` < 0 OR `first_order_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_member.last_order_at' AS col, COUNT(*) AS n FROM `mbr_member` WHERE `last_order_at` < 0 OR `last_order_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_member.joined_at' AS col, COUNT(*) AS n FROM `mbr_member` WHERE `joined_at` < 0 OR `joined_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_member.claimed_at' AS col, COUNT(*) AS n FROM `mbr_member` WHERE `claimed_at` < 0 OR `claimed_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_member_source.occurred_at' AS col, COUNT(*) AS n FROM `mbr_member_source` WHERE `occurred_at` < 0 OR `occurred_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_store_profile.first_order_at' AS col, COUNT(*) AS n FROM `mbr_store_profile` WHERE `first_order_at` < 0 OR `first_order_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_store_profile.last_order_at' AS col, COUNT(*) AS n FROM `mbr_store_profile` WHERE `last_order_at` < 0 OR `last_order_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_member_tag.tagged_at' AS col, COUNT(*) AS n FROM `mbr_member_tag` WHERE `tagged_at` < 0 OR `tagged_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_segment.counted_at' AS col, COUNT(*) AS n FROM `mbr_segment` WHERE `counted_at` < 0 OR `counted_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_activity.start_at' AS col, COUNT(*) AS n FROM `pmt_activity` WHERE `start_at` < 0 OR `start_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_activity.end_at' AS col, COUNT(*) AS n FROM `pmt_activity` WHERE `end_at` < 0 OR `end_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_activity.enroll_deadline' AS col, COUNT(*) AS n FROM `pmt_activity` WHERE `enroll_deadline` < 0 OR `enroll_deadline` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_enrollment.reviewed_at' AS col, COUNT(*) AS n FROM `pmt_enrollment` WHERE `reviewed_at` < 0 OR `reviewed_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_group.end_at' AS col, COUNT(*) AS n FROM `pmt_group` WHERE `end_at` < 0 OR `end_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_group.notified_at' AS col, COUNT(*) AS n FROM `pmt_group` WHERE `notified_at` < 0 OR `notified_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'pmt_group_member.joined_at' AS col, COUNT(*) AS n FROM `pmt_group_member` WHERE `joined_at` < 0 OR `joined_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_task.scheduled_at' AS col, COUNT(*) AS n FROM `mbr_reach_task` WHERE `scheduled_at` < 0 OR `scheduled_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_task.sent_at' AS col, COUNT(*) AS n FROM `mbr_reach_task` WHERE `sent_at` < 0 OR `sent_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_task.stats_until' AS col, COUNT(*) AS n FROM `mbr_reach_task` WHERE `stats_until` < 0 OR `stats_until` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_log.sent_at' AS col, COUNT(*) AS n FROM `mbr_reach_log` WHERE `sent_at` < 0 OR `sent_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_log.opened_at' AS col, COUNT(*) AS n FROM `mbr_reach_log` WHERE `opened_at` < 0 OR `opened_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mbr_reach_log.ordered_at' AS col, COUNT(*) AS n FROM `mbr_reach_log` WHERE `ordered_at` < 0 OR `ordered_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mkt_attribution.expire_at' AS col, COUNT(*) AS n FROM `mkt_attribution` WHERE `expire_at` < 0 OR `expire_at` > 253402300799999 HAVING n > 0;
-- 核对：SELECT 'mkt_attribution_log.at' AS col, COUNT(*) AS n FROM `mkt_attribution_log` WHERE `at` < 0 OR `at` > 253402300799999 HAVING n > 0;

ALTER TABLE `mbr_member`
  DROP KEY `idx_mbr_member_last`,
  RENAME COLUMN `first_order_at` TO `first_order_at_ms`,
  RENAME COLUMN `last_order_at` TO `last_order_at_ms`,
  RENAME COLUMN `joined_at` TO `joined_at_ms`,
  RENAME COLUMN `claimed_at` TO `claimed_at_ms`;
ALTER TABLE `mbr_member`
  ADD COLUMN `first_order_at` datetime(3) DEFAULT NULL AFTER `first_order_at_ms`,
  ADD COLUMN `last_order_at` datetime(3) DEFAULT NULL AFTER `last_order_at_ms`,
  ADD COLUMN `joined_at` datetime(3) DEFAULT NULL AFTER `joined_at_ms`,
  ADD COLUMN `claimed_at` datetime(3) DEFAULT NULL AFTER `claimed_at_ms`;
UPDATE `mbr_member` SET
  `first_order_at` = TIMESTAMPADD(MICROSECOND, `first_order_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `last_order_at` = TIMESTAMPADD(MICROSECOND, `last_order_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `joined_at` = TIMESTAMPADD(MICROSECOND, `joined_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `claimed_at` = TIMESTAMPADD(MICROSECOND, `claimed_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_member`
  MODIFY COLUMN `first_order_at` datetime(3) DEFAULT NULL COMMENT '首单时间（UTC）',
  MODIFY COLUMN `last_order_at` datetime(3) DEFAULT NULL COMMENT '最近一单时间（UTC）',
  MODIFY COLUMN `joined_at` datetime(3) DEFAULT NULL COMMENT '入会时间（UTC）',
  MODIFY COLUMN `claimed_at` datetime(3) DEFAULT NULL COMMENT '线索被本人认领的时间（UTC）',
  DROP COLUMN `first_order_at_ms`,
  DROP COLUMN `last_order_at_ms`,
  DROP COLUMN `joined_at_ms`,
  DROP COLUMN `claimed_at_ms`,
  ADD KEY `idx_mbr_member_last` (`entity_no`, `last_order_at`);

ALTER TABLE `mbr_member_source`
  DROP KEY `idx_mbr_source_inviter`,
  DROP KEY `idx_mbr_source_member`,
  DROP KEY `idx_mbr_source_order`,
  DROP KEY `idx_mbr_source_store`,
  RENAME COLUMN `occurred_at` TO `occurred_at_ms`;
ALTER TABLE `mbr_member_source`
  ADD COLUMN `occurred_at` datetime(3) DEFAULT NULL AFTER `occurred_at_ms`;
UPDATE `mbr_member_source` SET
  `occurred_at` = TIMESTAMPADD(MICROSECOND, `occurred_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_member_source`
  MODIFY COLUMN `occurred_at` datetime(3) NOT NULL COMMENT '发生时间（UTC）',
  DROP COLUMN `occurred_at_ms`,
  ADD KEY `idx_mbr_source_inviter` (`entity_no`, `inviter_user_no`, `occurred_at`),
  ADD KEY `idx_mbr_source_member` (`member_no`, `occurred_at`),
  ADD KEY `idx_mbr_source_order` (`entity_no`, `source_type`, `occurred_at`),
  ADD KEY `idx_mbr_source_store` (`entity_no`, `store_no`, `occurred_at`);

ALTER TABLE `mbr_store_profile`
  RENAME COLUMN `first_order_at` TO `first_order_at_ms`,
  RENAME COLUMN `last_order_at` TO `last_order_at_ms`;
ALTER TABLE `mbr_store_profile`
  ADD COLUMN `first_order_at` datetime(3) DEFAULT NULL AFTER `first_order_at_ms`,
  ADD COLUMN `last_order_at` datetime(3) DEFAULT NULL AFTER `last_order_at_ms`;
UPDATE `mbr_store_profile` SET
  `first_order_at` = TIMESTAMPADD(MICROSECOND, `first_order_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `last_order_at` = TIMESTAMPADD(MICROSECOND, `last_order_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_store_profile`
  MODIFY COLUMN `first_order_at` datetime(3) DEFAULT NULL COMMENT '该店首单时间（UTC）',
  MODIFY COLUMN `last_order_at` datetime(3) DEFAULT NULL COMMENT '该店末单时间（UTC）',
  DROP COLUMN `first_order_at_ms`,
  DROP COLUMN `last_order_at_ms`;

ALTER TABLE `mbr_member_tag`
  RENAME COLUMN `tagged_at` TO `tagged_at_ms`;
ALTER TABLE `mbr_member_tag`
  ADD COLUMN `tagged_at` datetime(3) DEFAULT NULL AFTER `tagged_at_ms`;
UPDATE `mbr_member_tag` SET
  `tagged_at` = TIMESTAMPADD(MICROSECOND, `tagged_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_member_tag`
  MODIFY COLUMN `tagged_at` datetime(3) NOT NULL COMMENT '打标签时间（UTC）',
  DROP COLUMN `tagged_at_ms`;

ALTER TABLE `mbr_segment`
  RENAME COLUMN `counted_at` TO `counted_at_ms`;
ALTER TABLE `mbr_segment`
  ADD COLUMN `counted_at` datetime(3) DEFAULT NULL AFTER `counted_at_ms`;
UPDATE `mbr_segment` SET
  `counted_at` = TIMESTAMPADD(MICROSECOND, `counted_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_segment`
  MODIFY COLUMN `counted_at` datetime(3) DEFAULT NULL COMMENT '上次计数时间（UTC）',
  DROP COLUMN `counted_at_ms`;

ALTER TABLE `pmt_activity`
  DROP KEY `idx_pmt_activity_live`,
  RENAME COLUMN `start_at` TO `start_at_ms`,
  RENAME COLUMN `end_at` TO `end_at_ms`,
  RENAME COLUMN `enroll_deadline` TO `enroll_deadline_ms`;
ALTER TABLE `pmt_activity`
  ADD COLUMN `start_at` datetime(3) DEFAULT NULL AFTER `start_at_ms`,
  ADD COLUMN `end_at` datetime(3) DEFAULT NULL AFTER `end_at_ms`,
  ADD COLUMN `enroll_deadline` datetime(3) DEFAULT NULL AFTER `enroll_deadline_ms`;
UPDATE `pmt_activity` SET
  `start_at` = TIMESTAMPADD(MICROSECOND, `start_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `end_at` = TIMESTAMPADD(MICROSECOND, `end_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `enroll_deadline` = TIMESTAMPADD(MICROSECOND, `enroll_deadline_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `pmt_activity`
  MODIFY COLUMN `start_at` datetime(3) DEFAULT NULL COMMENT '开始时间（UTC），ALWAYS_ON 可为空',
  MODIFY COLUMN `end_at` datetime(3) DEFAULT NULL COMMENT '结束时间（UTC）',
  MODIFY COLUMN `enroll_deadline` datetime(3) DEFAULT NULL COMMENT '平台活动报名截止（UTC）',
  DROP COLUMN `start_at_ms`,
  DROP COLUMN `end_at_ms`,
  DROP COLUMN `enroll_deadline_ms`,
  ADD KEY `idx_pmt_activity_live` (`entity_no`, `status`, `start_at`, `end_at`);

ALTER TABLE `pmt_enrollment`
  RENAME COLUMN `reviewed_at` TO `reviewed_at_ms`;
ALTER TABLE `pmt_enrollment`
  ADD COLUMN `reviewed_at` datetime(3) DEFAULT NULL AFTER `reviewed_at_ms`;
UPDATE `pmt_enrollment` SET
  `reviewed_at` = TIMESTAMPADD(MICROSECOND, `reviewed_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `pmt_enrollment`
  MODIFY COLUMN `reviewed_at` datetime(3) DEFAULT NULL COMMENT '审核结论时间（UTC）',
  DROP COLUMN `reviewed_at_ms`;

ALTER TABLE `pmt_group`
  DROP KEY `idx_status_end`,
  RENAME COLUMN `end_at` TO `end_at_ms`,
  RENAME COLUMN `notified_at` TO `notified_at_ms`;
ALTER TABLE `pmt_group`
  ADD COLUMN `end_at` datetime(3) DEFAULT NULL AFTER `end_at_ms`,
  ADD COLUMN `notified_at` datetime(3) DEFAULT NULL AFTER `notified_at_ms`;
UPDATE `pmt_group` SET
  `end_at` = TIMESTAMPADD(MICROSECOND, `end_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `notified_at` = TIMESTAMPADD(MICROSECOND, `notified_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `pmt_group`
  MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '成团截止时间（UTC）',
  MODIFY COLUMN `notified_at` datetime(3) DEFAULT NULL COMMENT '成团或失败通知发送时间（UTC），空 = 未发',
  DROP COLUMN `end_at_ms`,
  DROP COLUMN `notified_at_ms`,
  ADD KEY `idx_status_end` (`status`, `end_at`);

ALTER TABLE `pmt_group_member`
  RENAME COLUMN `joined_at` TO `joined_at_ms`;
ALTER TABLE `pmt_group_member`
  ADD COLUMN `joined_at` datetime(3) DEFAULT NULL AFTER `joined_at_ms`;
UPDATE `pmt_group_member` SET
  `joined_at` = TIMESTAMPADD(MICROSECOND, `joined_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `pmt_group_member`
  MODIFY COLUMN `joined_at` datetime(3) NOT NULL COMMENT '参团时间（UTC）',
  DROP COLUMN `joined_at_ms`;

ALTER TABLE `mbr_reach_task`
  DROP KEY `idx_mbr_reach_task_entity`,
  RENAME COLUMN `scheduled_at` TO `scheduled_at_ms`,
  RENAME COLUMN `sent_at` TO `sent_at_ms`,
  RENAME COLUMN `stats_until` TO `stats_until_ms`;
ALTER TABLE `mbr_reach_task`
  ADD COLUMN `scheduled_at` datetime(3) DEFAULT NULL AFTER `scheduled_at_ms`,
  ADD COLUMN `sent_at` datetime(3) DEFAULT NULL AFTER `sent_at_ms`,
  ADD COLUMN `stats_until` datetime(3) DEFAULT NULL AFTER `stats_until_ms`;
UPDATE `mbr_reach_task` SET
  `scheduled_at` = TIMESTAMPADD(MICROSECOND, `scheduled_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `sent_at` = TIMESTAMPADD(MICROSECOND, `sent_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `stats_until` = TIMESTAMPADD(MICROSECOND, `stats_until_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_reach_task`
  MODIFY COLUMN `scheduled_at` datetime(3) DEFAULT NULL COMMENT '预约到期时间（UTC）',
  MODIFY COLUMN `sent_at` datetime(3) NOT NULL COMMENT '发送时间（UTC）',
  MODIFY COLUMN `stats_until` datetime(3) NOT NULL COMMENT '统计截止时间（UTC）（发送时间 + 归因窗口），过后数字不再变',
  DROP COLUMN `scheduled_at_ms`,
  DROP COLUMN `sent_at_ms`,
  DROP COLUMN `stats_until_ms`,
  ADD KEY `idx_mbr_reach_task_entity` (`entity_no`, `sent_at`);

ALTER TABLE `mbr_reach_log`
  DROP KEY `idx_mbr_reach_gate`,
  RENAME COLUMN `sent_at` TO `sent_at_ms`,
  RENAME COLUMN `opened_at` TO `opened_at_ms`,
  RENAME COLUMN `ordered_at` TO `ordered_at_ms`;
ALTER TABLE `mbr_reach_log`
  ADD COLUMN `sent_at` datetime(3) DEFAULT NULL AFTER `sent_at_ms`,
  ADD COLUMN `opened_at` datetime(3) DEFAULT NULL AFTER `opened_at_ms`,
  ADD COLUMN `ordered_at` datetime(3) DEFAULT NULL AFTER `ordered_at_ms`;
UPDATE `mbr_reach_log` SET
  `sent_at` = TIMESTAMPADD(MICROSECOND, `sent_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `opened_at` = TIMESTAMPADD(MICROSECOND, `opened_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `ordered_at` = TIMESTAMPADD(MICROSECOND, `ordered_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mbr_reach_log`
  MODIFY COLUMN `sent_at` datetime(3) DEFAULT NULL COMMENT '发送时间（UTC）；未投递为空',
  MODIFY COLUMN `opened_at` datetime(3) DEFAULT NULL COMMENT '打开时间（UTC）',
  MODIFY COLUMN `ordered_at` datetime(3) DEFAULT NULL COMMENT '收到后 7 天内首次下单时间（UTC）',
  DROP COLUMN `sent_at_ms`,
  DROP COLUMN `opened_at_ms`,
  DROP COLUMN `ordered_at_ms`,
  ADD KEY `idx_mbr_reach_gate` (`entity_no`, `member_no`, `scene`, `sent_at`);

ALTER TABLE `mkt_attribution`
  RENAME COLUMN `expire_at` TO `expire_at_ms`;
ALTER TABLE `mkt_attribution`
  ADD COLUMN `expire_at` datetime(3) DEFAULT NULL AFTER `expire_at_ms`;
UPDATE `mkt_attribution` SET
  `expire_at` = TIMESTAMPADD(MICROSECOND, `expire_at_ms` * 1000, '1970-01-01 00:00:00.000'),
  `updated_at` = `updated_at`;
ALTER TABLE `mkt_attribution`
  MODIFY COLUMN `expire_at` datetime(3) NOT NULL COMMENT '归因窗口结束时间（UTC），默认 30 天',
  DROP COLUMN `expire_at_ms`;

ALTER TABLE `mkt_attribution_log`
  DROP KEY `idx_user_at`,
  DROP KEY `idx_attr_log_store`,
  RENAME COLUMN `at` TO `at_ms`;
ALTER TABLE `mkt_attribution_log`
  ADD COLUMN `at` datetime(3) DEFAULT NULL AFTER `at_ms`;
UPDATE `mkt_attribution_log` SET
  `at` = TIMESTAMPADD(MICROSECOND, `at_ms` * 1000, '1970-01-01 00:00:00.000');
ALTER TABLE `mkt_attribution_log`
  MODIFY COLUMN `at` datetime(3) NOT NULL COMMENT '发生时间（UTC）',
  DROP COLUMN `at_ms`,
  ADD KEY `idx_user_at` (`user_no`, `at`),
  ADD KEY `idx_attr_log_store` (`entity_no`, `store_no`, `at`);
