-- 集单、求团：n_base 的 pmt_period、mkt_request、mkt_request_interest、mkt_quote、mkt_quote_revision → n_trade_full 的 cmt_period、rfq_*（TDD-会员营销通用能力-归因邀请与迁表 §2.3）
--
-- 【人工执行】不会被任何程序自动跑。执行账号要能读 n_base、写 n_trade_full。
-- 先后：① n_trade 迁移 V11__period_rfq_topic.sql 已执行；② 停写；③ 第 1 段核对；④ 第 2 段搬；
--       ⑤ 第 3 段核对，全部为 0 才 COMMIT，否则 ROLLBACK；⑥ 换上读写新表的包。
-- 源库写的是 n_base；现场不在这个库的，执行前整份替换库名。源表在现场不存在就不用搬（没有数据）。
-- 旧表不删，留作核对；没有代码再读写它们，何时删另排。可以重复执行：已在新表里的不再插。
-- 不要整份丢给 mysql 跑：第 1 段有一项「必须为 0」的不为 0 就停。

-- ---------------------------------------------------------------- 1 核对（只读）
-- 1.1 要搬多少行
SELECT 'pmt_period' AS t, COUNT(*) AS to_move FROM n_base.pmt_period
UNION ALL SELECT 'mkt_request', COUNT(*) FROM n_base.mkt_request
UNION ALL SELECT 'mkt_request_interest', COUNT(*) FROM n_base.mkt_request_interest
UNION ALL SELECT 'mkt_quote', COUNT(*) FROM n_base.mkt_quote
UNION ALL SELECT 'mkt_quote_revision', COUNT(*) FROM n_base.mkt_quote_revision;
-- 1.2 新表的编号列宽 32、旧表 64：超长的行会报错，五项都必须为 0
SELECT COUNT(*) AS period_too_long FROM n_base.pmt_period
WHERE GREATEST(CHAR_LENGTH(period_no), CHAR_LENGTH(activity_no), CHAR_LENGTH(entity_no), CHAR_LENGTH(COALESCE(decided_by, ''))) > 32
   OR CHAR_LENGTH(status) > 10;
SELECT COUNT(*) AS request_too_long FROM n_base.mkt_request
WHERE GREATEST(CHAR_LENGTH(request_no), CHAR_LENGTH(owner_id), CHAR_LENGTH(COALESCE(pickup_no, '')),
               CHAR_LENGTH(COALESCE(chosen_quote_no, '')), CHAR_LENGTH(COALESCE(group_no, ''))) > 32
   OR CHAR_LENGTH(status) > 10;
SELECT COUNT(*) AS interest_too_long FROM n_base.mkt_request_interest
WHERE GREATEST(CHAR_LENGTH(request_no), CHAR_LENGTH(user_no)) > 32;
SELECT COUNT(*) AS quote_too_long FROM n_base.mkt_quote
WHERE GREATEST(CHAR_LENGTH(quote_no), CHAR_LENGTH(request_no), CHAR_LENGTH(entity_no)) > 32 OR CHAR_LENGTH(status) > 10;
SELECT COUNT(*) AS revision_too_long FROM n_base.mkt_quote_revision
WHERE GREATEST(CHAR_LENGTH(quote_no), CHAR_LENGTH(request_no), CHAR_LENGTH(entity_no)) > 32;
-- 1.3 V11 已执行：必须是 1
SELECT COUNT(*) AS v11_ready FROM information_schema.columns
WHERE table_schema = 'n_trade_full' AND table_name = 'rfq_quote' AND column_name = 'unit_price_amount';

-- ---------------------------------------------------------------- 2 搬（按 id 顺序：列表按新表 id 倒序排）
START TRANSACTION;

INSERT INTO n_trade_full.cmt_period
    (tenant_no, period_no, activity_no, entity_no, period_date, cutoff_at, pickup_date, status,
     decide_deadline, decided_by, decided_at,
     deleted, version, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.period_no, o.activity_no, o.entity_no, o.period_date,
       TIMESTAMPADD(MICROSECOND, o.cutoff_at * 1000, '1970-01-01 00:00:00.000'), o.pickup_date, o.status,
       TIMESTAMPADD(MICROSECOND, o.decide_deadline * 1000, '1970-01-01 00:00:00.000'), o.decided_by,
       TIMESTAMPADD(MICROSECOND, o.decided_at * 1000, '1970-01-01 00:00:00.000'),
       o.deleted, 0, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.pmt_period o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.cmt_period n WHERE n.period_no = o.period_no)
ORDER BY o.id;

INSERT INTO n_trade_full.rfq_request
    (tenant_no, request_no, owner_id, pickup_no, title, description, images, expect_count, budget_amount,
     interest_count, status, chosen_quote_no, locked_price_amount, group_no, end_at,
     deleted, version, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.request_no, o.owner_id, o.pickup_no, o.title, o.description, o.images, o.expect_count, o.budget_minor,
       o.interest_count, o.status, o.chosen_quote_no, o.locked_price, o.group_no,
       TIMESTAMPADD(MICROSECOND, o.end_at * 1000, '1970-01-01 00:00:00.000'),
       o.deleted, 0, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.mkt_request o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_request n WHERE n.request_no = o.request_no)
ORDER BY o.id;

INSERT INTO n_trade_full.rfq_request_interest
    (tenant_no, request_no, user_no, at,
     deleted, version, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.request_no, o.user_no, TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000'),
       o.deleted, 0, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.mkt_request_interest o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_request_interest n WHERE n.request_no = o.request_no AND n.user_no = o.user_no)
ORDER BY o.id;

INSERT INTO n_trade_full.rfq_quote
    (tenant_no, quote_no, request_no, entity_no, unit_price_amount, min_qty, note, valid_until, revision_count,
     chosen, status,
     deleted, version, created_at, created_by, updated_at, updated_by)
SELECT o.tenant_no, o.quote_no, o.request_no, o.entity_no, o.unit_price_minor, o.min_qty, o.note,
       TIMESTAMPADD(MICROSECOND, o.valid_until * 1000, '1970-01-01 00:00:00.000'), o.revision_count, o.chosen, o.status,
       o.deleted, 0, o.created_at, o.created_by, o.updated_at, o.updated_by
FROM n_base.mkt_quote o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_quote n WHERE n.quote_no = o.quote_no)
ORDER BY o.id;

-- 报价修订没有编号，按 报价 + 时间 + 前后价 判断是否已搬
INSERT INTO n_trade_full.rfq_quote_revision
    (tenant_no, quote_no, request_no, entity_no, from_price_amount, to_price_amount, raised, revised_at, created_at)
SELECT o.tenant_no, o.quote_no, o.request_no, o.entity_no, o.from_price_minor, o.to_price_minor, o.raised,
       TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000'), o.created_at
FROM n_base.mkt_quote_revision o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_quote_revision n
                  WHERE n.quote_no = o.quote_no AND n.revised_at = TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000')
                    AND n.from_price_amount = o.from_price_minor AND n.to_price_amount = o.to_price_minor)
ORDER BY o.id;

-- ---------------------------------------------------------------- 3 核对：全部必须为 0
SELECT 'period' AS t, COUNT(*) AS missing FROM n_base.pmt_period o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.cmt_period n WHERE n.period_no = o.period_no AND n.status = o.status)
UNION ALL SELECT 'request', COUNT(*) FROM n_base.mkt_request o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_request n WHERE n.request_no = o.request_no AND n.status = o.status)
UNION ALL SELECT 'interest', COUNT(*) FROM n_base.mkt_request_interest o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_request_interest n WHERE n.request_no = o.request_no AND n.user_no = o.user_no)
UNION ALL SELECT 'quote', COUNT(*) FROM n_base.mkt_quote o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_quote n
                  WHERE n.quote_no = o.quote_no AND n.unit_price_amount = o.unit_price_minor)
UNION ALL SELECT 'revision', COUNT(*) FROM n_base.mkt_quote_revision o
WHERE NOT EXISTS (SELECT 1 FROM n_trade_full.rfq_quote_revision n
                  WHERE n.quote_no = o.quote_no AND n.revised_at = TIMESTAMPADD(MICROSECOND, o.at * 1000, '1970-01-01 00:00:00.000')
                    AND n.from_price_amount = o.from_price_minor AND n.to_price_amount = o.to_price_minor);

-- 全部为 0 → COMMIT;   否则 → ROLLBACK;
