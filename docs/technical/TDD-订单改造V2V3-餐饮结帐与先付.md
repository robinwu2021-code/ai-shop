# TDD · 订单改造 V2 / V3：餐饮后付结帐、餐饮先付入帐（2026-12-15）

> 状态：**部分实现，已合入 main**（分支 `claude/order-v23`，基于 `claude/order-c7`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` V2、V3；`订单调用链与查询方案-2026-12-15.md` §2.2、§3.6、§6（I11）；`订单状态机-2026-12-15.md` S1、P1。
>
> V2 只做了「安全的一半」：结帐时建一张门店订单、收款走通用链、付清回写餐饮。「加菜只写餐饮表、不再每批建核心单」**没做**，原因和待定事项见文末；它的设计草稿见「V2 第二步」一节（2026-12-18）。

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
  - 付清：结帐单 `SETTLED`，账单 `CLOSED` + `closed_at`（桌子等菜都上完或退完再转待清，见 [TDD-餐饮付清后等菜上完再清台](TDD-餐饮付清后等菜上完再清台.md)）。冻结后又受理了新批次的，账单不关，留给下一次结帐。
  - 已取消：结帐单 `CANCELLED`，账单保持 OPEN，可以继续加菜、再结帐。
  - 触发：`DiningPaidEventConsumer` 现在订阅 `STORE_ORDER_PAID` 和 `STORE_ORDER_CANCELLED`（都只认 `caller=FOOD`），按 `fnb_settlement_item.store_order_no`（I11）找结帐单；轮询照旧兜底（`DiningTransactionRecoveryServiceImpl` 对没有批次号的结帐单，`SETTLED` / `CANCELLED` 即收尾）。
- **结帐中不加菜**：`DiningOrderServiceImpl.staffPlace` 新下单前查 `SettlementMapper.activeCheckoutCount`（这桌有 FROZEN / COLLECTING 的后付结帐单），有就 409。
- **接口**：`POST /biz/x/food/checks/checkout`（`BizSettlementController`，请求体 `{checkNo}`、头 `Idempotency-Key`，权限 `ORDER_CREATE`，或 `VERIFY` 加 `PAY_COLLECT`），回 `DiningSettlementVO`；`DiningSettlementVO` 加 `storeOrderNo`（旧字段不改名，旧构造保留），后付结帐时 `batchNo` 为空，`orderNo` / `subOrderNo` 同门店订单号。之后按这个门店订单号走 `/biz/store-orders/...` 收款。独立部署：`/internal/food/settlements/staff/checkout`。
- **删掉的**：`DiningTenderGateway`、`DiningTenderService.staffCollect`、`CollectTenderReq`、`TenderReceiptVO`、`DiningTenderInternalApi.Collect/COLLECT_PATH`、`POST /biz/x/food/checks/{checkNo}/orders/{orderNo}:collect`（同时从 `known-id-paths.txt` 删掉）。代码里没有 `DiningTenderGateway` 的实现，删前确认过没人用。`GET .../tender`（一桌帐单只读）保留。
- `BizEndpointPermTest` 把 `BizSettlementController`、`BizTenderController` 纳入扫描，三个端点都有权限决定；网关 `/biz/x/food/.+` 已覆盖新路径，不用加路由。

## V3 做了什么：餐饮先付入帐

- 先付下单本来就立即建门店订单（`IndustryOrderServiceImpl.placeOriginal`，`fulfillment=STORE_PICKUP`，`order_channel` 顾客自己下的为 `ONLINE`，店员代下的为 `STORE`），付款经 C7 的 `OnlinePaymentService`；付清后 `markPaid` 发 `StoreOrderPaid(caller=FOOD)`，餐饮 `DiningPaidEventConsumer` → `recoverPaid` → `customerFinalize`：批次 `ACCEPTED`、发 `DiningOrderAccepted` 进厨房。这条链在 K5 / C7 已接上，本次没改。
- **补的是结果推送**：`OrderPaymentResultServiceImpl` 原来把 `FOOD_CHECK`（开关 `shop.order.online-pay.unified` 关着时餐饮支付单的业务类型）回 400；现在与 `MALL_ORDER` / `PAY_GROUP` 同一条路——按合并支付单号找订单、回查（订单号 + 下单人）、`markPaid`；单已关再到账同样记晚到。
- **I11** `idx_fsi_store_order (store_order_no)`：已在发布脚本 `44-trade-order-page-indexes.sql` 第 7 步（D4 时放进去的，可重复执行），本次不再写新脚本。

## 数据库

- 设计 DDL `05-n_trade.sql`、`10-trade-full-create.sql`、测试建库脚本（`schema-trade-design-mysql-test.sql`、`schema-mysql-test.sql`、`schema-test-extra.sql`）、`scripts/gen-retail-ddl.py`（`ADD_COLUMNS['ord_item']`）都加了 `ord_item.source_batch_no`（插在 `version` 前）。
- 旧迁移链 `V760__ord_item_source_batch.sql`。
- 发布脚本 **`deploy/ume/v2-166-release/49-trade-item-source-batch.sql`**（`n_trade_full`，可重复执行：已有列打印 skipped；`ALGORITHM=INSTANT`）。README 已登记。**没有在任何共享库（.61、.166 等）执行。**
- 餐饮库**不加列**：任务写的「`fnb_settlement.store_order_no`」用已有列代替——结帐单 `core_cashier_ref` 与每行 `fnb_settlement_item.store_order_no`。加列要出餐饮 Flyway V39，而餐饮启动校验要求版本恰好是 38，还要改 `04-food-flyway-history.sql` 的补登校验和，代价大、收益只是名字更直观。

## V2 第二步（草稿，2026-12-18）：后付批次结帐前不建核心订单

> 状态：**草稿，待确认**。档位 2：改变交易库的写入方式（每批不再建核心单），并与 F-3 设计「批次即 `ord_sub_order`」相冲（[餐饮-领域实体与交易库行业库设计](餐饮-领域实体与交易库行业库设计.md) §2.5），确认后要另开 ADR，并按交易库改动规矩先走审查单。
> 只管**先吃后付**（`payMode=POSTPAY`）。先付后吃必须先收钱再做菜，下单时就要有一张能收款的正式订单，维持现状。

### 动机

现状每轮加菜都建一张核心点菜单，结帐再建一张结帐门店订单，带来三个问题：

1. 核心里一桌是「N 张点菜单 + N 组修正 + 1 张结帐单」：订单列表、计数、销量都要靠 `DINE_BATCH` 过滤去重（见本文后果二），进行中的桌在订单列表里反而看不到。
2. 结帐前减菜要写核心修正 `ord_industry_amendment`，核心单数和修正数随加减菜增长。
3. 结帐后退菜仍退在每批的核心单上，退不到真正收钱的结帐门店订单（待定第 3 条）。

### 现状与目标时序

![后付堂食时序（现状）](./diagrams/dine-postpay-current-seq.svg)

现状：每轮提交都经 `IndustryOrderPort.placeForService(POSTPAY)` 建 `ord_pay_group` + `ord_store_order(DINE_BATCH)` + `ord_item`，核心回 `WAIT_PAY` 与库存需求计划 `inventoryPlan`，批次经 `fnb_core_order_binding` 变 `BOUND` → `ACCEPTED` 后进厨房。图上红色的两条是要去掉的：结帐前退菜写核心修正，付清后回头把各点菜单标为已付。

![后付堂食时序（目标）](./diagrams/dine-postpay-target-seq.svg)

目标：提交时**仍向核心重验报价、取库存需求计划**（这两样是核心的定价与库存能力，不是订单），但不建订单；批次本地 `PREPARED` → `ACCEPTED`，进厨房的事件和以前一样。结帐前退菜只在餐饮扣减；结帐时建的门店订单是这桌**唯一一张**正式订单；结帐后退菜走门店订单通用退款（C8）。蓝色是新增或改变的步骤。厨房、厨显、出品单本来就以批次为主语，不受影响。

### 全量流程：临时点菜单

产品口径：**开台即有一张「临时点菜单」**，加菜、减菜、合并都在它上面做，结帐前随时可改；POS 订单列表把它显示为「未结账」，结帐后显示为「已结账」（含扫码 / 付款码支付）。对到现有对象：

- 临时点菜单 = 账单 `fnb_check` + 它名下所有送厨批次 `fnb_order_batch` + 退菜单 `fnb_return`。它不是一张新表，是这几样的合称；金额 = 各批冻结应收 − 退菜扣减。
- 购物车 `fnb_check_cart` 只是「还没送厨的那几行」，送厨一次就变成一个批次。批次一旦送厨不改写：加菜追加新批次，减菜追加退菜单，这样厨房和打印永远知道「这次多了 / 少了什么」。
- 正式订单只在结帐时建一张（本节上文「目标时序」），所以列表里一桌永远一行：未结账时是临时点菜单，结账后是正式订单。

![餐饮堂食全量流程：临时点菜单](./diagrams/dine-full-flow.svg)

图为五条泳道 × 七个阶段。实线框为已有；红色虚线为待做或未接；蓝色为本方案新增的列表展示。逐阶段：

| 阶段 | 做什么 | 落在哪 | 现状 |
|---|---|---|---|
| 开台 | 选桌、人数；扫桌码的顾客由店员授权点菜 | `fnb_check`、`fnb_table_occupancy`、`fnb_guest_session` | 已有 |
| 点菜 | 加减、选配、多人同点，未送厨可随意改 | `fnb_check_cart` / `_item` | 已有 |
| 送厨 | 一次提交 = 一个批次，冻结价格，扣限量 | `fnb_order_batch` | 已有；「不建核心单」见上文草稿 |
| 通知厨房 | 受理事件建出品单与工位任务，KDS 只收刷新信号再拉取 | `DINING_ORDER_ACCEPTED` → `fnb_kitchen_ticket` / `_task` | 已有 |
| 打印送厨单 | 按工位出纸单 | 打印中心 `KITCHEN` 场景 | **未接**：餐饮没有打印来源 |
| 制作出品 | 排队 → 出品 → 划菜，可暂停、催、重做 | `fnb_kitchen_task` | 已有 |
| 加菜 / 催菜 | 新批次再送厨；催菜发 `URGE` | 同送厨 | 已有；催菜单打印未接 |
| 减菜 / 退菜 | 退菜单扣应收，厨房按处置停做或记损耗 | `fnb_return`、`RETURN_DISPOSE` / `LOSS` | 已有（现状扣在核心修正上） |
| 厨房缺菜退回 | 厨房缺料 / 沽清，退回前台换菜或扣掉 | 现有 `VOID` + 原因 | **待做**：厨房作废是否联动退菜、扣应收、推送前台，本稿未核，按待做计 |
| 换台 / 加桌 / 拼桌 | 改占台 | `fnb_table_operation` | 已有 |
| 合并两张临时点菜单 | 两桌并一单结帐 | — | **待做**（帶單並桌） |
| POS 列表 · 未结账 | 一桌一行，金额随加减菜刷新 | 账单投影进 `/biz/order` | **待做**（方案 A） |
| 预结单 | 结帐前给顾客看的对账单 | — | **待确认**是否需要 |
| 结账 | 冻结，不能再加菜；建唯一正式订单；现金 / 刷卡 / 扫码 / 付款码 / 链接 / 分次 | `fnb_settlement` → `ord_store_order` NORMAL、`ord_payment` | 已有（V2） |
| 结账小票 | 付清后打印 | `CASHIER_RECEIPT` | 已有 |
| POS 列表 · 已结账 | 链到正式订单，扫码付也在这里 | `ord_store_order` PAID | 列表行合并属方案 A |
| 售后退款 | 退在正式订单上，打退款小票 | 门店订单退款（C8）、`REFUND_RECEIPT` | **待做**：现状退在每批核心单上 |

先付后吃不走临时点菜单的「结帐前随时改」：每次送厨前就建订单并付款，付清才进厨房；其余（出品、打印、退款）与上表相同。

### 点餐流程：对象与表

临时点菜单**不另建表**，以账单 `fnb_check` 为聚合根，由三类行组成：

| 行 | 表 | 可否改 |
|---|---|---|
| 未送厨 | `fnb_check_cart_item` | 随意加、删、改 |
| 已送厨 | `fnb_order_line`（属 `fnb_order_batch`） | 不改写，只追加 |
| 已退 | `fnb_return_item`（按 `food_line_no` 指回批次行） | 只追加，计为负 |

这桌点了什么 = 批次行 − 退菜行 + 购物车行；应收 = Σ 批次行冻结应收 − Σ 退菜扣减（购物车行未送厨，不计）。

![堂食点餐流程：临时点菜单的对象与表](./diagrams/dine-ordering-seq.svg)

图以表为泳道，红色为待做。逐步：

| 步 | 动作 | 写入 | 状态 / 约束 | 厨房与打印 |
|---|---|---|---|---|
| ① 开台 | 选桌、人数；扫码顾客由店员授权 | `fnb_check`（OPEN）、`fnb_table_occupancy`（`check_no`）；扫码另写 `fnb_guest_session` | 一桌同时只有一张 OPEN 账单 | — |
| ② 点菜 | 开购物车，加、减、改行 | `fnb_check_cart` / `_item` | 多人同点以 `cart_version` 防并发 | — |
| ③ 送厨 | 提交购物车 | 重验报价、取库存需求计划；写 `fnb_order_batch`（`frozen_request`、`quote_ref`、`cart_no` / `cart_version`）与 `fnb_order_line`（**行应收，新增列**）；关闭购物车 | 批次 `PREPARED → ACCEPTED`；结帐收款中禁止送厨 | `DINING_ORDER_ACCEPTED` → `fnb_kitchen_ticket` / `_task`；KDS 刷新；送厨单打印（待接） |
| ④ 加菜 | 重复 ②③ | 新购物车、新批次 | 已送厨的批次不改 | 同 ③ |
| ⑤a 减菜（未送厨） | 改购物车行 | `fnb_check_cart_item` | — | — |
| ⑤b 减菜 / 换菜（已送厨） | 退菜，原因 + 操作人；换菜 = 退 + 加 | `fnb_return` / `_item`（`food_line_no`、`qty`、**扣减额，新增列**） | 不调核心；扣减按该行冻结应收折算 | `DINING_ORDER_CHANGED` → 停做 / 损耗；退菜单打印（待接） |
| ⑤c 缺菜退回 | 厨房作废 → 生成退菜行，推前台 | 同 ⑤b | **待做**（D5） | 推送前台 |
| ⑥a 换台 / 加桌 / 拼桌 | 改占台 | `fnb_table_occupancy`、`fnb_table_operation` | 账单不变 | 换台单（待接） |
| ⑥b 合并两张临时点菜单 | 乙账单的批次、购物车改挂甲，乙关闭 | 改 `check_no`；记操作 | **待做**（D6）；任一方收款中不可合并 | — |
| ⑦ 列表 · 未结账 | POS 列表一桌一行 | 只读：OPEN 账单 + Σ 应收 | 金额现算（不加汇总列，见下） | — |
| ⑧ 结帐 | 冻结 → 建正式订单 → 收款 | `fnb_settlement` / `_item`（FROZEN → COLLECTING）→ `ord_store_order` NORMAL + `ord_item`（`source_batch_no`）→ `ord_payment` | 付清 SETTLED、账单 CLOSED、释放占台；取消结帐回 OPEN | 结帐小票 |
| ⑨ 结帐后退菜 | 退在正式订单 | `fnb_return` + 门店订单退款（C8，退款单号新增列） | **待做** | 退款小票 |

现有表缺的三处（并入待定 D3 一起定）：

1. `fnb_check` 没有金额 —— 建议列表**现算**（一桌批次不多），不加汇总列，避免两处金额对不上。
2. `fnb_order_line` 没有价格，价格只在批次 `frozen_request` JSON 里 —— 建议送厨时把**行应收**写进行。
3. `fnb_return_item` 现在用 `core_line_allocation_ref` 指核心分摊 —— 改为按 `food_line_no` 退，并记**扣减额**；结帐后退菜再记**退款单号**。

### §0 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 后付加菜提交后，核心交易表不新增订单行；厨房照常受理出品 | `DiningOrderServiceImpl` POSTPAY 分支改为本地受理（不调 `placeForService`），仍发 `DiningOrderAccepted` |
| AC2 | 提交时价格仍以核心报价为准，库存需求计划仍由核心算 | `PricingCheckoutPort.revalidate*`（不变）；新调 `InventoryDemandPlanPort`，结果写进批次 `frozen_request.inventoryPlan`（字段名不变，出品扣料、取餐核销照读） |
| AC3 | 结帐前减菜 / 退菜只写餐饮，按冻结报价扣减该批应收 | `BusinessReturnServiceImpl` / `BusinessReturnApprovalServiceImpl`：无绑定的批次不调 `IndustryOrderAmendmentPort`，本地记扣减 |
| AC4 | 结帐时一桌只建一张正式订单，行带来源批次，金额 = 各批冻结应收 − 退菜 | `DiningPostpayCheckout` 冻结时从批次 + 本地退菜算行，不再逐批读核心 |
| AC5 | 结帐付清后退菜退在结帐门店订单上 | 退菜审批对已结帐批次转门店订单退款（通用 C8），按 `fnb_settlement_item` 找门店订单号 |
| AC6 | 进行中的桌出现在商家订单列表（一桌一行），结帐后链到门店订单，不重复计数 | 账单投影进 `/biz/order`（方案 A，见下「订单列表」） |
| AC7 | 日结、分帐、报表以批次应收 + 结帐订单为准；未结帐的桌报挂账 | `BusinessCloseServiceImpl`、`BusinessShareServiceImpl`、`DiningReportFactsPortAdapter`、`DiningTenderServiceImpl` |
| AC8 | 已按旧路径受理（有绑定）的批次照旧结帐、照旧退菜 | 各处按「批次有没有 `fnb_core_order_binding`」分流 |
| AC9 | 先付后吃、渠道订单行为不变 | PREPAY / CHANNEL 分支不动 |

孤立项：
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。后付自取 / 外送（`staffPlace` 也允许 `PICKUP` / `DELIVERY` 后付）是否一起改，**待定**（见待定 D1）。

### §1 现状与影响面

每批核心单（绑定 `fnb_core_order_binding`、或直接调 `IndustryOrderPort`）现在被这些地方用到，2026-12-18 按代码逐个核过：

| 依赖 | 现在用核心单做什么 | 改成 |
|---|---|---|
| `DiningOrderServiceImpl`（`customerPlace` / `staffPlace` / `bind` / `acceptUnpaid`） | 建核心单，绑定后受理 | POSTPAY 本地受理；绑定只留给 PREPAY |
| `KitchenTaskServiceImpl`（寄存 / 交接，约 1139 行） | 要求绑定 `BOUND` | 要求批次 `ACCEPTED` |
| `KitchenTaskServiceImpl`、`DiningPickupVerificationServiceImpl`、生产扣料 | 读 `frozen_request.inventoryPlan`（核心建单时给的） | 读餐饮提交时向 `InventoryDemandPlanPort` 取的同名字段 |
| `DiningPickupVerificationServiceImpl`（约 167 行） | 要求绑定 `BOUND` | 后付自取取决于 D1 |
| `BusinessReturnServiceImpl` / `BusinessReturnApprovalServiceImpl` / `FoodAmendmentSourcePortImpl` | 退菜审批后写核心修正 `ord_industry_amendment` | 结帐前本地扣减；结帐后转门店订单退款 |
| `DiningReturnServiceImpl` | 顾客退菜走核心售后 | 先付不变；后付结帐前并入营业退菜，结帐后转门店订单退款 |
| `DiningPostpayCheckout` | 逐批读核心 `effectiveReceivableMinor` 与分摊 | 读批次冻结报价 + 本地退菜 |
| `DiningTenderServiceImpl`（一桌帐单只读） | 逐批读核心应收 | 同上 |
| `BusinessCloseServiceImpl`（`coreSources`、`paidCheckouts`） | 按批次读核心应收，结帐单另核 | 未结帐批次报挂账，结帐后以门店订单为准 |
| `BusinessShareServiceImpl`（AA） | 读核心原单分摊 | 读批次冻结报价的行分摊 |
| `CheckCollaborationServiceImpl`（协作点菜、移行） | 读核心分摊 | 同上 |
| `DiningReportFactsPortAdapter` | 只认有绑定的批次 | 认 `ACCEPTED` 批次 |
| `DiningTransactionRecoveryServiceImpl`、`DiningOrderAuthorityServiceImpl` | 恢复「建核心单结果不明」的批次 | 后付批次不再有这一步；只剩结帐建单的恢复（V2 已有） |
| 核心 `StoreOrderProjection*`、`OrderPageQueryService.WITHOUT_DINE_BATCHES`、`TransactedOrders` | 过滤 `DINE_BATCH`、结帐付清时改点菜单 `pay_state` | 新数据没有 `DINE_BATCH`，过滤保留给旧数据；`markPaid` 对新结帐单是空操作 |

明确不受影响：厨房出品单、制作任务、厨显推送（以批次为主语）；先付批次全链路；渠道订单（`DiningChannelOrderBinder`）；结帐门店订单的建单、收款、退款（V2 已有）。

### §2 方案

**批次状态。** 后付：`PREPARED → ACCEPTED`（不再经过 `PLACING / UNKNOWN / BOUND`）；撤单 `staffCancel` 在 `ACCEPTED` 前直接 `CANCELLED`，不需要 `CANCEL_PENDING`（没有核心单可撤）。先付不变。

**应收从哪来。** 提交时报价已经冻结在 `frozen_request.quote`（`totals.receivableMinor`，以及按行的分摊）。批次应收 = 冻结应收 − 已审批退菜的扣减。退菜扣减按冻结报价的行分摊折算，折算与取整规则以核心 `IndustryOrderAmendmentServiceImpl` 现行算法为准（实现前先读清，本稿未核），做成餐饮侧一个纯函数，两边用同一组用例对账。

**结帐。** `DiningPostpayCheckout` 第 1 步改为读本地；第 2 步「按来源行合并」不变（行来源从核心分摊换成冻结报价分摊）；第 3–5 步不变。新旧批次可以在同一张结帐单里：有绑定的照旧读核心，没有的读本地。

**结帐后退菜。** 已进 `SETTLED` 结帐单的批次，退菜审批通过后调门店订单退款（`/biz/store-orders/...` 背后的通用退款，C8），金额是该行扣减额；`fnb_return` 记退款单号。

**订单列表（方案 A）。** `/biz/order` 增加「堂食账单行」：未结帐的账单一行（状态「进行中」，金额 = 各批应收合计，带点菜次数）；结帐中、已结帐的账单显示为它的门店订单。点菜单只作展开明细，不单独成行。

**开关。** 新增配置项 `food.postpay.local-batch`（默认关）。关着时完全是现状；开了以后新提交的后付批次走本地受理。按门店灰度。

#### 契约变更

- 端点：`/biz/order` 返回里出现堂食账单行（新增 `rowKind=DINE_CHECK` 与账单字段），收银机（Pocket）与 b-app 要能识别；其余端点不变。
- 库表：餐饮 `fnb_return` 要记「应收扣减额」与「结帐后退款单号」。要么加列（餐饮 Flyway V39，餐饮启动校验现要求版本恰好是 38，需一起改），要么先放进已有 JSON 列，**待定 D3**。核心交易库不加表。
- 权限码：无新增。
- i18n：订单列表「进行中 / 堂食」等词条，三端各补。
- 配置项：`food.postpay.local-batch`。

#### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-core/.../DiningOrderServiceImpl.java` | POSTPAY 本地受理；取库存需求计划 |
| 修改 | `food-core/.../KitchenTaskServiceImpl.java`、`DiningPickupVerificationServiceImpl.java` | `BOUND` 判断改为 `ACCEPTED`（有绑定的旧批次兼容） |
| 修改 | `food-core/.../BusinessReturnServiceImpl.java`、`BusinessReturnApprovalServiceImpl.java`、`DiningReturnServiceImpl.java` | 结帐前本地扣减，结帐后转门店订单退款 |
| 新增 | `food-core/.../policy/BatchReceivablePolicy.java` | 冻结应收 − 退菜扣减的纯函数 |
| 修改 | `food-core/.../DiningPostpayCheckout.java`、`DiningTenderServiceImpl.java` | 应收与行改读本地 |
| 修改 | `food-core/.../BusinessCloseServiceImpl.java`、`BusinessShareServiceImpl.java`、`CheckCollaborationServiceImpl.java` | 来源改为批次 + 结帐订单 |
| 修改 | `food-web/.../DiningReportFactsPortAdapter.java` | 认 `ACCEPTED` 批次 |
| 修改 | `shop-core/.../OrderPageQueryServiceImpl.java` 等 | 订单列表的堂食账单行（方案 A） |

### §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A 结帐前不建核心订单（本方案） | 核心里一桌一张正式订单；加减菜不碰核心；结帐后退菜退在收钱的单上 | 依赖面大（§1 共 14 处）；未结帐期间核心报表看不到这桌，要靠账单投影；改写 F-3 的设计决定 | 推荐，待确认 |
| B 维持现状，只在展示层合并 | 不动写入 | 修正记录照旧增长；结帐后退菜问题不解决；列表、计数、销量处处要去重 | 不推荐 |
| C 按 F-3：批次即 `ord_sub_order` | 去掉 `fnb_*` 与核心的双写，一批一行 | 仍是一桌多张核心单，列表与退菜问题与 B 相同；规模接近重写 | 与 A 不冲突的部分（搬表）可后做 |

### §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 餐饮侧退菜折算与核心不一致 | 结帐金额与旧路径不同 | 纯函数 + 与核心现有折算同一组用例对账；开关灰度 |
| 结帐建单失败或中断 | 这桌没有财务落点 | V2 已有幂等（结帐单号即 `clientOrderNo`）与轮询补建，沿用 |
| 未结帐的桌跨营业日 | 日结看不到收入 | 日结报挂账，列出未结帐账单与金额 |
| 新旧批次混在一桌 | 结帐、退菜分支多 | 按有无绑定分流，测试覆盖混合桌 |
| 库存需求计划不再随建单产生 | 出品扣料、取餐核销读不到 | 提交时直接取并写入同名字段，旧读法不变 |

### §5 测试计划（未实现，未跑）

| AC | 测试 |
|---|---|
| AC1 | `DiningOrderServiceTest#postpayLocalBatchCreatesNoCoreOrderAndDispatchesKitchen` |
| AC2 | `DiningOrderServiceTest#postpayLocalBatchFreezesQuoteAndInventoryPlan` |
| AC3 | `BusinessReturnServiceTest#unsettledLocalBatchReturnReducesReceivableWithoutCore` |
| AC4 | `DiningPostpayCheckoutTest#localBatchesCheckoutIntoOneStoreOrder`、`#mixedLegacyAndLocalBatches` |
| AC5 | `BusinessReturnServiceTest#settledBatchReturnRefundsOnStoreOrder` |
| AC6 | `StoreOrderProjectionTest#openDineCheckListedOnceAsCheckRow` |
| AC7 | `BusinessCloseEvidenceTest#unsettledLocalBatchesReportedAsOpenTab` |
| AC8 | 现有 `DiningPostpayCheckoutTest`、`DiningTenderServiceTest` 全部照过（开关关） |
| AC9 | 现有先付与渠道测试照过 |

### 待定

- **D1** 后付自取 / 外送是否一起改（它们没有账单，结帐路径不同）。
- **D2** 方案 A 订单列表的行结构与 Pocket 的配合时间。
- **D3** `fnb_return` 加列（餐饮 V39）还是先放 JSON 列。
- **D4** 与 F-3「批次即 `ord_sub_order`」的取舍写进 ADR；交易库审查单。
- **D5** 厨房缺菜退回：厨房作废后是自动生成退菜单扣应收，还是推给前台确认（换菜 / 退掉）。
- **D6** 合并两张临时点菜单（帶單並桌）：本方案下两桌都还没有正式订单，合并只动餐饮账单与批次归属，比现状（要合并核心单）简单，可排在本方案之后。
- **D7** 餐饮送厨单 / 退菜单 / 催菜单的纸单打印：需要一个餐饮打印来源接入打印中心 `KITCHEN` 场景，与本方案无依赖，可并行做；预结单是否需要待产品确认。

## 先吃后付节点清单：收银 POS / 服务员 POS（草稿，2026-12-20）

> 状态：**草稿，待确认**。只列节点，不改契约；每个节点写清谁触发、调哪个端点、要不要语音、要不要出纸、现在做到哪。端点与权限码 2026-12-20 按 `food-web/.../api/biz` 的控制器核过；语音、打印两列里标「待做 / 待确认」的没有代码。
> 只管先吃后付堂食（有桌、有账单）。先付后吃的差别只在 N4：送厨前先收款。

### 两种 POS 的分工

代码里**没有「服务员端」这个端**：收银 POS 与服务员 POS 调的是同一组 `/biz/x/food/**` 端点，区别只在登录人的权限码。目标分工取自 [多端功能矩阵](design/餐饮系统-多端功能矩阵与部署边界.md) §3.2–3.4。

| | 收银 POS（固定机 / 平板） | 服务员 POS（手持） |
|---|---|---|
| 开台、点菜、送厨、加菜、催菜、换台 | 操 | 操 |
| 上菜划菜 | 操 | 操（主要在这里） |
| 减菜（已送厨） | 申请 + 审批 | 只申请 |
| 预结单 | 操 | 申请 / 看 |
| 结帐 | 操 | **可发起**（N-2 已定，2026-12-20） |
| 收款 | 现金、刷卡、扫码、付款码 | 扫码 / 付款码；**现金与找零回收银台**（钱箱在收银台，待确认 N-6） |
| 交接班、钱箱 | 操 | — |
| 外设 | 小票机、钱箱、客显 | 无打印机（出纸走打印中心路由到固定打印机） |

现有权限码对不上这张表的地方（见待定 N-1）：开台、点菜、送厨都是 `VERIFY`；退菜申请与审批都是 `AFTERSALE`，分不出「只能申请」；结帐是 `ORDER_CREATE`；`pos:dine:void` / `gift` / `merge` 三个码已定义，餐饮端点还没用上。

### 节点

「谁」一列：收 = 收银 POS，服 = 服务员 POS，客 = 顾客扫码，厨 = 厨显。

| # | 节点 | 谁 | 端点（权限码） | 语音 | 打印 | 现状 |
|---|---|---|---|---|---|---|
| N1 | 开台：选桌、人数 | 收 / 服；客（`scanJoin=AUTO`，草稿） | `POST /biz/x/food/stores/{storeNo}/checks`（`VERIFY`） | — | 开台单 / 桌码小票：待确认 | 已有 |
| N2 | 授权顾客点菜 | 收 / 服 | `POST .../checks/{checkNo}/cart-sessions`；个人码 `POST /biz/x/food/parties` | 顾客扫码待授权 → 提示 POS：待做 | 个人码打印：待做 | 已有（提示与打印除外） |
| N3 | 点菜：加、减、改未送厨的行 | 收 / 服 / 客 | `POST .../stores/{storeNo}/carts`、`PUT .../carts/{cartNo}/lines/{ref}`、`.../lines/{ref}:archive`（`VERIFY`） | — | — | 已有 |
| N4 | 送厨：购物车变批次 | 收 / 服 / 客 | `POST .../stores/{storeNo}/batches`（`VERIFY`） | 顾客自助下单 → 提示 POS：待做；厨显新单提示音：待确认 | 送厨单（按工位）：未接；点菜单顾客联：待确认 | 已有；打印未接 |
| N5 | 加菜 | 同 N3 + N4 | 同上，新购物车、新批次 | 同 N4 | 送厨单标「加」：未接 | 已有 |
| N6a | 减菜（未送厨） | 收 / 服 / 客 | `.../carts/{cartNo}/lines/{ref}:archive` | — | — | 已有 |
| N6b | 减菜 / 换菜（已送厨） | 申请：收 / 服；审批：收（主管） | `POST .../batches/{batchNo}/business-returns`、`.../business-returns/{no}:approve`、`:link-replacement`（`AFTERSALE`）；厨房处置 `POST .../returns/{no}/kitchen` | 退菜 → 提示对应工位：待做 | 退菜单：未接 | 已有；扣减现状写核心修正（见「V2 第二步」） |
| N6c | 整批撤单（厨房未动） | 收 / 服 | `POST .../batches/{batchNo}:cancel`（`VERIFY`） | 同 N6b | 同 N6b | 已有 |
| N7 | 等叫 / 叫起 / 催菜 | 收 / 服 | `.../tasks/{taskNo}:hold`、`:fire`、`:urge`；按道 `.../courses/{no}:fire`（`RECEIVE`） | 催菜 → 提示工位：待做 | 催菜单：未接 | 已有 |
| N8 | 制作、出品 | 厨 | `.../tasks/{taskNo}:start`、`:ready`（`RECEIVE`） | 出品 → 叫服务员上菜（POS / 传菜口）：待做 | 出品标签：待确认 | 已有；语音未接 |
| N9 | 上菜划菜 | 服 / 收 | `.../tasks/{taskNo}:serve`（`RECEIVE`） | — | — | 已有 |
| N10 | 厨房缺菜退回 | 厨 → 收 / 服 | `.../tasks/{taskNo}:void`（`AFTERSALE`） | 缺菜 → 提示开单的 POS：待做 | — | 待做（D5）：作废后不联动退菜与应收 |
| N11 | 换台 / 并桌 / 拼桌 | 收 / 服 | `.../checks/{checkNo}:transfer`、`:combine-tables`、`.../tables/{tableNo}:share`（`VERIFY`） | — | 换台单（通知厨房改桌号）：未接 | 已有 |
| N12 | 预结单 | 收；服申请 | `GET .../checks/{checkNo}/tender`（只读帐单，`ORDER_VIEW`） | — | 预结单：待确认（D7） | 只读帐单已有；出纸没有 |
| N13 | 结帐：冻结、建正式订单 | 收 / 服（N-2 已定）；客自助结整桌：待做 | `POST /biz/x/food/checks/checkout`（`ORDER_CREATE`），再走 `/biz/store-orders/...` 收款 | 收款成功播报：通用收款链已有（`PaymentCollectionSpeech`，随 `payment.succeeded` 推给 App）；餐饮结帐单是否触发未核 | — | 已有（V2） |
| N14 | 分帐 / AA | 收 | `.../checks/{checkNo}/business-share-plans`、`:confirm`、`:cancel` | — | 每人一张小票：待确认 | 已有 |
| N15 | 结帐小票 | 收（付清自动出） | 打印中心 `CASHIER_RECEIPT` | — | 已有 | 已有 |
| N16 | 清台 | 自动（付清后）；收 / 服手动 | `POST .../checks/{checkNo}:clear`（`VERIFY`） | — | — | 已有 |
| N17 | 结帐后退菜 / 退款 | 收 | — | — | `REFUND_RECEIPT` | 待做：现状退在每批核心单上 |

开台之前的排队叫号（`/biz/x/food/queue-tickets:call-next` 等）、预约转开台已有，不属于本清单。

### 三端流程

同一张账单，三个端各走各的一段。下面每端一张表：这一步在本端做什么、调什么、另外两端看到什么。「另两端看到」一列目前都**靠手动刷新**，实时同步是扫码点餐草稿里的 `checks-stream` / 顾客 `stream`（未实现）。

#### 收银 POS（固定机，全流程 + 收款）

| 步 | 本端做什么 | 调用 | 另两端看到 |
|---|---|---|---|
| C1 | 桌台总览，看每桌状态与未结金额 | `GET .../stores/{storeNo}/tables`、`.../checks` | — |
| C2 | 开台：选桌、人数 | `POST .../stores/{storeNo}/checks` | 服：该桌变「用餐中」；客：扫码后可申请点菜 |
| C3 | 给扫码顾客授权 / 发个人码 | `.../checks/{checkNo}/cart-sessions`、`/biz/x/food/parties` | 客：可以加购物车了 |
| C4 | 代客点菜、送厨 | `.../carts`、`.../batches` | 服、客：已点列表多一轮；厨：新任务 |
| C5 | 加菜、催菜、等叫 / 叫起 | 同 C4；`.../tasks/{no}:urge` / `:hold` / `:fire` | 厨：新任务或催菜标记 |
| C6 | 减菜：未送厨直接删；已送厨申请并**审批** | `.../lines/{ref}:archive`；`.../business-returns`、`:approve` | 服：自己提的申请变已批；客：已点列表与应付减少；厨：停做 |
| C7 | 处理服务员提交的退菜申请、厨房缺菜 | `.../business-returns/{no}:approve` | 同上 |
| C8 | 换台、并桌、拼桌 | `:transfer`、`:combine-tables`、`:share` | 服：桌号变；厨：桌号变 |
| C9 | 预结：看整桌帐单（可出预结单，待确认） | `GET .../checks/{checkNo}/tender` | — |
| C10 | 结帐：冻结 → 建正式订单 | `POST /biz/x/food/checks/checkout` | 服、客：这桌「结帐中」，不能再加菜 |
| C11 | 收款：现金 / 刷卡 / 扫码 / 付款码 / 分次；也接服务员发起的那张 | `/biz/store-orders/...` | 客：付款页或已付 |
| C12 | 付清：小票、账单关闭、清台 | 自动；`:clear` 兜底 | 服：桌子空了；客：会话结束 |
| C13 | 取消结帐（顾客要再加菜） | 取消门店订单 | 服、客：回到可加菜 |
| C14 | 结帐后退菜 / 退款 | 待做 | — |

#### 服务员端（手持，桌边服务 + 发起结帐）

| 步 | 本端做什么 | 调用 | 另两端看到 |
|---|---|---|---|
| W1 | 看自己负责区域的桌台（按区域过滤：待确认 N-8） | 同 C1 | — |
| W2 | 带位开台 | 同 C2 | 收：未结账列表多一桌 |
| W3 | 桌边给顾客授权扫码点菜 | 同 C3 | 客：可以加购物车了 |
| W4 | 桌边代客点菜、送厨、加菜 | 同 C4 | 收：金额增加；厨：新任务 |
| W5 | 催菜、等叫 / 叫起 | 同 C5 | 厨：催菜标记 |
| W6 | 减菜：未送厨直接删；已送厨**只提申请**，等收银 / 主管批 | `.../business-returns`（不调 `:approve`） | 收：待审批一条 |
| W7 | 收到出品提示 → 上菜 → 划菜 | `.../tasks/{no}:serve`；提示为语音 V5（待做） | 收、客：该行「已上」 |
| W8 | 换台、并桌 | 同 C8 | 收：桌号变 |
| W9 | 顾客要结帐：给顾客看整桌帐单 | `GET .../checks/{checkNo}/tender` | — |
| W10 | **发起结帐** | `POST /biz/x/food/checks/checkout`（与收银同一端点） | 收：这桌「结帐中」，可接着收；客：不能再加菜 |
| W11 | 桌边收款：出码给顾客扫，或扫顾客付款码 | `/biz/store-orders/...` 的扫码 / 被扫 | 收：到帐；客：已付 |
| W12 | 顾客付现金：不在本端收，让顾客到收银台，收银在 C11 接这张结帐单 | — | 收：同一张结帐单 |
| W13 | 付清后清台、翻台 | 自动；`:clear` 兜底 | 收：桌子空了 |

服务员端**不做**：退菜审批、赠送 / 折扣 / 免单（只申请）、现金与找零、交接班、打印机与设备设置。

#### 扫码点餐端（顾客手机）

| 步 | 本端做什么 | 调用 | 另两端看到 |
|---|---|---|---|
| S1 | 扫桌码，开点菜会话，看菜单 | `POST /mp/x/food/sessions`、`GET /mp/x/food/catalog` | — |
| S2 | 入桌：等店员授权（现状）；或自己开台 / 自动加入（`scanJoin=AUTO`，草稿） | 店员侧 C3 / W3；`sessions/{no}:join` 未实现 | 收、服：有人申请点菜（提示为语音 V1，待做） |
| S3 | 点菜：加、减、改购物车，同桌多人共用一车 | `/mp/x/food/carts...` | 同桌其他人、收、服：购物车变化（现状要刷新） |
| S4 | 送厨：先吃后付不付款，直接进厨房 | `POST /mp/x/food/stores/{storeNo}/batches` | 收、服：新一轮（提示为语音 V2，待做）；厨：新任务 |
| S5 | 加菜：再点一轮 | 同 S3、S4 | 同上 |
| S6 | 减菜：未送厨自己删；已送厨只能申请退菜 | `.../lines/{ref}:archive`；`POST /mp/x/food/stores/{storeNo}/returns` | 收：待处理退菜 |
| S7 | 看已点与出品进度 | `GET /mp/x/food/batches/{batchNo}`（按批次查；整桌视图 `table-view` 未实现） | — |
| S8 | 呼叫服务员 / 催菜 | **没有端点**，待做 | 服：语音 V7 |
| S9 | 请求结帐（叫店员来结） | **没有端点**，待做 | 收、服：语音 V7 |
| S10 | 自助结整桌并付款 | **待做**（N-7）：现有 `/mp/x/food/batches/{batchNo}/settlements` 只能按批次结 | 收、服：这桌已付，自动清台 |
| S11 | 店员已发起结帐时：这桌「结帐中」，购物车锁住；扫店员出的码付款 | 通用收款链 | 收、服：到帐 |

#### 结帐可以从哪一端发起

| 发起端 | 路径 | 收款方式 | 现状 |
|---|---|---|---|
| 收银 POS | C10 → C11 | 全部 | 已有 |
| 服务员端 | W10 → W11，现金转 C11 | 扫码 / 付款码 | 端点已有；服务员角色要有 `ORDER_CREATE`（N-1） |
| 扫码点餐端 | S10 | 在线支付 | 待做（N-7） |

三端同时发起不会结出两张：结帐单按账单锁，已有进行中的回同一张（V2）。结帐中三端都不能再送厨；要加菜先取消结帐（C13）。

### 语音通知

现有两条，都不是「点餐流程里通知人」：

- **工位语音指令**：`POST /biz/x/food/stations/{stationNo}/runtime`，`action=CALL` + `deviceNo` + `voiceText`（`STORE_ADMIN`）→ 指定厨显 `voice:claim` 取走、`voice:acknowledge` 回执。是人手动发一句话到某台厨显，不随业务事件自动触发。
- **收款播报**：通用收款链，付款成功时带播报文案推给 App。

要补的是「事件 → 播给谁」这张表，每一行都**待做**：

| # | 事件 | 播给谁 | 例句 |
|---|---|---|---|
| V1 | 顾客扫码待授权（N2） | 收银 POS、该区服务员 | 「8 号桌请求点餐」 |
| V2 | 顾客自助送厨（N4、N5） | 收银 POS | 「8 号桌新订单」 |
| V3 | 新批次到工位（N4、N5） | 厨显 | 「热菜新单，8 号桌 3 道」 |
| V4 | 退菜 / 催菜（N6b、N7） | 厨显 | 「8 号桌宫保鸡丁退 1」/「8 号桌催菜」 |
| V5 | 出品待上菜（N8） | 服务员 POS、传菜口 | 「8 号桌水煮鱼请上菜」 |
| V6 | 缺菜（N10） | 开单的 POS | 「8 号桌水煮鱼缺货」 |
| V7 | 顾客呼叫服务 / 请求结帐 | 服务员 POS、收银 POS | 「8 号桌呼叫服务」 |
| V8 | 收款成功（N13） | 收银 POS | 「收款一百二十元」（已有能力，待核是否覆盖餐饮结帐单） |

建议做法：不另起通道。V3、V4 沿用厨显现有的 `FoodDeviceRefresh` 信号加一个「待播」队列（工位语音指令已有 claim / acknowledge，可复用）；V1、V2、V5–V7 挂在扫码点餐草稿的 `checks-stream`（POS 收本店账单变化）上，信号多带一个 `speak` 类别，文案由客户端按词条拼、本机 TTS 念。

### 打印

| # | 单据 | 触发节点 | 出在哪 | 现状 |
|---|---|---|---|---|
| P1 | 送厨单（含加菜标记） | N4、N5 | 各工位打印机 | 未接：`DiningKitchenAcceptedConsumer` 只派工，注明纸单等餐饮接入打印中心 |
| P2 | 退菜单 | N6b、N6c | 原工位 | 未接 |
| P3 | 催菜单 | N7 | 原工位 | 未接 |
| P4 | 换台单 | N11 | 相关工位 | 未接 |
| P5 | 预结单 | N12 | 收银小票机 | 待确认是否需要 |
| P6 | 结帐小票 | N15 | 收银小票机 | 已有（`CASHIER_RECEIPT`） |
| P7 | 退款小票 | N17 | 收银小票机 | 场景已有，餐饮结帐后退菜未接 |
| P8 | 点菜单顾客联、个人码、开台单 | N1、N2、N4 | 收银小票机 | 待确认是否需要 |

P1–P4 是同一件事：餐饮做一个打印来源接入打印中心 `KITCHEN` 场景（D7）。服务员 POS 没有打印机，所以这几张单必须由服务端按工位路由，不能靠发起的那台机器出纸。

### 节点对齐模块与表；打印、语音按门店可设定（2026-12-21）

主流程十个节点分属桌台、点单、改单、结帐、订单五个模块；打印与通知是挂在节点旁的两个旁路模块，节点发一次事件，两个模块各查自己的设定决定做不做。结帐前只写餐饮库，「发起结帐」时才生成订单（目标设计，见「V2 第二步」）。

| 节点 | 模块 | 写入的表 | 库 | 打印场景 | 语音事件 |
|---|---|---|---|---|---|
| 开台 | 桌台 | `fnb_check`、`fnb_table_occupancy`、`fnb_table_operation` | 餐饮 | — | — |
| 点菜 | 点单 | `fnb_check_cart`、`fnb_check_cart_item` | 餐饮 | — | — |
| 送厨 | 点单 → 出品 | `fnb_order_batch`、`fnb_order_line`；`fnb_kitchen_ticket`、`fnb_kitchen_task` | 餐饮 | `KITCHEN` | 厨房新单（V3） |
| 加菜 | 点单 | 同送厨，再追加一个批次 | 餐饮 | `KITCHEN_ADD` | 厨房加菜（V3） |
| 减菜（退菜） | 改单 | `fnb_return`、`fnb_return_item` | 餐饮 | `KITCHEN_VOID` | 厨房退菜（V4） |
| 并桌、换台 | 桌台 | `fnb_check_relation`、`fnb_table_occupancy`、`fnb_table_operation` | 餐饮 | 场景待加 | — |
| 发起结帐 | 结帐 | `fnb_settlement`、`fnb_settlement_item`、`fnb_check_freeze` | 餐饮 | `PRE_BILL` | 请求结帐（V7） |
| 生成订单 | 订单 | `ord_store_order`、`ord_item` | 交易 | — | — |
| 收款 | 订单 | `ord_pay_group`、`ord_payment` | 交易 | — | 收款到帐（V8） |
| 付清回写 | 结帐 | `fnb_settlement`、`fnb_check`、`fnb_core_order_binding` | 餐饮 | `CASHIER_RECEIPT`（已接） | — |

表的归属依表名与先前读过的代码，每个节点实际写哪几张未逐个读实现核对。并桌、换台的端点已有：`POST /biz/x/food/checks/{checkNo}:transfer`、`:combine-tables`；并桌后几张账单怎么合成订单未读实现。

**打印：设定能力已有，缺的是餐饮没提交。** 2026-12-21 读了打印中心的表结构与场景目录（`print-core/src/main/resources/print/print-scene-catalog.json`）：

| 要设定的 | 落点 | 说明 |
|---|---|---|
| 哪个环节打印 | 场景码 | 目录里已有 `KITCHEN`、`KITCHEN_ADD`、`KITCHEN_VOID`、`URGE`、`PRE_BILL`、`CHECKOUT`、`CASHIER_RECEIPT` |
| 是否打印 | `prn_scene_policy.enabled` | 按门店、按场景一行；另有 `trigger_types` |
| 打印哪些内容 | `prn_template_catalog.content` | 按门店、按场景的模板，分版本与变体 |
| 打到哪台打印机 | `prn_route_catalog.rules` | 按场景的路由规则 |

所以打印不建新表，要做的是：餐饮在送厨、加菜、退菜、催菜、预结各节点向打印中心提交（P1–P5，现在只有 P6 接了）；并补一个换台 / 并桌场景（P4，目录里没有）。`CHECKOUT` 与 `CASHIER_RECEIPT` 两个场景的分工未读定义。

**语音：没有设定表，需要新建。** `fnb_kds_voice_command` 只存厨显工位的手动叫号，没有「哪个事件播、播给谁、播什么」。建议仿打印的结构在餐饮库加两张表（暂名），事件码与打印场景对齐：

| 表 | 作用 | 主要字段 |
|---|---|---|
| `fnb_notice_rule` | 设定 | 门店、事件码、是否启用、播给谁（厨显工位 / 服务员 / 收银台）、方式（语音 / 弹窗）、话术模板 |
| `fnb_notice_delivery` | 待播记录 | 事件来源单号、目标设备、渲染后的文字、状态（待播 / 已领取 / 已确认） |

传输仍按上文「语音通知」的建议走现有信号通道，这两张表只管设定与待播。代价：餐饮库可直接改，但要出 V39 迁移并同步改启动校验（现在要求版本恰好是 38）。

### 待定

- **N-1** 权限码：服务员「只能申请退菜」「不能结帐、不能收现金」现在分不出来。是给餐饮端点换上更细的码（退菜申请 / 审批分开，`pos:dine:void` 等用起来），还是靠预置角色不给 `AFTERSALE` / `ORDER_CREATE`？动权限码属档位 2。
- ~~**N-2** 服务员能不能发起结帐~~ —— **已定（2026-12-20）：可以**。服务员端调同一个 `checks/checkout`，建出的门店订单在服务员端收扫码 / 付款码，或在收银台接着收（V2 已支持「已有进行中的结帐回同一张」）。
- **N-6** 服务员端收不收现金。本稿按不收写（钱箱与交接班在收银台）；若要收，现金要记到服务员自己的班次上。
- **N-7** 顾客在扫码端自助结整桌：现有顾客结帐只能按批次（`/mp/x/food/batches/{batchNo}/settlements`），没有整桌入口，也没有「请求结帐 / 呼叫服务」。
- **N-3** 服务员 POS 是哪一个端：Pocket 的服务员登录形态，还是 b-app 的手持页。
- **N-4** 语音表 V1–V8 哪些首期要；TTS 在客户端念还是服务端下发音频。
- **N-5** P5、P8 这几张纸要不要。
- **N-8** 服务员端是否只看自己负责的区域 / 桌，出品提示是否只发给该区服务员（现在桌台没有「负责人」）。
- **N-9** 语音设定是否按上面两张表做（要出餐饮 V39）；「收款到帐」现在走通用收款播报，是否并进这套设定。
- **N-10** 换台 / 并桌要不要出纸；要的话打印中心补场景。

## 扫码点餐：一人一码 / 多人一码与实时同步（草稿，2026-12-18）

> 状态：**草稿，待确认**。档位 2：新增顾客端端点与 SSE 流、改餐饮表、改门店点餐策略。建立在上文「临时点菜单」模型上（账单为根、批次送厨后不改写），先吃后付与先付后吃都适用。

### 现状（2026-12-18 按代码核过）

| 能力 | 现状 | 位置 |
|---|---|---|
| 桌码 | 一桌一个，可轮换、吊销，只存哈希 | `fnb_table_token`；`DiningSessionServiceImpl`（`rotate-token` / `revoke-token`） |
| 扫码 | 每扫一次开一个点菜会话，30 分钟、可匿名，只有看菜单权限 `TABLE_MENU` | `fnb_guest_session`；`POST /mp/x/food/sessions` |
| 入桌 | **只能店员授权**：给会话绑 `check_no` 并加 `CHECK_CART` | `POST /biz/x/food/checks/{checkNo}/cart-sessions`（`CheckCartServiceImpl.authorizeSession`） |
| 多人点同一车 | 数据上已支持：绑到同一账单、带 `CHECK_CART` 的会话都能改这张账单的购物车；行记 `added_by`、`seat_no` | `CheckCartServiceImpl.customer()` / `authenticate()` |
| 并发 | 改行带**整车版本**，两人同时改必有一人冲突 | `CheckCartServiceImpl.editable` |
| 付款模式 | 匿名只能后付；先付要登录买家付款；`payMode` 须等于门店策略 | `DiningOrderServiceImpl.customerPlace` |
| 推送 | **只有厨显 / 叫号屏**：业务提交后发只带门店与工位的信号，经 RabbitMQ 广播到每个实例，SSE 推 `refresh`，屏再拉；连上推一次全量，30 秒兜底 | `FoodDeviceRefresh`、`BrokerFoodDeviceRefresh`、`FoodKdsStreamTransportImpl`、`GET /biz/x/food/kitchen-stream` |
| 顾客端同步 | **没有**：顾客端无流、无桌面视图，别人加的菜要自己刷新 | — |

### 两种扫码模式

| | 多人一码（SHARED） | 一人一码（PERSONAL） |
|---|---|---|
| 码 | 桌码，一桌一张 | **两种入口都支持**（S1 已定）：① 扫桌码后选「各点各的」；② 店员在 POS 给每人发个人码（见下「个人码」） |
| 购物车 | 一桌一张共享车，所有人看到、都能改 | 每人一张车（`check_no` + `session_no`） |
| 送厨 | 任何人提交整车；提交时锁车，其他人看到「送厨中」 | 各自提交自己的车，一人一个批次 |
| 账单 | 同一张临时点菜单（账单） | 同一张；批次记 `session_no`，可按人看 |
| 后付 | 送厨即进厨房；最后一桌结帐 | 同左；结帐时可按人（按批次的会话）分帐 |
| 先付 | 提交人付这一批，付清才进厨房；其他人看到「等 X 付款」 | 各付各的批次 |
| 看得到什么 | 全桌的车、全桌已送厨的菜 | **只看自己的**（S3 已定）：自己的车、自己送厨的批次与出品状态、自己的应付；看不到别人点了什么 |
| 同步给谁 | 购物车、送厨、出品、结帐变化推给全桌 | 信号照推全桌（不带数据），拉到的视图按人过滤 |

两种模式下厨房、打印、结帐都不变：主语仍是批次与账单。模式是门店点餐策略的一项（`scanMode`），也可以按桌覆盖。

### 个人码（一人一码的第二种入口）

店员在 POS 为这桌每位客人发一个码，客人扫了直接进自己的会话与购物车，不必先扫桌码、不必等授权。

- 沿用现有能力：`POST /biz/x/food/parties`（`DiningIdentityServiceImpl.createStaffParty`）已能按账单发一个带显示名、有效期的点菜身份，密钥只返回一次、库里只存哈希，可 `:revoke` 吊销。个人码 = 把这把密钥做成二维码。
- 要补：请求里带座位号与模式（`PERSONAL`），发出的会话直接带 `CHECK_CART`、绑定账单；POS 一次可为多人批量发码、可打印（打印中心新场景，或先在屏上展示）。
- 扫桌码选「各点各的」与扫个人码，进来后是同一种会话，后续购物车、送厨、同步完全相同；区别只在入桌方式（前者走 `scanJoin`，后者店员已授权）。
- 同一桌可以混用：有人扫个人码，有人扫桌码加入。桌的 `scanMode` 决定购物车是共享还是各人一张；个人码发出时即视为 PERSONAL 会话。

### 入桌

扫码 → 开会话（`TABLE_MENU`）→ 入桌。新增门店策略 `scanJoin`：

- `STAFF`（现状）：店员在 POS 授权，会话才拿到 `CHECK_CART`。
- `AUTO`：桌子空着时，第一个扫码的人自动开台（账单 + 占台，人数由他填）；桌上已有 OPEN 账单时，后来者自动加入。开台与授权沿用现有锁（桌台资源锁、会话版本）。
  - **开台由首位扫码者完成（S2 已定，2026-12-18）**：桌子空着时，第一个扫码的人看到「开台」页，填人数（及门店要求的其他开台项，如儿童椅），确认即开台，不需要店员二次确认。他的会话成为这桌的开台人（显示在 POS 上），后来者直接加入，不再填人数。
  - 两人同时扫空桌：开台按桌台资源锁串行，后到的人收到「已开台」并自动加入，不会开出第二张账单。
  - 人数之后可由店员在 POS 改，或由开台人在顾客端改（改账单人数，发 `ORDER` 信号）。
  - 防误开：开台后若一段时间（门店可配，如 15 分钟）没有任何送厨，POS 提示「疑似空开台」，店员可一键关单释放桌台。

先付且匿名的会话可以点菜、进共享车，但**不能当提交人**（提交要付款，须登录）；共享车里由已登录的人提交。

### 桌面视图（同步的内容）

新增 `GET /mp/x/food/sessions/{sessionNo}/table-view`（顾客）与 POS 现有单桌帐单接口对齐。一次返回：

- 账单：状态、人数、模式、`view_version`（见下）；
- 购物车：SHARED 返回共享车，PERSONAL 返回自己的车，行带 `added_by` 显示名；
- 已送厨：各批次与行（谁点的、哪轮）、每行出品状态（排队 / 已出 / 已上 / 已退）；PERSONAL 只返回本会话的批次；
- 金额：应收合计（上文「点餐流程」的算法）、先付批次的付款状态与付款人；PERSONAL 只返回自己的小计；

**PERSONAL 的可见范围（S3 已定，2026-12-18：只看自己的）**：按会话过滤在桌面视图接口里做，一处判定。批次靠 `session_no` 归属（上文契约：PERSONAL 批次记 `session_no`）。例外只有两处：

- **结帐**：发起结帐的人要看到整张账单才能付；后付一桌结帐时，付款页显示全桌明细，或只显示「按人分帐」后自己那份（由门店结帐方式决定）。
- **店员 / POS**：始终看全桌。
- 结帐：是否结帐中、已结帐。

`view_version` = 账单版本 + 购物车版本 + 最近一次出品事件序号的组合，客户端据此判断要不要再拉。

### 推送：SSE + MQ

沿用厨显已经跑通的模式，扩到顾客与 POS：**推信号，不推数据**。

![扫码点餐时序：多人一码共享购物车，SSE + MQ 同步到每个人](./diagrams/dine-scan-order-seq.svg)

1. **发信号**：购物车改动、送厨受理、退菜、出品事件、结帐状态变化，在事务提交后发 `DiningTableRefresh` 信号 `{entityNo, storeNo, checkNo, kind, version}`，`kind` ∈ `CART` / `ORDER` / `KITCHEN` / `PAY`。实现照 `FoodDeviceRefresh`：提交后发、从不抛错；配了中间件经 MQ 广播，没配只在本进程。
2. **MQ 广播**：用现有 `MessageBroker`（RabbitMQ），每个实例一条广播订阅（与 `BrokerFoodDeviceRefresh` 同法），因为顾客的 SSE 连接可能连在任意实例上。
3. **SSE 推送**：每个实例维护「账单号 → 连接」的表。
   - 顾客：`GET /mp/x/food/sessions/{sessionNo}/stream`，凭会话令牌订阅，连接随会话过期或吊销断开；
   - POS：`GET /biz/x/food/stores/{storeNo}/checks-stream`，收本店所有账单的变化，刷新「未结账」列表；
   - 厨显：不变。
4. **拉取**：客户端收到 `refresh` 后比较版本，变了才拉桌面视图。连上先推一次全量；每 30 秒兜底一次并重新核验会话。丢一条信号最多晚 30 秒补上。
5. **过滤**：PERSONAL 模式下 `CART` 信号带 `sessionNo`，只推给车主；其余推全桌。信号不带数据，别人收到也只会拉到自己的视图，不会泄露内容；隐私只靠拉取接口的按人过滤保证。

为什么不直接推数据：信号丢了、重复了、乱序了都无害（拉的总是当前状态）；权限只在拉取接口里判一次；不同角色（顾客、POS、厨显）看到的内容不同，也不用为每种角色组装推送体。

### 共享车的并发

整车版本会让多人同时加菜互相冲突。改为：

- **加菜**：客户端生成 `source_line_ref`（已有字段，作为行的幂等键），新增行不校验整车版本；
- **改 / 删某行**：只校验该行版本；
- **提交**：校验整车版本，提交时锁车（状态 `SUBMITTING`），其他人的改动返回冲突并提示「已送厨，请在下一轮加」。

### 契约变更

| 类别 | 变更 |
|---|---|
| 端点 | 新增 `GET /mp/x/food/sessions/{no}/table-view`、`GET /mp/x/food/sessions/{no}/stream`（SSE）、`GET /biz/x/food/stores/{storeNo}/checks-stream`（SSE）；入桌 `POST /mp/x/food/sessions/{no}:join`（`AUTO` 模式下开台或加入，可带「各点各的」）；`POST /biz/x/food/parties` 加座位号、模式与批量发码；购物车行改为行级版本（请求体兼容） |
| 库表 | `fnb_guest_session` 加显示名（如「A 先生」/ 座位号）；`fnb_check_cart_item` 加行版本；`fnb_order_batch` 已有 `buyer_no`，PERSONAL 再记 `session_no`（或从购物车 `session_no` 带过来）。均在餐饮库，按 D3 一起定 |
| 配置 | 门店点餐策略加 `scanMode`（`SHARED` / `PERSONAL`）、`scanJoin`（`STAFF` / `AUTO`） |
| 消息 | 新事件类型 `FOOD_TABLE_REFRESH`（广播，只带信号） |
| i18n | 顾客端「送厨中 / 等 X 付款 / 已上菜」等词条 |
| 调用方 | Pocket 与 b-app 的 POS 列表接 `checks-stream`；改 `/biz` 前查 Pocket |

### 风险

| 风险 | 缓解 |
|---|---|
| 小程序没有原生 `EventSource` | 用分块请求读 SSE（`enableChunked`）；不支持的环境退回 5–10 秒轮询桌面视图，同一个版本比较逻辑 |
| 顾客连接数远多于屏 | 每实例连接表只按账单号索引；连接寿命不超过会话（30 分钟）；兜底间隔可调 |
| 自动开台被路人扫码占桌 | `AUTO` 只在门店开启；桌码可轮换；开台后久无送厨 POS 提示「疑似空开台」，店员一键关单 |
| 先付提交人迟迟不付 | 支付超时撤单、车解锁回到可编辑，全桌收到 `CART` 信号；可改由他人提交 |

### 测试计划（未实现，未跑）

| 场景 | 测试 |
|---|---|
| 两个会话同时加不同菜不冲突 | `CheckCartServiceTest#sharedCartConcurrentAddsDoNotConflict` |
| 提交后他人改动被拒 | `CheckCartServiceTest#submittingCartRejectsEdits` |
| AUTO 第一人开台、后来者加入 | `DiningSessionServiceTest#autoJoinOpensThenJoinsCheck` |
| 两人同时扫空桌只开一张账单 | `DiningSessionServiceTest#concurrentFirstScansOpenOneCheck` |
| 先付匿名不能提交 | `DiningOrderServiceTest#anonymousCannotSubmitPrepay` |
| 信号经广播到达另一实例的连接 | `FoodTableStreamTransportTest#signalReachesSubscriberOnOtherInstance` |
| PERSONAL 的购物车信号只给车主 | `FoodTableStreamTransportTest#personalCartSignalOnlyToOwner` |
| PERSONAL 的桌面视图只含自己的车、批次与小计 | `DiningTableViewServiceTest#personalViewShowsOnlyOwnLinesAndSubtotal` |
| 会话过期断开流 | `FoodTableStreamTransportTest#expiredSessionClosesStream` |

### 多人扫码后的结帐：一人结整桌 / 分帐（草稿，2026-12-21）

多人一码（SHARED）下的整条线：多位顾客扫同一张桌码 → 每人一个会话，绑到同一张账单 → 共用购物车各自加菜，互相看到对方点的（靠「桌面视图」与推送）→ 任一人送厨、加菜 → 任一人发起结帐 → 生成**一张**门店订单 → 一人付全额，或分帐各付各的 → 全部付清才回写账单、可清台。不管几个人点、谁付钱，账单与订单都只有一张；分帐只是把这张订单拆成多笔付款。

| 环节 | 模块 · 表 | 现状（2026-12-21 按代码核过，另注者除外） |
|---|---|---|
| 入桌 | 桌台 · `fnb_guest_session`、`fnb_check` | 只能店员逐个授权；首位开台、后到自动加入见上文「入桌」，未做 |
| 共用购物车 | 点单 · `fnb_check_cart`、`fnb_check_cart_item` | 数据已支持，行记 `added_by`、`seat_no`；并发按整车版本，见「共享车的并发」 |
| 互相看到 | 通知 · 桌面视图 + 推送 | 没有，见「桌面视图」「推送」 |
| 送厨、加菜 | 点单 · `fnb_order_batch` | 已有 |
| 顾客发起整桌结帐 | 结帐 · `fnb_settlement` | 没有：顾客端只能按批次结（`/mp/x/food/batches/{batchNo}/settlements`），整桌结帐只有商家端 `checks/checkout`（即 N-7） |
| 分摊方案 | 结帐 · `fnb_business_share_plan` | 有表有端点（`/biz/x/food/checks/{checkNo}/business-share-plans`，`:confirm`、`:cancel`），`mode` = `BY_PERSON` / `BY_AMOUNT` / `BY_LINE`；只有店员能建 |
| 按分摊方案收款 | 订单 · `ord_pay_group`、`ord_payment` | 没有：分摊方案的表注明只记「谁该出多少」，不驱动收款 |
| 一张订单多人各付一笔 | 订单 | **未核实**：付款组能否收多位顾客的多笔付款，没读核心实现 |

建议做法：分帐 = 一张订单 + 一份已确认的分摊方案 + 每人一笔付款。顾客端新增整桌结帐入口（与商家端同一个结帐单，已有进行中的回同一张），结帐单上可选「我付全部」或「分帐」；分帐时每个会话看到自己的应付，各自付款，订单累计付清后照常发已支付事件。

待定：

- **S5** 有人没付：建议订单保持部分已付，余额可由任一人补付或到收银台收，全部付清才清台。
- **S6** 部分人付了之后取消结帐（如要加菜）：已付的几笔是退回，还是留作这张账单的预收。
- **S7** 按菜分帐时，公共菜、服务费、整单优惠怎么摊：平摊还是指定人承担。
- **S8** 谁能发起分帐、改分摊方案：任一顾客、开台人，还是只有店员。
- **S9** 一张订单能否由多位顾客各付一笔：先核核心付款组；不支持时属交易侧改动，按交易库审查流程走。（2026-12-21 补：交易库已有 `ord_split_plan`、`ord_split_share`，`ord_payment` 带 `splitShareNo`，但没有 service 用到；见设计文档 §9。）

### 待定

- ~~**S1** 一人一码的入口~~ —— **已定（2026-12-18）：两者都支持**，扫桌码选「各点各的」与店员发个人码并存，见「个人码」。
- ~~**S2** 自动入桌时谁开台~~ —— **已定（2026-12-18）：首位扫码者填人数并开台，店员不二次确认**，见「入桌」。
- ~~**S3** 一人一码能否看到别人的菜~~ —— **已定（2026-12-18）：只看自己的**（车、已送厨、小计），结帐与店员除外，见「桌面视图」。
- **S4** 先付共享车的付款人能否转交，超时时长。

## 模块与组件（2026-12-21）

模块清单、各模块职责与 service 定义、先吃后付与先付后吃两张流程图、三端差别、打印与通知的事件设定、与现状的对齐，单独成文：[餐饮点餐-模块清单与流程](./design/餐饮点餐-模块清单与流程.md)（草稿，待确认）。

那份文档里的两点与本文上面的草稿不同，以它为准、待确认后回头改本文：

现有代码逐项对到端点、service、表的明细：[餐饮点餐-现状对齐清单](./design/餐饮点餐-现状对齐清单.md)。各部分的职责、业务逻辑、接口，开发任务与落地顺序，按三个端与两个场景的流程图：[餐饮点餐-开发任务与接口清单](./design/餐饮点餐-开发任务与接口清单.md)（草稿，待确认）。系统内事件经 MQ（沿用 ADR-067 的发件箱与 RabbitMQ），不另建事件表。各模块的表在交易库还是行业库、数据在表之间怎么流：[餐饮点餐-数据库清单与数据流向](./design/餐饮点餐-数据库清单与数据流向.md)。 零售是底层、餐饮用自己的服务与库并调零售共用接口的调用关系：[餐饮点餐-餐饮与零售调用关系](./design/餐饮点餐-餐饮与零售调用关系.md)（草稿）。 以上几份对齐后的数据库表迁移、补充与优化代码清单、任务顺序：[餐饮点餐-开发方案](./design/餐饮点餐-开发方案.md)、[餐饮点餐-API代码数据库清单](./design/餐饮点餐-API代码数据库清单.md)（每个接口、类、表的状态）（草稿，任务顺序以它为准）。

- **名词**：本文的临时点菜单 / 账单，在那里统一叫**预点单**。
- **先付后吃不建预点单**：下单即建订单、付清才进厨房，不开台，购物车挂在桌号下。本文「扫码点餐」一节写的是先付会话也绑账单、共享车挂在账单下。

## 没做 / 待定（需要产品或架构决定）

1. **「加菜只写 `fnb_order_batch` / `fnb_order_line`，不每批建核心单」没做。** 每批的核心单现在被这些地方直接依赖：退菜（`DiningReturnServiceImpl` 走核心售后）、营业退款（`BusinessReturnServiceImpl`）、日结（`BusinessCloseServiceImpl.coreSources` 按批次读核心应收）、分帐（`BusinessShareServiceImpl`）、厨房寄存（`KitchenTaskServiceImpl` 要求 BOUND 绑定）、取餐核销、协作点菜、报表事实。去掉要先把这些都改成以餐饮行 + 结帐门店订单为准，是单独一块工作。**设计草稿见上文「V2 第二步」**（含现状 / 目标时序图与逐项依赖）。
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
