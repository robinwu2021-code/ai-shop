-- n_base · 店长授权单表（TDD-POS统一登录与角色权限 S-4；06 号契约 §6.1 manager-grants）
--
-- 新表，不动现有表与数据。含 S-4 的 ai-shop 包上线之前先建（新包的 /biz/auth/manager-grants 要写它；没有它只有这两个端点报错）。
-- 与测试建表脚本 backend/shop-app/src/test/resources/db/n_platform/V2__platform_supplement.sql 末尾那段同一份定义。
-- 可重复执行。须用户批准后执行。
--
-- 回滚（只在新包撤下后）：DROP TABLE IF EXISTS mch_manager_grant;

CREATE TABLE IF NOT EXISTS `mch_manager_grant` (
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
  `order_no` varchar(64) DEFAULT NULL COMMENT '离线补报：关联单号',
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
