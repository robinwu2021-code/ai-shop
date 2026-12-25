# TDD-餐饮付款后退菜退款

状态：已实现（代码与自动化测试；没验证的见 §5）
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 的 T10、§7.2 第 3 条
创建：2026-12-22 · 最后更新：2026-12-24

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 先付单退一道菜，退款金额等于这道菜的实付 | `PaidBatchRefunds#target` → `StoreOrderRefundServiceImpl`（按行退） |
| AC2 | 已结账的桌也能退某几道菜 | `PaidBatchRefunds#settled`；`DiningPostpayCheckout` 快照记菜号 |
| AC3 | 没做的停做并放回库存，做好的报损 | `ReturnKitchenSettlement`、`IndustryOrderRefundPort#releaseStock` |
| AC4 | 同一请求重试不重复退，并发批准只退一次 | `PaidReturnApproval#approve`，退款请求键 = 审批号 |
| AC5 | 退款失败或中断后能补做完成 | `PaidReturnApproval#execute`（`recover` 调用）、`#retry` |
| AC6 | 顾客凭扫码会话能申请退自己桌的菜，不登录也行；只能申请 | `/mp/x/food/return/*`、`BusinessReturnServiceImpl#customerApply` |
| AC7 | 别的门店、别桌的会话不能申请 | `BusinessReturnServiceImpl#own` |
| AC8 | 分账过、部分退过的单有明确行为 | 见 §2「边界情况」 |
| AC9 | 开过发票的按现有发票规则处理 | 沿用 `SubOrderRefunded` → `InvoiceRefundAdjustConsumer`，没有新代码 |

**孤立项**：无没落点的 AC。挂不上 AC 的有一处：结账建门店订单时，退过的菜按退后的件数列（§2「结账快照」）。不改这里，已结账的菜会按错误的件数折算退款。

| AC10 | 后付单收清之后退过菜，剩下的交完，点菜单到 `COMPLETED`（X59） | `IndustryOrderRefundPort#waive` → `IndustryOrderAmendmentServiceImpl#waive` |

## §1 现状与影响面

- 店员退菜只收后付单，而且只在没收钱时改应收；先付单和已结账的桌都走不通。
- 已结账的桌可以在门店订单上按金额退钱，但厨房、库存不知道。
- 顾客端旧接口不准带会话凭证，不带又只认 H5 来源，扫码桌必失败。
- 门店订单统一退款（C8）只能按金额退，也不认线上付的先付餐饮单。

**直接复用**：C8 统一退款（计划、占额度、逐笔执行、同键回放）；T09 的申请、驳回、列表、数量占用；厨房任务的停做与报损；审批意图表 `fnb_return_amendment` 与它的定时补偿。
**不受影响**：没付钱的后付退菜（仍改应收）；旧的会员售后 `/mp/x/food/stores/{storeNo}/returns`；外卖平台单。

## §2 方案

### 契约变更

**端点**

| 端点 | 权限 | 说明 |
|---|---|---|
| `POST /biz/x/food/return/refund/retry` | `biz:aftersale`，要 `Idempotency-Key` | 新增。补退没退成的部分，入参 `returnNo` |
| `POST /mp/x/food/return/apply` | 扫码会话或登录，要 `Idempotency-Key` | 新增。入参 `sessionNo`、`batchNo`、`reason`、`lines[{sourceLineRef, quantity}]`，请求头 `X-Food-Session` |
| `POST /mp/x/food/return/get` | 同上 | 新增。入参 `sessionNo`、`returnNo` |
| `POST /mp/x/food/return/cancel` | 同上，要 `Idempotency-Key` | 新增。只能撤自己申请的、店里还没处理的 |

店员的申请、列表、查看、撤回、驳回、批准沿用原接口，路径、入参、权限都不变，只是现在也收付过钱的批次。
返回里多一个可空的 `refund`，没付过钱的退菜不带这个字段：

```
refund { storeOrderNo, status, amountMinor, failedMinor, currency, failCode, legs[{kind, paymentMethod, payOrderNo, amountMinor, outcome, failCode}] }
```

`status`：`WAIT_APPROVAL` 待批准（`amountMinor` 是试算）、`PROCESSING` 退款中（含要到终端刷卡退）、`SUCCEEDED` 退完、`FAILED` 有一部分没退成。
`legs[].outcome` 是 `CASH_TO_RETURN` 时，店员要把现金退给顾客。列表的 `origin` 多一个取值 `CUSTOMER`。

**错误码**（三语词条同时加）

| 码 | 名称 | 什么时候 |
|---|---|---|
| 80110 | `FOOD_RETURN_QTY_NOT_REFUNDABLE` | 这个数量在订单上对不出整件，例如 2 份退 0.5 份 |
| 80111 | `FOOD_RETURN_COMPONENT_SETTLED` | 已结账的桌单独退加料或套餐里的一项 |
| 80112 | `FOOD_RETURN_REFUND_EXCEEDS` | 订单剩下可退的钱不够 |
| 80114 | `FOOD_RETURN_DIFFERENT_BILLS` | 一张退菜单里的菜不在同一张结帐单上（同批菜拆到两桌），要按桌分开退；见 [TDD-餐饮拆菜移批后的结帐](TDD-餐饮拆菜移批后的结帐.md) |

**库表**：不变，交易库没有审查单。退款的目标写在 `fnb_return.request_snapshot`，停做数量与退款进度写在 `fnb_return_amendment` 原有的两个快照列，`status` 多两个取值 `REFUND_FAILED`、`REFUND_REFUSED`。

**内部接口**：新增 `/internal/trade/order-refunds/*`（餐饮独立部署时调交易）、`/internal/food/return-approval/refund-retry`、`/internal/food/business-returns/customer/*`。

### 退到哪张单的哪一行

- **先付单**：下单时每个组件在零售订单上各有一行，按行分配表找到行号。加料可以单独退。
- **已结账的桌**：钱在结账建的那张门店订单上，一道菜一行，加料并在里面，所以只能整道退。
- 退光剩下的就退这一行剩余的全部件数；只退一部分时，两边必须都是整份。
- 金额由统一退款算：按件数取这一行实付的前缀差，尾差归最后一件；台币只退整元。餐饮这边不算钱。

**结账快照**：结账单的快照多一栏 `foodLineNos`，记订单第几行是哪道菜。早先的快照没有这一栏，同一品项在这批里只有一行才认，认不出就回 80110，不猜。

### 批准之后怎么走

| 步 | 做什么 | 断在这里怎么办 |
|---|---|---|
| 1 | 先问交易能不能退；不够就拒绝，厨房还没动 | 重新批准 |
| 2 | 锁批次，写审批意图，退菜转「审批中」 | 同键重放回同一份 |
| 3 | 厨房：没开始的停做，已经开始或上桌的报损；停做数量一起记下 | 定时补偿从这里接着做 |
| 4 | 把累计停做的数量放回库存 | 失败不挡退款；意图留着，补偿再放 |
| 5 | 退款，请求键是审批号，不在事务里 | 同键重发回同一笔，不会多退 |
| 6 | 定案：退菜转「已批准」，意图转 `CONFIRMED`，发「批次变了」 | 补偿再定案 |

- **退款处理中**：退菜停在 `APPROVAL_PENDING`，补偿轮询结果。
- **退款失败**：意图停在 `REFUND_FAILED`，退菜 `APPROVAL_UNKNOWN`，不自动重试。店员调补退：先问一次上次的结果，仍是失败才按没退成的金额再退。
- **店员已经自己处理过厨房**（留用、赠送、报损）的，第 3 步跳过，按他的决定；只有「取消」的算停做。

### 收款后退菜，点菜单不再等这几份（X59）

后付单「该交几份」是买的份数减 `ord_fulfillment_unit.voided_qty`，原来只有收款前的改单会写它。收清之后退菜走退款，退的是结帐单，点菜单不知道少了一份，剩下的取走后一直停在 `WAIT_FULFILL`。

`IndustryOrderRefundPort` 加一个方法（内部接口 `POST /internal/trade/order-refunds/waive`），**不改表**：

```java
void waive(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived);
```

- `waived` 是每个组件**累计**不用再交几份，**收款前退的也要算进去**：交易只比累计数，记到 `voided_qty` 的是差额。因此重发、乱序都不会多减，不需要防重号，参数里是操作人而不是操作号。
- 没交就停做的、做好没交就报损的都算；已经交给顾客又退的不算。报多了也不会超过还没交的份数。
- 剩下的都交过了，单转 `COMPLETED`，发一次 `SUB_ORDER_COMPLETED`；全退光、一份没交的也这样收尾，与收款前整单退菜一致。
- 不动钱，不动库存；没有需求计划的单一样能记。

| 情况 | 结果 |
|---|---|
| 单已完成、已取消、已退款 | 什么都不做 |
| 正在记交付或改单 | `CONFLICT`，稍后原样再报 |
| 先付单、外送单、单上没有的组件 | `BAD_REQUEST`：先付单按已退份数算，外送要等送达 |

端口上是默认方法，没接的实现调用时抛错。独立部署的客户端 `CoreIndustryOrderRefundPortImpl` 也接了。

餐饮这一半：退款成功之后才报（`PaidReturnApproval`），没报成不影响退款，退菜停在 `PREPARED`，由补做接着报，钱不会再退一次。
累计数由 `UndeliveredReturns` 每次从退菜单重算：停做和报损的都算，收款前的也算；厨房记为 `RETURN_LOSS` 的（已上桌又退）扣掉。先付单不报。

### 边界情况

| 情况 | 行为 |
|---|---|
| 分账付的单 | 从最近一笔付款往前退，沿用 C8；不追是谁点的这道菜 |
| 订单上已经按金额退过一部分 | 剩余够就照退，不够回 80112 |
| 服务费、整单优惠 | 服务费不随菜退；优惠已经分摊在每行实付里 |
| 用过的券、积分 | 不退回 |
| 同一道菜还有旧售后在办 | 拒绝（409），等旧的办完 |
| 厨房缺货停做，先付或已结账 | 自动生成待批准的退菜；拆不出对应的退款时记日志，留给人处理 |
| 桌已经结账关台 | 会话失效，顾客不能再申请，由店员做 |
| 库存还在本地（没接进销存）的先付单 | 不支持部分放回，记日志，人工调整 |
| 整批都上完、外带整单取走之后才退 | 照样能批：厨房这时只能记报损（`RETURN_DISPOSE`），其余动作仍不许 |
| 批准了但厨房那一步没做成，停在 `APPROVAL_PENDING` | 菜没停、钱没退、库存没放。三条路都行：恢复作业自己接着做；带最新 `version` 再点一次同意（可以换人、换防重键，仍算第一次批的那个人）；撤回或驳回，之后恢复作业不再做它 |
| 打开审批详情（`GET …/approval`） | 只看，不往下做：不停菜、不放库存、不发起退款（用户 2026-12-23 定）。已经有退款结果、还没退成的，会问一次最新结果；问不到就照上次记的显示。没做完的由恢复作业接着做，或由有退菜审核权限的人再点一次同意 |
| 批准时额度不够，但厨房已经处理 | 退菜回到待批准；因为厨房已动，不能再撤回或驳回 |

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base/.../spi/trade/IndustryOrderRefundPort.java`、`IndustryOrderRefundInternalApi.java` | 行业单按行退款、放回库存的端口 |
| 新增 | `shop-core/.../port/IndustryOrderRefundPortImpl.java` | 接到统一退款与库存 |
| 修改 | `shop-core/.../StoreOrderRefundServiceImpl.java` 与两个 Mapper、`StoreOrderSettlementServiceImpl.java`、`StoreTerminalRefundServiceImpl.java`、`StoreOrderGate.java` | 统一退款支持按行、支持线上付的那一笔、认先付餐饮单 |
| 修改 | `shop-base/.../CollectionRefundPort.java`、`shop-gateway/.../StoreOrderCollectionRefunds.java`、`OnlinePaymentService.java` | 线上付款原路退 |
| 新增 | `shop-app/.../InternalIndustryOrderRefundEndpoint.java`、`food-channel/.../CoreIndustryOrderRefundPortImpl.java` | 独立部署的两端 |
| 新增 | `food-core/.../support/PaidBatchRefunds.java` | 找订单行、算件数 |
| 新增 | `food-core/.../support/ReturnKitchenSettlement.java` | 停做与报损 |
| 新增 | `food-core/.../support/PaidReturnApproval.java`、`ReturnRefundRecords.java` | 批准后的流程与进度 |
| 修改 | `food-core/.../BusinessReturnServiceImpl.java`、`BusinessReturnApprovalServiceImpl.java` | 收付过钱的批次、顾客申请、缺货 |
| 修改 | `food-core/.../DiningPostpayCheckout.java`、`UnbilledBatchReceivable.java` | 快照记菜号、件数按退后算 |
| 新增 | `food-web/.../MpBusinessReturnController.java` | 顾客三个接口 |
| 新增 | `food-api/.../BusinessReturnFailures.java` | 独立部署时错误码与 HTTP 状态对照 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `FoodPaidOrderRefundTest#refundsExactlyThePaidShareOfTheDish`、`#taiwanDollarRefundsAreWholeDollars`、`#onlinePaymentGoesBackTheSameWay`；`PaidReturnRefundTest#prepaidDishIsStoppedRestockedAndRefundedForWhatWasPaid`、`#quantityThatHasNoWholePortionOnTheOrderIsRefused` |
| AC2 | `PaidReturnRefundTest#settledTable*`、`#oldCheckoutSnapshotIsUsableOnlyWhenTheDishIsUnambiguous`；`DiningPostpayCheckoutTest#checkoutRemembersWhichDishEachOrderLineIsAndCountsOnlyWhatWasKept` |
| AC3 | `PaidReturnRefundTest#madePortionsAreLossesOnlyTheUntouchedOnesGoBackToStock`、`#secondReturnReleasesTheRunningTotalAndTheLastOneTakesWhatIsLeft`、`#kitchenShortageOnAPaidOrderAsksForTheRefundAndIsNotCountedTwice`；`FoodPaidOrderRefundTest#releasesOnlyWhatWasNotMade` |
| AC4 | `PaidReturnRefundTest#replayAndConcurrentApprovalRefundOnce`；`FoodPaidOrderRefundTest#concurrentRefundsPayOnce` |
| AC5 | `PaidReturnRefundTest#lostReplyIsFinishedByRecoveryWithoutASecondRefund`、`#stockThatCouldNotBeReleasedIsReleasedLater`、`#processingRefundIsPolledToItsEnd`、`#failedRefundWaitsForAPersonAndRetriesOnlyTheFailedPart` |
| AC6 | `PaidReturnRefundTest#customerAppliesFromTheTableAndOnlyStaffCanRefund`；`MpBusinessReturnApiTest` |
| AC7 | 同上；`PaidReturnRefundTest#anotherStoreCannotSeeOrApproveAndRejectionReleasesThePortion` |
| AC8 | `FoodPaidOrderRefundTest#refusesWhenThePartialRefundAlreadyTookTheMoney`、`#afterSaleRefundsCountAgainstTheSamePayment`；`PaidReturnRefundTest#refundThatNoLongerFitsTheOrderIsRefusedBeforeTheKitchenStops`；分账的退款顺序由 `StoreOrderMysqlTest#mixedRefundGoesNewestFirstAndCollectionRefundSettlesByEventOrRefresh` 覆盖 |
| AC9 | `FoodPaidOrderRefundTest#refundsExactlyThePaidShareOfTheDish` 验事件发出；发票作废或折让由 `StoreOrderMysqlTest#terminalRefundsAdjustTheInvoiceThroughTheConsumerAndShowOnTheOrder` 覆盖 |
| AC10 | `IndustryOrderAmendmentServiceTest#aPortionReturnedAfterCollectingNoLongerHoldsTheOrderOpen`、`#waivingIsCumulativeAndNeverTouchesWhatWasDelivered`、`#waivingLeavesFinishedOrdersAloneAndWaitsForAHandoverInProgress`；餐饮这边 `PaidReturnRefundTest#returnsAfterCollectingTellRetailWhatIsNoLongerOwed`、`#portionsAlreadyHandedOverAreNotWaived`；整链 `FoodPartialPickupNativeIT` 收款后退菜、剩下的交完，点菜单走到 `COMPLETED` |
| 权限 | `FoodRolePermissionTest`、`TradingHttpAcceptanceTest#refundRetryUsesAFixedPathAndTheAfterSalePermission` |

**没有验证**

- 餐饮侧测试（H2）里交易退款是内存替身，交易侧测试里没有餐饮；内嵌形态只验过能启动，没有连起来退过一笔。
- 餐饮独立部署时的跨服务调用只有契约与映射代码，没有实跑。
- 顾客会话校验在测试里用替身，真实校验沿用购物车现有的一套。
- 进销存真实放回库存、真实渠道退款、餐饮报表里的退款数字，都没有验证。

## §6 对账二 · 设计 → 实现

按提交的 `git show --stat` 逐个核对，实现与 §2 一致。§2 模块表没列的改动都是跟随项：

- 接口与装配：`BusinessReturnService`、`BusinessReturnApprovalService` 及两个内部接口，`food-server` 两个内部控制器，`food-web` 两个远端调用，三个装配类。
- 错误码与词条：`ErrorCode`、`messages*.properties`。
- 契约基线：`pocket-contract-shape.txt` 只多了可空的 `refund`。
- 生成的清单：网关接口、中英文对照、静态常量、后端分层、旧库调用、文档索引。

## §7 要过目的决定

1. 批准退菜（`biz:aftersale`）同时授权退现金和原路退款，不再另要收银的退款权限。
2. 顾客用新的固定路径，没有改旧的 `/returns` 三个接口。
   旧接口是会员售后，与扫码退菜不是同一种单。它的撤销原来在网关别名表里也占 `POST /mp/x/food/return/cancel`，会把扫码退菜的撤销改写过去；
   2026-12-23 起它的固定 URL 改为 `POST /mp/x/food/after-sale/cancel?returnNo=`（不带请求体），原地址 `/mp/x/food/returns/{returnNo}:cancel` 不变。
   `GET /mp/x/food/return` 仍指向会员售后的查看，与 `POST /mp/x/food/return/get` 方法和地址都不同，互不影响。
3. 退款失败不自动重试，要店员点补退。
4. 已结账的桌不能单独退加料。
