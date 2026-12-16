-- 订单改造 + 商家登录上线前的只读核对（上线清单-订单改造与商家登录-2026-12-15）。只有 SELECT，不建临时表，不改任何东西。
-- 查 .61 前须用户批准。在 46、47 执行前跑：第 1 段等同 47 号脚本第 0 步的九项（contact_taken 查的是 46 才建的表，此时必为 0，不列）。
-- 执行：mysql --default-character-set=utf8mb4 < precheck-order-login.sql （不带库名；帐号要能读 n_base、n_trade_full、n_service；.81 的商城库就是 n_base，n_mall 里的同名表是 v2-1 UAT 遗留，不算）
SET SESSION TRANSACTION READ ONLY;
SELECT @@hostname AS host, @@port AS port, VERSION() AS version, @@read_only AS is_read_only;

-- 1. 帐号迁移：九项里除 owner_without_contact 外都必须是 0
USE n_base;
WITH owner AS (
  SELECT p.owner_user_no AS user_no, u.id AS member_id, u.tenant_no
    FROM (SELECT DISTINCT owner_user_no FROM mch_entity WHERE owner_user_no <> '') p
    LEFT JOIN usr_account u ON u.user_no = p.owner_user_no),
staff AS (
  SELECT a.id, a.tenant_no, a.entity_no, NULLIF(a.login_user_no, '') AS member_no,
         NULLIF(TRIM(a.login_phone), '') AS phone, NULLIF(TRIM(a.login_email), '') AS email
    FROM mch_account a WHERE a.is_owner = 0 AND a.deleted = 0),
raw AS (
  SELECT CONCAT('O', o.member_id) AS who, o.tenant_no, '*' AS scope_key, i.identity_type AS t, i.identity_value AS v
    FROM owner o JOIN usr_identity i ON i.user_no = o.user_no AND i.deleted = 0 AND i.identity_type IN ('PHONE', 'EMAIL', 'PASSWORD')
   WHERE o.member_id IS NOT NULL
  UNION ALL SELECT CONCAT('S', id), tenant_no, entity_no, 'PHONE', phone FROM staff WHERE phone IS NOT NULL
  UNION ALL SELECT CONCAT('S', id), tenant_no, entity_no, 'EMAIL', email FROM staff WHERE email IS NOT NULL
  UNION ALL SELECT CONCAT('S', s.id), s.tenant_no, s.entity_no, 'PASSWORD', i.identity_value
    FROM staff s JOIN usr_identity i ON i.user_no = s.member_no AND i.deleted = 0 AND i.identity_type = 'PASSWORD'),
n1 AS (SELECT raw.*, REGEXP_REPLACE(v, '[ .()-]', '') AS d, TRIM(LEADING '+' FROM REGEXP_REPLACE(v, '[ .-]', '')) AS tw0,
              REGEXP_REPLACE(v, '[ .-]', '') LIKE '+886%' AS plus886 FROM raw),
n2 AS (SELECT n1.*, CASE WHEN plus886 OR tw0 LIKE '886%' AND REGEXP_REPLACE(v, '[ .-]', '') NOT LIKE '+%'
                         THEN IF(SUBSTRING(tw0, 4) LIKE '0%', SUBSTRING(tw0, 4), CONCAT('0', SUBSTRING(tw0, 4)))
                         ELSE REGEXP_REPLACE(v, '[ .-]', '') END AS tw FROM n1),
cred AS (SELECT who, tenant_no, scope_key, t, CONVERT(CASE
    WHEN t = 'EMAIL' THEN LOWER(TRIM(v)) WHEN t = 'PASSWORD' THEN v
    WHEN tw REGEXP '^09[0-9]{8}$' THEN CONCAT('+886', SUBSTRING(tw, 2))
    WHEN d REGEXP '^1[3-9][0-9]{9}$' THEN CONCAT('+86', d)
    WHEN d REGEXP '^[+][1-9][0-9]{6,19}$' THEN d END USING utf8mb4) COLLATE utf8mb4_bin AS cv FROM n2)
SELECT
  (SELECT COUNT(*) FROM owner WHERE member_id IS NULL) AS owner_without_member,
  (SELECT COUNT(*) FROM mch_account a JOIN mch_entity e ON e.entity_no = a.entity_no WHERE a.is_owner = 1 AND a.deleted = 0
     AND NOT (COALESCE(NULLIF(a.user_no, ''), a.login_user_no) <=> e.owner_user_no)) AS owner_row_mismatch,
  (SELECT COUNT(*) FROM (SELECT 1 FROM mch_account WHERE is_owner = 1 AND deleted = 0 GROUP BY entity_no HAVING COUNT(*) > 1) x) AS duplicate_owner_row,
  (SELECT COUNT(*) FROM cred WHERE cv IS NULL OR cv = '') AS phone_unreadable,
  (SELECT COUNT(*) FROM (SELECT 1 FROM cred GROUP BY who, t HAVING COUNT(*) > 1) x) AS same_type_twice,
  (SELECT COUNT(*) FROM (SELECT 1 FROM cred WHERE t <> 'PASSWORD' GROUP BY tenant_no, scope_key, t, cv HAVING COUNT(*) > 1) x) AS contact_duplicate,
  (SELECT COUNT(*) FROM staff s WHERE NOT EXISTS (SELECT 1 FROM cred c WHERE c.who = CONCAT('S', s.id))) AS staff_without_login_way,
  (SELECT COUNT(*) FROM mch_group g WHERE g.owner_actor_no LIKE 'USER:%'
     AND NOT EXISTS (SELECT 1 FROM owner o WHERE g.owner_actor_no = CONCAT('USER:', o.user_no))) AS group_owner_unknown,
  (SELECT COUNT(*) FROM owner o WHERE o.member_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM usr_identity i
     WHERE i.user_no = o.user_no AND i.deleted = 0 AND i.identity_type IN ('PHONE', 'EMAIL'))) AS owner_without_contact;

-- 人数：老板、员工、待补编号（2026-12-15 记录为 751 / 18 / 13）
SELECT (SELECT COUNT(DISTINCT owner_user_no) FROM mch_entity WHERE owner_user_no <> '') AS owners,
  (SELECT COUNT(*) FROM mch_account WHERE is_owner = 0 AND deleted = 0) AS staff,
  (SELECT COUNT(*) FROM mch_account WHERE is_owner = 0 AND deleted = 0 AND COALESCE(employee_code, '') = '') AS codes_to_fill;
-- 46 的第 0 步：两项都应为 0
SELECT (SELECT COUNT(*) FROM (SELECT 1 FROM mch_pos_staff_pin GROUP BY tenant_no, entity_no, store_no, subject_kind, actor_no HAVING COUNT(*) > 1) d) AS pin_dup,
  (SELECT COUNT(*) FROM mch_trusted_device) AS trusted_rows;

-- 2. 停写前必须清零：没走完的终端收款、退款（换包后单号与类型都变了，旧尝试先结清）
SELECT 'terminal_payment' AS kind, status, COUNT(*) AS n FROM n_trade_full.ord_terminal_payment GROUP BY status
UNION ALL SELECT 'terminal_refund', status, COUNT(*) FROM n_trade_full.ord_terminal_refund GROUP BY status;

-- 3. 45 号要建的唯一键：同一门店本地单号重复的组数，应为 0（这一列现在还在主单上，按主单的门店订单算）
SELECT COUNT(*) AS duplicate_client_order_no FROM (SELECT 1 FROM n_trade_full.ord_sub_order s
  JOIN n_trade_full.ord_order o ON o.order_no = s.order_no WHERE o.client_order_no IS NOT NULL
  GROUP BY s.tenant_no, s.store_no, o.client_order_no HAVING COUNT(*) > 1) d;

-- 4. 新代码会查的列与表（缺的由 51、V4、V2 补，其余应已在）：present 为 0 的要先处理
SELECT w.s AS db, w.t AS tbl, w.c AS col, (SELECT COUNT(*) FROM information_schema.columns i
    WHERE i.table_schema = w.s AND i.table_name = w.t AND (w.c = '' OR i.column_name = w.c)) > 0 AS present
  FROM (SELECT 'n_trade_full' AS s, 'ord_after_sale' AS t, 'source_request_key' AS c
    UNION ALL SELECT 'n_trade_full', 'ord_after_sale', 'source_request_hash'
    UNION ALL SELECT 'n_trade_full', 'ord_item', 'coupon_share_minor'
    UNION ALL SELECT 'n_trade_full', 'ord_price_quote', 'facts_hash'
    UNION ALL SELECT 'n_trade_full', 'ord_price_quote', 'request_hash'
    UNION ALL SELECT 'n_trade_full', 'biz_print_fact', ''
    UNION ALL SELECT 'n_service', 'ivc_store_setting', 'no_buyer_action'
    UNION ALL SELECT 'n_base', 'mch_store_end_grant_revision', ''
    UNION ALL SELECT 'n_base', 'mall_store_writer', ''
    UNION ALL SELECT 'n_base', 'mall_store_writer_ticket', ''
    UNION ALL SELECT 'n_base', 'mall_store_writer_change', '') w;

-- 5. 44 号脚本要对哪几个库跑：这两张表在哪
SELECT table_schema, table_name FROM information_schema.tables WHERE table_name IN ('payment_collection_receipt', 'fnb_settlement_item');
-- 6. 还在用旧订单表名的视图、触发器、存储过程（改名后会失效）：都应为空
SELECT table_schema, table_name AS name, 'VIEW' AS kind FROM information_schema.views WHERE view_definition REGEXP 'ord_(sub_)?order`'
UNION ALL SELECT trigger_schema, trigger_name, 'TRIGGER' FROM information_schema.triggers WHERE action_statement REGEXP 'ord_(sub_)?order[^_a-z]'
UNION ALL SELECT routine_schema, routine_name, routine_type FROM information_schema.routines WHERE routine_definition REGEXP 'ord_(sub_)?order[^_a-z]';
