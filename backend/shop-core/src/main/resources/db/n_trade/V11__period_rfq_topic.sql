-- 集单、求团、报价修订、首页推荐位落到门店交易库（库-09、库-10，TDD-会员营销通用能力-归因邀请与迁表 §2.3）。
-- cmt_period、rfq_* 三张 V1 就建了，代码此前没有读写它们；这里把毫秒列换成 datetime(3)（UTC）、金额列改成 _amount，
-- 与代码换绑同一次上线。已有行按毫秒换算，不丢；换算用固定起点相加，不受会话时区影响。

-- 集单
ALTER TABLE `cmt_period` DROP KEY `idx_pmt_period_due`;
ALTER TABLE `cmt_period` RENAME COLUMN `cutoff_at` TO `cutoff_at_ms`;
ALTER TABLE `cmt_period` ADD COLUMN `cutoff_at` datetime(3) DEFAULT NULL AFTER `cutoff_at_ms`;
UPDATE `cmt_period` SET `cutoff_at` = TIMESTAMPADD(MICROSECOND, `cutoff_at_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `cutoff_at_ms` IS NOT NULL;
ALTER TABLE `cmt_period` MODIFY COLUMN `cutoff_at` datetime(3) NOT NULL COMMENT '截单时刻（UTC），提前截单时改写', DROP COLUMN `cutoff_at_ms`;
ALTER TABLE `cmt_period` RENAME COLUMN `decide_deadline` TO `decide_deadline_ms`;
ALTER TABLE `cmt_period` ADD COLUMN `decide_deadline` datetime(3) DEFAULT NULL AFTER `decide_deadline_ms`;
UPDATE `cmt_period` SET `decide_deadline` = TIMESTAMPADD(MICROSECOND, `decide_deadline_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `decide_deadline_ms` IS NOT NULL;
ALTER TABLE `cmt_period` MODIFY COLUMN `decide_deadline` datetime(3) DEFAULT NULL COMMENT 'SHORT 状态的处理截止时刻（UTC），过点商家未处理即自动取消；进入 SHORT 时按活动设置写死', DROP COLUMN `decide_deadline_ms`;
ALTER TABLE `cmt_period` RENAME COLUMN `decided_at` TO `decided_at_ms`;
ALTER TABLE `cmt_period` ADD COLUMN `decided_at` datetime(3) DEFAULT NULL AFTER `decided_at_ms`;
UPDATE `cmt_period` SET `decided_at` = TIMESTAMPADD(MICROSECOND, `decided_at_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `decided_at_ms` IS NOT NULL;
ALTER TABLE `cmt_period` MODIFY COLUMN `decided_at` datetime(3) DEFAULT NULL COMMENT 'SHORT 处理时刻（UTC）', DROP COLUMN `decided_at_ms`;
ALTER TABLE `cmt_period` ADD KEY `idx_pmt_period_due` (`status`, `cutoff_at`);

-- 求购
ALTER TABLE `rfq_request` DROP KEY `idx_status`;
ALTER TABLE `rfq_request` RENAME COLUMN `end_at` TO `end_at_ms`;
ALTER TABLE `rfq_request` ADD COLUMN `end_at` datetime(3) DEFAULT NULL AFTER `end_at_ms`;
UPDATE `rfq_request` SET `end_at` = TIMESTAMPADD(MICROSECOND, `end_at_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `end_at_ms` IS NOT NULL;
ALTER TABLE `rfq_request` MODIFY COLUMN `end_at` datetime(3) NOT NULL COMMENT '征集截止时间（UTC）', DROP COLUMN `end_at_ms`;
ALTER TABLE `rfq_request`
  MODIFY COLUMN `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  RENAME COLUMN `budget_minor` TO `budget_amount`,
  RENAME COLUMN `locked_price` TO `locked_price_amount`,
  ADD KEY `idx_status` (`status`, `end_at`);

-- 意向
ALTER TABLE `rfq_request_interest` RENAME COLUMN `at` TO `at_ms`;
ALTER TABLE `rfq_request_interest` ADD COLUMN `at` datetime(3) DEFAULT NULL AFTER `at_ms`;
UPDATE `rfq_request_interest` SET `at` = TIMESTAMPADD(MICROSECOND, `at_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `at_ms` IS NOT NULL;
ALTER TABLE `rfq_request_interest` MODIFY COLUMN `at` datetime(3) NOT NULL COMMENT '+1 时间（UTC）', DROP COLUMN `at_ms`;
ALTER TABLE `rfq_request_interest` MODIFY COLUMN `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号';

-- 报价
ALTER TABLE `rfq_quote` RENAME COLUMN `valid_until` TO `valid_until_ms`;
ALTER TABLE `rfq_quote` ADD COLUMN `valid_until` datetime(3) DEFAULT NULL AFTER `valid_until_ms`;
UPDATE `rfq_quote` SET `valid_until` = TIMESTAMPADD(MICROSECOND, `valid_until_ms` * 1000, '1970-01-01 00:00:00.000'), `updated_at` = `updated_at` WHERE `valid_until_ms` IS NOT NULL;
ALTER TABLE `rfq_quote` MODIFY COLUMN `valid_until` datetime(3) NOT NULL COMMENT '报价有效期截止（UTC）', DROP COLUMN `valid_until_ms`;
ALTER TABLE `rfq_quote`
  MODIFY COLUMN `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  RENAME COLUMN `unit_price_minor` TO `unit_price_amount`;

-- 报价修订：随求团放交易库（用户 2026-12-22 定），C 端公示涨价读它，是业务表不是审计日志
CREATE TABLE `rfq_quote_revision` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `quote_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '被改价的报价编号',
  `request_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '报价回应的求购编号',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '报价商家经营主体编号',
  `from_price_amount` bigint NOT NULL COMMENT '改价前单价（分）',
  `to_price_amount` bigint NOT NULL COMMENT '改价后单价（分）',
  `raised` tinyint NOT NULL DEFAULT 0 COMMENT '是否涨价：1 是 / 0 否；C 端公示涨价读它',
  `revised_at` datetime(3) NOT NULL COMMENT '改价时间（UTC）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  KEY `idx_rfq_quote_revision_quote` (`quote_no`),
  KEY `idx_rfq_quote_revision_request` (`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='报价修订：每次改价留一行，C 端公示涨价';

-- 首页推荐位并进专题表；专题的两张表一起从会员营销库搬来，比原表多一列 archived_at，title 放宽到 128
CREATE TABLE `prd_topic` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `topic_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '专题 / 运营位编号',
  `topic_type` varchar(16) NOT NULL DEFAULT 'TOPIC' COMMENT '类型：TOPIC 主题专题 / RANKING 榜单 / HOME_FLOOR 首页楼层 / BANNER 轮播 / CHANNEL 频道',
  `rank_kind` varchar(16) DEFAULT NULL COMMENT 'RANKING：MANUAL 人工挑选 / 其余为按规则计算的榜单类型',
  `capacity` int DEFAULT NULL COMMENT 'RANKING：榜单容量，人工条目数不能超过它；空表示不限',
  `title` varchar(128) NOT NULL COMMENT '名称；专题在 C 端直接展示，运营位只给运营自己认',
  `subtitle` varchar(128) DEFAULT NULL COMMENT '一句话说明，如「7 点前送到」',
  `cover` varchar(512) DEFAULT NULL COMMENT '封面图',
  `community_nos` text NULL COMMENT '投放社区编号 JSON 数组，空 = 全部社区',
  `sort` int NOT NULL DEFAULT 0 COMMENT '同类型内展示顺序，小的在前',
  `start_at` datetime(3) DEFAULT NULL COMMENT '上线时间，空 = 立即',
  `end_at` datetime(3) DEFAULT NULL COMMENT '下线时间，空 = 长期',
  `enabled` tinyint NOT NULL DEFAULT 1 COMMENT '开关；关掉立即下线，不等 end_at',
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE 使用中 / ARCHIVED 已归档（C 端历史链接仍指向它）',
  `archived_at` datetime(3) DEFAULT NULL COMMENT '归档时间，未归档为空',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prd_topic_no` (`topic_no`),
  KEY `idx_prd_topic_type_status_sort` (`topic_type`, `status`, `sort`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='专题与运营位：主题专题、榜单、首页楼层、轮播、频道';

CREATE TABLE `prd_topic_goods` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `topic_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '专题 / 运营位编号',
  `goods_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '商品号',
  `sku_no` varchar(64) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '规格号，榜单按规格挑选时有值；按商品挑选时为空串（不用 NULL：唯一键里 NULL 互不相等）',
  `entity_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '商品所属主体',
  `sort` int NOT NULL DEFAULT 0 COMMENT '专题内排序，小的在前',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prd_topic_goods` (`topic_no`, `goods_no`, `sku_no`),
  KEY `idx_prd_topic_goods_goods_no` (`goods_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='专题下的商品：有序，按商品或按规格挑选';
