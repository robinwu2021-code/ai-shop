-- 62：领券、发券、用券上线前，给 .61 n_member 的 ent_use_intent 补七列，另加三个索引。2026-12-17 09:08:39Z 已在 .61 执行，不要重跑（记录见 README）。
-- 依据 2026-12-17 只读核对（61）：ent_use_intent 还是旧结构，其余五张表的列与设计一致；六张 ent_* 表都是 0 行。
-- 只加不删，不改已有数据。执行后重跑 61，四段都没有输出。重复执行会报「列/索引已存在」，不会有别的影响。
-- 为什么：
--   七列              设计里已有（原来放在 ent_use_allocation）：占了哪张券、占几次、抵多少、退回多少。缺了下单用券会报错
--   ix_use_source     取消订单按订单号找用券记录
--   ix_use_operation  订单成交后按使用意图号收尾
--   ix_quota_target   发券、领券先锁这张券的总量行；没有索引，MySQL 会把整张额度表锁住，活动名额也一起排队
-- 三个索引原来不在设计里，执行后已补进设计 DDL。
-- 回退：DROP INDEX 三个索引；DROP COLUMN 七列（先确认没有新的用券记录）。

ALTER TABLE n_member.ent_use_intent
    ADD COLUMN instance_no VARCHAR(64) NULL COMMENT '被使用的卡券实例号；一次意图对应一张卡券，储值消费为空' AFTER asset_kind,
    ADD COLUMN period_key VARCHAR(32) NULL COMMENT '周期窗口标识，非周期固定 NONE' AFTER instance_no,
    ADD COLUMN units INT NULL COMMENT '本次预占次数' AFTER period_key,
    ADD COLUMN currency VARCHAR(8) NULL COMMENT '金额币种' AFTER units,
    ADD COLUMN discount_minor BIGINT NULL COMMENT '优惠券本次折扣额' AFTER currency,
    ADD COLUMN reversed_units INT NULL COMMENT '累计已恢复次数，不超过 units' AFTER discount_minor,
    ADD COLUMN reversed_discount_minor BIGINT NULL COMMENT '累计已回补折扣，不超过 discount_minor' AFTER reversed_units,
    ADD INDEX ix_use_source (tenant_no, source_type, source_no),
    ADD INDEX ix_use_operation (tenant_no, operation_no);

ALTER TABLE n_member.pmt_quota
    ADD INDEX ix_quota_target (tenant_no, target_type, target_no, quota_dimension, user_no);
