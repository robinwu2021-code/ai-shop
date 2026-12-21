-- 美业柜台先付改走零售门店订单（TDD-美业结账改走零售门店订单 §2 库表、评审修订 R1、R7、R8）。
-- 一次送审 = 一张零售门店订单：送审行记下门店订单号与交易进度（trade_state，观察值，资金事实在零售）；
-- 预约线上付的送审行（action=APPOINTMENT_PREPAY）先于工单存在，记预约号。
-- 绑定与仲裁加 STORE_SALE 一支：来源版本、摘要、手工来源字段与顾客字段都为空（顾客在门店订单的买家上）。
-- 状态取值与 BtyServiceSubmission.TradeState、BtyTradeBinding.ADMISSION_STORE_SALE 一致。

ALTER TABLE `bty_service_submission`
  ADD COLUMN `store_order_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '零售门店订单号（STORE_SALE、APPOINTMENT_PREPAY 送审）',
  ADD COLUMN `trade_state` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '交易进度：PLACING|UNKNOWN|REJECTED|AWAITING_PAYMENT|CANCELLING|PAID|CANCELLED|REFUNDED',
  ADD COLUMN `trade_paid_minor` bigint DEFAULT NULL COMMENT '零售已收（观察值，不是资金事实）',
  ADD COLUMN `trade_observed_at` datetime(3) DEFAULT NULL COMMENT '最近一次观察零售订单的时刻',
  ADD COLUMN `appointment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '预约号（APPOINTMENT_PREPAY 送审，此时 work_order_no 可为空）',
  ADD KEY `idx_bty_service_submission_store_order` (`tenant_no`,`entity_no`,`store_order_no`),
  ADD KEY `idx_bty_service_submission_appointment` (`tenant_no`,`entity_no`,`appointment_no`),
  ADD CONSTRAINT `ck_bty_service_submission_trade` CHECK ((`trade_state` IS NULL) OR (`trade_state` IN
      ('PLACING','UNKNOWN','REJECTED','AWAITING_PAYMENT','CANCELLING','PAID','CANCELLED','REFUNDED')));

ALTER TABLE `bty_trade_binding`
  DROP CHECK `ck_bty_trade_binding_manual_domain`,
  ADD CONSTRAINT `ck_bty_trade_binding_manual_domain` CHECK (
    ((`admission_kind` = 'LEGACY_FUNDED') AND (`source_revision` IS NOT NULL) AND (`source_revision` >= 0)
      AND (`source_snapshot_hash` IS NOT NULL) AND (`manual_source_revision` IS NULL) AND (`manual_source_hash` IS NULL)
      AND (`customer_kind` IS NULL) AND (`buyer_no` IS NULL) AND (`guest_no` IS NULL) AND (`identity_revision` IS NULL))
    OR ((`admission_kind` = 'MANUAL_OFFLINE') AND (`customer_kind` IS NOT NULL)
      AND (((`customer_kind` = 'USER') AND (`buyer_no` IS NOT NULL) AND (CHAR_LENGTH(`buyer_no`) > 0) AND (`guest_no` IS NULL)
          AND ((`identity_revision` IS NULL) OR (`identity_revision` > 0)))
        OR ((`customer_kind` = 'GUEST') AND (`buyer_no` IS NULL) AND (`guest_no` IS NOT NULL) AND (CHAR_LENGTH(`guest_no`) > 0)
          AND (`identity_revision` IS NOT NULL) AND (`identity_revision` > 0)))
      AND (`source_revision` IS NULL) AND (`source_snapshot_hash` IS NULL) AND (`manual_source_revision` IS NOT NULL)
      AND (`manual_source_revision` > 0) AND (`manual_source_hash` IS NOT NULL) AND (CHAR_LENGTH(`manual_source_hash`) = 64))
    OR ((`admission_kind` = 'STORE_SALE') AND (`source_kind` = 'STORE_ORDER')
      AND (`source_revision` IS NULL) AND (`source_snapshot_hash` IS NULL)
      AND (`manual_source_revision` IS NULL) AND (`manual_source_hash` IS NULL)
      AND (`customer_kind` IS NULL) AND (`buyer_no` IS NULL) AND (`guest_no` IS NULL) AND (`identity_revision` IS NULL)));

ALTER TABLE `bty_source_allocation_guard`
  DROP CHECK `ck_bty_source_allocation_guard_manual_domain`,
  ADD CONSTRAINT `ck_bty_source_allocation_guard_manual_domain` CHECK (
    ((`admission_kind` = 'LEGACY_FUNDED') AND (`source_revision` IS NOT NULL) AND (`source_revision` >= 0)
      AND (`source_hash` IS NOT NULL) AND (`manual_source_revision` IS NULL) AND (`manual_source_hash` IS NULL)
      AND (`customer_kind` IS NULL) AND (`buyer_no` IS NULL) AND (`guest_no` IS NULL) AND (`identity_revision` IS NULL))
    OR ((`admission_kind` = 'MANUAL_OFFLINE') AND (`customer_kind` IS NOT NULL)
      AND (((`customer_kind` = 'USER') AND (`buyer_no` IS NOT NULL) AND (CHAR_LENGTH(`buyer_no`) > 0) AND (`guest_no` IS NULL)
          AND ((`identity_revision` IS NULL) OR (`identity_revision` > 0)))
        OR ((`customer_kind` = 'GUEST') AND (`buyer_no` IS NULL) AND (`guest_no` IS NOT NULL) AND (CHAR_LENGTH(`guest_no`) > 0)
          AND (`identity_revision` IS NOT NULL) AND (`identity_revision` > 0)))
      AND (`source_revision` IS NULL) AND (`source_hash` IS NULL) AND (`manual_source_revision` IS NOT NULL)
      AND (`manual_source_revision` > 0) AND (`manual_source_hash` IS NOT NULL) AND (CHAR_LENGTH(`manual_source_hash`) = 64))
    OR ((`admission_kind` = 'STORE_SALE') AND (`source_kind` = 'STORE_ORDER')
      AND (`source_revision` IS NULL) AND (`source_hash` IS NULL)
      AND (`manual_source_revision` IS NULL) AND (`manual_source_hash` IS NULL)
      AND (`customer_kind` IS NULL) AND (`buyer_no` IS NULL) AND (`guest_no` IS NULL) AND (`identity_revision` IS NULL)));
