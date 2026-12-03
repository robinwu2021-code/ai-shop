-- 台湾地区开短信验证码（用户 2026-12-03「Enable SMS for TW」）。
-- ⚠ 过渡方案：用户随后定了原则 —— 发不发码、走哪个渠道只看手机号区号，与市场无关。基础功能域按区号路由重做后，
--   新路由不再读 platform.market-phone-policy.*，本迁移自然失效、保留不撤；channel-ready-markets 由基础功能域一并废弃。
-- 主应用只用 near-pay 后，市场固定台湾（TDD-主应用只用独立支付服务 R3）：任何手机号的地区策略都落到 TW，
-- 而 TW 缺省「只记录、不开短信」，于是所有手机号发码都报 10515。这里显式打开 TW 的短信验证；
-- 号码格式仍按 TW 缺省只记录不校验。还要 shop.sms.channel-ready-markets 含 TW 才真正放行（application.yml）。
-- INSERT IGNORE：运营已在后台保存过 TW 策略的，以运营的为准，不覆盖。
INSERT IGNORE INTO sys_setting
(setting_key, setting_value, remark, tenant_no, created_at, created_by, updated_at, updated_by, version, deleted)
VALUES
('platform.market-phone-policy.TW',
 '{"recordOnly":true,"smsVerificationEnabled":true}',
 '台湾地区手机号策略：只记录不校验格式，开短信验证码',
 'MAIN', NOW(), 'SYSTEM', NOW(), 'SYSTEM', 0, 0);
