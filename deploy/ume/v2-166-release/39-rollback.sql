-- 39 回退：撤销 39-merchant-login-migrate.sql，让旧包能继续用。库为 n_base。只在新包回退时用；先停新包，跑本脚本，再起旧包。须用户批准后执行。
--     还原集团所有人（USER:<会员号>），清空成员行与主体上的商家登录人，删掉 39 建的登录人与凭证，吊销商家会话。38 的表和列保留。
--     不还原：39 补的员工编号（旧包也能用，员工可能已经记住）。
--     会丢：切换后老板 / 员工在新包里改过的密码、手机、Email（旧包读 usr_*，那里还是切换前的值）。
--     旧包认不得的：切换后新注册的老板、新加的员工、移转给别人的主体 —— 第 0 步列出数量，不阻止回退，要人工处理。
-- 可重复执行；回退后可以再跑 39。用 mysql 客户端整份跑，不要加 --force。

SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 10;

-- 0. 回退前先看（只读）：后三项非 0 表示切换后有新数据，旧包看不到，先记下名单
SELECT DATABASE() AS db,
  (SELECT COUNT(*) FROM mch_login WHERE created_by = 'SCRIPT-39') AS migrated_logins,
  (SELECT COUNT(*) FROM mch_login WHERE COALESCE(created_by, '') <> 'SCRIPT-39' AND scope_entity_no IS NULL) AS new_owner_logins,
  (SELECT COUNT(*) FROM mch_login WHERE COALESCE(created_by, '') <> 'SCRIPT-39' AND scope_entity_no IS NOT NULL) AS new_staff_logins,
  (SELECT COUNT(*) FROM mch_entity e JOIN mch_login l ON l.login_no = e.owner_login_no
    WHERE NOT (l.migrated_from_user_no <=> e.owner_user_no)) AS entities_old_package_misreads;

START TRANSACTION;
SET @migrated = (SELECT COUNT(*) FROM mch_login WHERE created_by = 'SCRIPT-39');
UPDATE mch_group g JOIN mch_login l ON g.owner_actor_no = CONCAT('USER:', l.login_no) AND l.created_by = 'SCRIPT-39' AND l.scope_entity_no IS NULL
   SET g.owner_actor_no = CONCAT('USER:', l.migrated_from_user_no);
UPDATE mch_account a JOIN mch_login l ON l.login_no = a.login_no AND l.created_by = 'SCRIPT-39' SET a.login_no = NULL;
UPDATE mch_entity e JOIN mch_login l ON l.login_no = e.owner_login_no AND l.created_by = 'SCRIPT-39' SET e.owner_login_no = NULL;
UPDATE mch_entity_apply p JOIN mch_login l ON l.login_no = p.applicant_login_no AND l.created_by = 'SCRIPT-39' SET p.applicant_login_no = NULL;
UPDATE mch_entity_creation_request r JOIN mch_login l ON l.login_no = r.applicant_login_no AND l.created_by = 'SCRIPT-39' SET r.applicant_login_no = NULL;
DELETE c FROM mch_login_credential c JOIN mch_login l ON l.login_no = c.login_no WHERE l.created_by = 'SCRIPT-39';
DELETE FROM mch_login WHERE created_by = 'SCRIPT-39';
UPDATE mch_session SET revoked_at = NOW(), revoke_reason = 'MERCHANT_LOGIN_ROLLBACK' WHERE revoked_at IS NULL AND @migrated > 0;
COMMIT;

-- 复核：都应为 0
SELECT (SELECT COUNT(*) FROM mch_login WHERE created_by = 'SCRIPT-39') AS logins_left,
  (SELECT COUNT(*) FROM mch_group WHERE owner_actor_no LIKE 'USER:MLGO%') AS groups_left,
  (SELECT COUNT(*) FROM mch_account WHERE login_no LIKE 'MLGO%' OR login_no LIKE 'MLGS%') AS accounts_left;
