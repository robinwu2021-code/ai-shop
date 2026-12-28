-- n_service 模块迁移补充设计，和主文件一起回放。含历史表，不能当作部署清单。

CREATE TABLE `ivc_channel_account_revision` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `account_no` varchar(64) NOT NULL,
  `revision_no` bigint NOT NULL,
  `application_no` varchar(64) NOT NULL,
  `seller_name` varchar(128) NOT NULL,
  `provider_secret_ref` bigint NOT NULL,
  `qr_key_ref` bigint DEFAULT NULL,
  `verified_by` varchar(64) NOT NULL,
  `verified_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_channel_account_revision` (`tenant_no`,`account_no`,`revision_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_channel_application` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `application_no` varchar(64) NOT NULL,
  `regime_code` varchar(16) NOT NULL,
  `channel_code` varchar(32) NOT NULL,
  `environment` varchar(32) NOT NULL,
  `seller_tax_id` varchar(32) NOT NULL,
  `status` varchar(24) NOT NULL,
  `current_revision` int NOT NULL,
  `account_no` varchar(64) DEFAULT NULL,
  `request_key_hash` char(64) NOT NULL,
  `request_payload_hash` char(64) NOT NULL,
  `created_by` varchar(64) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_channel_application_no` (`tenant_no`,`application_no`),
  UNIQUE KEY `uk_ivc_channel_application_request` (`tenant_no`,`entity_no`,`environment`,`request_key_hash`),
  KEY `idx_ivc_channel_application_entity` (`tenant_no`,`entity_no`,`environment`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_channel_application_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `application_no` varchar(64) NOT NULL,
  `revision_no` int NOT NULL,
  `action` varchar(24) NOT NULL,
  `to_status` varchar(24) NOT NULL,
  `actor_no` varchar(64) NOT NULL,
  `reason` varchar(256) DEFAULT NULL,
  `occurred_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ivc_channel_application_event` (`tenant_no`,`application_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_channel_application_revision` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `application_no` varchar(64) NOT NULL,
  `revision_no` int NOT NULL,
  `material_refs` json NOT NULL,
  `submitted_by` varchar(64) NOT NULL,
  `submitted_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_channel_application_revision` (`tenant_no`,`application_no`,`revision_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_channel_route` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `regime_code` varchar(16) NOT NULL,
  `environment` varchar(32) NOT NULL,
  `active_account_no` varchar(64) NOT NULL,
  `route_version` bigint NOT NULL,
  `updated_by` varchar(64) NOT NULL,
  `updated_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_channel_route_scope` (`tenant_no`,`entity_no`,`regime_code`,`environment`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_channel_route_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `regime_code` varchar(16) NOT NULL,
  `environment` varchar(32) NOT NULL,
  `route_version` bigint NOT NULL,
  `previous_account_no` varchar(64) DEFAULT NULL,
  `active_account_no` varchar(64) NOT NULL,
  `number_range_no` varchar(32) NOT NULL,
  `actor_no` varchar(64) NOT NULL,
  `reason` varchar(256) NOT NULL,
  `occurred_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_channel_route_event` (`tenant_no`,`entity_no`,`regime_code`,`environment`,`route_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `ivc_invoice_application_event` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `store_no` varchar(64) NOT NULL,
  `application_no` varchar(64) NOT NULL,
  `revision_no` int NOT NULL,
  `action` varchar(24) NOT NULL,
  `from_status` varchar(24) DEFAULT NULL,
  `to_status` varchar(24) NOT NULL,
  `actor_no` varchar(64) NOT NULL,
  `reason` varchar(256) DEFAULT NULL,
  `command_key_hash` char(64) NOT NULL,
  `command_payload_hash` char(64) NOT NULL,
  `related_invoice_no` varchar(64) DEFAULT NULL,
  `occurred_at` datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_application_command` (`tenant_no`,`entity_no`,`store_no`,`action`,`command_key_hash`),
  KEY `idx_ivc_application_event` (`tenant_no`,`application_no`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='发票申请事件，保存版本变化、操作理由与命令幂等';

CREATE TABLE `ivc_invoice_delivery` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `tenant_no` varchar(32) NOT NULL,
  `entity_no` varchar(64) NOT NULL,
  `store_no` varchar(64) NOT NULL,
  `delivery_no` varchar(64) NOT NULL,
  `invoice_no` varchar(64) NOT NULL,
  `application_no` varchar(64) DEFAULT NULL,
  `application_revision_no` int DEFAULT NULL,
  `export_no` varchar(64) NOT NULL,
  `parent_delivery_no` varchar(64) DEFAULT NULL,
  `recipient_secret_ref` bigint DEFAULT NULL,
  `recipient_mask` varchar(191) NOT NULL,
  `status` varchar(24) NOT NULL,
  `reason` varchar(256) DEFAULT NULL,
  `actor_no` varchar(64) NOT NULL,
  `idempotency_hash` char(64) NOT NULL,
  `request_hash` char(64) NOT NULL,
  `template_version` varchar(32) NOT NULL,
  `content_hash` char(64) DEFAULT NULL,
  `provider_message_id` varchar(256) DEFAULT NULL,
  `failure_code` varchar(64) DEFAULT NULL,
  `token_hash` char(64) DEFAULT NULL,
  `expires_at` datetime(3) NOT NULL,
  `created_at` datetime(3) NOT NULL,
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `opened_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ivc_delivery_no` (`tenant_no`,`delivery_no`),
  UNIQUE KEY `uk_ivc_delivery_idem` (`tenant_no`,`entity_no`,`store_no`,`invoice_no`,`idempotency_hash`),
  UNIQUE KEY `uk_ivc_delivery_token` (`token_hash`),
  KEY `ix_ivc_delivery_invoice` (`tenant_no`,`entity_no`,`store_no`,`invoice_no`,`id`),
  KEY `ix_ivc_delivery_worker` (`status`,`created_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
