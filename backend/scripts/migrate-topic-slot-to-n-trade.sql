-- 专题与首页推荐位：n_member 的 prd_topic、prd_topic_goods 与 n_base 的 mkt_content_slot → n_trade_full 的 prd_topic、prd_topic_goods（TDD-会员营销通用能力-归因邀请与迁表 §2.3）
--
-- 【人工执行】不会被任何程序自动跑。执行账号要能读 n_member、n_base，写 n_trade_full。
-- 先后：① n_trade 迁移 V11__period_rfq_topic.sql 已执行；② 运营端停止改专题与推荐位；③ 第 1 段核对；④ 第 2 段搬；
--       ⑤ 第 3 段核对，符合说明才 COMMIT，否则 ROLLBACK；⑥ 换上读写新表的包。先换包后搬，首页这段时间按销量出货、专题为空。
-- 源库写的是 n_member（专题）与 n_base（推荐位）；现场不在这个库的，执行前整份替换库名。源表在现场不存在就不用搬（没有数据）。
-- 旧表不删，留作核对；没有代码再读写它们，何时删另排。可以重复执行：已在新表里的不再插。
-- 不要整份丢给 mysql 跑：第 1 段有一项「必须为 0」的不为 0 就停。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 要搬多少行（逻辑删的不搬）
SELECT 'topic' AS t, COUNT(*) AS to_move FROM n_member.prd_topic WHERE deleted = 0
UNION ALL SELECT 'topic_goods', COUNT(*) FROM n_member.prd_topic_goods WHERE deleted = 0
UNION ALL SELECT 'slot', COUNT(*) FROM n_base.mkt_content_slot WHERE deleted = 0;
-- 1.2 推荐位里的货号不是合法 JSON 的：必须为 0
SELECT COUNT(*) AS bad_json FROM n_base.mkt_content_slot
WHERE deleted = 0 AND goods_nos IS NOT NULL AND goods_nos <> '' AND NOT JSON_VALID(goods_nos);
-- 1.3 推荐位里已经查不到商品的货号：新表要存商品所属主体，这些不搬。列出来给运营看，不挡执行
SELECT o.slot_no, j.goods_no FROM n_base.mkt_content_slot o
JOIN JSON_TABLE(COALESCE(NULLIF(o.goods_nos, ''), '[]'), '$[*]' COLUMNS (goods_no varchar(64) PATH '$')) j ON TRUE
LEFT JOIN n_trade_full.prd_goods g ON g.goods_no = j.goods_no COLLATE utf8mb4_bin AND g.deleted = 0
WHERE o.deleted = 0 AND g.goods_no IS NULL;
-- 1.4 V11 已执行：必须是 1
SELECT COUNT(*) AS v11_ready FROM information_schema.columns
WHERE table_schema = 'n_trade_full' AND table_name = 'prd_topic' AND column_name = 'archived_at';

-- ---------------------------------------------------------------- 2 搬
START TRANSACTION;

INSERT INTO n_trade_full.prd_topic
    (tenant_no, topic_no, topic_type, rank_kind, capacity, title, subtitle, cover, community_nos, sort,
     start_at, end_at, enabled, status, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.topic_no, o.topic_type, o.rank_kind, o.capacity, o.title, o.subtitle, o.cover, o.community_nos, o.sort,
       o.start_at, o.end_at, o.enabled, o.status, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_member.prd_topic o
WHERE o.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic n WHERE n.topic_no = o.topic_no)
ORDER BY o.id;

INSERT INTO n_trade_full.prd_topic_goods
    (tenant_no, topic_no, goods_no, sku_no, entity_no, sort, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.topic_no, o.goods_no, o.sku_no, o.entity_no, o.sort, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_member.prd_topic_goods o
WHERE o.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic_goods n
                  WHERE n.topic_no = o.topic_no AND n.goods_no = o.goods_no AND n.sku_no = o.sku_no)
ORDER BY o.id;

-- 推荐位：编号原样当专题编号，kind 就是 topic_type；有归档时间的写成 ARCHIVED
INSERT INTO n_trade_full.prd_topic
    (tenant_no, topic_no, topic_type, title, community_nos, sort, start_at, end_at, enabled, status, archived_at,
     created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.slot_no, o.kind, o.title, o.community_nos, o.sort_no,
       TIMESTAMPADD(MICROSECOND, o.online_at * 1000, '1970-01-01 00:00:00.000'),
       TIMESTAMPADD(MICROSECOND, o.offline_at * 1000, '1970-01-01 00:00:00.000'),
       o.enabled, IF(o.archived_at IS NULL, 'ACTIVE', 'ARCHIVED'), o.archived_at,
       o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.mkt_content_slot o
WHERE o.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic n WHERE n.topic_no = o.slot_no)
ORDER BY o.id;

-- 推荐位的商品：JSON 数组的顺序就是展示顺序；同一位子里重复的货号只留第一个
INSERT INTO n_trade_full.prd_topic_goods (tenant_no, topic_no, goods_no, sku_no, entity_no, sort)
SELECT o.tenant_no, o.slot_no, g.goods_no, '', MAX(g.entity_no), MIN(j.ord) - 1
FROM n_base.mkt_content_slot o
JOIN JSON_TABLE(COALESCE(NULLIF(o.goods_nos, ''), '[]'), '$[*]'
                COLUMNS (ord FOR ORDINALITY, goods_no varchar(64) PATH '$')) j ON TRUE
JOIN n_trade_full.prd_goods g ON g.goods_no = j.goods_no COLLATE utf8mb4_bin AND g.deleted = 0
WHERE o.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic_goods n WHERE n.topic_no = o.slot_no)
GROUP BY o.tenant_no, o.slot_no, g.goods_no;

-- ---------------------------------------------------------------- 3 核对：全部必须为 0
SELECT 'topic' AS t, COUNT(*) AS missing FROM n_member.prd_topic o
WHERE o.deleted = 0 AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic n WHERE n.topic_no = o.topic_no)
UNION ALL SELECT 'topic_goods', COUNT(*) FROM n_member.prd_topic_goods o
WHERE o.deleted = 0 AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic_goods n
                                    WHERE n.topic_no = o.topic_no AND n.goods_no = o.goods_no AND n.sku_no = o.sku_no)
UNION ALL SELECT 'slot', COUNT(*) FROM n_base.mkt_content_slot o
WHERE o.deleted = 0 AND NOT EXISTS (SELECT 1 FROM n_trade_full.prd_topic n WHERE n.topic_no = o.slot_no AND n.topic_type = o.kind);

-- 全部为 0 → COMMIT;   否则 → ROLLBACK;
