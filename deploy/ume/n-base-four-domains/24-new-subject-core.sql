-- n_base / MySQL 9. Run after 22-new-subject-local.sql.
-- Rollback for future entities: DROP TRIGGER IF EXISTS mch_core_roles_on_create;
DELIMITER $$
CREATE TRIGGER IF NOT EXISTS mch_core_roles_on_create
AFTER INSERT ON mch_entity FOR EACH ROW FOLLOWS mch_role_local_on_create
BEGIN
    IF NEW.tenant_no='MAIN' AND NEW.entity_no<>'*' AND NEW.deleted=0 AND EXISTS (
        SELECT 1 FROM mch_role_local WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no
    ) THEN
        -- No store exists yet. Only universal core releases with baseline permissions qualify.
        INSERT INTO mch_role (tenant_no,entity_no,role_code,name,builtin,origin_kind,template_code,
                              adopted_rev,reviewed_rev,adopted_name,adopted_at,created_by)
        SELECT NEW.tenant_no,NEW.entity_no,CONCAT('R',HEX(RANDOM_BYTES(12))),display_name,0,
               'ADOPTED',template_code,rev,rev,display_name,NOW(3),'SYS:CORE'
        FROM (
            SELECT t.template_code,r.rev,r.display_name,
                   ROW_NUMBER() OVER (PARTITION BY TRIM(r.display_name)
                                      ORDER BY t.template_code='MANAGER' DESC) AS name_rank
            FROM mch_role_template t JOIN mch_role_template_rev r
              ON r.tenant_no=t.tenant_no AND r.template_code=t.template_code AND r.rev=t.published_rev
            WHERE t.tenant_no=NEW.tenant_no AND t.template_code IN ('MANAGER','CLERK')
              AND t.availability='OPEN' AND t.audience='ALL' AND r.published_at IS NOT NULL
              AND COALESCE(r.applicability->>'$.industry','')=''
              AND COALESCE(r.applicability->>'$.tier','')=''
              AND EXISTS (SELECT 1 FROM mch_role_template_point p WHERE p.tenant_no=r.tenant_no
                          AND p.template_code=r.template_code AND p.rev=r.rev)
              AND NOT EXISTS (
                  SELECT 1 FROM mch_role_template_point p WHERE p.tenant_no=r.tenant_no
                    AND p.template_code=r.template_code AND p.rev=r.rev
                    AND NOT ((p.template_code='MANAGER' AND p.perm_code IN ('biz:order:view','pos:shift:others'))
                          OR (p.template_code='CLERK' AND p.perm_code IN
                              ('biz:order:create','pay:cash:receive','pos:shift:own')))
              )
        ) eligible WHERE name_rank=1;

        INSERT INTO mch_role_point (tenant_no,entity_no,role_code,perm_code,granted_at)
        SELECT m.tenant_no,m.entity_no,m.role_code,p.perm_code,m.adopted_at
        FROM mch_role m JOIN mch_role_template_point p ON p.tenant_no=m.tenant_no
            AND p.template_code=m.template_code AND p.rev=m.adopted_rev
        WHERE m.tenant_no=NEW.tenant_no AND m.entity_no=NEW.entity_no AND m.created_by='SYS:CORE';

        INSERT INTO mch_role_change_log (tenant_no,entity_no,request_no,actor_no,action_code,
                                         target_code,request_hash,after_data,reason)
        SELECT tenant_no,entity_no,CONCAT('CORE-',template_code),'SYS:CORE','ADOPT',role_code,
               SHA2(CONCAT_WS('/',entity_no,template_code,adopted_rev),256),
               JSON_OBJECT('templateCode',template_code,'rev',adopted_rev,'name',name),
               'New merchant core roles'
        FROM mch_role WHERE tenant_no=NEW.tenant_no AND entity_no=NEW.entity_no AND created_by='SYS:CORE';
    END IF;
END$$
DELIMITER ;
