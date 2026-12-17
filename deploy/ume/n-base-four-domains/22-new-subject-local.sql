-- n_base / MySQL 9. Optional final rollout step after all application nodes support local roles.
-- Disable for future signups with DROP TRIGGER mch_role_local_on_create. Never clear existing markers.
CREATE TRIGGER IF NOT EXISTS mch_role_local_on_create
AFTER INSERT ON mch_entity FOR EACH ROW
INSERT INTO mch_role_local (tenant_no,entity_no)
SELECT NEW.tenant_no,NEW.entity_no FROM DUAL
WHERE NEW.tenant_no='MAIN' AND NEW.entity_no<>'*' AND NEW.deleted=0;
