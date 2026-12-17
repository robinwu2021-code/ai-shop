
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/role-templates','SCAN','LOCAL','POINT','ai.neargo.shop.portal.biz.BizRoleTemplateController#templates','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/role-templates');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:store:admin','biz:store:admin','SYS:V770','SYS:V770'
FROM sys_api_resource r WHERE r.end_code='biz' AND r.method='GET' AND r.pattern IN ('/biz/role-templates')
AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/role-template/adopt','SCAN','LOCAL','POINT','ai.neargo.shop.portal.biz.BizRoleTemplateController#adopt','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/role-template/adopt');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:store:admin','biz:store:admin','SYS:V770','SYS:V770'
FROM sys_api_resource r WHERE r.end_code='biz' AND r.method='POST' AND r.pattern IN ('/biz/role-template/adopt')
AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);


INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/role-template/diff','SCAN','LOCAL','POINT','ai.neargo.shop.portal.biz.BizRoleTemplateController#diff','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/role-template/diff');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:store:admin','biz:store:admin','SYS:V770','SYS:V770'
FROM sys_api_resource r WHERE r.end_code='biz' AND r.method='GET' AND r.pattern IN ('/biz/role-template/diff')
AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/role-template/apply','SCAN','LOCAL','POINT','ai.neargo.shop.portal.biz.BizRoleTemplateController#apply','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/role-template/apply');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:store:admin','biz:store:admin','SYS:V770','SYS:V770'
FROM sys_api_resource r WHERE r.end_code='biz' AND r.method='POST' AND r.pattern IN ('/biz/role-template/apply')
AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,href,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','OPS_IAM__TAB_TEMPLATES','OPS_IAM','角色模板','权限管理','/iam?tab=templates',
       'iam:template:read','iam:template:read','IMPLEMENTED',1,'P-1.1','MENU','MENU',85,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='OPS_IAM__TAB_TEMPLATES');

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','ACT__IAM_TEMPLATE_EDIT','OPS_IAM','编辑角色模板','权限管理',
       'iam:template:edit','iam:template:edit','IMPLEMENTED',1,'P-1.1','ACTION','MENU',86,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='ACT__IAM_TEMPLATE_EDIT');

INSERT INTO sys_function_point (tenant_no,point_code,function_code,name,group_name,ui_perm_code,perm_code,
    backend_status,ui_ready,matrix_code,point_type,ui_kind,sort,created_at,updated_at)
SELECT 'MAIN','ACT__IAM_TEMPLATE_PUBLISH','OPS_IAM','发布和开放角色模板','权限管理',
       'iam:template:publish','iam:template:publish','IMPLEMENTED',1,'P-1.1','ACTION','MENU',87,NOW(),NOW() FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE tenant_no='MAIN' AND point_code='ACT__IAM_TEMPLATE_PUBLISH');
