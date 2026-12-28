-- 迁移账户在行业库执行。依次应为 8、2、3、0、0、0。
SELECT COUNT(*) AS active_triggers FROM information_schema.triggers
WHERE trigger_schema=DATABASE() AND trigger_name IN (
  'bty_segment_scope_bi','bty_segment_scope_bu',
  'bty_booking_segment_ai','bty_booking_segment_au','bty_booking_segment_ad',
  'bty_resource_segment_ai','bty_resource_segment_au','bty_resource_segment_ad');
SELECT COUNT(*) AS read_procedures FROM information_schema.routines
WHERE routine_schema=DATABASE() AND routine_type='PROCEDURE' AND security_type='INVOKER'
  AND sql_data_access='READS SQL DATA' AND routine_name IN ('bty_current_binding','bty_due');
SELECT COUNT(*) AS active_indexes FROM (
  SELECT table_name,index_name,GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols,
         GROUP_CONCAT(collation ORDER BY seq_in_index) AS directions
  FROM information_schema.statistics WHERE table_schema=DATABASE() AND is_visible='YES'
  GROUP BY table_name,index_name
) x WHERE (table_name,index_name,cols,directions) IN (
  ('bty_service_submission','idx_bty_submission_prepay','tenant_no,work_order_no,action,trade_state,trade_observed_at','A,A,A,A,A'),
  ('bty_trade_binding','idx_bty_binding_submission','tenant_no,entity_no,submission_no','A,A,A'),
  ('rsv_booking_segment','idx_rcs_overdue','tenant_no,deleted,actual_end_at,expected_end_at,id','A,A,A,D,A'));
SELECT COUNT(*) AS obsolete_triggers FROM information_schema.triggers
WHERE trigger_schema=DATABASE() AND trigger_name IN (
  'bty_submission_scope_bi','bty_submission_scope_bu','bty_unit_scope_bi','bty_unit_scope_bu',
  'bty_order_submission_ai','bty_order_submission_au','bty_order_submission_ad',
  'bty_appt_submission_ai','bty_appt_submission_au','bty_appt_submission_ad');
SELECT COUNT(*) AS obsolete_columns FROM information_schema.columns
WHERE table_schema=DATABASE() AND ((table_name='rsv_booking_unit' AND column_name='source_appointment_no')
  OR (table_name='bty_service_submission' AND column_name IN ('order_store_no','paid_opened_at','prepay_confirmed')));

SELECT COUNT(*) AS segment_mismatch
FROM rsv_booking_segment s LEFT JOIN rsv_booking b ON b.tenant_no=s.tenant_no AND b.entity_no=s.entity_no
  AND b.hold_no=s.occupation_no AND b.source_type='APPOINTMENT' AND b.deleted=0
LEFT JOIN rsv_resource r ON r.tenant_no=s.tenant_no AND r.entity_no=s.entity_no
  AND r.resource_no=s.resource_no AND r.deleted=0
WHERE NOT (s.source_appointment_no <=> IF(s.deleted=0 AND s.actual_end_at IS NULL,b.source_no,NULL))
   OR NOT (s.resource_personnel_no <=> IF(s.deleted=0 AND s.actual_end_at IS NULL,r.personnel_no,NULL));
