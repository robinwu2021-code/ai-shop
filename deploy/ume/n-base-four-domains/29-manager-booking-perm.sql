-- n_base · 店长可看、可管预约：共享预置店长补 biz:booking:view、biz:booking:manage（TDD-店长预约权限）
--
-- 何时跑：05、18 号之后，不用等换包（这两个码旧包就认得）。须用户批准后执行，先备份 mch_role、mch_role_point。可重复执行。
-- 只动共享预置店长（entity_no='*'），已经有这两项的不变。用它的是没有登记在 mch_role_local 里的主体。
-- 角色模板与由它投影的 @SYSTEM 店长另跑 db/n_base/V12__manager_booking_perms.sql；那份现在还不能跑，见它的文件头。
-- 主体自己的店长副本、自建角色不动：由店主在角色页勾上，或接受模板更新。
--
-- 回退：29-manager-booking-perm-rollback.sql。

START TRANSACTION;

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT v.code,'BIZ_ROLE_PERMS',v.label,v.code,'IMPLEMENTED',0,'NONE','ACTION',v.seq,'MAIN',NOW(),NOW()
FROM (SELECT 'biz:booking:view' code,'查看预约' label,270 seq
      UNION ALL SELECT 'biz:booking:manage','创建、调整及取消预约',280) v
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point f WHERE f.point_code=v.code);

-- 权限按角色版本缓存，明细与版本要在同一事务里变
UPDATE mch_role r SET r.version=r.version+1,r.updated_by='SYS:booking_perm',r.updated_at=NOW()
WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code='MANAGER' AND r.builtin=1 AND r.deleted=0
  AND (SELECT COUNT(*) FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*'
       AND p.role_code='MANAGER' AND p.perm_code IN ('biz:booking:view','biz:booking:manage')) < 2;

INSERT INTO mch_role_point (tenant_no,entity_no,role_code,perm_code,granted_at,created_by,updated_by)
SELECT 'MAIN','*','MANAGER',c.perm_code,NOW(3),'SYS:booking_perm','SYS:booking_perm'
FROM mch_role r JOIN (SELECT 'biz:booking:view' perm_code UNION ALL SELECT 'biz:booking:manage') c
WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code='MANAGER' AND r.builtin=1 AND r.deleted=0
  AND NOT EXISTS (SELECT 1 FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*'
                  AND p.role_code='MANAGER' AND p.perm_code=c.perm_code);

COMMIT;
