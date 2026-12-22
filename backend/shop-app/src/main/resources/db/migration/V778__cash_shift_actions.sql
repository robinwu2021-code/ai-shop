-- 班次、钱箱、日结的商户端接口（TDD-班次钱箱日结上服务端 §2.6）：登记接口资源与固定权限规则。只有数据，不建表；权限码都是现有的。
-- 库里的规则要求权限码有一条已实现的功能点（JdbcResourceStore.fixedPermission），否则规则作废、人人被拒；
-- pos:shift:own 在 V766 已登记，这里补 pos:cash:out、pos:shift:dayend 两条。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'pos:cash:out','BIZ_ROLE_PERMS','从钱箱取出现金、现金进出','pos:cash:out','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='pos:cash:out');

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'pos:shift:dayend','BIZ_ROLE_PERMS','日结','pos:shift:dayend','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='pos:shift:dayend');

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/cash-shift/open','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#open','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/cash-shift/open');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/cash-shift/open'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/cash-shift/close','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#close','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/cash-shift/close');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/cash-shift/close'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/cash-shift/current','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#current','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/cash-shift/current');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/cash-shift/current'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/cash-shift/get','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#get','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/cash-shift/get');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/cash-shift/get'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/cash-shift/list','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#list','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/cash-shift/list');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/cash-shift/list'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/cash-entry/create','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#record','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/cash-entry/create');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:cash:out','pos:cash:out','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/cash-entry/create'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/cash-entry/list','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#entries','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/cash-entry/list');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/cash-entry/list'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/cash-count/create','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizCashShiftController#count','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/cash-count/create');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/cash-count/create'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/day-close/create','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDayCloseController#close','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='POST' AND pattern='/biz/day-close/create');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:dayend','pos:shift:dayend','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern='/biz/day-close/create'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/day-close/get','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDayCloseController#get','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/day-close/get');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:dayend','pos:shift:dayend','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/day-close/get'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/day-close/list','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizDayCloseController#list','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/day-close/list');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:dayend','pos:shift:dayend','SYS:V778','SYS:V778'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/day-close/list'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
