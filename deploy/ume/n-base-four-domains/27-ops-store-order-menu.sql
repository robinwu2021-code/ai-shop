-- n_base：运营端「门店订单」「终端收款」「异常收款」三个只读页的菜单功能点，等同 ai-shop 迁移 V788，按 n_base 现行表结构改写
--   （sys_function_point / sys_role_point 带 tenant_no；backend_status 用 DONE —— 同 v2-166-release/31-ops-terminal-register-verify-perms.sql）。
-- 依据：docs/technical/TDD-运营端门店订单与异常收款页面.md。接口早已有，权限码沿用 pay:order:view，不新增码。
-- 授权：超管，以及已经持有任一 pay:order:view 功能点的角色（按 sys_role_point 实际数据）。
-- 只新增行、不带 DDL、可重复执行。执行：mysql --default-character-set=utf8mb4 < 27-ops-store-order-menu.sql
-- 回滚：见文件尾注释。
USE n_base;
SET NAMES utf8mb4;

INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS','OPS_FINANCE','门店订单','门店订单','/store-orders','pay:order:view','pay:order:view','DONE',1,'MENU','P-4.1','MENU',142,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE NOT EXISTS(SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='OPS_FINANCE__STORE_ORDERS');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT 'MAIN','SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS','OPS',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE EXISTS(SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS(SELECT 1 FROM sys_role_point WHERE tenant_no='MAIN' AND role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS' AND end_code='OPS');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.tenant_no,rp.role_code,'OPS_FINANCE__STORE_ORDERS',rp.end_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp JOIN sys_function_point fp ON fp.tenant_no=rp.tenant_no AND fp.point_code=rp.point_code
WHERE rp.tenant_no='MAIN' AND fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.tenant_no=rp.tenant_no AND x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS' AND x.end_code=rp.end_code);

INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL','OPS_FINANCE','终端收款','门店订单','/store-orders?tab=terminal','pay:order:view','pay:order:view','DONE',1,'MENU','P-4.2','MENU',144,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE NOT EXISTS(SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT 'MAIN','SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL','OPS',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE EXISTS(SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS(SELECT 1 FROM sys_role_point WHERE tenant_no='MAIN' AND role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL' AND end_code='OPS');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.tenant_no,rp.role_code,'OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL',rp.end_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp JOIN sys_function_point fp ON fp.tenant_no=rp.tenant_no AND fp.point_code=rp.point_code
WHERE rp.tenant_no='MAIN' AND fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.tenant_no=rp.tenant_no AND x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS__TAB_TERMINAL' AND x.end_code=rp.end_code);

INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT 'MAIN','OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL','OPS_FINANCE','异常收款','门店订单','/store-orders?tab=abnormal','pay:order:view','pay:order:view','DONE',1,'MENU','P-4.2','MENU',146,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE NOT EXISTS(SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT 'MAIN','SUPER_ADMIN','OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL','OPS',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE EXISTS(SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS(SELECT 1 FROM sys_role_point WHERE tenant_no='MAIN' AND role_code='SUPER_ADMIN' AND point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL' AND end_code='OPS');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.tenant_no,rp.role_code,'OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL',rp.end_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp JOIN sys_function_point fp ON fp.tenant_no=rp.tenant_no AND fp.point_code=rp.point_code
WHERE rp.tenant_no='MAIN' AND fp.perm_code='pay:order:view' AND fp.point_code NOT LIKE 'OPS_FINANCE__STORE_ORDERS%' AND rp.end_code='OPS' AND rp.deleted=0
  AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.tenant_no=rp.tenant_no AND x.role_code=rp.role_code AND x.point_code='OPS_FINANCE__STORE_ORDERS__TAB_ABNORMAL' AND x.end_code=rp.end_code);

-- 核对
SELECT fp.point_code, fp.name, fp.href, rp.role_code FROM sys_function_point fp LEFT JOIN sys_role_point rp
  ON rp.tenant_no=fp.tenant_no AND rp.point_code=fp.point_code AND rp.end_code='OPS' AND rp.deleted=0
 WHERE fp.point_code LIKE 'OPS_FINANCE__STORE_ORDERS%' ORDER BY fp.sort, rp.role_code;

-- 回滚（只撤本脚本新增的）：
-- DELETE FROM sys_role_point WHERE point_code LIKE 'OPS_FINANCE__STORE_ORDERS%';
-- DELETE FROM sys_function_point WHERE point_code LIKE 'OPS_FINANCE__STORE_ORDERS%';
