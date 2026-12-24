# TDD-美业隔天没收尾的单

状态：已实现，没合入、没部署
关联：[美业-任务清单](美业-任务清单.md) 6.9、[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q24、Q26、节点 N917、场景 S51
创建：2026-12-24 · 最后更新：2026-12-24

昨天没签到、没收款、没做完、没关单的单一直挂着，看板只读今天起三天，店里找不到。加一个只读查询把它们列出来，Pocket「待處理」多一组，点进去照原来的办法了结。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 四种没收尾的都列得出，一笔预约只属于一种 | §2 分组 |
| AC2 | 「隔天」按门店当地时区算；跨零点的预约，计划还没结束就不列 | §2 隔天 |
| AC3 | 新的在前，分页；一页多少行，行业库查询次数都一样 | §2 接口 |
| AC4 | 要有查看预约的权限，只看得到本店的 | `AppointmentAccess#merchant`、`BookingStoreScope` |
| AC5 | 不改任何单的状态；了结之后自己消失 | 每次现查，不存 |
| AC6 | 能照现有办法隔天了结的，确实做得到；做不到的写明 | §1 |
| AC7 | Pocket「待處理」多一组，点进 B02 或 B04；同一张单不和别的组重复 | §2 Pocket |
| AC8 | 旧后端没有这个接口，「待處理」照样能看 | §2 Pocket |

## §1 现状：每一种隔天能不能了结

| 种类 | 现在能不能 | 依据 |
|---|---|---|
| 没签到 | 能。记爽约或取消；签到不行，过了结束时间会要求改约 | `recordNoShow` 只要求过了开始时间。取消会通知顾客，爽约不会 |
| **签到后没开单** | **Pocket 上不能** | 开单要在预约结束之前（`WorkOrderCoordinator`）；取消、爽约只收「已确认」的（`AppointmentPreparation`）。后端只剩一条路：换到此刻开单再撤单，技师此刻得有空，Pocket 也没有入口 |
| 开了单没收款、没做完 | 能。没开工的可以撤单，已付的可以接着做或退款，做了一半的完工或提前结束 | 撤单没有时间限制；开工只拦太早 |
| 做完没关单 | 能。直接关单；还有没收款的商品，先收款或移除 | `closeWorkOrder` 不看时间 |

**提案（没做，要用户定，任务 6.12）**：已到店、没开单的预约，允许商家取消，B04 随之显示「取消預約」。时段照取消的规则放掉，报表仍算来过，与到店后撤单一致。只放宽一个状态判断，不动库表。这条不做，列表照样列得出这种单，只是点进去了结不了，文案会照实说。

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

## §5 对账三 · 实现 → 需求（测试）

后端 `StaleAppointmentIT` 连本机 MySQL，门店在台北；Pocket 是单元测试与界面测试。

| AC | 测试 |
|---|---|
| AC1、AC5 | `eachUnfinishedStepIsItsOwnKind`：一笔从没签到走到关单，四种依次出现，关单后消失；`onlyOpenOnesOfThisStoreNewestFirst`：已了结的不列 |
| AC2 | `dayTurnsAtStoreMidnightAndCrossMidnightWaitsForItsEnd`：当地零点前后一分钟、UTC 零点、跨零点的计划结束前后 |
| AC3 | `onlyOpenOnesOfThisStoreNewestFirst`：排序、分页，一页一行与三行查询次数相同，400 天前的也列 |
| AC4 | 同上（别的店、没有权限）；`BeautyNoIdPathTest#stale_appointments_are_paged_for_the_current_store` |
| AC6 | `neglectedOnesCanBeSettledTheUsualWay`：记爽约、撤单；隔天开工、完工、关单在 `eachUnfinishedStepIsItsOwnKind`；`arrivedWithoutWorkOrderCannotBeSettledYet`：开单、取消、爽约都被拒 |
| AC7 | Pocket `RemoteBeautyTest#staleVisitsAreRead`、`ReceptionUiTest#staleVisitsAreGroupedAndOpen`、`ScheduleExceptionsTest#staleVisitListedElsewhereIsNotRepeated` |
| AC8 | Pocket `ScheduleExceptionsTest#missingStaleEndpointDoesNotBlockTheOthers`、`RemoteBeautyTest#staleVisitsAreRead` |

结果（2026-12-24，本机）：

- 后端：`StaleAppointmentIT` 5、`DayOverviewIT` 4、`BeautyNoIdPathTest` 30、`BeautyBookingRoutesTest` 1 条全过；`BeautySourceWiringTest` 通过；`ArchitectureTest` 36 条里 35 条过、1 条本来就跳过。实现之前 `StaleAppointmentIT` 5 条全失败。
- Pocket：`RemoteBeautyTest` 91、`ReceptionUiTest` 59、`CoreFlowBatchFiveTest` 27、`ScheduleExceptionsTest` 12 条全过；`ApiCatalogCheckTest` 通过。360dp 宽的截图看过。
- **没有验证**：没接真后端、没上真机；没在大数据量下量过耗时；付过款再隔天退款、提前结束是读代码得出的，没有专门的隔天用例。

## §6 对账二 · 设计 → 实现

契约与设计一致。Pocket 的模型与列表放在新文件 `StaleVisits.kt`，原有文件只各加几行，方便和没合入的 `claude/beauty-b2-audit` 合并。没做 `beauty-channel`、`beauty-server` 的远程实现，同类门店接口都没有。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-24 | 建档 | 任务 6.9 |
| 2026-12-24 | 实现；§5、§6 按结果填写 | — |
