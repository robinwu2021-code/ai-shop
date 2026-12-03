-- 商家活动的商品、人群、组合规则按发布版本冻结（TDD-会员营销库收敛 P6-R2，2026-12-03 用户确认「按版本存」）。
-- 新库设计没有 pmt_activity_goods / pmt_activity_audience / pmt_activity_rule：范围并入 pmt_activity_scope
-- （owner_type=ACTIVITY + 版本号），规则集收进 pmt_activity_version.rule_snapshot（schema_version=0）。
-- 本迁移只做 expand：放宽版本表的时段与币种列（商家活动的时段、限量以主表为准，版本行留空，与字段/07 一致），
-- 再把每个还没有版本的商家活动按旧三张表回填为第 1 版并写 current_version_no。旧表不删，contract 另做。

ALTER TABLE pmt_activity_version
    MODIFY COLUMN currency VARCHAR(8) NULL COMMENT '预算与储值币种；商家活动为空',
    MODIFY COLUMN schedule_type VARCHAR(24) NULL COMMENT 'ONE_OFF/ALWAYS_ON/RECURRING；商家活动以主表为准、此处为空',
    MODIFY COLUMN starts_at DATETIME(3) NULL COMMENT 'UTC开始；商家活动为空',
    MODIFY COLUMN market_zone VARCHAR(64) NULL COMMENT '市场时区；商家活动为空';

-- 版本号确定性生成：AVL + 活动号，便于核对与重放
INSERT INTO pmt_activity_version
    (tenant_no, version_no, activity_no, version_index, schema_version, rule_snapshot, rule_hash,
     published_by, published_at, version, deleted, created_at, updated_at, created_by, updated_by)
SELECT a.tenant_no, CONCAT('AVL', a.activity_no), a.activity_no, 1, 0,
       r.snapshot, SHA2(CAST(r.snapshot AS CHAR), 256),
       'V732', CURRENT_TIMESTAMP(3), 0, 0, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3), 'V732', 'V732'
FROM pmt_activity a
JOIN (SELECT a2.activity_no,
             COALESCE((SELECT JSON_ARRAYAGG(JSON_OBJECT('kind', x.kind, 'seq', x.seq, 'ruleType', x.rule_type,
                                                        'params', x.params))
                       FROM pmt_activity_rule x WHERE x.activity_no = a2.activity_no AND x.deleted = 0),
                      JSON_ARRAY()) AS snapshot
      FROM pmt_activity a2) r ON r.activity_no = a.activity_no
WHERE a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

INSERT INTO pmt_activity_scope
    (tenant_no, owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no, included, sort_no,
     rule_snapshot, version, deleted, created_at, updated_at, created_by, updated_by)
SELECT a.tenant_no, 'ACTIVITY', a.activity_no, CONCAT('AVL', a.activity_no), 'TARGET', g.scope_type, g.ref_no, 1,
       ROW_NUMBER() OVER (PARTITION BY g.activity_no ORDER BY g.id) - 1,
       NULL, 0, 0, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3), 'V732', 'V732'
FROM pmt_activity_goods g
JOIN pmt_activity a ON a.activity_no = g.activity_no
WHERE g.deleted = 0 AND a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

-- 人群快照：P3-a 之后是「人群号@版本号」引用（编码成 JSON 字符串），更早的内嵌条件 JSON 原样存
INSERT INTO pmt_activity_scope
    (tenant_no, owner_type, owner_no, version_no, scope_dimension, scope_kind, ref_no, included, sort_no,
     rule_snapshot, version, deleted, created_at, updated_at, created_by, updated_by)
SELECT a.tenant_no, 'ACTIVITY', a.activity_no, CONCAT('AVL', a.activity_no), 'AUDIENCE', u.audience_type,
       u.audience_value, 1, ROW_NUMBER() OVER (PARTITION BY u.activity_no ORDER BY u.id) - 1,
       CASE WHEN u.audience_type <> 'SEGMENT' OR u.rule_snapshot IS NULL THEN NULL
            WHEN LEFT(TRIM(u.rule_snapshot), 1) IN ('{', '[') THEN CAST(u.rule_snapshot AS JSON)
            ELSE JSON_QUOTE(u.rule_snapshot) END,
       0, 0, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3), 'V732', 'V732'
FROM pmt_activity_audience u
JOIN pmt_activity a ON a.activity_no = u.activity_no
WHERE u.deleted = 0 AND a.draft_snapshot IS NULL AND a.current_version_no IS NULL AND a.deleted = 0;

UPDATE pmt_activity
SET current_version_no = CONCAT('AVL', activity_no)
WHERE draft_snapshot IS NULL AND current_version_no IS NULL AND deleted = 0;
