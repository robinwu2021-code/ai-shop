-- 22：n_member 的商家活动回填第 1 版：组合规则进 pmt_activity_version，商品与人群进 pmt_activity_scope，主表写 current_version_no。
-- 依据：TDD-会员营销库收敛 P6-R2（2026-12-03 用户确认「按版本存」）；代码同批提交，对应 Flyway V732（本机与测试库）。
-- 原因：新库设计没有 pmt_activity_goods / _audience / _rule。81 上「保存商品」回读算限时价、商家「活动列表」
--       查 n_base 的这三张表，表不存在所以报 10500。新代码只按当前版本读 pmt_activity_scope / pmt_activity_version。
-- 现状（12-03 查）：n_member.pmt_activity 有 5 行商家活动（4 行 ENDED、1 行 PAUSED），draft_snapshot 与 current_version_no 都为空；
--       pmt_activity_version、pmt_activity_scope 都是 0 行。源数据在 ai_shop_ume：pmt_activity_goods 2 行、
--       pmt_activity_rule 4 行（两个组合活动各 2 行）、pmt_activity_audience 0 行。
-- 版本号确定性生成：AVL + 活动号（21 位，列宽 32）；没有旧行的活动也补一版空规则集 []，保证「有主表就有当前版本」。
-- 范围行的 rule_snapshot 在 n_member 是 TEXT，人群快照照搬（本批人群 0 行，该分支不会执行）。
-- 跨库比较统一用 utf8mb4_0900_ai_ci：ai_shop_ume 是 utf8mb4_unicode_520_ci，n_member 是 0900_ai_ci（12-03 首次执行在此报 1267，未写入）。
-- 只加不删；可重复执行（只处理 current_version_no 仍为空的商家活动）。
-- 回退：
--   UPDATE n_member.pmt_activity SET current_version_no=NULL WHERE current_version_no=CONCAT('AVL',activity_no);
--   DELETE FROM n_member.pmt_activity_scope WHERE created_by='seed-22';
--   DELETE FROM n_member.pmt_activity_version WHERE created_by='seed-22';

INSERT INTO `n_member`.`pmt_activity_version`
  (tenant_no, version_no, activity_no, version_index, schema_version, rule_snapshot, rule_hash,
   published_by, published_at, version, deleted, created_at, created_by, updated_at, updated_by)
SELECT a.tenant_no, CONCAT('AVL', a.activity_no), a.activity_no, 1, 0,
       r.snapshot, SHA2(CAST(r.snapshot AS CHAR), 256),
       'seed-22', CURRENT_TIMESTAMP(3), 0, 0, CURRENT_TIMESTAMP, 'seed-22', CURRENT_TIMESTAMP, 'seed-22'
FROM `n_member`.`pmt_activity` a
JOIN (SELECT a2.activity_no,
             COALESCE((SELECT JSON_ARRAYAGG(JSON_OBJECT('kind', x.kind, 'seq', x.seq, 'ruleType', x.rule_type,
                                                        'params', x.params))
                       FROM `ai_shop_ume`.`pmt_activity_rule` x
                       WHERE x.activity_no COLLATE utf8mb4_0900_ai_ci = a2.activity_no AND x.deleted = 0), JSON_ARRAY()) AS snapshot
      FROM `n_member`.`pmt_activity` a2) r ON r.activity_no = a.activity_no
WHERE a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

INSERT INTO `n_member`.`pmt_activity_scope`
  (tenant_no, owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no, included, sort_no,
   rule_snapshot, version, deleted, created_at, created_by, updated_at, updated_by)
SELECT a.tenant_no, 'ACTIVITY', a.activity_no, CONCAT('AVL', a.activity_no), 'TARGET', g.scope_type, g.ref_no, 1,
       ROW_NUMBER() OVER (PARTITION BY g.activity_no ORDER BY g.id) - 1,
       NULL, 0, 0, CURRENT_TIMESTAMP, 'seed-22', CURRENT_TIMESTAMP, 'seed-22'
FROM `ai_shop_ume`.`pmt_activity_goods` g
JOIN `n_member`.`pmt_activity` a ON a.activity_no = g.activity_no COLLATE utf8mb4_0900_ai_ci
WHERE g.deleted = 0 AND a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

INSERT INTO `n_member`.`pmt_activity_scope`
  (tenant_no, owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no, included, sort_no,
   rule_snapshot, version, deleted, created_at, created_by, updated_at, updated_by)
SELECT a.tenant_no, 'ACTIVITY', a.activity_no, CONCAT('AVL', a.activity_no), 'AUDIENCE', u.audience_type,
       u.audience_value, 1, ROW_NUMBER() OVER (PARTITION BY u.activity_no ORDER BY u.id) - 1,
       CASE WHEN u.audience_type <> 'SEGMENT' OR u.rule_snapshot IS NULL THEN NULL
            WHEN LEFT(TRIM(u.rule_snapshot), 1) IN ('{', '[') THEN u.rule_snapshot
            ELSE JSON_QUOTE(u.rule_snapshot) END,
       0, 0, CURRENT_TIMESTAMP, 'seed-22', CURRENT_TIMESTAMP, 'seed-22'
FROM `ai_shop_ume`.`pmt_activity_audience` u
JOIN `n_member`.`pmt_activity` a ON a.activity_no = u.activity_no COLLATE utf8mb4_0900_ai_ci
WHERE u.deleted = 0 AND a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

UPDATE `n_member`.`pmt_activity`
SET current_version_no = CONCAT('AVL', activity_no)
WHERE draft_snapshot IS NULL AND current_version_no IS NULL AND deleted = 0;

-- 核对：5 个活动都指向 AVL 版本；版本 5 行（两个组合活动规则各 2 条，其余 []）；范围 2 行（GOODS）
SELECT a.activity_no, a.status, a.current_version_no, v.schema_version, JSON_LENGTH(v.rule_snapshot) rules,
       (SELECT COUNT(*) FROM `n_member`.`pmt_activity_scope` s
         WHERE s.owner_type='ACTIVITY' AND s.owner_no=a.activity_no AND s.version_no=a.current_version_no) scopes
FROM `n_member`.`pmt_activity` a
LEFT JOIN `n_member`.`pmt_activity_version` v ON v.version_no = a.current_version_no
ORDER BY a.activity_no;
