-- 券卡预占分摊并入使用意图（expand）：一次核销意图只对应一条分摊，字段直接放在 ent_use_intent。
-- ent_use_allocation 留到后续 contract 迁移再删；items_allocation 已冻结在 command_snapshot，不再保留。
ALTER TABLE ent_use_intent
    ADD COLUMN instance_no VARCHAR(64) NULL COMMENT '券卡实例；储值与旧协议为空',
    ADD COLUMN period_key VARCHAR(32) NULL COMMENT '非周期固定NONE',
    ADD COLUMN units INT NULL COMMENT '本次预占次数',
    ADD COLUMN currency VARCHAR(8) NULL COMMENT '折扣币种',
    ADD COLUMN discount_minor BIGINT NULL COMMENT '订单券本次折扣',
    ADD COLUMN reversed_units INT NOT NULL DEFAULT 0 COMMENT '累计恢复次数，不超过 units',
    ADD COLUMN reversed_discount_minor BIGINT NOT NULL DEFAULT 0 COMMENT '累计回补折扣，不超过 discount_minor',
    ADD INDEX idx_use_intent_instance (tenant_no, instance_no, status);

UPDATE ent_use_intent o
JOIN ent_use_allocation a ON a.tenant_no = o.tenant_no AND a.operation_no = o.operation_no AND a.deleted = 0
SET o.instance_no = a.instance_no, o.period_key = a.period_key, o.units = a.units, o.currency = a.currency,
    o.discount_minor = a.discount_minor, o.reversed_units = a.reversed_units,
    o.reversed_discount_minor = a.reversed_discount_minor;
