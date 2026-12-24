# TDD-美业隔天没收尾的单

状态：已实现、已合入，没部署
关联：[美业-任务清单](美业-任务清单.md) 6.9、6.12、[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q24、Q26、节点 N917、场景 S51
创建：2026-12-24 · 最后更新：2026-12-24

昨天没签到、没收款、没做完、没关单的单一直挂着，看板只读今天起三天，店里找不到。加一个只读查询把它们列出来，Pocket「待處理」多一组，点进去照原来的办法了结。其中签到后没开单的原来没有办法了结，改成允许商家取消（6.12，用户 2026-12-24 定）。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 四种没收尾的都列得出，一笔预约只属于一种 | §2 分组 |
| AC2 | 「隔天」按门店当地时区算；跨零点的预约，计划还没结束就不列 | §2 隔天 |
| AC3 | 新的在前，分页；一页多少行，行业库查询次数都一样 | §2 接口 |
| AC4 | 要有查看预约的权限，只看得到本店的 | `AppointmentAccess#merchant`、`BookingStoreScope` |
| AC5 | 查询不改任何单的状态；了结之后自己消失 | 每次现查，不存 |
| AC6 | 四种隔天都有办法了结 | §1、§3 |
| AC7 | Pocket「待處理」多一组，点进 B02 或 B04；同一张单不和别的组重复 | §2 Pocket |
| AC8 | 旧后端没有这个接口，「待處理」照样能看 | §2 Pocket |
| AC9 | 商家能取消已到店、没开服务单的预约，当天、隔天都行；开了单的、顾客自己取消的、记爽约的照旧拒绝 | §3 |
| AC10 | 取消后时段能再约；报表仍算来过，不算取消；重复提交只取消一次 | §3 |
| AC11 | 取消和开单同时发生，只成一个 | §3 |
| AC12 | Pocket B04 能取消；没有预约管理权限的看不到；旧后端拒绝时说清楚没有取消 | §3 Pocket |

## §1 现状：每一种隔天能不能了结

| 种类 | 现在能不能 | 依据 |
|---|---|---|
| 没签到 | 能。记爽约或取消；签到不行，过了结束时间会要求改约 | `recordNoShow` 只要求过了开始时间。取消会通知顾客，爽约不会 |
| 签到后没开单 | 能，商家取消（§3，6.12 之前不能） | 开单要在预约结束之前（`WorkOrderCoordinator`）；爽约只收「已确认」的 |
| 开了单没收款、没做完 | 能。没开工的可以撤单，已付的可以接着做或退款，做了一半的完工或提前结束 | 撤单没有时间限制；开工只拦太早 |
| 做完没关单 | 能。直接关单；还有没收款的商品，先收款或移除 | `closeWorkOrder` 不看时间 |

## §2 方案

**隔天**：开始时间早于门店当地今天零点，**并且**计划结束时间已过。只看开始时间的话，昨晚 23:30 到今天 00:30 的预约，一过零点就会被当成没收尾；只看结束时间的话，今天还在处理的也会混进来。往前不设限：设了，更早的又会找不到。

**分组**（只查预约表，状态在 `CONFIRMED`、`ARRIVED`、`IN_SERVICE` 里的）：

| `kind` | 条件 |
|---|---|
| `NOT_ARRIVED` | 预约 `CONFIRMED` |
| `NOT_OPENED` | 预约 `ARRIVED`，没有服务单 |
| `NOT_FINISHED` | 有服务单，还没 `FINISHED`。没收款、没开工、做了一半都在这里，付没付看 `paymentState` |
| `NOT_CLOSED` | 服务单 `FINISHED` |

预约要到关单才变 `COMPLETED`，所以做完没关单的预约仍是 `IN_SERVICE`，一个条件就能查全。

**接口**：`GET /biz/x/beauty/stale-appointment/list?page=1&size=20` → `PageData<StaleAppointmentVO>`，`size` 最多 100，按开始时间新的在前。每行是 `kind` 加现有的 `AppointmentSummaryVO`（顾客、项目、技师、服务单、付款状态都在里面），App 不用逐行再查。权限沿用看预约（`BOOKING_VIEW` 或 `BOOKING_MANAGE`）；没有看顾客权限的，不给顾客资料。

库表、索引、权限码、词条、配置：无变更。查询走现有的 `idx_bty_appointment_1`（店、开始时间、状态）。

| 动作 | 路径 |
|---|---|
| 新增 | `beauty-api`：`StaleAppointmentService`、`StaleAppointmentVO` |
| 新增 | `beauty-core`：`StaleAppointmentServiceImpl`；`BeautySourceConfiguration` 登记 |
| 新增 | `beauty-web`：`BizStaleAppointmentController` |
| 修改 | Pocket `feature/beauty`：`TradeExceptions`、`BeautyControllers`、`HomeScreens`、`BeautyData`、`RemoteBeauty` |

**Pocket**

- B26 多一组「隔天沒收尾」，按上面四种分小组，各一句怎么了结。有服务单的点进 B02，没有的点进 B04。
- 不重复：收退款异常、受影响的预约、接待异常里已有同一笔的，这一组不列；那边处理完、单还没了结，它会再出现。B10 的笔数用同一个算法。
- 一次读最新 100 笔，还有更早的就写明，处理掉一些后会补上来。
- 后端回「没有这个接口」：当作没有这一组。回业务码 10500 时分不出是旧后端还是真的出错：B26 其他组照常显示，加一句「有一部分暫時讀不到」；B10 不提示，免得旧后端一直挂着。

**不做**：自动改状态、推送提醒、跨店汇总。

## §3 签到后没开单的，商家可以取消（6.12）

端点、权限（`BOOKING_MANAGE`）、请求与返回都不变，库表不动。变的是哪些状态收：

| 谁 | 预约状态 | 原来 | 现在 |
|---|---|---|---|
| 商家取消 | `ARRIVED`，没有服务单 | 10409 | 取消，不看时段过没过 |
| 商家取消 | `ARRIVED`，有服务单 | 10409，没有原因 | 10409 `WORK_ORDER_OPENED`，走撤单 |
| 商家取消 | `IN_SERVICE` 及以后 | 10409 | 不变 |
| 顾客自己取消、记爽约 | `ARRIVED` | 10409 | 不变 |

商家看预约详情时，`availableActions` 对这种预约回 `["CANCEL"]`（原来是空的）。

**只能成一个**：判断放在 `AppointmentPreparation#requireChangeable`，取消落地的事务里锁住预约之后调用；认领修订的 SQL（`ROOT_OPEN`）再带一次同样的条件。开单把服务单号写到预约上，也要锁同一行、核对同一个版本，所以后到的那个一定看到前一个的结果而被拒。服务单号先写上、服务单还没建完就断了的，也算已开单，走原来的恢复。

**付款**：取消未付款的门店订单在锁预约之前、另一个系统里做。以前已到店的预约来取消，会先把顾客没付的那张单取消掉，再回冲突；现在先看状态，做不成的不去动它。剩下一种：看完状态、锁住之前正好有人开了单，未付的单已经取消，服务单照常开成，到柜台结账时重新建单，不会少收。

其余照现有取消，没有另写：

| 事情 | 怎么处理 |
|---|---|
| 时段 | 整笔放掉，同一技师同一时间能再约 |
| 顾客 | 收到「預約已取消」和时间、项目，与取消没到店的一样；原来派到的技师收到「這個預約不用你做了」。现场开单的，两边都不通知；修正（6.15）之前建的现场单来源仍是 `STAFF`，取消时照旧会发 |
| 线上没付的 | 门店订单一起取消；正在付款的先拒绝，回 `PAYMENT_IN_PROGRESS` |
| 线上付过的 | 不自动退。进「待處理」的「收了款沒用上」，由店里退款 |
| 免费补做 | 售后回到可以重排，再排一次 |
| 没了结的接待异常 | 不跟着了结，仍在「待處理」，店里选「已取消」了结。与取消没到店的预约一样 |
| 操作纪录 | 「代客取消預約」，带原因 |
| 重复提交 | 同一个键回第一次的结果；换了键，版本已变，回冲突 |
| 报表 | 签到时间留着，算到店、不算取消（`reportStatusCounts` 原有规则）。热门项目不计，与到店后撤单一致 |

**Pocket**

- B04 已到店没开单的，底部是「取消預約」和「開始服務」。确认框沿用原来的；原因也沿用，固定送「櫃台取消」。整页要预约管理权限，没有的进不来。
- 接待异常的处理也多了「取消預約」，去掉「先開始服務，再取消服務單」那句。
- 旧后端只回 10409、不带原因。这时重读预约：还是已到店，就说「沒有取消，預約還在。門店系統更新後，才能取消已簽到的預約」；已经变了，就是刚被别人处理过，照一般的冲突说。

| 动作 | 路径 |
|---|---|
| 修改 | `beauty-core`：`AppointmentPreparation`、`AppointmentServiceImpl`、`BeautyMappers`（`ROOT_OPEN`） |
| 修改 | Pocket `feature/beauty`：`AppointmentScreens`、`BeautyControllers`、`BeautyData`、`ReceptionScreens`、四种语言的词条 |

## §5 对账三 · 实现 → 需求（测试）

后端 `StaleAppointmentIT` 连本机 MySQL，门店在台北；Pocket 是单元测试与界面测试。

| AC | 测试 |
|---|---|
| AC1、AC5 | `eachUnfinishedStepIsItsOwnKind`：一笔从没签到走到关单，四种依次出现，关单后消失；`onlyOpenOnesOfThisStoreNewestFirst`：已了结的不列 |
| AC2 | `dayTurnsAtStoreMidnightAndCrossMidnightWaitsForItsEnd`：当地零点前后一分钟、UTC 零点、跨零点的计划结束前后 |
| AC3 | `onlyOpenOnesOfThisStoreNewestFirst`：排序、分页，一页一行与三行查询次数相同，400 天前的也列 |
| AC4 | 同上（别的店、没有权限）；`BeautyNoIdPathTest#stale_appointments_are_paged_for_the_current_store` |
| AC6 | `neglectedOnesCanBeSettledTheUsualWay`：记爽约、撤单；隔天开工、完工、关单在 `eachUnfinishedStepIsItsOwnKind`；签到后没开单的见 AC9 |
| AC7 | Pocket `RemoteBeautyTest#staleVisitsAreRead`、`ReceptionUiTest#staleVisitsAreGroupedAndOpen`、`ScheduleExceptionsTest#staleVisitListedElsewhereIsNotRepeated` |
| AC8 | Pocket `ScheduleExceptionsTest#missingStaleEndpointDoesNotBlockTheOthers`、`RemoteBeautyTest#staleVisitsAreRead` |
| AC9、AC10 | `StaleAppointmentIT#arrivedWithoutWorkOrderIsSettledByCancelling`：过了时段，开单、爽约、顾客取消被拒，商家取消成功并从列表消失，同键重放、换键再送、操作纪录一笔、接待异常另外了结；`#cancelledAfterArrivalFreesTheSlotAndStillCountsAsVisited`：当天取消、同一时间再约、报表算到店；`#openedIsRefusedAndMoneyFollowsTheUsualCancellation`：开了单的拒绝且不动未付的单、未付的一起取消、付过的进待办；`RedoAppointmentIT#oneRedoAtATime`：补做能重排 |
| AC11 | `StaleAppointmentIT#cancellingAndOpeningTogetherOnlyOneWins`：两边都停在同一把锁上再放开，正好一个成功，服务单数与预约状态对得上 |
| §3 取消时的通知 | `StaleAppointmentIT#cancellingAfterArrivalNotifiesTheCustomerOnce`（6.15 补）：预约过的，顾客与原来派到的技师各收一条，重复提交不再发；`#walkInsGetNoAppointmentNotices`：现场开单只在开好单时告诉技师，单没开成就取消，谁都不通知；`WalkInRecoveryIT#walkInSourceSurvivesRetryAndRecovery`：断线重试、恢复补建的，来源也是 `WALK_IN` |
| AC12 | Pocket `ReceptionUiTest#arrivedAppointmentShowsCancelByPermission`、`BeautyControllersTest#arrivedAppointmentCanBeCancelled`、`#arrivedCancellationSucceeds` |

结果（2026-12-24，本机，合上 ai-shop v2 `58866da127`、Pocket main `640fd32c` 之后）：

- 后端：`StaleAppointmentIT` 8、`RedoAppointmentIT` 4、`ReceptionBusinessIT` 22、`AppointmentBusinessIT` 24、`AppointmentRevisionPersistenceIT` 6、`CustomerBookingIT` 8、`TradeExceptionIT` 10、`StoreSaleCheckoutIT` 49、`StuckCheckoutIT` 12、`WorkOrderItemIT` 19、`CoreFlowIT` 15、`ScheduleExceptionIT` 20、`SchedulingReportIT` 4、`DayOverviewIT` 4、`BeautyNoIdPathTest` 30、`BeautyBookingRoutesTest` 1、`BeautySourceWiringTest` 1 条全过；`ArchitectureTest` 36 条里 35 条过、1 条本来就跳过。
- Pocket：`BeautyControllersTest` 69、`ReceptionUiTest` 60、`RemoteBeautyTest` 91、`CoreFlowBatchFiveTest` 27、`ScheduleExceptionsTest` 12、`ResubmitTest` 11、`BeautyReasonTextTest` 5 条全过；`ApiCatalogCheckTest` 通过。360dp 宽的截图看过。
- 先红：放宽之前，取消成功、放时段与报表、付款这三条后端用例都失败；并发那条放宽前就过（那时总是开单成功），只在放宽之后才有意义。Pocket 三条新用例加改过的两条都先失败。
- **没有验证**：没接真后端、没上真机；没在大数据量下量过耗时；付过款再隔天退款、提前结束，是读代码得出的，没有专门的用例；旧后端的拒绝是照它的返回模拟的。

## §6 对账二 · 设计 → 实现

契约与设计一致。Pocket 的模型与列表放在新文件 `StaleVisits.kt`，原有文件只各加几行，少和别的分支冲突；已合上操作紀錄页（`640fd32c`）。没做 `beauty-channel`、`beauty-server` 的远程实现，同类门店接口都没有。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-24 | 建档 | 任务 6.9 |
| 2026-12-24 | 实现；§5、§6 按结果填写 | — |
| 2026-12-24 | 补取消通知的用例；现场开单原来会误发预约通知（建预约时来源没写成 `WALK_IN`），已修 | 任务 6.15 |
| 2026-12-24 | §1 的提案改成 §3 并实现：允许商家取消已到店、没开单的预约 | 用户定，任务 6.12 |
