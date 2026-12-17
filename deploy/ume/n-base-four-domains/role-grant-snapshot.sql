-- n_base. Supply SET @subject_no='...'; in this session. Use UTC and the same @as_of for both exports.
-- Includes pending roles and store direct grants. No personal identifiers in output except a hashed actor key.
SET @as_of=COALESCE(@as_of,UTC_TIMESTAMP(3));
START TRANSACTION READ ONLY;
SELECT g.id, SHA2(g.actor_no,256) AS actor_digest, g.management_no, g.resource_type, g.resource_no,
       g.grant_kind, g.role_code, g.status, g.valid_from, g.valid_to, g.version,
       r.name, CASE WHEN g.grant_kind='PERMISSION' THEN g.permission_code ELSE p.perm_code END AS permission_code
FROM mch_grant g
JOIN mch_store s ON s.tenant_no=g.tenant_no AND s.store_no=g.resource_no AND s.deleted=0
JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no
    AND e.management_no=g.management_no AND e.deleted=0
LEFT JOIN mch_role_local ml ON ml.tenant_no=s.tenant_no AND ml.entity_no=s.entity_no
LEFT JOIN mch_role r ON r.tenant_no=g.tenant_no AND r.role_code=g.role_code AND g.grant_kind='ROLE'
    AND r.deleted=0 AND (r.entity_no=e.entity_no OR r.entity_no='@SYSTEM' OR (ml.entity_no IS NULL AND r.entity_no='*'
        AND NOT EXISTS (SELECT 1 FROM mch_role l WHERE l.tenant_no=e.tenant_no AND l.entity_no=e.entity_no
            AND l.role_code=g.role_code AND l.deleted=0)))
LEFT JOIN mch_role_point p ON p.tenant_no=r.tenant_no AND p.entity_no=r.entity_no AND p.role_code=r.role_code
WHERE g.tenant_no='MAIN' AND e.entity_no=@subject_no AND g.resource_type='STORE' AND g.deleted=0
  AND g.status<>'REVOKED' AND (g.valid_to IS NULL OR g.valid_to>@as_of)
ORDER BY g.id,permission_code;
COMMIT;
