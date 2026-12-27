-- 内嵌支付域与 OpsEntitlementLifecycleController 已迁出。沿用 V784 的灰显方式，
-- 保留功能点和原角色关联。异常通知仍按 ops:pay:ent:read 选人。
UPDATE sys_function_point SET backend_status='NOT_IMPLEMENTED', perm_code=NULL, updated_at=CURRENT_TIMESTAMP
WHERE deleted=0 AND function_code='OPS_FINANCE' AND point_type='ACTION'
  AND ((point_code='ACT__PAY_ENT_FREEZE' AND perm_code='ops:pay:ent:freeze')
    OR (point_code='ACT__PAY_ENT_RECOVER' AND perm_code='ops:pay:ent:recover')
    OR (point_code='ACT__PAY_ENT_VERIFY' AND perm_code='ops:pay:ent:verify'));
