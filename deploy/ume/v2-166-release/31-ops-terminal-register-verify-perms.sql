-- .61 n_base：near-pay 刷卡终端一期（T1–T6）运营端权限码，等同 ai-shop 迁移 V747，按 n_base 现行表结构改写。
--   n_base 的 sys_function_point / sys_role_point 比迁移多 tenant_no（无默认值）、ui_kind；backend_status 用 DONE。
--   各列取值照 n_base 里同组的 ACT__PAY_TERMINAL_VERIFY / ACT__PAY_TERMINAL_MANAGE 行。
-- 内容：
--   1. 登记功能点 ACT__PAY_TERMINAL_REGISTER（pay:terminal:register），授 SUPER_ADMIN
--   2. register、verify 授给所有持有 pay:terminal:manage 的角色（按 sys_role_point 实际数据）
-- 只新增、可重复执行。执行：mysql --default-character-set=utf8mb4 < 31-ops-terminal-register-verify-perms.sql
-- 回滚：见文件尾注释。
USE n_base;
SET NAMES utf8mb4;

INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT 'MAIN','ACT__PAY_TERMINAL_REGISTER','OPS_FINANCE','终端：登记','支付中心',NULL,'pay:terminal:register','pay:terminal:register','DONE',1,'MENU',NULL,'ACTION',690,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE NOT EXISTS(SELECT 1 FROM sys_function_point WHERE perm_code='pay:terminal:register' OR point_code='ACT__PAY_TERMINAL_REGISTER');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT 'MAIN','SUPER_ADMIN','ACT__PAY_TERMINAL_REGISTER','OPS',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM DUAL
WHERE EXISTS(SELECT 1 FROM sys_function_point WHERE point_code='ACT__PAY_TERMINAL_REGISTER')
  AND EXISTS(SELECT 1 FROM sys_role WHERE role_code='SUPER_ADMIN' AND end_code='OPS' AND deleted=0)
  AND NOT EXISTS(SELECT 1 FROM sys_role_point WHERE role_code='SUPER_ADMIN' AND point_code='ACT__PAY_TERMINAL_REGISTER' AND end_code='OPS');

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.tenant_no,rp.role_code,'ACT__PAY_TERMINAL_REGISTER',rp.end_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
WHERE fp.perm_code='pay:terminal:manage' AND rp.deleted=0
  AND EXISTS(SELECT 1 FROM sys_function_point WHERE point_code='ACT__PAY_TERMINAL_REGISTER')
  AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.role_code=rp.role_code AND x.point_code='ACT__PAY_TERMINAL_REGISTER' AND x.end_code=rp.end_code);

INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,updated_at)
SELECT DISTINCT rp.tenant_no,rp.role_code,'ACT__PAY_TERMINAL_VERIFY',rp.end_code,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
WHERE fp.perm_code='pay:terminal:manage' AND rp.deleted=0
  AND EXISTS(SELECT 1 FROM sys_function_point WHERE point_code='ACT__PAY_TERMINAL_VERIFY')
  AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.role_code=rp.role_code AND x.point_code='ACT__PAY_TERMINAL_VERIFY' AND x.end_code=rp.end_code);

-- 核对
SELECT rp.role_code, fp.perm_code, rp.end_code FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code
 WHERE fp.perm_code IN ('pay:terminal:register','pay:terminal:verify') AND rp.deleted=0 ORDER BY 1,2;

-- 回滚（只撤本脚本新增的；verify 的既有授权不动——执行前已有的行 created_at 早于本次）：
-- DELETE FROM sys_role_point WHERE point_code='ACT__PAY_TERMINAL_REGISTER';
-- DELETE FROM sys_role_point WHERE point_code='ACT__PAY_TERMINAL_VERIFY' AND created_at >= '<执行时间>';
-- DELETE FROM sys_function_point WHERE point_code='ACT__PAY_TERMINAL_REGISTER';
