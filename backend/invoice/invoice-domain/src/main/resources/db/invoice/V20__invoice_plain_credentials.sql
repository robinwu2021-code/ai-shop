-- B10（2026-12-07）：开票账户凭据改为明文列，与发票库 n_service V7 同名同义。
-- 旧主库序列只有 ivc_regime_profile 映射到实体，这里只补这张表；通道账户的凭据列只在 n_service。
ALTER TABLE ivc_regime_profile
  ADD COLUMN provider_user VARCHAR(128) NULL COMMENT '服务商账号（明文，B10）',
  ADD COLUMN provider_password VARCHAR(256) NULL COMMENT '服务商密码（明文，B10）',
  ADD COLUMN qr_aes_key VARCHAR(64) NULL COMMENT '台湾发票 QR 加密金钥，十六进制（明文，B10）';
