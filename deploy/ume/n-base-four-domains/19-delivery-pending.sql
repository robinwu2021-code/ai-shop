-- 仅补缺失的功能点字典，不改岗位、员工授权或已有状态。与 18-role-p0.sql 同口径。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:delivery:self','BIZ_ROLE_PERMS','本人配送任务','biz:delivery:self','PENDING',0,'NONE','ACTION',830,'MAIN',NOW(),NOW()
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:delivery:self');
