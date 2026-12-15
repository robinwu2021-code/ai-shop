-- 订单改造 K3（TDD-订单改造第3波后半-零售单店不建合并支付单）：零售单不再建合并支付单，
-- 建单去重的操作号、本地单号唯一键搬到门店订单。旧单的 operation_no 从唯一对应的合并支付单抄来。
-- 交易库由发布脚本 45 做（另把终端收款、退款尝试的 pay_group_no 改成可空；旧库没有这两张表）。
ALTER TABLE ord_store_order
  ADD COLUMN operation_no varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '建单操作号：零售为建单幂等键的摘要，同一操作只建一张单（订单改造 K3，从 ord_pay_group 搬来）';

UPDATE ord_store_order s
  JOIN ord_pay_group g ON g.tenant_no = s.tenant_no AND g.pay_group_no = s.pay_group_no
SET s.operation_no = g.operation_no, s.updated_at = s.updated_at
WHERE s.operation_no IS NULL AND g.operation_no IS NOT NULL AND s.admission_kind = 'STORE_SALE'
  AND (SELECT COUNT(*) FROM (SELECT pay_group_no FROM ord_store_order) x WHERE x.pay_group_no = s.pay_group_no) = 1;

ALTER TABLE ord_store_order
  ADD UNIQUE KEY uk_store_client_no (tenant_no, store_no, client_order_no),
  ADD KEY idx_store_operation (tenant_no, store_no, operation_no);
