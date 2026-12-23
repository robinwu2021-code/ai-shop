-- 范围会员两张旧表退役（库-08，依据见 docs/technical/TDD-会员模型合并-范围会员并入.md §2.8）
--
-- 【人工执行，有删表，删了只能从备份恢复】不在任何自动跑的迁移目录里，也不要整份丢给 mysql 跑：
-- 第 1 段看完、第 2 段备份核完、得到确认，再把第 3 段的注释去掉执行。执行账号要有 DROP 权限（root）。
--
-- 范围 2 张：
--   mbr_scope_member       品牌、门店范围的会员，已由 db/n_member/V5 并进 mbr_member
--   mbr_scope_legacy_link  主体会员号与范围会员号的对照，不搬：两边都在 mbr_member 里，按人档号就能对上
-- 在会员营销库里执行（先 USE n_member）。旧正式主库 ai_shop_ume 只当只读来源，不在这里删。
--
-- 先决（缺一条就停）：
--   1. n_member 的 V5 已执行成功。
--   2. 连这个库的所有实例都已换上含 V5 那个提交的包，并观察满一个发版周期：旧包在这两张表存在时会继续往里写。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 两张表在不在。都不在就不用往下做（2026-12-03 对账时现场的 n_member 里就没有）
SELECT table_name, table_rows FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('mbr_scope_member', 'mbr_scope_legacy_link');

-- 1.2 准确行数，记下来给第 2 段核对
SELECT (SELECT COUNT(*) FROM mbr_scope_member) AS scope_rows, (SELECT COUNT(*) FROM mbr_scope_legacy_link) AS link_rows;

-- 1.3 没搬到 mbr_member 的范围会员，应当没有结果。有就是 V5 之后旧包又写了行：把它们补进 mbr_member 再继续
SELECT o.id, o.tenant_no, o.scope_member_no, o.scope_type, o.scope_no, o.customer_no, o.status, o.created_at
FROM mbr_scope_member o
WHERE NOT EXISTS (SELECT 1 FROM mbr_member m WHERE m.scope_type <> 'ENTITY'
    AND CAST(m.tenant_no AS BINARY(256)) = CAST(o.tenant_no AS BINARY(256))
    AND CAST(m.scope_type AS BINARY(256)) = CAST(o.scope_type AS BINARY(256))
    AND CAST(m.scope_no AS BINARY(256)) = CAST(o.scope_no AS BINARY(256))
    AND CAST(m.person_no AS BINARY(256)) = CAST(o.customer_no AS BINARY(256)));

-- 1.4 对照里两个号不是同一个人的，应当没有结果。有就停下来问：这层关系删表之后推不出来
SELECT l.id, l.legacy_member_no, l.scope_member_no, l.status, e.person_no AS entity_person, o.customer_no AS scope_person
FROM mbr_scope_legacy_link l
LEFT JOIN mbr_member e ON e.scope_type = 'ENTITY'
    AND CAST(e.member_no AS BINARY(256)) = CAST(l.legacy_member_no AS BINARY(256))
LEFT JOIN mbr_scope_member o ON o.tenant_no = l.tenant_no AND o.scope_member_no = l.scope_member_no
WHERE e.id IS NULL OR o.id IS NULL
    OR CAST(e.person_no AS BINARY(256)) <> CAST(o.customer_no AS BINARY(256));

-- 1.5 别的对象还在引用它们吗：外键、视图、触发器、存储过程。都应当没有结果
SELECT 'FK' AS kind, table_name AS name FROM information_schema.key_column_usage
WHERE referenced_table_schema = DATABASE() AND referenced_table_name IN ('mbr_scope_member', 'mbr_scope_legacy_link')
UNION ALL
SELECT 'VIEW', table_name FROM information_schema.views
WHERE table_schema = DATABASE() AND view_definition REGEXP 'mbr_scope_member|mbr_scope_legacy_link'
UNION ALL
SELECT 'TRIGGER', trigger_name FROM information_schema.triggers
WHERE trigger_schema = DATABASE() AND action_statement REGEXP 'mbr_scope_member|mbr_scope_legacy_link'
UNION ALL
SELECT 'ROUTINE', routine_name FROM information_schema.routines
WHERE routine_schema = DATABASE() AND routine_definition REGEXP 'mbr_scope_member|mbr_scope_legacy_link';

-- ---------------------------------------------------------------- 2 备份（在 shell 里跑，不是 SQL）
-- 0 行也要备份，留住结构。
--   mysqldump --single-transaction --triggers --skip-extended-insert n_member mbr_scope_member mbr_scope_legacy_link > n_member-member-scope-<时间>.sql
-- 核对：CREATE TABLE 条数 = 2，INSERT INTO 条数 = 1.2 两个数之和。对不上不许往下走。
--   grep -c '^CREATE TABLE' <文件>； grep -c '^INSERT INTO' <文件>； shasum -a 256 <文件>

-- ---------------------------------------------------------------- 3 删表（默认注释掉；备份核过、得到确认再放开）
-- DROP TABLE mbr_scope_legacy_link, mbr_scope_member;

-- ---------------------------------------------------------------- 4 删后核对
-- 重跑 1.1，应当没有结果。再看应用日志一小时，不应出现这两张表的 doesn't exist。
-- 回退：用第 2 段的备份文件导回。
