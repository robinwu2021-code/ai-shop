-- 合库后在主库核对预约操作表。缺表时停止发布，由迁移流程补齐。
SELECT 1 FROM n_base.bty_appointment_operation LIMIT 0;
