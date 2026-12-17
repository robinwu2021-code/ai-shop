-- n_base / MySQL 9. Install once. Execute CALL migrate_local_roles('...') during a role write freeze.
-- Exclude unsupported scopes instead of silently broadening them. Never mutate mch_grant.
DROP PROCEDURE IF EXISTS migrate_local_roles;
DELIMITER //
CREATE PROCEDURE migrate_local_roles(IN subject_no VARCHAR(32))
SQL SECURITY INVOKER
proc: BEGIN
  DECLARE grp VARCHAR(32);
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    DROP TEMPORARY TABLE IF EXISTS role_snapshot;
    RESIGNAL;
  END;
  START TRANSACTION;
  SELECT management_no INTO grp FROM mch_entity
    WHERE tenant_no='MAIN' AND entity_no=subject_no AND deleted=0 FOR UPDATE;
  IF grp IS NULL OR subject_no='*' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unknown subject'; END IF;
  IF EXISTS (SELECT 1 FROM mch_role_local WHERE tenant_no='MAIN' AND entity_no=subject_no) THEN
    COMMIT;
    LEAVE proc;
  END IF;
  IF EXISTS (SELECT 1 FROM mch_grant g LEFT JOIN mch_store s ON s.store_no=g.resource_no
       AND s.tenant_no=g.tenant_no AND s.deleted=0
       WHERE g.tenant_no='MAIN' AND g.management_no=grp AND g.grant_kind='ROLE'
         AND g.deleted=0 AND g.status<>'REVOKED' AND (g.valid_to IS NULL OR g.valid_to>UTC_TIMESTAMP(3))
         AND (g.resource_type<>'STORE' OR s.entity_no IS NULL OR g.role_code IS NULL OR g.role_code='OWNER')) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unresolved grant, review required';
  END IF;
  CREATE TEMPORARY TABLE role_snapshot AS
    SELECT DISTINCT g.role_code, r.name, p.perm_code
    FROM mch_grant g JOIN mch_store s ON s.tenant_no=g.tenant_no AND s.store_no=g.resource_no
    LEFT JOIN mch_role l ON l.tenant_no=g.tenant_no AND l.entity_no=subject_no AND l.role_code=g.role_code AND l.deleted=0
    LEFT JOIN mch_role r ON r.tenant_no=g.tenant_no AND r.entity_no='*' AND r.role_code=g.role_code AND r.deleted=0
    LEFT JOIN mch_role_point p ON p.tenant_no=r.tenant_no AND p.entity_no=r.entity_no AND p.role_code=r.role_code
    WHERE g.tenant_no='MAIN' AND g.management_no=grp AND g.grant_kind='ROLE' AND g.resource_type='STORE'
      AND g.deleted=0 AND g.status<>'REVOKED' AND (g.valid_to IS NULL OR g.valid_to>UTC_TIMESTAMP(3))
      AND s.deleted=0 AND s.entity_no=subject_no AND l.id IS NULL;
  IF EXISTS (SELECT 1 FROM role_snapshot WHERE name IS NULL OR perm_code IS NULL OR perm_code IN ('*','biz:store:admin'))
     THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unknown or privileged role'; END IF;
  IF EXISTS (SELECT 1 FROM role_snapshot r JOIN mch_role_point p ON p.tenant_no='MAIN'
        AND p.entity_no=subject_no AND p.role_code=r.role_code) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unsafe or missing definition';
  END IF;
  INSERT INTO mch_role(tenant_no,entity_no,role_code,name,builtin,origin_kind,template_code,adopted_name,adopted_at,created_by)
    SELECT DISTINCT 'MAIN',subject_no,role_code,name,0,'LEGACY',role_code,name,NOW(3),'SYS:local' FROM role_snapshot;
  INSERT INTO mch_role_point(tenant_no,entity_no,role_code,perm_code,granted_at,created_by)
    SELECT 'MAIN',subject_no,role_code,perm_code,NOW(3),'SYS:local' FROM role_snapshot;
  IF EXISTS (SELECT 1 FROM role_snapshot x LEFT JOIN mch_role_point p ON p.tenant_no='MAIN'
      AND p.entity_no=subject_no AND p.role_code=x.role_code AND p.perm_code=x.perm_code WHERE p.id IS NULL) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Role copy mismatch';
  END IF;
  INSERT INTO mch_role_local(tenant_no,entity_no) VALUES ('MAIN',subject_no);
  DROP TEMPORARY TABLE role_snapshot;
  COMMIT;
END//
DELIMITER ;
