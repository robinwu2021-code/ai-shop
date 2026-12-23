-- 到店访问：n_base.mkt_store_visit → n_member.mkt_store_visit（TDD-会员营销通用能力-归因邀请与迁表 §2.3）
--
-- 【人工执行】不会被任何程序自动跑。执行账号要能读 n_base、写 n_member（两库同一实例）。
-- 先后：① n_member 迁移 V7__invite_reward_and_store_visit.sql 已执行；② 换上写 n_member 的新包（旧表从此不再增长）；
--       ③ 第 1 段核对；④ 第 2 段搬；⑤ 第 3 段核对，为 0 才 COMMIT，否则 ROLLBACK。换包到搬完之间，看板只有换包后的访问数。
-- 源库写的是 n_base；现场不在这个库的，执行前整份替换库名。源表在现场不存在就不用搬（没有数据）。
-- 旧表不删，留作核对；没有代码再读写它们，何时删另排。可以重复执行：已在新表里的不再插。
-- 不要整份丢给 mysql 跑：第 1 段有一项「必须为 0」的不为 0 就停。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 要搬多少行；行数很大时把第 2 段按 o.id 区间分批跑
SELECT COUNT(*) AS to_move, MIN(id) AS min_id, MAX(id) AS max_id FROM n_base.mkt_store_visit;
-- 1.2 V7 已执行：必须是 1
SELECT COUNT(*) AS v7_ready FROM information_schema.columns
WHERE table_schema = 'n_member' AND table_name = 'mkt_store_visit' AND column_name = 'visited_at';

-- ---------------------------------------------------------------- 2 搬（visit_no 有唯一键，重复执行不会多出行）
START TRANSACTION;

INSERT INTO n_member.mkt_store_visit
    (tenant_no, visit_no, entity_no, store_code, store_no, user_no, device_id, ip, ua_hash, visited_at, created_at)
SELECT o.tenant_no, o.visit_no, o.entity_no, o.store_code, o.store_no, o.user_no, o.device_id, o.ip, o.ua_hash,
       TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000'), o.created_at
FROM n_base.mkt_store_visit o
WHERE NOT EXISTS (SELECT 1 FROM n_member.mkt_store_visit n WHERE n.visit_no = o.visit_no)
ORDER BY o.id;

-- ---------------------------------------------------------------- 3 核对：必须为 0
SELECT COUNT(*) AS missing FROM n_base.mkt_store_visit o
WHERE NOT EXISTS (SELECT 1 FROM n_member.mkt_store_visit n
                  WHERE n.visit_no = o.visit_no AND n.visited_at = TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000'));

-- missing = 0 → COMMIT;   否则 → ROLLBACK;
