-- 版本 B（2026-12-07，TDD-发票凭据回到密钥库 §2.5）：撤掉 B10 的明文凭据列（V20）。
-- 凭据只在密钥库，本表只存引用（provider_secret_ref / qr_key_ref）；应用已不再读写这三列。
-- 先换上不认这三列的包，再执行本迁移（旧包的 SELECT 会带上这三列）。
ALTER TABLE ivc_regime_profile
  DROP COLUMN provider_user,
  DROP COLUMN provider_password,
  DROP COLUMN qr_aes_key;
