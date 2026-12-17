-- MySQL 9 / n_base. Run after 25 under the same write freeze. Never infer identity from display name.
START TRANSACTION;
CREATE TEMPORARY TABLE role_merge AS
SELECT l.id,l.entity_no,l.role_code AS old_code,b.role_code AS new_code
FROM mch_role l
JOIN mch_role_local ml ON ml.tenant_no=l.tenant_no AND ml.entity_no=l.entity_no
JOIN mch_role b ON b.tenant_no=l.tenant_no AND b.entity_no='@SYSTEM' AND b.template_code=l.template_code
    AND b.builtin=1 AND b.deleted=0 AND BINARY b.name=BINARY l.name
WHERE l.tenant_no='MAIN' AND l.origin_kind IN ('ADOPTED','LEGACY') AND l.builtin=0 AND l.deleted=0
  AND l.version=0 AND BINARY l.name=BINARY l.adopted_name
  AND (l.origin_kind='LEGACY' OR l.adopted_rev=b.adopted_rev)
  AND NOT EXISTS (SELECT 1 FROM mch_role_point a WHERE a.tenant_no=l.tenant_no AND a.entity_no=l.entity_no
    AND a.role_code=l.role_code AND NOT EXISTS (SELECT 1 FROM mch_role_point p WHERE p.tenant_no=b.tenant_no
      AND p.entity_no=b.entity_no AND p.role_code=b.role_code AND p.perm_code=a.perm_code))
  AND NOT EXISTS (SELECT 1 FROM mch_role_point p WHERE p.tenant_no=b.tenant_no AND p.entity_no=b.entity_no
    AND p.role_code=b.role_code AND NOT EXISTS (SELECT 1 FROM mch_role_point a WHERE a.tenant_no=l.tenant_no
      AND a.entity_no=l.entity_no AND a.role_code=l.role_code AND a.perm_code=p.perm_code))
  AND NOT EXISTS (SELECT 1 FROM mch_grant g JOIN mch_entity e ON e.tenant_no=g.tenant_no
    AND e.management_no=g.management_no WHERE g.tenant_no=l.tenant_no AND e.entity_no=l.entity_no
    AND g.grant_kind='ROLE' AND g.role_code=l.role_code AND g.resource_type<>'STORE'
    AND g.status<>'REVOKED' AND g.deleted=0);
UPDATE mch_grant g JOIN mch_store s ON s.tenant_no=g.tenant_no AND s.store_no=g.resource_no
JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no AND e.management_no=g.management_no
JOIN role_merge m ON m.entity_no=e.entity_no AND m.old_code=g.role_code
SET g.role_code=m.new_code,g.version=g.version+1,g.updated_by='SYS:merge'
WHERE g.tenant_no='MAIN' AND g.resource_type='STORE' AND g.grant_kind='ROLE'
    AND g.deleted=0 AND g.status<>'REVOKED' AND (g.valid_to IS NULL OR g.valid_to>NOW(3));
INSERT INTO mch_role_change_log(tenant_no,entity_no,request_no,actor_no,action_code,target_code,request_hash,after_data,reason)
SELECT 'MAIN',entity_no,CONCAT('merge-',id),'SYS:merge','MERGE',new_code,SHA2(CONCAT(old_code,new_code),256),
    JSON_OBJECT('from',old_code,'to',new_code),'Unchanged shared role' FROM role_merge;
UPDATE mch_role r JOIN role_merge m ON m.id=r.id SET r.deleted=1,r.version=r.version+1,r.updated_by='SYS:merge';
DROP TEMPORARY TABLE role_merge;
COMMIT;
