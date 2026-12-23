-- 自送配送任务的商户端接口（TDD-自送配送任务指派 §2.5）：登记接口资源与固定权限规则。只有数据，不建表；权限码都是现有的。
-- 库里的规则要求权限码有一条已实现的功能点，否则规则作废、人人被拒。biz:delivery:self 在 V768 已登记；
-- biz:ship 原来只由上线脚本 05-seed-biz-roles.sql 登记，这里补一条，已有就跳过。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:ship','BIZ_ROLE_PERMS','发货与标记送达','biz:ship','IMPLEMENTED',1,'INLINE','ACTION',310,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:ship');

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/order/delivery-task/assign','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDeliveryTaskController#assign','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/order/delivery-task/assign');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:ship','biz:ship','SYS:V781','SYS:V781'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/order/delivery-task/assign'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/order/delivery-task/cancel','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDeliveryTaskController#cancel','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/order/delivery-task/cancel');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:ship','biz:ship','SYS:V781','SYS:V781'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/order/delivery-task/cancel'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/order/store-delivery-task/list','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDeliveryTaskController#storeTasks','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/order/store-delivery-task/list');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:ship','biz:ship','SYS:V781','SYS:V781'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/order/store-delivery-task/list'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/order/delivery-task/courier/list','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDeliveryTaskController#couriers','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/order/delivery-task/courier/list');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:ship','biz:ship','SYS:V781','SYS:V781'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/order/delivery-task/courier/list'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/order/delivery-task/start','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCourierController#start','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/order/delivery-task/start');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:delivery:self','biz:delivery:self','SYS:V781','SYS:V781'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/order/delivery-task/start'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
