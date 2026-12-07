-- 版本 B（2026-12-07，TDD-发票凭据回到密钥库 §2.5）：撤掉 B10 的明文凭据列（V7）。
-- 凭据只在密钥库（ADR-069），税制行与通道账户行只存 blob id。
-- 生产 n_service 由 DBA 手工执行；必须在换上不认这三列的包**之后**执行（旧包的 SELECT 会带上这三列）。
-- 执行前核对：两张表这三列全为 NULL（12-07 已核：ivc_regime_profile id=2 走引用，ivc_channel_account 无凭据）。
ALTER TABLE `ivc_regime_profile` DROP COLUMN `provider_user`;
ALTER TABLE `ivc_regime_profile` DROP COLUMN `provider_password`;
ALTER TABLE `ivc_regime_profile` DROP COLUMN `qr_aes_key`;
ALTER TABLE `ivc_channel_account` DROP COLUMN `provider_user`;
ALTER TABLE `ivc_channel_account` DROP COLUMN `provider_password`;
ALTER TABLE `ivc_channel_account` DROP COLUMN `qr_aes_key`;
