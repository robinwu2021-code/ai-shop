-- 退回用：新包写过数据之后要退回旧包，先停新包，再把新增的登记和认领补回旧表。可以重跑。
-- 补完跑 03-verify.sql，两个数都为 0 再起旧包。

SET NAMES utf8mb4;

START TRANSACTION;
INSERT INTO n_member.mbr_guest_registration
  (tenant_no, entity_no, store_no, guest_no, actor_no, actor_realm, actor_kind, contact_cipher, display_name,
   claim_token_hash, state, claimed_user_no, claimed_at, claim_actor_no, claim_actor_realm, claim_actor_kind,
   claim_revision, created_at, created_by, updated_at, updated_by, version, deleted)
SELECT t.tenant_no, t.entity_no, t.store_no, t.guest_no, t.actor_no, 'MERCHANT', t.actor_kind, t.contact_cipher,
       t.display_name, t.claim_token_hash, t.status, t.claimed_user_no, t.claimed_at, t.claim_actor_no,
       IF(t.status = 'CLAIMED', 'MERCHANT', NULL), t.claim_actor_kind, t.version - 1,
       t.created_at, t.created_by, t.updated_at, t.updated_by, t.version, 0
  FROM n_industry.ind_guest_registration t
 WHERE NOT EXISTS (SELECT 1 FROM n_member.mbr_guest_registration g
                    WHERE g.guest_no COLLATE utf8mb4_bin = t.guest_no
                      AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no);

UPDATE n_member.mbr_guest_registration g
  JOIN n_industry.ind_guest_registration t
    ON g.guest_no COLLATE utf8mb4_bin = t.guest_no
   AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no
   SET g.state = t.status, g.claimed_user_no = t.claimed_user_no, g.claimed_at = t.claimed_at,
       g.claim_actor_no = t.claim_actor_no, g.claim_actor_realm = 'MERCHANT',
       g.claim_actor_kind = t.claim_actor_kind, g.claim_revision = COALESCE(g.claim_revision, 0) + 1,
       g.updated_at = t.updated_at, g.updated_by = t.updated_by, g.version = t.version
 WHERE g.state = 'REGISTERED' AND t.status = 'CLAIMED';
COMMIT;
