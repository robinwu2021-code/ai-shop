-- 台湾 P0 S5c：主体档案记下 near-pay 支付商户号（一对一）。
-- Apply to n_platform after V4（v2-1 的 V4__store_end_grant_revision；本文件原为 V4，R4 让号改 V5）。 mch_entity 由 PlatformTableMapper 绑在平台库（ModuleMapperScanConfig），
-- 应用默认的 Flyway 位置 db/migration 是已停用的旧主库，所以本列不进 db/migration。
-- 与 pay_onboarding_state 等支付副本列同一做法：只经 JDBC 读写（EntityRegistrationProjectionImpl），不进 MchEntity。
ALTER TABLE mch_entity
    ADD COLUMN pay_merchant_no VARCHAR(64) NULL COMMENT 'near-pay 支付商户号（一对一，只读副本）';
