-- 门店范围仍由网关检查。保留禁用状态，仅转换既有建单规则。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT 'biz:customer','BIZ_ROLE_PERMS','会员管理','biz:customer','IMPLEMENTED',0,'NONE','ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM sys_function_point WHERE point_code='biz:customer');

-- 全量重放 V762 时可能再次补入原单码种子。只清理未经编辑的重复种子。
DELETE FROM sys_api_action_rule
WHERE selector='STATIC' AND match_value='biz:order:create' AND perm_code='biz:order:create'
  AND created_by='SYS:V762' AND updated_by='SYS:V762' AND version=0 AND status='ENABLED'
  AND resource_id IN (SELECT resource_id FROM (
      SELECT DISTINCT a.resource_id FROM sys_api_action_rule a JOIN sys_api_resource r ON r.id=a.resource_id
      WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/store/snapshots/members'
        AND r.handler='ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot'
        AND a.selector='ALL' AND a.match_value='biz:order:create' AND a.perm_code='biz:order:create'
  ) converted);

UPDATE sys_api_action_rule SET selector='ALL',version=version+1,updated_by='V763',updated_at=CURRENT_TIMESTAMP
WHERE selector='STATIC' AND match_value='biz:order:create' AND perm_code='biz:order:create'
AND resource_id IN (SELECT id FROM sys_api_resource WHERE end_code='biz' AND method='GET'
    AND pattern='/biz/store/snapshots/members' AND handler='ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot');

INSERT INTO sys_api_action_rule(resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,'ALL','biz:customer','biz:customer','V763','V763' FROM sys_api_resource r
WHERE r.end_code='biz' AND r.method='GET' AND r.pattern='/biz/store/snapshots/members'
  AND r.handler='ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id
      AND a.selector='ALL' AND a.match_value='biz:customer');
