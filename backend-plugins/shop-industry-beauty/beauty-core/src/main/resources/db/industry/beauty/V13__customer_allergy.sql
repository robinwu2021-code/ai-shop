-- 顾客的过敏提醒（TDD-美业过敏提醒 §2.2）：只加一张表，不碰现有的表。
-- 不依赖 V9、V10，先后都行；与换包前的包共存；可以重跑。必须在换包之前执行，否则新包启动核对缺表，起不来。

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `bty_customer_allergy` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体',
  `identity_kind` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '顾客身份：USER 账号、GUEST 散客',
  `identity_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '用户号或散客号',
  `content_cipher` text CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '过敏提醒密文（AES-GCM），不存明文',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '第一次填的人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '最后改的人',
  `version` bigint NOT NULL DEFAULT '1' COMMENT '版本，每改一次加一',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '固定为 0：删除是删掉整行，不打标记',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bty_customer_allergy_identity` (`tenant_no`, `entity_no`, `identity_kind`, `identity_ref`),
  CONSTRAINT `ck_bty_customer_allergy_kind` CHECK (`identity_kind` IN ('USER', 'GUEST'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='顾客的过敏提醒，一位顾客在一个主体里一行';
