-- 换包后会被上架闸门拦的次卡商品（疗程卡）：在架，但有在用规格没绑次卡定义，或绑的已停用。只有 SELECT；须用户批准后才在线上跑。
-- 口径照 ListingGate#requireListable 与 EntTemplateMapper#cardSoldBy：同一规格取最新的一版，停用的也算没绑。
-- 在架看门店行（prd_catalog_item，catalog_version_no 为空串的那些）；一行都没有的跟随商品的 on_sale。
-- 在 .61 执行，帐号要能读 n_trade_full、n_member、n_base。三个库的列排序规则不同，跨库比较处都写明了。
START TRANSACTION READ ONLY;
-- 1 总数：在架的次卡商品、其中会被拦的、涉及几个主体。blocked 是 0 就不用再看
WITH sku AS (
  SELECT DISTINCT g.goods_no,g.entity_no,g.store_no,g.title,s.sku_no,
    (SELECT t.status='DISABLED' FROM n_member.ent_template t
      WHERE t.tenant_no='MAIN' AND t.kind='PAID_CARD' AND t.deleted=0 AND t.effective_from<=UTC_TIMESTAMP(3)
        AND t.entity_no=g.entity_no COLLATE utf8mb4_0900_ai_ci AND t.sale_sku_no=s.sku_no COLLATE utf8mb4_0900_ai_ci
      ORDER BY t.id DESC LIMIT 1) AS card_off,
    EXISTS(SELECT 1 FROM n_member.ent_template t
      WHERE t.tenant_no='MAIN' AND t.kind='PAID_CARD' AND t.deleted=0 AND t.effective_from<=UTC_TIMESTAMP(3)
        AND t.entity_no=g.entity_no COLLATE utf8mb4_0900_ai_ci AND t.sale_sku_no=s.sku_no COLLATE utf8mb4_0900_ai_ci) AS has_card
  FROM n_trade_full.prd_goods g
  LEFT JOIN n_trade_full.prd_sku s ON s.goods_no=g.goods_no AND s.deleted=0 AND COALESCE(s.status,'')<>'DISABLED'
  WHERE g.type='CARD' AND g.on_sale=1 AND g.deleted=0
), goods AS (
  SELECT goods_no,entity_no,store_no,title,COUNT(sku_no) AS skus,
    SUM(sku_no IS NOT NULL AND has_card=0) AS no_card,SUM(sku_no IS NOT NULL AND has_card=1 AND COALESCE(card_off,0)=1) AS card_off
  FROM sku GROUP BY goods_no,entity_no,store_no,title
)
SELECT '1 总数' AS item,COUNT(*) AS on_sale_cards,COALESCE(SUM(no_card+card_off>0),0) AS blocked,
  COUNT(DISTINCT IF(no_card+card_off>0,entity_no,NULL)) AS blocked_entities
FROM goods;
-- 2 明细，一家店一行（同一商品在几家店在架就有几行）：skus 在用规格数，no_card 没绑定义的，card_off 绑的已停用的
WITH sku AS (
  SELECT DISTINCT g.goods_no,g.entity_no,g.store_no,g.title,s.sku_no,
    (SELECT t.status='DISABLED' FROM n_member.ent_template t
      WHERE t.tenant_no='MAIN' AND t.kind='PAID_CARD' AND t.deleted=0 AND t.effective_from<=UTC_TIMESTAMP(3)
        AND t.entity_no=g.entity_no COLLATE utf8mb4_0900_ai_ci AND t.sale_sku_no=s.sku_no COLLATE utf8mb4_0900_ai_ci
      ORDER BY t.id DESC LIMIT 1) AS card_off,
    EXISTS(SELECT 1 FROM n_member.ent_template t
      WHERE t.tenant_no='MAIN' AND t.kind='PAID_CARD' AND t.deleted=0 AND t.effective_from<=UTC_TIMESTAMP(3)
        AND t.entity_no=g.entity_no COLLATE utf8mb4_0900_ai_ci AND t.sale_sku_no=s.sku_no COLLATE utf8mb4_0900_ai_ci) AS has_card
  FROM n_trade_full.prd_goods g
  LEFT JOIN n_trade_full.prd_sku s ON s.goods_no=g.goods_no AND s.deleted=0 AND COALESCE(s.status,'')<>'DISABLED'
  WHERE g.type='CARD' AND g.on_sale=1 AND g.deleted=0
), goods AS (
  SELECT goods_no,entity_no,store_no,title,COUNT(sku_no) AS skus,
    SUM(sku_no IS NOT NULL AND has_card=0) AS no_card,SUM(sku_no IS NOT NULL AND has_card=1 AND COALESCE(card_off,0)=1) AS card_off
  FROM sku GROUP BY goods_no,entity_no,store_no,title
)
SELECT '2 会被拦' AS item,b.entity_no,COALESCE(i.store_no,b.store_no,'(主体各店)') AS store_no,m.name AS store_name,
  b.goods_no,b.title,b.skus,b.no_card,b.card_off
FROM goods b
LEFT JOIN n_trade_full.prd_catalog_item i ON i.goods_no=b.goods_no AND i.catalog_version_no='' AND i.deleted=0 AND i.enabled=1
LEFT JOIN n_base.mch_store m ON m.deleted=0 AND m.store_no=COALESCE(i.store_no,b.store_no) COLLATE utf8mb4_0900_ai_ci
WHERE b.no_card+b.card_off>0 ORDER BY b.entity_no,store_no,b.goods_no;
COMMIT;
