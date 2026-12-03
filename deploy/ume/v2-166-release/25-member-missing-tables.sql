-- 25：n_member 补建 mbr_setting、mbr_reach_log，并给 mbr_store_profile 补并入的指标列（D1a/D1b 的依赖）。
-- 背景：D1a、D1b 把会员、标签、分群、设置、触达、归因的 Mapper 切到会员营销句柄。.61 的 n_member 里 mbr_setting、mbr_reach_log
--       不存在（商品订单域 12-03 核对）；mbr_store_profile 按旧版 ddl/07 建，缺字段文档并入自 mbr_member_store 的指标列。
-- 两张表只建不迁数据：旧库 mbr_setting、mbr_reach_log 的数据是否搬、怎么搬另议（见发布清单 §2 步 7）。
-- 不在 n_member 的表（各自随 Mapper 留在主库）：mbr_identity_ticket（并入平台 auth_ticket）、mkt_attribution_log（并入统一审计）、
--   mkt_fission_campaign、mkt_fission_invite、mkt_attribution_rule（C 批另行迁移）。
-- 建表可重复执行；ALTER 不可重复执行（ADD COLUMN 无 IF NOT EXISTS），先跑文末核对。
-- 回退：DROP 本脚本新建的两张表（确认无数据），DROP 本脚本给 mbr_store_profile 加的列与 uk_3、uk_4。

CREATE TABLE IF NOT EXISTS `n_member`.`mbr_setting` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `entity_no` varchar(64) DEFAULT NULL COMMENT '商家主体号',
  `member_scope` varchar(16) DEFAULT NULL COMMENT '会员经营口径：ENTITY 按主体（默认）/ STORE 按门店，只改展示与分层口径，可随时切换',
  `auto_join_on_order` tinyint DEFAULT NULL COMMENT '下单是否自动入会',
  `tenant_no` varchar(32) NOT NULL COMMENT '租户号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会员设置：会员范围、下单是否自动入会';

CREATE TABLE IF NOT EXISTS `n_member`.`mbr_reach_log` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `reach_no` varchar(64) DEFAULT NULL COMMENT '触达记录号',
  `entity_no` varchar(64) DEFAULT NULL COMMENT '商家主体号',
  `member_no` varchar(64) DEFAULT NULL COMMENT '触达的会员',
  `segment_no` varchar(64) DEFAULT NULL COMMENT '这次发给哪个人群',
  `task_no` varchar(64) DEFAULT NULL COMMENT '所属触达任务号',
  `outcome` varchar(24) DEFAULT NULL COMMENT '处理结果：PENDING 待处理 / SENT 已投递 / 或跳过原因（LEAD、TOO_SOON 等）；预约任务到期选定会员时先落 PENDING',
  `channel` varchar(16) DEFAULT NULL COMMENT '触达渠道：PUSH 推送 / SMS 短信 / IN_APP 站内信',
  `scene` varchar(24) DEFAULT NULL COMMENT '场景：NOTICE 公告 / WAKEUP 唤回 / COUPON 发券通知，频次闸按场景分档',
  `sent_at` bigint DEFAULT NULL COMMENT '发送时间（毫秒）；未投递为空',
  `opened_at` bigint DEFAULT NULL COMMENT '打开时间（毫秒）',
  `ordered_at` bigint DEFAULT NULL COMMENT '收到后 7 天内首次下单时间',
  `ordered_amount_minor` bigint DEFAULT NULL COMMENT '归到这次触达的那一单的实付',
  `ordered_ref` varchar(64) DEFAULT NULL COMMENT '归到这次触达的订单号',
  `tenant_no` varchar(32) NOT NULL COMMENT '租户号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='触达明细：同一任务下每个会员一行，登记待处理、跳过或投递结果，以及是否打开、是否下单。恢复扫描按任务号、结果、会员号续跑。吸收原 mbr_reach_recipient（2026-12-03）。未投递的行 sent_at、渠道可空。';

-- mbr_store_profile：并入 mbr_member_store 的指标（对齐字段文档 07 与 ddl/07）
ALTER TABLE `n_member`.`mbr_store_profile`
  ADD COLUMN `member_no` varchar(32) DEFAULT NULL COMMENT '往来所属原主体会员号' AFTER `last_seen_at`,
  ADD COLUMN `entity_no` varchar(32) DEFAULT NULL COMMENT '该会员所属主体' AFTER `member_no`,
  ADD COLUMN `legacy_member_store_id` bigint DEFAULT NULL COMMENT '历史 mbr_member_store 行号' AFTER `entity_no`,
  ADD COLUMN `first_order_at` bigint DEFAULT NULL COMMENT '该店首单时间，毫秒' AFTER `legacy_member_store_id`,
  ADD COLUMN `last_order_at` bigint DEFAULT NULL COMMENT '该店末单时间，毫秒' AFTER `first_order_at`,
  ADD COLUMN `order_count` int NOT NULL DEFAULT 0 COMMENT '该店累计订单数' AFTER `last_order_at`,
  ADD COLUMN `total_spent_minor` bigint NOT NULL DEFAULT 0 COMMENT '该店累计消费，最小货币单位' AFTER `order_count`,
  ADD COLUMN `d90_order_count` int NOT NULL DEFAULT 0 COMMENT '该店近 90 天订单数' AFTER `total_spent_minor`,
  ADD COLUMN `d90_spent_minor` bigint NOT NULL DEFAULT 0 COMMENT '该店近 90 天消费，最小货币单位' AFTER `d90_order_count`,
  ADD COLUMN `level` varchar(16) DEFAULT NULL COMMENT '在该店的经营分层' AFTER `d90_spent_minor`,
  ADD COLUMN `is_first_store` tinyint NOT NULL DEFAULT 0 COMMENT '该店是否为首次来源门店' AFTER `level`,
  ADD UNIQUE KEY `uk_3` (`tenant_no`, `member_no`, `store_no`),
  ADD UNIQUE KEY `uk_4` (`tenant_no`, `legacy_member_store_id`);

-- 核对（执行前：mbr_setting、mbr_reach_log 返回 0 行，mbr_store_profile 的 11 列返回 0 行；执行后分别为 2 行、11 行）
SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME IN ('mbr_setting','mbr_reach_log');
SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = 'n_member' AND TABLE_NAME = 'mbr_store_profile'
  AND COLUMN_NAME IN ('member_no','entity_no','legacy_member_store_id','first_order_at','last_order_at','order_count',
                      'total_spent_minor','d90_order_count','d90_spent_minor','level','is_first_store');
