-- 旧柜台单结清核对，只读。在 n_trade_full 上执行；五列都是 0 才算结清（TDD-美业旧柜台单收尾与明细码词条 §2.2，原文照抄）。
-- 只决定 ord_manual_service_admission 以后能不能删，这次不删它，也不挡这次的任何一步。
SELECT
  COALESCE(SUM(s.status = 'WAIT_PAY'), 0) AS unpaid,
  COALESCE(SUM(s.status IN ('WAIT_FULFILL','FULFILLING','COMPLETED')
               AND s.pay_amount > COALESCE(s.refunded_minor, 0)), 0) AS paid_not_fully_refunded,
  COALESCE(SUM(EXISTS (SELECT 1 FROM ord_refund_obligation o WHERE o.tenant_no = s.tenant_no
      AND o.store_order_no = s.store_order_no AND o.state IN ('PENDING','PROCESSING') AND o.deleted = 0)), 0) AS refund_open,
  COALESCE(SUM(EXISTS (SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no = s.tenant_no
      AND t.store_order_no = s.store_order_no AND t.deleted = 0
      AND t.status IN ('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION'))
    OR EXISTS (SELECT 1 FROM ord_payment p WHERE p.tenant_no = s.tenant_no
      AND p.store_order_no = s.store_order_no AND p.purpose = 'PAY' AND p.status = 'CONFIRMED'
      AND p.exception_reason IS NOT NULL AND p.deleted = 0
      AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no = p.tenant_no
        AND r.corrects_record_no = p.record_no AND r.purpose = 'REFUND' AND r.deleted = 0))), 0) AS collection_open,
  (SELECT COUNT(*) FROM ord_manual_service_admission a WHERE a.phase = 'STOCK_PENDING' AND a.deleted = 0) AS stock_pending
FROM ord_store_order s
WHERE s.tenant_no = 'MAIN' AND s.admission_kind = 'MANUAL_OFFLINE' AND s.deleted = 0;
