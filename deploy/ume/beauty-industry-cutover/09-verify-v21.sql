-- 行业库应用账户执行。预期依次为 4、0，不要在会话或全局启用不可见索引。
SELECT COUNT(*) AS matched_columns
FROM information_schema.statistics
WHERE table_schema=DATABASE() AND table_name='rsv_booking_segment'
  AND index_name='idx_rcs_busy' AND is_visible='NO'
  AND (column_name=ELT(seq_in_index,'tenant_no','entity_no','resource_no')
    OR (seq_in_index=4 AND expression LIKE '%actual_end_at%cleaning_from%cleaning_completed_at%9999-12-31 23:59:59.999%'));
SELECT FIND_IN_SET('use_invisible_indexes=on', @@session.optimizer_switch) AS unsafe_session;
