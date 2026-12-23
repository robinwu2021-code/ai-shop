-- 目标库 n_industry：要店员处理的点单异常。和私有迁移 V42 同一张表。
-- 用法与核对见同目录 README.md。建表稿，还没有在任何共享库执行过。
SET NAMES utf8mb4;

CREATE TABLE `fnb_order_exception` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号，一期为 MAIN',
  `entity_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '主体编号',
  `store_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `exception_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '异常编号',
  `kind` varchar(32) NOT NULL COMMENT '种类：KITCHEN_OVERDUE 受理超过一小时没进厨房、SHORTAGE_UNREFUNDED 缺货停做没退成钱、REFUNDED_ELSEWHERE 在订单中心直接退了款',
  `source_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源编号：没进厨房的是批次编号，缺货的是厨房停做事件编号，直接退款的是退款单编号',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '批次编号；后付整张结账单被退款时为空',
  `check_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预点单编号；先付后吃的为空',
  `table_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '桌台编号；外带的为空',
  `status` varchar(24) NOT NULL COMMENT '状态：CHECKING 还分不清是不是直接退款，系统再核对；OPEN 待处理；HANDLED 已处理',
  `detail_json` mediumtext NOT NULL COMMENT '发生时的事实原文：停做的菜与数量、退不了的原因、退款金额；不放顾客姓名、电话',
  `resolution` varchar(24) DEFAULT NULL COMMENT '怎么处理的：SEND_KITCHEN 补送厨房、COOKED 店员确认已用别的方式送厨、RETURN 转退菜、RETRY 再退一次、CLOSE 结束、AUTO 系统发现已解决；待处理为空',
  `return_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '转成的退菜单编号',
  `handled_by` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '处理人；系统处理的填 SYSTEM',
  `handled_at` datetime(3) DEFAULT NULL COMMENT '处理时间',
  `handled_reason` varchar(255) DEFAULT NULL COMMENT '处理时填的原因',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT '0' COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_exception_no` (`exception_no`),
  UNIQUE KEY `uk_order_exception_source` (`entity_no`,`store_no`,`kind`,`source_no`),
  KEY `ix_order_exception_status` (`entity_no`,`store_no`,`status`,`id`),
  KEY `ix_order_exception_checking` (`status`,`updated_at`),
  CONSTRAINT `ck_fnb_order_exception_status` CHECK ((`status` IN ('CHECKING','OPEN') AND `resolution` IS NULL AND `handled_by` IS NULL AND `handled_at` IS NULL AND `return_no` IS NULL) OR (`status` = 'HANDLED' AND `resolution` IS NOT NULL AND `handled_by` IS NOT NULL AND `handled_at` IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='要店员处理的点单异常：同一来源一行，处理后留作历史；核对后不是异常的逻辑删除';
