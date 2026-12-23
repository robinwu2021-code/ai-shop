-- .61 n_base：near-pay 收款限制、争议案件两页的权限与菜单登记，停用已撤下页面的功能点。等同 ai-shop 迁移 V784，按 n_base 表结构改写。
--   新行的 tenant_no、backend_status、ui_kind 照抄库里现有的 ACT__PAY_OUTBOX_VIEW / OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS。
--   不给任何角色授权；不删功能点，不动 sys_role_point。说明见 TDD-支付运营端经网关转发与权限下沉 §11。
-- 可重复执行；中途报错整段回滚。执行须用户批准：mysql --default-character-set=utf8mb4 < 67-ops-pay-restriction-dispute-perms.sql
USE n_base;
SET NAMES utf8mb4;

-- 0. 执行前看三项，并把结果留底
--    0.1 宽度要 >= 15，否则第 2 步写不进去（会报错并回滚）
SELECT CHARACTER_MAXIMUM_LENGTH AS backend_status_len FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA='n_base' AND TABLE_NAME='sys_function_point' AND COLUMN_NAME='backend_status';
--    0.2 两个样板行都要在，缺一个就登记不全
SELECT point_code,tenant_no,backend_status,ui_kind FROM sys_function_point
 WHERE point_code IN ('ACT__PAY_OUTBOX_VIEW','OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS');
--    0.3 将停用的功能点现值，以及哪些角色持有它们
SELECT fp.point_code,fp.name,fp.ui_perm_code,fp.perm_code,fp.backend_status,rp.role_code
  FROM sys_function_point fp LEFT JOIN sys_role_point rp ON rp.point_code=fp.point_code AND rp.deleted=0
 WHERE (fp.point_code IN ('OPS_FINANCE__PAYCENTER_SV_ACCOUNTS','OPS_FINANCE__PAYCENTER_SV_TRANSACTIONS','OPS_FINANCE__PAYCENTER_ACCESS','OPS_FINANCE__PAYCENTER_APPROVAL_FLOWS','OPS_FINANCE__PAYCENTER_APP_APPLICATIONS') OR fp.ui_perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view') OR fp.perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view')) ORDER BY 1,6;

START TRANSACTION;

-- 1. 登记
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_RESTRICTION_VIEW','OPS_FINANCE','收款限制：查看','支付中心',NULL,'pay:restriction:view','pay:restriction:view',t.backend_status,1,t.ui_kind,NULL,'ACTION',681,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_RESTRICTION_VIEW' OR (x.perm_code='pay:restriction:view' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_RESTRICTION_MANAGE','OPS_FINANCE','收款限制：管理','支付中心',NULL,'pay:restriction:manage','pay:restriction:manage',t.backend_status,1,t.ui_kind,NULL,'ACTION',682,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_RESTRICTION_MANAGE' OR (x.perm_code='pay:restriction:manage' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_DISPUTE_VIEW','OPS_FINANCE','争议案件：查看','支付中心',NULL,'pay:dispute:view','pay:dispute:view',t.backend_status,1,t.ui_kind,NULL,'ACTION',683,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_DISPUTE_VIEW' OR (x.perm_code='pay:dispute:view' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_DISPUTE_MANAGE','OPS_FINANCE','争议案件：管理','支付中心',NULL,'pay:dispute:manage','pay:dispute:manage',t.backend_status,1,t.ui_kind,NULL,'ACTION',684,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_DISPUTE_MANAGE' OR (x.perm_code='pay:dispute:manage' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_RESTRICTIONS','OPS_FINANCE','收款限制','风控','/payment-center?tab=restrictions','pay:restriction:view','pay:restriction:view',t.backend_status,1,t.ui_kind,NULL,'MENU',564,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_RESTRICTIONS');
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_DISPUTES','OPS_FINANCE','争议案件','风控','/payment-center?tab=disputes','pay:dispute:view','pay:dispute:view',t.backend_status,1,t.ui_kind,NULL,'MENU',565,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_DISPUTES');

-- 2. 停用
UPDATE sys_function_point SET backend_status='NOT_IMPLEMENTED',perm_code=NULL,updated_at=CURRENT_TIMESTAMP
 WHERE (backend_status<>'NOT_IMPLEMENTED' OR perm_code IS NOT NULL)
   AND (point_code IN ('OPS_FINANCE__PAYCENTER_SV_ACCOUNTS','OPS_FINANCE__PAYCENTER_SV_TRANSACTIONS','OPS_FINANCE__PAYCENTER_ACCESS','OPS_FINANCE__PAYCENTER_APPROVAL_FLOWS','OPS_FINANCE__PAYCENTER_APP_APPLICATIONS') OR ui_perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view') OR perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view'));

COMMIT;

-- 3. 复核：new_points 应为 6，new_grants 首次执行应为 0，still_active 应为 0
SELECT COUNT(*) AS new_points FROM sys_function_point WHERE point_code IN ('ACT__PAY_RESTRICTION_VIEW','ACT__PAY_RESTRICTION_MANAGE','ACT__PAY_DISPUTE_VIEW','ACT__PAY_DISPUTE_MANAGE','OPS_FINANCE__PAYCENTER_RESTRICTIONS','OPS_FINANCE__PAYCENTER_DISPUTES');
SELECT COUNT(*) AS new_grants FROM sys_role_point WHERE point_code IN ('ACT__PAY_RESTRICTION_VIEW','ACT__PAY_RESTRICTION_MANAGE','ACT__PAY_DISPUTE_VIEW','ACT__PAY_DISPUTE_MANAGE','OPS_FINANCE__PAYCENTER_RESTRICTIONS','OPS_FINANCE__PAYCENTER_DISPUTES');
SELECT COUNT(*) AS still_active FROM sys_function_point WHERE perm_code IS NOT NULL AND (point_code IN ('OPS_FINANCE__PAYCENTER_SV_ACCOUNTS','OPS_FINANCE__PAYCENTER_SV_TRANSACTIONS','OPS_FINANCE__PAYCENTER_ACCESS','OPS_FINANCE__PAYCENTER_APPROVAL_FLOWS','OPS_FINANCE__PAYCENTER_APP_APPLICATIONS') OR ui_perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view') OR perm_code IN ('pay:stored-value:view','pay:collection-entry:view','pay:collection-entry:manage','pay:approval-flow:view'));

-- 回滚：
-- DELETE FROM sys_role_point WHERE point_code IN ('ACT__PAY_RESTRICTION_VIEW','ACT__PAY_RESTRICTION_MANAGE','ACT__PAY_DISPUTE_VIEW','ACT__PAY_DISPUTE_MANAGE','OPS_FINANCE__PAYCENTER_RESTRICTIONS','OPS_FINANCE__PAYCENTER_DISPUTES');
-- DELETE FROM sys_function_point WHERE point_code IN ('ACT__PAY_RESTRICTION_VIEW','ACT__PAY_RESTRICTION_MANAGE','ACT__PAY_DISPUTE_VIEW','ACT__PAY_DISPUTE_MANAGE','OPS_FINANCE__PAYCENTER_RESTRICTIONS','OPS_FINANCE__PAYCENTER_DISPUTES');
-- 停用的功能点按 0.3 留底写回 backend_status 与 perm_code（perm_code 与 ui_perm_code 相同）；sys_role_point 没动过，不用恢复。
