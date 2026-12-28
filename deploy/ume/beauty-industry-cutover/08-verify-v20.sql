-- 应用账户在行业库执行。预期 9、0、0。不要在会话或全局启用不可见索引。
SELECT COUNT(*) AS matched_columns FROM information_schema.statistics
 WHERE table_schema=DATABASE() AND table_name='rsv_booking_segment' AND index_name='idx_rcs_overdue'
   AND is_visible='NO' AND collation=IF(seq_in_index=4,'D','A')
   AND column_name=ELT(seq_in_index,'tenant_no','deleted','actual_end_at','expected_end_at','id',
                       'entity_no','source_appointment_no','resource_personnel_no','source_group_ref');
SELECT FIND_IN_SET('use_invisible_indexes=on', @@session.optimizer_switch) AS unsafe_session;
SELECT COUNT(*) AS stale_closed FROM rsv_booking_segment
 WHERE (actual_end_at IS NOT NULL OR deleted=1)
   AND (source_appointment_no IS NOT NULL OR resource_personnel_no IS NOT NULL);
