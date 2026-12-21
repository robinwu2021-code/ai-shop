-- 60：券模板（TDD-券迁移 P0 + P1）上线前核对 .61 n_member 的三张表。只有 SELECT，不改任何东西；执行前仍需用户批准。
-- 为什么：P1 的代码读写 ent_template、pmt_quota（target_type=TEMPLATE）、pmt_activity_scope（owner_type=ENT_TEMPLATE），
--         仓库里没有 .61 这三张表的实际列清单。缺列、列太窄、约束不放行 TEMPLATE，上线后都是 500。
-- 三段都没有输出 = 可以直接上代码；有输出就按输出另写补齐脚本，送审后再执行。

-- 1. 缺的表或列
SELECT '缺列' AS issue, need.t AS table_name, need.c AS column_name
FROM (
    SELECT 'ent_template' AS t, j.c FROM JSON_TABLE('["id","tenant_no","template_no","version_no","status","effective_from","effective_to","issue_paused","kind","entity_no","title","funder","currency","benefit_mode","benefit_value","benefit_cap_minor","benefit_ref","min_amount_minor","min_qty","usage_model","total_units","validity_mode","valid_from","valid_until","valid_days","start_basis","period_basis","market_zone","allowed_issue_modes","redeem_mode","policy_snapshot","review_status","published_by","published_at","archived_at","created_at","created_by","updated_at","updated_by","version","deleted"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'pmt_quota', j.c FROM JSON_TABLE('["id","tenant_no","quota_no","target_type","target_no","quota_dimension","activity_no","user_no","currency","quota_limit","quota_held","quota_used","budget_limit_minor","budget_held_minor","budget_used_minor","per_user_limit","created_at","created_by","updated_at","updated_by","version","deleted"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
    UNION ALL
    SELECT 'pmt_activity_scope', j.c FROM JSON_TABLE('["id","tenant_no","owner_type","owner_no","version_no","activity_version_no","scope_dimension","included","sort_no","rule_snapshot","scope_kind","ref_no","created_at","created_by","updated_at","updated_by","version","deleted"]', '$[*]' COLUMNS (c VARCHAR(64) PATH '$')) j
) need
LEFT JOIN information_schema.columns have
       ON have.table_schema = 'n_member' AND BINARY have.table_name = BINARY need.t
      AND BINARY have.column_name = BINARY need.c
WHERE have.column_name IS NULL;

-- 2. 代码不写、又不允许为空且没有缺省值的列（插入会失败）；券模板额度不写 activity_no
SELECT '必填列代码不写' AS issue, table_name, column_name, column_type
FROM information_schema.columns
WHERE table_schema = 'n_member' AND is_nullable = 'NO' AND column_default IS NULL AND extra NOT LIKE '%auto_increment%'
  AND ((table_name = 'ent_template' AND column_name IN ('store_no','issuer_no','activity_no','management_no','brand_no',
            'cost_rule_version_no','cost_bearing','cost_ratio_bp','paid_amount_minor','bonus_amount_minor','daily_units',
            'redemption_scope','review_no','current_version_no','draft_snapshot','benefit_cap_minor','benefit_ref',
            'min_amount_minor','min_qty','valid_from','valid_until','valid_days','effective_to','archived_at'))
    OR (table_name = 'pmt_quota' AND column_name IN ('activity_no','store_no','period_key','service_day','quota_limit',
            'budget_limit_minor','outstanding_minor','max_paid_minor','max_bonus_minor','max_bonus_bps','require_review','enabled'))
    OR (table_name = 'pmt_activity_scope' AND column_name IN ('activity_no','enrollment_no','entity_no','rule_snapshot',
            'audience_fact_ref','activity_version_no')));

-- 3. 额度表上可能不放行 TEMPLATE 的约束、ent_template 上按模板号唯一的旧键（每版一行会撞）：有输出就要人看
SELECT '看约束' AS issue, tc.table_name, cc.constraint_name AS name, cc.check_clause AS detail
FROM information_schema.check_constraints cc
JOIN information_schema.table_constraints tc
  ON tc.constraint_schema = cc.constraint_schema AND tc.constraint_name = cc.constraint_name
WHERE cc.constraint_schema = 'n_member' AND tc.table_name = 'pmt_quota' AND cc.check_clause LIKE '%target_type%'
UNION ALL
SELECT '看唯一键', table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index)
FROM information_schema.statistics
WHERE table_schema = 'n_member' AND table_name = 'ent_template' AND non_unique = 0 AND index_name <> 'PRIMARY'
GROUP BY table_name, index_name
HAVING SUM(column_name = 'version_no') = 0;
