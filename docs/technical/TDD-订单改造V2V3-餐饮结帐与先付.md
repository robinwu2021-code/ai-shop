# TDD · 订单改造 V2 / V3：餐饮后付结帐、餐饮先付入帐（2026-12-15）

> 状态：**部分实现，已合入 main**（分支 `claude/order-v23`，基于 `claude/order-c7`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` V2、V3；`订单调用链与查询方案-2026-12-15.md` §2.2、§3.6、§6（I11）；`订单状态机-2026-12-15.md` S1、P1。
>
> V2 只做了「安全的一半」：结帐时建一张门店订单、收款走通用链、付清回写餐饮。「加菜只写餐饮表、不再每批建核心单」**没做**，原因和待定事项见文末。

## V2 做了什么：后付一桌结帐

### 核心

- **门店订单可由行业建**：`StoreOrderService.CreateCmd` 加 `caller`、`fulfillment`（旧构造保留）；`LineCmd` 加 `sourceBatchNo`、`amountMinor`（旧构造保留）。
  - 只认 `caller=FOOD` 且 `fulfillment=DINE_IN`；别的组合、或零售单带行业字段，回 400。
  - 单子仍是门店销售单（`admission_kind=STORE_SALE`），所以收款、现金、指定终端、退款、取消（C3–C5、C8）全部照用，`order_channel` 按 S1 算出来是 `STORE`。
  - `caller` 记 `FOOD`，`fulfillment` 记 `DINE_IN`：P1 付清直接进 `COMPLETED`，并发 K5 的 `StoreOrderPaid`（带 `caller=FOOD`）。
  - 行业单的行金额用行业给的（核心报价、退菜后），不按商品现价比、不要改价权限；SKU 已下架或不在本店时照收，品名取行业给的。
  - 行业单**不锁核心库存**（菜的库存归餐饮），全额退款也不归还库存（`StoreOrderSettlementServiceImpl.restoreStock` 跳过 `FOOD`）。
- **订单行来源批次**：`ord_item.source_batch_no`（`OrdItem.sourceBatchNo`，`@TableField(select = false)`：没跑脚本的库照常读订单行，只在有值时写）。
- **行业建单入口**：`IndustryStoreOrderPort`（shop-base，建单 / 查单）→ `IndustryStoreOrderPortImpl`（shop-core，走 `StoreOrderService.create/get`）；独立部署经 `POST /internal/trade/store-orders`、`/internal/trade/store-orders/get`（`InternalIndustryStoreOrderEndpoint`，内部令牌，单号放请求体）；餐饮侧 `CoreIndustryStoreOrderPortImpl` + `FoodPricingClientConfiguration` 里的两个 bean。

### 餐饮

- **结帐** `DiningCheckoutService.staffCheckout(entity, store, actor, checkNo, key)`，实现在新类 `DiningPostpayCheckout`（由 `DiningCheckoutServiceImpl.setPostpay` 装配）：
  1. 冻结：这桌已受理的后付批次（`ACCEPTED` + `BOUND` 绑定），逐批向核心读应收（`effectiveReceivableMinor`，已扣退菜）。已单独付清、已取消的批次不进单；还有下单中的批次（PREPARED/PLACING/UNKNOWN/BOUND/CANCEL_PENDING）、账单不是 OPEN，回 409。已有进行中的结帐：回同一张（2026-12-17，换机器、App 重开后接着收；那张门店订单已取消的先收尾再重新结）。
  2. 行：按核心分摊（有退菜用退后的）按来源行合并，SKU 取 `fnb_order_line`；全退的行不列。每批「应收 − 行合计」：多出记一行「其他费用」（带来源批次），少的累计成整单优惠。
  3. 事务内锁账单，写结帐单 `fnb_settlement`：`status=FROZEN`，`quote_ref = CHECK:<账单号>`（用它认出后付结帐单），`request_snapshot` 存要建的门店订单（schema 2，`kind=POSTPAY`）。
  4. 事务外建门店订单（`clientOrderNo` = 结帐单号，重放回原单）。
  5. 事务内记单号：`status=COLLECTING`，`core_cashier_ref` 记门店订单号；每批一行 `fnb_settlement_item`（`store_order_no` = 门店订单号，`payment_root_no` = 批次的核心根，`scope_key = CHECK:<账单号>:<批次号>`）。
  - 第 4、5 步中断：轮询按结帐单接着做（同一结帐单号不会建第二张）。同一 `Idempotency-Key` 重放回同一张结帐单。
- **付清 / 取消回写**：`recoverOriginal` 认出后付结帐单后走 `DiningPostpayCheckout.recover`：查门店订单——
  - 付清：结帐单 `SETTLED`，账单 `CLOSED` + `closed_at`（清台由已有的账单关闭补偿 `recoverClosings` 做）。冻结后又受理了新批次的，账单不关，留给下一次结帐。
  - 已取消：结帐单 `CANCELLED`，账单保持 OPEN，可以继续加菜、再结帐。
  - 触发：`DiningPaidEventConsumer` 现在订阅 `STORE_ORDER_PAID` 和 `STORE_ORDER_CANCELLED`（都只认 `caller=FOOD`），按 `fnb_settlement_item.store_order_no`（I11）找结帐单；轮询照旧兜底（`DiningTransactionRecoveryServiceImpl` 对没有批次号的结帐单，`SETTLED` / `CANCELLED` 即收尾）。
- **结帐中不加菜**：`DiningOrderServiceImpl.staffPlace` 新下单前查 `SettlementMapper.activeCheckoutCount`（这桌有 FROZEN / COLLECTING 的后付结帐单），有就 409。
- **接口**：`POST /biz/x/food/checks/checkout`（`BizSettlementController`，请求体 `{checkNo}`、头 `Idempotency-Key`，权限 `ORDER_CREATE`），回 `DiningSettlementVO`；`DiningSettlementVO` 加 `storeOrderNo`（旧字段不改名，旧构造保留），后付结帐时 `batchNo` 为空，`orderNo` / `subOrderNo` 同门店订单号。之后按这个门店订单号走 `/biz/store-orders/...` 收款。独立部署：`/internal/food/settlements/staff/checkout`。
- **删掉的**：`DiningTenderGateway`、`DiningTenderService.staffCollect`、`CollectTenderReq`、`TenderReceiptVO`、`DiningTenderInternalApi.Collect/COLLECT_PATH`、`POST /biz/x/food/checks/{checkNo}/orders/{orderNo}:collect`（同时从 `known-id-paths.txt` 删掉）。代码里没有 `DiningTenderGateway` 的实现，删前确认过没人用。`GET .../tender`（一桌帐单只读）保留。
- `BizEndpointPermTest` 把 `BizSettlementController`、`BizTenderController` 纳入扫描，三个端点都有权限决定；网关 `/biz/x/food/.+` 已覆盖新路径，不用加路由。

## V3 做了什么：餐饮先付入帐

- 先付下单本来就立即建门店订单（`IndustryOrderServiceImpl.placeOriginal`，`fulfillment=STORE_PICKUP`，`order_channel` 按 S1 为 `ONLINE`），付款经 C7 的 `OnlinePaymentService`；付清后 `markPaid` 发 `StoreOrderPaid(caller=FOOD)`，餐饮 `DiningPaidEventConsumer` → `recoverPaid` → `customerFinalize`：批次 `ACCEPTED`、发 `DiningOrderAccepted` 进厨房。这条链在 K5 / C7 已接上，本次没改。
- **补的是结果推送**：`OrderPaymentResultServiceImpl` 原来把 `FOOD_CHECK`（开关 `shop.order.online-pay.unified` 关着时餐饮支付单的业务类型）回 400；现在与 `MALL_ORDER` / `PAY_GROUP` 同一条路——按合并支付单号找订单、回查（订单号 + 下单人）、`markPaid`；单已关再到账同样记晚到。
- **I11** `idx_fsi_store_order (store_order_no)`：已在发布脚本 `44-trade-order-page-indexes.sql` 第 7 步（D4 时放进去的，可重复执行），本次不再写新脚本。

## 数据库

- 设计 DDL `05-n_trade.sql`、`10-trade-full-create.sql`、测试建库脚本（`schema-trade-design-mysql-test.sql`、`schema-mysql-test.sql`、`schema-test-extra.sql`）、`scripts/gen-retail-ddl.py`（`ADD_COLUMNS['ord_item']`）都加了 `ord_item.source_batch_no`（插在 `version` 前）。
- 旧迁移链 `V760__ord_item_source_batch.sql`。
- 发布脚本 **`deploy/ume/v2-166-release/49-trade-item-source-batch.sql`**（`n_trade_full`，可重复执行：已有列打印 skipped；`ALGORITHM=INSTANT`）。README 已登记。**没有在任何共享库（.61、.166 等）执行。**
- 餐饮库**不加列**：任务写的「`fnb_settlement.store_order_no`」用已有列代替——结帐单 `core_cashier_ref` 与每行 `fnb_settlement_item.store_order_no`。加列要出餐饮 Flyway V39，而餐饮启动校验要求版本恰好是 38，还要改 `04-food-flyway-history.sql` 的补登校验和，代价大、收益只是名字更直观。

## 没做 / 待定（需要产品或架构决定）

1. **「加菜只写 `fnb_order_batch` / `fnb_order_line`，不每批建核心单」没做。** 每批的核心单现在被这些地方直接依赖：退菜（`DiningReturnServiceImpl` 走核心售后）、营业退款（`BusinessReturnServiceImpl`）、日结（`BusinessCloseServiceImpl.coreSources` 按批次读核心应收）、分帐（`BusinessShareServiceImpl`）、厨房寄存（`KitchenTaskServiceImpl` 要求 BOUND 绑定）、取餐核销、协作点菜、报表事实。去掉要先把这些都改成以餐饮行 + 结帐门店订单为准，是单独一块工作。
   - 后果一：每批的核心单仍在，且合并支付单**一直是未付**（后付 `acceptUnpaid`）；钱收在结帐建的门店订单上。
     **付款状态（2026-12-17）**：点菜单的 `pay_state` 接单后是 `UNPAID`（原来误记 `PAID`），结帐单付清时同一事务改成 `PAID`，之后保持；结帐单再退款只显示在结帐单上。没进结帐单行的（整批退光）会一直是 `UNPAID`。旧数据由 V771 / 发布脚本 52 回填，**未在共享库执行**。测试 `StoreOrderProjectionTest` 的 `dineBatch…`、`backfill`。
     **销量（同日）**：AI 销量排行只算结帐单，不算点菜单，测试 `AiDataEndpointTest.salesRankingCountsDineInDishesOnce`。
   - 后果二：门店订单页 STORE 标签原来会同时列出每批的根和结帐单（重复）。**已处理（2026-12-17）**：`/biz/order`（新旧两种查询）与 `/biz/order/summary` 默认只列结帐单，测试 `StoreOrderProjectionTest.listsShowTheBillNotItsBatches`。收银机写明传 `orderKind=NORMAL,DINE_BATCH`，要改成不传才生效（只传 `NORMAL` 会漏掉单独收过款的点菜单）；运营端 `/ops/store-orders` 用来查问题，仍列全部。
   - 后果三（**已处理，12-15**）：日结按批次读核心应收，原来会把已经在结帐单上收齐的批次报成 `AR`、把结帐单报成 `PAY_UNKNOWN`。现在 `BusinessCloseServiceImpl.paidCheckouts` 在事务外向核心读结帐门店订单（`IndustryStoreOrderPort.get`）：结帐单是 `CHECK:` 开头、`SETTLED`，门店订单 `PAID`、付足、币种与应付相同时，结帐单不报 `PAY_UNKNOWN`，经 `fnb_settlement_item` 挂在它上面的批次不报 `AR`；核对结果并进日结的来源哈希。没装门店订单端口、读不到或对不上的照旧报。先付批次、旧的结帐单不变；付款后再退菜仍报 `REFUND`。测试 `BusinessCloseEvidenceTest.postpayCheckoutPaidOnTheStoreOrderClearsArAndPayUnknown`。
2. 结帐单冻结后到写入前、以及付清前又受理了新批次：冻结时会比对批次集合（不同就 409）；付清时不同就不关账单。`staffPlace` 的「结帐中不加菜」检查不在同一把锁里，极小的并发窗口里新批次仍可能受理，这时账单不关、下一次结帐收它。是否要在加菜时锁账单行，待定。
3. 结帐后退菜（门店订单已付）：现在退菜仍走每批核心单的售后，不会动结帐门店订单。退款应该退在结帐单上（通用门店订单退款），这要和第 1 条一起定。
4. `FOOD_CHECK` 的结果推送能不能到 ai-shop：near-pay 侧 `FOOD` 应用的结果目的地是否指向 ai-shop 的 `/internal/.../payment-results`，本次没核（不在这个仓）。没配到的话餐饮先付仍靠下单方主动查（`queryPayment` → `markPaid`）和事件。打开 C7 开关后走 `PAY_GROUP`，与商城同一目的地。
5. 餐饮独立部署收不到核心事件，结帐付清 / 取消回写只靠轮询（与先付相同）。
6. 结帐单 `expires_at` 是必填列，后付结帐记「一天后」，不据此做任何事（门店订单自己管收款期限）。
7. 收银端（Pocket）还没有接 `POST /biz/x/food/checks/checkout`；原整桌当面收款接口在 Pocket 代码里没有调用（只查过 `android/feature/dine`）。

## 测试

只跑了相关的测试：

- 餐饮（`-Pfood-embedded,food-verify`，food-core / food-web / food-server / food-channel）：
  - **新增 `DiningPostpayCheckoutTest`（6 个，H2）**：一桌多批建一张门店订单（行、整单优惠、全退的行不列、已单独付清的批次不进单、结帐单行与单号）；同键重放不再建单、换键与加菜被挡；付清 → SETTLED、账单 CLOSED、重复事件幂等；冻结后新受理批次时付清不关账单；门店订单取消 → CANCELLED、可再结帐；建单中断后轮询补建；有下单中的批次、账单已关、别店，分别 409 / 409 / 404。
  - `DiningTenderServiceTest`（1 个，删了收款相关的）、`DiningPaidEventConsumerTest`（5 个，新增取消事件）、`RemoteDiningTenderServiceTest`（2 个，改成断言结帐接口与权限）、`DiningCheckoutServiceTest`（11 个）、`DiningTransactionRecoveryServiceTest`（9 个）：全部通过。
- shop-app：
  - `StoreOrderMysqlTest`（本机 MySQL 9.7，72 个）**新增 2 个**：餐饮结帐单（caller/fulfillment/渠道、行金额与来源批次、下架 SKU 照收、不锁库存、重放、付清 COMPLETED 且事件带 `caller=FOOD`）；行业字段在零售单、错的履约方式、未知行业上回 400。模板库是本机新建的 `store_order_template_v23`（从 `store_order_template` 复制 16 张表结构，再给 `ord_item` 加列），没改原模板库。
  - `OrderPaymentResultServiceTest`（17 个）：新增 `FOOD_CHECK` 走商城路径；「外来事件回 400」改用别的业务类型。
  - `BizEndpointPermTest`：只剩已知的两项失败（打印端点 `/biz/print/...`，与本次无关）。
- 没跑全量；没在共享库跑任何脚本。
