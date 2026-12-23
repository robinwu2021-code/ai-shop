-- 目标库 n_industry：预约单预点的菜（TDD-餐饮预约单自动送厨）。打开 shop.food.reservation-preorders.enabled 之前执行。
-- 用法与核对见同目录 README.md。建表稿，还没有在任何共享库执行过。
SET NAMES utf8mb4;

CREATE TABLE `fnb_reservation_preorder` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `preorder_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预点编号，也是转单的请求键',
  `reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '订位编号',
  `active_reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '还有效时等于订位编号，送成、取消、结束后为空；保证一个订位只有一份有效的预点',
  `status` varchar(24) NOT NULL COMMENT '状态：DRAFT 已存、PREPARING 正在放进购物车、READY 已放好待送、CONVERTING 正在下单、CONVERTED 已送厨房、CANCELLED 已取消、EXPIRED 没送成、店员已结束',
  `cutoff_at` datetime(3) NOT NULL COMMENT '最晚可改时间（UTC）',
  `selection_snapshot` json NOT NULL COMMENT '预点的菜原文',
  `cart_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '放进了哪辆购物车',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '送成了哪一批',
  `prepare_actor` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '谁放进购物车；自动送的记标到店的人',
  `convert_actor` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '谁下的单；自动送的记标到店的人',
  `conversion_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '下单内容的摘要，重试时核对',
  `conversion_request` json DEFAULT NULL COMMENT '下单内容原文，中断后照它接着做',
  `cancellation_reason` varchar(255) DEFAULT NULL COMMENT '取消原因',
  `send_attempts` int NOT NULL DEFAULT '0' COMMENT '自动送厨试过几次',
  `send_next_at` datetime(3) DEFAULT NULL COMMENT '下次最早什么时候再试（UTC）；正在送的这一次也靠它占住，空 = 还没试过',
  `send_error` varchar(64) DEFAULT NULL COMMENT '上次没送成的原因：错误码名',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_reservation_preorder_no` (`preorder_no`),
  UNIQUE KEY `uk_reservation_preorder_active` (`entity_no`,`store_no`,`active_reservation_no`),
  KEY `ix_reservation_preorder_booking` (`entity_no`,`store_no`,`reservation_no`),
  KEY `ix_reservation_preorder_send` (`status`,`send_next_at`),
  CONSTRAINT `ck_fnb_reservation_preorder_status` CHECK (`status` IN ('DRAFT','PREPARING','READY','CONVERTING','CONVERTED','CANCELLED','EXPIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='预约单预点的菜：客人到店开台后送厨房，只送一次';
