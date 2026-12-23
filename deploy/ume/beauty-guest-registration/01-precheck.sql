-- 第 0 步：预检，只读。结果怎么看见 README「执行前」。

SET NAMES utf8mb4;

SELECT VERSION(), @@hostname, @@port, @@session.time_zone, @@global.time_zone;
SHOW CREATE TABLE n_member.mbr_guest_registration;

SELECT state, version, deleted, COUNT(*) AS cnt, MIN(created_at), MAX(updated_at)
  FROM n_member.mbr_guest_registration GROUP BY state, version, deleted;

-- 必须没有结果：散客号重复
SELECT COALESCE(NULLIF(tenant_no, ''), 'MAIN') AS t, guest_no, COUNT(*)
  FROM n_member.mbr_guest_registration GROUP BY t, guest_no HAVING COUNT(*) > 1;

-- 必须为 0：搬过去会违反新表约束的行
SELECT COUNT(*) FROM n_member.mbr_guest_registration
 WHERE deleted <> 0 OR guest_no IS NULL OR entity_no IS NULL OR store_no IS NULL
    OR actor_no IS NULL OR actor_kind IS NULL OR created_at IS NULL OR updated_at IS NULL
    OR claim_token_hash IS NULL OR CHAR_LENGTH(claim_token_hash) <> 64
    OR COALESCE(actor_realm, '') <> 'MERCHANT'
    OR NOT COALESCE(
         (state = 'REGISTERED' AND version = 1 AND claimed_user_no IS NULL AND claimed_at IS NULL
           AND claim_actor_no IS NULL AND claim_actor_kind IS NULL)
      OR (state = 'CLAIMED' AND version = 2 AND claimed_user_no IS NOT NULL AND claimed_at IS NOT NULL
           AND claim_actor_no IS NOT NULL AND claim_actor_kind IS NOT NULL AND claim_actor_realm = 'MERCHANT'), FALSE);

-- 时区：没认领过的行，两个时间写入时相同，差值应为 0
SELECT TIMESTAMPDIFF(SECOND, created_at, updated_at) AS diff_seconds, COUNT(*)
  FROM n_member.mbr_guest_registration WHERE state = 'REGISTERED' GROUP BY diff_seconds;
