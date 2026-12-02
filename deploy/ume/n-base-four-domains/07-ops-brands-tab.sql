-- n_base 四域 · 运营端「客户管理 · 门店连锁」品牌页签（内容同 Flyway V728__ops_customers_brands_menu.sql，TDD-n_base四域落地 WP7）
-- 为什么不直接跑 V728：n_base 的 sys_function_point.tenant_no / ui_kind、sys_role_point.tenant_no 没有默认值
-- （Flyway 版有），V728 在 n_base 上报 Field '…' doesn't have a default value（2026-12-02 本机演练）。
-- V728 已在 Flyway 环境应用过，改它会让校验和对不上，所以另写本文件；两者写入的行相同。
-- 何时跑：02-migrate.sql 之后、166 新版本启动之前。可重复执行。
USE `n_base`;

INSERT INTO sys_function_point (point_code, function_code, name, group_name, href, ui_perm_code, perm_code, backend_status,
                                ui_ready, ui_kind, matrix_code, point_type, sort, tenant_no, created_at, updated_at)
SELECT 'OPS_CUSTOMERS__TAB_BRANDS', 'OPS_MERCHANT', '品牌数据', '门店连锁', '/customers?tab=brands', 'merchant:merchant:read',
       'merchant:merchant:read', 'IMPLEMENTED', 1, 'MENU', NULL, 'MENU', 505, 'MAIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
  FROM (SELECT 1 AS x) d
 WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code = 'OPS_CUSTOMERS__TAB_BRANDS');

INSERT INTO sys_role_point (role_code, point_code, end_code, tenant_no, created_at, updated_at)
SELECT 'SUPER_ADMIN', 'OPS_CUSTOMERS__TAB_BRANDS', 'OPS', 'MAIN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
  FROM (SELECT 1 AS x) d
 WHERE EXISTS (SELECT 1 FROM sys_role WHERE role_code = 'SUPER_ADMIN' AND end_code = 'OPS' AND deleted = 0)
   AND NOT EXISTS (SELECT 1 FROM sys_role_point WHERE role_code = 'SUPER_ADMIN' AND point_code = 'OPS_CUSTOMERS__TAB_BRANDS' AND end_code = 'OPS');

-- 有「连锁数据」页签的运营角色同样授「品牌数据」（同一读权限，不另开口子）
INSERT INTO sys_role_point (role_code, point_code, end_code, tenant_no, created_at, updated_at)
SELECT DISTINCT s.role_code, 'OPS_CUSTOMERS__TAB_BRANDS', 'OPS', s.tenant_no, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
  FROM sys_role_point s
 WHERE s.point_code = 'OPS_CUSTOMERS__TAB_CHAINS' AND s.end_code = 'OPS'
   AND NOT EXISTS (SELECT 1 FROM sys_role_point t WHERE t.role_code = s.role_code AND t.point_code = 'OPS_CUSTOMERS__TAB_BRANDS' AND t.end_code = 'OPS');

SELECT 'ops brands tab ready' AS result;
