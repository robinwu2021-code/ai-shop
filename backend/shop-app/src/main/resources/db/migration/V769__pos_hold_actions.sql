INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/register/holds','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizHoldController#park','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/register/holds');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:order:create','biz:order:create','SYS:V769','SYS:V769'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/register/holds'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/register/holds','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizHoldController#list','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/register/holds');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pay:cash:receive','pay:cash:receive','SYS:V769','SYS:V769'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/register/holds'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/register/hold-claims','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizHoldController#claim','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/register/hold-claims');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pay:cash:receive','pay:cash:receive','SYS:V769','SYS:V769'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/register/hold-claims'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/register/hold-releases','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizHoldController#release','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/register/hold-releases');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pay:cash:receive','pay:cash:receive','SYS:V769','SYS:V769'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/register/hold-releases'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/register/hold-payments','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizHoldController#pay','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/register/hold-payments');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pay:cash:receive','pay:cash:receive','SYS:V769','SYS:V769'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/register/hold-payments'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
