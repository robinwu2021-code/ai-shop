# TDD-美业代客预约可选时段

状态：已实现，后端与 Pocket 各在自己的分支，未合并、未推送、未部署（2026-12-23）
关联：[美业-任务清单](美业-任务清单.md) 2.41；[TDD-美业全店排程与超时](TDD-美业全店排程与超时.md) §2「不做」；[TDD-美业请假与停用技师](TDD-美业请假与停用技师.md)
代码基线：ai-shop `876ada0d6b`，Pocket main `f56aa9f6`
创建：2026-12-23 · 最后更新：2026-12-23

Pocket 代客预约与改约页（B12）的可选时段在本机算，不看班表、请假和停约。店员选了约不到的时段，要到提交才被拒绝。改成读后端的可约查询。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 可选时段扣掉没班、请假、停约和别人的占用；能约的不漏 | `POST availability/queries`，与预约试算同一个 `AppointmentMatching` |
| AC2 | 一次看完一整天，今天、三天以后都行；已过的、超出可预约天数的不出现，也不报错 | `stepMinutes`；`AppointmentMatching.Search#open` |
| AC3 | 改约时自己原来占的不算占用，能只挪半小时 | `appointmentNo`；`AppointmentCoordinator#replacement` |
| AC4 | 多项服务、指定或不指定技师都按后端的排法 | 现有 `items`、`requestedPersonnelNo` |
| AC5 | 读取失败能重试，不能送出，不退回本机算的 | B12 |
| AC6 | 送出时才发现被约走，重新读一次 | B12 |
| AC7 | 离线仍能存草稿，连线后先问后端再送 | `BeautyAppointmentDrafts` |

**没落点的**：现场开单（B24）、签到换技师的忙闲提示仍在本机算，不在 2.41 范围。

## §1 现状与影响面

现有接口差三处：

| 接口 | 差什么 |
|---|---|
| `POST /biz/x/beauty/availability/queries` | 固定每 5 分钟试一次、最多 48 次，只够 4 小时；不能让出改约那笔自己的占用；窗口里有一格已过去就整笔 10400 |
| `GET /biz/x/beauty/schedule-board/get` | 只有每个资源的空闲。技能、多项服务怎么接、技师和房间要同时有空，都得在 Pocket 再算一遍，又成了本机算 |

所以扩可约查询，不另开接口。

会改到的：可约查询的顾客端（`/mp/x/beauty/availability/queries`）共用同一段搜索。它不加参数，只有一处变化：窗口里已过的、超出可预约天数的时段跳过，原来整笔 10400。Pocket 改约指定技师时，也用新参数取需求号。

不受影响：试算、下单、改约的接口和规则；库表；H5 页面；运营端。

## §2 方案

### 契约变更

`POST /biz/x/beauty/availability/queries` 加两个可选字段，旧请求不变：

| 字段 | 含义 |
|---|---|
| `stepMinutes` | 每隔几分钟试一次：5 的倍数，5～60；不给是 5。30 分钟一格，48 次正好一天 |
| `appointmentNo` | 正在改约的预约，它自己的占用不算。要有管理预约的权限，与改约试算相同；找不到回 404，已不是「已确认」回 10409 |

返回结构不变。`complete=false` 仍表示有的时段没能确定，没列出来的不一定约不到。

库表、权限码、i18n、配置：不动。旧路径沿用，不在这里改名。

### 规则

1. 列出来的只是参考，占位以提交时为准。
2. 整批服务的门店规则与服务资料一次查询只读一遍，原来每个时段都读。占用仍逐个时段算。
3. 商品已停售时，返回空列表。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `beauty-api/.../dto/AvailabilityQuery.java` | 两个字段 |
| 修改 | `beauty-core/.../AppointmentMatching.java` | `search`：读一次资料，逐个时段试 |
| 修改 | `beauty-core/.../AppointmentAvailabilityServiceImpl.java`、`BeautyAppointmentConfiguration.java` | 步长、让出占用、跳过约不到的 |
| 新增 | `beauty-core/.../AvailabilityQueryIT.java` | 见 §5 |

### Pocket

- `BeautyRepository#bookableTimes` 问一整天、每 30 分钟一格。B12 换服务、技师、日子就重新问；连着点几项服务只问最后一次。
- 还没问到、问不到时不能送出。问不到显示「暫時查不到空的時段」和「重試」。`complete=false` 时提示有些时段没能确定。
- 时段不再限 10:00–21:00，按班表来。
- 离线问不到空档，列出 10:00–21:00 的整点与半点，只用来记下想约的时间。连线送出前向后端查，约不到标成冲突，由店员处理。三天以后的也查，原来不查。
- 改约指定技师时，候选查询带上 `appointmentNo`，不再需要「查不到就沿用原指派」的补救。

后端先上。旧后端会忽略新字段，Pocket 只看得到当天前 4 小时。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC4 | `AvailabilityQueryIT#dayFollowsShiftsLeaveClosureAndBookings`、`#listedTimesAreExactlyWhatCanBeRescheduledTo` |
| AC2 | `AvailabilityQueryIT#pastAndTooFarTimesAreLeftOut`、`#stepIsAMultipleOfFive`；Pocket `RemoteBeautyTest#bookableTimesAskOneWholeDay` |
| AC3 | `AvailabilityQueryIT#ownBookingIsNotInTheWay`、`#onlyAConfirmedAppointmentOfThisStore` |
| AC5 | Pocket `BeautyControllersTest#bookTimesComeFromTheBackend`、`ReceptionUiTest#bookTimesCanBeAskedAgain` |
| AC6 | Pocket `BeautyControllersTest#takenOnSaveAsksAgain` |
| AC7 | Pocket `BeautyOfflineTest#offlineListsEveryHalfHour`、`#draftAsksTheBackendBeforeSending` |

## §6 对账二 · 设计 → 实现

| 设计 | 实现 |
|---|---|
| 请求加 `appointmentNo`、`stepMinutes` | `AvailabilityQuery` |
| 一天只读一次资源，逐个时刻试 | `AppointmentMatching.Search`；单次试算与它共用同一套规则 |
| 改约让出自己的占用；过去、太远的跳过 | `AppointmentAvailabilityServiceImpl` |
| B12 改问后端，失败可重试，草稿送出前也问 | Pocket `BookController#loadSlots`、`RemoteBeautyRepository#bookableTimes`、`BeautyAppointmentDrafts` |

2026-12-23 后端：`AvailabilityQueryIT` 6 条、`AppointmentMatchingSearchTest` 12 条、`AppointmentIncompleteSearchTest` 2 条、
`AppointmentBusinessIT` 21 条、`ScheduleExceptionIT` 20 条，全部通过（真实 MySQL）。Pocket `feature:beauty` 184 条通过（连同「顧客指定」一起跑）。没有在真机或模拟器上点过。

**上线次序**：后端先上。旧后端不认识新字段，按 5 分钟一格只回得了一天的前 4 小时，也不会让出改约自己的那一段。
