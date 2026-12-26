-- 设计草案之外、代码需要的补充。同时是给 n_platform 的修改建议。
-- 2026-11-28 22:27Z 已在 .61 n_platform 执行（deploy/ume/v2-166-release 07）；11-29 按 .61 实际结构对齐：
-- 原就是唯一键的 6 个沿用 .61 的索引名，.61 上另有的几处（末尾「按 .61 对齐」一节）也收进来。V1 + V2 = .61 的平台表。
-- 依据：TDD-登录与账号对齐平台基础库 §2.4、TDD-平台基础库换表 §2。

-- 会话与票据：按令牌摘要查会话要求至多一行、并按它加行锁串行；票据核销要求恰好更新一行。
-- 同一份建表语句里 ops_session 是好的，这几张更像是生成时出的错。
ALTER TABLE `usr_session` DROP INDEX `uk_usr_session_token`;
ALTER TABLE `usr_session` ADD UNIQUE KEY `uk_usr_session_token_hash` (`token_hash`);
ALTER TABLE `mch_session` DROP INDEX `uk_mch_session_token`;
ALTER TABLE `mch_session` ADD UNIQUE KEY `uk_mch_session_token_hash` (`token_hash`);
ALTER TABLE `auth_ticket` DROP INDEX `uk_login_ticket_hash`;
ALTER TABLE `auth_ticket` ADD UNIQUE KEY `uk_auth_ticket_ticket_hash` (`ticket_hash`);
ALTER TABLE `usr_guest_session` ADD UNIQUE KEY `uk_usr_guest_session_token_hash` (`token_hash`);
ALTER TABLE `usr_guest_session` ADD UNIQUE KEY `uk_usr_guest_session_session_no` (`session_no`);

-- 主体：名为 uk_ 的两个其实是普通索引。主体号是全库的业务主键（所有权校验要求按它恰好一行），
-- 店铺码是对外展示与扫码的唯一码；建档的幂等也靠撞唯一键。TDD-平台基础库换表「共性问题 · 唯一键」。
ALTER TABLE `mch_entity` DROP INDEX `uk_entity_no`;
ALTER TABLE `mch_entity` ADD UNIQUE KEY `uk_entity_no` (`entity_no`);
ALTER TABLE `mch_entity` DROP INDEX `uk_store_code`;
ALTER TABLE `mch_entity` ADD UNIQUE KEY `uk_store_code` (`store_code`);

-- 租户号：代码插入时不给，靠库上的默认值 MAIN（旧表都有）。新表没有默认值，插入会失败或写成空。
ALTER TABLE `mch_group` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_entity` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_qualification` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_category_license` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_device` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_fulfillment` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_brand` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_chain_store` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel_store` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_personnel_position` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_account` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_pos_staff_pin` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `auth_ticket` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_role` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_role_point` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_grant` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `mch_store_end_grant` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `agr_agreement_version` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `agr_agreement_consent` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_person` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_account` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_identity` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `usr_guest_session` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `ops_staff` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';

-- 角色：预置角色只由种子写入，代码建的都是商家自定义角色。旧表 builtin 默认 0，新表没有默认值，不写就插入失败。
ALTER TABLE `mch_role` ALTER COLUMN `builtin` SET DEFAULT 0;

-- 主体：建档时代码只写自己关心的列，其余靠旧表的默认值（资金模式聚合、履约能力自提、市场等）。
-- 新表这些列都没有默认值，不补的话新建的主体读出来是空，下游按空判成别的分支。取值与旧表一致。
ALTER TABLE `mch_entity` ALTER COLUMN `verified` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `breach_count` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_entity` ALTER COLUMN `service_scope` SET DEFAULT 'COMMUNITY';
ALTER TABLE `mch_entity` ALTER COLUMN `points_enabled` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `points_forced` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `fulfillment_reach` SET DEFAULT 'PICKUP';
ALTER TABLE `mch_entity` ALTER COLUMN `funds_mode` SET DEFAULT 'AGGREGATED';
ALTER TABLE `mch_entity` ALTER COLUMN `is_agri_producer` SET DEFAULT 0;
ALTER TABLE `mch_entity` ALTER COLUMN `biz_qualification` SET DEFAULT 'UNREGISTERED';
ALTER TABLE `mch_entity` ALTER COLUMN `market` SET DEFAULT 'CN';
ALTER TABLE `mch_entity` ALTER COLUMN `self_operated` SET DEFAULT 0;

-- 门店：同主体那两处——名为 uk_ 的三个是普通索引（门店号是全库业务主键，店铺码、短链各自唯一）；
-- 建店时代码只写自己关心的列，其余靠旧表默认值（配送半径 3000 米、经营模式自营、评分从 0 起等），新表都没有。取值与旧表一致。
ALTER TABLE `mch_store` DROP INDEX `uk_store_no`;
ALTER TABLE `mch_store` ADD UNIQUE KEY `uk_store_no` (`store_no`);
ALTER TABLE `mch_store` DROP INDEX `uk_mch_store_code`;
ALTER TABLE `mch_store` ADD UNIQUE KEY `uk_mch_store_code` (`store_code`);
ALTER TABLE `mch_store` DROP INDEX `uk_mch_store_slug`;
ALTER TABLE `mch_store` ADD UNIQUE KEY `uk_mch_store_slug` (`slug`);
ALTER TABLE `mch_store` ALTER COLUMN `is_default` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_store` ALTER COLUMN `delivery_radius_m` SET DEFAULT 3000;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_min_order_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_fee_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `delivery_free_threshold_minor` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `business_mode` SET DEFAULT 'SELF_OPERATED';
ALTER TABLE `mch_store` ALTER COLUMN `plan_suspended` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `rating` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `rating_count` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_goods` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_service` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `score_speed` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `address_verified` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `offline_pay_enabled` SET DEFAULT 0;
ALTER TABLE `mch_store` ALTER COLUMN `cod_enabled` SET DEFAULT 0;

-- 人员：业务键（主体内人员号）是普通索引；账号关联并进人员后（第 2 步 D），一个账号只关联一个人员，原表有唯一键，补上。
-- 未关联时 mch_account_no 为 NULL，唯一键不拦多个 NULL。TDD-平台基础库换表「共性问题 · 唯一键」。
ALTER TABLE `mch_personnel` DROP INDEX `uk_mch_personnel_1`;
ALTER TABLE `mch_personnel` ADD UNIQUE KEY `uk_mch_personnel_personnel_no` (`tenant_no`, `entity_no`, `personnel_no`);
ALTER TABLE `mch_personnel` ADD UNIQUE KEY `uk_mch_personnel_account` (`tenant_no`, `entity_no`, `mch_account_no`);

-- 门店服务范围（第 2 步 E，TDD-平台基础库换表「E 服务范围：channel 的定义与方案」，11-28 用户定）：
-- channel 用空串表示「对本店所有履约方式生效」（基础覆盖面），收窄行填具体方式、自提点行填 NEIGHBOR_PICKUP；
-- 空串而不是 NULL，唯一键才拦得住重复（与授权表 mch_grant 的空串哨兵同一做法）。
-- area_no 全库唯一（审核单靠它指回本行）；一店一方式同一对象只一行（「不限」每店一行）。名为 uk_ 的两个原是普通索引。
-- 默认值与旧表一致：来源商家自选、生效、纳入。
ALTER TABLE `mch_store_service_area` MODIFY COLUMN `channel` varchar(24) NOT NULL DEFAULT '' COMMENT '只对哪种履约方式生效：空串 = 对本店所有方式生效（基础覆盖面，排除与不限只写在这一层）；填了方式 = 该方式在「部分」口径下的收窄子集；NEIGHBOR_PICKUP 配 PICKUP_POINT = 邻里自提点';
ALTER TABLE `mch_store_service_area` DROP INDEX `uk_service_area_no`;
ALTER TABLE `mch_store_service_area` ADD UNIQUE KEY `uk_store_service_area_no` (`area_no`);
ALTER TABLE `mch_store_service_area` DROP INDEX `uk_service_area_store`;
ALTER TABLE `mch_store_service_area` ADD UNIQUE KEY `uk_store_service_area_item` (`tenant_no`, `store_no`, `channel`, `level`, `ref_code`);
ALTER TABLE `mch_store_service_area` ALTER COLUMN `source` SET DEFAULT 'SELF';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `mch_store_service_area` ALTER COLUMN `mode` SET DEFAULT 'INCLUDE';

-- 多边形范围的网格派生表（Q5：补表）。由多边形范围行（含收窄拷贝）重建，可达命中先查网格、边界格再精确判。
-- channel 跟着所属范围行冗余，命中时按它分到基础面或某方式的收窄子集。
CREATE TABLE `mch_service_area_cell` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `area_no` varchar(32) NOT NULL COMMENT '所属范围项号（mch_store_service_area.area_no）',
  `entity_no` varchar(32) NOT NULL COMMENT '主体号，冗余',
  `store_no` varchar(32) NOT NULL COMMENT '门店号，冗余',
  `channel` varchar(24) NOT NULL DEFAULT '' COMMENT '所属范围行的 channel，冗余（空串 = 基础覆盖面）',
  `mode` varchar(16) NOT NULL COMMENT '所属范围行的覆盖方向 INCLUDE / EXCLUDE，冗余',
  `cell_id` varchar(32) NOT NULL COMMENT 'S2 网格号',
  `s2_level` tinyint NOT NULL COMMENT 'S2 层级',
  `boundary` tinyint NOT NULL DEFAULT 0 COMMENT '1 = 边界格，命中后还要按多边形精确判',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(32) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(32) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sac_area_cell` (`area_no`, `cell_id`),
  KEY `idx_sac_cell` (`cell_id`)
) COMMENT='门店服务范围的多边形网格：由多边形范围行派生，可达判定按网格命中';

-- 授权（第 2 步 G，TDD-平台基础库换表 Q7 与「G 授权合并：落地方案与待定项」，11-28 用户定）：
-- 门店角色与管理授权并成一张。Q7.6 去重：同一集团、被授权人、范围、类型、角色码或权限码只一条，
-- ROLE 行权限码、PERMISSION 行角色码写空串哨兵；授权号唯一。名为 uk_ 的两个原是普通索引。
-- G1：操作人编号带前缀（MCH: / USER: + 32 位号），actor_no、owner_actor_no 与这些表的审计列放宽到 64。
ALTER TABLE `mch_grant` MODIFY COLUMN `actor_no` varchar(64) NOT NULL COMMENT '被授权人：B 端账号号或 C 端用户号，带前缀（MCH: / USER:）';
ALTER TABLE `mch_grant` MODIFY COLUMN `role_code` varchar(32) NOT NULL DEFAULT '' COMMENT '授予的角色码（grant_kind=ROLE 时有值，PERMISSION 行为空串）';
ALTER TABLE `mch_grant` MODIFY COLUMN `permission_code` varchar(64) NOT NULL DEFAULT '' COMMENT '授予的权限码（grant_kind=PERMISSION 时有值，ROLE 行为空串）';
ALTER TABLE `mch_grant` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_grant` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_grant` ALTER COLUMN `delegatable` SET DEFAULT 0;
ALTER TABLE `mch_grant` DROP INDEX `uk_1`;
ALTER TABLE `mch_grant` ADD UNIQUE KEY `uk_1` (`tenant_no`, `grant_no`);
ALTER TABLE `mch_grant` DROP INDEX `uk_2`;
ALTER TABLE `mch_grant` ADD UNIQUE KEY `uk_mch_grant_item` (`tenant_no`, `management_no`, `actor_no`, `resource_type`, `resource_no`, `grant_kind`, `role_code`, `permission_code`);
ALTER TABLE `mch_group` MODIFY COLUMN `owner_actor_no` varchar(64) NOT NULL COMMENT '集团的有效所有人（老板）：带前缀的操作人编号（MCH: / USER:）';
ALTER TABLE `mch_group` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_group` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_group` ALTER COLUMN `auth_revision` SET DEFAULT 0;
ALTER TABLE `mch_brand` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_brand` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_chain_store` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_chain_store` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';

-- 储值开通后的门店入退连锁（G4：保留这张表，只装与支付侧的两阶段流程：准备 → 支付已准备 → 完成 / 驳回）。
-- 「一店同时只一单在途」原靠生成列加唯一键；新库各表不用生成列，in_flight_store_no 由代码在在途时写门店号、结束时清空。
CREATE TABLE `mch_brand_financial_change` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `change_no` varchar(32) NOT NULL COMMENT '变更单号',
  `management_no` varchar(32) NOT NULL COMMENT '商户集团号',
  `store_no` varchar(32) NOT NULL COMMENT '门店号',
  `from_brand_no` varchar(32) DEFAULT NULL COMMENT '原品牌号（入连锁时为空）',
  `to_brand_no` varchar(32) DEFAULT NULL COMMENT '新品牌号（退连锁时为空）',
  `original_actor_no` varchar(64) NOT NULL COMMENT '发起人（带前缀的操作人编号）',
  `command_key` varchar(64) NOT NULL COMMENT '发起命令的幂等键',
  `command_hash` char(64) NOT NULL COMMENT '发起命令内容摘要',
  `source_snapshot` json NOT NULL COMMENT '发起时冻结的成员事实',
  `pay_prepare_snapshot` json DEFAULT NULL COMMENT '支付侧准备回执',
  `status` varchar(16) NOT NULL COMMENT '状态：PREPARING 准备中 / PAY_PREPARED 支付已准备 / COMPLETED 完成 / REJECTED 驳回',
  `in_flight_store_no` varchar(32) DEFAULT NULL COMMENT '在途（准备中、支付已准备）时为门店号，结束时清空；唯一键保证一店同时只一单在途',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_brand_financial_change` (`tenant_no`, `change_no`),
  UNIQUE KEY `uk_brand_financial_change_command` (`tenant_no`, `original_actor_no`, `command_key`),
  UNIQUE KEY `uk_brand_financial_change_store` (`tenant_no`, `in_flight_store_no`)
) COMMENT='储值开通后的门店入退连锁：与支付侧两阶段变更成员的中间状态与回执';

-- 品牌：储值状态由代码推进（NONE → PREPARING → ACTIVE），建品牌时不写，靠旧表默认值 NONE；新表没有。
ALTER TABLE `mch_brand` ALTER COLUMN `stored_value_status` SET DEFAULT 'NONE';

-- 入连锁按权益准入（2026-11-28 用户定：不走审批）：绑定记下准入依据。ENTITLEMENT = 门店持有连锁权益 / LEGACY = 旧模型门店照旧放行。
ALTER TABLE `mch_chain_store` ADD COLUMN `admission_basis` varchar(16) NOT NULL DEFAULT 'LEGACY' COMMENT '入连锁的准入依据：ENTITLEMENT 持有连锁权益 / LEGACY 旧模型门店' AFTER `change_no`;

-- 运营账号（原 sys_ops_staff，只改表名）：补回旧表的默认值。建号、测试种子都不写这几列，靠默认值。
ALTER TABLE `ops_staff` ALTER COLUMN `tenant_no` SET DEFAULT 'MAIN';
ALTER TABLE `ops_staff` ALTER COLUMN `status` SET DEFAULT 'ACTIVE';
ALTER TABLE `ops_staff` ALTER COLUMN `must_change_password` SET DEFAULT 0;
ALTER TABLE `ops_staff` ALTER COLUMN `second_factor_exempt` SET DEFAULT 0;

-- 经营主体（Q8，2026-11-28 用户定：保持独立概念，补表）：账号名下、不等于证照主体的经营单位，可选挂一个已认证的证照主体。
-- 幂等创建改走统一防重（与 Q10 同口径），旧表的 create_key / create_hash 不带过来。
CREATE TABLE `mch_operating_entity` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `operating_entity_no` varchar(32) NOT NULL COMMENT '经营主体号',
  `owner_user_no` varchar(32) NOT NULL COMMENT '所属 C 端账号的用户号',
  `name` varchar(100) NOT NULL COMMENT '经营主体名称',
  `market` varchar(8) NOT NULL COMMENT '市场：CN / TW / AE，须与账号市场一致',
  `legal_subject_no` varchar(32) DEFAULT NULL COMMENT '挂的证照主体号（mch_entity.entity_no），空表示还没挂',
  `status` varchar(16) NOT NULL COMMENT '状态：ENABLED 启用 / DISABLED 停用',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_operating_entity_no` (`tenant_no`, `operating_entity_no`),
  KEY `ix_operating_entity_owner` (`tenant_no`, `owner_user_no`)
) COMMENT='经营主体：账号名下的经营单位，可选挂证照主体';

-- 主体资料投影的待查（2026-11-28 用户定：放主体上，不另建队列表）。回执已在 pay_onboarding_state / pay_approved_* /
-- pay_registration_no 四列；pay_onboarding_state=PENDING 的主体即待查队列，定时器按 pay_next_check_at 轮询。
-- 观察到的提交（请求号 + 操作人）用来认出过时的批准：旧的批准不能消费新一次提交。
ALTER TABLE `mch_entity` ADD COLUMN `pay_observed_request_no` varchar(64) DEFAULT NULL COMMENT '资料投影：最近观察到的提交请求号（只读副本的待查依据）' AFTER `pay_registration_no`;
ALTER TABLE `mch_entity` ADD COLUMN `pay_observed_actor` varchar(64) DEFAULT NULL COMMENT '资料投影：最近观察到的提交操作人' AFTER `pay_observed_request_no`;
ALTER TABLE `mch_entity` ADD COLUMN `pay_next_check_at` bigint NOT NULL DEFAULT 0 COMMENT '资料投影：上次向支付侧核对的时刻（epoch 毫秒），轮询按它排先后' AFTER `pay_observed_actor`;

-- 按 .61 对齐（2026-11-29 只读核对 .61 n_platform 后补；这几处 .61 上已经是这样，在 .61 上执行是空操作）：
-- 角色权限点一角色一码一行（权限码放宽到 64）；总部下发挂连锁（连锁交接 §3.2 D2，表为空、代码暂未读写）；
-- 门店与门店端权益的时间列带毫秒。
ALTER TABLE `mch_role_point` MODIFY COLUMN `perm_code` varchar(64) DEFAULT NULL COMMENT '权限码，取自基础能力库功能点目录；OWNER 的通配 * 只属于预置角色';
ALTER TABLE `mch_role_point` ADD UNIQUE KEY `uk_mch_role_point` (`tenant_no`, `entity_no`, `role_code`, `perm_code`);
ALTER TABLE `mch_hq_release` ADD COLUMN `brand_no` varchar(32) NOT NULL COMMENT '下发所属连锁（品牌号）' AFTER `entity_no`;
ALTER TABLE `mch_hq_release` ADD KEY `ix_hq_release_brand` (`brand_no`, `status`);
ALTER TABLE `mch_store` MODIFY COLUMN `updated_at` timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';
ALTER TABLE `mch_store_end_grant` MODIFY COLUMN `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';
ALTER TABLE `mch_store_end_grant` MODIFY COLUMN `updated_at` timestamp(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新';

-- n_base 四域（TDD-B端角色授权单一真源，与 deploy/ume/n-base-four-domains/02-migrate.sql 同步）：
-- 角色码唯一带租户；授权表 ROLE / PERMISSION 两种行互斥的 CHECK 生成器不建，放在 schema-test-extra.sql
ALTER TABLE `mch_role` DROP INDEX `uk_mch_role`;
ALTER TABLE `mch_role` ADD UNIQUE KEY `uk_mch_role` (`tenant_no`, `entity_no`, `role_code`);

-- 设备当前门店（TDD-n_base四域落地 WP5，09-API设计 §4）：pocket 切店由服务端改绑，发布包 deploy/ume/n-base-four-domains/06-device-binding.sql
CREATE TABLE `mch_device_binding` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `device_id` varchar(64) NOT NULL COMMENT '设备号（请求头 X-Device-Id，App 安装时生成）',
  `actor_no` varchar(64) NOT NULL COMMENT '最近一次改绑的登录人（USR:用户号 / MCH:账号号）',
  `entity_no` varchar(32) DEFAULT NULL COMMENT '当前门店所属主体；解绑后为空',
  `store_no` varchar(32) DEFAULT NULL COMMENT '当前门店；解绑后为空',
  `status` varchar(16) NOT NULL COMMENT '状态：BOUND 已绑定 / UNBOUND 已解绑',
  `request_key` varchar(128) DEFAULT NULL COMMENT '最近一次改绑的幂等键（请求头 Idempotency-Key）；同键换门店拒绝',
  `bound_at` datetime(3) DEFAULT NULL COMMENT '最近一次绑定时间',
  `device_secret_hash` char(64) DEFAULT NULL COMMENT '设备密钥 SHA-256；门店代码登录时核对；解绑清空',
  `secret_issued_at` datetime(3) DEFAULT NULL COMMENT '设备密钥签发时间',
  `secret_issued_by` varchar(64) DEFAULT NULL COMMENT '设备密钥签发人（MCH:员工号）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_device_binding_device` (`tenant_no`, `device_id`),
  KEY `ix_device_binding_store` (`tenant_no`, `store_no`)
) COMMENT='设备当前门店：一台设备一行，记它现在绑在哪家店、谁绑的';

-- 门店状态三维（TDD-门店状态三维拆分；与 deploy/ume/n-base-four-domains/02-migrate.sql「mch_store」同构。
-- 测试副本用 CASE 而不是 IF、不写 STORED：H2 不认这两处写法；生成列取值与发布包一致。CHECK 约束生成器不带进测试库）
ALTER TABLE `mch_store` MODIFY COLUMN `status` varchar(16) DEFAULT 'ACTIVE' COMMENT '生命周期：PENDING_OPEN 待开业 / ACTIVE 在用 / DISABLED 商家停用 / CLOSED 已关店';
ALTER TABLE `mch_store` ADD COLUMN `business_state` varchar(8) NOT NULL DEFAULT 'OPEN' COMMENT '营业：OPEN 营业 / PAUSED 停业' AFTER `status`;
ALTER TABLE `mch_store` ADD COLUMN `pause_reason` varchar(16) DEFAULT NULL COMMENT '停业原因：OPS 运营 / ENTITY_FROZEN 主体冻结' AFTER `business_state`;
ALTER TABLE `mch_store` ADD COLUMN `paused_at` datetime(3) DEFAULT NULL COMMENT '停业时间' AFTER `pause_reason`;
ALTER TABLE `mch_store` ADD COLUMN `offline_violation_no` varchar(32) DEFAULT NULL COMMENT '强制下线所挂的违规记录号；空 = 未下线' AFTER `paused_at`;
ALTER TABLE `mch_store` ADD COLUMN `accepting_orders` tinyint GENERATED ALWAYS AS (CASE WHEN `status` = 'ACTIVE' AND `business_state` = 'OPEN' AND `offline_violation_no` IS NULL AND COALESCE(`plan_suspended`, 0) = 0 AND COALESCE(`deleted`, 0) = 0 THEN 1 ELSE 0 END) COMMENT '能否接新单（生成列）' AFTER `offline_violation_no`;
ALTER TABLE `mch_store` ADD COLUMN `default_entity_no` varchar(32) GENERATED ALWAYS AS (CASE WHEN `is_default` = 1 AND COALESCE(`deleted`, 0) = 0 AND `status` <> 'CLOSED' THEN `entity_no` ELSE NULL END) COMMENT '生成列：每主体至多一个默认店' AFTER `accepting_orders`;
ALTER TABLE `mch_store` ADD KEY `idx_store_accepting` (`entity_no`, `accepting_orders`);
ALTER TABLE `mch_store` ADD UNIQUE KEY `uk_store_default_entity` (`default_entity_no`);

-- n_base 四域 WP2 连锁核心（TDD-n_base四域落地；可执行版 deploy/ume/n-base-four-domains/02-migrate.sql）：
-- 连锁与品牌拆成两个实体；绑定表在 V1 已改名 mch_chain_store（加 chain_no，brand_no 废弃可空）；下发改挂连锁；结算指定挂 CHAIN。
ALTER TABLE `mch_hq_release` MODIFY COLUMN `brand_no` varchar(32) DEFAULT NULL COMMENT '已废弃：改用 chain_no，04-contract 删除';
ALTER TABLE `mch_hq_release` ADD COLUMN `chain_no` varchar(32) NOT NULL COMMENT '下发所属连锁' AFTER `brand_no`;
ALTER TABLE `mch_hq_release` ADD COLUMN `group_nos` json DEFAULT NULL COMMENT '按分组下发时的分组号' AFTER `store_count`;
ALTER TABLE `mch_hq_release` ADD KEY `ix_hq_release_chain` (`chain_no`, `status`);

CREATE TABLE `mch_chain` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '服务端可信租户号',
  `chain_no` varchar(32) NOT NULL COMMENT '连锁号',
  `management_no` varchar(32) NOT NULL COMMENT '所属商户集团号（mch_group）',
  `brand_no` varchar(32) NOT NULL COMMENT '连锁使用的品牌（mch_brand），须同集团；一个品牌可被多个连锁使用',
  `entity_no` varchar(32) NOT NULL COMMENT '连锁主体：总部兼以连锁名义收款结算的经营主体，须同集团、ACTIVE、进件就绪；更换只经结算指定',
  `name` varchar(100) NOT NULL COMMENT '连锁名',
  `name_key` varchar(100) NOT NULL COMMENT '连锁名规范化值，用于同集团内唯一',
  `status` varchar(10) NOT NULL DEFAULT 'ACTIVE' COMMENT '连锁状态：ACTIVE 启用 / INACTIVE 停用（停用后门店不再视为属于该连锁）',
  `stored_value_status` varchar(10) NOT NULL DEFAULT 'NONE' COMMENT '连锁储值开通状态：NONE 未开通 / ACTIVE 已开通 / SUSPENDED 暂停（自 mch_brand 迁来）',
  `scope_revision` bigint NOT NULL DEFAULT 0 COMMENT '成员门店范围版本，成员变化时递增（自 mch_brand 迁来）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chain_no` (`tenant_no`, `chain_no`),
  UNIQUE KEY `uk_chain_name` (`tenant_no`, `management_no`, `name_key`),
  KEY `ix_chain_brand` (`tenant_no`, `brand_no`),
  KEY `ix_chain_entity` (`tenant_no`, `entity_no`, `status`),
  KEY `ix_chain_group` (`tenant_no`, `management_no`, `status`, `id`)
) COMMENT='连锁：用一个品牌、挂一个经营主体收款结算、统一经营的一组门店';

-- 结算指定（.61 已有、设计 01-n_platform.sql 有、测试副本 V1 没收）：subject_type 改为 CHAIN / ISSUER。
-- 生成列 active_subject + 唯一键（每个连锁至多一条生效）只在真库上建，测试投影不建，代码在连锁行锁内保证。
CREATE TABLE `mch_settlement_designation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '服务端可信租户号',
  `designation_no` varchar(32) NOT NULL COMMENT '结算指定编号',
  `subject_type` varchar(16) NOT NULL COMMENT '指定对象：CHAIN 连锁（连锁主体）/ ISSUER 发行方',
  `subject_no` varchar(64) NOT NULL COMMENT '连锁号或发行方号',
  `entity_no` varchar(32) NOT NULL COMMENT '结算主体',
  `version_index` int NOT NULL COMMENT '同一对象的版本序号，从 1 递增',
  `status` varchar(10) NOT NULL COMMENT '状态：DRAFT 草稿 / ACTIVE 生效 / SUPERSEDED 已被取代',
  `acceptance` json DEFAULT NULL COMMENT '被指定主体的确认依据（确认人、时间、授权来源）',
  `override_reason` varchar(255) DEFAULT NULL COMMENT '发行方与连锁默认不同时的原因',
  `effective_at` datetime(3) DEFAULT NULL COMMENT '生效时间（UTC）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_designation_no` (`tenant_no`, `designation_no`),
  UNIQUE KEY `uk_designation_version` (`tenant_no`, `subject_type`, `subject_no`, `version_index`),
  KEY `ix_designation_entity` (`tenant_no`, `entity_no`, `status`)
) COMMENT='结算指定：连锁或发行方统一结算到哪个主体，带版本与主体确认';

-- n_base 四域 WP5 总部下发（09-API设计 §5.2 / §5.3；可执行版 deploy/ume/n-base-four-domains/08-hq-dispatch.sql）：
-- 下发内容、范围、是否允许门店保留本地价；门店套用时保留的条目与总部催办时间。
ALTER TABLE `mch_hq_release` MODIFY COLUMN `release_type` varchar(24) DEFAULT NULL COMMENT '下发的是什么：PRICE 调价 / PRODUCT 新品 / PROMOTION 活动 / MEMBER_RULE 会员规则';
ALTER TABLE `mch_hq_release` ADD COLUMN `payload` json DEFAULT NULL COMMENT '下发内容（按 release_type 解释，如调价的 items[{skuNo, price}]）' AFTER `content_ref`;
ALTER TABLE `mch_hq_release` ADD COLUMN `dispatch_scope` varchar(8) DEFAULT NULL COMMENT '下发范围：ALL 全部门店 / GROUPS 按分组 / STORES 指定门店' AFTER `payload`;
ALTER TABLE `mch_hq_release` ADD COLUMN `keep_local_price` tinyint NOT NULL DEFAULT 0 COMMENT '是否允许门店保留本地价：1 = 套用时可选保留项' AFTER `dispatch_scope`;
ALTER TABLE `mch_hq_release_store` ADD COLUMN `kept` json DEFAULT NULL COMMENT '门店套用时保留本地的条目（如 SKU 号）' AFTER `fail_reason`;
ALTER TABLE `mch_hq_release_store` ADD COLUMN `nudged_at` datetime DEFAULT NULL COMMENT '总部最近一次催办时间' AFTER `read_at`;
-- 操作人存带前缀的编号（MCH:… / USER:…），放宽到 64；唯一键与 02-migrate.sql 收缩段一致
ALTER TABLE `mch_hq_release` MODIFY COLUMN `released_by` varchar(64) DEFAULT NULL COMMENT '下发人（带前缀的操作人编号）';
ALTER TABLE `mch_hq_release` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_hq_release` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_hq_release_store` MODIFY COLUMN `applied_by` varchar(64) DEFAULT NULL COMMENT '谁套用的（带前缀的操作人编号）；自动套用时为空';
ALTER TABLE `mch_hq_release_store` MODIFY COLUMN `created_by` varchar(64) DEFAULT NULL COMMENT '创建人（带前缀的操作人编号）';
ALTER TABLE `mch_hq_release_store` MODIFY COLUMN `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人（带前缀的操作人编号）';
ALTER TABLE `mch_hq_release` ADD UNIQUE KEY `uk_hq_release_no` (`release_no`);
ALTER TABLE `mch_hq_release_store` ADD UNIQUE KEY `uk_hq_release_store` (`release_no`, `store_no`);

-- n_base 四域 WP6（TDD-n_base四域落地 AC9 / AC10；05 §4.3–4.5；可执行版 deploy/ume/n-base-four-domains/02-migrate.sql）：
-- 加盟合约、门店分组。列与真库一致；生成列在 H2 写 CASE、不写 STORED（MySQL 默认 VIRTUAL，同样能建唯一键）。
CREATE TABLE `mch_chain_franchise` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `franchise_no` varchar(32) NOT NULL COMMENT '加盟合约号',
  `chain_no` varchar(32) NOT NULL COMMENT '连锁号',
  `store_no` varchar(32) NOT NULL COMMENT '加盟门店号',
  `franchisee_entity_no` varchar(32) NOT NULL COMMENT '加盟主体（= 门店主体，属另一集团）',
  `franchisee_management_no` varchar(32) NOT NULL COMMENT '加盟主所在集团',
  `status` varchar(10) NOT NULL COMMENT 'INVITED 已邀请 / ACTIVE 生效 / DECLINED 已拒绝 / ENDED 已结束',
  `effective_from` datetime(3) DEFAULT NULL COMMENT '生效时间（接受邀请时写）',
  `effective_to` datetime(3) DEFAULT NULL COMMENT '结束时间；空 = 长期',
  `fee_rule` json DEFAULT NULL COMMENT '费用规则：{"monthlyFee":…, "revenueShareBp":…}',
  `bill_day` tinyint DEFAULT NULL COMMENT '每月出账日 1–28',
  `permissions` json DEFAULT NULL COMMENT '权限开关：{"hqViewMemberDetail":bool, "storeKeepLocalPrice":bool, …}',
  `grant_no` varchar(32) DEFAULT NULL COMMENT '接受时生成的跨集团授权（mch_grant），退出时一并撤销',
  `active_store_no` varchar(32) GENERATED ALWAYS AS (CASE WHEN `status` IN ('INVITED','ACTIVE') AND `deleted` = 0 THEN `store_no` ELSE NULL END) COMMENT '生成列：每店至多一条邀请中或生效',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_franchise_no` (`tenant_no`, `franchise_no`),
  UNIQUE KEY `uk_franchise_active` (`tenant_no`, `active_store_no`),
  KEY `ix_franchise_chain` (`tenant_no`, `chain_no`, `status`)
) COMMENT='加盟合约：只用于跨集团加盟的门店；邀请、接受、结束都在这一行';

CREATE TABLE `mch_store_group` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `group_no` varchar(32) NOT NULL COMMENT '门店分组号',
  `chain_no` varchar(32) NOT NULL COMMENT '所属连锁',
  `name` varchar(64) NOT NULL COMMENT '分组名，连锁内唯一',
  `release_rule` varchar(16) NOT NULL DEFAULT 'UNIFIED' COMMENT '下发规则：UNIFIED 统一价 / FLOAT 浮动 / PROMOTION_ONLY 只下发活动',
  `float_bp` int DEFAULT NULL COMMENT 'FLOAT 时的浮动幅度（万分比，可负）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_group_no` (`tenant_no`, `group_no`),
  UNIQUE KEY `uk_store_group_name` (`tenant_no`, `chain_no`, `name`)
) COMMENT='门店分组：只在连锁内，用于下发范围与区域角色';

CREATE TABLE `mch_store_group_member` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '服务端可信租户号',
  `group_no` varchar(32) NOT NULL COMMENT '门店分组号',
  `store_no` varchar(32) NOT NULL COMMENT '门店号（须是该连锁的生效成员）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_store_group_member` (`tenant_no`, `group_no`, `store_no`),
  KEY `ix_store_group_member_store` (`tenant_no`, `store_no`)
) COMMENT='门店分组成员（整组覆盖保存，不留历史）';

-- 收银 PIN 的离线核验资料（TDD-POS统一登录与角色权限 S-5，06 号契约 §6.6 第 3 点）：设定或修改 PIN 时另存 PBKDF2-SHA256，
-- 只在 PIN 开着、本店已绑定的设备拉名册时下发。上线前设的 PIN 这三列为空，只能在线用。
ALTER TABLE `mch_pos_staff_pin` ADD COLUMN `offline_hash` varchar(64) DEFAULT NULL COMMENT '离线核验用 PBKDF2-SHA256（base64），空=只能在线' AFTER `locked_until_ms`;
ALTER TABLE `mch_pos_staff_pin` ADD COLUMN `offline_salt` varchar(32) DEFAULT NULL COMMENT '离线哈希的盐（base64，每人每次设定新生成）' AFTER `offline_hash`;
ALTER TABLE `mch_pos_staff_pin` ADD COLUMN `offline_iterations` int DEFAULT NULL COMMENT '离线哈希迭代次数' AFTER `offline_salt`;

-- 店长授权单（TDD-POS统一登录与角色权限 S-4，06 号契约 §6.1）：店员要做无权的操作时，店长当场用密码或 PIN 授权一次。
-- 5 分钟有效、只能用一次；离线授权恢复在线后补报也记在这里（method=OFFLINE，已核销）。
CREATE TABLE `mch_manager_grant` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '服务端可信租户号',
  `grant_no` varchar(32) NOT NULL COMMENT '授权单号（MGA）',
  `entity_no` varchar(64) NOT NULL COMMENT '主体',
  `store_no` varchar(32) NOT NULL COMMENT '门店',
  `perm` varchar(64) NOT NULL COMMENT '授权的权限码',
  `requester_no` varchar(32) NOT NULL COMMENT '申请人员工号（mch_account_no）',
  `approver_no` varchar(32) NOT NULL COMMENT '店长员工号（mch_account_no）',
  `method` varchar(16) NOT NULL COMMENT 'PASSWORD / PIN / OFFLINE（离线补报）',
  `grant_local_id` varchar(64) DEFAULT NULL COMMENT '离线补报：设备上的授权号，按申请人防重',
  `order_no` varchar(64) DEFAULT NULL COMMENT '绑定的单号（餐饮打折：帐单、批次或购物车号）；离线补报为关联单号',
  `amount_minor` bigint DEFAULT NULL COMMENT '批准的减额上限，最小货币单位；空=没绑单号与减额',
  `approver_had_perm` tinyint NOT NULL DEFAULT 1 COMMENT '离线补报时店长此刻是否仍有该权限（0 供稽核）',
  `approved_at_ms` bigint NOT NULL COMMENT '授权时刻（离线补报为设备时刻）',
  `expires_at_ms` bigint NOT NULL COMMENT '过期时刻',
  `consumed_at_ms` bigint DEFAULT NULL COMMENT '核销时刻；空=未用',
  `consumed_by` varchar(64) DEFAULT NULL COMMENT '用掉它的业务号',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_manager_grant_no` (`grant_no`),
  UNIQUE KEY `uk_manager_grant_local` (`tenant_no`, `entity_no`, `requester_no`, `grant_local_id`),
  KEY `ix_manager_grant_store` (`tenant_no`, `entity_no`, `store_no`, `approved_at_ms`)
) COMMENT='店长授权单：5 分钟有效、一次性；离线授权补报';

-- 商家端独立登录（TDD-商家端独立登录与员工帐号 W1，设计取自 retail-ddl/merchant-login-tables.sql）：
-- 商家登录人与凭证两张新表；主体加 owner_login_no（会话、日志、票据沿用 user_no 列存主体号，见 TDD §6 偏差 1）。测试库查重列不写 STORED（与 mch_store 生成列同一写法）。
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
) COMMENT='商家登录人：能登录商家端的人。老板为全局登录人，员工按主体各一个；与会员帐号 usr_account 无关';

CREATE TABLE `mch_login_credential` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `login_no` varchar(32) NOT NULL COMMENT '所属登录人（mch_login.login_no）',
  `scope_key` varchar(32) NOT NULL COMMENT '查重范围：全局登录人为 *，员工登录人为其主体号。用 * 不用 NULL，NULL 会让唯一键失效',
  `cred_type` varchar(16) NOT NULL COMMENT 'PHONE 手机（E.164）/ EMAIL 邮箱（小写）/ PASSWORD 密码哈希（bcrypt；旧 8 位 hex 仍可验，登录后就地升级）',
  `cred_value` varchar(191) NOT NULL COMMENT '凭证值；PASSWORD 存哈希，不存原文',
  `lookup_value` varchar(191) GENERATED ALWAYS AS (CASE WHEN `cred_type` IN ('PHONE','EMAIL') THEN `cred_value` END) COMMENT '查重与按号找人用；密码行为 NULL，不参与唯一。应用不写此列',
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
) COMMENT='商家登录凭证：每个登录人手机、Email、密码各至多一行；手机 / Email 在 scope_key 内唯一。不做逻辑删除（删即物理删，变更记统一审计）';

ALTER TABLE `mch_entity` ADD COLUMN `owner_login_no` varchar(32) DEFAULT NULL COMMENT '主体所有人的商家登录人号' AFTER `owner_user_no`;
ALTER TABLE `mch_account` ADD COLUMN `login_no` varchar(32) DEFAULT NULL COMMENT '商家登录人（mch_login.login_no）：老板是全局登录人，员工是本主体范围的登录人' AFTER `login_user_no`;
ALTER TABLE `mch_account` ADD UNIQUE KEY `uk_mch_account_entity_login` (`entity_no`, `login_no`);
ALTER TABLE `mch_account` ADD KEY `idx_mch_account_login` (`login_no`);

-- 建分店防重（HostStoreCreationAuthority）：正式库 n_base 早已有这张表（随内嵌商城的迁移建的，见 TDD-商城改用platstore）
CREATE TABLE `commerce_event_inbox` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) NOT NULL COMMENT '租户号',
  `created_at` datetime(3) NOT NULL COMMENT '创建时间',
  `updated_at` datetime(3) NOT NULL COMMENT '更新时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `version` bigint NOT NULL COMMENT '版本号',
  `deleted` tinyint NOT NULL COMMENT '恒为 0',
  `source_system` varchar(32) NOT NULL COMMENT '来源；建分店为 STORE_CREATION',
  `event_id` varchar(128) NOT NULL COMMENT '防重键',
  `event_type` varchar(64) NOT NULL COMMENT '事件类型；建分店为 CREATE_BRANCH',
  `aggregate_no` varchar(64) NOT NULL COMMENT '首次请求建出的门店号',
  `payload_hash` varchar(128) NOT NULL COMMENT '请求内容摘要，重放时核对',
  `status` varchar(16) NOT NULL COMMENT '状态',
  `received_at` bigint NOT NULL COMMENT '收到时间（毫秒）',
  `processed_at` bigint DEFAULT NULL COMMENT '处理时间（毫秒）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_0` (`tenant_no`, `source_system`, `event_id`)
) COMMENT='外部事件收件箱；主应用只用来给建分店防重';

-- 发票使用类型（正式迁移 db/n_base/V6__mch_entity_invoice_usage.sql）
ALTER TABLE `mch_entity` ADD COLUMN `invoice_usage` varchar(24) DEFAULT NULL COMMENT 'UNIFORM_INVOICE / EXEMPT_SMALL / NONE_NATURAL_PERSON；NULL=未申报' AFTER `pay_registration_no`;

-- 主体审核后的支付商户号（正式迁移 db/n_base/V5__mch_entity_pay_merchant_no.sql）
ALTER TABLE `mch_entity` ADD COLUMN `pay_merchant_no` varchar(64) DEFAULT NULL COMMENT 'near-pay 商户号' AFTER `pay_registration_no`;

-- 门店对外电话（正式迁移 db/n_base/V11__mch_store_public_phone.sql）
ALTER TABLE `mch_store` ADD COLUMN `public_phone` varchar(32) DEFAULT NULL COMMENT '对外电话，顾客看得到；店主自己填' AFTER `contact_phone`;
