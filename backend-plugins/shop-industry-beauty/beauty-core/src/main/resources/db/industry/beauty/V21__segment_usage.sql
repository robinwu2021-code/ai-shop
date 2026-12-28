-- 使用中或尚未清洁完成的段保留到时间上界。仅容量窗口读取启用，避免更新反向锁回段主键。
ALTER TABLE rsv_booking_segment
  ADD KEY `idx_rcs_busy` (`tenant_no`,`entity_no`,`resource_no`,(COALESCE(GREATEST(actual_end_at,IF(cleaning_from IS NULL,actual_end_at,cleaning_completed_at)),CAST('9999-12-31 23:59:59.999' AS DATETIME(3))))) INVISIBLE;
