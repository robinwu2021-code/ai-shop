-- 52：堂食点菜单的付款状态改正（2026-12-17；TDD-订单改造V2V3-餐饮结帐与先付）。只改数据，不改结构。
--     交易库 ord_store_order：后付点菜单接单后没收钱也记成了 PAID。没单独收过款、也不在已付清的结帐单里的，改回 UNPAID。
--     **未经用户批准不得在 .61 / .166 执行**。
-- 目标库：mysql --default-character-set=utf8mb4 n_trade_full < 52-trade-dine-batch-pay-state.sql   （需 41、42、49 已执行）。不加 --force。
-- 顺序：**新包起来、旧包停掉之后再跑**（旧包刷新时会改回 PAID）。可重复执行，没有要改的就是 0 行。
-- 回退：不用还原数据；旧包自己会在下次刷新时改回 PAID。

SELECT DATABASE() AS db;
SELECT pay_state, COUNT(*) AS n FROM ord_store_order WHERE order_kind = 'DINE_BATCH' GROUP BY pay_state;

UPDATE ord_store_order s
  LEFT JOIN ord_pay_group g ON g.pay_group_no = s.pay_group_no
  LEFT JOIN (SELECT DISTINCT c.pay_no
               FROM ord_store_order b
               JOIN ord_item i ON i.store_order_no = b.store_order_no
               JOIN ord_create_intent c ON c.idem_key = i.source_batch_no
              WHERE b.caller = 'FOOD' AND b.order_kind = 'NORMAL'
                AND b.pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')) p ON p.pay_no = s.pay_group_no
   SET s.pay_state = 'UNPAID', s.updated_at = s.updated_at
 WHERE s.order_kind = 'DINE_BATCH' AND s.pay_state = 'PAID' AND g.paid_at IS NULL AND p.pay_no IS NULL;
SELECT ROW_COUNT() AS changed;

SELECT pay_state, COUNT(*) AS n FROM ord_store_order WHERE order_kind = 'DINE_BATCH' GROUP BY pay_state;
