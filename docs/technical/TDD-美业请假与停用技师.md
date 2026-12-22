# TDD-美业请假、停约与停用技师

状态：已实现，已合入本地 v2 与 Pocket main，未部署（2026-12-22）
关联：[美业-任务清单](美业-任务清单.md) 2.11 的请假部分、2.27、2.6；[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q09、Q12；[美业-场景清单](美业-场景清单.md) S36；[TDD-美业加项撤单与排班维护](TDD-美业加项撤单与排班维护.md)
创建：2026-12-22 · 最后更新：2026-12-22

技师请一天假，现在没有地方设，顾客照样约得到他。技师停用以后，他身上已约的单没人提醒，到了当天才发现开不了工。本文让请假和停约能设，并把受影响的预约列出来，由店里逐个改期或换人。

## §0 对账一 · 需求 → 设计

需求取自场景 S36「技师请假、离职，或某天临时不接客：不再接新的约；已约的一位位改期或换人」，以及 Pocket B16 停约页已有的版面：选日期、时段、全店或某位技师、原因，提示「已有 N 位預約不會自動取消，請聯絡改期」。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 给一位技师设请假（一天里的一段、一整天、连续几天），这段时间约不到他，其他技师照常 | `rsv_schedule_rule` 类型 `LEAVE`；可约时段扣掉这一段 |
| AC2 | 给整店设停约，这段时间谁都约不到；代客预约、现场开单、加项、顾客自助预约都一样 | 同表类型 `CLOSED` |
| AC3 | 已约的不自动取消，请假照样设得上；保存前看得到会影响哪几笔 | `GET affected-appointment/list` 带时段查 |
| AC4 | 已约的客人还是来了，店里愿意做就能开工 | 开工只核每周班表，不核请假与停约 |
| AC5 | 设错了能撤，撤掉后立即可约 | `POST schedule-exception/cancel` |
| AC6 | 停用技师之前，看得到他在本店还有几笔未完成的预约；停用不被挡住 | 同一个查询，只带人员号；Pocket B15 弹窗 |
| AC7 | 受影响又还没处理的预约一直列着，改期、换人、取消或做完后自己消失 | 同一个查询不带条件；Pocket B10、B26 |
| AC8 | 只影响本店；店铺管理权限才能设，能看预约的人都能看受影响列表 | 控制器与服务内判权限 |
| AC9 | 改每周班表时的保护不变：不能因为那天请了假，就把已约的单弄成开不了工 | `updateSchedule` 核对时只看每周班表 |

**没落点的**：2.11 其余部分（门店统一排程、冲突查询、超时延长）不在本文，仍留在任务清单。加班、调班见「不做」。

**超出原任务名的**：2.6 门店停约并进来一起做。它和请假是同一张表、同一组接口、同一个页面（B16 的范围就是「全店或某位技师」），分两次做要改两遍。

## §1 现状与影响面

- **表已经留好了位置。** `rsv_schedule_rule` 的类型里有 `LEAVE`、`CLOSED`，资源号为空表示整店，也有原因一列。现在的代码只写、只读 `WEEKLY`。
- **可约时段只有一处算**：`BeautyBookingService#loadWindows` 查每周规则，`ScheduleWindowAssembler#expand` 展开。匹配技师、占用时段、改约、加项都从这里取，在这里扣一次，所有入口都生效。
- **开工也用它。** `start` 会重新核对这一项还在不在班表里。如果直接扣掉请假时段，已约的客人来了会开不了工，与「不自动取消」矛盾，所以 AC4 要单独处理。
- **改每周班表也用它**（`StoreResourceServiceImpl#uncovered`）：核对改完后有没有盖不住的预约。扣掉请假后，那天的预约「本来就没盖住」，这道保护会漏过去，所以有 AC9。
- **停用技师**（`PersonnelServiceImpl#changePersonnelStatus`）只改人员状态并停掉登录账号，不看预约。停用后他的任职失效，约不到，已约的也开不了工，店里没有任何提示。
- **改约能换人**：未到店的用现有改约，已到店没开单的用接待换人，都不要求原来的技师还在职（引擎换单时只锁旧资源行）。实现时要用测试证实。
- Pocket B16 有页面和本机示范，真接口返回「尚未開放」。

不受影响：每周班表与技能的接口、房间维护、关单、退款、排班报表、餐饮和零售。

## §2 方案

### 选择

- **不改表、不加迁移。** 用现成的表和类型。
- **请假只挡新的安排，不挡已约的。** 真生病时单子已经在那里，拒绝保存只会让新的约继续进来。
- **停用只提醒，不拦。** 停用会同时停掉登录；人离职时要能立刻停，不能因为有预约而停不掉。所以不改宿主代码，由 Pocket 在弹窗里先查一次。
- **受影响列表由现有状态查出来，不存。** 处理完自己消失，没有「已处理」按钮，和收退款待办同一种做法。通过别的途径停用、任职到期的也会列出来。
- **请假只管本店。** 技师在两家店上班的，各店店长设各自的；店长改不了别家店的排班。

### 契约变更

四个接口，都在 `/biz/x/beauty` 下，网关已整段放行，不用登记。

| 接口 | 参数 | 权限 |
|---|---|---|
| `GET /schedule-exception/list` | — | 店铺管理 `biz:store` |
| `POST /schedule-exception/create` | `{personnelNo?, startDate, endDate, start, end, reason}` + `Idempotency-Key` | 同上 |
| `POST /schedule-exception/cancel` | `{exceptionNo}` | 同上 |
| `GET /affected-appointment/list` | `?personnelNo=&startDate=&endDate=&start=&end=`，都可不给 | 与预约列表相同 |

**请假与停约**

- `personnelNo` 不给表示整店。
- 日期、时刻都按门店当地。`start`、`end` 是**每一天**的时段，五分钟一格；`end` 不晚于 `start` 表示到次日，都是 `00:00` 表示全天。写法与每周班表相同。
- `startDate` 不早于今天，`endDate` 不早于 `startDate`，最长 366 天。`reason` 必填，最多 100 字，只给店里看。
- 返回 `{exceptionNo, personnelNo, startDate, endDate, start, end, timezone, reason}`。列表只给还没结束的，按开始日期排。
- 同一个请求键重试，返回原来那一条。重叠的可以同时存在，撤掉一条，另一条照样有效。重复撤销直接成功。
- 技师在本店没有班表的，回 409 `NO_SCHEDULE`：本来就约不到。人不在本店的回 404。

**受影响的预约**，返回 `{appointmentNo, workOrderNo, status, startAt, endAt, personnelNo, cause}`，按开始时间排，最多 100 条：

| 怎么查 | 列什么 | 用在哪 |
|---|---|---|
| 带日期和时刻（四个一起给） | 这一段里全店的，或某位技师的 | 保存请假、停约之前 |
| 只带 `personnelNo` | 他在本店今后所有的 | 停用之前 |
| 都不带 | 现在就受影响、还没处理的 | 首页与待处理页 |

`cause` 只在都不带时给：`STAFF_LEAVE` 技师请假、`STORE_CLOSED` 门店停约、`STAFF_LEFT` 技师已停用或不在本店任职。同一笔有几个原因时，取排在后面的。

库表、权限码、后端词条、配置：无变更。`NO_SCHEDULE` 是 10409 的明细，与现有的 `BOOKINGS_AFFECTED` 同类。

### 规则

1. **怎么存**：请假写 `LEAVE` 加这位技师的资源号，停约写 `CLOSED`、资源号留空。`valid_from`、`valid_to` 是首末日，`start_minute`、`end_minute`、`end_day_offset` 是每天的时段，`weekday_mask`、`local_date`、`intervals` 留空，`available=0`。
   - 不用 `local_date`：它一行只能存一天，请一周假要拆成七行，撤销也要撤七行。列注释写着「仅日期例外类型用」，随任务 3.21 那次改表一起改正。
   - 现有的班表查询要求 `weekday_mask` 非空，因此旧包读不到这些行，退回旧包不会出错。
2. **可约时段** = 每周班表展开的时段，减去这位技师在本店的请假，再减去本店的停约。
   - 跨店重叠的核对仍按每周班表做，扣减放在最后，只扣所查的这家店。
   - 按天展开与每周规则共用同一段代码。遇到夏令时切换，请假取较宽的一段，不报错。
3. **两种取法**：
   - 新的安排（匹配、占用、改约、加项、换人）用扣减后的。
   - 开工、改每周班表的核对用每周班表原样。
4. **受影响的预约**：本店、预约是 `CONFIRMED` 或 `ARRIVED`、还有没用掉的占用单元且未过时段，并且满足其一：
   - 单元的时段碰到本店在用的停约；
   - 单元占的是技师，时段碰到他的请假；
   - 单元占的是技师，到那个时段他在本店已没有有效任职，或人员已停用。
5. **并发**：保存请假与别人下单之间不加锁。刚好同时进来的一笔可能约成，它会出现在受影响列表里，因为列表每次都现查。
6. **停约期间现场开单也排不出技师。** 店里要接，就先撤掉停约。

### 受影响的预约怎么处理

| 到哪一步 | 店里怎么做 |
|---|---|
| 还没到店 | B04 改约：换时间或换技师；或取消 |
| 到店、没开单 | B04 接待异常里换技师（现有） |
| 开了单、没付 | 撤掉那一项，重新加一项选别人（现有） |
| 开了单、付了 | 服务单上直接换技师，不用退款，见 [TDD-美业换人接手与提前结束](TDD-美业换人接手与提前结束.md) |

请假的技师如果当天其实来了，直接开工就行。停用的不行，要先恢复或换人。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api/.../service/ScheduleExceptionService.java`；`dto/` 下 `CreateScheduleExceptionReq`、`CancelScheduleExceptionReq`、`ScheduleExceptionVO`、`AffectedAppointmentQuery`、`AffectedAppointmentVO` | 四个接口的契约；`cause` 是常量 |
| 新增 | `beauty-core/.../service/impl/ScheduleExceptionServiceImpl.java` | 写请假与停约；查受影响的预约，任职经现有 `StaffEmploymentFactsPort` 读 |
| 新增 | `beauty-web/.../api/biz/BizScheduleExceptionController.java` | 四个接口 |
| 修改 | `booking/policy/ScheduleWindowAssembler.java` | 抽出按天展开；加扣减 |
| 修改 | `booking/service/BeautyBookingService.java`、`booking/BeautyBooking.java` | `windows` 改为扣减后的；新增 `rosterWindows` 取原样；`start` 用原样 |
| 修改 | `booking/mapper/BookingMappers.java`，新增 `HeldSpanRow` | 查请假与停约；查未用掉的占用单元 |
| 修改 | `booking/policy/RsvPlatformJoin.java` | 加 `employedFrom`：这些人在本店今后的有效任职 |
| 修改 | `booking/entity/RsvScheduleRule.java` | 三个类型常量，`StoreResourceServiceImpl` 里的 `WEEKLY` 改为引用它 |
| 修改 | `service/impl/StoreResourceServiceImpl.java` | `uncovered` 改用 `rosterWindows` |
| 修改 | `config/BeautySourceConfiguration.java` | 注册新服务 |
| 修改 | Pocket `feature/beauty` | 见下 |

不做远程接口（`beauty-channel`、`beauty-server`），与同类的门店接口一致。

**索引**：受影响列表从占用单元出发，按资源与时间查（`idx_rsv_booking_unit_resource_start`），再经占用找到预约，都是已有的索引。停约要看全店，就把本店的技师、房间都列出来查。请假按门店查用 `idx_mch_schedule_store`。原设计从本店预约出发，量下来一人请假一周要 4.7 秒，所以改掉。耗时见 §5。

### Pocket

- **B16 停約**：接真接口。
  - 日期：今天、明天、後天，加「選日期」可选起止日。
  - 时段：全天、现有四个快捷时段、自訂。
  - 范围：全店或某位技师。选技师时原因给「請假」「教育訓練」「其他」，选全店沿用现有原因。
  - 受影响的预约改由后端查，保存前显示，点一笔进 B04。
  - 「已停約」列表每条可以撤销，先确认。
- **B15 技師**：点开技师，多一项「請假」，进 B16 并带好这位技师。停用弹窗先查一次：「他在本店還有 N 筆預約，停用後開不了工，請先改期或換人」。查不到时照旧能停用，只是不显示笔数。
- **B10、B26**：B26 加一组「技師不在或停約」，每条显示时间、技师、原因，点进 B04；已开单的点进服务单。B10 的「待處理 N 筆」把这一组算进去。两边各自读取，一边失败不影响另一边。

### 不做

- 加班、调班（某天临时多上班）：先用每周班表顶着，有人要再加，表里也留好了类型。
- 请假审批、技师自己申请。
- 自动取消、自动换人、通知顾客。通知归任务 2.29。
- 房间单独停约：房间已经能停用。
- 停用时一次把他的单全部转给别人。要逐个核对新技师会不会做、有没有空，仍走改约。
- 查别家店受影响的预约：停用对所有门店生效，各店在自己的待处理里看。

### 实施顺序

1. 先写会失败的用例：请假后仍约得到（AC1）、停用后没有提示（AC7）。
2. 引擎：扣减与两种取法。先把 AC4、AC9 的用例写上，防止改坏。
3. 设、撤、列表三个接口。
4. 受影响列表，量一次耗时。
5. Pocket B16、B15、B26、B10。
6. 更新对齐 Q09、Q12，节点 N106、N107，功能清单 A03、C05、D02、D04，场景 S36，任务清单。

后端先上、Pocket 后上。旧版 Pocket 不受影响；没有人设请假时，可约结果与现在完全一样。

## §5 对账三 · 实现 → 需求（测试）

连本机 MySQL 的在 `ScheduleExceptionIT`，17 条全过；没写类名的都在这里。

| AC | 测试 |
|---|---|
| AC1 | `technicianOnLeaveIsNotOfferedWhileOthersAre`（改之前先跑红）、`leaveCoversPartOfADayOrSeveralDays`、`leaveNeedsAScheduleAndAFutureDay`；展开与扣减：`ScheduleWindowAssemblerTest` |
| AC2 | `closedStoreTakesNoAppointmentWalkInOrAddedItem` |
| AC3 | `leaveIsSavedWhileBookingsStand`、`affectedBookingsAreKnownBeforeSaving`；Pocket `closureShowsAffectedThenSavesAndCancels` |
| AC4 | `bookedCustomerCanStillBeServedDuringLeaveOrClosure` |
| AC5 | `cancelledLeaveIsBookableAgain`、`overlappingLeavesAreCancelledOneByOne`、`sameKeyCreatesOnce` |
| AC6 | `futureBookingsOfOnePersonAreListed`；Pocket `suspendingShowsBookings` |
| AC7 | `suspendedTechnicianLeavesHisBookingsListedUntilMoved`（含停用后改给别人能成功）、`endedEmploymentIsListedFromItsLastDay`、`handledBookingsDisappear`；Pocket `pendingFollowsLeaveClosureAndSuspension`、`homeShowsAffectedAppointments`、`eitherTodoGroupFailsAlone` |
| AC8 | `anotherStoreIsUntouched`、`affectedListNeedsBookingAccess`；路径、换店与权限：`BeautyNoIdPathTest#schedule_exceptions_are_set_by_store_managers`、`#affected_appointments_are_queried_three_ways` |
| AC9 | `weeklyScheduleStillProtectsBookingsOnLeaveDays` |

结果（2026-12-22，本机）：

- 美业插件单元测试五个模块共 265 条，0 失败，1 条跳过（原来就跳过）。
- 美业插件连 MySQL 的 30 个测试类，除下面 4 条外全过。**这 4 条在改动前的 `9d7d6932f` 上同样失败**，没有修：
  - `ServiceTaskStartGateIT` 三条（`paidAppointmentOrderStartsWithoutCounterCheckout`、`startRefreshesFromRetailWhenEventLost`、`paidStoreSaleStartsWithoutAskingRetailAgain`）：向零售查订单的次数比断言多一次。
  - `BeautyStandaloneEndToEndIT.policyAndDefinitionUseSameDurableContractsAcrossStandaloneHttp`：独立服务缺 `industrySqlSessionFactory`。
- Pocket `feature:beauty` 161 条、`app` 226 条全过，测试包能编译，接口清单校验通过。
- **没有验证**：没连真后端与 .81，没在真机或模拟器上走过。AC7 改之前没有接口，没有单独跑红。

耗时：两万笔预约、十二万占用单元，取中位数，单位毫秒。

| 查什么 | 两万笔都没完成 | 其中一千笔没完成 |
|---|---:|---:|
| 全店一天 | 18 | 10 |
| 全店 366 天 | 383 | 38 |
| 一位技师今后所有的 | 166 | 2 |
| 待处理，38 人离职 | 380 | 33 |
| 待处理，没人请假 | 2 | 1 |
| 待处理，一人请假一周 | 5 | 2 |
| 待处理，再加停约一天 | 7 | 4 |

一千笔未完成接近真实门店，都在 40 毫秒以内。两万笔都没完成时，跨度最长的两种查法超过 200 毫秒。真实门店到不了这个量，不再优化。

## §6 对账二 · 设计 → 实现

`git show --stat`：ai-shop `ad9221aed`，23 个文件，1306 增、41 删；Pocket `c3ab3551`，20 个文件，866 增、201 删。没动宿主模块、迁移和库表。设计里列的文件都在，不同的有这几处，接口契约没有变：

后端：

- **受影响列表换了查法**，见 §2 索引。占用包含准备和收尾，所以客人的服务时间没碰到请假、但准备或收尾碰到的，也会列出来。
- **多改了 `RsvPlatformJoin`**，多了一个 `HeldSpanRow`：看技师到那个时段还在不在职，要读今后的任职，原来只有读当时的。

Pocket：

- **没改 `BeautyGlue`**：新仓库直接在 `feature/beauty` 里注册就够了。
- **改约页（B12）能选原来那天。** 受影响的预约常在三天以后，原来的页面只有三天可选，没法只换技师不换日子。现在按预约号读原预约，并多列出原来那天。
- **B26 有订单或预约权限之一就能进**，没权限的那组不显示。原来只认订单权限，能看预约的人进不来。
- **从 B15 进请假时默认全天。** 受影响的预约还在查时先不能存；查不到时仍可存。
- **受影响的预约不显示顾客姓名**，后端没有给，点进去才看得到。

还差两处：真接口下，预约看板不画停约时段，B10 也不显示「停約 N 段」。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-22 | 建档 | 任务 2.11 的请假部分、2.27，并入 2.6 |
| 2026-12-22 | 实现；§2 索引与模块表、§5、§6 按结果更新 | 用户确认开始实现 |
