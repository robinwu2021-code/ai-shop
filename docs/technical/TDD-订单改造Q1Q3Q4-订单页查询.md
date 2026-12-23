# TDD · 订单改造 Q1、Q3、Q4：订单页查询（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-q`，基于 K4）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` Q1、Q3、Q4；`订单调用链与查询方案-2026-12-15.md` §5.1、§5.3、§5.4。Q5 已在第 1 波完成。

## Q1、Q4：`GET /biz/order` 新查询与 `/biz/order/summary`

- 带 `orderChannel` 时走新服务 `OrderPageQueryService`；不带的旧端与原来逐字相同（分页、`COUNT`、`OrderVO`）。
  - 参数：`orderChannel`（`STORE`，或 `ONLINE`/`PLATFORM`，不能混）、`payState`、`progress`、`from`、`to`、`caller`、`cursor`、`size`（≤50）、`allStores`。
  - 应答 `{items, nextCursor}`，不计总数。
  - 门店订单按 `checkout_at`、线上按 `created_at` 倒序，再按 `id`；条件都在 `ord_store_order` 的投影列上，对应 D4 的 I1–I3。
  - 行：订单号、门店订单号、合并支付单号、渠道、行业、状态、`payState`、`progress`、`paySummary`、履约方式、应付、已退、币种、商品摘要（第一件商品名和件数合计）、卡号末四码（终端收款的 `card_masked`）、结帐 / 下单 / 付款时间。
  - 商品摘要和卡号末四码按本页单号批量查，没有逐行查。
  - 2026-12-23 加 `paymentMethods`：收款方式数组，分得出外接刷卡机与收款终端；`paySummary` 不变。见 [TDD-线下非现金收款的退款](./TDD-线下非现金收款的退款.md) §2.1，契约 [order-page.openapi.json](../api/order-page.openapi.json)。
- `/biz/order/summary`：同一组条件（不含游标、不含本维度自身的筛选），门店订单按 `pay_state`、线上按 `progress` 分组计数。权限 `ORDER_VIEW`，已登记进 `BizEndpointPermTest`；路由已被 `/biz/order(?:/.*)?` 覆盖。
- 顺带修了两处：
  - **零售建单写 `checkout_at`**：以前只有 D2 脚本回填过存量，新单是空的，门店订单列表会漏掉。
  - **线上单付款后在同一事务刷新门店订单投影**（`projection.payGroup`）：以前只靠兜底任务，付完款线上订单页仍显示「新订单」。
- 新服务类名用 `OrderPageQueryService`：已有一个顾客侧的 `StoreOrderQueryServiceImpl`，同名会让 Spring 的 bean 名冲突。

**未做**：Q4 的详情汇总（一次回订单、商品、收款、进行中的收款单、终端收款、退款）。现有 `/biz/store-orders/{no}` 和 `/biz/order/{no}/full` 已经覆盖了大部分，等 A3 对原型时按页面需要补齐。

## Q3：现金标签

- `GET /biz/payment/offline-records?method=CASH`，且不带状态、订单号、关键字时，条件直接放在 `ord_payment` 原列上（`method='CASH'`），I6 `idx_payment_store_method_time` 可用。
- 原写法把条件套在改名后的派生表外面，method 落在 CASE 表达式上，用不上索引。其他筛选组合照旧。
- 本机 MySQL `EXPLAIN`：I6 在候选索引里；空表上优化器选了同样带门店和时间的 `idx_offline_record_store_time`。

## Q2：收款列表按入口分组、付款状态筛（near-pay `claude/order-q2` 470f06fad）

- `GET /biz/payment/orders` 加两个参数，原样转给 near-pay：
  - `payEntryGroup`：CARD / LINK / ONLINE / SCAN，对应 I8 `idx_acq_pay_order_7`；
  - `payState`：UNPAID / TO_CONFIRM / PAID / PARTIAL_REFUNDED / REFUNDED / EXPIRED / CANCELLED / VOIDED，与行上的 `payState` 同一口径。
- 「待付款」只算还没过期的（`expire_at > now`）；有一笔尝试结果不明的算 TO_CONFIRM。
- `PayBizFacade.PaymentQuery` 两边各加两个字段，旧的十参构造保留。旧版 near-pay 收到这两个字段会忽略，所以两边发布顺序不限。
- 收款汇总本来就按 `paid_at` 算，没改。
- near-pay 测试 `AcqBizPayEntryTest.filtersByEntryGroupAndPayState`：H2，MySQL 模式。

## 测试

- `StoreOrderMysqlTest`（本机 MySQL，69 个全过，新 1 个）：
  - 已付、未付、已取消各一张，计数各加 1；
  - 未付标签翻页取完的行数等于计数；
  - 最新的在前，游标接续；
  - 行上的付款状态、商品摘要、件数、结帐时间正确；
  - 没有门店权限一行不给；渠道混用报 400。
- `MultiStoreOrderScopeTest` 新 1 个：线上单付款后按 `progress` 筛得到、别的进度筛不到，计数对，旧端照旧。
- `BizOfflineRecordFlowTest` 新 1 个（29 个全过）：只回现金，转帐不混进来，游标接续。
- `ConsumerOrderFlowTest`、`GroupOrderFlowTest`、`BizOrderFulfillFlowTest` 通过。
- `MerchantOrderPrepareTest` 有 1 个失败，基线里原本就失败。
