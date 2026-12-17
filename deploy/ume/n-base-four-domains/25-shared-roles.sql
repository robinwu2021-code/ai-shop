-- MySQL 9 / n_base. Install after the shared-role service, before 26, with role writes paused.
-- Keep mch_role_local_on_create: the legacy '*' rows may carry broader historical rights.
DROP TRIGGER IF EXISTS mch_core_roles_on_create;
DROP TRIGGER IF EXISTS mch_system_role_publish;
DROP PROCEDURE IF EXISTS project_system_role;
DELIMITER //
CREATE PROCEDURE project_system_role(IN src VARCHAR(32), IN revision INT UNSIGNED)
SQL SECURITY INVOKER
BEGIN
    DECLARE rid VARCHAR(32);
    DECLARE label_name VARCHAR(32);
    SET rid=CONCAT('SYS_',IF(CHAR_LENGTH(src)<=28,src,LEFT(SHA2(src,256),28)));
    SELECT display_name INTO label_name FROM mch_role_template_rev
      WHERE tenant_no='MAIN' AND template_code=src AND rev=revision AND published_at IS NOT NULL;
    IF label_name IS NULL OR src='OWNER' OR NOT EXISTS (
        SELECT 1 FROM mch_role_template_point WHERE tenant_no='MAIN' AND template_code=src AND rev=revision
    ) OR EXISTS (
        SELECT 1 FROM mch_role WHERE tenant_no='MAIN' AND role_code=rid
            AND (entity_no<>'@SYSTEM' OR NOT (template_code <=> src))
    ) THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Invalid shared role or reserved role code'; END IF;
    IF NOT EXISTS (SELECT 1 FROM mch_role WHERE tenant_no='MAIN' AND entity_no='@SYSTEM' AND role_code=rid) THEN
        INSERT INTO mch_role(tenant_no,entity_no,role_code,name,builtin,origin_kind,template_code,adopted_rev,created_by)
        VALUES ('MAIN','@SYSTEM',rid,label_name,1,'SYSTEM',src,revision,'SYS:roles');
    ELSE
        UPDATE mch_role SET name=label_name,adopted_rev=revision,version=version+1,updated_by='SYS:roles'
          WHERE tenant_no='MAIN' AND entity_no='@SYSTEM' AND role_code=rid AND adopted_rev<>revision;
    END IF;
    DELETE FROM mch_role_point WHERE tenant_no='MAIN' AND entity_no='@SYSTEM' AND role_code=rid;
    INSERT INTO mch_role_point(tenant_no,entity_no,role_code,perm_code,granted_at,created_by)
        SELECT 'MAIN','@SYSTEM',rid,perm_code,NOW(3),'SYS:roles' FROM mch_role_template_point
        WHERE tenant_no='MAIN' AND template_code=src AND rev=revision;
END//
CREATE TRIGGER mch_system_role_publish AFTER UPDATE ON mch_role_template FOR EACH ROW
BEGIN
    IF NEW.tenant_no='MAIN' AND NEW.published_rev IS NOT NULL AND NOT (NEW.published_rev <=> OLD.published_rev) THEN
        CALL project_system_role(NEW.template_code,NEW.published_rev);
    END IF;
END//
DROP PROCEDURE IF EXISTS seed_system_roles//
CREATE PROCEDURE seed_system_roles()
SQL SECURITY INVOKER
BEGIN
    DECLARE done BOOLEAN DEFAULT FALSE;
    DECLARE code_value VARCHAR(32);
    DECLARE rev_value INT;
    DECLARE releases CURSOR FOR SELECT template_code,published_rev FROM mch_role_template
        WHERE tenant_no='MAIN' AND published_rev IS NOT NULL ORDER BY sort_no,template_code;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done=TRUE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
    START TRANSACTION;
    OPEN releases;
    seed_loop: LOOP
        FETCH releases INTO code_value,rev_value;
        IF done THEN LEAVE seed_loop; END IF;
        CALL project_system_role(code_value,rev_value);
    END LOOP;
    CLOSE releases;
    COMMIT;
END//
DELIMITER ;
CALL seed_system_roles();
DROP PROCEDURE seed_system_roles;
