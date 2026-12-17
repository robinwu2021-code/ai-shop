-- 堂食点菜单（后付）接单后没收钱，原来也记成 PAID：没单独收过款、也不在已付清的结帐单里的改回 UNPAID。
-- 交易库由发布脚本 52 做（同一条语句）。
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
