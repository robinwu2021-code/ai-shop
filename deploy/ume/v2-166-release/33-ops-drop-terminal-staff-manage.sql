-- .61 n_base：删除运营端权限码 pay:terminal-staff:manage（员工终端密码：管理），等同 ai-shop 迁移 V750。
--   near-pay 已删员工终端密码（Pocket 06 号契约 §6.7 第 5 条、§6.11 第 4 条），运营端区块已下线（TDD-POS统一登录与角色权限）。
--   按 perm_code 找功能点（12-05 执行 V737 对应脚本时 group_name 写成了乱码，见 README，不影响按码匹配）。
-- 内容：0. 执行前留底（结果贴进发布记录，用于回滚）；1. 删所有角色上的授权；2. 删功能点；3. 复核应为 0。
-- 可重复执行。执行须用户批准：mysql --default-character-set=utf8mb4 < 33-ops-drop-terminal-staff-manage.sql
-- 回滚：按第 0 步留底的行原样 INSERT 回 sys_function_point 与 sys_role_point。
USE n_base;
SET NAMES utf8mb4;

-- 0. 留底
SELECT * FROM sys_function_point WHERE perm_code = 'pay:terminal-staff:manage';
SELECT rp.* FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code = rp.point_code
 WHERE fp.perm_code = 'pay:terminal-staff:manage';

-- 1. 删授权
DELETE rp FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code = rp.point_code
 WHERE fp.perm_code = 'pay:terminal-staff:manage';

-- 2. 删功能点
DELETE FROM sys_function_point WHERE perm_code = 'pay:terminal-staff:manage';

-- 3. 复核：两项都应为 0
SELECT COUNT(*) AS points_left FROM sys_function_point WHERE perm_code = 'pay:terminal-staff:manage';
SELECT COUNT(*) AS grants_left FROM sys_role_point WHERE point_code = 'ACT__PAY_TERMINAL_STAFF_MANAGE';
