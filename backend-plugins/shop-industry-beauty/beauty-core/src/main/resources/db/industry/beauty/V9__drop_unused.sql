-- 美业库表第二批之二（TDD-美业库表第二批 §2）：删没有代码用的 21 列和 3 张表（表上的 5 个触发器随表一起删）。不可逆，执行前先备份。
-- 现在的包 7e271b7e8 不用这些，照跑；执行后不能再退回 7e271b7e8 之前的包（76886f7ab 等还在读写它们）。
-- 先改两张带约束的表：库里还有旧准入方式的行时在这里报错停下，后面的表一张都没删。

SET NAMES utf8mb4;

ALTER TABLE `bty_trade_binding`
  DROP CHECK `ck_bty_trade_binding_5`,
  DROP CHECK `ck_bty_trade_binding_manual_domain`,
  DROP COLUMN `source_revision`,
  DROP COLUMN `source_snapshot_hash`,
  DROP COLUMN `customer_kind`,
  DROP COLUMN `guest_no`,
  DROP COLUMN `identity_revision`,
  DROP COLUMN `buyer_no`,
  DROP COLUMN `manual_source_revision`,
  DROP COLUMN `manual_source_hash`,
  MODIFY COLUMN `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源类型：STORE_ORDER 零售门店订单',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '准入方式：STORE_SALE 零售门店订单',
  ADD CONSTRAINT `ck_bty_trade_binding_admission` CHECK ((`admission_kind` = 'STORE_SALE') AND (`source_kind` = 'STORE_ORDER'));

ALTER TABLE `bty_source_allocation_guard`
  DROP CHECK `ck_bty_source_allocation_guard_5`,
  DROP CHECK `ck_bty_source_allocation_guard_manual_domain`,
  DROP COLUMN `source_revision`,
  DROP COLUMN `source_hash`,
  DROP COLUMN `customer_kind`,
  DROP COLUMN `guest_no`,
  DROP COLUMN `identity_revision`,
  DROP COLUMN `buyer_no`,
  DROP COLUMN `manual_source_revision`,
  DROP COLUMN `manual_source_hash`,
  MODIFY COLUMN `source_kind` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源类型：STORE_ORDER 零售门店订单',
  MODIFY COLUMN `admission_kind` varchar(24) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '准入方式：STORE_SALE 零售门店订单',
  ADD CONSTRAINT `ck_bty_source_allocation_guard_admission` CHECK ((`admission_kind` = 'STORE_SALE') AND (`source_kind` = 'STORE_ORDER'));

ALTER TABLE `bty_appointment`
  DROP COLUMN `contact_ref`,
  DROP COLUMN `deposit_minor`,
  DROP COLUMN `currency`,
  DROP COLUMN `deposit_status`,
  DROP COLUMN `check_no`;

ALTER TABLE `bty_appointment_item`
  DROP COLUMN `cutoff_at`,
  DROP COLUMN `selection_snapshot`,
  DROP COLUMN `sub_order_no`;

DROP TABLE `bty_service_execution_stock_intent`;
DROP TABLE `bty_service_execution_fence`;
DROP TABLE `bty_source_observation`;
