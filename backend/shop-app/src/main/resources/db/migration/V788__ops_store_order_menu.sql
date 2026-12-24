-- 运营端「门店订单」「终端收款」「异常收款」三个只读页的菜单功能点（TDD-运营端门店订单与异常收款页面）。
-- 接口早已有（/ops/store-orders、/ops/store-order/detail、/ops/terminal-payments、/ops/abnormal-payments），权限码沿用 pay:order:view，不新增码。
-- 授权：超管，以及已经持有任一 pay:order:view 功能点的角色（按 sys_role_point 实际数据）—— 这些角色本来就调得通接口，只是没有入口。
-- 只新增行、不带 DDL、可重复执行。

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS','OPS_FINANCE','门店订单','门店订单','/store-orders',
       'pay:order:view','pay:order:view','IMPLEMENTED',1,'P-4.1','MENU','MENU',142,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='OPS_FINANCE__STORE_ORDERS');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT 'SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS','OPS',NOW(),NOW() FROM DUAL
WHERE EXISTS (SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS (SELECT 1 FROM sys_role_point WHERE role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS' AND end_code='OPS');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.role_code,'OPS_FINANCE__STORE_ORDERS',rp.end_code,NOW(),NOW()
FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
WHERE fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS' AND x.end_code=rp.end_code);

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL','OPS_FINANCE','终端收款','门店订单','/store-orders?tab=terminal',
       'pay:order:view','pay:order:view','IMPLEMENTED',1,'P-4.2','MENU','MENU',144,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT 'SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL','OPS',NOW(),NOW() FROM DUAL
WHERE EXISTS (SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS (SELECT 1 FROM sys_role_point WHERE role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL' AND end_code='OPS');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.role_code,'OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL',rp.end_code,NOW(),NOW()
FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
WHERE fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL' AND x.end_code=rp.end_code);

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL','OPS_FINANCE','异常收款','门店订单','/store-orders?tab=abnormal',
       'pay:order:view','pay:order:view','IMPLEMENTED',1,'P-4.2','MENU','MENU',146,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT 'SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL','OPS',NOW(),NOW() FROM DUAL
WHERE EXISTS (SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS (SELECT 1 FROM sys_role_point WHERE role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL' AND end_code='OPS');

INSERT INTO sys_role_point (role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.role_code,'OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL',rp.end_code,NOW(),NOW()
FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
WHERE fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL' AND x.end_code=rp.end_code);
