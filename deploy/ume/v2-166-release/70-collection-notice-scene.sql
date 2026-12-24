-- 主库 V789（收款成功的场景×通道）的现场版，在 n_service 执行，可重复执行。
-- 现场这张表的 tenant_no 没有默认值，所以显式写 MAIN。审查单：docs/technical/审查单-平台场景表-收款成功通知-2026-12-24.md
INSERT INTO notify_scene_channel (tenant_no, scene_code, audience, channel, enabled, push_level, created_at, updated_at)
SELECT 'MAIN', t.scene_code, 'B_STAFF', t.channel, 1, 'NORMAL', NOW(), NOW()
FROM (
    SELECT 'MERCHANT_COLLECTION_RECEIVED' AS scene_code, 'INAPP' AS channel UNION ALL
    SELECT 'MERCHANT_COLLECTION_RECEIVED', 'PUSH'
) t
WHERE NOT EXISTS (
    SELECT 1 FROM notify_scene_channel m
    WHERE m.tenant_no = 'MAIN' AND m.scene_code = t.scene_code AND m.audience = 'B_STAFF' AND m.channel = t.channel
);
