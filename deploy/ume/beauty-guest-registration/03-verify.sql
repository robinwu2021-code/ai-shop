-- 第 4 步与退回后：核对两表，只读。两个数都为 0 才能往下走。
-- 时间按秒比：旧表的创建、更新时间只存到秒；认领时间两边都到毫秒，也按秒比。

SET NAMES utf8mb4;

-- 旧表有而新表没有，或任一列不同
SELECT COUNT(*) AS old_missing_or_different FROM n_member.mbr_guest_registration g
  LEFT JOIN n_industry.ind_guest_registration t
    ON t.tenant_no = COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin
   AND t.guest_no = g.guest_no COLLATE utf8mb4_bin
 WHERE t.id IS NULL
    OR NOT (t.entity_no <=> g.entity_no COLLATE utf8mb4_bin)
    OR NOT (t.store_no <=> g.store_no COLLATE utf8mb4_bin)
    OR NOT (t.display_name COLLATE utf8mb4_bin <=> g.display_name COLLATE utf8mb4_bin)
    OR NOT (t.contact_cipher <=> g.contact_cipher COLLATE utf8mb4_bin)
    OR NOT (t.claim_token_hash <=> g.claim_token_hash COLLATE utf8mb4_bin)
    OR NOT (t.status <=> g.state COLLATE utf8mb4_bin)
    OR NOT (t.actor_no <=> g.actor_no COLLATE utf8mb4_bin)
    OR NOT (t.actor_kind <=> g.actor_kind COLLATE utf8mb4_bin)
    OR NOT (t.claimed_user_no <=> g.claimed_user_no COLLATE utf8mb4_bin)
    OR NOT (CAST(t.claimed_at AS DATETIME) <=> CAST(g.claimed_at AS DATETIME))
    OR NOT (t.claim_actor_no <=> g.claim_actor_no COLLATE utf8mb4_bin)
    OR NOT (t.claim_actor_kind <=> g.claim_actor_kind COLLATE utf8mb4_bin)
    OR NOT (CAST(t.created_at AS DATETIME) <=> g.created_at) OR NOT (CAST(t.updated_at AS DATETIME) <=> g.updated_at)
    OR NOT (t.version <=> g.version);

-- 新表多出来的行
SELECT COUNT(*) AS new_only FROM n_industry.ind_guest_registration t
 WHERE NOT EXISTS (SELECT 1 FROM n_member.mbr_guest_registration g
                    WHERE g.guest_no COLLATE utf8mb4_bin = t.guest_no
                      AND COALESCE(NULLIF(g.tenant_no, ''), 'MAIN') COLLATE utf8mb4_bin = t.tenant_no);

-- 记下来，第 6 步确认旧表没有再被写
SELECT COUNT(*) AS old_rows, MAX(updated_at) AS old_last_update FROM n_member.mbr_guest_registration;
