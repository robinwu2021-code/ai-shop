-- n_base · 手持 POS 统一登录与角色权限：存量库补权限点与预置角色（15 号执行方案 §2.4、§2.5；TDD-POS统一登录与角色权限 S-1）
--
-- 为什么另起一份、不改 05：05 的 sha256 钉在 run-window.sh 里（12-02 窗口已执行）；且 05 只给「一个码都没有」的预置角色补种，已有码的预置角色它不动；
-- 这次要给已在跑的预置角色加码、给店员去掉 biz:stock（D-4），只能单独写。
--
-- 何时跑：新版本 ai-shop 启动之前或之后都可以（判权实时读 mch_role_point，旧包不认识 pos:* 也无害）。库为 n_base。
-- 只动预置角色（entity_no='*'）；商家自建角色不动。可重复执行。
-- 须用户批准后执行（生产种子）。
--
-- 跑前看一眼（只读）：
--   SELECT role_code, perm_code FROM mch_role_point WHERE entity_no='*' AND role_code IN ('MANAGER','CLERK') ORDER BY 1,2;
--   SELECT point_code FROM sys_function_point WHERE point_code LIKE 'pos:%';
--
-- 回退：
--   DELETE FROM mch_role_point WHERE entity_no='*' AND created_by='SYS:pos_unified_auth';
--   INSERT INTO mch_role_point (tenant_no, entity_no, role_code, perm_code, granted_at, created_by, updated_by)
--     SELECT 'MAIN','*','CLERK','biz:stock',NOW(3),'SYS:pos_unified_auth_rollback','SYS:pos_unified_auth_rollback' FROM DUAL
--      WHERE NOT EXISTS (SELECT 1 FROM mch_role_point WHERE entity_no='*' AND role_code='CLERK' AND perm_code='biz:stock');
--   （功能点留着无害：/biz/role-perms 只是多几项可勾选）

START TRANSACTION;

INSERT INTO sys_function_point (point_code, function_code, name, perm_code, backend_status, ui_ready, ui_kind, point_type, sort,
                                tenant_no, created_at, updated_at)
SELECT p.point_code, 'BIZ_ROLE_PERMS', p.name, p.point_code, 'IMPLEMENTED', 1, 'INLINE', 'ACTION', p.sort, 'MAIN', NOW(), NOW()
  FROM (SELECT 'pos:shift:own' AS point_code, '开班、交自己的班' AS name, 680 AS sort
        UNION ALL SELECT 'pos:shift:others' AS point_code, '看别人的班次' AS name, 690 AS sort
        UNION ALL SELECT 'pos:shift:dayend' AS point_code, '日结' AS name, 700 AS sort
        UNION ALL SELECT 'pos:cash:drawer' AS point_code, '开钱箱（不收款）' AS name, 710 AS sort
        UNION ALL SELECT 'pos:cash:out' AS point_code, '从钱箱取出现金、现金进出' AS name, 720 AS sort
        UNION ALL SELECT 'pos:refund:noreceipt' AS point_code, '无单据退货' AS name, 730 AS sort
        UNION ALL SELECT 'pos:dine:void' AS point_code, '退菜（餐饮）' AS name, 740 AS sort
        UNION ALL SELECT 'pos:dine:gift' AS point_code, '赠送（餐饮）' AS name, 750 AS sort
        UNION ALL SELECT 'pos:dine:merge' AS point_code, '并台拆单（餐饮）' AS name, 760 AS sort
        UNION ALL SELECT 'pos:terminal:activate' AS point_code, '启用刷卡终端' AS name, 770 AS sort
        UNION ALL SELECT 'pos:device' AS point_code, '装置管理' AS name, 780 AS sort
        UNION ALL SELECT 'pos:device:update' AS point_code, '装置软件更新' AS name, 790 AS sort
        UNION ALL SELECT 'pos:offline:large' AS point_code, '离线大额收款' AS name, 800 AS sort
        -- 19 号方案 §15.3（V755）：店长重发门店型员工临时密码
        UNION ALL SELECT 'biz:staff:pwd-reset' AS point_code, '重发员工临时密码' AS name, 810 AS sort) p
 WHERE EXISTS (SELECT 1 FROM sys_function f WHERE f.end_code = 'BIZ' AND f.function_code = 'BIZ_ROLE_PERMS')
   AND NOT EXISTS (SELECT 1 FROM sys_function_point x WHERE x.point_code = p.point_code);

INSERT INTO mch_role_point (tenant_no, entity_no, role_code, perm_code, granted_at, created_by, updated_by)
SELECT 'MAIN', '*', p.role_code, p.perm_code, NOW(3), 'SYS:pos_unified_auth', 'SYS:pos_unified_auth'
  FROM (SELECT 'MANAGER' AS role_code, 'mch:pay:refund' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'mch:pay:statement' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pay:cash:receive' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:shift:own' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:shift:others' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:shift:dayend' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:cash:drawer' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:cash:out' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:refund:noreceipt' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:dine:void' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:dine:gift' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:dine:merge' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:terminal:activate' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:device' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:device:update' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'pos:offline:large' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:report:export' AS perm_code
        UNION ALL SELECT 'MANAGER' AS role_code, 'biz:staff:pwd-reset' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'pay:cash:receive' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'mch:pay:collect' AS perm_code
        UNION ALL SELECT 'CLERK' AS role_code, 'pos:shift:own' AS perm_code) p
 WHERE EXISTS (SELECT 1 FROM mch_role r WHERE r.entity_no = '*' AND r.role_code = p.role_code)
   AND NOT EXISTS (SELECT 1 FROM mch_role_point x WHERE x.entity_no = '*' AND x.role_code = p.role_code AND x.perm_code = p.perm_code);

DELETE FROM mch_role_point WHERE entity_no = '*' AND role_code = 'CLERK' AND perm_code = 'biz:stock';

COMMIT;
SELECT role_code, COUNT(*) AS perms FROM mch_role_point WHERE entity_no = '*' AND role_code IN ('MANAGER','CLERK') GROUP BY role_code;
