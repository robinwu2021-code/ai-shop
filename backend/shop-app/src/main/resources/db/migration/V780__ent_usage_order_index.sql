-- 使用记录按订单号查（TDD-会员营销通用能力-第三批）：活动的使用也记到 ent_usage 后，取消退名额、订单详情列优惠都按订单号找。
-- 本脚本给本机库与测试建表用。线上 n_member 不走本迁移，等价脚本是
-- deploy/ume/v2-166-release/65-member-usage-ledger.sql，要在发这一批代码之前执行。
CREATE INDEX ix_usage_order ON ent_usage (tenant_no, source_order_no);
