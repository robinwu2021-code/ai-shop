-- 只允许逾期查询按语句启用覆盖索引。改派/换技师不能从这个可变索引反向锁回主键。
ALTER TABLE rsv_booking_segment DROP INDEX idx_rcs_overdue,
  ADD INDEX idx_rcs_overdue (tenant_no,deleted,actual_end_at,expected_end_at DESC,id,entity_no,
                             source_appointment_no,resource_personnel_no,source_group_ref) INVISIBLE;
