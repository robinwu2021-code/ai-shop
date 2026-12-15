-- 商家端独立登录（TDD-商家端独立登录与员工帐号 §2 W1；方案-B端账号员工门店权限表设计 第 4 版 §3）。
-- 由 scripts/gen-retail-ddl.py 接在 mch_login_log 之后写进 01-n_platform.sql；生产 n_base 对应 deploy/ume/v2-166-release/38。

CREATE TABLE `mch_login` (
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
  `market` varchar(8) DEFAULT NULL COMMENT '帐号地区（老板）：开首店时决定经营市场；注册时定下，迁移取原会员帐号地区；员工为空',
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

CREATE TABLE `mch_login_credential` (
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
