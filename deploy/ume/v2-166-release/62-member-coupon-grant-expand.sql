-- 62：领券、发券、用券上线前，给 .61 n_member 补一列、三个索引。未执行；执行前需用户批准，并先跑 61 看现状。
-- 只加不删，不改已有数据；这几张表在 .61 预期都是 0 行。重复执行会报「列/索引已存在」，不会有别的影响。
-- 为什么：
--   audience_snapshot   发放记录页要显示「发给了谁」，设计里的 ent_issue_batch 没有放受众条件的列
--   ix_quota_target     发券、领券先锁这张券的总量行；没有索引，MySQL 会把整张额度表锁住，活动名额也一起排队
--   ix_use_source       取消订单按订单号找用券记录
--   ix_use_operation    订单成交后按使用意图号收尾
-- 回退：DROP INDEX 三个索引；DROP COLUMN audience_snapshot（先确认没有新发放记录）。

ALTER TABLE n_member.ent_issue_batch
    ADD COLUMN audience_snapshot JSON NULL COMMENT '发放时选的受众条件或发放对象，发放记录据此显示发给了谁' AFTER audience_fact_ref;

ALTER TABLE n_member.pmt_quota
    ADD INDEX ix_quota_target (tenant_no, target_type, target_no, quota_dimension, user_no);

ALTER TABLE n_member.ent_use_intent
    ADD INDEX ix_use_source (tenant_no, source_type, source_no),
    ADD INDEX ix_use_operation (tenant_no, operation_no);
