-- 删除运营端权限码 pay:terminal-staff:manage（员工终端密码：管理）。near-pay 已删除员工终端密码（mer_staff_credential 等，
-- Pocket 06 号契约 §6.7 第 5 条、§6.11 第 4 条），P3 员工改用 ai-shop 帐号与 PIN；运营端区块随之下线。
-- 先删所有角色上的授权，再删功能点。可重复执行。生产库对应 deploy/ume/v2-166-release/33-ops-drop-terminal-staff-manage.sql（须用户批准）。
DELETE FROM sys_role_point WHERE point_code = 'ACT__PAY_TERMINAL_STAFF_MANAGE';
DELETE FROM sys_function_point WHERE point_code = 'ACT__PAY_TERMINAL_STAFF_MANAGE';
