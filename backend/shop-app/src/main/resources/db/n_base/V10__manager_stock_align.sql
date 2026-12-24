-- 店长模板加 biz:stock、biz:stock:align（TDD-店长门店可售量对齐）。库：n_base，MySQL 9。
--
-- 顺序：认识这个码的新包上线、28-stock-align-perm.sql 登记功能点之后，再跑这份。
--   角色分配会核对「模板里的码都可用」，提前发布会让店长从可分配角色里消失。
-- 前置：25-shared-roles.sql 已装。发布触发器会把新版投影到 @SYSTEM 店长；24 号的建主体触发器须已被 25 号移除，
--   它只认店长原来的两个码。
-- 已发布的版本不可改，所以复制当前版另发一版。运营端留着未发布的店长草稿时整份不生效，改由运营在草稿里加码后发布。
-- 重跑不改变结果。主体自己的店长副本不动，由店主接受模板更新。

START TRANSACTION;
SET @base_rev = NULL, @next_rev = NULL;
SELECT t.published_rev INTO @base_rev FROM mch_role_template t
WHERE t.tenant_no='MAIN' AND t.template_code='MANAGER' AND t.published_rev IS NOT NULL AND t.draft_rev IS NULL
  AND (SELECT COUNT(*) FROM mch_role_template_point p WHERE p.tenant_no='MAIN' AND p.template_code='MANAGER'
       AND p.rev=t.published_rev AND p.perm_code IN ('biz:stock','biz:stock:align')) < 2
FOR UPDATE;
SELECT MAX(rev)+1 INTO @next_rev FROM mch_role_template_rev WHERE tenant_no='MAIN' AND template_code='MANAGER';

INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
SELECT tenant_no,template_code,@next_rev,display_name,description,applicability,NOW(3),'SYS:V10'
FROM mch_role_template_rev WHERE tenant_no='MAIN' AND template_code='MANAGER' AND rev=@base_rev;

INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT tenant_no,template_code,@next_rev,perm_code
FROM mch_role_template_point WHERE tenant_no='MAIN' AND template_code='MANAGER' AND rev=@base_rev
UNION SELECT 'MAIN','MANAGER',@next_rev,'biz:stock' FROM DUAL WHERE @base_rev IS NOT NULL
UNION SELECT 'MAIN','MANAGER',@next_rev,'biz:stock:align' FROM DUAL WHERE @base_rev IS NOT NULL;

UPDATE mch_role_template SET published_rev=@next_rev,lock_version=lock_version+1,updated_by='SYS:V10'
WHERE tenant_no='MAIN' AND template_code='MANAGER' AND @base_rev IS NOT NULL;
COMMIT;

SELECT t.published_rev,t.draft_rev,GROUP_CONCAT(p.perm_code ORDER BY p.perm_code) AS manager_perms
FROM mch_role_template t JOIN mch_role_template_point p
  ON p.tenant_no=t.tenant_no AND p.template_code=t.template_code AND p.rev=t.published_rev
WHERE t.tenant_no='MAIN' AND t.template_code='MANAGER' GROUP BY t.published_rev,t.draft_rev;
