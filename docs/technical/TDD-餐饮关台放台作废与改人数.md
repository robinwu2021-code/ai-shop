# TDD-餐饮关台、放台、作废与改人数（B1.1–B1.3）

状态：已实现，未部署；§3 已实现（2026-12-26），未部署
关联需求：餐饮任务清单 B1.1、B1.2、B1.3（T34）；场景 SF-05 第 5 步、SF-11 第 1–4 步
创建：2026-12-23

档位：1 · 依据：上列清单 · 产出：本文件（动了一个新接口、几个字段）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 先吃后付的桌，菜全退光或整批撤光后能取消开台；桌台回到待清，占用历史原因 `CLEARED` | `clearCheck` 改为按「还有没有没收的钱」判断 |
| AC2 | 空购物车不挡取消开台；车里还有没送厨的菜、正在提交的车仍然挡 | `CheckMapper#cartFacts` |
| AC3 | 还有应收、收过钱、有批次没落定、有退菜没批完的桌，取消开台照旧被拒 | `DiningPostpayCheckout#outstanding` |
| AC9 | 厨房还有没上完、没退完的菜时不能取消开台、不能放台，菜全部赠送、单子刚受理还没进厨房也一样（用户 2026-12-24 定） | `UnfinishedDishes`，取消开台、放台、付清后转待清共用 |
| AC4 | 退菜批完的桌能放台；退菜还没定案的不能 | 放台检查放过 `APPROVED`、`CANCELLED` |
| AC5 | 放台后的帐单能作废，留原因、操作人；没收的金额一起记下来 | 新接口 `check/cancel` |
| AC6 | 有欠款时必须明说「按坏帐作废」才作废；没有权限的人不能作废 | `writeOff`；`biz:aftersale` |
| AC7 | 开台后、下单后都能改人数；有菜或购物车占着的座位不能删、不能改名 | `saveSeats` 不再看有没有单 |
| AC8 | 放台后没结的帐单，能看到放台前的桌、放台时间、原因和现在欠多少 | `CheckVO` 加字段；`DiningPostpayCheckout#outstandings` |
| AC10 | 取消开台被没落定的点菜挡住时，先补查一次；仍不行就说明原因（2026-12-26，X93） | §3 |
| AC11 | App 能看出桌上有没落定的点菜，不会写成「还没点菜」 | `CheckVO#orderUnsettled` |

## §1 对着代码核实的断点

| 清单说的 | 核实 |
|---|---|
| 有过批次就不能取消开台 | 属实。`CheckServiceImpl#noTradeFacts` 只数条数，不看状态。已取消的批次、已取消的结帐、已批准的退菜都算 |
| 结帐因没有应收被拒 | 属实。`DiningPostpayCheckout#freeze` 末尾。这条不改：应收为零没有东西可收，走取消开台 |
| 空购物车挡取消开台 | 属实。清单写的 `CheckMapper#tradeFacts` 在换行业库时已改名 `orderFacts`，问题还在 |
| 退过菜不能放台 | 属实。退菜批准后停在 `APPROVED`，没有代码写 `CLOSED` |
| 放台后的帐单没有作废入口 | 属实。但**可以结帐**：发起结帐只看帐单开着，不看是否放台，客人回来付钱照样能收 |
| 改人数只放过先付 | 属实。先付开的台下单后也不能改，一起放开 |

## §2 方案

### 契约变更

**新接口** `POST /biz/x/food/check/cancel`，权限 `biz:aftersale`（和批准退菜同一个；服务员角色没有），要 `Idempotency-Key`

- 请求：`checkNo`；`version`；`reason`（必填，最多 255 字）；`writeOff`（默认假，有欠款时必须为真）
- 返回：`checkNo`、`version`、`operationNo`、`unpaidMinor`、`currency`（没有欠款时 `unpaidMinor` 为 0、`currency` 可空）
- 只收已放台、还开着的帐单。还在用餐的回 10409：没点菜或全退光走 `check/clear`，否则先放台
- 有欠款而 `writeOff` 为假、版本不符、正在结帐、收过钱、批次没落定：10409；退菜没批完：`FOOD_RETURN_PENDING`
- 路径用 `cancel`：命名规则里作废的标准词是它，`void` 是禁用词

**操作记录** `check/action/list` 每行多两个可空字段 `unpaidMinor`、`currency`，只有作废那一行有值。

**帐单** `check/list`、`check/get` 的帐单多几个字段，只在已放台、还没结（`serviceState=RELEASED` 且 `status` 为 `OPEN`、`SETTLING`）时有，
其他状态不出现：

| 字段 | 说明 | 取自 |
|---|---|---|
| `releasedTableNos` | 放台前的桌，拼桌全给；早先换走的不算 | 占用历史 |
| `releasedAt` | 放台时间 | 操作记录 `CHECK_SERVICE_RELEASE`，放过两次取第一次 |
| `releaseReason` | 放台原因 | 同上 |
| `owedMinor` | 现在欠多少，与结帐同一口径、已取整；0 是不欠 | `outstandings` |
| `owedCurrency` | 币种；不欠时没有 | 同上 |

`owedMinor` 没有，是现在说不清（退菜没批完、批次没落定、零售读不到），端上要显示「待核对」，不能当成不欠。
正在收款的，是那张门店订单还没收的，优惠已算好。旧的 GET 路径也会带这几个字段。
餐饮自己的表几张帐单一次查好；有零售订单的批次零售没有批量读，仍逐批问，零售不通时问到第一次失败就停。

**库表**：不加列。欠款写在 `fnb_operation_receipt.result_json`，与帐单作废同一个事务。
权限码、配置项：无新增。i18n：`err.food.dishes_unfinished`（2026-12-24 加）。

### 「还有没有没收的钱」

`DiningPostpayCheckout#outstanding` 在事务外读，和结帐用同一套应收口径：

1. 范围：只算现在归这张帐单的菜，移走的不算（[TDD-餐饮拆菜移批后的结帐](TDD-餐饮拆菜移批后的结帐.md)）。菜都移走的桌可以取消开台。
2. `CANCELLED`、`FAILED` 的批次不算钱；其他没到 `ACCEPTED` 的一律拒绝；先付批次一律拒绝。
3. 有零售订单的批次取零售应收（扣过退菜，含服务费等批次级费用）；没有的取批次行减已批退菜。单独付清过的拒绝。
4. 有退菜没定案、有没取消的结帐单，拒绝。

取消开台要求合计为零，并且厨房每个任务都上了或退了（`UnfinishedDishes`，赠送的菜也算）；
没做完的回 `FOOD_DISHES_UNFINISHED`（80146，「这桌还有没上完或没退完的菜，请先上菜或退菜。」），只退其中几张桌时也一样。

放台、付清后转待清用的是同一个判断（[TDD-餐饮付清后等菜上完再清台](TDD-餐饮付清后等菜上完再清台.md) §1），放台被拒也回 80146：

- 批次已受理、还没有厨房任务的，算没做完（X50）。从受理到进厨房通常很短，厨房投递失败时会拖长；这段时间放了台，菜照样会进厨房，却没有桌了。
- 整道已退的、店员已把「没进厨房」处理成退菜或已用别的方式送厨的，不算。
- 被拒、已取消的批次没有菜要做，不算；放台时还有批次没落定，照旧回 10409。
- 一道菜分给几桌的，自己那几份都退了就不算，不必等别桌那几份做完（放台原来要等整道）。

**放台途中又送来一批菜**：靠帐单那一行排队，不锁菜品行。放台先锁帐单行再读批次和菜；送单先提交「准备中」的批次，再锁同一行问帐单还收不收（`admitPlacement`）。
批次先提交的，放台数得到，回 10409；放台先锁到的，那批被拒并作废，不进厨房。退菜、移菜也都先锁帐单行。
菜品行原来那把锁什么都没防住，已去掉：等到锁也只是把菜列出来，不会因此拒绝。
取消开台在锁帐单之前先判断一次，锁住之后再判断一次，同样不需要锁菜品行；只退其中几张桌时不关帐单，不涉及。

返回值带一份「当时的批次、退菜状态」；帐单行锁住之后再比一次，变了就拒绝。
零售应收在锁外读，不在餐饮事务里调零售。

全退光但还有服务费的桌，应收不为零，走结帐收掉，不能取消开台。

### 顺序与补偿

| 动作 | 先（帐单，行业库一个事务） | 后（可重复） | 没做成谁补 |
|---|---|---|---|
| 取消开台 | 帐单 `VOIDED`、服务 `RELEASED`、操作记录、事件 | 结束占用 `CLEARED`、桌台待清；关空车 | 同键重试；`food-table-recovery` 结束占用 |
| 作废 | 帐单 `VOIDED`、操作记录带欠款、事件 | 结束还没结束的占用 `RELEASED`；关空车 | 同上 |

占用在放台时已结束，作废一般不再动桌台；桌子可能已经坐了下一桌客人，只按这张帐单的占用处理。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-core/…/impl/CheckServiceImpl` | 三项主体 |
| 修改 | `food-core/…/impl/DiningPostpayCheckout` | `outstanding`、`facts` |
| 修改 | `food-core/…/mapper/FoodMappers`、`FoodBusinessOperationsMapper` | 购物车、座位、退菜判断 |
| 修改 | `food-api/…/CheckService`、`CheckInternalApi`、`CheckCommands`、`ActionLogVO` | 契约 |
| 新增 | `food-api/…/dto/{CancelCheckReq,CheckCancelVO}` | 契约 |
| 修改 | `food-web/…/BizCheckController`、`RemoteCheckService`、`food-server/…/InternalCheckController` | 接口与独立部署 |

### 不做

- 作废不动零售那边的待付订单，欠款在零售仍是待付；怎么收尾由 B2 定。
- 改人数不重算已送厨批次里冻结的茶位费，只影响之后送的批次。
- 单独付清过的老批次（旧的整桌当面收款）留下的帐单仍关不掉：它收过钱，不能作废成没发生。

## §3 取消开台说明原因、先补查（2026-12-26，丙25）

档位：1 · 依据：餐饮任务清单丙25（X93） · 产出：本节（动了 `check/clear` 的返回与帐单字段）

### 契约（只加不减）

**`check/clear` 被拒**：错误码仍是 10409，`data.reason` 说明原因。`FOOD_RETURN_PENDING`、`FOOD_DISHES_UNFINISHED` 不变。

| `data.reason` | 意思 |
|---|---|
| `ORDER_UNSETTLED` | 有点菜还不知道送成没有，补查过也没结果；或正在送单 |
| `ORDERED` | 已经有菜、还有钱没收；先付的桌点过菜 |
| `CART_NOT_EMPTY` | 购物车里还有没送的菜 |
| `CHECKOUT` | 正在结帐，或收过钱 |
| `CHECK_CHANGED` | 版本变了，或判断途中桌上的菜变了：刷新再来 |
| `CHECK_CLOSED` | 帐单已结束或已放台 |
| `FEES_UNKNOWN` | 不欠菜钱，但整桌附加费算不出来 |
| `SERVICE_ACTIVE` | 放题还没结束 |
| `TABLE_OPERATING` | 换桌、并桌还没做完 |

一次只回最先碰到的一个。没有 `reason` 的 10409 照旧当普通冲突（数据库并发、零售数据对不上）。以后可能加新的，不认得的也当普通冲突。
作废 `check/cancel` 与取消开台用同一段欠款判断，被拒时可能带 `CHECKOUT`、`ORDERED`、`ORDER_UNSETTLED`。

**帐单**多一个可空字段 `orderUnsettled`：`true` 表示桌上有没落定的点菜，没有就不出现。`check/list`、`check/get`（含旧的 GET 路径）带，当页一次查完。
`check/line/list` 只列已有的菜，看不到这种点菜，所以不能只凭它是空的就写「还没点菜」。

库表、权限码、配置项、i18n：无新增。独立部署的转发不带 `data`，仍只显示普通冲突。

### 补查

1. 先比帐单状态、版本，不对就直接回，不问零售。
2. 有 `PREPARED`、`PLACING`、`UNKNOWN`、`CANCEL_PENDING` 的后付批次，逐批走日结「再查一次」的 `CarryRecheck`（同一份租约、同一个恢复入口）。
   这时没有事务、没有桌台锁。
3. **一桌合计最多等 5 秒**。等不到就先回，那次查询在后台照样做完；十秒内刚有人查过的不重复查。
4. 补查失败不报别的错，重新读状态照常判断。

刚送出三分钟内、零售还没有这张单的，不判失败（请求可能还在路上），仍回 `ORDER_UNSETTLED`。

**没送成的车不挡**：批次落定成失败后，车会带着菜重开，方便重送。取消开台时这辆车没人动过就不算，随帐单一起关掉；
有人改过就是新点的菜，回 `CART_NOT_EMPTY`。判据：同一辆车有 `FAILED`、`CANCELLED` 的后付批次，车最后由 `SYSTEM` 改，版本最多比送出那次多一。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `food-core/…/support/{ClearRefusal,UnsettledOrders}` | 原因；补查与列表标记 |
| 修改 | `food-core/…/support/CarryRecheck` | 可以指定这次最多等多久 |
| 修改 | `food-core/…/support/DiningPostpayCheckout` | 欠款说不清时带原因 |
| 修改 | `food-core/…/impl/CheckServiceImpl`、`mapper/FoodMappers`、`config/FoodAutoConfiguration` | 主体与接线 |
| 修改 | `food-api/…/dto/CheckVO`、`docs/api/food/DTO字段字典.md`、`pocket-contract-shape.txt` | 契约 |

## §5 验证

| AC | 测试 |
|---|---|
| AC1 | `CheckClosingTest#aTableWhoseDishesWereAllReturnedCanBeClosed`；真零售 `FoodPostpayFlowNativeIT#tableWithEveryDishReturnedCanBeCleared`（桌台待清、占用原因 `CLEARED`、不留结帐单） |
| AC2 | `CheckClosingTest#onlyCartsWithSomethingInThemBlockClosing`、`CheckServiceTest#unknownDraftStatusIsNotProofOfNoWork` |
| AC3 | `CheckClosingTest#moneyOrUnsettledWorkKeepsTheTableOpen`、`#aBatchMovedInCountsAsMoneyOwed`、`#aBatchAcceptedWhileReadingTheBillStopsTheClose` |
| AC9 | `CheckClosingTest#dishesTheKitchenHasNotFinishedKeepTheTableOpen`、`#dishesNotYetSentToTheKitchenKeepTheTableOpen`；`OrderOperationsAcceptanceTest#serviceReleaseWaitsForTheKitchen`；整链 `FoodReleaseGapNativeIT`（含放台与送单同时发生的两种先后）；真零售 `FoodPostpayFlowNativeIT#aTableOfGiftsIsClearedOnlyAfterTheKitchenIsDone` |
| AC4 | `OrderOperationsAcceptanceTest#serviceReleaseAcceptsSettledReturnsAndRefusesOpenOnes` |
| AC5 | `CheckClosingTest#writingOffAReleasedCheckKeepsTheUnpaidAmount`、`#aReleasedCheckOwingNothingIsCancelledWithoutWriteOff` |
| AC6 | 同上、`#writeOffNeverCoversMoneyTakenOrAnOpenReturn`、`CheckApiTest#cancellingACheckNeedsTheAftersalePermissionAndAReason` |
| AC7 | `CheckServiceTest#listAndDetailAreScopedAndSeatsKeepStableIdentity`、`#tradeFactsAndDraftsBlockClearWithoutMutatingHistory`；真零售 `FoodPostpayFlowNativeIT#partySizeChangesBeforeAndAfterOrderingWithoutTouchingTheBill`（超过桌台容量、正在收款时拒绝） |
| AC8 | `CheckClosingTest#aReleasedUnpaidCheckTellsWhereWhenWhyAndHowMuch`、`#severalReleasedChecksAreEachChargedTheirOwnDishes`、`FoodPostpayFlowNativeIT#releasedTableWithMoneyOwedIsWrittenOffWithTheAmount` |
| AC10 | `CheckClosingTest#clearingSettlesAnOrderThatNeverReachedTheStore`、`#clearingFindsTheOrderWasPlaced`、`#anOrderStillUnclearKeepsTheTableOpenAndSaysSo`、`#aChangedCheckIsToldApartFromAnUnsettledOrder`、`#everyOtherRefusalSaysWhy`；真零售 `FoodUnsettledClearNativeIT` |
| AC11 | `CheckClosingTest#aTableWithAnUnsettledOrderIsMarked`；真零售 `FoodUnsettledClearNativeIT` |

§3（2026-12-26，MySQL 9.7）：`CheckClosingTest` 20、`CheckServiceTest` 51 等单测与守门类 216 条，`DiningPostpayCheckoutTest`（H2）104 条，
真零售单库整链 `FoodUnsettledClearNativeIT` 3、`FoodPostpayFlowNativeIT` 20、`FoodPostpaySceneNativeIT` 7，全过。

`CheckServiceTest`、`CheckClosingTest` 在 H2 和 MySQL 9.7 上都跑过。独立部署的转发见 `RemoteCheckServiceTest`、`InternalCheckApiTest`；
独立部署时「退菜没批完」在商城侧只显示为普通冲突。

连真零售的整链只跑过单库（真 MySQL），AC2、AC3 仍只有单测。没有验证：行业库与交易库分开的真库用例没跑通
（`FoodCrossDomainDatabaseTest` 的建表还停在点餐表换库之前）；Pocket 没有作废入口，也没在机器上试过。
