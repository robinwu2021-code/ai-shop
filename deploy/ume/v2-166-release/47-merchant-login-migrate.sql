-- 47：商家端独立登录 —— 数据迁移（TDD-商家端独立登录与员工帐号 W7；方案-B端账号员工门店权限表设计 §3.0、§6）。库为 n_base。
--     老板：每个会员号建一个全局登录人；员工：每个成员行建一个本主体登录人。复制手机 / Email / 密码哈希，改写老板身份键，补员工编号，吊销商家会话。
--     usr_* 只读；交易库不碰；历史记录（created_by、收款操作员等）不改，经 mch_login.migrated_from_user_no 反查。
--
-- 前置：46 已执行。先备份 n_base，再停旧包，跑本脚本，然后起新包（旧包认不得改写后的集团所有人）。须用户批准后执行。
-- 执行：用 mysql 客户端整份跑，不要加 --force。核对不过时脚本故意报错中止，什么都没写：
--     Unknown column 'precheck_failed'  = 第 0 步有非 0 项；Unknown column 'postcheck_failed' = 复核不符。断开连接即整体回滚。
-- 可重复执行：只处理还没有登录人的主体与成员行；没有待迁数据时什么都不改，也不吊销会话。
-- 登录人号：老板 MLGO + 会员行 id 补零 12 位，员工 MLGS + 成员行 id 补零 12 位；程序发的号是 MLG + 日期数字，不会相撞。
-- 回退：47-merchant-login-rollback.sql。

SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;
SET SESSION lock_wait_timeout = 5;
SET SESSION innodb_lock_wait_timeout = 10;

DROP TEMPORARY TABLE IF EXISTS tmp47_owner, tmp47_staff, tmp47_cred, tmp47_member, tmp47_code;
CREATE TEMPORARY TABLE tmp47_owner (
  user_no varchar(32) NOT NULL PRIMARY KEY, login_no varchar(32), already tinyint NOT NULL, tenant_no varchar(32),
  display_name varchar(64), market varchar(8), status varchar(10), registered_at datetime, KEY (login_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TEMPORARY TABLE tmp47_staff (
  account_id bigint unsigned NOT NULL PRIMARY KEY, login_no varchar(32) NOT NULL, tenant_no varchar(32), entity_no varchar(32) NOT NULL,
  member_no varchar(32), user_no varchar(32), display_name varchar(64), phone varchar(32), email varchar(191),
  pwd_change_required tinyint, temp_pwd_expires_at datetime(3), pwd_set_by varchar(32), KEY (login_no), KEY (member_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TEMPORARY TABLE tmp47_cred (
  id bigint unsigned NOT NULL AUTO_INCREMENT PRIMARY KEY, login_no varchar(32) NOT NULL, tenant_no varchar(32), scope_key varchar(32) NOT NULL,
  member_no varchar(32), cred_type varchar(16) NOT NULL, raw_value varchar(191) NOT NULL, d varchar(191), tw varchar(191),
  cred_value varchar(191) COLLATE utf8mb4_bin, verified_at datetime(3), KEY (login_no), KEY (member_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TEMPORARY TABLE tmp47_member (
  id bigint unsigned NOT NULL AUTO_INCREMENT PRIMARY KEY, user_no varchar(32) NOT NULL, cred_type varchar(16) NOT NULL, raw_value varchar(191) NOT NULL,
  d varchar(191), tw varchar(191), cred_value varchar(191) COLLATE utf8mb4_bin, verified_at datetime(3), KEY (user_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TEMPORARY TABLE tmp47_code (account_id bigint unsigned NOT NULL PRIMARY KEY, code varchar(8) NOT NULL)
  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

START TRANSACTION;

-- ---------------------------------------------------------------- 待迁数据（只写临时表）

INSERT INTO tmp47_owner (user_no, login_no, already, tenant_no, display_name, market, status, registered_at)
SELECT p.owner_user_no, COALESCE(l.login_no, CONCAT('MLGO', LPAD(u.id, 12, '0'))), l.login_no IS NOT NULL, u.tenant_no,
       u.nickname, u.market, IF(u.status IN ('NORMAL', 'ACTIVE') AND u.deleted = 0, 'ACTIVE', 'DISABLED'), u.created_at
  FROM (SELECT DISTINCT owner_user_no FROM mch_entity WHERE owner_login_no IS NULL AND owner_user_no <> '') p
  LEFT JOIN usr_account u ON u.user_no = p.owner_user_no
  LEFT JOIN mch_login l ON l.migrated_from_user_no = p.owner_user_no AND l.scope_entity_no IS NULL AND l.deleted = 0;

INSERT INTO tmp47_staff
SELECT a.id, CONCAT('MLGS', LPAD(a.id, 12, '0')), a.tenant_no, a.entity_no, NULLIF(a.login_user_no, ''),
       COALESCE(NULLIF(a.login_user_no, ''), NULLIF(a.user_no, '')), a.display_name,
       NULLIF(TRIM(a.login_phone), ''), NULLIF(TRIM(a.login_email), ''), a.pwd_change_required, a.temp_pwd_expires_at, a.temp_pwd_issued_by
  FROM mch_account a WHERE a.is_owner = 0 AND a.deleted = 0 AND a.login_no IS NULL;

INSERT INTO tmp47_cred (login_no, tenant_no, scope_key, cred_type, raw_value, verified_at)
SELECT o.login_no, o.tenant_no, '*', i.identity_type, i.identity_value, IF(i.identity_type = 'PASSWORD', COALESCE(i.verified_at, i.updated_at), i.verified_at)
  FROM tmp47_owner o JOIN usr_identity i ON i.user_no = o.user_no AND i.deleted = 0 AND i.identity_type IN ('PHONE', 'EMAIL', 'PASSWORD')
 WHERE o.already = 0 AND o.login_no IS NOT NULL;
INSERT INTO tmp47_cred (login_no, tenant_no, scope_key, member_no, cred_type, raw_value)
SELECT login_no, tenant_no, entity_no, member_no, 'PHONE', phone FROM tmp47_staff WHERE phone IS NOT NULL;
INSERT INTO tmp47_cred (login_no, tenant_no, scope_key, member_no, cred_type, raw_value)
SELECT login_no, tenant_no, entity_no, member_no, 'EMAIL', email FROM tmp47_staff WHERE email IS NOT NULL;
INSERT INTO tmp47_cred (login_no, tenant_no, scope_key, member_no, cred_type, raw_value, verified_at)
SELECT s.login_no, s.tenant_no, s.entity_no, s.member_no, 'PASSWORD', i.identity_value, COALESCE(i.verified_at, i.updated_at)
  FROM tmp47_staff s JOIN usr_identity i ON i.user_no = s.member_no AND i.deleted = 0 AND i.identity_type = 'PASSWORD';
INSERT INTO tmp47_member (user_no, cred_type, raw_value, verified_at)
SELECT DISTINCT i.user_no, i.identity_type, i.identity_value, i.verified_at
  FROM tmp47_staff s JOIN usr_identity i ON i.user_no = s.member_no AND i.deleted = 0 AND i.identity_type IN ('PHONE', 'EMAIL') AND i.verified_at IS NOT NULL;

-- 换算：与 PhoneRegions.e164 同一规则（台湾 09…、大陆 11 位、已是 E.164）；Email 去空格转小写
UPDATE tmp47_cred SET d = REGEXP_REPLACE(raw_value, '[ .()-]', ''), tw = REGEXP_REPLACE(raw_value, '[ .-]', '') WHERE cred_type = 'PHONE';
UPDATE tmp47_cred SET tw = SUBSTRING(tw, 2) WHERE tw LIKE '+886%';
UPDATE tmp47_cred SET tw = IF(SUBSTRING(tw, 4) LIKE '0%', SUBSTRING(tw, 4), CONCAT('0', SUBSTRING(tw, 4))) WHERE tw LIKE '886%';
UPDATE tmp47_cred SET cred_value = CASE
    WHEN cred_type = 'EMAIL' THEN LOWER(TRIM(raw_value))
    WHEN cred_type = 'PASSWORD' THEN raw_value
    WHEN tw REGEXP '^09[0-9]{8}$' THEN CONCAT('+886', SUBSTRING(tw, 2))
    WHEN d REGEXP '^1[3-9][0-9]{9}$' THEN CONCAT('+86', d)
    WHEN d REGEXP '^[+][1-9][0-9]{6,19}$' THEN d END;
UPDATE tmp47_member SET d = REGEXP_REPLACE(raw_value, '[ .()-]', ''), tw = REGEXP_REPLACE(raw_value, '[ .-]', '') WHERE cred_type = 'PHONE';
UPDATE tmp47_member SET tw = SUBSTRING(tw, 2) WHERE tw LIKE '+886%';
UPDATE tmp47_member SET tw = IF(SUBSTRING(tw, 4) LIKE '0%', SUBSTRING(tw, 4), CONCAT('0', SUBSTRING(tw, 4))) WHERE tw LIKE '886%';
UPDATE tmp47_member SET cred_value = CASE
    WHEN cred_type = 'EMAIL' THEN LOWER(TRIM(raw_value))
    WHEN cred_type = 'PASSWORD' THEN raw_value
    WHEN tw REGEXP '^09[0-9]{8}$' THEN CONCAT('+886', SUBSTRING(tw, 2))
    WHEN d REGEXP '^1[3-9][0-9]{9}$' THEN CONCAT('+86', d)
    WHEN d REGEXP '^[+][1-9][0-9]{6,19}$' THEN d END;
-- 员工号码与其会员名下已验证的凭证一致才算已验证
UPDATE tmp47_cred c JOIN tmp47_member m ON m.user_no = c.member_no AND m.cred_type = c.cred_type AND m.cred_value = c.cred_value
   SET c.verified_at = m.verified_at;

-- ---------------------------------------------------------------- 0. 核对：下面每一项都必须是 0，否则中止

SET @owner_without_member = (SELECT COUNT(*) FROM tmp47_owner WHERE login_no IS NULL);
SET @owner_row_mismatch = (SELECT COUNT(*) FROM mch_account a JOIN mch_entity e ON e.entity_no = a.entity_no
  WHERE a.is_owner = 1 AND a.deleted = 0 AND a.login_no IS NULL AND e.owner_login_no IS NULL
    AND NOT (COALESCE(NULLIF(a.user_no, ''), a.login_user_no) <=> e.owner_user_no));
SET @duplicate_owner_row = (SELECT COUNT(*) FROM (SELECT 1 FROM mch_account WHERE is_owner = 1 AND deleted = 0 GROUP BY entity_no HAVING COUNT(*) > 1) d);
SET @phone_unreadable = (SELECT COUNT(*) FROM tmp47_cred WHERE cred_value IS NULL OR cred_value = '');
SET @same_type_twice = (SELECT COUNT(*) FROM (SELECT 1 FROM tmp47_cred GROUP BY login_no, cred_type HAVING COUNT(*) > 1) d);
SET @contact_duplicate = (SELECT COUNT(*) FROM (SELECT 1 FROM tmp47_cred WHERE cred_type <> 'PASSWORD'
  GROUP BY tenant_no, scope_key, cred_type, cred_value HAVING COUNT(*) > 1) d);
SET @contact_taken = (SELECT COUNT(*) FROM tmp47_cred t JOIN mch_login_credential c ON c.tenant_no = t.tenant_no AND c.scope_key = t.scope_key
  AND c.cred_type = t.cred_type AND c.lookup_value = t.cred_value WHERE t.cred_type <> 'PASSWORD');
SET @staff_without_login_way = (SELECT COUNT(*) FROM tmp47_staff s LEFT JOIN tmp47_cred c ON c.login_no = s.login_no WHERE c.id IS NULL);
SET @group_owner_unknown = (SELECT COUNT(*) FROM mch_group g
  LEFT JOIN tmp47_owner o ON g.owner_actor_no = CONCAT('USER:', o.user_no)
  LEFT JOIN mch_login l ON g.owner_actor_no = CONCAT('USER:', l.login_no)
  WHERE g.owner_actor_no LIKE 'USER:%' AND o.user_no IS NULL AND l.id IS NULL);

SELECT DATABASE() AS db, @owner_without_member AS owner_without_member, @owner_row_mismatch AS owner_row_mismatch,
  @duplicate_owner_row AS duplicate_owner_row, @phone_unreadable AS phone_unreadable, @same_type_twice AS same_type_twice,
  @contact_duplicate AS contact_duplicate, @contact_taken AS contact_taken, @staff_without_login_way AS staff_without_login_way,
  @group_owner_unknown AS group_owner_unknown;
-- 将要迁的数量（2026-12-15 只读核对：老板 751、员工 18、待补编号 13）；owner_without_contact 的老板迁后无法自己登录，只提示
SELECT (SELECT COUNT(*) FROM tmp47_owner) AS owners, (SELECT COUNT(*) FROM tmp47_staff) AS staff,
  (SELECT CONCAT(COALESCE(SUM(scope_key = '*'), 0), ' + ', COALESCE(SUM(scope_key <> '*'), 0)) FROM tmp47_cred) AS owner_plus_staff_credentials,
  (SELECT COUNT(*) FROM mch_account WHERE is_owner = 0 AND deleted = 0 AND COALESCE(employee_code, '') = '') AS codes_to_fill,
  (SELECT COUNT(*) FROM usr_account u JOIN mch_entity e ON e.owner_user_no = u.user_no AND e.owner_login_no IS NULL
    WHERE NOT EXISTS (SELECT 1 FROM usr_identity i WHERE i.user_no = u.user_no AND i.deleted = 0 AND i.identity_type IN ('PHONE', 'EMAIL'))) AS owner_without_contact;

SET @bad = @owner_without_member + @owner_row_mismatch + @duplicate_owner_row + @phone_unreadable + @same_type_twice
  + @contact_duplicate + @contact_taken + @staff_without_login_way + @group_owner_unknown;
SET @stop = IF(@bad = 0, 'DO 0', 'SELECT precheck_failed');
PREPARE g FROM @stop; EXECUTE g; DEALLOCATE PREPARE g;
SET @pending = (SELECT COUNT(*) FROM tmp47_owner) + (SELECT COUNT(*) FROM tmp47_staff);

-- ---------------------------------------------------------------- 1. 登录人与凭证

INSERT INTO mch_login (tenant_no, login_no, scope_entity_no, display_name, status, origin, market, migrated_from_user_no, created_at, created_by)
SELECT tenant_no, login_no, NULL, display_name, status, 'MIGRATED', market, user_no, COALESCE(registered_at, CURRENT_TIMESTAMP), 'SCRIPT-47' FROM tmp47_owner WHERE already = 0;
INSERT INTO mch_login (tenant_no, login_no, scope_entity_no, display_name, status, pwd_change_required, temp_pwd_expires_at, pwd_set_by,
  origin, migrated_from_user_no, created_by)
SELECT tenant_no, login_no, entity_no, display_name, 'ACTIVE', COALESCE(pwd_change_required, 0), temp_pwd_expires_at, pwd_set_by,
  'MIGRATED', user_no, 'SCRIPT-47' FROM tmp47_staff;
-- 没有密码的员工不带「须改密码」
UPDATE mch_login l JOIN tmp47_staff s ON s.login_no = l.login_no
  LEFT JOIN tmp47_cred c ON c.login_no = l.login_no AND c.cred_type = 'PASSWORD'
   SET l.pwd_change_required = 0, l.temp_pwd_expires_at = NULL, l.pwd_set_by = NULL WHERE c.id IS NULL;
INSERT INTO mch_login_credential (tenant_no, login_no, scope_key, cred_type, cred_value, verified_at, created_by)
SELECT tenant_no, login_no, scope_key, cred_type, cred_value, verified_at, 'SCRIPT-47' FROM tmp47_cred;

-- ---------------------------------------------------------------- 2. 老板身份键与成员行

UPDATE mch_account a JOIN mch_entity e ON e.entity_no = a.entity_no JOIN tmp47_owner o ON o.user_no = e.owner_user_no
   SET a.login_no = o.login_no WHERE a.is_owner = 1 AND a.deleted = 0 AND a.login_no IS NULL AND e.owner_login_no IS NULL;
UPDATE mch_account a JOIN tmp47_staff s ON s.account_id = a.id SET a.login_no = s.login_no;
UPDATE mch_entity e JOIN tmp47_owner o ON o.user_no = e.owner_user_no SET e.owner_login_no = o.login_no WHERE e.owner_login_no IS NULL;
UPDATE mch_group g JOIN tmp47_owner o ON g.owner_actor_no = CONCAT('USER:', o.user_no) SET g.owner_actor_no = CONCAT('USER:', o.login_no);
-- 申请人后来没有成为老板的，没有商家登录人，留空
UPDATE mch_entity_apply p JOIN tmp47_owner o ON o.user_no = p.user_no SET p.applicant_login_no = o.login_no WHERE p.applicant_login_no IS NULL;
UPDATE mch_entity_creation_request r JOIN tmp47_owner o ON o.user_no = r.user_no SET r.applicant_login_no = o.login_no WHERE r.applicant_login_no IS NULL;

-- ---------------------------------------------------------------- 3. 补员工编号：按主体、按成员行 id，取没用过的最小号；1001 留给老板

INSERT INTO tmp47_code (account_id, code)
WITH RECURSIVE n AS (SELECT 1002 AS code UNION ALL SELECT code + 1 FROM n WHERE code < 1999),
todo AS (SELECT id, entity_no, ROW_NUMBER() OVER (PARTITION BY entity_no ORDER BY id) AS rn
           FROM mch_account WHERE is_owner = 0 AND deleted = 0 AND COALESCE(employee_code, '') = ''),
free AS (SELECT e.entity_no, n.code, ROW_NUMBER() OVER (PARTITION BY e.entity_no ORDER BY n.code) AS rn
           FROM (SELECT DISTINCT entity_no FROM todo) e CROSS JOIN n
          WHERE NOT EXISTS (SELECT 1 FROM mch_account u WHERE u.entity_no = e.entity_no AND u.employee_code = CAST(n.code AS CHAR)))
SELECT t.id, CAST(f.code AS CHAR) FROM todo t JOIN free f ON f.entity_no = t.entity_no AND f.rn = t.rn;
UPDATE mch_account a JOIN tmp47_code c ON c.account_id = a.id SET a.employee_code = c.code, a.updated_by = 'SCRIPT-47';

-- ---------------------------------------------------------------- 4. 吊销商家会话（本次真的迁了数据才吊销）

UPDATE mch_session SET revoked_at = NOW(), revoke_reason = 'MERCHANT_LOGIN_MIGRATED' WHERE revoked_at IS NULL AND @pending > 0;

-- ---------------------------------------------------------------- 5. 复核：每一项都必须是 0，否则中止（回滚）

SET @entity_left = (SELECT COUNT(*) FROM mch_entity WHERE owner_login_no IS NULL AND owner_user_no <> '');
SET @account_left = (SELECT COUNT(*) FROM mch_account WHERE login_no IS NULL AND deleted = 0);
SET @code_left = (SELECT COUNT(*) FROM mch_account WHERE is_owner = 0 AND deleted = 0 AND COALESCE(employee_code, '') = '');
SET @group_left = (SELECT COUNT(*) FROM mch_group g LEFT JOIN mch_login l ON g.owner_actor_no = CONCAT('USER:', l.login_no)
  WHERE g.owner_actor_no LIKE 'USER:%' AND l.id IS NULL);
SET @scope_wrong = (SELECT COUNT(*) FROM mch_account a JOIN mch_login l ON l.login_no = a.login_no
  WHERE a.deleted = 0 AND ((a.is_owner = 1 AND l.scope_entity_no IS NOT NULL) OR (a.is_owner = 0 AND NOT (l.scope_entity_no <=> a.entity_no))));
SELECT @entity_left AS entity_left, @account_left AS account_left, @code_left AS code_left, @group_left AS group_left, @scope_wrong AS scope_wrong,
  (SELECT COUNT(*) FROM mch_login WHERE created_by = 'SCRIPT-47' AND scope_entity_no IS NULL) AS owner_logins,
  (SELECT COUNT(*) FROM mch_login WHERE created_by = 'SCRIPT-47' AND scope_entity_no IS NOT NULL) AS staff_logins,
  (SELECT COUNT(*) FROM mch_login_credential WHERE created_by = 'SCRIPT-47') AS credentials;
SET @bad = @entity_left + @account_left + @code_left + @group_left + @scope_wrong;
SET @stop = IF(@bad = 0, 'DO 0', 'SELECT postcheck_failed');
PREPARE g FROM @stop; EXECUTE g; DEALLOCATE PREPARE g;

COMMIT;
DROP TEMPORARY TABLE IF EXISTS tmp47_owner, tmp47_staff, tmp47_cred, tmp47_member, tmp47_code;
