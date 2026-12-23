-- .61 n_base：near-pay 运营端「资金结算」六页的权限与菜单登记。等同 ai-shop 迁移 V785，按 n_base 表结构改写。
--   新行的 tenant_no、backend_status、ui_kind 照抄库里现有的 ACT__PAY_OUTBOX_VIEW / OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS。
--   不给任何角色授权；不删功能点，不动 sys_role_point。说明见 TDD-支付运营端经网关转发与权限下沉 §12。
-- 可重复执行；中途报错整段回滚。执行须用户批准：mysql --default-character-set=utf8mb4 < 68-ops-pay-funds-settlement-perms.sql
USE n_base;
SET NAMES utf8mb4;

-- 0. 执行前看三项，并把结果留底
--    0.1 宽度要 >= 15，否则第 3 步写不进去（会报错并回滚）
SELECT CHARACTER_MAXIMUM_LENGTH AS backend_status_len FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA='n_base' AND TABLE_NAME='sys_function_point' AND COLUMN_NAME='backend_status';
--    0.2 两个样板行都要在、backend_status 都要是 IMPLEMENTED，缺一个就登记不全
SELECT point_code,tenant_no,backend_status,ui_kind FROM sys_function_point
 WHERE point_code IN ('ACT__PAY_OUTBOX_VIEW','OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS');
--    0.3 将改动的两个旧菜单、可能存在的 ACT__PAY_SETTLEMENT_VIEW 的现值，以及哪些角色持有它们
SELECT fp.point_code,fp.name,fp.ui_perm_code,fp.perm_code,fp.backend_status,rp.role_code
  FROM sys_function_point fp LEFT JOIN sys_role_point rp ON rp.point_code=fp.point_code AND rp.deleted=0
 WHERE fp.point_code IN ('OPS_FINANCE__PAYCENTER_LEDGER_ENTRIES','OPS_FINANCE__PAYCENTER_SETTLEMENTS','ACT__PAY_SETTLEMENT_VIEW') ORDER BY 1,6;

START TRANSACTION;

-- 1. 登记
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_FUNDS_VIEW','OPS_FINANCE','资金查询：查看','支付中心',NULL,'pay:funds:view','pay:funds:view',t.backend_status,1,t.ui_kind,NULL,'ACTION',685,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_FUNDS_VIEW' OR (x.perm_code='pay:funds:view' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_SETTLE_RULE_VIEW','OPS_FINANCE','结算规则：查看','支付中心',NULL,'pay:settle-rule:view','pay:settle-rule:view',t.backend_status,1,t.ui_kind,NULL,'ACTION',686,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_SETTLE_RULE_VIEW' OR (x.perm_code='pay:settle-rule:view' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'ACT__PAY_SETTLEMENT_MANAGE','OPS_FINANCE','结算与应收：处理','支付中心',NULL,'pay:settlement:manage','pay:settlement:manage',t.backend_status,1,t.ui_kind,NULL,'ACTION',687,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='ACT__PAY_OUTBOX_VIEW' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='ACT__PAY_SETTLEMENT_MANAGE' OR (x.perm_code='pay:settlement:manage' AND x.point_type='ACTION'));
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_FUND_SUMMARY','OPS_FINANCE','资金概览','资金结算','/payment-center?tab=fund-summary','pay:funds:view','pay:funds:view',t.backend_status,1,t.ui_kind,NULL,'MENU',566,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_FUND_SUMMARY');
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','OPS_FINANCE','资金账户','资金结算','/payment-center?tab=fund-accounts','pay:funds:view','pay:funds:view',t.backend_status,1,t.ui_kind,NULL,'MENU',567,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS');
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_FUND_LEDGER','OPS_FINANCE','资金流水','资金结算','/payment-center?tab=fund-ledger','pay:funds:view','pay:funds:view',t.backend_status,1,t.ui_kind,NULL,'MENU',568,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_FUND_LEDGER');
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','OPS_FINANCE','清分明细','资金结算','/payment-center?tab=clearing-details','pay:funds:view','pay:funds:view',t.backend_status,1,t.ui_kind,NULL,'MENU',569,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_CLEARING_DETAILS');
INSERT INTO sys_function_point(tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,backend_status,ui_ready,ui_kind,matrix_code,point_type,sort,created_at,updated_at)
SELECT t.tenant_no,'OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES','OPS_FINANCE','结算规则','资金结算','/payment-center?tab=settlement-rules','pay:settle-rule:view','pay:settle-rule:view',t.backend_status,1,t.ui_kind,NULL,'MENU',570,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
  FROM sys_function_point t WHERE t.point_code='OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS' AND NOT EXISTS(SELECT 1 FROM sys_function_point x WHERE x.point_code='OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES');

-- 2. 恢复「结算记录」菜单（权限码不变）
UPDATE sys_function_point SET backend_status='IMPLEMENTED',updated_at=CURRENT_TIMESTAMP WHERE point_code='OPS_FINANCE__PAYCENTER_SETTLEMENTS' AND backend_status<>'IMPLEMENTED';

-- 3. 停用旧「资金流水」菜单（near-pay 已没有接口用 pay:fund-account:view）
UPDATE sys_function_point SET backend_status='NOT_IMPLEMENTED',perm_code=NULL,updated_at=CURRENT_TIMESTAMP WHERE point_code='OPS_FINANCE__PAYCENTER_LEDGER_ENTRIES' AND (backend_status<>'NOT_IMPLEMENTED' OR perm_code IS NOT NULL);

COMMIT;

-- 4. 复核：new_points 应为 8，new_grants 首次执行应为 0，settlements_ok 应为 1，old_ledger_active 应为 0
SELECT COUNT(*) AS new_points FROM sys_function_point WHERE point_code IN ('ACT__PAY_FUNDS_VIEW','ACT__PAY_SETTLE_RULE_VIEW','ACT__PAY_SETTLEMENT_MANAGE','OPS_FINANCE__PAYCENTER_FUND_SUMMARY','OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','OPS_FINANCE__PAYCENTER_FUND_LEDGER','OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES');
SELECT COUNT(*) AS new_grants FROM sys_role_point WHERE point_code IN ('ACT__PAY_FUNDS_VIEW','ACT__PAY_SETTLE_RULE_VIEW','ACT__PAY_SETTLEMENT_MANAGE','OPS_FINANCE__PAYCENTER_FUND_SUMMARY','OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','OPS_FINANCE__PAYCENTER_FUND_LEDGER','OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES');
SELECT COUNT(*) AS settlements_ok FROM sys_function_point WHERE point_code='OPS_FINANCE__PAYCENTER_SETTLEMENTS' AND backend_status='IMPLEMENTED' AND perm_code='pay:settlement:view';
SELECT COUNT(*) AS old_ledger_active FROM sys_function_point WHERE point_code='OPS_FINANCE__PAYCENTER_LEDGER_ENTRIES' AND perm_code IS NOT NULL;

-- 回滚：
-- DELETE FROM sys_role_point WHERE point_code IN ('ACT__PAY_FUNDS_VIEW','ACT__PAY_SETTLE_RULE_VIEW','ACT__PAY_SETTLEMENT_MANAGE','OPS_FINANCE__PAYCENTER_FUND_SUMMARY','OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','OPS_FINANCE__PAYCENTER_FUND_LEDGER','OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES');
-- DELETE FROM sys_function_point WHERE point_code IN ('ACT__PAY_FUNDS_VIEW','ACT__PAY_SETTLE_RULE_VIEW','ACT__PAY_SETTLEMENT_MANAGE','OPS_FINANCE__PAYCENTER_FUND_SUMMARY','OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','OPS_FINANCE__PAYCENTER_FUND_LEDGER','OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES');
-- 两个旧菜单按 0.3 留底写回 backend_status 与 perm_code；sys_role_point 没动过，不用恢复。
