-- n_base · 店长重发门店型员工临时密码 biz:staff:pwd-reset（19 号方案 §15.3；TDD-门店代码登录；对应 V755）
--
-- 为什么另起一份、不追加到 14：14 已在 12-13 窗口对 .61 执行过、sha256 记在 v2-166-release/README.md；
-- 追加会让已执行的脚本与记录对不上（22 号合并任务：新增权限码用新脚本）。
--
-- 何时跑：新版本 ai-shop 启动之前或之后都可以（判权实时读 mch_role_point，旧包不认识这个码也无害）。库为 n_base。
-- 只动预置角色（entity_no='*'）；商家自建角色不动（这个码也不进自定义角色，见 BizPerms.assignableCodes）。可重复执行。
-- 须用户批准后执行（生产种子）。
--
-- 跑前看一眼（只读）：
--   SELECT point_code FROM sys_function_point WHERE point_code='biz:staff:pwd-reset';
--   SELECT role_code, perm_code FROM mch_role_point WHERE entity_no='*' AND perm_code='biz:staff:pwd-reset';
--
-- 回退：
--   DELETE FROM mch_role_point WHERE entity_no='*' AND role_code='MANAGER' AND perm_code='biz:staff:pwd-reset'
--      AND created_by='SYS:staff_pwd_reset';
--   （功能点留着无害：/biz/role-perms 不列出它，assignableCodes 已排除）

START TRANSACTION;

INSERT INTO sys_function_point (point_code, function_code, name, perm_code, backend_status, ui_ready, ui_kind, point_type, sort,
                                tenant_no, created_at, updated_at)
SELECT 'biz:staff:pwd-reset', 'BIZ_ROLE_PERMS', '重发员工临时密码', 'biz:staff:pwd-reset', 'IMPLEMENTED', 1, 'INLINE', 'ACTION', 810,
       'MAIN', NOW(), NOW()
  FROM DUAL
 WHERE EXISTS (SELECT 1 FROM sys_function f WHERE f.end_code = 'BIZ' AND f.function_code = 'BIZ_ROLE_PERMS')
   AND NOT EXISTS (SELECT 1 FROM sys_function_point x WHERE x.point_code = 'biz:staff:pwd-reset');

INSERT INTO mch_role_point (tenant_no, entity_no, role_code, perm_code, granted_at, created_by, updated_by)
SELECT 'MAIN', '*', 'MANAGER', 'biz:staff:pwd-reset', NOW(3), 'SYS:staff_pwd_reset', 'SYS:staff_pwd_reset'
  FROM DUAL
 WHERE EXISTS (SELECT 1 FROM mch_role r WHERE r.entity_no = '*' AND r.role_code = 'MANAGER')
   AND NOT EXISTS (SELECT 1 FROM mch_role_point x WHERE x.entity_no = '*' AND x.role_code = 'MANAGER'
                   AND x.perm_code = 'biz:staff:pwd-reset');

COMMIT;
SELECT role_code, COUNT(*) AS perms FROM mch_role_point WHERE entity_no = '*' AND role_code IN ('MANAGER','CLERK') GROUP BY role_code;
