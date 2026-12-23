# TDD-美业全店排程与超时

状态：已实现，已合入本地 v2 与 Pocket main，未推送、未部署（2026-12-23）
关联：[美业-任务清单](美业-任务清单.md) 2.11 其余、2.38；[美业-场景清单](美业-场景清单.md) S21、S32；[TDD-美业请假与停用技师](TDD-美业请假与停用技师.md)；[TDD-美业换人接手与提前结束](TDD-美业换人接手与提前结束.md)
代码基线：ai-shop `5acbc8761`，Pocket main `f0e3e84f`
创建：2026-12-23 · 最后更新：2026-12-23

店里现在看不到一张完整的当天安排：Pocket 看板只画预约，不画班次、请假、停约，也没有房间。技师做超时了，系统只知道「此刻还占着」，不知道还要多久，下一格照样能被别人约走。本文补三件事：一张全店排程、把超时压到的下一位列进「待處理」、一个「延长」动作。

![上半是 13:20 的门店排程：小安和一号房做超时，压到 13:00 的下一位；下半是延长到 13:40 后，下一位被压 40 分钟](./diagrams/beauty-schedule-board.svg)

图里小安和一号房 12:00 开始，预计 13:00 做完，到 13:20 还没完，压到了 13:00 的下一位。点「延长」到 13:40 只改这一项的预计结束，下一位的时间不动，进「待處理」由店里处理。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 店长、前台一次看到某一天每位技师、每间房的班次、请假、停约、已约、正在做、已做完、空闲；可换日期 | `GET schedule-board/get`；B01 时间线 |
| AC2 | 排程上显示的空闲，与查可约用同一套计算 | 后端用引擎的 `windows` 和 `capacity` 算好，Pocket 不自己算 |
| AC3 | 离职、停用的人当天还有预约，照样看得到 | 排程按「当天有班或有占用」列资源 |
| AC4 | 能看预约的人都能看排程，但看不到请假原因 | 权限同预约列表；请假、停约只给类型 |
| AC5 | 前一位超时压到下一位，下一位进「待處理」；前一位做完或下一位处理好就自动消失 | `affected-appointment/list` 加原因 `OVERRUN` |
| AC6 | 服务中的工单，还没开工的后一项遇到技师请假、离职，也要列出来 | `selectHeldSpans` 纳入 `IN_SERVICE` |
| AC7 | 技师或前台能把正在做的一项延长；延长的时段别人约不到 | `POST service-task/extension/update` |
| AC8 | 延长前看得到下一位几点开始；会压到就先提示，确认后才延长 | `GET service-task/extension/get`；`allowOverlap` |
| AC9 | 延长后加的项目，从新的预计结束往后排 | `busyUntil` 改读使用段 |
| AC10 | 下一位准时到店，因前一位拖过了整段时段，仍能开工（Q1） | 引擎 `start` 只拦提前 |
| AC11 | 重复提交只生效一次；延长与新预约同时抢一个时段，只有一个成功 | 请求键、任务版本号、资源锁 |
| AC12 | 首页显示「停約 N 段」，与停约列表的条数一致 | B10 读 `schedule-exception/list` |
| AC13 | 旧版 Pocket 不出错 | 只加接口和一个原因值，不改现有字段 |

**没落点的**：超时提醒推送归 2.30、2.29；加班、调班不做；同一项按步骤分段占用归 3.14；当日来客、未结、营收归 2.25。

## §1 现状与影响面

以下都从代码核实。后端类都在 `backend-plugins/shop-industry-beauty/beauty-core`。

### 冲突：哪些已经防住，哪些没有

| 情况 | 现在 | 本文 |
|---|---|---|
| 两笔预约抢同一位技师、同一间房 | 防住。引擎锁资源后按五分钟一格核容量 | 不动 |
| 停用或减小房间，还有预约 | 防住。`StoreResourceServiceImpl#updateResource` 拒绝 `BOOKINGS_AFFECTED` | 不动 |
| 改班表后盖不住已有预约 | 防住。`#updateSchedule` 拒绝 | 不动 |
| 去掉还有预约要用的技能 | 防住。`#updateSkills` 拒绝 | 不动 |
| 同一人在两家店班次重叠 | 防住。`SCHEDULE_OVERLAP` | 不动 |
| 请假、停约、离职、停用碰到已约 | 已列出。`ScheduleExceptionServiceImpl#affected` | 不动 |
| 同上，但工单已在服务中、后一项还没开工 | **漏掉**。`selectHeldSpans` 只取 `CONFIRMED`、`ARRIVED` | AC6 |
| 做超时压到下一位 | **没有** | AC5 |

所以不另做「冲突查询」接口：能互撞的大多在写入时就拒绝了，剩下的都进现有的受影响列表。

### 超时现在怎么算

- `CapacityProjection`：没结束的使用段占到预计结束；过了预计结束，只占到此刻所在的那一格。**下一格仍然可约**，新预约可以排进一位还没做完的技师。
- `BeautyBookingService#start` 定下预计结束后，没有任何代码再改它。暂停、恢复也不改。
- 引擎已有的 `extend` 是加项用的「追加需求」，不是延长。
- `WorkOrderItemServiceImpl#busyUntil` 从任务快照里的安排推下一项的最早开始，不看实际做到几点。
- 「我的任务」不返回预计结束。

### 下一位可能开不了工

`BeautyBookingService#start` 要求工单的第一项开工时，此刻落在原预约时段里，否则拒绝 `ACTUAL_OUTSIDE_BOOKING`。前一位拖过下一位的**整段**时段后，下一位虽然准时到店、已开单、已付款，仍开不了工。现在只能换给别的技师（`ItemReplacement` 会从此刻重排），只有一位技师的店没有办法。

12-09 定的是「不允许提前开工」，晚开被拒是同一条判断顺带的。`BeautyBookingIT` 有断言固定了现在的行为，要改就得一起改，见 Q1。

顾客来晚另有一道：`ReceptionCoordinator` 在预约结束后不让签到，要求改约。这条不动，所以晚开只会发生在按时签到、在店里等的人身上。

### Pocket

- `RemoteBeauty#loadBoard` 读今天起三天的预约，再逐笔取详情，最多 60 笔。房间和停约固定传空。
- B01 时间线固定 09:00–20:00，只按技师分列。早班、晚班超出的部分看不到。
- B10 的「停約 N 段」数的是看板里的停约，真接口下恒为空。
- **2.38 写「接口已有」，不够用**：`schedule-exception/list` 要 `biz:store`，前台和店员只有预约权限，读它会得到 403。看板要用新接口。
- B12 的可选时段在本机算，不看班表、请假、停约，选了不可约的时段要到提交才被拒绝。不在本文范围，已列入 §2「不做」。

不受影响：零售接口、餐饮、宿主模块、H5、运营端。

## §2 方案

### 选择

- **不改库表，不加迁移。** 预计结束存在 `rsv_booking_segment.expected_end_at`，延长就改它。原计划仍在任务快照和冻结计划里，不会丢。排程、超时、冲突都实时算。
- **排程用一个新接口，Pocket 不新开看板。** 升级 B01 的时间线。
- **延长要做。** 不做的话，店里没有地方告诉系统「还要 20 分钟」，这 20 分钟会被约走。
- **不自动顺延下一位。** 改别人的预约时间要顾客同意，系统只提示，由人决定改约、换技师或请客人等。
- **延长不需要填原因。** 忙的时候要一步点完；原因没有人用。

### 契约变更

三个新接口，都在 `/biz/x/beauty` 下，用 `scripts/check-url-naming.py --explain` 核过，合规。`service-task/extend` 不合规，因为 `extend` 不在动作词表里；这里改的是「延长到几点」这个值，用标准词 `update` 就够，不为它登记新词。

| 接口 | 参数 | 权限 |
|---|---|---|
| `GET /biz/x/beauty/schedule-board/get` | `?date=`，不给就是门店当地的今天；前后各 31 天 | 同预约列表：`biz:booking:view` 或 `biz:booking:manage` |
| `GET /biz/x/beauty/service-task/extension/get` | `?workOrderNo=&taskNo=` | 同换技师：技师本人（`biz:service:task:self`）或 `biz:booking:manage` |
| `POST /biz/x/beauty/service-task/extension/update` | `{workOrderNo, taskNo, expectedTaskRevision, endAt, allowOverlap}` + `Idempotency-Key` | 同上 |

排程返回：

```text
date, zoneId, now
resources[]:
  resourceNo, resourceType, name, personnelNo, active, capacity
  shifts[]:       startAt, endAt                 班次，已裁到当天
  offs[]:         type(LEAVE|CLOSED), startAt, endAt
  occupancies[]:  appointmentNo, workOrderNo, skuNo,
                  state(BOOKED|IN_USE|DONE), startAt, endAt, overrun
  idle[]:         startAt, endAt                 从此刻起；过去的日子没有
```

延长前的读口返回 `expectedEndAt`（现在预计几点做完）、`overrun`、`nextBookedAt`（同一位技师或同一间房，下一位别的客人几点开始；没有就为空）。技师没有看预约的权限，所以只给时间，不给是谁。

`extension/update` 返回现有的服务单详情，与换技师、提前结束相同。拒绝都用 10409，`data` 带原因：

| 原因 | 什么时候 | Pocket 提示 |
|---|---|---|
| `NEXT_BOOKING_OVERLAP` | 会压到别人已约的时段，且 `allowOverlap` 不为 true | 「會壓到 13:00 的下一位，仍要延長嗎？」 |
| 现有的版本冲突、状态不符 | 别人先动了，或已做完 | 重新读取 |

`affected-appointment/list` 的 `cause` 多一个值 `OVERRUN`。不新增权限码、后端 i18n、配置、错误码。

### 规则：排程

1. **列哪些资源**：本店的技师、房间、座位、设备，当天有班次或有占用的都列。已停用、已离职但当天还有占用的也列，`active` 为 false。
2. **班次**取原样班表（`rosterWindows`），请假和停约单独给出，画在班次上面。
3. **占用**：
   - `BOOKED`：预约还有效，这一段没开工。用没释放、没用掉的占用单元。
   - `IN_USE`：使用段没结束，含暂停。`endAt` 取预计结束和此刻中较晚的；预计结束已过就 `overrun`。
   - `DONE`：使用段已结束，用实际起止。
4. **空闲**＝可约的班次（`windows`，已扣请假停约）里，从此刻起容量没满的连续段。停用、不在职的没有空闲。
5. 跨夜的班次和占用按门店当地的日期裁开。
6. 同一人在别的店的占用不显示明细，但空闲会扣掉，因为容量按人算。
7. 引擎一次最多算一万格，一天 288 格，所以每 30 个资源一批。不能用 50 个一批：50 × 288 超过上限。
8. 项目给 `skuNo`，与占用同一条查询取出，名称由 Pocket 用已有的服务目录对。原设计要给受理时的项目名快照，实现时发现预约项目和任务快照里都没存名称；为一个显示用的字去调商品接口不值得。顾客姓名不给，与预约列表一致。

### 规则：谁被压到（`OVERRUN`）

只加在不带条件的查法里，也就是「待處理」用的那种。请假前试算、查某位技师的预约这两种不变。

- 取本店所有没结束的使用段，每段的范围是实际开始到「预计结束与此刻中较晚的」。
- 同一资源上，别的预约还没开工的占用，开始不早于这一段的实际开始，并且与它重叠，就列出。
- 房间能容多人时，只有那几格加起来超过容量才列。
- 同一笔预约自己的后一项不列：那是同一位客人，本来就要等。
- 只列直接压到的，不推算后面的连锁。前一位还没定时，推算出来的都不准。
- 一笔预约有几个原因时，请假、停约、离职优先，`OVERRUN` 排最后：它可能自己消失，别的不会。
- 不存任何标记。前一位做完，或下一位改约、换人、开工，下次查就没有了。

延长到会压到下一位时，还没到那个点就会列出，店里可以提前处理。

### 规则：延长

1. 任务必须是服务中或暂停。没开工的不用延长，改约就行。
2. `endAt` 是这一项新的预计结束：精确到分钟，晚于此刻，最多比此刻晚 4 小时。也可以改早，用来改正点错的。
3. 这一项同时占着技师和房间，而两者的预计结束可能差几分钟（房间要收拾）。以最晚的那一段为准，各段移动同样的分钟数，移动后不早于此刻。
4. 改晚时，核新增的那段时间，别人已约的加上这一项是否超过容量。超过且没有 `allowOverlap`，整笔拒绝，什么都不改。同一笔预约自己的后一项不算压到。
5. 请假、停约、下班不挡延长：客人已经在做，挡住也改变不了事实。
6. `allowOverlap` 只允许压到已约的，不改下一位的任何数据。
7. 延长后，这段时间在查可约、预约、改约、加项里都算占用。这不用另写，`CapacityProjection` 本来就占到预计结束。
8. 换技师时，后一位接的是剩下的时间，用延长后的预计结束。提前结束、完工照旧，时段立即放出。
9. 加项的最早开始（`busyUntil`）：正在做的改读使用段的预计结束，没开工的仍读安排。预计结束只在使用段一处。

### 规则：下一位晚开工（Q1）

`start` 对第一项的判断由「在原时段内」改为「不早于原预约开始」。晚了就从此刻起按原时长算预计结束，`expectedEnd` 已经这样算。仍要核对此刻技师和房间没有别人在用。

### 权限、并发、重试

- 延长走 `ServiceTaskWorkflowServiceImpl#staffAction`，与换技师、提前结束同一条路：先认重复请求，再核权限，再核任务版本。成功后任务版本加一。
- 锁的顺序不变：预约、工单、任务、占用、资源（按编号）。预约和延长都先锁资源再算容量，所以同时抢一个时段时，后到的会看到先到的结果。
- 预约先成功：延长得到 `NEXT_BOOKING_OVERLAP`。延长先成功：预约得到原来的「时段不可约」。
- 排程和受影响列表是只读的，不加锁。

### 旧版 Pocket

`cause` 遇到不认得的值解成空，照样列出，只是不显示原因。其余只加接口，旧版不调。后端先上。

### 模块设计

| 处 | 改动 |
|---|---|
| `booking/service/BeautyBookingService` | 新方法 `prolong`（不叫 `extend`，那个名字已给加项用）；`start` 的时段判断（Q1）。容量核对复用内部的 `load`，不另写 |
| `booking/mapper/BookingMappers` | 更新 `expected_end_at` 一句；按门店与时段读使用段一句；`selectHeldSpans` 加 `IN_SERVICE` |
| `booking/policy/OverrunProjection`（新） | 纯计算：使用段与已约时段求重叠，含容量。受影响列表和延长前的读口共用 |
| `service/ScheduleBoardService`（新） | 拼排程，只读 |
| `ScheduleExceptionServiceImpl` | `pending` 那一支并入 `OVERRUN` |
| `ServiceTaskWorkflowServiceImpl` | 延长的读和写 |
| `WorkOrderItemServiceImpl` | `busyUntil` |
| `beauty-web` | 新 `BizScheduleBoardController`；延长两个接口放进现有的任务控制器 |

`selectHeldSpans` 按资源和开始时间走 `idx_rsv_booking_unit_resource_start`，使用段走 `idx_rcs_resource`，都已有，不加索引。状态、原因、类型都用常量，SQL 里也引用常量。

排程是实时浏览，留在美业插件，不进报表模块。

### Pocket

- **B01 时间线**：改读排程接口，可选任意日期。顶部加「技師／房間」切换。时间范围按当天最早班次到最晚结束伸缩，不再固定 09:00–20:00。画班次外、請假、停約、已約、服務中、已完成；超时的标「超時」。点空闲去代客预约，点占用进预约，与现在一样。列表视图不变。
- **B10**：「停約 N 段」用 `schedule-exception/list` 的条数，与 B16 列表一致。没有 `biz:store` 的不显示这一段，也不发请求。被压到的下一位自动算进「待處理」。
- **B26**：`OVERRUN` 显示「前一位超時」。点进去是现有的改约或换技师。
- **延長（新页面，编号 B29）**：入口与换技师、提前结束相同，B02、B03 的操作面板和 M14、B23。显示现在预计几点做完、下一位几点；给「再做 10 分」「20 分」「30 分」「60 分」和自选时间，都从此刻算起。压到下一位时先弹确认，再带 `allowOverlap` 提交。

### 不做

- 超时提醒、通知下一位：2.30、2.29。「我的任务」上标「已超時」也随 2.30。
- 加班、调班：沿用每周班表。
- 同一项按步骤占不同的人或房间：3.14。
- 当日来客、未结、营收：2.25。
- 延长的操作纪录：2.34，与换技师、提前结束一起做。
- 延长后加收钱：加一项就行，现有流程。
- 自动延长、自动顺延、自动换人。
- 在排程上拖动改约。
- B12 可选时段改读后端：建议另列一项。

### 实施顺序

三批可以分开交付，每批后端先上：

1. **排程与 2.38**：排程接口，B01、B10。
2. **超时进待处理**：`OVERRUN`、`IN_SERVICE` 补漏、晚开工（Q1）、B26 文案。
3. **延长**：引擎 `prolong`、两个接口、`busyUntil`、B29 与入口。用到第 2 批的重叠计算。

每批做完更新对应文档：对齐表、节点（新增「延长」）、功能 D03、D05、H05，场景 S21、S32。

## §5 对账三 · 实现 → 需求（测试）

后端集成用例连本机真实 MySQL 和占用引擎。Pocket 的写明 Pocket。

| AC | 测试 |
|---|---|
| AC1 | `ScheduleBoardIT`：`dayShowsShiftsOffsBookingsAndIdleTime`、`runningOverrunAndFinishedServices`、`nightShiftIsCutAtLocalMidnight`；Pocket `ScheduleBoardTest`：`remoteReadsOneDay`、`cellsShowEveryKindOfTime`、`rangeFollowsShifts`、`overlappingOccupanciesGetTheirOwnColumns`、`controllerReadsTheChosenDay`、`bookingOpensOnALaterDay`，`ReceptionUiTest#timelineShowsTheWholeStore` |
| AC2 | `ScheduleBoardIT`：`idleTimeIsExactlyWhatCanBeBooked`、`manyResourcesAreReadInBatches` |
| AC3 | `ScheduleBoardIT#inactiveTechnicianStaysWhileHeHasBookings` |
| AC4 | `ScheduleBoardIT#boardNeedsBookingAccessAndStaysInTheStore` |
| AC5 | `OverrunProjectionTest`（3 条：真压到才列、自己的后一项与更早的不列、多人房间满了才列）；`ScheduleExceptionIT#nextCustomerIsListedWhileThePreviousOverruns` |
| AC6 | `ScheduleExceptionIT#laterItemOfARunningVisitIsListed` |
| AC7 | `ServiceTaskExtensionIT`：`extendedPeriodCannotBeBooked`（预约、改约、现场开单都约不到，改早后放出）、`roomIsExtendedTogether`、`onlyRunningOrPausedCanBeExtended`、`endMustBeAWholeMinuteWithinFourHours`、`leaveAndClosureDoNotStopExtension`、`nextTechnicianTakesTheExtendedTime`（换技师后再提前结束，剩下的放出） |
| AC8 | `ServiceTaskExtensionIT`：`overlapNeedsConfirmation`、`nextCustomerOfTheSameRoomIsOverlapped`、`ownNextItemIsNotOverlapped`、`technicianExtendsOnlyOwnTasks`；Pocket `ServiceTasksTest#extensionSendsWhatTheContractSays`、`ReceptionUiTest#extendAsksBeforeOverlappingTheNext` |
| AC9 | `WorkOrderItemIT`：`itemFollowsTheExtendedOne`、`itemFollowsTheRunningOne`。原写放 `StoreSaleCheckoutIT`，加项的用例都在 `WorkOrderItemIT`，放在一起 |
| AC10 | `BeautyBookingIT`：`firstItemCannotStartBeforeTheBooking`、`firstItemStartsAfterItsWindow`；`ScheduleExceptionIT#nextCustomerStartsLateAfterAWholeSlotOverrun`（整段拖过，从开单到开工） |
| AC11 | `ServiceTaskExtensionIT`：`sameKeyExtendsOnce`、`extensionAndBookingCannotBothTakeTheSlot` |
| AC12 | Pocket `ScheduleBoardTest#closureCountNeedsStorePermission` |
| AC13 | Pocket `ScheduleExceptionsTest`（不认得的 `cause` 照样列出，原有） |
| 接口规则 | `BeautyNoIdPathTest#service_tasks_are_extended_through_flat_bodies`；`check-url-naming.py` |

**改了断言的旧用例，逐条核过原来在防什么**：

| 用例 | 原来 | 现在 |
|---|---|---|
| `BeautyBookingIT` 239 分开工 | 早于预约，拒绝 | 不变 |
| 同上，260、265、290 分 | 晚于原时段，拒绝 | 能开工，预计结束从此刻按时长算；有人在用仍拒绝 |
| `StoreSaleCheckoutIT` 引擎拒绝时整笔回滚 | 用第 24 分（晚于时段）造出拒绝 | 改用第 -10 分（早于预约）造出同一种拒绝，回滚的断言没动 |

结果（2026-12-23，本机）：

- beauty-core 全部 33 个集成测试类共 421 条，418 条通过。没过的 3 条都在 `ServiceTaskStartGateIT`（数向零售查询的次数，多一次），改之前就失败，数量没变，归任务 3.26。
- 美业插件五个模块的单测 271 条，270 条通过、1 条跳过。
- Pocket `feature:beauty` 174 条、`core:ui` 7 条、`core:common` 77 条、`app` 229 条全过；接口清单校验通过；B01、B29 看过截图。
- **先红后绿只有晚开工（AC10）留了记录**：改引擎之前跑，`firstItemStartsAfterItsWindow` 与 `nextCustomerStartsLateAfterAWholeSlotOverrun` 失败。其余用例与实现同时写，没有先红的记录，所以做完后补了一次反证：故意改坏五处（不拒绝压到下一位、补漏去掉 `IN_SERVICE`、不并入 `OVERRUN`、加项仍读安排、空闲不看占用），11 条用例变红，每处都有用例抓到；改回后全部通过。
- **没有验证**：没连真后端与 .81，没在真机或模拟器上走过；旧版 Pocket 的表现是读代码得出的；`BeautyStandaloneEndToEndIT`（独立部署形态）没跑。

## §6 对账二 · 设计 → 实现

ai-shop 三次提交 `02fb462a2e`、`0d8777d802`、`1cb3fec142`，32 个文件，1702 增、51 删，都在美业插件里；Pocket `8bb2002c`、`d23a51f5`、`b26b4e28`，23 个文件，972 增、225 删。没动宿主模块、迁移和库表。对外行为与 §2 一致，实现上不同的有这几处：

| 处 | 设计 | 实现 |
|---|---|---|
| 排程里的项目 | 受理时的项目名快照 | 给 `skuNo`，名称由 Pocket 用服务目录对。原因见 §2「规则：排程」第 8 条 |
| 读超时与下一位 | 只有纯计算 `OverrunProjection` | 读库、换算那部分单独成 `OverrunReader`，待处理列表与延长前的读口共用 |
| `busyUntil` 读使用段 | 没写怎么读 | 引擎加一个只读口 `inUse`，不让工单服务直接查占用表 |
| `nextBookedAt` | 没写看多远 | 只看延长到得了的四小时内；时间给预约开始，不给占用开始（前面的准备几分钟不算客人的时间） |
| 会压到时的提示 | 先提示再提交 | Pocket 先不带 `allowOverlap` 送出，后端回 `NEXT_BOOKING_OVERLAP` 才弹确认。压不压得到只由后端算一次 |
| 自选时间 | 没写怎么选 | 自填「再做几分钟」，与四个快捷按钮同一口径 |

场景图 `beauty-scenes.svg` 里 S22、S24 的颜色和图例的总数落后于场景清单（11 对 13），一起改对了。

## §7 用户确认（2026-12-23，都按建议）

| # | 问题 | 结论 |
|---|---|---|
| Q1 | 前一位拖过了下一位的整段时段，下一位还能不能开工 | 能。只拦提前，不拦晚开。客人准时到、钱也付了，不改的话单技师的店只能退款重开。来晚的客人仍按现在的规则，过了预约结束不能签到 |
| Q2 | 延长会压到下一位时，拒绝还是确认后照样延长 | 先提示下一位几点，确认后照样延长，下一位进「待處理」。手上的活停不下来，拒绝只会让系统里的时间不准，新的预约还会继续排进来 |

其余能从已有决定推出，不再问：不自动改下一位的时间（受影响的预约一律由人处理，12-22）；技师只能动自己的任务、前台能动任何一项（12-23 换技师）；请假、停约不挡已在店里的客人（12-22）；加班调班不做（12-22）。

## §8 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-23 | 建档，待评审 | 任务 2.11 其余、2.38 |
| 2026-12-23 | Q1、Q2 都按建议定，设计不变 | 用户确认 |
| 2026-12-23 | 三批实现完；排程改给 `skuNo`，其余差别见 §6 | 项目名在库里没有快照 |
