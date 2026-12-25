-- 核销成功、权益到账的场景×通道种子（TDD-打印出票与消息门店配置 §3.4）。
--
--   · INAPP：站内信一直在发，这两行只为让运营端看得到；
--   · 核销成功 PUSH 开着是平台放行，门店没设过时不推（NotifyScene.OPT_IN），要在「通知设置」里打开；
--   · 权益到账 PUSH 关着：它是主体发的、不属于哪家店，要推由平台打开。
-- 不加这几行时行为与升级前一样。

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
    WHERE m.scene_code = t.scene_code AND m.audience = 'C_USER' AND m.channel = t.channel
);
