-- 店长预置角色补导出经营报表 biz:report:export（16 号权限方案第一部分 §4-①；TDD-POS统一登录与角色权限 S-1）。
-- 功能点早已登记（05 号种子）；只改预置角色（entity_no='*'），可重复执行。与 BizPerms.ROLE_PERMS 一致，由 BizRoleSeedTest 对账。
-- 生产 n_base 对应 deploy/ume/n-base-four-domains/14-pos-unified-auth-perms.sql（须用户批准）。
UPDATE mch_role SET perms=JSON_ARRAY_APPEND(perms,'$','biz:report:export'),updated_at=CURRENT_TIMESTAMP,version=version+1 WHERE entity_no='*' AND builtin=1 AND role_code='MANAGER' AND deleted=0 AND JSON_CONTAINS(perms,JSON_QUOTE('biz:report:export'))=0;
