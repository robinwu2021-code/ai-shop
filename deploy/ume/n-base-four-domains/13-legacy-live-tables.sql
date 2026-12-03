-- n_base：补建 10 张「页面走得到、设计里漏了」的旧表（2026-12-03，基础功能域 Q3「空表分类」）
-- 状态：建表段已于 2026-12-03 07:17Z 在 .61 执行（用户批准「执行」，HANDOFF-DB 第 13 行）；末尾「166 窗口」段待窗口时另批。
-- 可重复执行（CREATE TABLE IF NOT EXISTS，不带数据）；看到 legacy live tables ready | 10 即完成。
--
-- ── 为什么要建 ────────────────────────────────────────────────────────────────────────────────
-- 这 10 张表都走主库句柄（BaseMapper 或主库 JDBC），81 主库已是 n_base、166 切库后也是，n_base 没有它们：
--   mch_store_audit              B 端店招 / 公告提交、运营端人审
--   sys_auth_code                字典目录、运营端授权码、商户进件审核
--   usr_person_merge_log         B 端换手机号
--   usr_account_change_log       账号凭证变更（AccountCredentialServiceImpl）
--   mch_entity_creation_request  B 端新建主体（EntityCreationServiceImpl）；166 旧库 5 行
--   mch_store_entity_claim       门店换主体认领（StoreEntityClaimServiceImpl）；含两列 STORED 生成列
--   mch_store_qrcode_print       运营端门店码
--   mch_violation                运营端违规、团购 / 询价违约
--   sys_media_purge_batch        运营端媒体清理
--   sys_job_run                  任务运行记录（JobSupport、OpsJobController、对账 / 库存任务）。
--                                n_job.job_run 是另一种形状（每个任务一行的现状），不能顶替
-- 第 11 张 sys_channel_category_rule 只有声明没有调用，代码已删，不建。
-- 表结构取自 166 旧库 ai_shop_ume（12-03 SHOW CREATE TABLE），只把字符集排序统一为 n_base 默认、去掉 AUTO_INCREMENT 计数。
-- 已登记到 docs/technical/design/schema/db-module-tables.csv（保留原名）。
--
-- ── 数据 ──────────────────────────────────────────────────────────────────────────────────────
-- 166 旧库只有 mch_entity_creation_request 有 5 行，其余为空。现在（81 用）只建表；166 窗口再执行文件末尾一段。
--
-- ── 执行 ──────────────────────────────────────────────────────────────────────────────────────
-- 前置：无（新表，不动已有数据）。回退：DROP TABLE 下面 10 张（窗口前确认仍为空再删）。

USE n_base;

CREATE TABLE IF NOT EXISTS `mch_store_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `audit_no` varchar(64) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `kind` varchar(16) NOT NULL COMMENT 'BANNER（店招图）/ NOTICE（公告文本）',
  `ref_no` varchar(64) DEFAULT NULL COMMENT '这张单指向哪条业务记录（kind=SERVICE_AREA 时是 mch_service_area.area_no）。NOTICE/BANNER 为空 —— 它们审的是单据自带的 content',
  `content` varchar(1024) NOT NULL COMMENT '待审内容：店招图 URL 或公告原文',
  `status` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PASSED/REJECTED',
  `hits` varchar(512) DEFAULT NULL COMMENT 'JSON 数组：机审命中的敏感词。人审要看到机器为什么标它',
  `submitted_at` bigint NOT NULL,
  `reason` varchar(512) DEFAULT NULL COMMENT '驳回原因。**原样出现在商家 B 端**，所以驳回必须填',
  `decided_at` bigint DEFAULT NULL,
  `decided_by` varchar(64) DEFAULT NULL,
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  `store_no` varchar(64) DEFAULT NULL COMMENT '这条公告发给哪家店。空 = 存量单，通过时按默认店写回',
  `notice_until` bigint DEFAULT NULL COMMENT '提交时选的公告失效时刻（epoch 毫秒）。空 = 长期。kind=NOTICE 才有意义',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_audit_no` (`audit_no`),
  KEY `idx_store_audit_status` (`status`,`submitted_at`),
  KEY `idx_store_audit_ref` (`ref_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='店招与公告的人审队列：只有机审命中的才进来';

CREATE TABLE IF NOT EXISTS `sys_auth_code` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `code` varchar(32) NOT NULL COMMENT '授权码，如 FRESH_VEG。prd_category.required_code 指向它',
  `name` varchar(64) NOT NULL COMMENT '展示名，运营授权时看到的就是它',
  `required_qualification` varchar(64) DEFAULT NULL COMMENT '需要的资质证件名。空 = 无证件要求',
  `sort` int NOT NULL DEFAULT '0',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  `qual_type` varchar(32) DEFAULT NULL COMMENT '这个门槛要哪一类证：BUSINESS_LICENSE/FOOD_PERMIT/FOOD_WORKSHOP/OTHER，与 mch_qualification.qual_type 同值域。NULL = 无需证件（如日用百货、家政）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_auth_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='类目授权码：按码授权，不按类目节点';

CREATE TABLE IF NOT EXISTS `usr_person_merge_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `from_person_no` varchar(64) NOT NULL,
  `to_person_no` varchar(64) NOT NULL,
  `reason` varchar(32) NOT NULL COMMENT 'BIND_PHONE 补号撞上线索档 / CHANGE_PHONE 换号 / OPS 人工',
  `affected_members` int NOT NULL DEFAULT '0',
  `operator_no` varchar(64) DEFAULT NULL COMMENT '人工合并时是谁',
  `merged_at` bigint NOT NULL,
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_person_merge_from` (`from_person_no`),
  KEY `idx_person_merge_to` (`to_person_no`,`merged_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='人档合并留痕：合并不可逆';

CREATE TABLE IF NOT EXISTS `usr_account_change_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_no` varchar(64) NOT NULL,
  `action` varchar(24) NOT NULL,
  `before_masked` varchar(191) DEFAULT NULL,
  `after_masked` varchar(191) DEFAULT NULL,
  `actor_kind` varchar(16) NOT NULL,
  `client_ip` varchar(64) DEFAULT NULL,
  `tenant_no` varchar(64) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_account_change_user` (`user_no`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `mch_entity_creation_request` (
  `tenant_no` varchar(32) NOT NULL,
  `user_no` varchar(64) NOT NULL,
  `request_no` varchar(64) NOT NULL,
  `intent_hash` char(64) NOT NULL,
  `entity_no` varchar(64) DEFAULT NULL,
  `created_at` bigint NOT NULL,
  `initial_profile_hash` char(64) DEFAULT NULL,
  `profile_request_no` varchar(64) DEFAULT NULL,
  PRIMARY KEY (`tenant_no`,`user_no`,`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `mch_store_entity_claim` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(64) NOT NULL DEFAULT 'MAIN',
  `claim_no` varchar(64) NOT NULL,
  `owner_user_no` varchar(64) NOT NULL,
  `request_no` varchar(64) NOT NULL,
  `request_hash` char(64) NOT NULL,
  `source_scope` varchar(128) NOT NULL,
  `source_entity_no` varchar(64) NOT NULL,
  `target_entity_no` varchar(64) NOT NULL,
  `store_no` varchar(64) NOT NULL,
  `store_ref` varchar(64) NOT NULL,
  `expected_store_version` bigint NOT NULL,
  `expected_pay_revision` bigint NOT NULL,
  `source_retire_planned` tinyint NOT NULL,
  `state` varchar(24) NOT NULL,
  `remote_ref` varchar(64) DEFAULT NULL,
  `revoked_staff` int NOT NULL DEFAULT '0',
  `placeholder_retired` tinyint NOT NULL DEFAULT '0',
  `result_json` mediumtext,
  `last_error` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `active_store_no` varchar(64) GENERATED ALWAYS AS ((case when (`state` in (_utf8mb4'COMPLETED',_utf8mb4'ABORTED')) then NULL else `store_no` end)) STORED,
  `active_source_no` varchar(64) GENERATED ALWAYS AS ((case when (`state` in (_utf8mb4'COMPLETED',_utf8mb4'ABORTED')) then NULL else `source_entity_no` end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_claim_no` (`tenant_no`,`claim_no`),
  UNIQUE KEY `uk_store_claim_request` (`tenant_no`,`owner_user_no`,`request_no`),
  UNIQUE KEY `uk_store_claim_active_store` (`tenant_no`,`active_store_no`),
  UNIQUE KEY `uk_store_claim_active_source` (`tenant_no`,`active_source_no`),
  KEY `idx_store_claim_recovery` (`state`,`updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `mch_store_qrcode_print` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `print_no` varchar(64) NOT NULL,
  `entity_no` varchar(64) NOT NULL COMMENT '商家主体。店铺码一主体一码，印刷量因此也挂主体',
  `qty` int NOT NULL COMMENT '本次印量，**有符号** —— 冲减补负数行，不改历史行',
  `size` varchar(32) DEFAULT NULL COMMENT '贴纸尺寸，如 10x10cm。属于这一次印刷，不是门店属性',
  `remark` varchar(255) DEFAULT NULL,
  `operator_no` varchar(64) DEFAULT NULL COMMENT '谁登记的 —— 这是一笔会进成本对账的数',
  `at` bigint NOT NULL,
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `store_no` varchar(64) DEFAULT NULL COMMENT '印的是哪家店的码。历史行回填为该主体的默认店',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_qrcode_print_no` (`print_no`),
  KEY `idx_store_qrcode_print_entity` (`entity_no`,`at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='店铺码印刷量登记台账（线下事实，运营录入）';

CREATE TABLE IF NOT EXISTS `mch_violation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `violation_no` varchar(64) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `type` varchar(16) NOT NULL COMMENT 'FAKE_GOODS/BREACH/PRICE_FRAUD/SERVICE。**只有 BREACH 计入 breach_count**',
  `action` varchar(16) NOT NULL COMMENT 'WARN/LIMIT/SUSPEND。SUSPEND 会真的把商家推到 SUSPENDED',
  `detail` varchar(1024) NOT NULL COMMENT '事实描述与证据出处。必填 —— 没有事实的处置在申诉时站不住',
  `operator_no` varchar(64) DEFAULT NULL COMMENT '处置人（运营 staffNo）',
  `at` bigint NOT NULL COMMENT '处置时间',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  `store_no` varchar(64) DEFAULT NULL COMMENT '门店级处置时的门店号，空=主体级处置',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_violation_no` (`violation_no`),
  KEY `idx_violation_entity` (`entity_no`,`at`),
  KEY `idx_violation_store` (`store_no`,`at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商家违规与处置记录：结论在 mch_entity.breach_count，事实在这里';

CREATE TABLE IF NOT EXISTS `sys_media_purge_batch` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `batch_no` varchar(64) NOT NULL,
  `operator` varchar(64) NOT NULL COMMENT '运营账号',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '发起时的显示名，快照',
  `status` varchar(16) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED / RUNNING / DONE / PARTIAL',
  `total_count` int NOT NULL DEFAULT '0',
  `total_bytes` bigint NOT NULL DEFAULT '0',
  `purged_count` int NOT NULL DEFAULT '0',
  `failed_count` int NOT NULL DEFAULT '0',
  `started_at` datetime DEFAULT NULL,
  `finished_at` datetime DEFAULT NULL,
  `created_at` datetime NOT NULL,
  `updated_at` datetime NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_media_batch_no` (`batch_no`),
  KEY `idx_media_batch_status` (`status`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='图片回收批次：一次人工确认对应一行';

CREATE TABLE IF NOT EXISTS `sys_job_run` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `job_name` varchar(64) NOT NULL COMMENT '任务名，与 @SchedulerLock 的 name 一致',
  `last_run_at` datetime NOT NULL COMMENT '最后一次开始跑的时刻',
  `duration_ms` bigint NOT NULL DEFAULT '0' COMMENT '最后一次耗时',
  `status` varchar(16) NOT NULL COMMENT 'OK / FAILED',
  `detail` varchar(255) DEFAULT NULL COMMENT '这一轮做了什么（「投出 12 条」「关单 3 单」）',
  `error` varchar(512) DEFAULT NULL COMMENT '失败时的原因',
  `consecutive_failures` int NOT NULL DEFAULT '0',
  `run_count` bigint NOT NULL DEFAULT '0' COMMENT '累计跑过多少轮',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_job_name` (`job_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='定时任务运行记录（一个任务一行）';

SELECT IF(COUNT(*) = 10, 'legacy live tables ready', 'MISSING') AS result, COUNT(*) AS tables
FROM information_schema.tables
WHERE table_schema = 'n_base' AND table_name IN ('mch_store_audit', 'sys_auth_code', 'usr_person_merge_log',
  'usr_account_change_log', 'mch_entity_creation_request', 'mch_store_entity_claim', 'mch_store_qrcode_print',
  'mch_violation', 'sys_media_purge_batch', 'sys_job_run');

-- ── 166 窗口（RUNBOOK-166 §4 之后、§5 之前执行；现在不要执行）─────────────────────────────────
-- INSERT IGNORE INTO n_base.mch_entity_creation_request SELECT * FROM ai_shop_ume.mch_entity_creation_request;
