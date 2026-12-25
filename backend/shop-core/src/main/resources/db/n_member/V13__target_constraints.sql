-- 会员营销库目标形态第一批：业务编号唯一、键里的列非空、更新时间统一 datetime(3)
-- （库-14，docs/technical/TDD-会员营销库目标形态.md，2026-12-23）。列名都不变，新旧程序都能跑在这个结构上。
--
-- 由 root 执行。先把下面每条「核对」单独跑一遍，都应当没有结果；有就先处理数据，本脚本不替人决定留哪一行。
-- 会话时区用数据库默认的，不要另设：timestamp 换成 datetime 时按会话时区取值，要和程序现在读到的一样。
-- 每张表一条 ALTER，要么整条生效要么不动。中途报错时前面的表已经改好：处理完数据，从报错的那张表的 UPDATE 起接着跑。

-- 空值一律报错，不许按宽松模式改成空串或 0
SET @member_target_sql_mode = @@SESSION.sql_mode;
SET SESSION sql_mode = CONCAT_WS(',', NULLIF(@@SESSION.sql_mode, ''), 'STRICT_ALL_TABLES');

-- 1 活动：活动号是业务编号。
-- 核对：SELECT id FROM pmt_activity WHERE activity_no IS NULL;
-- 核对：SELECT activity_no, COUNT(*) FROM pmt_activity GROUP BY activity_no HAVING COUNT(*) > 1;
ALTER TABLE `pmt_activity`
  MODIFY COLUMN `activity_no` varchar(32) NOT NULL COMMENT '活动号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_pmt_activity_no`,
  ADD UNIQUE KEY `uk_pmt_activity_no` (`activity_no`);

-- 2 活动版本：唯一键 V1 就有，但键里的列可空，空值不参与唯一比较。
-- 核对：SELECT id FROM pmt_activity_version WHERE version_no IS NULL OR activity_no IS NULL OR version_index IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), version_no, COUNT(*) FROM pmt_activity_version GROUP BY IFNULL(tenant_no, 'MAIN'), version_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), activity_no, version_index, COUNT(*) FROM pmt_activity_version GROUP BY IFNULL(tenant_no, 'MAIN'), activity_no, version_index HAVING COUNT(*) > 1;
UPDATE `pmt_activity_version` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `pmt_activity_version`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `version_no` varchar(32) NOT NULL COMMENT '活动版本号，发布后不可变',
  MODIFY COLUMN `activity_no` varchar(32) NOT NULL COMMENT '活动号',
  MODIFY COLUMN `version_index` int NOT NULL COMMENT '版本序号，逐次递增',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';

-- 3 名额预留：同上，只补非空。
-- 核对：SELECT id FROM pmt_reservation WHERE reservation_no IS NULL OR reservation_type IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), reservation_no, COUNT(*) FROM pmt_reservation GROUP BY IFNULL(tenant_no, 'MAIN'), reservation_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), reservation_type, source_key, COUNT(*) FROM pmt_reservation GROUP BY IFNULL(tenant_no, 'MAIN'), reservation_type, source_key HAVING COUNT(*) > 1;
UPDATE `pmt_reservation` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `pmt_reservation`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `reservation_no` varchar(32) NOT NULL COMMENT '预留号',
  MODIFY COLUMN `reservation_type` varchar(16) NOT NULL COMMENT '预留类型：ACTIVITY 活动参与 / ORDER_ACT 订单用活动 / SV_ISSUE 储值发行额度 / ENT_SALE 付费卡券售卖',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';

-- 4 额度：一个对象一行总量、每人一行，唯一的是「对象 + 维度 + 人」。活动的每人行也带活动号，(租户, 活动) 不唯一，那个键去掉。
-- 总量行的用户号约定为空串，代码按空串找；空值找不到，先补成空串。
-- 核对：SELECT id FROM pmt_quota WHERE quota_no IS NULL OR target_type IS NULL OR target_no IS NULL OR quota_dimension IS NULL OR (user_no IS NULL AND quota_dimension <> 'TOTAL');
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), quota_no, COUNT(*) FROM pmt_quota GROUP BY IFNULL(tenant_no, 'MAIN'), quota_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), target_type, target_no, quota_dimension, IFNULL(user_no, ''), COUNT(*) FROM pmt_quota GROUP BY IFNULL(tenant_no, 'MAIN'), target_type, target_no, quota_dimension, IFNULL(user_no, '') HAVING COUNT(*) > 1;
UPDATE `pmt_quota` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
UPDATE `pmt_quota` SET `user_no` = '', `updated_at` = `updated_at` WHERE `user_no` IS NULL AND `quota_dimension` = 'TOTAL';
ALTER TABLE `pmt_quota`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `quota_no` varchar(32) NOT NULL COMMENT '额度号',
  MODIFY COLUMN `target_type` varchar(24) NOT NULL COMMENT '额度对象类型：ACTIVITY 活动 / TEMPLATE 卡券模板 / SV_ISSUER 储值发行方 / INSTANCE 持有的卡券',
  MODIFY COLUMN `target_no` varchar(32) NOT NULL COMMENT '额度对象编号：活动号、模板号、发行方号或卡券实例号',
  MODIFY COLUMN `quota_dimension` varchar(16) NOT NULL COMMENT '额度维度：TOTAL 总量 / PER_USER 每人 / PERIOD 周期（每日）',
  MODIFY COLUMN `user_no` varchar(32) NOT NULL DEFAULT '' COMMENT 'PER_USER 行的用户；总量行为空串',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_budget`,
  DROP KEY `ix_quota_target`,
  ADD UNIQUE KEY `uk_quota_no` (`tenant_no`, `quota_no`),
  ADD UNIQUE KEY `uk_quota_target` (`tenant_no`, `target_type`, `target_no`, `quota_dimension`, `user_no`);

-- 5 卡券模板：改一次券就多一行新版本，模板号跨版本不变，唯一的是版本号。模板号上的键改成普通索引的名字。
-- 核对：SELECT id FROM ent_template WHERE template_no IS NULL OR version_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), version_no, COUNT(*) FROM ent_template GROUP BY IFNULL(tenant_no, 'MAIN'), version_no HAVING COUNT(*) > 1;
UPDATE `ent_template` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_template`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `template_no` varchar(32) NOT NULL COMMENT '卡券模板号，跨版本不变',
  MODIFY COLUMN `version_no` varchar(32) NOT NULL COMMENT '版本号，每发布一次一行',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_template`,
  ADD UNIQUE KEY `uk_template_version` (`tenant_no`, `version_no`),
  ADD KEY `ix_template_no` (`tenant_no`, `template_no`);

-- 6 发放批次。
-- 核对：SELECT id FROM ent_issue_batch WHERE batch_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), batch_no, COUNT(*) FROM ent_issue_batch GROUP BY IFNULL(tenant_no, 'MAIN'), batch_no HAVING COUNT(*) > 1;
UPDATE `ent_issue_batch` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_issue_batch`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `batch_no` varchar(32) NOT NULL COMMENT '批次号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_batch`,
  ADD UNIQUE KEY `uk_batch` (`tenant_no`, `batch_no`);

-- 7 发放记录：卖次卡、发邀请奖的发放号由订单行或活动算出，重复执行靠它挡住。
-- 核对：SELECT id FROM ent_grant WHERE grant_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), grant_no, COUNT(*) FROM ent_grant GROUP BY IFNULL(tenant_no, 'MAIN'), grant_no HAVING COUNT(*) > 1;
UPDATE `ent_grant` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_grant`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `grant_no` varchar(32) NOT NULL COMMENT '发放号；一次充值也是一次发放，充值号即发放号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_grant`,
  ADD UNIQUE KEY `uk_grant` (`tenant_no`, `grant_no`);

-- 8 卡券实例：券号唯一，一次发放里的第几张也唯一。
-- 核对：SELECT id FROM ent_instance WHERE instance_no IS NULL OR grant_no IS NULL OR unit_index IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), instance_no, COUNT(*) FROM ent_instance GROUP BY IFNULL(tenant_no, 'MAIN'), instance_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), grant_no, unit_index, COUNT(*) FROM ent_instance GROUP BY IFNULL(tenant_no, 'MAIN'), grant_no, unit_index HAVING COUNT(*) > 1;
UPDATE `ent_instance` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_instance`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `instance_no` varchar(32) NOT NULL COMMENT '持有卡券号（一张券、一张次卡或一笔储值批次）',
  MODIFY COLUMN `grant_no` varchar(32) NOT NULL COMMENT '来自哪次发放',
  MODIFY COLUMN `unit_index` int NOT NULL COMMENT '本次发放中的第几张，从 1 起',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_instance`,
  DROP KEY `uk_grant_unit`,
  ADD UNIQUE KEY `uk_instance` (`tenant_no`, `instance_no`),
  ADD UNIQUE KEY `uk_grant_unit` (`tenant_no`, `grant_no`, `unit_index`);

-- 9 卡券流水：每张卡券的序号连续不重。
-- 核对：SELECT id FROM ent_ledger WHERE entry_no IS NULL OR instance_no IS NULL OR asset_seq IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), entry_no, COUNT(*) FROM ent_ledger GROUP BY IFNULL(tenant_no, 'MAIN'), entry_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), instance_no, asset_seq, COUNT(*) FROM ent_ledger GROUP BY IFNULL(tenant_no, 'MAIN'), instance_no, asset_seq HAVING COUNT(*) > 1;
UPDATE `ent_ledger` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_ledger`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `entry_no` varchar(32) NOT NULL COMMENT '流水号（原储值凭证号并入此列）',
  MODIFY COLUMN `instance_no` varchar(32) NOT NULL COMMENT '卡券实例号（储值为批次实例）',
  MODIFY COLUMN `asset_seq` bigint NOT NULL COMMENT '该卡券上的有序记账序号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  DROP KEY `uk_ent_entry`,
  DROP KEY `uk_asset_seq`,
  ADD UNIQUE KEY `uk_ent_entry` (`tenant_no`, `entry_no`),
  ADD UNIQUE KEY `uk_asset_seq` (`tenant_no`, `instance_no`, `asset_seq`);

-- 10 使用记录：唯一键 V1 就有，只补非空。
-- 核对：SELECT id FROM ent_usage WHERE usage_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), usage_no, COUNT(*) FROM ent_usage GROUP BY IFNULL(tenant_no, 'MAIN'), usage_no HAVING COUNT(*) > 1;
UPDATE `ent_usage` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `ent_usage`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `usage_no` varchar(32) NOT NULL COMMENT '使用记录号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';

-- 11 等级规则：两个人同时第一次发布时没有行可锁，靠版本号唯一挡住后到的。
-- 核对：SELECT id FROM mbr_level_rule WHERE rule_no IS NULL OR version_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), version_no, COUNT(*) FROM mbr_level_rule GROUP BY IFNULL(tenant_no, 'MAIN'), version_no HAVING COUNT(*) > 1;
UPDATE `mbr_level_rule` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `mbr_level_rule`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `rule_no` varchar(32) NOT NULL COMMENT '等级规则号，跨版本不变',
  MODIFY COLUMN `version_no` varchar(32) NOT NULL COMMENT '版本号，每发布一次一行',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  ADD UNIQUE KEY `uk_mbr_level_rule_version` (`tenant_no`, `version_no`),
  ADD KEY `idx_mbr_level_rule` (`tenant_no`, `rule_no`, `version_no`),
  ADD KEY `idx_mbr_level_rule_scope` (`tenant_no`, `scope_type`, `scope_no`, `status`, `effective_from`);

-- 12 会员设置：一个主体一行。
-- 核对：SELECT id FROM mbr_setting WHERE entity_no IS NULL;
-- 核对：SELECT tenant_no, entity_no, COUNT(*) FROM mbr_setting GROUP BY tenant_no, entity_no HAVING COUNT(*) > 1;
ALTER TABLE `mbr_setting`
  MODIFY COLUMN `entity_no` varchar(64) NOT NULL COMMENT '商家主体号',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  ADD UNIQUE KEY `uk_mbr_setting_entity` (`tenant_no`, `entity_no`);

-- 13 触达明细：一次任务里每个会员一行。触达号可空：待发和跳过的行没有触达号，空值不受唯一键约束。
-- 核对：SELECT id FROM mbr_reach_log WHERE member_no IS NULL;
-- 核对：SELECT reach_no, COUNT(*) FROM mbr_reach_log WHERE reach_no IS NOT NULL GROUP BY reach_no HAVING COUNT(*) > 1;
-- 核对：SELECT task_no, member_no, COUNT(*) FROM mbr_reach_log WHERE task_no IS NOT NULL GROUP BY task_no, member_no HAVING COUNT(*) > 1;
ALTER TABLE `mbr_reach_log`
  MODIFY COLUMN `member_no` varchar(64) NOT NULL COMMENT '触达的会员',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  ADD UNIQUE KEY `uk_mbr_reach_no` (`reach_no`),
  ADD UNIQUE KEY `uk_mbr_reach_task_member` (`task_no`, `member_no`),
  ADD KEY `idx_mbr_reach_gate` (`entity_no`, `member_no`, `scene`, `sent_at`),
  ADD KEY `idx_mbr_reach_pending` (`task_no`, `outcome`, `member_no`);

-- 14 储值发行方：现在没有代码读写。
-- 核对：SELECT id FROM sv_issuer WHERE issuer_no IS NULL OR version_no IS NULL;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), issuer_no, version_no, COUNT(*) FROM sv_issuer GROUP BY IFNULL(tenant_no, 'MAIN'), issuer_no, version_no HAVING COUNT(*) > 1;
-- 核对：SELECT IFNULL(tenant_no, 'MAIN'), version_no, COUNT(*) FROM sv_issuer GROUP BY IFNULL(tenant_no, 'MAIN'), version_no HAVING COUNT(*) > 1;
UPDATE `sv_issuer` SET `tenant_no` = 'MAIN', `updated_at` = `updated_at` WHERE `tenant_no` IS NULL;
ALTER TABLE `sv_issuer`
  MODIFY COLUMN `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  MODIFY COLUMN `issuer_no` varchar(64) NOT NULL COMMENT '发行方号，跨版本不变',
  MODIFY COLUMN `version_no` varchar(32) NOT NULL COMMENT '版本号（原 issuer_version_no），每发布一次一行',
  MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  ADD UNIQUE KEY `uk_sv_issuer_version` (`tenant_no`, `issuer_no`, `version_no`),
  ADD UNIQUE KEY `uk_sv_issuer_version_no` (`tenant_no`, `version_no`),
  ADD KEY `idx_sv_issuer_scope` (`tenant_no`, `scope_type`, `scope_no`, `status`);

-- 15 其余 21 张表只换更新时间的类型：值不变，精度从秒到毫秒。没有约束要核对。
ALTER TABLE `ent_use_intent` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_brand_audience_snapshot` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_favorite` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_member` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_member_source` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_member_tag` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_reach_task` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_segment` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_store_profile` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mbr_tag` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mkt_attribution` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_activity_scope` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_auto_coupon_rule` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_brand_cost_rule` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_brand_cost_source` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_enrollment` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_group` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_group_member` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_invite` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `pmt_platform_subsidy` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `sv_issuer_store_access` MODIFY COLUMN `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';

SET SESSION sql_mode = @member_target_sql_mode;
