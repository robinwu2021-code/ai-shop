-- n_base · 退回 29 号与 V12（TDD-店长预约权限）。可重复执行；只跑过其中一份也能用。
-- 模板不改回旧版本号，而是复制当前版、去掉预约两项另发一版：V10 若在 V12 之后跑过，直接改回会连库存两项一起退掉，
-- 而且运营端下次存草稿用「当前版 + 1」，会撞上已有的版本。
-- 运营端留着未发布的店长草稿时模板部分不生效，先处理草稿。
-- 不收回：29 号之前就有的预约两项（created_by 不是 SYS:booking_perm）、店主已经接受更新的副本、功能点登记。

START TRANSACTION;
UPDATE mch_role r SET r.version=r.version+1,r.updated_by='SYS:booking_perm',r.updated_at=NOW()
WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code='MANAGER'
  AND EXISTS (SELECT 1 FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*' AND p.role_code='MANAGER'
              AND p.perm_code IN ('biz:booking:view','biz:booking:manage') AND p.created_by='SYS:booking_perm');
DELETE FROM mch_role_point WHERE tenant_no='MAIN' AND entity_no='*' AND role_code='MANAGER'
  AND perm_code IN ('biz:booking:view','biz:booking:manage') AND created_by='SYS:booking_perm';

SET @base_rev = NULL, @next_rev = NULL;
SELECT t.published_rev INTO @base_rev FROM mch_role_template t
WHERE t.tenant_no='MAIN' AND t.template_code='MANAGER' AND t.published_rev IS NOT NULL AND t.draft_rev IS NULL
  AND EXISTS (SELECT 1 FROM mch_role_template_point p WHERE p.tenant_no='MAIN' AND p.template_code='MANAGER'
              AND p.rev=t.published_rev AND p.perm_code IN ('biz:booking:view','biz:booking:manage'))
FOR UPDATE;
SELECT MAX(rev)+1 INTO @next_rev FROM mch_role_template_rev WHERE tenant_no='MAIN' AND template_code='MANAGER';
INSERT INTO mch_role_template_rev(tenant_no,template_code,rev,display_name,description,applicability,published_at,created_by)
SELECT tenant_no,template_code,@next_rev,display_name,description,applicability,NOW(3),'SYS:V12-undo'
FROM mch_role_template_rev WHERE tenant_no='MAIN' AND template_code='MANAGER' AND rev=@base_rev;
INSERT INTO mch_role_template_point(tenant_no,template_code,rev,perm_code)
SELECT tenant_no,template_code,@next_rev,perm_code
FROM mch_role_template_point WHERE tenant_no='MAIN' AND template_code='MANAGER' AND rev=@base_rev
  AND perm_code NOT IN ('biz:booking:view','biz:booking:manage');
UPDATE mch_role_template SET published_rev=@next_rev,lock_version=lock_version+1,updated_by='SYS:V12-undo'
WHERE tenant_no='MAIN' AND template_code='MANAGER' AND @base_rev IS NOT NULL;
COMMIT;
