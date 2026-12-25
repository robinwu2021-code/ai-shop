-- n_base · 「美业店长」（V12）执行前后的只读检查（TDD-店长预约权限 §3）。只有 SELECT；只出计数，不出商家和员工。须用户批准后才在线上跑。
START TRANSACTION READ ONLY;
-- 1 模板要的 18 个码：都应是 IMPLEMENTED 或 DONE、f_ok=1。少一个，门店就选不到「美业店长」；缺 biz:stock:align 是 28 号没跑。
--   打印三项还要应用开着 SHOP_PRINT_ENABLED，这里查不出来，要另外核对
SELECT '1 功能点' AS item,v.perm,p.backend_status,f.function_code IS NOT NULL AS f_ok
FROM (SELECT 'biz:booking:view' AS perm UNION ALL SELECT 'biz:booking:manage' UNION ALL SELECT 'biz:customer'
      UNION ALL SELECT 'biz:order:view' UNION ALL SELECT 'trade:checkout:prepare' UNION ALL SELECT 'mch:pay:collect'
      UNION ALL SELECT 'pay:cash:receive' UNION ALL SELECT 'pos:shift:own' UNION ALL SELECT 'pos:shift:others'
      UNION ALL SELECT 'biz:stock' UNION ALL SELECT 'biz:stock:align'
      UNION ALL SELECT 'biz:aftersale' UNION ALL SELECT 'biz:order:reprice' UNION ALL SELECT 'biz:store' UNION ALL SELECT 'biz:goods'
      UNION ALL SELECT 'biz:print:submit' UNION ALL SELECT 'biz:print:read' UNION ALL SELECT 'biz:print:reprint') v
LEFT JOIN sys_function_point p ON p.perm_code=v.perm AND p.deleted=0
LEFT JOIN sys_function f ON f.function_code=p.function_code AND f.end_code='BIZ' AND f.enabled=1 AND f.deleted=0;
-- 2 门店的经营类型：美业门店应是 SERVICE。填了别的或没填的，选不到「美业店长」
SELECT '2 经营类型' AS item,COALESCE(NULLIF(business_type_code,''),'(没填)') AS business_type,COUNT(*) AS stores
FROM mch_store WHERE deleted=0 GROUP BY business_type;
-- 3 同码或同名的角色：执行前应没有；执行后一行，published_rev=1、OPEN
SELECT '3 模板' AS item,t.template_code,t.availability,t.published_rev,t.draft_rev,t.updated_by
FROM mch_role_template t WHERE t.tenant_no='MAIN' AND t.template_code='BEAUTY_MANAGER';
SELECT '3 同名角色' AS item,entity_no='@SYSTEM' AS shared,COUNT(*) AS n
FROM mch_role WHERE tenant_no='MAIN' AND deleted=0 AND (name='美业店长' OR role_code='SYS_BEAUTY_MANAGER') GROUP BY shared;
-- 4 触发器：应有 mch_system_role_publish。没有的话先跑 25 号，否则模板不会变成可分配的角色
SELECT '4 触发器' AS item,trigger_name FROM information_schema.triggers
WHERE trigger_schema=DATABASE() AND trigger_name='mch_system_role_publish';
-- 5 服务业主体有几个还没登记在 mch_role_local：没登记的看不到任何平台模板，也就选不到
SELECT '5 主体' AS item,l.entity_no IS NOT NULL AS registered,COUNT(DISTINCT s.entity_no) AS entities
FROM mch_store s LEFT JOIN mch_role_local l ON l.tenant_no=s.tenant_no AND l.entity_no=s.entity_no
WHERE s.deleted=0 AND s.business_type_code='SERVICE' GROUP BY registered;
COMMIT;
