-- 56：顾客收货地址表（审查单-顾客地址与券范围-2026-12-24，X44）。
-- 库：n_base。**没有执行过；先备份 n_base、由用户安排执行，执行后登记记录。**
-- 只新建一张空表，不动任何现有表。可重复执行；已有同名表时跳过，不核对结构。
SELECT DATABASE() AS db;
CREATE TABLE IF NOT EXISTS `usr_address` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `address_id` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '地址编号',
  `user_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '所属顾客帐号（usr_account.user_no）',
  `name` varchar(64) NOT NULL COMMENT '收件人姓名',
  `salutation` varchar(16) DEFAULT NULL COMMENT '称呼：MR 先生、MS 女士、UNSPECIFIED 未指定',
  `phone_cc` varchar(8) NOT NULL DEFAULT '86' COMMENT '手机国家区号，不带 +',
  `phone` varchar(32) NOT NULL COMMENT '收件人手机号，明文；接口按看的人遮蔽',
  `country_code` char(2) NOT NULL DEFAULT 'CN' COMMENT '国家或地区，ISO 3166-1 两位码',
  `postal_code` varchar(16) DEFAULT NULL COMMENT '邮编',
  `region` varchar(96) DEFAULT NULL COMMENT '省市区整串，端上一格输入或选点回填',
  `province` varchar(64) DEFAULT NULL COMMENT '省；海外为 State',
  `city` varchar(64) DEFAULT NULL COMMENT '市；海外为 City',
  `district` varchar(64) DEFAULT NULL COMMENT '区县',
  `detail` varchar(255) NOT NULL COMMENT '街道、小区等详细地址',
  `house_no` varchar(40) DEFAULT NULL COMMENT '门牌：楼号-单元-室',
  `lat_e6` int DEFAULT NULL COMMENT '纬度 × 10^6',
  `lng_e6` int DEFAULT NULL COMMENT '经度 × 10^6',
  `is_default` tinyint NOT NULL DEFAULT 0 COMMENT '默认地址：1 是、0 否；至多一条由程序保证',
  `tag` varchar(16) DEFAULT NULL COMMENT '标签：家、公司、其他',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常、1 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_usr_address_id` (`address_id`),
  KEY `idx_usr_address_user` (`user_no`, `is_default`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='顾客收货地址簿；订单另存收件人快照，不回头读这里';
SELECT COUNT(*) AS columns_26 FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'usr_address';
