# TDD-餐饮店员代下外带：先付、后付都收（C4.5）

状态：已确认（§4 用户 2026-12-23 定）；先付、后付都已写完，零售配合的两处（§2）也已合入；后付开关默认仍关着，见 §2.1
关联需求：餐饮任务清单 C4.5；用户 2026-12-23：「店員代客下的外帶單支持先付款，也支持后付款」
创建：2026-12-23

档位：1（动接口字段、一个新接口；零售一处放行）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 店员每张外带单选先付或后付，不看门店的堂食付法 | `staffPlace` 的付法判断按履约方式分开 |
| AC2 | 堂食仍按门店付法；顾客自己下的自提仍一律先付 | 同上；顾客入口不改这条规则 |
| AC3 | 散客外带也能后付 | 放开散客的那条拒绝；带称呼 |
| AC4 | 后付外带能收款，收完进营业额，且只算一次 | 新接口 `batch/settlement/create`，另建一张收款单 |
| AC5 | 没收款时默认不能取走 | `batch/verify-pickup` 先查收款 |
| AC6 | 没收到钱的外带单能查、能作废，日结看得到 | `batch/unpaid-pickup/list`、`batch/unpaid-pickup/cancel` |

## §1 对着代码核实

| 清单说的 | 核实 |
|---|---|
| 付法必须等于门店设置 | 属实。`DiningOrderServiceImpl#staffPlace`：`req.payMode()` 与 `policy.payPolicy()` 不同就拒 |
| 散客外带不能后付 | 属实。同方法：散客、后付、非堂食直接 10400 |
| 后付外带没有收款入口 | 属实，而且零售那边也收不了，见下 |

**为什么收不了**
- 零售把所有后付行业单都标成 `order_kind=DINE_BATCH`（`IndustryOrderServiceImpl` 约 939 行），意思是「钱由结帐单收」。
- 当面收款、出收款码、统一退款都只认 `NORMAL`（`StoreOrderGate`）；营业统计也排除 `DINE_BATCH`（`TransactedOrders`）。
- 堂食靠整桌结帐另建一张门店收款单来收钱。外带没有预点单，走不到那里。

**现在没收钱也能核销取走**：零售的取餐核销对后付单放行「待付」（`IndustryFulfillmentServiceImpl#exactEligible`），餐饮这边也没拦。

**日结已经认得这种单**：受理了、没收款的批次记一条 `AR`（`BusinessCloseServiceImpl`），不会漏。

**53 放得过**：约束里没有付法这一项，只看「餐饮、会员号为空串、有主体与门店」。散客后付外带和散客先付写的是同一种行。没有在库里实测后付外带这一种，写代码时补。

## §2 方案

### 下单
- 外带：付法取店员这次选的，不比对门店付法。堂食、外送照旧。
- 新字段 `partyName`（可空，最多 64 字）：散客的称呼，写到代客方的显示名，不加列。给了会员号就不收。
- 不收电话：现在没有放电话的列，也没有用到它的地方。取餐靠取餐码，称呼只帮店员喊人。
- 后付外带受理后直接进厨房，和后付堂食一样；先付外带照旧，付清才进。

### 收款
`POST /biz/x/food/batch/settlement/create`，权限同整桌结帐，要 `Idempotency-Key`
- 请求：`batchNo`、`version`。返回与整桌结帐相同：结帐单号、收款用的门店订单号、应收、优惠。
- 做法与整桌结帐同一段：冻结这一批的应收（扣掉已退的）→ 建结帐单 → 另建一张门店收款单。范围从「一张预点单」换成「一个批次」。
- 收款仍用现有的刷卡、扫码接口；服务员不能收现金，规则不变。
- 原来那张零售待付单怎么收尾，跟 B2 同一个答案，这里不另做。

### 取餐
- `batch/verify-pickup`：后付外带没收清时回 `FOOD_PICKUP_UNPAID`（80136），`data` 带 `dueMinor`、`currency`。
- 要先交再收，另传 `allowUnpaid=true` 与 `reason`；单据仍算欠款，记谁放行的。只有 `biz:aftersale` 能放行（§4），记下操作人、时间、原因、未收金额。

### 没收到钱的单
- `POST /biz/x/food/batch/unpaid-pickup/list`：本店后付、没收清的外带，带取餐码、称呼、应收、下单时间、是否已取走。
- `POST /biz/x/food/batch/unpaid-pickup/cancel`：权限 `biz:aftersale`，必填原因；没收的金额写进操作记录，与帐单作废同一口径。
  正在收款、收过钱、退菜没批完的拒绝。还没开始做的菜停掉并放回库存，已经做的不加回（§2.1「作废后」）。
- 还没进厨房处理的，走现有退菜，不走作废。
- 日结：没收清的每天都列为 `AR`，收了或作废了才消。作废后不再列，这一条要改日结的判断。

### 要零售配合的一处
`StoreOrderIndustryPolicy` 里餐饮只允许 `DINE_IN` 建收款单，要加 `STORE_PICKUP`。
- 影响：付清即交付的规则对餐饮是整行业一个值，所以这张收款单付清就是「已完成」。它只代表钱收了，菜取没取看原批次。
- 不加的话只能把外带记成堂食，统计会错，不这么做。
- 零售已放行（X7）。

### 当面收款的外带要零售补发取餐码
实跑发现：外带当面收清后零售不发取餐码（线上付清才发），菜做好也核销不了，先付、后付都受影响。
- 已补（X10）：当面收清那一刻发 6 位码。
- 散客的取餐码由店员从商家端订单详情（`GET /biz/order/{subOrderNo}` 的 `verifyCode`）看。

### 先付那一半怎么落的
- 购物车：没有预点单的外带车，哪种付法的店都能建；堂食仍只有开了先付堂食的先付店能建。
- 下单：外带选先付不比对门店付法。外带选后付现在拒绝（没有会话的车），收款接口接上后放开。
- 称呼 `partyName`：写到代客方显示名，也随下单内容冻结在批次上，`batch/place`、`batch/get`、列表都带。带了会员号或挂在桌上时回 10400。
- 外带菜单按先付店处理：不显示加料，因为先付现在不能带加料。
- 不改表。

### 细则（回应 Pocket 的六点）

| 问题 | 定法 |
|---|---|
| 门店能不能关掉一种付法 | 不能，两种都一直可选，不加开关 |
| 加菜 | 后付外带一单一结，不能往原单加菜；再点就再下一张 |
| 会员、活动、券 | 收款那一步选，`batch/settlement/create` 收的字段与整桌结帐相同 |
| 打包 | 没收款可以打包，只有交餐会被拦 |
| 取餐码 | 受理时零售就发，后付单一送厨就有 |
| 收款前退菜、缺货 | 从应收里减，不产生退款；退光后应收为 0，不再列为待收 |
| 正在收款时退菜 | 先取消这次结帐，和整桌结帐一样 |
| 服务员 | 下单只要 `biz:verify`；收款要 `biz:verify` 加 `mch:pay:collect`；不需要 `biz:order:create`。作废要 `biz:aftersale` |
| 隔天没收的 | 未收外带列表不分营业日，一直列到收清或作废 |

### 给 Pocket 的字段

| 接口 | 字段 |
|---|---|
| `batch/place` | 外带的 `payMode` 由店员选；散客可带 `partyName` |
| `batch/get`、列表 | 取餐码、称呼、是否收清、应收、是否已取走 |
| `batch/settlement/create` | 见上 |
| `batch/verify-pickup` | `allowUnpaid`、`reason`；没收清回 80136，带 `dueMinor`、`currency` |
| 未收外带列表、作废 | 见上 |

先付那一半做好就发给 Pocket；后付的字段等代码写完再发。

## §2.1 后付那一半的契约（2026-12-23 写代码时定）

**开关**：`shop.food.takeaway-postpay-enabled`（环境变量 `SHOP_FOOD_TAKEAWAY_POSTPAY_ENABLED`），默认 `false`。
关着时店员下后付外带照旧被拒。只挡下单，不挡已有单的收款、取餐、作废。零售的 `STORE_PICKUP` 放行与当面收款补发取餐码都已合入，开不开由上线时定。

**怎么认一张按批次的结帐单**：不改表。
- `fnb_settlement.quote_ref` 与 `fnb_settlement_item.scope_key` 都写 `BATCH:<批次号>`，`check_no` 为空。整桌结帐仍是 `CHECK:` 开头。
- 门店订单的履约方式写 `STORE_PICKUP`。

**防重复**：没有预点单可以占，用批次行的锁排队。落结帐单与申请退菜都先锁批次行，锁里再核对：
没有收款中或已付清的结帐单、没有作废过、退菜状态和冻结时一样。退菜、作废在有结帐单时拒绝。
放行也先锁批次行，锁里核对收款、作废、放行、退菜都没变才写记录；同时来的后一个回 10409，刷新后再做。
正在收款时不能放行，先取消那次收款。零售不让交餐（例如码不对）就撤掉刚写的放行记录；问不到交了没有时留着。

**谁算「没收」只有一处判断**：`DiningPostpayCheckout#pickupDues(entity, store, 批次, 批次号→零售订单)`，批量、不调零售；
待收清单、交餐、日结（`PICKUP_UNPAID`）都用它，看 `unpaid()`。没收的不论取没取走、放没放行都算；作废、收清后不算。

### 接口（都是 POST）

| 接口 | 权限 | 请求 | 返回 |
|---|---|---|---|
| `/biz/x/food/batch/settlement/create` | 同整桌结帐，要 `Idempotency-Key` | `batchNo`、`version`，可带 `memberNo`、`activityMode`、`activityNos`、`couponNo` | 同整桌结帐，`batchNo` 有值、`checkNo` 为空 |
| `/biz/x/food/batch/verify-pickup` | `biz:verify`，不变 | 多两个可空字段 `allowUnpaid`、`reason` | 不变 |
| `/biz/x/food/batch/unpaid-pickup/list` | `biz:order:view` | 可空 `storeNo`、`page`、`size`（最多 50，默认 20） | 分页，见下 |
| `/biz/x/food/batch/unpaid-pickup/cancel` | `biz:aftersale`，要 `Idempotency-Key` | `batchNo`、`version`、`reason`（必填，最多 255 字） | `batchNo`、`operationNo`、`unpaidMinor`、`currency` |

- 没收清就核销：`FOOD_PICKUP_UNPAID`（80136，「还没收款，先收款再交餐。」），`data` 为 `dueMinor`、`currency`。带了 `allowUnpaid=true` 但没有 `biz:aftersale`：10403；没填原因：10400。
- 列表每行：`batchNo`、`version`、`orderNo`、`subOrderNo`、`partyName`、`dueMinor`、`currency`、`createdAt`、`pickedUp`、
  `settlementNo`（正在收款时有）、`release`（没收款就交了餐的：`operatorNo`、`at`、`reason`、`unpaidMinor`）。
  应收为 0 的不列，所以一页可能少于 `size`。
- `batch/get`：后付外带多一个 `pickupPayment`：`collected`、`dueMinor`、`currency`、`pickedUp`、`writtenOff`、`settlementNo`。`batch/list` 不变。

**与 §2 不同的一处**：列表不带取餐码。零售没有给餐饮读取餐码的接口，店员用 `subOrderNo` 调 `GET /biz/order/{subOrderNo}` 取 `verifyCode`。

餐饮单独部署成一个服务时（现在不是），内部调用只传状态码，核销被拒只有错误码、不带 `data`，端上改读 `batch/get` 的 `pickupPayment`。

### 记录放哪里
行业库的 `fnb_operation_receipt`，`object_type=ORDER_BATCH`，不改表：
`RELEASE_UNPAID`（没收款先交餐）、`CANCEL_UNPAID`（作废）、`COLLECTED`（已收清，待收清单据此不再读它）。
`KITCHEN_STOPPED`（作废后的菜已经停过，不用再补，操作人是系统）。
前两种记操作人、时间、原因，`result_json` 记没收的金额与币种。

### 作废后
- 日结不再列这一批的 `AR`；不能再收款、不能再核销取餐。
- 厨房（用户 2026-12-24 定）：还没开始做的连同打包任务一起停，发本店的桌台刷新，停掉的菜各出一张退菜单；
  在做的、做好的不自动停，留给店员处理；餐已经取走的整批不停。照整单退款停菜的那一套做（`BusinessReturnService#stopWrittenOff`）：
  系统建一张不退钱的退菜单并批准，来源（`origin`）是 `WRITTEN_OFF`，店员撤回了它就照做，不再停。
- 库存（用户 2026-12-24 定）：只放回这次停掉的份数；在做的、做好的不放。按累计数放，重放、补做不会多放。
- 作废成了、菜没停成：`food-transaction-recovery` 每轮补停，停完记 `KITCHEN_STOPPED`；库存没放成的由退菜的补偿接着放。
- 单独退过加料、套餐里一项的菜，剩下的凑不成整份，停不了，厨房会照做，要店员自己去停。
- 正在收款或收过钱：10409；退菜没批完：`FOOD_RETURN_PENDING`。

### 退过菜的外带怎么交（X53，2026-12-24）
- 退掉的不算：停做的、做好又退掉的都减掉，厨房选了照做的仍要给（`KeptDishes`，叫号也用它）。剩下的都交接了就能凭码取。
- 没有用料清单（菜都不记库存，首店就是这样）又退过菜的，不走整单核销，改用零售现有的 `fulfill`（`PICKUP`，带取餐码）按剩下的逐行回报；
  没退过的照旧。有用料清单的本来就按交接数回报，不变。零售代码没有改。
- 库存只出交出去的份数，停做的放回。
- 缺货停做：退菜单等店员批准，不挡先取走剩下的；批准、退款成功后订单走到完成。
- 作废过的不能取，不论作废前退没退过。
- 收款之后才退的：能取，但点菜单停在待履约，要零售配合，见[交接](零售-后付外带收款后退菜走不到完成.md)。

### 零售那张点菜单的付款状态（X54，2026-12-24）
原来餐饮不告诉零售后付外带的收款情况，造成两件事：

| 情况 | 原来 | 现在 |
|---|---|---|
| 收清了 | 点菜单记已付，但经营报表的成交额、成交笔数是 0 | 报表成交等于实收 |
| 没收款作废、没收款全退光 | 点菜单一直记未付 | 零售下一轮补扫（每分钟）记成已取消 |

- 不挡日结：日结看餐饮自己的作废记录。不挡交班：交班只看现金流水。报表没有多出应收：应收取的是下单额加改单，不看付没付，和堂食一样。
- 一直记未付会挡住的：带会员的顾客注销、门店或主体关店注销的在途单检查；补扫每轮也白问一次。
- 只改餐饮的 `IndustryBatchCollectionPortImpl`，不改表、不改零售代码。

**旧数据**：不用写脚本。
- 点菜单：升级后零售的 `store-order-projection` 自己补，7 天内下的直接改；更早的只统计张数，写在任务结果里，
  看过数再开 `shop.job.store-order-projection.fix-old-dine-batches=true`（对先吃后付的旧点菜单一起生效），改完可以关掉。
- 报表：已经算好的日子不会自己变，用过后付外带的那几天要重算一次。首店还没开业，没有这种日子。

## §3 不做
- 外带后付不能挂到堂食的桌上一起结。
- 不做超时自动作废：菜可能已经做了，由店员决定。

## §4 用户已定（2026-12-23）

用户原话：「有售後權限的人可放行」。

- 后付外带默认先收款再交餐。
- 有售后权限（`biz:aftersale`）的人可以在没收款时放行，必须填原因；服务员不行。
- 放行要记下操作人、时间、原因和未收金额。
- 放行之后这张单继续留在待收清单，直到收清或作废。
- 零售放行 `STORE_PICKUP` 之前，后付外带不给店员开放。

## §5 验证（写代码时）

| AC | 测试 |
|---|---|
| AC1、AC3（先付） | 已过：`DiningOrderServiceTest#takeawayMayBePrepaidInAPostpayStoreAndKeepsTheWalkInName`；`FoodPostpayFlowNativeIT#walkInTakeawayIsPrepaidInAPostpayStoreAndPickedUpWithItsCode` |
| AC1、AC3（后付） | `DiningOrderServiceTest#postpayTakeawayIsPlacedOnlyWhenItsSwitchIsOn`、`DiningOrderAuthorityTest`；默认关：`FoodPostpayFlowNativeIT#postpayTakeawayStaysClosedByDefault`；开着走真零售、真 MySQL：`FoodTakeawayPostpayNativeIT` |
| AC4 | `DiningPostpayCheckoutTest`：按批次只建一张、换机器接着收、两台同时结只有一张、收清后不能再收；`FoodPrintServiceTest#takeawayCheckoutReceiptSaysPickupInsteadOfATable` |
| AC5 | `DiningPostpayCheckoutTest#unpaidFoodIsHandedOverOnlyWithAftersaleRightAndAReason`、`#aJustPaidTakeawayIsHandedOverWithoutWaitingForThePaymentNotice`；`FoodTakeawayPostpayNativeIT` |
| 同时操作 | `DiningPostpayCheckoutTest#collectingAndReleasingAtTheSameTimeOnlyOneWins`、`#writingOffAndReleasingAtTheSameTimeOnlyOneWins`、`#aRefusedHandoverLeavesNoReleaseBehind` |
| 收清后退菜 | `PaidReturnRefundTest#collectedTakeawayRefundsOnePortionThenTheRest`、`#shortageOnACollectedTakeawayAsksForTheRefund`、`#refundMadeElsewhereOnACollectedTakeawayIsTiedToItsBatch` |
| AC6 | `DiningPostpayCheckoutTest#oneJudgementTellsTheDayCloseWhichTakeawaysAreUnpaid`、`DiningPostpayCheckoutTest#unpaidTakeawaysStayListedUntilCollected`、`#writingOffRecordsWhoWhenWhyAndHowMuch`；`BusinessCloseEvidenceTest#unpaidTakeawayIsReceivableUntilWrittenOffOrCollected`；`FoodTakeawayPostpayNativeIT` |
| 作废后停菜、放库存 | `PaidReturnRefundTest#writingOffATakeawayStopsWhatTheKitchenHasNotStarted`、`#writingOffATakeawayLeavesWhatIsBeingCookedToTheStaff`、`#writingOffATakeawayNeverStopsCookedOrHandedOverFood`、`#writtenOffTakeawayIsStoppedLaterWhenTheKitchenWasDown`、`#stockOfAWrittenOffTakeawayIsGivenBackLaterWhenInventoryWasDown`、`#stopWithdrawnByTheStaffIsNotTriedAgain`；`FoodTakeawayPostpayNativeIT#writingOffAPickupStopsTheDishNotYetStarted`、`#writingOffAfterReturningADishGivesBackOnlyTheRest` |
| 退过菜再交餐（X53） | `DiningPickupVerificationServiceTest`；`FoodPartialPickupNativeIT`（有用料清单：先付、收款前退、收款后退、缺货停做）、`FoodPlatformStockPostpayNativeIT#takeawayWithOneDishReturnedIsStillPickedUp`（不记库存：先付、后付） |
| 点菜单付款状态、报表成交（X54） | `DiningPostpayCheckoutTest#aTakeawayAnswersWhetherItWasCollectedOrWrittenOff`；`FoodTakeawayPostpayNativeIT#checkoutCollectsThePickupAndTheCodeHandsItOver`、`#aWrittenOffPickupCanNoLongerBeCollected`、`#aPickupReturnedInFullIsNoLongerUnpaid` |

**零售放行后已验**（X7、X10）：建收款单、收清、点菜单记为已付、凭取餐码取走，见
`FoodTakeawayPostpayNativeIT#checkoutCollectsThePickupAndTheCodeHandsItOver`。

**还没验**
- 扫码、刷卡收外带收款单；真机。
- 营业额只算收款单，是零售那边的做法（见[零售-餐饮外带收款与取餐码](零售-餐饮外带收款与取餐码.md)）。整链核对了零售给经营报表的成交额，没有跑报表页面。
- 单独部署餐饮服务时的内部接口只编译过，没跑过。
