-- 只补本人交班能力，不扩大全店订单与支付流水的授权。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'pos:shift:own','BIZ_ROLE_PERMS','开班和交自己的班','pos:shift:own','IMPLEMENTED',1,'INLINE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='pos:shift:own');

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','GET','/biz/payment/shift-cash','SCAN','LOCAL','POINT',
       'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#ownCash','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource WHERE end_code='biz' AND method='GET' AND pattern='/biz/payment/shift-cash');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'STATIC','pos:shift:own','pos:shift:own','SYS:V765','SYS:V765'
FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/payment/shift-cash'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id);
