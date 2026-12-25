-- n_base · 店长预约权限执行前的只读检查（TDD-店长预约权限 §3）。只有 SELECT；只出计数，不出商家和员工。须用户批准后才在线上跑。
START TRANSACTION READ ONLY;
-- 1 功能点：应各 1 行、IMPLEMENTED、f_ok=1。没有行：29 号会补。别的状态：先停，跑 V12 会让店长从可分配角色里消失
SELECT '1 功能点' AS item,p.point_code,p.backend_status,p.deleted,f.function_code IS NOT NULL AS f_ok
FROM sys_function_point p LEFT JOIN sys_function f
  ON f.function_code=p.function_code AND f.end_code='BIZ' AND f.enabled=1 AND f.deleted=0
WHERE p.perm_code IN ('biz:booking:view','biz:booking:manage');
-- 2 模板现在到哪一版、有没有草稿（draft_rev 应为空）、有哪些码（看得出 V10 跑过没有）
SELECT '2 店长模板' AS item,t.availability,t.audience,t.published_rev,t.draft_rev,t.updated_by,
       GROUP_CONCAT(p.perm_code ORDER BY p.perm_code) AS perms
FROM mch_role_template t LEFT JOIN mch_role_template_point p
  ON p.tenant_no=t.tenant_no AND p.template_code=t.template_code AND p.rev=t.published_rev
WHERE t.tenant_no='MAIN' AND t.template_code='MANAGER'
GROUP BY t.availability,t.audience,t.published_rev,t.draft_rev,t.updated_by;
-- 3 两份共享店长现在的码：'*' 是旧的预置，'@SYSTEM' 是模板投影
SELECT '3 共享店长' AS item,r.entity_no,r.role_code,r.version,r.adopted_rev,
       GROUP_CONCAT(p.perm_code ORDER BY p.perm_code) AS perms
FROM mch_role r LEFT JOIN mch_role_point p
  ON p.tenant_no=r.tenant_no AND p.entity_no=r.entity_no AND p.role_code=r.role_code
WHERE r.tenant_no='MAIN' AND r.deleted=0
  AND ((r.entity_no='*' AND r.role_code='MANAGER') OR (r.entity_no='@SYSTEM' AND r.template_code='MANAGER'))
GROUP BY r.id,r.entity_no,r.role_code,r.version,r.adopted_rev;
-- 4 触发器：应有 mch_system_role_publish，没有 mch_core_roles_on_create
SELECT '4 触发器' AS item,trigger_name FROM information_schema.triggers
WHERE trigger_schema=DATABASE() AND trigger_name IN ('mch_system_role_publish','mch_core_roles_on_create');
-- 5 在用的店长授权各走哪一份：'*' 旧预置、'@SYSTEM' 新模板、副本；stores 是门店数
SELECT '5 谁在用' AS item,x.source,COUNT(DISTINCT x.actor_no) AS people,COUNT(DISTINCT x.store_no) AS stores
FROM (SELECT g.actor_no,s.store_no,
             CASE WHEN r.entity_no IN ('*','@SYSTEM') THEN r.entity_no ELSE '主体副本' END AS source
      FROM mch_grant g
      JOIN mch_store s ON s.tenant_no=g.tenant_no AND s.store_no=g.resource_no AND s.deleted=0
      JOIN mch_role r ON r.tenant_no=g.tenant_no AND r.role_code=g.role_code AND r.deleted=0
       AND (r.entity_no=s.entity_no OR r.entity_no='@SYSTEM' OR (r.entity_no='*'
         AND NOT EXISTS (SELECT 1 FROM mch_role_local l WHERE l.tenant_no=g.tenant_no AND l.entity_no=s.entity_no)
         AND NOT EXISTS (SELECT 1 FROM mch_role c WHERE c.tenant_no=g.tenant_no AND c.entity_no=s.entity_no
                         AND c.role_code=g.role_code AND c.deleted=0)))
      WHERE g.tenant_no='MAIN' AND g.grant_kind='ROLE' AND g.resource_type='STORE' AND g.status='ACTIVE' AND g.deleted=0
        AND (g.valid_from IS NULL OR g.valid_from<=NOW()) AND (g.valid_to IS NULL OR g.valid_to>NOW())
        AND (r.template_code='MANAGER' OR r.role_code='MANAGER')) x
GROUP BY x.source;
-- 6 主体自己的店长副本有几份、几份已经带预约两项
SELECT '6 主体副本' AS item,COUNT(*) AS copies,COALESCE(SUM(b.n=2),0) AS with_booking
FROM mch_role r JOIN LATERAL (SELECT COUNT(*) AS n FROM mch_role_point p WHERE p.tenant_no=r.tenant_no
  AND p.entity_no=r.entity_no AND p.role_code=r.role_code AND p.perm_code IN ('biz:booking:view','biz:booking:manage')) b
WHERE r.tenant_no='MAIN' AND r.deleted=0 AND r.entity_no NOT IN ('*','@SYSTEM')
  AND (r.template_code='MANAGER' OR r.role_code='MANAGER');
COMMIT;
