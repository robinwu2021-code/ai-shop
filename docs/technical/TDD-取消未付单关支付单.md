# TDD-取消未付单关支付单

状态：已实现，在分支 `claude/retail-c4-cancel-pay-40e51e`，未合入、未部署
关联：[零售-行业订单两项重核](零售-行业订单两项重核.md) §2.6 第 2 条；[零售-任务清单](零售-任务清单.md) T4.7 遗留；[TDD-支付服务-I3支付单退款流水](TDD-支付服务-I3支付单退款流水.md) S7；[TDD-订单改造C7-线上收款统一](TDD-订单改造C7-线上收款统一.md)
创建：2026-12-22 · 最后更新：2026-12-22

顾客点了「去支付」又取消订单，或平台代他取消，支付服务（near-pay）那边的支付单还开着，付款页还能付成功。逾期自动关单会去关这张支付单，取消不会。本次让取消也关，与逾期关单走同一段代码。

同时补上另一个口子：行业先付单正在当面收款、或已收了部分款时，逾期关单会跳过，买家和平台却能取消，收到的钱就留在已取消的单上。现在这两种取消会被拒绝（2026-12-22 用户定）。

**契约没有变化**：接口、库表、错误码、权限码、词条、配置项都没动。取消接口在上述情形会回一个已有的错误码 20034（`STORE_ORDER_COLLECTION_PENDING`），以前这个接口不会回它。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 买家取消、平台代取消未付单，事务提交后关掉这张单的在线支付单；逾期关单照旧 | `OrderServiceImpl#closeOnlinePayOrder`，由 `#cancelPayment`、`#closeOne` 共用 |
| AC2 | 行业来源的单按行业单的业务类型关，不按商城单 | 同上，沿用 `#industryOwned` |
| AC3 | 取消与付款成功同时到：付款先落库时取消失败，支付单不关、券不释放 | `TradeStatusWriter#payment` 先改状态，改不动就抛，走不到关支付单 |
| AC4 | 取消中途失败回滚，支付单不能关 | `AfterCommit`，提交后才调支付服务 |
| AC5 | 顾客已在支付侧付成、结果还没到就取消：订单保持已取消，随后到的钱记成晚到付款 | 支付侧关前先查单，已付不关；晚到付款处理不改 |
| AC6 | 支付服务关不掉，取消照样成功 | `AfterCommit` 只记日志 |
| AC7 | 待当面收款的单取消时不去找支付服务 | `#cancelPayment` 按取消前的状态判断 |
| AC8 | 行业先付单正在当面收款、或已当面收了部分款，买家和平台取消都拒绝，单、券、支付单不动；没收过款的照常取消 | `OrderServiceImpl#cancelPayment` 复用 `#counterCollecting` |

孤立项：无。

## §1 重核结论

以代码为准，行号是改动前 v2@9e1d04ce6 的。路径省略前缀：`core` = `backend/shop-core/.../shop/trade`，`gw` = `backend/shop-gateway/.../shop`。

### 1.1 逾期关单怎么关的

- **位置**：`core/service/impl/OrderServiceImpl#closeOne`（:3226）末尾（:3292–:3304）。
- **关的是什么**：支付服务那边的支付单。`core/payment/OnlinePaymentService#closeAfterCommit`（:79）→ `PaymentPort#closePayment` → 收单 v2 下是 `gw/payclient/port/AcquiringPayOrderPort#closePayment`（:46），调 near-pay 的关单接口。商城库里没有单独的支付单记录要改。
- **什么时候**：订单事务提交之后。
- **业务类型**：先按当前口径，查无此单再按切换前的旧口径关一次（`#close` :85）。
- **失败了怎么办**：只记错误日志，不重试，也没有补关的任务。之后靠 near-pay 到自己的有效期时自行关闭，或晚到付款处理。

### 1.2 各取消路径

| 路径 | 代码 | 改前关不关在线支付单 |
|---|---|---|
| 逾期自动关单、对账关单 | `OrderServiceImpl#closeExpiredOrders`、`#closeUnpaid` → `#closeOne` | 关 |
| 行业端口取消按来源建的未付单（顾客、店员） | `IndustryOrderServiceImpl#closeUnpaid`（:734）→ `OrderServiceImpl#closeUnpaid` | 关 |
| 行业取消到店服务先付单 | `StoreOrderServiceImpl#cancelForIndustry`（:935）→ `OrderServiceImpl#cancelUnpaid` → `#closeOne` | 关 |
| 店员取消门店销售单（柜台）、快捷支付闲置取消 | `StoreOrderServiceImpl#cancel`（:852） | 不适用。柜台单没有在线支付单，它的收款码和付款链接在取消**之前**就作废（`#voidCollections` :917），作废不了就不让取消 |
| **买家取消线上单** | `MpTradeController#cancel` → `OrderServiceImpl#cancel`（:3073）→ `#cancelPayment`（:3109） | **不关** |
| **平台代客取消** | `PlatformOrderServiceImpl#proxyCancel` → `OrderServiceImpl#cancelByPlatform`（:3089）→ `#cancelPayment` | **不关** |

`OrderPlacementPortImpl#voidSubOrder` 也会把合并支付单改成已取消、不关支付单，但 `OrderPlacementPort` 今天只有测试在用，没有业务入口，不动。

### 1.3 不关会怎样

**取消后还能付成功。** 顾客手上的付款页是取消前拿到的。支付单在 near-pay 的有效期从点「去支付」算起默认 30 分钟（`AcquiringPaymentInitiationPort` :76，`shop.pay.acquiring.order-ttl`）。取消后再点「去支付」会被拒（`OrderServiceImpl#pay` 要求待付款），挡不住的是已经打开的付款页。

**付成功后这笔钱怎么处理**，取决于结果从哪条路回来：

| 情形 | 结果 | 自动退吗 |
|---|---|---|
| 收单 v2，near-pay 推送成功结果 | `OrderPaymentResultServiceImpl#succeeded`（:214）认出订单已取消 → 记晚到付款 → `LateCollectionReturnJob` 每 5 分钟原路退全额 | 退。要求推送配好、定时任务开着 |
| 行业单，统一收款开关关着（默认） | 结果走消息队列进死信。行业端再来查单时，`PaymentLifecycleServiceImpl#requireConfirmed`（:117）记异常 `LATE_PAYMENT` | 不退，等运营人工处理；没人查单就没有记录 |
| 旧收款口径（`mode=legacy`）或推送没配 | 没人发现。补单任务只扫待付款的单（`RemoteOrderPaidReconcileJob` :70），付款页回查遇到已取消也直接返回 | 不退，也没有记录 |

所以**缺口属实**。现有机制只在第一种情形兜得住，而且是先扣顾客的钱再退。要改。

## §2 方案

把 `closeOne` 末尾关支付单的那一段提成 `OrderServiceImpl#closeOnlinePayOrder(order, reason)`，`#cancelPayment` 末尾也调它。只有一份代码，逾期关单的行为没有变化。

- **待当面收款的单跳过**：下单时就定为当面收款，从没建过在线支付单，去关只会多一次远程调用。
- **没用 `PaymentPort#cancelPayment`**：它的语义（业务已终止，之后到账算迟到）更贴切，但两个正式实现都没有实现它，默认直接抛异常。先与逾期关单一致。
- **响应会变慢一点**：取消接口提交后要等支付服务答复再返回。数据库事务此时已经结束，不占连接（`DeferredCoreActions` 已覆盖 `cancel`、`cancelByPlatform`）。

**当面收款时拒绝取消**：`#cancelPayment` 改状态之前先问 `#counterCollecting`，与逾期关单是同一个判断，它会先按收款的锁序锁住单再看。逾期关单是跳过、下一轮再看；取消有人在等结果，所以回 20034「这张订单的收款码或付款链接还有付款在确认中，请稍后再取消」。

- 对刷卡中和已收部分款，这句文案不完全贴切。没有为此加错误码；要改文案由用户定。
- 已收部分款的单，要店员退掉那部分或收齐，才有下一步。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-core/.../trade/service/impl/OrderServiceImpl.java` | 提出 `#closeOnlinePayOrder`，两处调用；`#cancelPayment` 加当面收款判断 |
| 修改 | `backend/shop-app/src/test/.../scenario/CloseRaceReleaseTest.java` | 加 8 条 |
| 修改 | `backend/shop-app/src/test/.../trade/FoodPrepayCounterCollectionTest.java` | 加 1 条 |
| 修改 | `backend/shop-app/src/test/.../paybridge/OrderPaymentResultServiceTest.java` | 晚到付款用例原来只测已关闭，加上已取消 |
| 修改 | `docs/technical/零售-行业订单两项重核.md` | §2.6 第 2 条标为已改 |

## §3 并发

| 先后 | 结果 |
|---|---|
| 付款先落库，取消后到 | 取消改状态失败、整笔回滚，什么都不释放，支付单不关，订单已付 |
| 取消先提交，付款结果后到 | 关支付单时 near-pay 先向渠道查单：已付就不关、返回已付。推送到商城后按晚到付款处理 |
| 店员当面收款与取消同时到 | 两边先锁同一张合并支付单。收款先到，取消被拒；取消先到，后到的钱记晚到 |
| 取消中途失败 | 回滚，订单仍待付款，支付单仍开着，顾客可以接着付 |
| 取消与点「去支付」同时到 | 可能取消那一刻支付单还没建好，关的时候查无此单，随后才建成。这个窗口逾期关单也有，靠有效期与晚到付款处理兜，本次没动 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 改前 | 改后 |
|---|---|---|---|
| AC1 | `CloseRaceReleaseTest#everyUnpaidCloseAlsoClosesThePayOrder`（逾期、买家、平台各一单） | 红 | 绿 |
| AC2 | `#cancellingAnIndustryOrderClosesItsOwnPayOrderType` | 红 | 绿 |
| AC3 | `#cancelLosesToPayment` | 绿 | 绿 |
| AC4 | `#rolledBackCancelLeavesThePayOrderOpen` | 绿 | 绿 |
| AC5 | `#paymentThatBeatTheCancelIsKeptAsLate`；推送那条路：`OrderPaymentResultServiceTest#paymentAfterTheOrderClosedIsRecordedAsLate` | 红 / 绿 | 绿 |
| AC6 | `#failingToCloseThePayOrderDoesNotFailTheCancel` | 绿 | 绿 |
| AC7 | `#cancellingAnOfflineOrderDoesNotCallThePaymentService` | 绿 | 绿 |
| AC8 | `FoodPrepayCounterCollectionTest#platformCancelIsRefusedWhileTheCounterIsCollecting`、`CloseRaceReleaseTest#buyerCannotCancelWhileTheCounterHasTakenMoney` | 红 | 绿 |

改前就绿的几条是防改坏的：改前根本不调支付服务，它们守的是「加上调用之后，不该关的时候别关」。

跑了 29 个相关测试类（取消、关单、收款、行业单、`StoreOrderMysqlTest`、`ArchitectureTest` 等，本机 MySQL 与 H2），逐条对比：

| | 总数 | 通过 | 失败 | 跳过 |
|---|---|---|---|---|
| 改前 | 412 | 408 | 3 | 1 |
| 改后 | 421 | 417 | 3 | 1 |

新增 9 条全绿，没有新增红。3 条失败改前就有：`StoreOrderMysqlTest#od3MoneySummaryMatchesThePaymentRecords`、`ArchitectureTest#implsMustLiveInDedicatedPackage`、`ArchitectureTest#serviceMustBeInterface`。没有跑全量。

支付服务在这些用例里是进程内替身，没有连真实 near-pay。

## §6 没做的

1. **关不掉时没有重试。** 逾期关单也是这样。支付服务当时不可达，或渠道回「结果不明」，支付单会开到有效期结束。渠道对「已打开付款页但没付」的单怎么答，决定这次能不能当场关掉，要拿真实渠道验。
2. **near-pay 的关单接口有没有部署没核。** near-pay 的 `origin/main` 有这个接口，本机检出的 `v2` 分支没有。没部署的环境里取消与逾期关单都关不掉，只在日志里报错。
3. **运营端的取消预览没有同步。** 预览（`PaymentImpactPolicy#preview`）仍会说这种单可以取消，点下去才被拒。
4. **§1.3 后两种情形收不到结果**：行业单要打开统一收款开关（上线配置，见 [两项重核](零售-行业订单两项重核.md) §1.4）；旧收款口径没有人扫已取消的单。本次把这两种情形的发生机会降下来了，没有消除。
