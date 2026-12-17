-- n_base. Gateway authorization precedes method security. Do not depend on a later scan.
CREATE TEMPORARY TABLE catalog_ops (
  verb VARCHAR(8), route VARCHAR(128), handler_name VARCHAR(128), permission_code VARCHAR(64)
);
INSERT INTO catalog_ops VALUES
 ('GET','/ops/biz-role-templates','inventory','iam:template:read'),
 ('GET','/ops/biz-role-template/history','history','iam:template:read'),
 ('GET','/ops/biz-role-template/audit','audit','iam:template:read'),
 ('POST','/ops/biz-role-template/draft','draft','iam:template:edit'),
 ('POST','/ops/biz-role-template/publish','publish','iam:template:publish'),
 ('PUT','/ops/biz-role-template/availability','availability','iam:template:publish');

START TRANSACTION;
INSERT INTO sys_api_resource(end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'ops',verb,route,'SCAN','LOCAL','POINT',
       CONCAT('ai.neargo.shop.merchant.api.ops.OpsRoleTemplateController#',handler_name),'ENABLED',0
FROM catalog_ops c
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource r WHERE r.end_code='ops' AND r.method=c.verb AND r.pattern=c.route);

-- Existing read-only permission directory, also used by the template editor.
INSERT INTO catalog_ops VALUES ('GET','/ops/biz-roles','builtinRoles','iam:template:read');
INSERT INTO sys_api_resource_point(resource_id,perm_code,created_by)
SELECT r.id,c.permission_code,'SYS:V770' FROM catalog_ops c JOIN sys_api_resource r
  ON r.end_code='ops' AND r.method=c.verb AND r.pattern=c.route AND r.access='POINT'
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource_point p WHERE p.resource_id=r.id AND p.perm_code=c.permission_code);
COMMIT;
DROP TEMPORARY TABLE catalog_ops;
