-- 35：门店代码登录（pocket 19 号方案 v3 §12.8、§15.2；TDD-门店代码登录 L-1）。库为 n_base（.81 主库与平台句柄、发号表 sys_sequence 都在 n_base，
--     12-13 在 .61 核对：同一个 schema，不拆 35a/35b）。
--     内容 = 迁移 V753 + mch_device_binding 设备密钥三列（设备绑门店表只在 n_base，迁移链里没有，见 V753 头注）。
--     只加列（可空，或 NOT NULL 带默认值）、索引和一行发号游标；不改已有数据。旧包不读也不写这些列（新列有默认值，
--     旧包插 mch_account / usr_account 照常成功），所以先跑脚本、后换包；反过来新包会因缺列报错，不要先换包。
--     可重复执行：每段先查 information_schema，已加过就跳过。须用户批准后在 .61 执行（用 utf8mb4 客户端，注释才不乱码）。
--
-- 回退（只在新包回退后需要；列都可空，可以不回退）：
--   ALTER TABLE mch_login_log DROP KEY idx_mch_login_store, DROP COLUMN device_id, DROP COLUMN mch_account_no, DROP COLUMN store_no, DROP COLUMN login_method;
--   ALTER TABLE mch_device_binding DROP COLUMN secret_issued_by, DROP COLUMN secret_issued_at, DROP COLUMN device_secret_hash;
--   ALTER TABLE mch_store DROP KEY uk_mch_store_login_code, DROP COLUMN login_code_at, DROP COLUMN login_code;
--   ALTER TABLE mch_account DROP COLUMN temp_pwd_issued_by, DROP COLUMN temp_pwd_expires_at, DROP COLUMN pwd_change_required, DROP COLUMN account_kind;
--   ALTER TABLE usr_account DROP COLUMN account_origin;   -- 回退前先确认没有门店型员工：SELECT COUNT(*) FROM usr_account WHERE account_origin='STAFF';
--   DELETE FROM sys_sequence WHERE seq_name = 'store_login_code';   -- 回退后再上线会从 1000 重新发，已发的门店代码要一起清空

-- 0. 跑前核对（只读）：应为 n_base；后六项都应为 0
SELECT DATABASE() AS db,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_store' AND column_name = 'login_code') AS store_login_code,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_device_binding' AND column_name = 'device_secret_hash') AS device_secret,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_login_log' AND column_name = 'login_method') AS login_method,
  (SELECT COUNT(*) FROM sys_sequence WHERE seq_name = 'store_login_code') AS seq_row,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND column_name = 'account_kind') AS account_kind,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'usr_account' AND column_name = 'account_origin') AS account_origin;

-- 1. 门店：门店代码与发放时间，唯一索引（MySQL 唯一索引允许多个 NULL，没发码的门店不冲突）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'mch_store' AND column_name = 'login_code') = 0,
  'ALTER TABLE mch_store
     ADD COLUMN login_code    CHAR(8)     DEFAULT NULL COMMENT ''门店代码：yymm+4位序列号(1000-9999)，员工登录用；不变、不回收'',
     ADD COLUMN login_code_at DATETIME(3) DEFAULT NULL COMMENT ''门店代码发放时间'',
     ADD UNIQUE KEY uk_mch_store_login_code (login_code)',
  'SELECT ''mch_store.login_code already present'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 2. 设备绑门店：设备密钥（只存 SHA-256），解绑时清空
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'mch_device_binding' AND column_name = 'device_secret_hash') = 0,
  'ALTER TABLE mch_device_binding
     ADD COLUMN device_secret_hash CHAR(64)    DEFAULT NULL COMMENT ''设备密钥 SHA-256；门店代码登录时核对；解绑清空'',
     ADD COLUMN secret_issued_at   DATETIME(3) DEFAULT NULL COMMENT ''设备密钥签发时间'',
     ADD COLUMN secret_issued_by   VARCHAR(64) DEFAULT NULL COMMENT ''设备密钥签发人（MCH:员工号）''',
  'SELECT ''mch_device_binding.device_secret_hash already present'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. B 端登录日志：登录方式、门店、员工、设备，按门店查失败记录的索引
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'mch_login_log' AND column_name = 'login_method') = 0,
  'ALTER TABLE mch_login_log
     ADD COLUMN login_method   VARCHAR(24) DEFAULT NULL COMMENT ''登录方式：PHONE_PASSWORD/EMAIL_PASSWORD/STORE_EMPLOYEE/PHONE_OTP/EMAIL_OTP'',
     ADD COLUMN store_no       VARCHAR(32) DEFAULT NULL COMMENT ''门店代码登录时的门店'',
     ADD COLUMN mch_account_no VARCHAR(32) DEFAULT NULL COMMENT ''识别到的员工'',
     ADD COLUMN device_id      VARCHAR(64) DEFAULT NULL COMMENT ''设备号'',
     ADD KEY idx_mch_login_store (store_no, at)',
  'SELECT ''mch_login_log.login_method already present'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 发号游标：门店代码全局计数，从 0 起（第一张码 yymm1000）
INSERT IGNORE INTO sys_sequence (seq_name, next_value) VALUES ('store_login_code', 0);

-- 4a. 员工帐号：门店型（没有手机号和 Email，只能门店代码登录）与临时密码（19 号方案 §15.2）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND column_name = 'account_kind') = 0,
  'ALTER TABLE mch_account
     ADD COLUMN account_kind        VARCHAR(12) NOT NULL DEFAULT ''CONTACT'' COMMENT ''帐号类型：CONTACT 有手机或Email / STORE_ONLY 只能门店代码登录'',
     ADD COLUMN pwd_change_required TINYINT     NOT NULL DEFAULT 0 COMMENT ''1=下次登录必须先改密码（临时密码）'',
     ADD COLUMN temp_pwd_expires_at DATETIME(3) DEFAULT NULL COMMENT ''临时密码过期时间'',
     ADD COLUMN temp_pwd_issued_by  VARCHAR(32) DEFAULT NULL COMMENT ''临时密码由谁发的（mch_account_no）''',
  'SELECT ''mch_account.account_kind already present'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4b. C 端帐号来源：STAFF = 门店型员工由系统建立，C 端登录与建户都排除
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'usr_account' AND column_name = 'account_origin') = 0,
  'ALTER TABLE usr_account
     ADD COLUMN account_origin VARCHAR(12) NOT NULL DEFAULT ''USER'' COMMENT ''帐号来源：USER 本人注册 / STAFF 门店型员工由系统建立''',
  'SELECT ''usr_account.account_origin already present'' AS skipped');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. 跑后核对：六项都应为 1
SELECT
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_store' AND index_name = 'uk_mch_store_login_code') AS store_uk,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_device_binding' AND column_name = 'secret_issued_by') AS device_secret,
  (SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_login_log' AND index_name = 'idx_mch_login_store') AS login_store_idx,
  (SELECT COUNT(*) FROM sys_sequence WHERE seq_name = 'store_login_code') AS seq_row,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND column_name = 'temp_pwd_issued_by') AS account_kind,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'usr_account' AND column_name = 'account_origin') AS account_origin;
