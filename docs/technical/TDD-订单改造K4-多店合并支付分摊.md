# TDD · 订单改造 K4：多店合并支付分摊（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-k4`，基于 K6）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` K4；状态机 §4；兼容方案 §1.1。

## 1. 核对

| 项 | 现状 |
|---|---|
| 跨店购物车建一张合并支付单加 N 张门店订单（`OrderSplitter.splitByStore`，同一事务） | 已有 |
| G1 付款成功：合并支付单转已付，每张门店订单按履约方式转待履约或履约中 | 已有（`markPaidSource`，状态机写入） |
| G2 顾客取消、G3 逾期：合并支付单取消或关闭，门店订单一起取消 | 已有 |
| **G1 按应付分摊，写 N 行 `ord_payment`** | **本次新增** |
| G4 取消或关闭后才到账：记 `LATE` 并原路退 | 随 C7（合并支付单线上收款接进统一入口之后，见 K6 TDD） |

## 2. 改动

- 付款成功（不含线下付款确认）时，在同一事务里给每张门店订单记一行 `ord_payment`：
  - `source=ONLINE`、`purpose=PAY`；
  - 同一个 near-pay 支付单号，各自的 `store_order_no` 和 `pay_group_no`；
  - 金额按各门店订单应付比例分摊实付：向下取整，余数从应付最大的起逐分补，合计恰等于实付；
  - `request_key = PG:门店订单号`，同一张门店订单只记一行。
- 只在合并支付单第一次转已付时走到这里（之前已付的直接返回），所以不会重复记。
- 记不上只告警，不回滚付款：订单付款状态以合并支付单为准，这几行是给门店订单看收款和对帐用的。
- 门店订单的投影列照旧从合并支付单抄，不读这几行，不会重复计数。
- **表结构**：`uk_ord_payment_pay_order_no` 由 `(pay_order_no)` 改为 `(pay_order_no, store_order_no)`。
  - 已同步：设计 DDL、生成器 `gen-retail-ddl.py`、`10-trade-full-create.sql`、测试库结构。
  - 新脚本 `48-trade-payment-pay-group-share.sql`：可重复执行，本机 MySQL 跑过两遍。**未经批准不在 .61 执行**，须先于含 K4 的新包。
  - 原来靠这个唯一键兜并发的门店订单收款（C2）不受影响：同一笔收款仍挂同一张门店订单。

## 3. 测试

- `PayGroupSharesTest`（新）：按应付分、实付少于应付时按比例分且合计不变、平均分、空列表。
- `MultiStoreOrderScopeTest` 新 1 个：线上单付款后，门店订单有一行线上收款，金额等于应付，带合并支付单号。
- `ConsumerOrderFlowTest` 8、`GroupOrderFlowTest` 10、`PaymentLedgerCoverageTest` 通过。
- `CheckoutManagedLifecycleFlowTest` 本机跳过（12 个，原本就要外部条件）。
