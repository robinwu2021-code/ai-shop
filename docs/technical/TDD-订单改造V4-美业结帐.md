# TDD · 订单改造 V4：美业结帐走门店订单（2026-12-15）

> **结账部分已被取代**（2026-12-22 标注）：现状看 [TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)、[节点清单与流程](美业-节点清单与流程.md)。正文保留作历史。

> 状态：**已实现，已合入 main**（分支 `claude/order-v4`，基于 C7）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` V4；`订单调用链与查询方案-2026-12-15.md` §2.3、§3.6、§9 第 4 条、§0.3；`订单状态机-2026-12-15.md`。V5（Pocket 改走新收款）不在本批。

## 0. 档位

档位：1 · 契约变动：`ManualMethod` 多一个值 `STORE_ORDER`（只读出）；两条检查约束放宽（发布脚本 49）；网关门店准入表登记 `/biz/service-orders/**`。没有新端点、新表、新字段，JSON 字段名不变。

## 1. 做了什么

### 1.1 柜台结帐建的是门店订单

`OrderServiceImpl.doCreate`，只改柜台（`counter`）分支：

- **合并支付单状态**：`WAIT_PAY`，不再是 `WAIT_OFFLINE_PAY`。门店订单随之投影出 `pay_stage=NONE`，`caller=BEAUTY` 不变。
- **付款期限**：`pay_deadline_at=NULL`（与零售一致）。不这么做的话，`OrderAutoCloseJob` 会把做完服务、等收钱的单关掉。
- **一比一的合并支付单照旧建**。美业的绑定、来源观察、帐单都用它作 `orderNo`；去掉它要改美业契约，不在本批。
- **单号已对**：`bty_trade_binding.source_no` 与 `bty_source_observation.source_no` 记的本来就是门店订单号（`facts.subOrderNo()`）。`order_no` 记的是合并支付单号。本批不改。
- **V4 之前建的单**（`WAIT_OFFLINE_PAY`，`pay_stage=OFFLINE`）照旧走人工确认收款，不进通用收款。

### 1.2 币别按门店

- 新增 `OrderServiceImpl.checkoutCurrency(entityNo)`：`merchantPort.marketOf` → `MarketPort.find(...).currency()`。解析不出来时仍按 CNY。
- 只对**柜台 / 店员代录**（`scope.manual()`）生效。报价的经济快照、合并支付单、门店订单都用这个币别。商城单仍是 CNY。
- 原来各处写死 CNY 的校验，改为「三位大写币别码，且与订单 / 同意书一致」（新增 `CheckoutCurrencies.valid`）：
  - `CheckoutQuoteGuard`（两处）、`CounterEconomicCodec`；
  - `ManualExecutionSourceReader`（经济快照与订单、同意书）；
  - `paymentInstructionForCheckout`；
  - shop-base 的 `CounterCheckoutQuote`、`ConfirmManualReceipt`、`ManualAdmissionView`；
  - `ManualServiceAdmissionServiceImpl` 的读出（改取订单币别）。
- **顾客自助（LEGACY_FUNDED）仍是 CNY**。理由：自助的线上收款本批没接（见 §2），同时 `ck_checkout_confirm_money` 也只认 CNY。

### 1.3 钱经门店订单的通用收款

- 新 SQL 片段 `StoreSaleNumbers.COLLECTABLE`，认两类单：
  - 门店零售单；
  - `caller='BEAUTY' AND admission_kind='MANUAL_OFFLINE' AND pay_stage='NONE'`。
- 以下各处原来只认 `STORE_SALE`，现在改用这个片段：
  - 现金（`StoreOrderSettlementServiceImpl.lockStoreSale`）；
  - 出码 / 付款链接入帐（`attachCollection`）；
  - 终端刷卡（`StoreTerminalPaymentServiceImpl.requireOrder`）；
  - 网关建收款单（`StoreOrderCollectionService`）；
  - 收款补漏任务（`StoreOrderCollectionReconcileJob`）。
- **退款（C8）已放开（2026-12-17，见 §4）**；取消、作废收款单（C6）没有放开，仍只认零售单（见 §2）。

### 1.4 收齐时记美业收款

`StoreOrderSettlementServiceImpl.settle` 遇到美业柜台单时，不走零售的那套（P1、结帐即完成、`stock.confirm`、`ORDER_PAID` / `SUB_ORDER_PAID`），改为在同一事务里调新方法 `ManualServiceAdmissionService.admitStoreOrderPaid(sub)`，做以下几件事：

- 锁合并支付单、门店订单、结帐操作，核对是同一张单。没有财务冲突，也还没有收款声明。
- 写一行 `ord_manual_service_admission`：
  - `method=STORE_ORDER`，`provenance=MANUAL_DECLARATION`；
  - 金额 = 应付，币别 = 订单币别；
  - 操作人 = 柜台结帐的那位店员（`ck_manual_scope` 要求商户侧操作人）；
  - 键 = `STORE_ORDER_RECEIPT_KEY_V1` + 门店订单号；
  - `phase=STOCK_PENDING`；
  - 库存清单与人工确认同一算法（`original(facts)`）。
- 合并支付单 `WAIT_PAY → PAID`：新语句 `admitStoreOrderParent`，`receipt_provenance=MANUAL_DECLARATION`、`pay_channel` 留空（`ck_order_manual_provenance` 要求）。
- 门店订单 `WAIT_PAY → FULFILLING`（沿用 `confirmChild`）。
- 写状态日志，事件 `STORE_ORDER_PAID`，操作人类型 `SYSTEM`。
- 只发 `STORE_ORDER_PAID`（带 `caller=BEAUTY`）。收款流水、`paid_at`、小票事实照旧记。

### 1.5 工单结清

- 新消费者 `BeautyStoreOrderPaidConsumer`（shop-core，提交后通知型，与餐饮 `DiningPaidEventConsumer` 同一模式）。
  - 收到 `STORE_ORDER_PAID` 且 `caller=BEAUTY` 时，调 `progressStoreOrder(storeOrderNo)`，推进那笔收款的库存确认 → `ADMITTED`。
  - 没推进成的，由原来的 `ManualServiceAdmissionRecoveryJob` 兜底。
- 之后美业帐单（`WorkOrderBillServiceImpl.manualSource`）读到 `ADMITTED`、来源为 `MANUAL_DECLARATION`、金额等于应付，就显示「已收、完整」，`receipt.method` 为 `STORE_ORDER`。**这就是本批的「工单结清」**：工单表本身没有结清状态，见 §3 Q2。

### 1.6 人工确认收款保留

`confirm` 原来只收 `WAIT_OFFLINE_PAY`，现在多收一种：`WAIT_PAY` 的美业单，且门店订单上还没有任何收款。「任何收款」包括 `ord_payment`、`ord_store_collection`、`ord_terminal_payment`，进行中的也算（新查询 `storeOrderMoney`）。

保留它，是因为转帐这类钱通用收款收不了。`ConfirmManualReceipt` 拒收 `STORE_ORDER`。

### 1.7 网关路由

- `ShopStoreMemberRoutes` 登记 `BizManualServiceAdmissionController` 的 9 个端点，逐条写正则，不用 `/.+`。原来新模型门店访问这些端点会回 70006。
- 权限决定在 `BizEndpointPermTest` 里本来就有，没有新增 `/biz` 端点。
- `/mp/checkout/**` 不用改网关：C 端链路不按路由拦，`MpEndpointAuthTest` 已列这些端点。

### 1.8 顺手修的两个已有缺陷（柜台结帐跑不通）

- `OrderServiceImpl.merchantAmounts`：线下付款单不带逐件小计。柜台结帐的付款方式是 OFFLINE，传给柜台活动合约时没有行，所以柜台报价一律抛 `counter goods required`。现在柜台照带逐件小计。
- `OrderServiceImpl.originalDocument`：按 `yyyyMMdd` 截日期，但 D1 之后的号是 `yyMMdd`，所以柜台下单抛 `DateTimeParseException`。现在改用 `DocumentNumberFormatter.dateOf`，两种格式都认。

### 1.9 发布脚本

`deploy/ume/v2-166-release/50-trade-beauty-store-order-receipt.sql`（交易库，需 41 已执行，可重复执行）：

- `ck_manual_money` 多认 `method='STORE_ORDER'`，币别任意三位码；
- `ck_checkout_confirm_money` 多认「柜台代录（`MANUAL_OFFLINE` + `MERCHANT_RECORDED_IN_PERSON`），币别任意三位码，金额 > 0」。

测试建表脚本 `schema-mysql-test.sql` 与 `schema-test.sql` 已同步。旧主库 Flyway 已停用（`application.yml`），所以没有加 V 号迁移。

**未在 .61、166 或任何共享库执行**。只在本机临时 MySQL（3308）上自建的 `v4_script49` 库里验证过：跑两次，第二次打印 skipped；之后 TWD 101 的 `STORE_ORDER` 行和柜台确认可以插入，LEGACY_FUNDED 的 TWD 仍被拒。验证完已删库。

## 2. 没做

- **顾客自助经 C7（`OnlinePaymentService`）付款**：没接，独立部署时仍被 `StandalonePaymentOperationPort` 挡。原因：
  - 自助付款走 `CheckoutPaymentServiceImpl` → `PaymentOperationPort`（请求行 `ord_checkout_payment_request`、`prepare` / `initiate` / `query`）。
  - 美业帐单的「已收」靠 `CheckoutServiceImpl.sourceFunding` 回查这条请求的回执。
  - 只把建单换成 `OnlinePaymentService.open` + 普通付款发起，钱能收到、合并支付单也能被商城路径 `markPaid`，但：
    - 请求行没有回执可查，帐单会一直是 UNKNOWN；
    - 或者没有请求行时，走 `settlement.successPayment`，而这在独立部署也不可用。
  - 结果是钱收了、工单结不了，比现在挡住更糟。
  - 要接通，得：
    1. 新增一个不经 `PaymentOperationPort` 的自助付款路径（`OnlinePaymentService.open`，`PAY_GROUP`）；
    2. 支付结果回来时记本地收款（与 C7 的 `markPaid` 同一入口）；
    3. `sourceFunding` 认这条本地收款。
  - 需要产品确认：自助是否改成「先结帐建门店订单、再扫码付」，与柜台合一（见 §3 Q1）。
- **自助币别**：仍是 CNY，原因见 §1.2。
- **取消、作废收款单**：没有放开给美业柜台单（见 §3 Q3）。退款已做，见 §4。
- **美业插件侧的结清监听**：没做。工单没有「已结清」列；送审（submission）的 `SOURCE_PENDING → BOUND` 只能在商户授权下显式恢复，没有后台任务能代办。本批的结清靠帐单实时读来源（§1.5）。
- **零售那套没有给美业单**：没有发 `ORDER_PAID` / `SUB_ORDER_PAID`，所以开票、积分、零售订阅方都不认美业柜台单；也没有调 `stock.confirm`，库存走美业收款的原单处置。
- **柜台活动的券 / 储值在 TWD 下**：`PricingFundingCapabilities` 的 SUPPORTED 仍要求 CNY，本批没动。
- **Pocket**：还在调 `/biz/checkout/{op}/offline-receipts`，而这个端点对 MANUAL_OFFLINE 回 409。Pocket 改走门店订单的现金、刷卡、出码在 V5 做。

## 3. 待确认

- **Q1**：顾客自助是否改成「结帐建门店订单 → 门店订单出码 / 付款链接」？这样自助与柜台共用 §1.3 的通用收款，不必再给 `PaymentOperationPort` 做独立部署实现。
- **Q2**：状态机文档写的是美业付清后 P1 → COMPLETED。本批付清后门店订单是 **FULFILLING**：美业来源契约（`source()`、`advanceAdmission`、执行围栏）要求子单是 FULFILLING，服务做完再由美业结单。要按文档改成 COMPLETED，就得先改美业来源契约。
- **Q3**：美业柜台单的取消（C6）怎么回退工单？（退款已定，见 §4）
- **Q4**：`receipt.method` 新值 `STORE_ORDER` 在 Pocket 帐单上显示什么文案？（本批没改 Pocket；不认识的值按原样显示。）
- **Q5**：通用收款已收一部分时，店员确认收款会被拒（§1.6）。反过来，人工确认在先、终端结果晚到，会怎样？终端收款只在 `WAIT_PAY` 发起，所以只有「先发起终端、再人工确认」这种并发会出现；此时 `settle` 见状态已变就不动订单，那笔钱成为多收，要走退回异常收款。是否需要更强的互斥，待定。

## 4. 测试

### 新增

- `BeautyCounterStoreOrderIT`（shop-app，原生 MySQL 9：`SHOP_TEST_DB=mysql`，本机 3308，库自建自删）**1 个，通过**。全链路：
  - 柜台报价、接受、下单 → 合并支付单 `WAIT_PAY`、无付款期限；门店订单 `WAIT_PAY`、`pay_stage=NONE`、`caller=BEAUTY`；币别 TWD，按门店市场。
  - 终端收款列表认这张单。
  - 出码收一部分 → 人工确认被拒；现金收余下整元 → 合并支付单 `PAID`（`MANUAL_DECLARATION`、无 `pay_channel`），门店订单 `FULFILLING`。
  - 收款声明 `STORE_ORDER` / TWD / 金额 = 应付；没有 `ORDER_PAID` / `SUB_ORDER_PAID`。
  - 提交后事件推进到 `ADMITTED`；`manual.source` 读到收款方式 `STORE_ORDER`、状态 `ADMITTED`。
- `BeautyStoreOrderPaidConsumerTest`（shop-core）**2 个，通过**。

### 回归（本批跑过）

| 测试 | 结果 |
|---|---|
| `StoreOrderMysqlTest`（MySQL） | 70 / 70 |
| `StoreScopedDailyRoutesFlowTest` | 31 / 31 |
| `PocketRoutesAdmissionTest` | 1 / 1 |
| `CounterEconomicCompatibilityTest` | 8 / 8 |
| `ManualExecutionSourceReaderTest` | 5 / 5 |
| `OnlinePaymentServiceTest` | 3 / 3 |
| `ManualServiceAdmissionProtocolTest` | 2 / 2 |
| `ConsumerOrderFlowTest` | 8 / 8 |
| `CheckoutPermissionFlowTest` | 7 个全部跳过（要原生库） |

### 失败，均非本批改动

- `BizEndpointPermTest` 2 个：打印端点，已知。
- `MpEndpointAuthTest.anonymousEndpointsStayOpen`：`/mp/topics` 回 10500，H2 下同样失败；本批没碰专题。
- `RetailStatusLiteralGuardTest`：列出的是 `TradeStates`、`StoreOrderProjectionSql`，都不是本批文件。

### 跑不了

- `ManualCounterPurchaseIT`、`ManualServiceAdmissionIT`：要求类来自 `/beauty-data/ai-shop-codex/` 打包目录（`actualOrigin` 断言），本机跑不了。
  - 这两组里，柜台单下单后直接人工确认的用例，按 §1.6 仍应通过。**没有验证。**
- 美业插件（`beauty-channel` / `beauty-core`）测试没跑：要先把 shop 模块 install 进本地仓库。
  - shop-base 的改动只是放宽币别、多一个枚举值；插件里没有对 `ManualMethod` 的 switch。

## 4. 退款（2026-12-17，订单领域 E4、C3、A3）

- **准入**：收款、入帐、退款、终端退款、对帐、看单都用 `StoreOrderGate.COLLECTABLE`（原 `StoreSaleNumbers`）。取消、补开票资料仍只认 `STORE_SALE`。
- **只退一部分**：门店订单仍是 `FULFILLING`，服务照做。来源摘要含子单版本，所以这时**不加版本**，否则美业会把已准备好的服务当成来源变了而暂停。`ManualSourceFacts.refundedMinor` 带出已退金额。
- **退完**：门店订单 → `REFUNDED`。`STORE_ORDER_REFUNDED`（`full=true`）提交后由 `BeautyStoreOrderPaidConsumer` 调 `reverseRefundedStoreOrder`：
  1. 还在 `STOCK_PENDING` 的先确认库存；
  2. 按原单归还库存（`SRF`＋单号，幂等；归还不了只告警）；
  3. 同一事务里停掉没做完的服务、收款声明 → `CANCELLED`（原因 `STORE_ORDER_REFUNDED`）、写动作记录。
  读来源时和 `ManualServiceAdmissionRecoveryJob` 兜底。
- **帐单**：退完的来源算完整，`SourceBillVO.refundedMinor`、`CurrencyBillVO.manualRefundedMinor` 给出已退；实收净额 = `manualDeclaredMinor − manualRefundedMinor`。
- **事件**：付清时没发 `SUB_ORDER_PAID`，退款也不发 `SUB_ORDER_REFUNDED`。
- **已知缺口**：服务已准备（有执行占用）但没开始时退完，库存归还会被占用检查挡下，只记日志。
- **测试**：`BeautyCounterStoreOrderIT.counterOrderRefundsAndTheReceiptIsReversed`（真实 MySQL）。
