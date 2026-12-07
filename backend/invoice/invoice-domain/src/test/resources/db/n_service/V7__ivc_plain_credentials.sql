-- 台湾发票 B10（2026-12-07）：开票账户凭据改为明文存在发票库，不再经密钥库。
-- 起因：.81 的密钥库 11-28 从 ai_shop_ume 换到 n_secret，发票配置里的 provider_secret_ref / qr_key_ref 仍是旧库的 blob id，
-- 在新库撞上别的命名空间（NAMESPACE_MISMATCH），开票、上传、作废全部失败。按用户决定，凭据直接落本表明文列：
--   provider_user / provider_password：加值中心账号与密码（鲸跃 posno / posid）
--   qr_aes_key：台湾发票 QR 左码加密金钥，32 位十六进制
-- 应用写入时只写明文列并清空旧引用；读取时明文列优先，明文列为空才回落到旧引用（兼容尚未重填凭据的环境）。
-- 注意：这些列是真实生产凭据，能读库（含备份、dump、只读账号）的人都能拿到。
-- 生产 n_service 由 DBA 手工执行本文件的语句；只加列，旧包不受影响。执行后需在 App 或 ops-web 重填一次凭据并核验。
ALTER TABLE `ivc_regime_profile` ADD COLUMN `provider_user` varchar(128) DEFAULT NULL COMMENT '服务商账号（明文，B10）' AFTER `provider_secret_ref`;
ALTER TABLE `ivc_regime_profile` ADD COLUMN `provider_password` varchar(256) DEFAULT NULL COMMENT '服务商密码（明文，B10）' AFTER `provider_user`;
ALTER TABLE `ivc_regime_profile` ADD COLUMN `qr_aes_key` varchar(64) DEFAULT NULL COMMENT '台湾发票 QR 加密金钥，十六进制（明文，B10）' AFTER `qr_key_ref`;
ALTER TABLE `ivc_channel_account` ADD COLUMN `provider_user` varchar(128) DEFAULT NULL COMMENT '服务商账号（明文，B10）' AFTER `qr_sec_key_id`;
ALTER TABLE `ivc_channel_account` ADD COLUMN `provider_password` varchar(256) DEFAULT NULL COMMENT '服务商密码（明文，B10）' AFTER `provider_user`;
ALTER TABLE `ivc_channel_account` ADD COLUMN `qr_aes_key` varchar(64) DEFAULT NULL COMMENT '台湾发票 QR 加密金钥，十六进制（明文，B10）' AFTER `provider_password`;
