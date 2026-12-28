-- 在 n_industry 上用可查看触发器的迁移账户执行。应为 18 个触发器，以下四类差异均为 0。
SELECT COUNT(*) AS installed FROM information_schema.triggers
WHERE trigger_schema=DATABASE() AND trigger_name IN (
  'bty_submission_scope_bi','bty_submission_scope_bu',
  'bty_order_submission_ai','bty_order_submission_au','bty_order_submission_ad',
  'bty_appt_submission_ai','bty_appt_submission_au','bty_appt_submission_ad',
  'bty_segment_scope_bi','bty_segment_scope_bu','bty_unit_scope_bi','bty_unit_scope_bu',
  'bty_booking_segment_ai','bty_booking_segment_au','bty_booking_segment_ad',
  'bty_resource_segment_ai','bty_resource_segment_au','bty_resource_segment_ad'
);

SELECT COUNT(*) AS bound_mismatch
FROM bty_service_submission s LEFT JOIN bty_work_order w ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
  AND w.work_order_no=s.work_order_no AND w.deleted=0
WHERE s.work_order_no IS NOT NULL AND (NOT (s.order_store_no <=> w.store_no) OR s.prepay_confirmed<>0
  OR NOT (s.paid_opened_at <=> IF(w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'),w.created_at,NULL)));

SELECT COUNT(*) AS unbound_mismatch
FROM bty_service_submission s LEFT JOIN bty_work_order w ON w.tenant_no=s.tenant_no AND w.entity_no=s.entity_no
  AND w.appointment_no=s.appointment_no AND w.store_no=s.store_no AND w.deleted=0
LEFT JOIN bty_appointment a ON a.tenant_no=s.tenant_no AND a.entity_no=s.entity_no
  AND a.appointment_no=s.appointment_no AND a.deleted=0
WHERE s.work_order_no IS NULL AND (NOT (s.order_store_no <=> w.store_no)
  OR s.prepay_confirmed<>IF(a.status='CONFIRMED',1,0)
  OR NOT (s.paid_opened_at <=> IF(w.scope_frozen=0 AND w.status IN ('OPEN','IN_SERVICE'),w.created_at,NULL)));

SELECT COUNT(*) AS segment_mismatch
FROM rsv_booking_segment s LEFT JOIN rsv_booking b ON b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no
  AND b.hold_no=s.occupation_no AND b.source_type='APPOINTMENT' AND b.deleted=0
LEFT JOIN rsv_resource r ON r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no
  AND r.resource_no=s.resource_no AND r.deleted=0
WHERE NOT (s.source_appointment_no <=> IF(s.deleted=0 AND s.actual_end_at IS NULL,b.source_no,NULL))
   OR NOT (s.resource_personnel_no <=> IF(s.deleted=0 AND s.actual_end_at IS NULL,r.personnel_no,NULL));

SELECT COUNT(*) AS unit_mismatch
FROM rsv_booking_unit u LEFT JOIN rsv_booking b ON b.tenant_no=u.tenant_no AND b.entity_no=u.entity_no
  AND b.hold_no=u.hold_no AND b.source_type='APPOINTMENT'
WHERE NOT (u.source_appointment_no <=> IF(u.deleted=0 AND u.released_at IS NULL AND u.consumed_at IS NULL,b.source_no,NULL));
