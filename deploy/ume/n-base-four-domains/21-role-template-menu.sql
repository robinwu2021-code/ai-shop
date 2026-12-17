-- n_base. Preserve existing operations grants. Only existing role managers can view the new tab.
INSERT INTO sys_role_point (tenant_no, role_code, point_code, end_code, created_at, updated_at)
SELECT DISTINCT p.tenant_no, p.role_code, 'OPS_IAM__TAB_TEMPLATES', 'OPS', NOW(), NOW()
FROM sys_role_point p
WHERE p.tenant_no='MAIN' AND p.end_code='OPS' AND p.point_code='OPS_IAM__TAB_ROLES' AND p.deleted=0
AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.tenant_no=p.tenant_no AND x.role_code=p.role_code
                AND x.end_code='OPS' AND x.point_code='OPS_IAM__TAB_TEMPLATES');

INSERT INTO sys_role_point (tenant_no, role_code, point_code, end_code, created_at, updated_at)
SELECT DISTINCT p.tenant_no, p.role_code, 'ACT__IAM_TEMPLATE_EDIT', 'OPS', NOW(), NOW()
FROM sys_role_point p
WHERE p.tenant_no='MAIN' AND p.end_code='OPS' AND p.point_code='OPS_IAM__TAB_ROLES' AND p.deleted=0
AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.tenant_no=p.tenant_no AND x.role_code=p.role_code
                AND x.end_code='OPS' AND x.point_code='ACT__IAM_TEMPLATE_EDIT');

INSERT INTO sys_role_point (tenant_no, role_code, point_code, end_code, created_at, updated_at)
SELECT DISTINCT p.tenant_no, p.role_code, 'ACT__IAM_TEMPLATE_PUBLISH', 'OPS', NOW(), NOW()
FROM sys_role_point p
WHERE p.tenant_no='MAIN' AND p.end_code='OPS' AND p.point_code='OPS_IAM__TAB_ROLES' AND p.deleted=0
AND NOT EXISTS (SELECT 1 FROM sys_role_point x WHERE x.tenant_no=p.tenant_no AND x.role_code=p.role_code
                AND x.end_code='OPS' AND x.point_code='ACT__IAM_TEMPLATE_PUBLISH');
