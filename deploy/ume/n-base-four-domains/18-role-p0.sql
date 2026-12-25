-- n_base，05/14/17 之后。仅在确认七个 MAIN 预置岗位差异后执行，先备份原映射。
-- 不覆盖主体自定义岗位、个人授权或 OWNER。保留已有相同授权的审计字段。
DROP TEMPORARY TABLE IF EXISTS p0_role;
DROP TEMPORARY TABLE IF EXISTS p0_point;
CREATE TEMPORARY TABLE p0_role(role_code varchar(32) PRIMARY KEY, name varchar(32) NOT NULL, changed tinyint NOT NULL DEFAULT 0);
CREATE TEMPORARY TABLE p0_point(role_code varchar(32), perm_code varchar(64), PRIMARY KEY(role_code,perm_code));
INSERT INTO p0_role(role_code,name) VALUES
('MANAGER','店长'),
('CLERK','收银员'),
('ORDER_TAKER','开单员'),
('COURIER','配送员'),
('PICKER','仓管'),
('CS','客服'),
('TECHNICIAN','技师');
INSERT INTO p0_point VALUES
('MANAGER','biz:order:view'),
('MANAGER','pos:shift:others'),
('MANAGER','biz:stock'),
('MANAGER','biz:stock:align'),
('MANAGER','biz:booking:view'),
('MANAGER','biz:booking:manage'),
('CLERK','biz:order:create'),
('CLERK','pay:cash:receive'),
('CLERK','pos:shift:own'),
('ORDER_TAKER','biz:order:create'),
('COURIER','biz:delivery:self'),
('PICKER','biz:receive'),
('PICKER','biz:stock'),
('CS','biz:review'),
('TECHNICIAN','biz:service:task:self');

START TRANSACTION;
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT v.code,'BIZ_ROLE_PERMS',v.label,v.code,v.state,v.ready,IF(v.ready=1,'INLINE','NONE'),'ACTION',v.seq,'MAIN',NOW(),NOW()
FROM (SELECT 'mch:pay:cash:refund' code,'原现金单退款' label,'IMPLEMENTED' state,1 ready,820 seq
      UNION ALL SELECT 'biz:delivery:self','本人配送任务','PENDING',0,830
      UNION ALL SELECT 'biz:sv:refund','储值消费原单退款','IMPLEMENTED',0,840
      UNION ALL SELECT 'biz:stock:align','盘点后对齐全店可售量','IMPLEMENTED',1,850) v
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point f WHERE f.point_code=v.code);
UPDATE sys_function_point SET name='重发本店员工临时密码'
WHERE tenant_no='MAIN' AND point_code='biz:staff:pwd-reset';
INSERT INTO mch_role (tenant_no,entity_no,role_code,name,builtin,created_by,updated_by)
SELECT 'MAIN','*',v.role_code,v.name,1,'SYS:role_p0','SYS:role_p0' FROM p0_role v
WHERE NOT EXISTS (SELECT 1 FROM mch_role r WHERE r.tenant_no='MAIN' AND r.entity_no='*' AND r.role_code=v.role_code);
-- 明细变化必须与角色版本同时提交。两个方向分开比对，避免 MySQL 重复打开临时表。
UPDATE p0_role v JOIN p0_point t ON t.role_code=v.role_code
LEFT JOIN mch_role_point p ON p.tenant_no='MAIN' AND p.entity_no='*'
    AND p.role_code=t.role_code AND p.perm_code=t.perm_code
SET v.changed=1 WHERE p.perm_code IS NULL;
UPDATE p0_role v JOIN mch_role_point p ON p.role_code=v.role_code AND p.tenant_no='MAIN' AND p.entity_no='*'
LEFT JOIN p0_point t ON t.role_code=p.role_code AND t.perm_code=p.perm_code
SET v.changed=1 WHERE t.perm_code IS NULL;
UPDATE mch_role r JOIN p0_role v ON v.role_code=r.role_code
SET r.name=v.name,r.updated_by='SYS:role_p0',r.updated_at=NOW(),r.version=r.version+1
WHERE r.entity_no='*' AND r.tenant_no='MAIN' AND r.builtin=1 AND r.deleted=0 AND (r.name<>v.name OR v.changed=1);
DELETE p FROM mch_role_point p
JOIN mch_role r ON r.tenant_no=p.tenant_no AND r.entity_no=p.entity_no AND r.role_code=p.role_code
JOIN p0_role v ON v.role_code=p.role_code
LEFT JOIN p0_point t ON t.role_code=p.role_code AND t.perm_code=p.perm_code
WHERE p.tenant_no='MAIN' AND p.entity_no='*' AND r.builtin=1 AND r.deleted=0 AND t.perm_code IS NULL;
INSERT INTO mch_role_point (tenant_no,entity_no,role_code,perm_code,granted_at,created_by,updated_by)
SELECT 'MAIN','*',v.role_code,v.perm_code,NOW(3),'SYS:role_p0','SYS:role_p0'
FROM p0_point v JOIN mch_role r ON r.role_code=v.role_code AND r.tenant_no='MAIN' AND r.entity_no='*'
WHERE r.builtin=1 AND r.deleted=0 AND NOT EXISTS
(SELECT 1 FROM mch_role_point p WHERE p.tenant_no='MAIN' AND p.entity_no='*' AND p.role_code=v.role_code AND p.perm_code=v.perm_code);
COMMIT;
DROP TEMPORARY TABLE p0_point;
DROP TEMPORARY TABLE p0_role;
