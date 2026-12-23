-- 餐饮服务员、餐饮收银员两个角色模板（TDD-餐饮角色权限与待授权入桌）。库：n_base，MySQL 9，V7 之后执行一次。
-- 先写草稿再发布：装了 25-shared-roles.sql 时，发布触发器会投影出共享内置角色，商家不用另外领取。
-- 服务员能收刷卡与扫码（先付不付清不进厨房），不收现金，所以没有 pay:cash:receive。
-- 运营端已建同码模板时不动它；整份重跑不改变结果。

INSERT INTO mch_role_template(tenant_no,template_code,category,sort_no,availability,audience,published_rev,draft_rev,updated_by)
SELECT 'MAIN',v.code,'BUSINESS',v.sort_no,'CLOSED','ALL',NULL,1,'SYS:V8'
FROM (SELECT 'FNB_WAITER' AS code,82 AS sort_no UNION ALL SELECT 'FNB_CASHIER' AS code,84 AS sort_no) v
WHERE NOT EXISTS (SELECT 1 FROM mch_role_template t WHERE t.tenant_no='MAIN' AND t.template_code=v.code);

INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
SELECT 'MAIN',v.code,1,v.name,v.description,JSON_OBJECT('industry','FOOD'),NOW(3),'SYS:V8'
FROM (SELECT 'FNB_WAITER' AS code,'餐饮服务员' AS name,'开台、点菜、上菜、确认入桌、申请退菜、收刷卡与扫码' AS description
      UNION ALL SELECT 'FNB_CASHIER' AS code,'餐饮收银员' AS name,'开单、结账、收款、交班' AS description) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V8' AND t.published_rev IS NULL;

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT 'MAIN',v.code,1,v.perm
FROM (SELECT 'FNB_WAITER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'biz:verify' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'biz:receive' AS perm
      UNION ALL SELECT 'FNB_WAITER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:order:view' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:receive' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:verify' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'biz:order:create' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'mch:pay:collect' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'pay:cash:receive' AS perm
      UNION ALL SELECT 'FNB_CASHIER' AS code,'pos:shift:own' AS perm) v
JOIN mch_role_template t ON t.tenant_no='MAIN' AND t.template_code=v.code
WHERE t.updated_by='SYS:V8' AND t.published_rev IS NULL;

UPDATE mch_role_template SET published_rev=1,draft_rev=NULL,availability='OPEN'
WHERE tenant_no='MAIN' AND updated_by='SYS:V8' AND published_rev IS NULL;
