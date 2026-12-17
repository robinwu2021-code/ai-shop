-- 收银员只读本店在售商品，不授予库存管理权限。
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/register/products','SCAN','LOCAL','DEFER',
       'ai.neargo.shop.product.api.biz.BizGoodsQueryController#registerProducts','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/register/products');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','biz:order:create','biz:order:create','SYS:V764','SYS:V764'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/register/products'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
