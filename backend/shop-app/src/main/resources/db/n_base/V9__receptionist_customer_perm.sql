-- 「前台接待」模板加「顾客资料」（TDD-美业核心流程补齐）。库：n_base，MySQL 9，V7 之后执行一次。
-- 没有它，前台签得了到，但预约清单上看不到顾客，也开不了服务单。
-- 模板仍是草稿，发布由运营端决定；运营端已改过或发布过的不动，整份重跑不改变结果。

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT t.tenant_no,t.template_code,1,'biz:customer'
FROM mch_role_template t
WHERE t.tenant_no='MAIN' AND t.template_code='RECEPTIONIST' AND t.updated_by='SYS:V7'
  AND t.published_rev IS NULL AND t.draft_rev=1
  AND NOT EXISTS (SELECT 1 FROM mch_role_template_point p
                  WHERE p.tenant_no=t.tenant_no AND p.template_code=t.template_code AND p.rev=1
                    AND p.perm_code='biz:customer');
