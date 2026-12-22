# TDD-餐饮点餐 M9：零售侧（试算来源、权益占用、人工调整、超时关单事件、分帐）

状态：已确认（12-21 用户：待定项「全部照建议」）；**M9 本期收尾（12-21）**：步骤 1、4、5、6、7a、7b、7c 已实现；步骤 2、3 本期不做（见 §8）
档位：1（权益、调整、关单事件：改端口契约与事件，不加表）；分帐部分按 2 档处理（新接口族、交易库表从无代码到启用，可能加列）
关联：[开发方案](./design/餐饮点餐-开发方案.md) §6 M9 / M8+；[API、代码、数据库清单](./design/餐饮点餐-API代码数据库清单.md) §1.9、§2.12、§3.7；
[主链 TDD](./TDD-餐饮点餐主链-迁行业库与状态加补偿.md) M7、M8 各节；Pocket 仓 `docs/订单开发任务-2026-12-15.md` V2、A5
创建：2026-12-21 · 归属：订单域（shop-core / shop-base / shop-gateway）；餐饮插件只在 M8+ 由餐饮会话接

## §0 对账一 · 需求 → 设计

需求来源是开发方案 2.1 第 13、14、15、18 条与 M9 一行，没有单独的 PRD 条目，按其写成验收标准：

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 行业试算能以「预点单」为来源 | 步骤 1：核心几处写死 `CART` 的校验放开为白名单 `CART`、`CHECK` |
| AC2 | 行业试算能带券、积分（储值见待定 W-2），一带就拒绝的现状去掉 | 步骤 2：`PricingCheckoutServiceImpl.baseline` 改为按选择算，权益分摊写 `ord_price_quote_allocation` |
| AC3 | 权益在建单时占用、付清核销、取消/超时释放，可重放、不重复扣 | 步骤 3：门店订单按试算建单，`ord_price_quote_allocation.status` PENDING→COMMITTED/RELEASED，挂付清与取消 |
| AC4 | 人工调整放开：来源认预点单；有效期放长；抹零待 S-1 | 步骤 4：`PricingManualPlanCompiler`、`PricingManualAdjustmentServiceImpl` |
| AC5 | 零售超时关单时，行业能收到取消事件 | 步骤 5：`OrderServiceImpl.closeOne` 对每张被取消的子单发 `StoreOrderCancelled` |
| AC6 | 一张门店订单可以分帐、按份收款，付够才付清 | 步骤 6：启用 `ord_split_plan`/`ord_split_share`，收款按份收部分金额 |

## §1 现状与影响面（12-21 读代码核对）

**试算**
- 行业试算 `PricingCheckoutServiceImpl.baseline()` 只要 `Selection` 带了券、储值户或积分就抛 `PRICING_OWNER_UNSUPPORTED`；存的试算固定是空选择、零资金。
- 写死 `CART` 的地方：`PricingManualPlanCompiler:86`、`PricingFundingSourcePolicy:34`、`IndustryOrderServiceImpl:1417,1455`、
  `IndustryOrderAmendmentServiceImpl:1156`、`IndustryFulfillmentServiceImpl:1153`（后三处是先付建单、改单、履约，M9 只动试算与调整两处）。
- 来源事实由行业提供：餐饮是 `FoodPricingSourceFactsPortImpl`（`DiningPricingSourcePolicy.source` 也只认购物车）。**预点单的来源事实是餐饮侧的活**（M8+）。
- 表已备好：`ord_price_quote` 有 `coupon_discount_minor`、`points_discount_minor`、`stored_planned_minor`、`cash_due_minor`；
  `ord_price_quote_allocation` 有 `allocation_kind`（COUPON/POINTS/STORED_VALUE…）、`benefit_ref`、`points`、`status`（PENDING/APPLIED/COMMITTED/RELEASED/CANCELLED/EXPIRED）、
  `authorization_no`、`pay_group_no`、`store_order_no`。行业试算现在不写分摊行。

**权益**
- 商城下单链：旧券 `CouponPort.markUsed` 建单即用掉、`release(payGroupNo)` 退回；新券 `EntitlementOrderUseServiceImpl` stage→付清/取消 decide，经发件箱
  由 `EntitlementOrderUseDecisionConsumer` 调支付侧 `EntitlementUsePort` prepare/commit/release；积分 `PointsOrderPlacementCoordinatorImpl` 提交后 hold、
  取消 release（实现在仓库外）。**商城下单链没有储值**；储值只在服务单 `EntitlementServiceOrderServiceImpl`（`EntitlementUsePort` 的 `STORED_VALUE`）。
- 门店订单（`ord_store_order`）不挂任何权益：`IndustryStoreOrderPortImpl` 把优惠当一行整单折扣（`AdjustmentCmd DISCOUNT`）；
  `StoreOrderServiceImpl.cancel`、`cancelAbandonedQuickPay` 不碰券、积分、储值。M8 的后付结帐就是走这条，不经试算。

**人工调整**：提出、审批、重算已有；来源只认 `CART`；`ROUNDING` 两处直接拒绝；调整单有效期 `min(试算到期, now+120s)`。

**超时关单**
- `OrderAutoCloseJob`（每分钟）→ `closeExpiredOrders` → `closeOne`：只扫 `ord_pay_group` 的待付单（先付行业单在这里），CAS 后对 WAIT_PAY 子单经状态机取消、
  释放库存/券/活动/积分、提交后关支付单；**只发 `CardSaleEvents.Cancelled`，不发 `StoreOrderCancelled`**。
- 状态机自己的 `emit("StoreOrderCancelled")` 不会上总线（`TradeStatusWriter` 用的是 `SignalPublisher.NONE`）。
- 现在发 `StoreOrderCancelled` 的只有店员取消 `StoreOrderServiceImpl.cancel:833`（`event="CANCEL"`）。餐饮 `DiningPaidEventConsumer` 只认 `caller=FOOD`；
  行业单的子单 `caller` 由 `IndustryOrderServiceImpl:805,846` 写成 `FOOD`，事件里带得出。
- 门店订单本身没有按 `pay_deadline_at` 的超时关单（只有快速收款闲置 30 分钟作废）；后付结帐的门店订单不需要。

**分帐**
- `ord_split_plan`（含 `check_no`、mode BY_PERSON/BY_AMOUNT/BY_LINE、状态 DRAFT/CONFIRMED/CANCELLED、快照与哈希）、`ord_split_share`
  （`due_minor`、`paid_minor`、状态 UNPAID/PARTIAL/PAID/CANCELLED、`record_no`）、`ord_payment.split_share_no`：表与实体、Mapper 都在，**没有一行代码读写**。
  `ord_split_plan` **没有 `store_order_no` 列**。
- 收款：`StoreOrderSettlementServiceImpl.paidMinor` 把多笔收款相加，付够才 `settle`，所以多笔部分收款本来就能累计；
  但扫码/链接收款 `StoreOrderCollectionService.attempt:183` 要求金额等于剩余应付，否则 `STORE_ORDER_AMOUNT_EXCEEDS_DUE`。现金、线下记录可以部分。

**影响面**：shop-core 的试算、调整、门店订单、关单；shop-base 的 `PricingCheckoutPort`、`IndustryStoreOrderPort`；shop-gateway 的收款。
不动：商城下单链的权益做法、美业、进销存。Pocket：步骤 1–5 不改任何 `/biz` 端点；步骤 6 只新增端点，收款端点加可选字段（不删不改，按规矩仍查过 Pocket 调用）。

## §2 方案（分六步，每步单独确认、单独提交）

### 步骤 1：试算来源加预点单（已实现，12-21）
- 核心认的来源类型从写死 `CART` 改为常量白名单 `{CART, CHECK}`（实际放在 `trade.policy.FoodPricingSources`，不放 shop-base 的 `PricingSourceRef`：那是跨行业的通用引用，不该带餐饮语义），只改 `PricingManualPlanCompiler`、`PricingFundingSourcePolicy` 两处；
  先付建单、改单、履约三处不动（预点单不走先付建单）。
- 核心不解释来源内容，价格事实仍由行业的 `PricingSourceFactsPort` 给。**餐饮要在 `DiningPricingSourcePolicy`/`DiningPricingFactsService` 提供 `CHECK` 的事实
  （价格取批次冻结单价、扣已核准退菜）——这是 M8+ 餐饮侧的事，本会话不改插件**。
- 测试：核心单测用替身来源给 `CHECK` 能出试算；`CART` 行为不变。

### 步骤 2：行业试算带券、积分（**卡住，12-21 核对：比估的大，跨仓库**）

核对结论（改动前读的代码）：
- 券、积分、储值的「主」都不在本仓库：`RemoteEntitlementUsePort`、`RemoteEntitlementCapabilityPort`、`RemoteStoredValueCapabilityPort`
  在 shop-gateway 只是远程客户端，实现在支付服务（`pay-domain` 的 `EntitlementUsePortImpl`、`EntitlementCapabilityPortImpl`、`PointsRedeemPortImpl`）。
- 定价配置证据 `PricingConfigEvidenceServiceImpl:107-121` 对 FOOD 来源**要求**券主、储值主回 `SOURCE_UNSUPPORTED`，回别的就整个试算拒绝。
  要带券，得先让支付服务对 FOOD 来源报 `SUPPORTED`，再把这里改成按能力分支。
- 试算引擎吃的是「主」给的报价证据（`PricingFormula.Quote`：资产、权益种类、公式、基数、逐行分摊、出资方），人工调整那一份
  就有约 150 行的证据拼装与规则码（`B11`）。券要照这个口径接，不是删掉 `baseline()` 就行。
- 积分的报价、占用实现在支付服务；行业试算没有积分规则步骤。

拆成（都要先定）：2a 支付服务对 FOOD/CHECK 报券能力（支付服务仓库）；2b 配置证据按能力分支、配置模板加券规则；
2c 试算接券主报价拼证据；2d 积分同 2a–2c。**储值按 W-2 不进试算。**

- `baseline()` 删掉；按 `Selection` 组 `BenefitSelection(EXPLICIT, 券池, 固定积分意图)`，经已有的 `BenefitPlanSelector`/规则引擎算（CKO-05 的成果），
  不另写优惠算法。券按新券模型（`EntitlementUsePort.quote/preview`，`ORDER_COUPON`）取资格与金额；积分按 `PointsRedeemPort.quote`。
- 试算只算、不占：写 `ord_price_quote` 的优惠汇总与 `ord_price_quote_allocation` 分摊行（`status=PENDING`、`store_order_no` 空）。
- 确认摘要（`QuoteConfirmationDigest`）把选择与分摊纳入，改选择就要重新试算。
- 储值：见待定 W-2。

### 步骤 3：权益占用、核销、释放（挂在门店订单上）（**等步骤 2**）
- `IndustryStoreOrderPort.CreateCommand` 加可选 `quoteNo`（及确认摘要）。带了就**按试算建单**：行、优惠以冻结试算为准（行业给的行只用来核对），
  不带则保持 M8 现状（向下兼容）。
- 建单事务里把该试算的分摊行写上 `store_order_no`；提交后按分摊行逐个占用：新券 `EntitlementUsePort.prepare`（键 = 试算号+分摊行号），积分 `PointsRedeemPort.hold`，
  成功写 `authorization_no`。占用失败 → 门店订单取消、事件照发，行业重新试算（不留半占的单）。
- 付清（`StoreOrderSettlementServiceImpl.settle` 发 `STORE_ORDER_PAID` 处）→ 逐行 commit；取消（店员取消、步骤 5 的超时）→ release。
  都走发件箱消费者，按分摊行状态 CAS，重放无副作用；漏掉的由一个补做任务按 `PENDING 且订单已终态` 扫。
- 复用商城链的做法：新券的 stage/decide 流程（`EntitlementOrderUseServiceImpl`）能直接按门店订单号用就复用，不能就仿照写在门店订单旁，不碰商城链。
- 不加表、不加列（分摊表已有 `store_order_no`、`status`、`authorization_no`）。

### 步骤 4：人工调整放开（已实现，12-21）
- 来源认 `CHECK`（随步骤 1）。
- 有效期：从写死 120 秒改成应用配置 `shop.pricing.manual.ttl-seconds`（缺省 120，限 60–1800）——**配置契约，档位 1**。
  实现时发现光改秒数没用：调整单绑的「准备指纹」含配置证据的到期时间（证据最长 5 分钟就换），证据一刷新指纹就对不上，
  所以改成绑**内容指纹** `Prepared.contentHash()`（来源、配置版本与内容、税、商品定价策略、费用计划；不含到期时间），
  有效期也不再被提出时的证据到期截短。审批后出试算时照旧用当时的准备，试算本身的寿命仍 ≤ 120 秒。
- 抹零：S-1 未定，先不做，`ROUNDING` 仍拒绝。

### 步骤 5：超时关单发取消事件（已实现，12-21）
- `closeOne` 里对每张被取消的 WAIT_PAY 子单，同一事务发 `OrderEvents.StoreOrderCancelled(storeOrderNo, payGroupNo, caller, entityNo, storeNo, "TIMEOUT", reason)`。
  零售子单也发（现在没有零售消费者认 `TIMEOUT`，`DiningPaidEventConsumer` 只看 `caller=FOOD`）。
- 不修 `SignalPublisher.NONE`（改了会让状态机所有 emit 上总线，范围太大）；另列跟进。
- 测试：关单测试断言事件；对账关单（`closeUnpaid`）走同一段，自动覆盖。

### 步骤 6：分帐（已实现，12-21；DDL 用户 12-21 批准，见[审查单](./审查单-分帐方案挂门店订单号-2026-12-21.md)）
- 新服务 `StoreOrderSplitService`：建方案（按人数/按金额/按行）、取消方案、查询；份额合计必须等于门店订单应付。
- 收款端点（`/biz/store-orders/collections`、现金记录）加可选 `splitShareNo`：带了就按份收，金额 = 该份剩余；写 `ord_payment.split_share_no`，
  份额 `paid_minor`/状态随收款结果更新；整单仍按 `paidMinor ≥ pay_amount` 付清（现有逻辑不变）。
- 订单状态（D-1）：建议**不加订单状态**，分帐进行中仍是 WAIT_PAY；进度看份额表。这样不改状态机、不改交易库状态列。
- 表：`ord_split_plan` 只有 `check_no` 没有 `store_order_no`，要么加列（**交易库 DDL，先列审查单、独立审查、用户批准**），要么把门店订单号放快照里（不加列，但不能按单查索引）。建议加列。
- 新端点按 POST 固定路径：`/biz/store-orders/split-plans/create|get|cancel`。顾客端 `/mp/settlement/share/pay` 属餐饮 M8+。
- 已有部分付款的单取消仍被拒（现状），分帐取消只在没有份额收过钱时允许。

### 待定（要用户定）

| 编号 | 问题 | 建议 |
|---|---|---|
| W-1 | 权益挂在哪：(a) 试算 + 门店订单按试算建单（上面写的）；(b) 不经试算，`IndustryStoreOrderPort` 直接收券号/积分，门店订单自己算 | (a)：方案要求「试算来源加预点单」，表已备好，优惠算法只有一份 |
| W-2 | 储值算优惠还是算付款方式 | 算**付款方式**（一笔 `ord_payment`，来源 STORED_VALUE），和分帐的部分收款同一条路；试算不碰储值。商城链本来也没有储值 |
| W-3 | 分帐表加 `store_order_no` 列（交易库 DDL 审查）还是放快照 | 加列，走审查单 |
| D-1 | 分帐进行中订单状态 | 不加状态，仍 WAIT_PAY |
| S-1 | 抹零 | 维持不做 |

### 步骤 7：M11 先付堂食要订单域做的事（12-21 清单已收到，见餐饮分支 `TDD-餐饮先付堂食.md` §1.2；未开工）

| # | 要做的 | 现状（行号为对方 12-21 读的） |
|---|---|---|
| 7a | `IndustryOrderServiceImpl#placeForService` 放开「先付 + 堂食」，含员工代下、无买家的先付。**登录顾客部分已实现**；员工代下、无买家的先付没做：无买家要走「匿名方」（`placeOriginal:331` 匿名方只收后付），付款人为空的先付单要和 7c 一起定 | `:286-288` 只收 POSTPAY；顾客侧要求登录买家（`:1447-1487`）；SKU 履约要含堂食（`:1055`）；`validateStaff`（`:1413`）只收 POSTPAY |
| 7b | `IndustryOrderPort` 加「取消未付订单」，按下单键或订单号，包 `OrderService.closeUnpaid`。**已实现**：`cancelUnpaid(identity, orderNo, reason)`，身份按 `get` 核对；按下单键的用 `query` 先取订单号。远程内部接口（`IndustryOrderInternalApi`）没加，独立部署时是缺省的「不支持」 | 现有 `cancel`/`cancelForStore` 对已 BOUND 的拒绝（`:594`） |
| 7c | 员工能当面收行业端口建的单的款（**12-21 用户定：连支付单标已付**，方案见下） | 行业单 `admission_kind` 默认 `LEGACY_FUNDED`（`StoreOrderWriter:26`），门店收款两个端点只认 `STORE_SALE`（`StoreOrderGate.COLLECTABLE`） |
| 7d | 超时关单发取消事件 | **已由步骤 5 做完**（`cb9fbe062`，`event=TIMEOUT`） |

7b 走 `closeUnpaid`，取消同样发步骤 5 的事件（`event=TIMEOUT`，原因用调用方给的）。

**7c 方案（12-21 用户定：「连支付单标已付」，不另建门店销售单；已实现，12-21）**：

- 收款入口：餐饮先付单（`caller=FOOD`、`admission_kind=LEGACY_FUNDED`、`order_kind=NORMAL`，新条件 `StoreOrderGate.FOOD_PREPAY`）
  与原来的 `COLLECTABLE` 合成 `COUNTER`（当面收款）。出码 / 付款链接、指定终端收款、现金记录、入帐、收款对帐这几处改用 `COUNTER`；
  **退款各处不动**（仍是 `COLLECTABLE`）：线上已付的餐饮先付单不能因此走门店退款；当面收过款的餐饮先付单怎么退，另行处理（§6 偏差）。
- 付清：钱收够时，餐饮先付单不走零售的 P1（结帐即完成），改走与线上付款相同的结果——
  合并支付单经状态机新边 **P7 `COUNTER_COLLECTED`（WAIT_PAY → PAID，商家）** 置已付，记 `pay_trade_no = COUNTER:<门店订单号>` 作当面收款标记；
  门店订单经 `PAY_CONFIRMED` 进待履约（与线上付款同一条边，厨房照常做）；发 `OrderPaid`、`SubOrderPaid`、`StoreOrderPaid(caller=FOOD)`（餐饮据此受理）；
  提交后关掉在线支付单（`FOOD_CHECK`，支付侧关前查单，已付不关）。券要等步骤 3，没有可确认的。库存要确认：先付单下单时按合并支付单号锁了成品库存，收清时一并转为已分配（12-22 更正，原来写「不锁核心库存」与实际不符，锁定会到期退回）。
- 竞态：
  - 超时关单 ↔ 当面收齐：两边都先锁合并支付单再锁门店订单（`lockStoreSale` 对餐饮先付单先锁合并支付单），谁先谁赢；
    关单先赢 → 门店订单已取消，随后到的钱按现有规则记 LATE、自动原路退。
  - 收款进行中到点：`closeOne` 见到该单有进行中的收款尝试（出码 / 终端，`ord_terminal_payment` 未了结）就这一轮不关，下一轮再看。
  - 当面收齐后顾客又在线付成功：线上付款结果见合并支付单已付且带当面收款标记，记为晚到（`recordLateOnline`，LATE），自动原路退。
  - 线上先付后又当面收：收款入口要求门店订单待付款，直接拒；已出的码后付进来按现有规则记 DUPLICATE（人工退）。
  - 重复收款：同一支付单号只入帐一次（现有唯一键）；同单同时只有一笔在收（现有 `active_key`）。
- 7a 员工代下、无买家的先付（同一口径）：`placeForService` 员工也可先付堂食；`placeOriginal` 匿名方（无买家）允许先付堂食；
  这类单只能当面收（没有买家能在线付），超时照常关。
- 不改库表：状态机加一条边、合并支付单写已有列。

### 建议顺序### 建议顺序
5 → 1 → 4 → 2 → 3 → 6。前三步小、互不依赖、立刻能给 M11 和 M8+ 用；2、3 是主体；6 等 D-1、W-3 定了再开。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC5 | `CloseRaceReleaseTest#timeoutClosePublishesStoreOrderCancelled`（关单后每张门店订单有一条 `StoreOrderCancelled`，`event=TIMEOUT`、原因原文）；`#closeLosesToPayment` 加断言：关单输给付款时不发 | 先红（`Argument(s) are different`，现状不发）后绿 |

| AC1 | `PricingManualPlanCompilerTest#manualAdjustmentAdmitsCheckSourceButNotArbitrarySources`（CART、CHECK 能评估人工调整，`ORDER` 拒绝）；`FoodPricingSourcesTest#fundingSourceAdmitsCartAndCheckQuotesOnly` | 前者先红（`Manual concession requires complete current owner evidence`）后绿；后者改后跑绿 |

| AC4 | `PricingManualAuthorityTest#configuredLifetimeOutlivesConfigEvidenceRefresh`（配 600 秒：单子到期 = 提出时 + 600；证据刷新、内容不变仍能出试算；超上限拒绝）；`#changedSourcePreparationAndRevokedReviewerInvalidateAnApprovedQuote` 改成「来源内容变了」才作废 | 绿 |

| 7a | `IndustryOrderServiceTest#frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote` 加「100,PREPAY,false,0,DINE_IN」 | 先红（`PRICING_OWNER_UNSUPPORTED`）后绿 |
| 7b | `IndustryOrderServiceTest#cancelUnpaidClosesOnlyWaitingPrepaidOrdersThroughRetailClose`（先付待付 → 调零售关单；已关的不再关；后付拒绝） | 绿 |

| AC6 | `StoreOrderSplitFlowTest#byPersonPaysShareByShare`（1000 分三份 334/333/333；同样分法重送回同一方案、分法不同 CONFLICT；收 333 落第 2 份并记 `split_share_no`；收过钱不能取消；收齐才 COMPLETED） | H2 与 MySQL 都绿 |
| AC6 | `StoreOrderSplitFlowTest#byAmountCoversTheRemainingDue`（已收 400 后只分剩余 600、合计不对拒；取消后可重分；不等于任何一份的金额按序号往下填、跨份不记份额编号）；`#scopeAndStateAreChecked` | H2 与 MySQL 都绿 |
| AC6 | `StoreOrderCollectionServiceTest#splitShareCollectsOnlyThatShare`（带份额编号应收 = 该份剩余；没装分帐服务拒） | 绿 |
| AC6 | `TradeSchemaMysqlTest`（空库 V1–V6、存量库 V2–V6；一单两个已确认方案撞唯一键；两个单号都空撞检查约束） | 本机 MySQL 绿 |

| 7c | `FoodPrepayCounterCollectionTest#counterCollectionPaysThePayGroup`（分两笔收齐：合并支付单 PAID、交易号 `COUNTER:<门店订单号>`、门店订单 WAIT_FULFILL、发 `StoreOrderPaid(caller=FOOD)`；随后关单不动它） | 先红（挂不上）后绿，H2 与 MySQL |
| 7c | `#closeFirstMakesTheCollectionLate`（关单先赢：门店订单已取消，后到的钱记 LATE、不发 `StoreOrderPaid`）；`#openCollectionAttemptHoldsTheClose`（有在收的尝试，这一轮不关）；`#postpayBatchIsNotCounterCollectable` | 先红后绿，H2 与 MySQL |
| 7c | `OrderPaymentResultServiceTest#onlinePaymentAfterCounterCollectionIsRecordedAsLate`（带当面收款标记的已付单，线上付款记晚到；普通已付单仍回 DUPLICATE） | 绿 |
| 7c | `MachineTablesTest#payment`（P7 `COUNTER_COLLECTED`：WAIT_PAY → PAID，商家） | 先红后绿 |
| 7a | `IndustryOrderServiceTest` 参数表加「100,PREPAY,true,0,DINE_IN」（员工代下先付堂食；员工自取入口仍拒先付） | 绿 |

7c、7a 回归：`IndustryOrderServiceTest` 32、`OrderPaymentResultServiceTest` 21、`StoreOrderCollectionServiceTest` 12、`PaymentCollectionAttachTest` 2、
`StoreOrderCollectionReconcileJobTest` 5、`StoreTerminalPaymentReconcileJobTest` 2、终端收款 / 退款控制器 6 / 5、`BizOfflineRecordFlowTest` 31、
`OfflinePayFlowTest` 11、`CloseRaceReleaseTest` 2、`OrderCloseRuleFlowTest` 6、`M3TradeFlowTest` 17、`BasicOrderCancellationFlowTest` 2、
`StoreOrderProjectionTest` 11（1 跳过）、`StoreOrderPaymentK2Test` 2、`StoreOrderSplitFlowTest` 3 全过；`ArchitectureTest` 仍是旧的 3 红。
无买家（匿名方）的先付只放开了判断，单测没覆盖（要整套匿名方替身），留给餐饮侧场景测试。

步骤 6 回归：`StoreOrderPaymentK2Test` 2（H2、MySQL）、`StoreOrderCollectionServiceTest` 12、`BizEndpointPermTest` 13、`StoreScopedDailyRoutesFlowTest` 32、
`PocketRoutesAdmissionTest` 1 全过；`ArchitectureTest` 29 中 3 红，与步骤 5 时同样三条、都是旧的（paybridge 实现类位置、营销依赖促销、`OnlinePaymentService`）。
`SHOP_TEST_TRADE_DB=separate` 下这类用 `JdbcTemplate` 直接灌单的测试（含原有 K2）都对不上库，不作数。

7a、7b 回归：`IndustryOrderServiceTest` 31 全过。

步骤 4 回归：`PricingManualAuthorityTest` 10、`PricingManualPlanCompilerTest` 7、`PricingManualJsonBoundaryTest` 5 全过。

步骤 1 回归：`PricingManualPlanCompilerTest` 7、`PricingManualAuthorityTest` 9、`PricingManualJsonBoundaryTest` 5、`PricingCheckoutServiceTest` 10、`FoodPricingSourcesTest` 1 全过；
`PricingQuotePersistenceTest` 31 个要设 `PRICING_TEST_DISPOSABLE=true` 才跑，本机没设，全部跳过，没有跑到。

步骤 5 回归：`CloseRaceReleaseTest` 2、`OrderCloseRuleFlowTest` 6、`M3TradeFlowTest` 17、`BasicOrderCancellationFlowTest` 2，全过（H2）。

## §6 对账二 · 设计 → 实现

**步骤 7c、7a**：`StoreOrderGate`（新 `FOOD_PREPAY`、`COUNTER`）；出码 / 付款链接（`StoreOrderCollectionService`）、指定终端
（`StoreTerminalPaymentServiceImpl#requireOrder`）、入帐与现金（`StoreOrderSettlementServiceImpl#attachCollection`、`lockStoreSale`）、收款对帐任务、
分帐改认 `COUNTER`；退款各处、门店订单详情（`StoreOrderServiceImpl#get`）不动。`PaymentEvent`/`PaymentMachine` 加 P7；
`StoreOrderSettlementServiceImpl#settle` 餐饮先付分支（`payGroupCollected`、`PAY_CONFIRMED`、提交后关在线支付单）；
`OrderServiceImpl#closeOne` 加 `counterCollecting`（在收或已收部分款不关）；`OrderPaymentResultServiceImpl` 已付且带标记的线上付款走晚到；
`IndustryOrderServiceImpl`（`validateStaff` 堂食可先付、`placeForService` 员工先付堂食、匿名方先付堂食）。
偏差：① 当面收过款的餐饮先付单**怎么退没做**：退款各处仍只认 `COLLECTABLE`，要退得走人工或后续补门店退款口径。
② 已收部分款的餐饮先付单到点不关，一直待付，要店员收齐或人工处理（不能自动关，关了钱就晾着）。
③ 线上付款结果推送丢了、只靠对帐补单（`markPaid`）时，已付单直接幂等返回，不会记晚到——第二笔线上钱要人工发现。
④ 当面收齐后线上先已出过码又付了门店码：按现有规则记 DUPLICATE（人工退），不自动退。
⑤ 门店订单详情端点没放开，店员端看餐饮先付单仍走餐饮自己的界面。

**步骤 6**：交易库 `V6__split_plan_store_order.sql` 与三份同表 DDL（设计、MySQL 测试、美业测试）；`OrdSplitPlan` 重生；H2 `schema-test-extra.sql` 加两表并重生
`schema-mysql-test.sql`；`StoreMapperScanConfig` 默认装两个分帐 Mapper（同终端收款的做法）。新增 `StoreOrderSplitService(Impl)`、`BizStoreOrderSplitController`
（`/biz/store-orders/split-plans/create|get|cancel`，权限码沿用 `mch:pay:collect`，不加权限码）；`StoreOrderCollectionService` 与
`/biz/store-orders/collections` 加可选 `splitShareNo`；`StoreOrderSettlementServiceImpl.attachCollection` 入帐后记份额；`OfflinePaymentMapper.linkShare`。
偏差：① 只做按人、按金额，没做按行（BY_LINE 要行级金额与退款口径，餐饮结帐界面定了再加）。② 份额按**金额**认领，不按「扫的是哪一份的码」：
先找剩余恰好等于这笔的份额（序号小的优先），没有就按序号往下填；只落在一份上才回写 `split_share_no`。出码时收款单号由请求键算、
near-pay 回调只带支付单号，要按码认份得再加一列，没加。按人均分时各份等额，认到哪一份不影响结果。
③ 只有出码 / 付款链接（`attachCollection`）这条入帐路记份额；现金、指定终端收款入帐不记份额，整单照样付够才付清——POS 接分帐时再补。
④ 方案建在「剩余应付」上（`effective_amount_minor`），已收的钱不再分。Pocket：只加端点与可选字段，`~/work/ai/pocket` 不受影响。

**步骤 7a、7b**：`IndustryOrderServiceImpl`（`placeForService` 放开顾客先付堂食；新增 `cancelUnpaid`，延迟取 `OrderService`）、
`IndustryOrderService`、`IndustryOrderPort`（缺省方法）、`IndustryOrderPortImpl`；测试 `IndustryOrderServiceTest`（参数表加一行、新增一条）。

**步骤 1**：新增 `FoodPricingSources`；`PricingManualPlanCompiler`、`PricingFundingSourcePolicy` 各改一处；测试 `PricingManualPlanCompilerTest`（加一条）、新增 `FoodPricingSourcesTest`。
偏差：白名单放 shop-core 而不是 §2 写的 `PricingSourceRef` 旁（理由见步骤 1）。`PricingConfigEvidenceServiceImpl:107` 用 `CART` 作资金能力查询的作用域，没改：那是步骤 2 接权益时一起定。

**步骤 4**：`PricingPreparation.Prepared.contentHash()`（新增）；`PricingManualAdjustmentServiceImpl` 存、比内容指纹，有效期取配置；测试两个类。
偏差：§2 写「门店配置 `manualOperations.ttlSeconds`」，实际做成应用配置——加进门店定价配置要改配置模板、编译器与配置指纹，范围大；有门店差异需求时再挪。
`ord_manual_price_adjustment.preparation_hash` 列的含义从「准备指纹」变成「内容指纹」，不改表；上线时还在途（≤ 120 秒）的旧单会对不上，要重新提出。

**步骤 5**：`OrderServiceImpl.closeOne` 在逐个取消 WAIT_PAY 子单处发事件（与状态机取消同一事务进发件箱）；测试 `CloseRaceReleaseTest`。与 §2 一致。
发事件是在状态机取消之后、无论该子单 `caller` 是什么都发；零售子单现在没有消费者认 `TIMEOUT`，消费者 `DiningPaidEventConsumer` 只处理 `caller=FOOD`。

## §7 确认与完成

- 2026-12-21：草稿交用户确认 §2 待定 W-1、W-2、W-3、D-1 与顺序。
- 2026-12-21：用户定 7c「连支付单标已付」，7a 员工代下、无买家的先付同一口径；已实现。
- 2026-12-21：用户「批准 DDL」（步骤 6 审查单），已按单落 V6 并实现分帐。
- 2026-12-21：用户「全部照建议」：W-1 试算＋按试算建单；W-2 储值当付款方式；D-1 不加状态；W-3 加 `store_order_no` 列，但交易库 DDL 仍先列审查单、独立审查、用户批准，批准前不改。按 5→1→4→2→3→6 开工。

- 2026-12-21：用户定全程自动；M9 做完 7c、7a 收尾，步骤 2、3 本期不做（§8）。

## §8 收尾（2026-12-21）

### 剩余项与前提

| 项 | 状态 | 前提 / 下一步 |
|---|---|---|
| 步骤 2：行业试算带券、积分 | 本期不做 | 券、积分、储值的主人都在支付服务仓库（`pay-domain`，经 shop-gateway 的 `Remote*Port`）。要先在那边给 FOOD 来源出报价证据（`PricingFormula.Quote`、B 码、出资方），并改掉 `PricingConfigEvidenceServiceImpl` 对 FOOD 要求 `SOURCE_UNSUPPORTED` 的判断；子步骤见步骤 2 的 2a–2d |
| 步骤 3：权益占用、核销、释放（挂门店订单） | 本期不做 | 等步骤 2；先付单当前折扣必须为 0（`guards` 里 `PREPAY && discount != 0` 拒），所以 7c 收齐时没有券要确认 |
| 当面收过款的餐饮先付单退款 | 未做 | 退款各处仍只认 `COLLECTABLE`；要放开须另定门店退款口径（§6 步骤 7c 偏差 ①） |
| 分帐按行分、现金与终端记份额 | 未做 | 餐饮结帐界面（M11）定了再加（§6 步骤 6 偏差） |
| 无买家先付的场景测试 | 未做 | 餐饮侧补（§5） |
| `IndustryOrderInternalApi` 加取消未付 | 未做 | 独立部署行业服务时需要（7b） |

### 提交（分支 `claude/focused-solomon-a16c38`，未推送）

`bbaeaedd4` TDD 草稿 · `cb9fbe062` 步骤 5 · `f1702706e` M11 要求入 TDD · `3e7ea47fd` 步骤 1 · `f0fc83359` TDD 备注 ·
`76e84466a` 步骤 4 · `4722ba994` 7a（顾客）、7b · `c195bcb8f`、`8a32e5700` 分帐 DDL 审查单 · `ef4c701ed` 交易库 V6 ·
`bb8edb5af` 步骤 6 分帐 · `b38a50957` 7c、7a（员工 / 无买家） · 本收尾提交。

### 验收环境 .61 要执行的库脚本

只有一份，库 `n_trade_full`（.61 MySQL 9.7.4）：

| 顺序 | 文件 | 说明 | 可否重跑 | 前置 |
|---|---|---|---|---|
| 1 | `backend/shop-core/src/main/resources/db/n_trade/V6__split_plan_store_order.sql` | `ord_split_plan` 加 `store_order_no`、生成列 `active_store_order_no`、唯一键 `uk_split_plan_active`、索引、检查约束，`check_no` 放开可空；`ord_split_share` 加 `ix_split_share_plan`（[审查单](./审查单-分帐方案挂门店订单号-2026-12-21.md)，用户已批准） | **否**（再跑 `ADD COLUMN` 报列已存在） | V2–V5 已执行（12-17）；执行前只读确认 `SELECT COUNT(*) FROM ord_split_plan` 为 0、`SHOW COLUMNS FROM ord_split_plan LIKE 'store_order_no'` 为空；先于含 `bb8edb5af` 的包 |

- .61 没有 `ord_flyway_history`（V2–V5 是手工执行的）：V6 同样手工执行一次；日后打开 `shop.trade.flyway.enabled` 前把基线记到 6。
- 回退：`ALTER TABLE ord_split_plan DROP CHECK ck_split_plan_owner, DROP INDEX uk_split_plan_active, DROP INDEX ix_split_plan_store_order,
  DROP COLUMN active_store_order_no, DROP COLUMN store_order_no; ALTER TABLE ord_split_share DROP INDEX ix_split_share_plan;`
  （`check_no` 改回 NOT NULL 只在表里没有零售分帐方案时可行）。
- 步骤 7c、7a、1、4、5 不改库表。步骤 4 的 `shop.pricing.manual.ttl-seconds` 有默认 120，不配也行。
