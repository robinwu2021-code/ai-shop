-- n_base · 店长可做门店可售量对齐：补 biz:stock、biz:stock:align（TDD-店长门店可售量对齐；功能点同 V787）
--
-- 何时跑：认识这个码的新包上线之后，18 号之后。须用户批准后执行，先备份 mch_role、mch_role_point。可重复执行。
-- 只动共享预置店长（entity_no='*'）。角色模板与由它投影的 @SYSTEM 店长另跑 db/n_base/V10__manager_stock_align.sql。
-- 主体自己的店长副本、自建角色不动：由店主在角色页勾上，或接受模板更新。
--
-- 回退：
--   DELETE FROM mch_role_point WHERE tenant_no='MAIN' AND entity_no='*' AND role_code='MANAGER'
--      AND perm_code IN ('biz:stock','biz:stock:align') AND created_by='SYS:stock_align';
--   UPDATE mch_role SET version=version+1 WHERE tenant_no='MAIN' AND entity_no='*' AND role_code='MANAGER';

START TRANSACTION;

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:stock:align','BIZ_ROLE_PERMS','盘点后对齐全店可售量','biz:stock:align','IMPLEMENTED',1,'INLINE','ACTION',850,'MAIN',NOW(),NOW()
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:stock:align');

-- 权限按角色版本缓存，明细与版本要在同一事务里变
UPDATE mch_role r SET r.version=r.version+1,r.updated_by='SYS:stock_align',r.updated_at=NOW()
WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code='MANAGER' AND r.builtin=1 AND r.deleted=0
  AND (SELECT COUNT(*) FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*'
       AND p.role_code='MANAGER' AND p.perm_code IN ('biz:stock','biz:stock:align')) < 2;

INSERT INTO mch_role_point (tenant_no,entity_no,role_code,perm_code,granted_at,created_by,updated_by)
SELECT 'MAIN','*','MANAGER',c.perm_code,NOW(3),'SYS:stock_align','SYS:stock_align'
FROM mch_role r JOIN (SELECT 'biz:stock' perm_code UNION ALL SELECT 'biz:stock:align') c
WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code='MANAGER' AND r.builtin=1 AND r.deleted=0
  AND NOT EXISTS (SELECT 1 FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*'
                  AND p.role_code='MANAGER' AND p.perm_code=c.perm_code);

COMMIT;
