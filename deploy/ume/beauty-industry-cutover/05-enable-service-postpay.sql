-- Apply to the existing n_industry schema after verifying the baseline CHECK definitions.
-- This incremental change preserves existing rows and both existing admission branches.

ALTER TABLE `bty_trade_binding`
  DROP CHECK `ck_bty_trade_binding_manual_domain`,
  ADD CONSTRAINT `ck_bty_trade_binding_manual_domain` CHECK (
    (((`admission_kind` = _latin1'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_snapshot_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _latin1'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _latin1'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _latin1'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_snapshot_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64)))
    OR (
      admission_kind = 'SERVICE_POSTPAY' AND source_kind = 'STORE_ORDER'
      AND CHAR_LENGTH(TRIM(source_no)) > 0 AND CHAR_LENGTH(TRIM(source_line_ref)) > 0
      AND source_revision IS NOT NULL AND source_revision > 0
      AND source_snapshot_hash IS NOT NULL AND REGEXP_LIKE(source_snapshot_hash, '^[0-9a-f]{64}$', 'c')
      AND uom = 'COUNT'
      AND manual_source_revision IS NULL AND manual_source_hash IS NULL
      AND customer_kind IS NULL AND buyer_no IS NULL AND guest_no IS NULL AND identity_revision IS NULL
    )
  );

ALTER TABLE `bty_source_allocation_guard`
  DROP CHECK `ck_bty_source_allocation_guard_manual_domain`,
  ADD CONSTRAINT `ck_bty_source_allocation_guard_manual_domain` CHECK (
    (((`admission_kind` = _latin1'LEGACY_FUNDED') and (`source_revision` is not null) and (`source_revision` >= 0) and (`source_hash` is not null) and (`manual_source_revision` is null) and (`manual_source_hash` is null) and (`customer_kind` is null) and (`buyer_no` is null) and (`guest_no` is null) and (`identity_revision` is null)) or ((`admission_kind` = _latin1'MANUAL_OFFLINE') and (`customer_kind` is not null) and (((`customer_kind` = _latin1'USER') and (`buyer_no` is not null) and (char_length(`buyer_no`) > 0) and (`guest_no` is null) and ((`identity_revision` is null) or (`identity_revision` > 0))) or ((`customer_kind` = _latin1'GUEST') and (`buyer_no` is null) and (`guest_no` is not null) and (char_length(`guest_no`) > 0) and (`identity_revision` is not null) and (`identity_revision` > 0))) and (`source_revision` is null) and (`source_hash` is null) and (`manual_source_revision` is not null) and (`manual_source_revision` > 0) and (`manual_source_hash` is not null) and (char_length(`manual_source_hash`) = 64)))
    OR (
      admission_kind = 'SERVICE_POSTPAY' AND source_kind = 'STORE_ORDER'
      AND CHAR_LENGTH(TRIM(source_no)) > 0 AND CHAR_LENGTH(TRIM(source_line_ref)) > 0
      AND source_revision IS NOT NULL AND source_revision > 0
      AND source_hash IS NOT NULL AND REGEXP_LIKE(source_hash, '^[0-9a-f]{64}$', 'c')
      AND uom = 'COUNT'
      AND manual_source_revision IS NULL AND manual_source_hash IS NULL
      AND customer_kind IS NULL AND buyer_no IS NULL AND guest_no IS NULL AND identity_revision IS NULL
    )
  );
