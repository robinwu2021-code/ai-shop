# TDD · 订单改造第 3 波（后半）：K3 零售单店不再建合并支付单（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-wave3b`，基于 `v2` `3d6c816b8`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` K3（用户拍板「K3 全做零售」）；`订单调用链与查询方案-2026-12-15.md` §2；前半 TDD `TDD-订单改造第3波-状态机与门店订单付款.md`。
> 范围：**只动零售（`admission_kind=STORE_SALE`，`customer_kind=WALK_IN`）**。线上买家单、餐饮、美业的多店合并支付不变。

## 1. 做了什么

零售建单原来写两张表：`ord_pay_group`（合并支付单，`OD…`）＋ 一张 `ord_store_order`（门店订单，`OS…`），付款、取消、开票、报表都按合并支付单号走。K3 起：

| | 原来 | 现在 |
|---|---|---|
| 建单 | 合并支付单 ＋ 门店订单，各发一个号 | **只建门店订单**，`pay_group_no` 为空；只发 `OS…` |
| 幂等 / 本地单号 | `ord_pay_group.operation_no`、`uk_order_client_no` | `ord_store_order.operation_no`（新列）、`uk_store_client_no (tenant_no, store_no, client_order_no)`（新唯一键） |
| 对外单号 `orderNo` | 合并支付单号 | **销售单号** ＝ `COALESCE(pay_group_no, store_order_no)`：旧单仍回 `OD…`，新单回 `OS…`（与 `subOrderNo` 相同） |
| 用单号找单 | `ord_pay_group.pay_group_no = ?` | `store_order_no = ? OR pay_group_no = ?`（`StoreSaleNumbers.MATCH`），两种号都认 |
| 付清 | 写合并支付单 PAID、`paid_at`、`pay_channel` | 经状态机 P1，`paid_at`、`completed_at` 写在门店订单上；有合并支付单的旧单照旧也写它 |
| 取消原因 | 合并支付单 `cancel_reason` | 门店订单 `cancel_reason`（旧单两边都写） |
| 「另开新单」替代 | `ord_pay_group.replaces_pay_group_no` | `ord_store_order.replaces_store_order_no`（第 2 波已回填旧单） |
| 终端收款 / 退款尝试 | 按 `pay_group_no` 归属、列表、幂等核对 | 按 `store_order_no`；`pay_group_no` 新单为空 |
| 现金等线下收款 | 门店订单没有合并支付单就 NOT_FOUND | 允许；收款纪录的 `pay_group_no` 留空 |
| POS 活动报表、报价分摊 | 联 `ord_pay_group` 取币别、付款时间 | 全部从 `ord_store_order` 取；分摊的 `pay_group_no` 新单为空 |
| 自动开票（ORDER_PAID） | 按 `pay_group_no = orderNo` 找门店订单；开票时机读合并支付单 | 也认 `store_order_no = orderNo AND pay_group_no IS NULL`；开票时机读门店订单（旧单退回合并支付单） |
| 发票来源 | 币别、付款时间读合并支付单 | 读门店订单；旧单（第 2 波回填前）退回合并支付单 |
| 商家端 / 运营端详情 | 币别、付款时间读合并支付单，读不到显示 CNY | 先读门店订单，再退回合并支付单 |
| 沙盒 SKU 结帐 | 内联合并支付单 | 只读门店订单，单号用销售单号 |
| 收银小票等打印事实 | 按合并支付单号找单、去重；币别读合并支付单 | 按门店订单找单、去重（门店订单号全局唯一）；币别读门店订单；新单事实的 `pay_group_no` 为空 |
| 取消的打印控制、退款小票 | 按合并支付单号找事实；币别核对读合并支付单 | 有门店订单号就按它找；控制事件的单号用销售单号；币别读门店订单 |

`OrderPaid`、`SubOrderPaid`、`SubOrderRefunded` 事件的 `orderNo` 改为销售单号（新单＝门店订单号）。`StoreOrderPaid`（K5）不变。

不改的：`customer_kind=WALK_IN` 的单本来就不在买家读取范围（`MybatisStoreOrderReadStore`）；`cmd.channel()` 不再落库（门店订单的 `order_channel` 由第 2 波按 `STORE` 写）。

## 2. 表结构

| 表 | 改动 | 设计 DDL | 发布脚本 | 旧链 Flyway |
|---|---|---|---|---|
| `ord_store_order` | 加 `operation_no varchar(64)`；加 `uk_store_client_no`、索引 I4 `idx_store_operation (tenant_no, store_no, operation_no)` | `05-n_trade.sql` ＋ beauty 测试副本；`scripts/gen-retail-ddl.py` 同步 | `45-trade-store-order-operation.sql` 步 1–4 | `V758__store_order_operation_no.sql` |
| `ord_store_order` | `pay_group_no` 可空（设计库本来可空；仍为 NOT NULL 的库放宽，长度、排序、注释照旧） | — | 步 7 | 旧链本来可空 |
| `ord_terminal_payment`、`ord_terminal_refund` | `pay_group_no` 可空 | 改 `DEFAULT NULL` | 步 5、6 | 旧链没有这两张表 |

H2 测试库（`schema-test.sql`）的 `ord_store_order`、`ord_item`、`ord_after_sale` 三张表 `pay_group_no` 原来写成 NOT NULL，与设计库不一致；本波改成可空，并重新生成 `schema-mysql-test.sql`。设计库、旧链库本来就可空，不用改。

回填：合并支付单下**只有这一张**门店订单时把 `operation_no` 抄过来，不改 `updated_at`；多店合并的留空（说不清属于哪张）。本地单号有重复时不建唯一键，打印重复组数，人工处理后重跑。

## 3. 测试

| 测试 | 库 | 结果 |
|---|---|---|
| `StoreOrderMysqlTest`（零售验收，含终端收款 / 退款、另开新单、现金、开票） | 本机 MySQL 9.7 | 62/62；断言改为「不写合并支付单」「对外单号＝门店订单号」「付款落在门店订单」；测试装配补 `StoreOrderProjection` |
| `PosSaleCanonicalMysqlTest`（POS 活动报表的设计 SQL） | 本机 MySQL 9.7（端口 3308） | 1/1；改为单店无合并支付单，验分摊 `pay_group_no` 为空 |
| 发布脚本 45 | 本机 MySQL 9.7，用 origin/v2 测试库结构 | 回填 1 行、`updated_at` 不变、多店组跳过；重复单号时不建唯一键；连跑两遍第二遍全部 skipped |
| `V758` | 本机旧链库 `d2leg` | 通过 |
| `StoreOrderProjectionTest` | H2 | 测试数据改成一张合并支付单下每店一张门店订单（`uk_store_client_no` 按店唯一；真实数据里只有零售写本地单号，都是一店一单） |
| `PaymentInvoicePrintEndToEndTest` 零售段 | H2 | 通过（另一个用例 `invoiceIssueAndAllowancePrintTheirProofs` 在 v2 基线就失败） |
| 全量（H2） | | 见 Pocket 任务文档 §12.4 的记录，对照 v2 基线无新增失败 |

## 4. 上线

1. `.61` 跑 45（**要 42 已执行**；须用户批准）。
2. 换含 K3 的包。旧单不动：仍有合并支付单，按 `OD…` 查、收款、退款照旧。
3. Pocket 不用改：它把 `orderNo` 当不透明单号回传；新单的 `orderNo` 与 `subOrderNo` 相同。

回退：换回旧包即可（旧包读不到新单的合并支付单，会对 K3 期间建的**未付款**新单回 NOT_FOUND；已付款的不受影响）。表结构不用回退。

## 5. 没做 / 留给后面

- **付款期限自动关单（P3 `PAY_TIMEOUT`）**：零售单不设 `pay_deadline_at`（收银台当面收），本波不做；有期限的线上单仍由合并支付单的关单任务管。
- 类名、接口名（`StoreOrderSettlementService` → `StoreOrderPaymentService` 等）放 K7。
- 多店零售（一次结帐跨店）目前没有入口，不做。
