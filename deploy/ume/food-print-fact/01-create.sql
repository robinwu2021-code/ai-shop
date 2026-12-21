-- 在 .61 的 n_industry 上执行一次；必须先于含 fnb_print_fact 实体的版本部署（餐饮启动校验会查这张表的列）。
-- 可重复执行。
CREATE TABLE IF NOT EXISTS `fnb_print_fact` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属主体编号',
  `print_fact_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '打印事实编号（交给打印中心的 factNo）',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `source_type` varchar(32) NOT NULL COMMENT '来源类型：KITCHEN_RELEASE 出品、KITCHEN_ADDITION 加菜、FOOD_SETTLEMENT 结帐、FOOD_BILL 预结',
  `source_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源单号：出品为批次号，结帐与预结为结帐单号',
  `station_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '出品工位；整单类为空串',
  `scene` varchar(32) NOT NULL COMMENT '打印场景：KITCHEN、KITCHEN_ADD、CHECKOUT、PRE_BILL',
  `trigger_type` varchar(48) NOT NULL COMMENT '触发类型，见打印场景目录',
  `biz_revision` varchar(32) NOT NULL COMMENT '业务版本；同一来源同一工位只冻结一次',
  `snapshot` mediumtext NOT NULL COMMENT '冻结的打印文档（规范化 JSON，按文本存：JSON 列会重排键，摘要就对不上）',
  `snapshot_hash` char(64) NOT NULL COMMENT '文档 SHA-256',
  `occurred_at` datetime(3) NOT NULL COMMENT '业务发生时间（UTC）',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，即冻结时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '操作人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_print_fact_no` (`print_fact_no`),
  UNIQUE KEY `uk_print_fact_source` (`entity_no`,`source_type`,`source_no`,`station_no`,`biz_revision`),
  KEY `ix_print_fact_scan` (`entity_no`,`store_no`,`source_type`,`created_at`,`print_fact_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='餐饮打印事实：出品单、加菜单、结帐单、预结单冻结的打印文档，打印中心按它出纸与补印';
