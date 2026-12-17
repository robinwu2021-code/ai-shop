-- 店长重发门店型员工临时密码 biz:staff:pwd-reset（19 号方案 §15.3；TDD-门店代码登录）。
-- 店长预置有，店员没有；只改预置角色（entity_no='*'），可重复执行。与 BizPerms.ROLE_PERMS 一致，由 BizRoleSeedTest 对账。
-- 生产 n_base 对应 deploy/ume/n-base-four-domains/14-pos-unified-auth-perms.sql（须用户批准）。
UPDATE mch_role SET perms=JSON_ARRAY_APPEND(perms,'$','biz:staff:pwd-reset'),updated_at=CURRENT_TIMESTAMP,version=version+1 WHERE entity_no='*' AND builtin=1 AND role_code='MANAGER' AND deleted=0 AND JSON_CONTAINS(perms,JSON_QUOTE('biz:staff:pwd-reset'))=0;
