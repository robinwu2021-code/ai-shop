-- Target n_platform before its V2 supplement enforces NOT NULL on role permission_code.
-- Run in a fresh session without --force.
-- Repair existing STORE/ROLE rows only when a legacy role matches exactly.
-- Preserve the account status and keep the role assignment if a disabled account is later restored.
CREATE TEMPORARY TABLE cutover_role_assertion (
    passed tinyint NOT NULL CHECK (passed = 1)
) ENGINE = InnoDB;

START TRANSACTION;

CREATE TEMPORARY TABLE cutover_store_role AS
WITH owners AS (
    SELECT tenant_no, entity_no, mch_account_no,
           CASE WHEN user_no IS NOT NULL THEN CONCAT('USER:', user_no)
                ELSE CONCAT('MCH:', mch_account_no) END AS owner_actor_no,
           ROW_NUMBER() OVER (PARTITION BY tenant_no, entity_no ORDER BY id) AS owner_rank
    FROM mch_account
    WHERE is_owner = 1 AND status = 'ACTIVE' AND deleted = 0
)
SELECT g.id AS grant_id, e.id AS entity_id, e.tenant_no, e.name AS entity_name,
       e.management_no AS previous_group,
       CONCAT('MG', LEFT(SHA2(CONCAT(e.tenant_no, ':', o.owner_actor_no), 256), 30)) AS target_group,
       CONCAT('MCH:', r.mch_account_no) AS actor_no, o.owner_actor_no, o.mch_account_no AS owner_no,
       COALESCE(g.valid_from, r.created_at) AS valid_from
FROM mch_grant g
JOIN ai_shop_ume.mch_store_role r ON BINARY r.tenant_no = BINARY g.tenant_no
   AND BINARY r.store_no = BINARY g.resource_no AND BINARY r.role = BINARY g.role_code AND r.deleted = 0
   AND (BINARY g.actor_no = BINARY r.mch_account_no OR BINARY g.actor_no = BINARY CONCAT('MCH:', r.mch_account_no))
JOIN mch_store s ON s.tenant_no = g.tenant_no AND s.store_no = g.resource_no AND s.deleted = 0
JOIN mch_entity e ON e.tenant_no = s.tenant_no AND e.entity_no = s.entity_no AND e.deleted = 0
JOIN owners o ON o.tenant_no = e.tenant_no AND o.entity_no = e.entity_no AND o.owner_rank = 1
JOIN mch_account a ON a.tenant_no = e.tenant_no AND a.entity_no = e.entity_no
   AND BINARY a.mch_account_no = BINARY r.mch_account_no
   AND a.status IN ('ACTIVE', 'DISABLED') AND a.deleted = 0
WHERE g.resource_type = 'STORE' AND g.grant_kind = 'ROLE' AND g.status = 'ACTIVE' AND g.deleted = 0;

SELECT COUNT(*), COUNT(DISTINCT grant_id) INTO @scoped_roles, @distinct_grants
FROM cutover_store_role;

INSERT INTO cutover_role_assertion
SELECT @scoped_roles =
       (SELECT COUNT(*) FROM ai_shop_ume.mch_store_role WHERE deleted = 0)
   AND @scoped_roles =
       (SELECT COUNT(*) FROM mch_grant
        WHERE resource_type = 'STORE' AND grant_kind = 'ROLE' AND status = 'ACTIVE' AND deleted = 0)
   AND @distinct_grants = @scoped_roles;

INSERT INTO cutover_role_assertion
SELECT NOT EXISTS (
    SELECT 1 FROM cutover_store_role x
    LEFT JOIN mch_group m ON m.tenant_no = x.tenant_no AND BINARY m.management_no = BINARY x.target_group
    WHERE (x.previous_group IS NOT NULL AND BINARY x.previous_group <> BINARY x.target_group)
       OR x.valid_from IS NULL
       OR (m.id IS NOT NULL AND (BINARY m.owner_actor_no <> BINARY x.owner_actor_no OR m.deleted <> 0 OR m.status <> 'ACTIVE'))
);

INSERT INTO mch_group (tenant_no, management_no, name, owner_actor_no, status, bootstrap_source_account_no, auth_revision)
SELECT x.tenant_no, x.target_group, MIN(x.entity_name), x.owner_actor_no, 'ACTIVE', MIN(x.owner_no), 0
FROM cutover_store_role x
LEFT JOIN mch_group m ON m.tenant_no = x.tenant_no AND BINARY m.management_no = BINARY x.target_group
WHERE m.id IS NULL
GROUP BY x.tenant_no, x.target_group, x.owner_actor_no;

UPDATE mch_entity e JOIN cutover_store_role x ON e.id = x.entity_id
SET e.management_no = x.target_group, e.version = e.version + 1
WHERE e.management_no IS NULL;

UPDATE mch_grant g JOIN cutover_store_role x ON g.id = x.grant_id
SET g.management_no = x.target_group, g.actor_no = x.actor_no, g.permission_code = '',
    g.valid_from = x.valid_from, g.version = g.version + 1
WHERE NOT (BINARY g.management_no <=> BINARY x.target_group AND BINARY g.actor_no <=> BINARY x.actor_no
    AND g.permission_code <=> '' AND g.valid_from <=> x.valid_from);

-- Preserve retired grant history. The V2 DDL requires the ROLE sentinel on every row.
UPDATE mch_grant
SET permission_code = '', version = version + 1
WHERE grant_kind = 'ROLE' AND status = 'REVOKED' AND deleted = 1 AND permission_code IS NULL;

INSERT INTO cutover_role_assertion
SELECT NOT EXISTS (SELECT 1 FROM mch_grant WHERE permission_code IS NULL OR role_code IS NULL);

INSERT INTO cutover_role_assertion
SELECT COUNT(*) = @scoped_roles
FROM cutover_store_role x
JOIN mch_grant g ON g.id = x.grant_id AND BINARY g.management_no = BINARY x.target_group
   AND BINARY g.actor_no = BINARY x.actor_no AND g.valid_from IS NOT NULL
JOIN mch_entity e ON e.id = x.entity_id AND BINARY e.management_no = BINARY x.target_group
JOIN mch_group m ON m.tenant_no = x.tenant_no AND BINARY m.management_no = BINARY x.target_group
   AND m.deleted = 0 AND m.status = 'ACTIVE';

COMMIT;
