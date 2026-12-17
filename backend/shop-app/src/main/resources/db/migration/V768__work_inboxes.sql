
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:delivery:self','BIZ_ROLE_PERMS','本人配送任务','biz:delivery:self','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:delivery:self');

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:review','BIZ_ROLE_PERMS','商户评价','biz:review','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:review');

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:service:task:self','BIZ_ROLE_PERMS','本人服务任务','biz:service:task:self','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:service:task:self');

UPDATE sys_function_point SET backend_status='IMPLEMENTED',ui_ready=1,ui_kind='INLINE',updated_at=CURRENT_TIMESTAMP
WHERE tenant_no='MAIN' AND deleted=0 AND point_code=perm_code AND
 ((perm_code='biz:delivery:self' AND backend_status='PENDING') OR
  (perm_code IN ('biz:service:task:self','biz:review') AND backend_status='IMPLEMENTED'));

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/order/delivery-tasks','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCourierController#tasks','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/order/delivery-tasks');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:delivery:self','biz:delivery:self','SYS:V768','SYS:V768'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/order/delivery-tasks'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/order/delivery-completions','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCourierController#complete','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/order/delivery-completions');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:delivery:self','biz:delivery:self','SYS:V768','SYS:V768'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/order/delivery-completions'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/review','SCAN','LOCAL','POINT',
       'ai.neargo.shop.product.api.biz.BizReviewController#list','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/review');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:review','biz:review','SYS:V768','SYS:V768'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/review'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/review/replies','SCAN','LOCAL','POINT',
       'ai.neargo.shop.product.api.biz.BizReviewController#replyByNumber','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/review/replies');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:review','biz:review','SYS:V768','SYS:V768'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/review/replies'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
