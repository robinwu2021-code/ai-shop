-- 会员生日与自动发券（功能-15，TDD-会员生日来源与自动发券）。只存月日：用途只有生日送券，不收年份。
ALTER TABLE `mbr_member`
  ADD COLUMN `birthday` char(5) DEFAULT NULL COMMENT '生日，只有月日 MM-DD，本人自愿填；空 = 没填' AFTER `remark`,
  ADD KEY `ix_member_birthday` (`entity_no`, `birthday`);

CREATE TABLE `pmt_auto_coupon_rule` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `rule_no` varchar(32) NOT NULL COMMENT '规则号，也是发放记录的来源单号',
  `entity_no` varchar(32) NOT NULL COMMENT '商家主体号',
  `trigger_type` varchar(16) NOT NULL COMMENT '规则种类：BIRTHDAY 生日 / IDLE 沉睡唤醒 / REPURCHASE 复购',
  `coupon_no` varchar(32) NOT NULL COMMENT '发哪张券（ent_template.template_no）',
  `idle_days` int DEFAULT NULL COMMENT '上次下单后满几天；生日规则为空',
  `total_limit` int NOT NULL COMMENT '一共最多发几张',
  `enabled` tinyint NOT NULL DEFAULT 0 COMMENT '是否开启：0 关 / 1 开',
  `scan_after_id` bigint NOT NULL DEFAULT 0 COMMENT '进度：会员表主键扫到哪了，0 = 从头',
  `scanned_at` datetime(3) DEFAULT NULL COMMENT '上次处理的时间，UTC；久没处理的先处理',
  `last_error` varchar(64) DEFAULT NULL COMMENT '最近一次发不出去的原因码，发成后清空',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_auto_coupon_rule` (`tenant_no`, `rule_no`),
  UNIQUE KEY `uk_auto_coupon_type` (`tenant_no`, `entity_no`, `trigger_type`),
  KEY `ix_auto_coupon_due` (`enabled`, `trigger_type`, `scanned_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='自动发券规则：生日、沉睡唤醒、复购';
