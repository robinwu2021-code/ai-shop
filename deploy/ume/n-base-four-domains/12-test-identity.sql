-- n_base：补建联调期测试身份白名单两张表（2026-12-03，基础功能域 Q3「测试账号」）
-- 状态：建表段已于 2026-12-03 07:00Z 在 .61 执行（用户批准「执行」，HANDOFF-DB 第 12 行）；末尾「166 窗口」段待窗口时另批。可重复执行（CREATE TABLE IF NOT EXISTS，不带数据）；看到 test identity tables ready 即完成。
--
-- ── 为什么要建 ────────────────────────────────────────────────────────────────────────────────
-- 代码：UserMappers.TestIdentityMapper（usr_test_identity，统一验证码 / 统一密码的白名单）与 OtpTestPhoneMapper
-- （usr_otp_test_phone，运营端「测试手机号」页 OpsTestPhoneController、发码 OtpChannelPortImpl）都是 BaseMapper，走**主库**。
-- 81 的主库是 n_base（D8），n_base 没有这两张表：测试身份登录与运营端测试手机号页在 81 上走到就报缺表。
-- 166 现在主库是旧库 ai_shop_ume（有这两张表，9 行 / 0 行）；切 n_base 时主库也换（RUNBOOK-166 §5），届时同样缺表。
-- 表结构与 166 旧库一致（12-03 SHOW CREATE TABLE 核对），只把字符集排序统一为 n_base 默认；两张表在设计里保留原名，
-- 已登记到 docs/technical/design/schema/db-module-tables.csv（平台基础库 · 登录与账号）。
--
-- ── 数据 ──────────────────────────────────────────────────────────────────────────────────────
-- 现在（81 用）只建表不带数据：81 要用哪些号码由测试会话在运营端自己加。
-- 166 切库窗口里再执行文件末尾的「166 窗口」一段，把 166 旧库的测试身份带过来（同在 .61，按唯一键跳过已有的）。
--
-- ── 执行 ──────────────────────────────────────────────────────────────────────────────────────
-- 前置：无（新表，不动已有数据，不需要备份）。回退：DROP TABLE n_base.usr_test_identity, n_base.usr_otp_test_phone;

USE n_base;

CREATE TABLE IF NOT EXISTS `usr_test_identity` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `identity_type` varchar(16) NOT NULL COMMENT 'PHONE / EMAIL',
  `identity_value` varchar(128) NOT NULL COMMENT '规范化后的值：手机号去空格与连字符（如 +886900000102），邮箱小写',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '停用即时生效',
  `remark` varchar(128) DEFAULT NULL COMMENT '这一条为什么存在',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_test_identity` (`identity_type`,`identity_value`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='测试身份白名单（统一验证码 / 统一密码，联调期用）';

CREATE TABLE IF NOT EXISTS `usr_otp_test_phone` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `phone` varchar(32) NOT NULL COMMENT '测试手机号：发码时不真发短信，验证码取 code',
  `code` varchar(16) NOT NULL COMMENT '固定验证码',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '停用即时生效',
  `remark` varchar(128) DEFAULT NULL COMMENT '这一条为什么存在',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_otp_test_phone` (`phone`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='测试手机号（固定验证码，联调期用）';

SELECT IF(COUNT(*) = 2, 'test identity tables ready', 'MISSING') AS result
FROM information_schema.tables
WHERE table_schema = 'n_base' AND table_name IN ('usr_test_identity', 'usr_otp_test_phone');

-- ── 166 窗口（RUNBOOK-166 §4 之后、§5 之前执行；现在不要执行）─────────────────────────────────
-- INSERT IGNORE INTO n_base.usr_test_identity
--   (identity_type, identity_value, enabled, remark, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted)
-- SELECT identity_type, identity_value, enabled, remark, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted
-- FROM ai_shop_ume.usr_test_identity;
-- INSERT IGNORE INTO n_base.usr_otp_test_phone
--   (phone, code, enabled, remark, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted)
-- SELECT phone, code, enabled, remark, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted
-- FROM ai_shop_ume.usr_otp_test_phone;
