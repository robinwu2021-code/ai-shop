-- 台湾发票 P1 I-S8b（IV1）：主体档案记下发票使用类型。Apply to n_platform after V5__mch_entity_pay_merchant_no。
-- 来源：near-pay 主体审核通过的核准资料（approved-registration.invoiceUsage），由 EntityRegistrationProjectionImpl
-- 在核准修订号增加时回写；与 pay_* 支付副本列同一做法：只经 JDBC 读写，不进 MchEntity。
-- 发票模块经 InvoiceEligibilityPort 读取，在开通与开立时按资格拦截（开关 shop.invoice.eligibility.enforce）。
-- 应用默认的 Flyway 位置 db/migration 是已停用的旧主库，所以本列不进 db/migration；手工执行（方案 IQ5）。
ALTER TABLE mch_entity
    ADD COLUMN invoice_usage VARCHAR(24) NULL COMMENT 'UNIFORM_INVOICE / EXEMPT_SMALL / NONE_NATURAL_PERSON；NULL=未申报';
