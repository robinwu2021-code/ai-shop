-- .61 n_base：给四个预置角色授支付运营权限（财务 11、风控 7、技术运维 4、客服 3，共 25 条功能点授权）。等同 ai-shop 迁移 V788，按 n_base 表结构改写。
--   只新增授权；不登记、不改功能点，不撤任何已有授权。说明见 TDD-支付运营端经网关转发与权限下沉 §13。
--   先决条件：67、68 号已执行。执行后最多 60 秒生效（权限快照缓存），不用重启。
--   uk_role_point 含可空的 entity_no，空值不触发唯一约束，防重靠 NOT EXISTS。已逻辑删除的旧行不算已授权，保留不动，另插新行。
--   新行 created_by='ume-69-pay-roles'，回滚只认这个标记。
-- 可重复执行；中途报错整段回滚。执行须用户批准：mysql --default-character-set=utf8mb4 < 69-ops-pay-builtin-role-grants.sql
USE n_base;
SET NAMES utf8mb4;

-- 要授的 25 条：角色、功能点、它应当带的权限码（会话临时表，断开即没）
DROP TEMPORARY TABLE IF EXISTS tmp_pay_role_grant;
CREATE TEMPORARY TABLE tmp_pay_role_grant AS
  SELECT 'FINANCE' AS role_code,'ACT__PAY_FUNDS_VIEW' AS point_code,'pay:funds:view' AS perm_code
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_FUND_SUMMARY','pay:funds:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_FUND_ACCOUNTS','pay:funds:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_FUND_LEDGER','pay:funds:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_CLEARING_DETAILS','pay:funds:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_SETTLEMENTS','pay:settlement:view'
  UNION ALL SELECT 'FINANCE','ACT__PAY_SETTLE_RULE_VIEW','pay:settle-rule:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_SETTLEMENT_RULES','pay:settle-rule:view'
  UNION ALL SELECT 'FINANCE','ACT__PAY_DISPUTE_VIEW','pay:dispute:view'
  UNION ALL SELECT 'FINANCE','OPS_FINANCE__PAYCENTER_DISPUTES','pay:dispute:view'
  UNION ALL SELECT 'FINANCE','ACT__PAY_SETTLEMENT_MANAGE','pay:settlement:manage'
  UNION ALL SELECT 'RISK','ACT__PAY_RESTRICTION_VIEW','pay:restriction:view'
  UNION ALL SELECT 'RISK','OPS_FINANCE__PAYCENTER_RESTRICTIONS','pay:restriction:view'
  UNION ALL SELECT 'RISK','ACT__PAY_RESTRICTION_MANAGE','pay:restriction:manage'
  UNION ALL SELECT 'RISK','ACT__PAY_DISPUTE_VIEW','pay:dispute:view'
  UNION ALL SELECT 'RISK','OPS_FINANCE__PAYCENTER_DISPUTES','pay:dispute:view'
  UNION ALL SELECT 'RISK','ACT__PAY_DISPUTE_MANAGE','pay:dispute:manage'
  UNION ALL SELECT 'RISK','OPS_PAY_01','pay:order:view'
  UNION ALL SELECT 'TECH_OPS','ACT__PAY_OUTBOX_VIEW','pay:outbox:view'
  UNION ALL SELECT 'TECH_OPS','OPS_FINANCE__PAYCENTER_OUTBOX_EVENTS','pay:outbox:view'
  UNION ALL SELECT 'TECH_OPS','ACT__PAY_OUTBOX_RETRY','pay:outbox:retry'
  UNION ALL SELECT 'TECH_OPS','OPS_PAY_01','pay:order:view'
  UNION ALL SELECT 'SUPPORT','OPS_PAY_01','pay:order:view'
  UNION ALL SELECT 'SUPPORT','ACT__PAY_DISPUTE_VIEW','pay:dispute:view'
  UNION ALL SELECT 'SUPPORT','OPS_FINANCE__PAYCENTER_DISPUTES','pay:dispute:view';
-- 同一条语句不能两次打开同一张临时表，第 0 步要按角色对照现有权限码时用这份
DROP TEMPORARY TABLE IF EXISTS tmp_pay_role;
CREATE TEMPORARY TABLE tmp_pay_role AS SELECT DISTINCT role_code FROM tmp_pay_role_grant;

-- 0. 执行前看五项，并把结果留底
--    0.1 应为空。有行 = 功能点不在、没启用或权限码对不上，或角色不在、不是预置角色。只要有一行，第 1 步就一条也不写
SELECT w.role_code,w.point_code,w.perm_code AS want_perm,fp.perm_code AS now_perm,fp.backend_status,r.builtin
  FROM tmp_pay_role_grant w
  LEFT JOIN sys_function_point fp ON fp.point_code COLLATE utf8mb4_bin=w.point_code COLLATE utf8mb4_bin AND fp.deleted=0
  LEFT JOIN sys_role r ON r.role_code COLLATE utf8mb4_bin=w.role_code COLLATE utf8mb4_bin AND r.end_code='OPS' AND r.deleted=0
 WHERE fp.point_code IS NULL OR fp.perm_code IS NULL OR fp.perm_code COLLATE utf8mb4_bin<>w.perm_code COLLATE utf8mb4_bin
    OR fp.backend_status NOT IN ('IMPLEMENTED','DONE') OR r.role_code IS NULL OR r.builtin<>1;
--    0.2 这 25 条里库里已有的行（含已逻辑删除的）；首次执行应没有 deleted=0 的行
SELECT rp.id,rp.role_code,rp.point_code,rp.entity_no,rp.deleted,rp.created_at,rp.created_by
  FROM sys_role_point rp JOIN tmp_pay_role_grant w ON w.role_code COLLATE utf8mb4_bin=rp.role_code COLLATE utf8mb4_bin AND w.point_code COLLATE utf8mb4_bin=rp.point_code COLLATE utf8mb4_bin
 WHERE rp.end_code='OPS' ORDER BY 2,3;
--    0.3 四个角色现有的 pay:* 权限码
SELECT rp.role_code,GROUP_CONCAT(DISTINCT fp.perm_code ORDER BY fp.perm_code) AS pay_perms
  FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code AND fp.deleted=0
  JOIN tmp_pay_role w ON w.role_code COLLATE utf8mb4_bin=rp.role_code COLLATE utf8mb4_bin
 WHERE rp.end_code='OPS' AND rp.deleted=0 AND fp.perm_code LIKE 'pay:%' GROUP BY rp.role_code;

--    0.4 对得上的条数，应为 25
SELECT COUNT(*) INTO @pay_grant_ready
  FROM tmp_pay_role_grant w
  JOIN sys_role r ON r.role_code COLLATE utf8mb4_bin=w.role_code COLLATE utf8mb4_bin AND r.end_code='OPS' AND r.builtin=1 AND r.deleted=0
  JOIN sys_function_point fp ON fp.point_code COLLATE utf8mb4_bin=w.point_code COLLATE utf8mb4_bin AND fp.perm_code COLLATE utf8mb4_bin=w.perm_code COLLATE utf8mb4_bin
       AND fp.backend_status IN ('IMPLEMENTED','DONE') AND fp.deleted=0;
SELECT @pay_grant_ready AS ready;
--    0.5 库里已有有效权限码的角色数，应为 4。没有授权的角色现在用的是代码里的权限表，
--        只给它写支付授权，它就只剩支付权限了；所以不足 4 时第 1 步一条也不写
SELECT COUNT(DISTINCT rp.role_code) INTO @pay_role_ready
  FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code AND fp.deleted=0 AND fp.perm_code<>''
  JOIN tmp_pay_role w ON w.role_code COLLATE utf8mb4_bin=rp.role_code COLLATE utf8mb4_bin
 WHERE rp.end_code='OPS' AND rp.deleted=0;
SELECT @pay_role_ready AS roles_ready;

START TRANSACTION;

-- 1. 授权
INSERT INTO sys_role_point(tenant_no,role_code,point_code,end_code,created_at,created_by,updated_at,updated_by)
SELECT r.tenant_no,r.role_code,fp.point_code,'OPS',CURRENT_TIMESTAMP,'ume-69-pay-roles',CURRENT_TIMESTAMP,'ume-69-pay-roles'
  FROM tmp_pay_role_grant w
  JOIN sys_role r ON r.role_code COLLATE utf8mb4_bin=w.role_code COLLATE utf8mb4_bin AND r.end_code='OPS' AND r.builtin=1 AND r.deleted=0
  JOIN sys_function_point fp ON fp.point_code COLLATE utf8mb4_bin=w.point_code COLLATE utf8mb4_bin AND fp.perm_code COLLATE utf8mb4_bin=w.perm_code COLLATE utf8mb4_bin AND fp.deleted=0
 WHERE @pay_grant_ready=25 AND @pay_role_ready=4
   AND NOT EXISTS(SELECT 1 FROM sys_role_point x WHERE x.role_code=r.role_code AND x.point_code=fp.point_code AND x.end_code='OPS' AND x.deleted=0);
SELECT ROW_COUNT() AS inserted;  -- 首次执行应为 25，再跑应为 0；0.4 不是 25 或 0.5 不是 4 时也为 0

COMMIT;

-- 2. 复核
--    2.1 应为四行：FINANCE 11、RISK 7、SUPPORT 3、TECH_OPS 4，rows_active 与 points 相等（没有重复行）
SELECT rp.role_code,COUNT(*) AS rows_active,COUNT(DISTINCT rp.point_code) AS points
  FROM sys_role_point rp JOIN tmp_pay_role_grant w ON w.role_code COLLATE utf8mb4_bin=rp.role_code COLLATE utf8mb4_bin AND w.point_code COLLATE utf8mb4_bin=rp.point_code COLLATE utf8mb4_bin
 WHERE rp.end_code='OPS' AND rp.deleted=0 GROUP BY rp.role_code ORDER BY 1;
--    2.2 四个角色现在的 pay:* 权限码，与 0.3 相比只多不少，应为：
--        FINANCE  dispute:view funds:view log:view order:view refund:review refund:view settle-rule:view settlement:manage settlement:view
--        RISK     dispute:manage dispute:view order:view restriction:manage restriction:view
--        SUPPORT  dispute:view order:view
--        TECH_OPS order:view outbox:retry outbox:view
SELECT rp.role_code,GROUP_CONCAT(DISTINCT fp.perm_code ORDER BY fp.perm_code) AS pay_perms
  FROM sys_role_point rp JOIN sys_function_point fp ON fp.point_code=rp.point_code AND fp.deleted=0
  JOIN tmp_pay_role w ON w.role_code COLLATE utf8mb4_bin=rp.role_code COLLATE utf8mb4_bin
 WHERE rp.end_code='OPS' AND rp.deleted=0 AND fp.perm_code LIKE 'pay:%' GROUP BY rp.role_code;

-- 回滚（只删本脚本插入的行；已有授权和已逻辑删除的旧行不受影响）：
-- DELETE FROM sys_role_point WHERE created_by='ume-69-pay-roles' AND end_code='OPS' AND role_code IN ('FINANCE','RISK','TECH_OPS','SUPPORT');
