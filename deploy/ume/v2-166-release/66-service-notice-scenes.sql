-- 主库 V783（服务预约、派工、收退款通知的场景×通道）的现场版，在 n_service 执行，可重复执行。
-- 现场这张表的 tenant_no 没有默认值，V783 原文会报 1364，所以这里显式写 MAIN。内容与 V783 相同。
INSERT INTO notify_scene_channel (tenant_no, scene_code, audience, channel, enabled, push_level, created_at, updated_at)
SELECT 'MAIN', t.scene_code, t.audience, t.channel, 1, 'NORMAL', NOW(), NOW()
FROM (
    SELECT 'SERVICE_APPOINTMENT_NOTICE' AS scene_code, 'C_USER' AS audience, 'INAPP' AS channel UNION ALL
    SELECT 'SERVICE_APPOINTMENT_NOTICE', 'C_USER', 'PUSH' UNION ALL
    SELECT 'SERVICE_PAYMENT_NOTICE', 'C_USER', 'INAPP' UNION ALL
    SELECT 'SERVICE_PAYMENT_NOTICE', 'C_USER', 'PUSH' UNION ALL
    SELECT 'SERVICE_TASK_NOTICE', 'B_STAFF', 'INAPP' UNION ALL
    SELECT 'SERVICE_TASK_NOTICE', 'B_STAFF', 'PUSH' UNION ALL
    SELECT 'SERVICE_SCHEDULE_NOTICE', 'B_STAFF', 'INAPP' UNION ALL
    SELECT 'SERVICE_SCHEDULE_NOTICE', 'B_STAFF', 'PUSH' UNION ALL
    SELECT 'SERVICE_TRADE_EXCEPTION', 'B_STAFF', 'INAPP' UNION ALL
    SELECT 'SERVICE_TRADE_EXCEPTION', 'B_STAFF', 'PUSH'
) t
WHERE NOT EXISTS (
    SELECT 1 FROM notify_scene_channel m
    WHERE m.tenant_no = 'MAIN' AND m.scene_code = t.scene_code AND m.audience = t.audience AND m.channel = t.channel
);
