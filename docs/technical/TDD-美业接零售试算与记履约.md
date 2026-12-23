# TDD-美业接零售试算与记履约

状态：美业侧已实现（单测 254 条全过；IT 295 条，只有既有失败 `BeautyStandaloneEndToEndIT`），E1 已合入，未与真实零售联调
档位：2（加请求字段、行业库加列、跨零售交易）
关联：[TDD-美业与零售隔离](TDD-美业与零售隔离.md) §2.1（约定，任务 E2）· [TDD-零售行业端口放开](TDD-零售行业端口放开.md) · [TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)（没启用试算的门店仍以它为准）· [美业-任务清单](美业-任务清单.md) 1.10、1.15
创建：2026-12-22 · 基线 `61423b43a`

## 0. 要解决什么

门店启用美业定价配置后，送审先由零售试算、按试算单建行业订单；技师完工后向零售记履约。没启用的门店不变：按门店现价建门店订单，付清即交付。

| AC | 内容 |
|---|---|
| P1 | 启用的门店送审：试算一次、建一张单，金额以试算为准，任务绑到门店订单号 |
| P2 | 没启用的门店：行为、请求、库里写的内容都与现在相同 |
| P3 | 试算失败：送审被拒并给出原因，任务可再送审；不会改按门店现价建单 |
| P4 | 试算后工单改动（任务作废、改绑、数量变化）：不按旧内容建单 |
| P5 | 建单结果不明：用同一身份、同一试算单、同一键重放，不重复建单 |
| P6 | 取消、超时关单、全额退款、重新送审、到店绑定：两种单走同一段代码 |
| P7 | 每完成一项任务记一次履约（累计数）；失败不影响完工，由恢复任务补 |
| P8 | 部分退款后，剩下的都做完，零售订单能完成 |
| P9 | 改价、免单后的试算单可以直接拿来送审 |

不做：顾客自助试算（来源的 `customer()` 回 `PRICING_OWNER_UNSUPPORTED`）、未付改单、券与储值选择。

## 1. 走哪条路只判断一次

- 送审受理前调 `PricingCheckoutPort.configured(scope, "BEAUTY")`，结果随送审行冻结（`frozen_command.pricing` 有值 = 走试算）。之后的重放、恢复只看冻结值。中途改了门店配置，也不会让同一次送审建出两张单。
- 调用本身失败就报错、不受理，不猜。
- **H5 预约线上付不变**：预约时还没有工单，顾客自助试算也没做，仍按门店现价建单。到店后任务绑到这张单；到店加的项目走柜台送审，才会试算。启用试算的门店因此可能「线上付按现价、柜台按试算价」，是否允许要用户定（§7）。

## 2. 契约

### 2.1 请求

`POST /biz/x/beauty/work-order/service-submissions` 的 `source` 加一个可空字段，其余不变：

| 字段 | 说明 |
|---|---|
| `source.quote.quoteNo` | 改价或免单后零售给的试算单号 |
| `source.quote.confirmationDigest` | 同上，64 位小写十六进制 |

- 不带：美业自己试算。带了：用这张试算单，不再试算。
- 带了时必须：门店已启用；`additions` 为空；`tasks` 是工单里**全部**未结的服务项；工单从试算到送审没有变过。不满足回 10409，或送审被拒。
- 建单员工必须是试算单的提出人（零售按人核对）。

不加端点。改价由端上直接调零售现有的四个接口，来源填 `{"sourceSystem":"BEAUTY","sourceType":"WORK_ORDER","sourceNo":工单号,"sourceVersion":工单 revision}`：
`POST /biz/pricing-manual-adjustments` → `…:approve` → `…:quote`，得到 `quoteNo` 与 `confirmationDigest`。

### 2.2 响应

字段不变。`storeOrder.storeOrderNo` 对两种单都是门店订单号，Pocket 不用区分。被拒时 `status=REJECTED`，`blockingReasons` 多三个取值：

| 值 | 意思 | 前台怎么办 |
|---|---|---|
| `PRICING_QUOTE_FAILED` | 零售算不出价：配置、商品、税或来源不满足 | 检查定价配置与服务项目后再送审 |
| `PRICING_QUOTE_UNAVAILABLE` | 零售暂时没有应答 | 稍后再送审 |
| `PRICING_QUOTE_EXPIRED` | 试算单送到零售建单时已过期 | 重新送审；改过价的先重新 `:quote` |

建单阶段的拒绝照旧给零售错误码（内容或价格变了是 `CONFLICT`）。

### 2.3 来源 `BEAUTY` / `WORK_ORDER`

- 声明：行业码 `BEAUTY_SERVICE`；可试算、可建单、可记履约；履约方式只有 `STORE_VERIFY`；先付单可带人工让价；不开放未付改单。
- `sourceNo` = 工单号，`sourceVersion` = 工单 `version`。一项任务一行：行号 = 任务号，`componentRef` = 任务号的 SHA-256，发票行 = 任务号，单价 = 门店价。一行一任务，退哪项、做完哪项才对得上。
- 读到什么：
  1. 有占用中的送审行冻结了这个版本 → 返回它冻结的行与价；同时核对任务仍未开工、未改绑、数量与 SKU 没变，否则 `CONFLICT`。
  2. 没有、且它就是工单当前版本 → 返回全部未结服务项，按当前门店价（给改价用）。
  3. 其余 → `CONFLICT`。
- 版本唯一：不带试算单的送审在受理事务里先把工单推一个版本，再冻结新版本；带试算单的用当前版本。试算单被拒后再推一个版本，让出旧版本（零售规定一个来源版本只能建一张单）。
- 散客：`partyNo` = 临客号，`kind=GUEST`。会员：柜台会员号经 `CustomerIdentityPort` 换成 `userNo`。

## 3. 库表（V3）

`bty_service_submission` 加七列一索引，全部可空；V1、V2 不动。没启用试算的行这七列都为空。

| 列 | 类型 | 为什么不能不加 |
|---|---|---|
| `quote_no` | varchar(32) | 重放建单必须带原试算单，否则零售判为另一个请求 |
| `quote_digest` | char(64) | 同上 |
| `quote_expires_at` | datetime(3) | 结果不明后收到拒绝，要靠它判断在途的那次还会不会成功 |
| `pay_group_no` | varchar(32) | 记履约要支付组号；行业端口也按它查单 |
| `fulfilled_qty` | decimal(20,6) | 已向零售记到的累计份数；小于已完工份数就要补 |
| `fulfilled_version` | bigint | 最近一次报成后的零售子单版本；和零售现在的不同（部分退款等）就要重报。零售的退款事件不重投，只靠事件会漏 |
| `fulfilled_at` | datetime(3) | 零售订单已完成或已终结，不再补 |

索引 `idx_bty_service_submission_fulfillment (tenant_no, trade_state, fulfilled_at, trade_observed_at)`：恢复任务找「已付、没记完」的行。

**上线前要在 .61 先执行 V3**：启动核列（`BeautyIndustrySchemaCheck`）会检查实体的全部列，缺列起不来。

## 4. 流程

### 4.1 送审（走试算）

1. 事务外：判断走哪条路；换买家；读每个 SKU 的门店价；带了试算单就先 `revalidateStaff`。
2. 行业库事务 1：锁工单与任务 → 推工单版本 → 写送审行 `PLACING`，冻结来源版本、买家、币种、价格。
3. 认领：按送审行版本比较并交换。新行直接认领；别人 30 秒内认领过的，这次只返回现状。防止同键重放与恢复任务同时建单。
4. 没有试算单就 `quoteStaff`，存下 `quote_no`、`quote_digest`、`quote_expires_at`。存之前不会有订单，所以试算失败直接 `REJECTED`，不进 `UNKNOWN`。零售的有效期按五分钟整点截断，最长 120 秒、最短 1 秒：试算冲突重试一次；第一次建单就因过期被拒，也自动重算一次（自带的改价试算单不重算，回 `PRICING_QUOTE_EXPIRED`）。
5. `IndustryOrderPort.placeForService(…, STORE_VERIFY, true)`，键 = 送审号，操作人 = **冻结的下单员工**（恢复任务也用他，否则零售判为另一个人）。
6. 存 `pay_group_no`，再走现有的绑定事务。

建单被拒怎么算：

| 情形 | 结果 |
|---|---|
| 第一次认领就被拒 | `REJECTED` |
| 之前有过结果不明，试算单没过期（另加 1 分钟） | 仍是 `UNKNOWN`，等恢复 |
| 之前有过结果不明，试算单已过期 1 分钟以上 | `REJECTED`：过期后零售不会再建成 |
| 超时、连接失败、`TRANSIENT` 码 | `UNKNOWN` |

### 4.2 取消、付款、退款

两种单都按门店订单号调 `IndustryStoreOrderPort.get` / `cancel`，都消费同三个事件。**依赖 E1**：这两个方法要认已登记来源的先付服务单（已发给 E1，见 §7）。

### 4.3 记履约

- 触发：完工事务提交后立即记一次；失败只写日志。部分退款事件再触发一次。恢复任务 `beauty-store-sale-recovery` 每轮找两种行：「已完工份数 > 已记份数」的，隔 5 分钟再试；记过、订单还没完成的，隔 30 分钟看一次，防退款通知丢了。
- 做法：先 `query` 取零售进度与子单版本；对每个已完工、进度落后的任务报它的累计数，**一次报一行**，一行被拒不挡其他行；因子单版本变了而冲突的，重新 `query` 后再报一次；没有行报成、子单版本又和 `fulfilled_version` 不同的，用同样的累计数再报一行，触发完成。
- 不改完工事务的锁序：完工事务里不碰送审行，「要不要补」由已完工份数与已记份数相减得出。
- 门店现价单没有 `pay_group_no`，不进这段。

## 5. 模块

| 位置 | 内容 |
|---|---|
| `port/BeautyPricingSourceFactsPort` | 来源登记、声明、快照、散客 |
| `service/impl/PricedCheckout` | 是否启用、试算、建单、记履约这几次零售调用；`StoreSaleCheckout` 决定何时调、怎么落库 |
| `service/impl/StoreSaleCheckout` | 送审行冻结 `pricing`；`drive` 按它分到两条路；完工与退款后补记 |
| `service/impl/ServiceSubmissionServiceImpl` | 受理前备好 `pricing`；走试算时一任务一行 |
| `BeautyArchitectureTest` | 白名单：`PricingSourceFactsPort`、`PricingSourceRef`、`PricingSourceFacts`、`IndustrySourceDeclaration`、`PricingCheckoutPort`、`IndustryOrderPort`、`IndustryFulfillmentPort` 转为正式；`InventoryReservationPort` 仍预留 |

## 6. 用例

见 §8 的对账表。

## 7. 依赖与待定

**依赖 E1**：`configured` 的实现；`IndustryStoreOrderPort.get/cancel` 认先付服务单；当面收款、统一退款放开；超时关单发 `STORE_ORDER_CANCELLED`。E1 没合入前，不要在任何门店启用 `BEAUTY_SERVICE` 定价配置。

E1 已回复（2026-12-22，代码在 `claude/iso-host-retire-442684`，当时未提交）：上面几项都已做；`get` 的 `paidMinor` 是收进来的合计，退款后不减，判断退款只看 `status` 与退款事件；付清后子单直接是 `FULFILLING`；单已建成时同键重放直接回原单。没做的：应付为 0 的单、建单中途失败留下的占位行。

**部分退款的账单金额**：E1、E2 合并后已补。零售 `IndustryStoreOrderPort.View` 加 `refundedMinor`，账单 `refundedMinor` 取它、`netReceivedMinor` = 已收 − 已退。用例 `partialRefundReducesNetReceived`、`getTellsHowMuchWasRefunded`。

**门店启用前要具备**：正式交易库`n_trade_full` 要先补齐 `ord_store_pricing_config`、`ord_points_refund_execution`（E1 按 2026-12-22 的全库表清单核的；原列的 `ord_industry_fulfillment`、`_progress`、`ord_industry_amendment` 已改用现有表，不用补，见 [对照方案](零售-行业履约改用现有表-对照方案.md)），`ord_industry_order_source` 与 `ord_create_intent` 现场有、列够不够用还没核；见 [零售行业端口放开](TDD-零售行业端口放开.md) 的门店条件；另加本篇 V3 已执行、E1 已合入。

**应付为 0 的单（免单）**：建单后仍是待付，柜台记现金不收 0 元，员工代下的单也走不到顾客侧的 0 元出口，任务因此开不了工，到时超时关单。要 E1 在建单时直接结清，或给一个确认 0 元的入口。定之前不要在美业门店做全额免单。

**要用户定**：

1. 启用试算的门店，H5 线上付是继续按门店现价，还是先不开放线上付。现在是前者。
2. 台币试算出现零头时怎么收（隔离 TDD §4 已列）。

**会员价现在算不出来**：零售试算只传「不用任何权益」的选择，来源也不带买家，引擎里没有会员价规则。美业已把会员作为买家带到订单上；会员价要零售先做。

**独立部署**：`beauty-channel` 还缺 `IndustryStoreOrderPort`、`IndustryOrderPort`、`PricingCheckoutPort`、`IndustryFulfillmentPort` 的远程客户端，宿主也缺回调美业 `PricingSourceFactsPort` 的客户端与内部端点。要两边一起做，本次不做；现有环境都是内嵌部署。

## 8. 实现记录

2026-12-22，分支 `claude/iso-beauty-plugin-b6fb33`。零售一侧在用例里是受控假端口 `PricedRetail`，规则照现有零售实现；**没有和真实零售联调过**。

### AC 与用例

除注明外都在 `PricedCheckoutIT`。

| AC | 用例 |
|---|---|
| P1 | `pricedStoreRunsFromQuoteToFulfillment`、`guestBuysAsPartyWithoutAccount` |
| P2 | `storeWithoutPricingKeepsStorePriceFlow`；`StoreSaleCheckoutIT` 全部 |
| P3 | `quoteFailureRejectsAndNeverFallsBackToStorePrice`、`unknownConfigurationAcceptsNothing`、`quoteExpiringBeforePlacementIsTakenAgain` |
| P4 | `workOrderChangedAfterQuoteCreatesNoOrder`、`sourceIsStablePerVersion` |
| P5 | `lostPlacementReplaysTheSameQuoteAsTheSameActor`、`refusalAfterUnknownOnlySettlesOnceTheQuoteExpired`、`togglingConfigurationDoesNotSwitchAnAcceptedSubmission` |
| P6 | `cancelledPricedOrderCanBeSubmittedAgain`、`orderThatCannotBeBoundIsCancelled`、`fullRefundVoidsUnstartedTasks`、`prepaidAppointmentStillBindsAtArrival` |
| P7 | `failedFulfillmentIsRecordedByRecovery`、`concurrentFulfillmentIsReportedAgainAtOnce` |
| P8 | `partialRefundAfterTheRestIsDoneClosesTheOrder`、`refundedLineDoesNotBlockTheOthers`、`lostPartialRefundEventIsCaughtByRecovery`、`finishingARefundedTaskStillClosesTheOrder` |
| P9 | `adjustedQuoteIsUsedAsIs`、`adjustedQuoteMustMatchTheWholeCurrentWorkOrder`、`expiredAdjustedQuoteIsRefusedWithItsOwnReason`；应付为 0 的收款未覆盖（§7） |
| 权限 | `sourceAndSubmissionStayInsideTheStore` |
| V3 | `BeautySchemaMigrationIT` |

会员价只验证了两点：买家身份传到零售、金额以试算为准。会员价规则零售还没有。

### 已知的窄情形

- 同一幂等键并发、又带改价试算单：后到的请求若赶上前一个刚被拒，会得到 10409 而不是原回执；再试一次正常。
- 没启用试算的门店，柜台送审也会先调一次 `configured`；它报错就不受理。
- 退掉的任务又被做完：零售不收这一行，恢复任务每 5 分钟会再试一次，直到其余任务做完、订单完成。
