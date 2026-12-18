-- 61：领券、发券、用券、核销（TDD-券迁移 P2～P4）上线前核对 .61 n_member 的六张表。
-- 只有 SELECT，不改任何东西；执行前仍需用户批准。模板、额度、范围三张表看 60。
-- 2026-12-17 已在 .61 只读跑过：第 1 段 ent_use_intent 缺七列，第 4 段缺三个索引，都由 62 补；同日执行 62 后重跑，四段都没有输出。
-- 其他输出都按实际情况另写补齐脚本，送审后再执行。

-- 1. 缺的表或列
SELECT '缺列' AS issue, need.t AS table_name, need.c AS column_name
FROM (
    SELECT 'ent_issue_batch' AS t, j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","batch_no","entity_no","template_version_no","issue_mode","activity_ref","segment_no","audience_fact_ref","audience_snapshot","planned_count","issued_count","skipped_count","failed_count","pending_count","skip_reasons","currency","max_exposure_minor","status","operator_no","issued_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_grant', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","grant_no","grant_type","batch_no","source_type","source_no","template_version_no","activity_no","user_no","entity_no","quantity","currency","operator_no","status","committed_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_instance', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","instance_no","template_version_no","grant_no","unit_index","user_no","entity_no","kind","status","total_units","remaining_units","reserved_units","order_no","effective_from","effective_until","activation_at","used_at","rule_snapshot","asset_seq"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_ledger', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","entry_no","instance_no","asset_seq","biz_type","biz_no","units_delta","reserved_delta","after_units","after_reserved","origin_entry_no","occurred_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_use_intent', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","operation_no","intent_type","source_type","source_no","user_no","entity_no","asset_kind","instance_no","period_key","units","currency","discount_minor","reversed_units","reversed_discount_minor","status","expires_at","committed_at","usage_no"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_usage', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","usage_no","usage_type","promo_type","instance_no","operation_no","origin_usage_no","user_no","entity_no","store_no","asset_kind","title","redeem_mode","units","amount_minor","currency","funder","source_order_no","operator_no","status","occurred_at","reverted_at","protocol"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
) need
LEFT JOIN information_schema.columns have
       ON have.table_schema = 'n_member' AND BINARY have.table_name = BINARY need.t
      AND BINARY have.column_name = BINARY need.c
WHERE have.column_name IS NULL;

-- 2. 代码不写、又不允许为空且没有缺省值的列（插入会失败）
SELECT '必填列代码不写' AS issue, have.table_name, have.column_name, have.column_type
FROM information_schema.columns have
LEFT JOIN (
    SELECT 'ent_issue_batch' AS t, j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","batch_no","entity_no","template_version_no","issue_mode","activity_ref","segment_no","audience_fact_ref","audience_snapshot","planned_count","issued_count","skipped_count","failed_count","pending_count","skip_reasons","currency","max_exposure_minor","status","operator_no","issued_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_grant', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","grant_no","grant_type","batch_no","source_type","source_no","template_version_no","activity_no","user_no","entity_no","quantity","currency","operator_no","status","committed_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_instance', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","instance_no","template_version_no","grant_no","unit_index","user_no","entity_no","kind","status","total_units","remaining_units","reserved_units","order_no","effective_from","effective_until","activation_at","used_at","rule_snapshot","asset_seq"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_ledger', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","entry_no","instance_no","asset_seq","biz_type","biz_no","units_delta","reserved_delta","after_units","after_reserved","origin_entry_no","occurred_at"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_use_intent', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","operation_no","intent_type","source_type","source_no","user_no","entity_no","asset_kind","instance_no","period_key","units","currency","discount_minor","reversed_units","reversed_discount_minor","status","expires_at","committed_at","usage_no"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'ent_usage', j.c FROM JSON_TABLE('["id","tenant_no","created_at","created_by","updated_at","updated_by","version","deleted","usage_no","usage_type","promo_type","instance_no","operation_no","origin_usage_no","user_no","entity_no","store_no","asset_kind","title","redeem_mode","units","amount_minor","currency","funder","source_order_no","operator_no","status","occurred_at","reverted_at","protocol"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
) need ON BINARY have.table_name = BINARY need.t AND BINARY have.column_name = BINARY need.c
WHERE have.table_schema = 'n_member' AND have.table_name IN ('ent_issue_batch', 'ent_grant', 'ent_instance', 'ent_ledger', 'ent_use_intent', 'ent_usage')
  AND have.is_nullable = 'NO' AND have.column_default IS NULL AND have.extra NOT LIKE '%auto_increment%'
  AND need.c IS NULL;

-- 3. 单号列窄于 32 位（请求键摘要、批次号就是 32 位）；以及所有 CHECK 约束、唯一键，有输出就要人看
SELECT '列太窄' AS issue, table_name, column_name AS name, column_type AS detail
FROM information_schema.columns
WHERE table_schema = 'n_member' AND table_name IN ('ent_issue_batch', 'ent_grant', 'ent_instance', 'ent_ledger', 'ent_use_intent', 'ent_usage')
  AND column_name LIKE '%\_no' AND character_maximum_length < 32
UNION ALL
SELECT '看约束', tc.table_name, cc.constraint_name, cc.check_clause
FROM information_schema.check_constraints cc
JOIN information_schema.table_constraints tc
  ON tc.constraint_schema = cc.constraint_schema AND tc.constraint_name = cc.constraint_name
WHERE cc.constraint_schema = 'n_member' AND tc.table_name IN ('ent_issue_batch', 'ent_grant', 'ent_instance', 'ent_ledger', 'ent_use_intent', 'ent_usage')
UNION ALL
SELECT '看唯一键', table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index)
FROM information_schema.statistics
WHERE table_schema = 'n_member' AND table_name IN ('ent_issue_batch', 'ent_grant', 'ent_instance', 'ent_ledger', 'ent_use_intent', 'ent_usage') AND non_unique = 0 AND index_name <> 'PRIMARY'
GROUP BY table_name, index_name;

-- 4. 缺的索引（62 会补）。没有第一条，每次发券、领券都会锁住整张额度表
SELECT '缺索引' AS issue, need.t AS table_name, need.cols
FROM (SELECT 'pmt_quota' AS t, 'tenant_no,target_type,target_no,quota_dimension,user_no' AS cols
      UNION ALL SELECT 'ent_use_intent', 'tenant_no,source_type,source_no'
      UNION ALL SELECT 'ent_use_intent', 'tenant_no,operation_no') need
WHERE NOT EXISTS (
    SELECT 1 FROM (
        SELECT table_name AS t, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
        FROM information_schema.statistics WHERE table_schema = 'n_member' GROUP BY table_name, index_name) have
    WHERE BINARY have.t = BINARY need.t AND BINARY have.cols = BINARY need.cols);
