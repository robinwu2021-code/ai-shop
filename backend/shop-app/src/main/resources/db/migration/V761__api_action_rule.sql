-- 在网关资源所属的基础库执行。保留既有资源 ID、人工停用、规则与审计，不重置配置。
CREATE TABLE IF NOT EXISTS sys_api_action_rule (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    resource_id BIGINT NOT NULL,
    selector VARCHAR(48) NOT NULL,
    match_value VARCHAR(64) NOT NULL,
    perm_code VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(32) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(32) NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_api_action UNIQUE (resource_id, selector, match_value)
);

INSERT INTO sys_function (function_code,name,end_code,sort,enabled,tenant_no,created_at,updated_at)
SELECT 'BIZ_ROLE_PERMS','商家权限','BIZ',0,1,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function WHERE end_code='BIZ' AND function_code='BIZ_ROLE_PERMS');

INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT p.code,'BIZ_ROLE_PERMS',p.label,p.code,'IMPLEMENTED',0,'NONE','ACTION',p.seq,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM (SELECT 'pay:cash:receive' code,'确认线下实收' label,330 seq
      UNION ALL SELECT 'mch:pay:offline:record','记录 App 外收款',650) p
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point f WHERE f.point_code=p.code);

INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz','POST','/biz/payment/offline-records','SCAN','LOCAL','DEFER',
       'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#record','ENABLED',0
WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource
                  WHERE end_code='biz' AND method='POST' AND pattern='/biz/payment/offline-records');

INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'PAYMENT_METHOD',v.action_value,v.code,'SYS:V761','SYS:V761'
FROM sys_api_resource r
CROSS JOIN (SELECT 'CASH' action_value, 'pay:cash:receive' code
            UNION ALL SELECT 'BANK_TRANSFER','mch:pay:offline:record'
            UNION ALL SELECT 'EXTERNAL_POS','mch:pay:offline:record'
            UNION ALL SELECT 'OTHER','mch:pay:offline:record') v
WHERE r.end_code='biz' AND r.method='POST' AND r.pattern IN ('/biz/payment/offline-records')
  AND r.source='SCAN' AND r.location='LOCAL'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id
                  AND a.selector='PAYMENT_METHOD' AND a.match_value=v.action_value);
