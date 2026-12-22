-- 65：使用记录与设计补列（TDD-会员营销通用能力-第三批）。.61 已于 2026-12-22 12:30Z 执行第 1、2、3、5 步，第 2 步不可重跑。
-- 做什么：
--   1 ent_usage 补唯一键 uk_usage、按来源订单查的索引 ix_usage_order。活动优惠从这一版起也记在这张表，下单、取消、订单详情都按订单号查它。
--   2 20 张表的 tenant_no 加默认值 MAIN。其中 13 张代码新增时不写租户号，库又是严格模式，没有默认值就插不进去：
--     打标签、建人群、群发任务、会员设置、来源、归因、拼团、评价、点赞、申诉。只改默认值，不碰注释、类型和数据。
--   3 只给没有这两列的库用：ent_issue_batch.audience_snapshot、pmt_activity_scope.rule_snapshot。
--   4 pmt_reservation 不改结构，只核对。
-- .61 核对（2026-12-22 只读）：ent_usage 0 行，没有这两个键；那两列都已经有了（rule_snapshot 是 text，能用，不改）；20 张表都没有默认值。
--   所以 .61 只跑第 1、2、3、5 步，第 4 步跳过。
-- 什么时候执行：发带这一版代码的包之前。先补后发，旧包不受影响。
-- 含改表语句，应用库账号没有这个权限的环境要由 root 执行。
-- 每一条都先看第 1 步的结果再决定要不要跑：已经有的就跳过，重复执行会报「列/键已存在」。
-- 回退：DROP INDEX uk_usage、ix_usage_order；默认值和补的列留着无害。

-- 1 执行前核对（只读）
SELECT table_name, column_name, column_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = 'n_member' AND (table_name, column_name) IN
      (('ent_issue_batch', 'audience_snapshot'), ('pmt_activity_scope', 'rule_snapshot'), ('mbr_member_source', 'tenant_no'),
       ('ent_usage', 'activity_no'), ('ent_usage', 'activity_version_no'), ('ent_usage', 'sub_order_no'),
       ('pmt_reservation', 'reservation_no'), ('pmt_reservation', 'source_snapshot'));
SELECT index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
FROM information_schema.statistics WHERE table_schema = 'n_member' AND table_name IN ('ent_usage', 'pmt_reservation')
GROUP BY table_name, index_name, non_unique;
-- 应当没有结果；有重复的使用记录号就停下，先查清楚再加唯一键。
SELECT tenant_no, usage_no, COUNT(*) AS row_count FROM n_member.ent_usage GROUP BY tenant_no, usage_no HAVING COUNT(*) > 1;

-- 2 使用记录的键
ALTER TABLE n_member.ent_usage ADD UNIQUE KEY uk_usage (tenant_no, usage_no);
ALTER TABLE n_member.ent_usage ADD KEY ix_usage_order (tenant_no, source_order_no);

-- 3 租户默认值（可以重复执行）
ALTER TABLE n_member.mbr_brand_audience_snapshot ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_member_source ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_member_tag ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_reach_log ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_reach_task ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_segment ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_setting ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_store_profile ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mbr_tag ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mkt_attribution ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.mkt_attribution_rule ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_brand_cost_source ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_command_dedup ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_enrollment ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_group ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_group_member ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.pmt_preset_template ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.rvw_appeal ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.rvw_review ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE n_member.rvw_review_like ALTER COLUMN tenant_no SET DEFAULT 'MAIN';

-- 4 补列：第 1 步看到已经有就跳过。.61 两列都有，不要跑，所以默认注释掉。
-- ALTER TABLE n_member.ent_issue_batch ADD COLUMN audience_snapshot json NULL COMMENT '定向发放当时的受众条件快照';
-- ALTER TABLE n_member.pmt_activity_scope ADD COLUMN rule_snapshot json NULL COMMENT '发布当时的人群规则快照，仅 AUDIENCE 维度有值';

-- 5 执行后核对（只读）：第 1 步的前两条重跑，键都在；下面这条只应剩代码不用的表（ent_code_token、mbr_organization、pmt_topic_goods）。
SELECT table_name FROM information_schema.columns
WHERE table_schema = 'n_member' AND column_name = 'tenant_no' AND is_nullable = 'NO' AND column_default IS NULL
ORDER BY table_name;
