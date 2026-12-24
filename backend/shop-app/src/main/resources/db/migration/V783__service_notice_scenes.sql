-- 服务预约、派工、收退款通知的场景×通道种子（TDD-美业通知提醒与单据打印）。
--
-- 不加这几行的后果是静默：路由「查不到 = 关」，推送永不外发，站内信照发。
--   · INAPP 开：事实类通知，站内信是必达记录；
--   · PUSH  开、NORMAL：不响铃；
--   · 没有 WXSUB：微信公共模板库里没有对应模板。

INSERT INTO notify_scene_channel (scene_code, audience, channel, enabled, push_level, created_at, updated_at)
SELECT t.scene_code, t.audience, t.channel, 1, 'NORMAL', NOW(), NOW()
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
    WHERE m.scene_code = t.scene_code AND m.audience = t.audience AND m.channel = t.channel
);
