-- 38：商家端独立登录 —— 表结构（TDD-商家端独立登录与员工帐号 W1；方案-B端账号员工门店权限表设计 第 4 版 §3、§4）。库为 n_base。
--     只加表、加可空列、加索引，并把 mch_trusted_device.account_no 改名为 login_no（现网 0 行、代码未引用）；不改已有数据。
--     旧包不读也不写这些列，所以先跑本脚本、后换包。数据迁移在 39（与换包同一窗口），冻结列删除在 40（新包稳定一版后）。
--     可重复执行：每段先查 information_schema，已做过就跳过。须用户批准后在 .61 执行（用 utf8mb4 客户端，注释才不乱码）。
--
-- 回退（只在新包回退、且 39 已回退后需要；列都可空，也可以不回退）：
--   DROP TABLE mch_login_credential; DROP TABLE mch_login;
--   ALTER TABLE mch_account DROP KEY uk_mch_account_entity_login, DROP KEY idx_mch_account_login, DROP COLUMN login_no;
--   ALTER TABLE mch_session DROP KEY idx_mch_session_login, DROP COLUMN login_no;
--   ALTER TABLE mch_login_log DROP KEY idx_mch_login_login, DROP COLUMN login_no;
--   ALTER TABLE auth_ticket DROP COLUMN login_no;
--   ALTER TABLE mch_entity DROP KEY idx_owner_login, DROP COLUMN owner_login_no;
--   ALTER TABLE mch_entity_apply DROP COLUMN applicant_login_no; ALTER TABLE mch_entity_creation_request DROP COLUMN applicant_login_no;
--   ALTER TABLE mch_pos_staff_pin DROP KEY uk_pos_staff_pin_actor;
--   ALTER TABLE mch_trusted_device DROP KEY idx_trusted_device_login, RENAME COLUMN login_no TO account_no;

SET SESSION lock_wait_timeout = 5;

-- 0. 跑前核对（只读）：db 应为 n_base；pin_dup、trusted_rows 应为 0
SELECT DATABASE() AS db,
  (SELECT COUNT(*) FROM (SELECT 1 FROM mch_pos_staff_pin GROUP BY tenant_no, entity_no, store_no, subject_kind, actor_no HAVING COUNT(*) > 1) d) AS pin_dup,
  (SELECT COUNT(*) FROM mch_trusted_device) AS trusted_rows,
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN ('mch_login','mch_login_credential')) AS new_tables_already;

-- 1. 两张新表

CREATE TABLE IF NOT EXISTS `mch_login` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `login_no` varchar(32) NOT NULL COMMENT '商家登录人号（MLG 前缀，含迁移来的老板）；会话、集团所有人、PIN 都引用它',
  `scope_entity_no` varchar(32) DEFAULT NULL COMMENT '空 = 全局登录人（老板，可拥有多个主体）；非空 = 只属于该主体的员工登录人',
  `display_name` varchar(64) DEFAULT NULL COMMENT '登录人名称，展示用',
  `status` varchar(10) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE 可登录 / DISABLED 停用（吊销全部会话）。全局登录人只有运营能停用；成员能否进入另看 mch_account.status，两者都 ACTIVE 才放行',
  `pwd_change_required` tinyint NOT NULL DEFAULT 0 COMMENT '1 = 在用预设密码或临时密码，下次登录必须先改',
  `temp_pwd_expires_at` datetime(3) DEFAULT NULL COMMENT '临时密码到期时间；预设密码为空',
  `pwd_set_by` varchar(32) DEFAULT NULL COMMENT '最近一次设密码的人（mch_account_no）；本人改为本人',
  `pwd_changed_at` datetime(3) DEFAULT NULL COMMENT '最近一次设密码时间',
  `last_login_at` datetime(3) DEFAULT NULL COMMENT '最近一次成功登录时间',
  `origin` varchar(16) NOT NULL COMMENT '来源：SIGNUP 老板注册 / STAFF 老板建员工 / MIGRATED 由会员帐号迁来 / TRANSFER 老板移转时新建',
  `migrated_from_user_no` varchar(32) DEFAULT NULL COMMENT '迁移来源的会员 user_no：只读映射，把历史记录（created_by、收款操作员、登录日志）反查到登录人，不参与登录',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 / 1 已删除。删除时同一事务物理删掉其凭证，号码立即释放',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mch_login_no` (`login_no`),
  KEY `idx_mch_login_scope` (`tenant_no`, `scope_entity_no`, `status`),
  KEY `idx_mch_login_migrated` (`migrated_from_user_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商家登录人：能登录商家端的人。老板为全局登录人，员工按主体各一个；与会员帐号 usr_account 无关';

CREATE TABLE IF NOT EXISTS `mch_login_credential` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `login_no` varchar(32) NOT NULL COMMENT '所属登录人（mch_login.login_no）',
  `scope_key` varchar(32) NOT NULL COMMENT '查重范围：全局登录人为 *，员工登录人为其主体号。用 * 不用 NULL，NULL 会让唯一键失效',
  `cred_type` varchar(16) NOT NULL COMMENT 'PHONE 手机（E.164）/ EMAIL 邮箱（小写）/ PASSWORD 密码哈希（bcrypt；旧 8 位 hex 仍可验，登录后就地升级）',
  `cred_value` varchar(191) NOT NULL COMMENT '凭证值；PASSWORD 存哈希，不存原文',
  `lookup_value` varchar(191) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `cred_type` IN ('PHONE','EMAIL') THEN `cred_value` END) STORED COMMENT '查重与按号找人用；密码行为 NULL，不参与唯一。应用不写此列',
  `verified_at` datetime(3) DEFAULT NULL COMMENT '手机 / Email 验证通过的时间；老板代填未验证为空，未验证的号码不用于验证码登录列身份',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cred_login_type` (`login_no`, `cred_type`),
  UNIQUE KEY `uk_cred_lookup` (`tenant_no`, `scope_key`, `cred_type`, `lookup_value`),
  KEY `idx_cred_value` (`tenant_no`, `cred_type`, `lookup_value`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='商家登录凭证：每个登录人手机、Email、密码各至多一行；手机 / Email 在 scope_key 内唯一。不做逻辑删除（删即物理删，变更记统一审计）';

-- 2. 加列（已加过就跳过）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND column_name = 'login_no') = 0,
  'ALTER TABLE mch_account ADD COLUMN login_no varchar(32) DEFAULT NULL COMMENT ''商家登录人（mch_login.login_no）：老板指全局登录人，员工指本主体登录人；回填后改 NOT NULL'' AFTER entity_no', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_session' AND column_name = 'login_no') = 0,
  'ALTER TABLE mch_session ADD COLUMN login_no varchar(32) DEFAULT NULL COMMENT ''会话所属的商家登录人（mch_login.login_no）'' AFTER user_no', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_login_log' AND column_name = 'login_no') = 0,
  'ALTER TABLE mch_login_log ADD COLUMN login_no varchar(32) DEFAULT NULL COMMENT ''商家登录人，登录失败未识别时可空'' AFTER user_no', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'auth_ticket' AND column_name = 'login_no') = 0,
  'ALTER TABLE auth_ticket ADD COLUMN login_no varchar(32) DEFAULT NULL COMMENT ''商家登录用途的登录人；验证码登录一张票可对应多个登录人，故可空'' AFTER user_no', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_entity' AND column_name = 'owner_login_no') = 0,
  'ALTER TABLE mch_entity ADD COLUMN owner_login_no varchar(32) DEFAULT NULL COMMENT ''主体所有人的商家登录人号（mch_login.login_no）'' AFTER owner_user_no', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_entity_apply' AND column_name = 'applicant_login_no') = 0,
  'ALTER TABLE mch_entity_apply ADD COLUMN applicant_login_no varchar(32) DEFAULT NULL COMMENT ''申请人的商家登录人号''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_entity_creation_request' AND column_name = 'applicant_login_no') = 0,
  'ALTER TABLE mch_entity_creation_request ADD COLUMN applicant_login_no varchar(32) DEFAULT NULL COMMENT ''申请人的商家登录人号''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 3. mch_trusted_device.account_no 改名 login_no（现网 0 行、代码未引用）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_trusted_device' AND column_name = 'account_no') = 1,
  'ALTER TABLE mch_trusted_device CHANGE COLUMN account_no login_no varchar(32) DEFAULT NULL COMMENT ''商家登录人（mch_login.login_no）''', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 4. 索引（已建过就跳过）
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND index_name = 'uk_mch_account_entity_login') = 0,
  'ALTER TABLE mch_account ADD UNIQUE KEY uk_mch_account_entity_login (entity_no, login_no)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_account' AND index_name = 'idx_mch_account_login') = 0,
  'ALTER TABLE mch_account ADD KEY idx_mch_account_login (login_no)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_session' AND index_name = 'idx_mch_session_login') = 0,
  'ALTER TABLE mch_session ADD KEY idx_mch_session_login (login_no, revoked_at)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_login_log' AND index_name = 'idx_mch_login_login') = 0,
  'ALTER TABLE mch_login_log ADD KEY idx_mch_login_login (login_no, at)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_entity' AND index_name = 'idx_owner_login') = 0,
  'ALTER TABLE mch_entity ADD KEY idx_owner_login (owner_login_no)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_pos_staff_pin' AND index_name = 'uk_pos_staff_pin_actor') = 0,
  'ALTER TABLE mch_pos_staff_pin ADD UNIQUE KEY uk_pos_staff_pin_actor (tenant_no, entity_no, store_no, subject_kind, actor_no)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;
SET @ddl = IF((SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'mch_trusted_device' AND index_name = 'idx_trusted_device_login') = 0,
  'ALTER TABLE mch_trusted_device ADD KEY idx_trusted_device_login (login_no)', 'DO 0');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- 5. 复核：new_tables 应为 2，new_columns 应为 7，new_keys 应为 7，trusted_login 应为 1
SELECT
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN ('mch_login','mch_login_credential')) AS new_tables,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND (table_name, column_name) IN
     (('mch_account','login_no'),('mch_session','login_no'),('mch_login_log','login_no'),('auth_ticket','login_no'),
      ('mch_entity','owner_login_no'),('mch_entity_apply','applicant_login_no'),('mch_entity_creation_request','applicant_login_no'))) AS new_columns,
  (SELECT COUNT(DISTINCT table_name, index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND index_name IN
     ('uk_mch_account_entity_login','idx_mch_account_login','idx_mch_session_login','idx_mch_login_login','idx_owner_login','uk_pos_staff_pin_actor','idx_trusted_device_login')) AS new_keys,
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'mch_trusted_device' AND column_name = 'login_no') AS trusted_login;
