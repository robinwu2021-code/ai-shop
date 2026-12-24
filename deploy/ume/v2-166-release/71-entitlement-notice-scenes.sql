-- 主库 V790（核销成功、权益到账的场景×通道）的现场版，在 n_service 执行，可重复执行。
-- 审查单：docs/technical/审查单-平台场景表-核销与权益到账-2026-12-24.md
INSERT INTO notify_scene_channel (tenant_no, scene_code, audience, channel, enabled, push_level, created_at, updated_at)
SELECT 'MAIN', t.scene_code, 'C_USER', t.channel, t.enabled, 'NORMAL', NOW(), NOW()
FROM (
    SELECT 'ENTITLEMENT_USED' AS scene_code, 'INAPP' AS channel, 1 AS enabled UNION ALL
    SELECT 'ENTITLEMENT_USED', 'PUSH', 1 UNION ALL
    SELECT 'ENTITLEMENT_GRANTED', 'INAPP', 1 UNION ALL
    SELECT 'ENTITLEMENT_GRANTED', 'PUSH', 0
) t
WHERE NOT EXISTS (
    SELECT 1 FROM notify_scene_channel m
    WHERE m.tenant_no = 'MAIN' AND m.scene_code = t.scene_code AND m.audience = 'C_USER' AND m.channel = t.channel
);
