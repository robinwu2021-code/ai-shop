-- 店长授权单（TDD-POS统一登录与角色权限 S-4；06 号契约 §6.1 manager-grants），列与索引以
-- deploy/ume/n-base-four-domains/15-mch-manager-grant.sql 为准（那份没写表选项，线上取库默认 InnoDB / utf8mb4_0900_ai_ci，这里写明）。
-- 由 scripts/gen-retail-ddl.py 并进 01-n_base.sql，接在 mch_pos_staff_pin 之后（27 号文档 §11.1 第 4 项，2026-12-14）。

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='店长授权单：5 分钟有效、一次性；离线授权补报';
