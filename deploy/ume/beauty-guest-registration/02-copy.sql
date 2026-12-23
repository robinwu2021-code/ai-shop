-- 第 2、4 步：把旧表的登记搬进行业库。可以重跑：只补新表没有的行，和搬过之后才认领的行。
-- 客户端遇错即停，不要加 --force：前一条失败还继续提交，会只搬一半。

SET NAMES utf8mb4;

START TRANSACTION;
INSERT INTO n_industry.ind_guest_registration
  (tenant_no, entity_no, store_no, guest_no, display_name, contact_cipher, claim_token_hash, status,
   actor_no, actor_kind, claimed_user_no, claimed_at, claim_actor_no, claim_actor_kind,
   created_at, created_by, updated_at, updated_by, version, deleted)
SELECT COALESCE(NULLIF(g.tenant_no, ''), 'MAIN'), g.entity_no, g.store_no, g.guest_no, g.display_name,
       g.contact_cipher, g.claim_token_hash, g.state, g.actor_no, g.actor_kind, g.claimed_user_no, g.claimed_at,
       g.claim_actor_no, g.claim_actor_kind, g.created_at, g.created_by, g.updated_at, g.updated_by, g.version, 0
  FROM n_member.mbr_guest_registration g
 WHERE NOT EXISTS (SELECT 1 FROM n_industry.ind_guest_registration t
                    WHERE t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
                      AND t.guest_no = g.guest_no COLLATE utf8mb4_bin);

UPDATE n_industry.ind_guest_registration t
  JOIN n_member.mbr_guest_registration g
    ON t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
   AND t.guest_no = g.guest_no COLLATE utf8mb4_bin
   SET t.status = g.state, t.claimed_user_no = g.claimed_user_no, t.claimed_at = g.claimed_at,
       t.claim_actor_no = g.claim_actor_no, t.claim_actor_kind = g.claim_actor_kind,
       t.updated_at = g.updated_at, t.updated_by = g.updated_by, t.version = g.version
 WHERE t.status = 'REGISTERED' AND g.state = 'CLAIMED';
COMMIT;
