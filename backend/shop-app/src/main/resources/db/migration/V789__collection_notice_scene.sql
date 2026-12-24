-- 收款成功的场景×通道种子（TDD-打印出票与消息门店配置 §3.3）。
--
--   · INAPP：站内信一直在发，这一行只为让运营端看得到；
--   · PUSH 开着是平台总闸放行，门店没设过时不推（NotifyScene.OPT_IN），要在「通知设置」里打开。
-- 不加 PUSH 这一行时，门店的开关不会出现，行为与升级前一样。

INSERT INTO notify_scene_channel (tenant_no, scene_code, audience, channel, enabled, push_level, created_at, updated_at)
SELECT 'MAIN', t.scene_code, 'B_STAFF', t.channel, 1, 'NORMAL', NOW(), NOW()
FROM (
    SELECT 'MERCHANT_COLLECTION_RECEIVED' AS scene_code, 'INAPP' AS channel UNION ALL
    SELECT 'MERCHANT_COLLECTION_RECEIVED', 'PUSH'
) t
WHERE NOT EXISTS (
    SELECT 1 FROM notify_scene_channel m
    WHERE m.scene_code = t.scene_code AND m.audience = 'B_STAFF' AND m.channel = t.channel
);
