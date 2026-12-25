-- 目标库 n_industry：一辆购物车这一版挂了哪些附加费（TDD-餐饮附加费开关与两张表）。
-- 建议不建：见 TDD §4。只有保留「逐单附加费」的旧做法、打开 shop.food.order-fees.enabled 之前才执行。
-- 用法与核对见同目录 README.md。方案稿，待审查；没有在任何共享库执行过，不得自行执行。
SET NAMES utf8mb4;

CREATE TABLE `fnb_fee_contract_claim` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `cart_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '购物车编号',
  `cart_version` bigint NOT NULL COMMENT '购物车版本，改过菜就是新的一版',
  `rule_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '零售的附加费规则编号',
  `revision_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '算价时用的规则版本',
  `scope_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '零售按哪个编号累计；逐单收的等于购物车编号',
  `kind` varchar(24) NOT NULL COMMENT '种类：SERVICE 服务费、TEA 茶位、MINIMUM 低消差额、PACKAGING 打包费、HOTPOT 锅底',
  `quantity` decimal(18,6) NOT NULL COMMENT '计费数量，按单位计',
  `source_hash` char(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '以上内容的摘要，同一版购物车再算价时核对',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_fee_contract_claim_cart` (`entity_no`,`store_no`,`cart_no`,`cart_version`,`rule_no`),
  CONSTRAINT `ck_fnb_fee_contract_claim_kind` CHECK (`kind` IN ('SERVICE','TEA','MINIMUM','PACKAGING','HOTPOT')),
  CONSTRAINT `ck_fnb_fee_contract_claim_qty` CHECK (`quantity` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='购物车这一版挂的附加费：只插入，用来核对两次算价一致';
