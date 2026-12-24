# TDD-美业换人接手与提前结束

状态：已实现，已推送 v2 与 Pocket main，未部署（2026-12-23）；AC15（§10）已实现，未合入（2026-12-24）
关联：[美业-任务清单](美业-任务清单.md) 2.14、2.15、6.3；[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q20；[美业-场景清单](美业-场景清单.md) S21、S22；[TDD-美业服务执行开工完工](TDD-美业服务执行开工完工.md)；[TDD-美业只退一项作废对应任务](TDD-美业只退一项作废对应任务.md)
前提：请假分支 `claude/beauty-schedule-exception-7c09e3` 先合入。本文按它合入后的代码写，实现也排在它之后。
创建：2026-12-22 · 最后更新：2026-12-24

技师做到一半走不开，现在没法把这一项交给别人。客人做到一半要走，也只能一直暂停，或把没做的步骤点成做完，记录里看不出实际做了多少。本文补上两个动作：换技师、提前结束。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 服务中或暂停的任务能换技师，换完由新技师接着做，步骤进度不丢 | `POST service-task/assign` |
| AC2 | 接手的人要在本店在职、会做这一项、那段时间有空；不满足就拒绝，什么都不改 | 占用引擎新方法，先核后写 |
| AC3 | 换之前能看到谁可以接 | `GET service-task/assignee-candidate/list` |
| AC4 | 前一位的时段放出，后一位的时段占上，两段首尾相接 | `rsv_booking_segment` 结束一段、接一段 |
| AC5 | 谁做了哪一段、为什么换，都留着；暂停不算做的时间 | `ind_assignment` 每人每段一行 |
| AC6 | 指定技师按每段算：这一段的人是顾客原来指定的才算 | `ind_assignment.designated` |
| AC7 | 没开工的也能换，已付款的不用退款重加 | 同一接口；`bty_appointment_revision` 写一版新安排 |
| AC8 | 接手的人请了假就不能接；前一位请假、停用不妨碍交出；停约不妨碍店里的客人换人 | 引擎核对时只扣请假 |
| AC9 | 服务中或暂停的任务能提前结束，记下做了多少、没做多少、为什么 | `POST service-task/stop`；`done_qty`、`voided_qty` |
| AC10 | 提前结束后剩下的时段立即可约；最后一项了结时工单收尾，能关单 | 引擎 `end`、`finishIfSettled`、改 `closeFrozenScope` |
| AC11 | 开了工但一点没做也能了结；这张单以后退款，不会卡住 | 任务记 `VOIDED`；改 `settleVoided` |
| AC12 | 技师只能动自己的任务，能管预约的人可以动本店任何一项 | `biz:service:task:self` 或 `biz:booking:manage` |
| AC13 | 重复提交只生效一次；两人同时操作只有一个成功 | 请求键、任务版本号 |
| AC14 | 旧版 Pocket 不出错 | 不加新状态、不改现有字段含义 |
| AC15 | 接不了手的技师也看得到，并说清是哪一类原因 | `assignee-candidate/list` 加可选参数 `includeUnavailable`，见 §10 |

**没落点的**：没做的部分退不退、退多少归 2.20，本文只给依据。超时和等人接手的提醒归 2.30，业绩怎么分归 2.28。

**超出原任务名的**：没开工的也一起做（AC7）。理由见 §2，用户已确认（Q1）。

## §1 现状与影响面

以下都从代码核实。

**库表已经留好位置，缺的是动作。**

- `bty_service_task` 有 `qty`、`done_qty`、`voided_qty`，都是六位小数，库里约束两者之和不超过 `qty`。现在完工一次记满，没有代码写「做了一部分」。
- **每个任务的 `qty` 都是 1**：预约、现场开单、加项都把每一份拆成一个任务。所以「做了一部分」就是 0 到 1 之间的小数。
- 参与段（`ind_assignment`）有上一段编号、交接原因、起止时间和指定标记。现在开工建一段，完工结束，中间不变。暂停不结束这一段，因此现在的参与时间包含暂停。
- 占用分段（`rsv_booking_segment`）有上一段编号、变更原因、换人前后不变的需求号。引擎读取时已经能认首尾相接的多段，`end` 会找到最新一段。但 `insertSegment` 没有写上一段编号和原因，引擎也没有换人的方法。

**现有做法里会挡住本文的四处。**

1. `closeFrozenScope` 要求绑定数量等于 `qty - voided_qty`。绑定的是整份，提前结束后 `voided_qty` 大于 0，**工单会关不了**。
2. `settleVoided` 看到任务全是 `VOIDED` 就去作废工单，而作废工单要求从没开过工。一项「一点没做」、另一项没开工就退掉时，**工单会一直停在服务中**，恢复任务每 5 分钟重试一次也做不成。
3. `taskAction` 先核「是不是本人的任务」，再认重复请求。换人成功后前一位重试，会得到 403，而不是原来的结果。
4. 引擎的 `extend` 不接受开始时间在过去的计划，所以不能用「放掉再加」给已经到点的未开工任务换人。

**没开工又已付款的，现在没有出路**：撤项只管没付的，技师请假或离职后只能退款再加。

不受影响：零售的建单与收款接口，餐饮，每周班表与技能的接口。

## §2 方案

### 选择

- **不改库表，不加迁移，不需要 V5。** 要记的内容现有列都有。
- **不加新状态。** 提前结束的任务仍是 `DONE`，`voided_qty` 大于 0 就表示没做完；一点没做的是 `VOIDED`。加新状态的话，关单、收尾、退款、待办和旧版 Pocket 都要跟着改。
- **当前技师只有一处**：任务 `execution_snapshot` 里的安排。「我的任务」、本人核对、服务单详情、旧版 Pocket 都读它，换人时改这一处就都对。历史看参与段、占用分段和安排版本。
- **没开工的一起做。** 店里看到的是同一件事：这一项换个人做。请假那份 TDD 也把「开了单、付了」的换人留给了本文。
- **不要接手人确认，立即生效。** 由店里当面说好再操作。

### 契约变更

新增三个接口，都在 `/biz/x/beauty` 下，已逐个用 `scripts/check-url-naming.py --explain` 核过，全部合规。`assign`、`stop` 都是词表里已有的动作。

| 接口 | 参数 |
|---|---|
| `GET /biz/x/beauty/service-task/assignee-candidate/list` | `?workOrderNo=&taskNo=&includeUnavailable=`，最后一个可以不传，见 §10 |
| `POST /biz/x/beauty/service-task/assign` | `{workOrderNo, taskNo, expectedTaskRevision, fromPersonnelNo, toPersonnelNo, reason}` + `Idempotency-Key` |
| `POST /biz/x/beauty/service-task/stop` | `{workOrderNo, taskNo, expectedTaskRevision, doneQty, reason}` + `Idempotency-Key` |

- 两个写接口都返回现有的服务单详情，与开工、完工相同。
- 可接手的人返回 `[{personnelNo, displayName}]`，只列现在能接的，不含当前技师；带 `includeUnavailable=true` 才把接不了的也列出来（§10）。名单只供选择，提交时会再核一次。
- `doneQty` 是做了的份数，不小于 0、小于任务的 `qty`，最多两位小数。做满的走完工。
- `reason` 必填，最多 100 字，只给店里看。
- `GET /biz/x/beauty/work-order/my-tasks` 每条加 `personnelNo`（本人编号），供技师换人时填 `fromPersonnelNo`。
- 权限：技师本人（`biz:service:task:self`，且是这一项当前的技师），或有 `biz:booking:manage` 的人。后者不要求账号关联人员，前台可以替突然离开的技师操作。不加新权限码；`biz:service:task:coordinate` 现在没有分给任何角色，不用它。

错误都用 10409，由明细区分：

| 明细 | 什么时候 |
|---|---|
| `STAFF_UNAVAILABLE` | 接手的人不在职、不会做、请了假、不在班或没空 |
| `STAFF_CHANGED` | 当前技师已经不是 `fromPersonnelNo` |
| 无明细 | 任务版本已变，或任务已经做完、作废 |

库表、权限码、配置：无变更。新增的明细需要 Pocket 词条；后端词条按现有 10409，不新增。

### 规则：换技师

1. **已开工的（服务中、暂停）**，在同一个事务里：
   - 引擎先锁占用，再按资源编号顺序锁前后两位技师。
   - 核对接手的人：本店在职；满足冻结计划里这一项的资质要求；从此刻到原来的预计结束，都在班、没请假、没有别的占用。原来已经超时的，至少要空出此刻所在的五分钟格。
   - 核对都通过才写：前一位开着的占用段在此刻结束，后一位从同一时刻接上，写明上一段和原因，预计结束沿用原来的。
   - 前一位剩下的时段立即可约。房间不动，冻结计划不动，步骤进度不动，任务状态不动。
2. **没开工的**，在同一个事务里：
   - 放掉前一位这一项没用的占用，给后一位占上同一段时间。
   - 已经过去的部分不占，从此刻所在的五分钟格算起。原时段已经整段过去的，从此刻起按原时长算；这时房间也要重新核对并占用。
   - 写一版新安排，动作为 `CHANGE_STAFF`，做法与加项的 `ADD_ITEM` 相同。`action` 列没有取值约束，不用改表。
   - 不建参与段，等新技师开工时再建。
3. **已付款的照样能换**：不动订单、价格、送审和绑定。正在付款的也能换，付款后绑定时核的是数量、商品和绑定版本，不核任务版本。
4. **一项同时有几位技师的**，只换 `fromPersonnelNo` 那一位。接手的人不能已经在做这一项。
5. **多位技师的参与记录**：现在开工只给点开工的那个人建参与段，本文不改。换掉的是没有参与段的那位时，接手的人在服务中会新建一段，没有上一段可接。

### 规则：参与时间与指定标记

6. 暂停时结束当前的参与段，恢复时另起一段（Q3）。这样各段加起来就是实际做的时间。
   - 上线时已经暂停的任务，那一段还开着，恢复时继续用它，不重复建。
7. 换人时，服务中的：前一位的段结束，后一位新开一段，写上一段编号。暂停中的：前一位的段在暂停时已经结束，后一位等点恢复时才开始。
8. 换人原因写在前一位最后一段的 `handover_reason`。提前结束的原因也写在这里。正常完工仍写 `TASK_DONE`，暂停写 `TASK_PAUSED`，这两个改为常量。
9. 接手后没动手又交出去的，没有参与段，只在占用分段里看得到。他没有做，业绩不该算他。
10. 指定标记按段算，沿用开工时的公式：这一段的人就是顾客在预约里指定的人，记 1，否则记 0。前一位已经记的 1 不改。预约项目上的 `requested_personnel_no` 保留顾客原来的选择，什么时候写、写什么见 §9。

### 规则：请假、停约、停用

| 情况 | 结果 |
|---|---|
| 接手的人那段时间请了假 | 不能接。人其实来了，先撤掉或改短请假 |
| 当前技师请了假或已停用 | 可以交出，只核接手的人。停用的人登录不了，由前台操作 |
| 全店停约 | 已在店里的客人仍可换人（Q2）。停约是不接新的客人，这位已经在做了 |
| 接手之后才设的请假 | 不自动撤换，与已约的单同一口径 |

请假那份给了两种取法：`windows` 扣掉请假和停约，`rosterWindows` 是原样班表。按 Q2，换人只扣请假，要在引擎内部加第三种 `WindowSource`，复用同一个 `subtract`，只传请假的记录。

### 规则：提前结束

11. 服务中、暂停中都可以，不要求步骤做完。没开工的不行，那是撤项或退款。
12. 一次写完：`done_qty` 记 `doneQty`，`voided_qty` 记剩下的，写 `finished_at`。没做完的步骤记 `SKIPPED`，已完成的不动。开着的参与段结束。
13. `doneQty` 大于 0 记 `DONE`；等于 0 记 `VOIDED`（Q4）。等于 0 用在点错开工，或客人刚开始就走。
14. 占用用现有的 `end` 结束，剩下的时段立即可约。
15. 之后与完工共用一段收尾：全部任务都了结，就冻结范围、工单进入服务完成、收掉整张占用，可以关单。还有没做的，工单继续。
16. 结束后不能改数量，也不能重新开始。客人回来补做归 2.20。

### 谁在读完工结果

| 读的地方 | 提前结束后 | 换人后 | 要不要改 |
|---|---|---|---|
| 关单 `closeFrozenScope` | 绑定数量对不上，关不了 | 参与段都结束就能关 | **改**：绑定数量改为与 `qty` 比。`done_qty` 大于 0 且 `voided_qty` 大于 0 的情况以前不存在，不影响现有数据 |
| 工单收尾 `finishIfSettled` | `DONE`、`VOIDED` 都算了结 | 不影响 | 不改 |
| 整单退款 `onRefunded` | 只作废没开工的，已结束的不动 | 不影响 | 不改 |
| 退款后收尾 `settleVoided` | 一点没做的与没开工的混在一起时会卡住 | 不影响 | **改**：工单还没开工才作废；已开工的走 `finishIfSettled`；已了结的不再处理 |
| 只退一项 `voidRefundedLines` | 见下方风险 | 不影响 | 本文不改，写进 2.20 |
| 向零售记履约 `PricedCheckout.fulfill` | 会报小数份，见下方风险 | 不影响 | 本文不改，启用前要先解决 |
| 收退款待办 | `DONE` 不进；一点没做的，工单已收尾且没有占用，也不进 | 不影响 | 不改 |
| 排班报表 `reportPersonnelCounts` | 不影响 | 读的是安排。没开工的换人会算到新技师；已开工的换人仍算原技师 | 不改，报表是「安排了几项」；实际做的看参与段 |
| 加项的可开始时间 `busyUntil` | 仍按原来的预计结束 | 仍按原来的预计结束 | 不改；提前结束后偏保守 |
| 业绩（2.28） | 按 `done_qty` | 按参与段，每段有人、时长、指定标记 | 以后做，不能读安排 |

**风险一：按份数退会误伤别的项目。** 不按试算建的订单，同一商品的几份合在一行。A 做了一半，B 没开工，这时退「一份」，系统认不出退的是 A，会把 B 作废。现在 A 做完再退一份也是这样。所以 2.20 做好之前，做过一部分的要**按金额退**，不要按份数退。

**风险二：小数份的履约没走通过。** 只有按试算建的单才报履约，现在没有门店启用。读零售代码得出：报 0.5 份后，订单停在部分完成；退掉这一份，零售会判为完成；只退金额则不会完成，美业每 30 分钟复查一次。这些是读代码的推断，**没有验证**，零售是否接受小数份也没有验证。启用试算之前要先定下来，记到 2.20。

### 并发、重试与失败

- **锁的顺序不变**：预约 → 工单 → 任务 → 占用 → 资源按编号。
- **两人同时操作**：任务版本号只让一个成功，另一个得 10409，刷新再来。换人与完工、暂停同时发生也一样。
- **两张单抢同一位接手的人**：引擎锁住技师后再核有没有空，后到的得 `STAFF_UNAVAILABLE`。
- **与设请假同时发生**：不加锁，可能刚好都成功，与请假那份规则 5 相同。
- **重复提交**：沿用任务行上的请求键。这两个动作要先认重复，再核是不是本人，否则前一位重试会得到 403。请求键里含操作人，别人用不了。任务行只记最近一次，接手的人动过之后再重试旧请求，得 403 或 10409，不会重复执行。
- **失败**：任务、参与段、占用、安排在同一个库、同一个事务，任何一步不成就全部不动。提前结束后的履约在事务外，失败由现有恢复任务重试。

### 旧版 Pocket

读 Pocket `main@c34a6d31` 得出，没有在真机上试：

- 状态都是认得的，不会崩。
- 提前结束的显示「已完成」，看不出只做了一部分。
- 换人后，新技师的「我的」里会出现这一项，前一位的刷新后消失；前一位没刷新就点，得到 403。
- 后端先上，Pocket 后上。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api/.../dto/` 下 `AssignServiceTaskReq`、`StopServiceTaskReq`、`AssigneeCandidateVO` | 三个接口的契约 |
| 修改 | `beauty-api/.../service/` 任务流程接口、`beauty-web` 对应控制器 | 加三个方法 |
| 新增 | `beauty-core/.../service/impl/TaskReassignment.java` | 换人：核对、写任务安排、参与段、新安排版本。不塞进已经较长的任务流程类 |
| 修改 | `ServiceTaskWorkflowServiceImpl.java` | 提前结束；暂停、恢复时处理参与段；完工与提前结束共用收尾；能管预约的人也能操作 |
| 修改 | `booking/BeautyBooking.java`、`booking/service/BeautyBookingService.java` | 两个换人方法：已开工的 `handOver`，没开工的 `reassignItem`；查可接手的人共用同一段核对 |
| 修改 | `booking/mapper/BookingMappers.java` | `insertSegment` 补写上一段编号和原因 |
| 修改 | `mapper/BeautyMappers.java` | 提前结束、跳过步骤、改任务安排三条更新；`closeFrozenScope` 改绑定数量的比较 |
| 修改 | `StoreSaleCheckout.java` | `settleVoided` 按工单状态分开 |
| 修改 | `entity/BtyServiceParticipation.java`、安排版本实体 | 原因与 `CHANGE_STAFF` 常量 |
| 修改 | Pocket `feature/beauty`、`BeautyGlue` | 见下 |

### Pocket

- **服务单（B02、B03）**：服务中、暂停的项目多两个操作「換技師」「提前結束」；没开工的只有「換技師」。做过一部分的显示「已做 50%」。
- **換技師**：列出可接手的人，选一位，填原因。没有人能接时说明原因，可以先暂停。
- **提前結束**：选做了多少，给「沒做」「25%」「50%」「75%」和自填，填原因，确认后提交。提示「剩餘部分是否退款請另外處理」。
- **「我的」（M14、B23）**：任务上加同样两个操作，点进同一个页面。M14 现在的操作只能直接提交、不能带输入，所以改为跳转，不改那套通用按钮。

### 不做

- 退款金额、补做、审核：2.20。
- 业绩怎么分给几位技师：2.28。
- 超时、没人接手的提醒，通知技师或顾客：2.30、2.29。
- 换房间、中途再加一位技师一起做。
- 接手的人确认、顾客签字确认。
- 改正已经结束的数量。

### 实施顺序

1. 请假分支合入后开工。先写会失败的用例：做了一部分关不了单（AC10）、退款后工单卡住（AC11）。
2. 提前结束：任务、步骤、收尾、关单、退款收尾。
3. 暂停与恢复的参与段。
4. 引擎换人，先已开工，后没开工；再接任务流程和可接手名单。
5. Pocket。
6. 更新对齐 Q20，节点 N506、N507，功能 H04、H05、N03，场景 S21、S22，以及请假 TDD 里「开了单、付了」那一行。

第 2 步与第 3、4 步互不依赖，可以分两次交付。

## §5 对账三 · 实现 → 需求（测试）

连本机 MySQL 的在 `ServiceTaskHandoverIT`（换人，24 条）与 `ServiceTaskStopIT`（提前结束，10 条）；没写类名的都在这两个里。Pocket 的写明 Pocket。

| AC | 测试 |
|---|---|
| AC1 | `runningTaskIsHandedOverAndFinishedByTheNext`、`pausedTaskIsHandedOverAndResumedByTheNext`、`taskCanBeHandedBack`、`onlyTheNamedTechnicianIsReplaced` |
| AC2 | `assigneeMustBeEmployedSkilledAndFree`（逐项拒绝，并核对一行都没改） |
| AC3 | `candidatesAreThoseWhoCanTakeOverNow`；Pocket `handoverThenStopFromServiceOrder`、`handoverExplainsRefusals` |
| AC4 | `runningTaskIsHandedOverAndFinishedByTheNext`（两段首尾相接、前一位的时段放出）、`overdueTaskNeedsOnlyTheCurrentSlot` |
| AC5 | `runningTaskIsHandedOverAndFinishedByTheNext`（每人一段、写上一段与原因）、`pauseIsNotCountedAsWork`、`participationLeftOpenBeforeUpgradeIsReused` |
| AC6 | `designationBelongsToEachPart` |
| AC7 | `paidUnstartedTaskChangesTechnicianWithoutRefund`、`unstartedTaskPartlyPastItsSlotTakesOnlyTheRest`、`unstartedTaskPastItsSlotStartsFromNow`、`elapsedTaskMovesItsRoomToo`、`technicianCanChangeWhilePaymentIsPending` |
| AC8 | `assigneeOnLeaveIsRefused`、`suspendedTechnicianCanStillBeReplaced`、`closedStoreStillAllowsHandover` |
| AC9 | `stoppedTaskRecordsDoneAndUndone`（含没做的步骤记 `SKIPPED`）、`doneQuantityMustBeLessThanTheWhole`；Pocket `handoverAndStopSendWhatTheContractSays` |
| AC10 | `stoppedTaskFreesTheRestAndOrderCloses`、`otherTasksContinueAfterOneStops` |
| AC11 | `startedButUndoneTaskIsVoidedAndOrderFinishes`、`refundAfterUndoneTaskDoesNotLeaveOrderStuck` |
| AC12 | `technicianHandlesOnlyOwnTasksAndManagerAny`、`technicianHandsOverOnlyOwnTasks`；路径与内容：`BeautyNoIdPathTest#service_tasks_are_reassigned_and_stopped_through_flat_bodies` |
| AC13 | `sameKeyStopsOnce`、`sameKeyAppliesOnceEvenAfterHandover`、`handoverAndPauseAtOnceLetOneThrough`、`twoOrdersCannotTakeTheSameTechnician` |
| AC14 | 没有单独的测试：没加状态，`ServiceTaskStopIT` 核的都是原有的 `DONE`、`VOIDED`。新版显示：Pocket `stoppedTaskShowsHowMuchWasDone`、`handoverAndStopOpenFromMyTasks`、`linksFollowTheTaskState` |
| AC15 | `thoseWhoCannotTakeOverComeWithTheReason`、`reasonsAreTheSameWhileServing`、`busyRoomIsNotBlamedOnTheTechnician`、`technicianHandsOverOnlyOwnTasks`；参数与返回：`BeautyNoIdPathTest#service_tasks_are_reassigned_and_stopped_through_flat_bodies`；Pocket `candidatesCarryWhyTheyCannot`、`thoseWhoCannotTakeOverAreListedWithTheReason`、`nobodyCanTakeOverSaysWhy` |

结果（2026-12-23，本机）：

- 美业 `beauty-api`、`beauty-core` 共 488 条，3 条失败；`beauty-server` 与渠道，加两个相关的 IT，共 116 条，1 条失败、1 条跳过；`beauty-web` 全过。**这 4 条失败是请假那次就登记过的旧问题**，没有修：`ServiceTaskStartGateIT` 三条，`BeautyStandaloneEndToEndIT.policyAndDefinitionUseSameDurableContractsAcrossStandaloneHttp`。
- 故意改坏引擎三处（只扣停约不扣请假、分段过滤、抵扣原占用），`closedStoreStillAllowsHandover`、`elapsedTaskMovesItsRoomToo`、`taskCanBeHandedBack` 分别变红，改回后通过。
- Pocket `feature:beauty` 167 条、`feature:staff` 76 条、`core:common` 77 条、`app` 229 条全过；接口清单校验通过；新页面看过截图。
- **没有验证**：没连真后端与 .81，没在真机或模拟器上走过；旧版 Pocket 的表现是读代码得出的。

## §6 对账二 · 设计 → 实现

ai-shop `9c8c6abd4`，31 个文件，1926 增、174 删；Pocket `dcc6cb70`，23 个文件，839 增、166 删。没动宿主模块、迁移和库表。与设计不同的有这几处：

| 处 | 设计 | 实现 |
|---|---|---|
| 「我的任务」接口 | 没提 | `GET /biz/x/beauty/work-order/my-tasks` 每条多一个 `personnelNo`，即本人编号。技师读不到工单，不知道自己是谁就填不了 `fromPersonnelNo`。旧版 Pocket 不读它 |
| 没开工的新时段怎么算 | 写在引擎里 | 单独成 `booking/policy/ItemReplacement`，名单与提交共用 |
| 写新安排 | 仿照加项再写一份 | 加项原来那段提到 `AppointmentPersistence.advance`，两处共用 |
| Pocket 入口 | B03 | B02、B03 都有。B02 是服务中的单，多数时候在那里操作。新页面编号 B27、B28 |
| Pocket 从「我的」进 | M14、B23 | 都有。技师角色没有看预约的权限，看不到 B23，实际走 M14 |

**发现、没有改的**：`bty_appointment_item.requested_personnel_no` 只有测试写过，生产代码从没写。所以指定标记（AC6）算法是对的，但线上目前都是 0。业绩（2.28）要用指定标记之前，得先在预约和开单时写上顾客指定的人。12-23 已补顾客端，店里那几处还缺一个区分，见 §9。

## §7 用户确认（2026-12-23，都按建议）

| # | 问题 | 决定 |
|---|---|---|
| Q1 | 没开工的换技师，这次一起做吗 | 一起做。否则已付款又遇到技师请假、离职，只能退款重加 |
| Q2 | 全店停约时，已在店里的客人还能换技师吗 | 能。停约只挡新的客人 |
| Q3 | 暂停的时间算不算技师的参与时间 | 不算。等颜色上色时技师常去做别的客人；要算的话，业绩会重复计时 |
| Q4 | 开了工但一点没做，允许记 0 吗 | 允许，记为作废。否则点错开工只能谎报做了一点 |
| Q5 | 做了多少用什么记 | 按比例，给 25%、50%、75% 和自填。按步骤或按分钟算都不能代表做了多少 |

## §8 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-22 | 建档，待评审 | 任务 2.14、2.15 |
| 2026-12-23 | Q1–Q5 都按建议定，设计不变 | 用户确认 |
| 2026-12-23 | 实现；「我的任务」加 `personnelNo`，其余差别见 §6 | 技师不知道自己的编号，换不了人 |
| 2026-12-24 | 补 §10：接不了手的也列出来，带原因（任务 6.3） | 名单为空时店员不知道为什么 |
| 2026-12-23 | 补 §9：顾客指定的技师写进预约项目（任务 2.39） | 指定标记的源头字段没人写 |

## §9 顾客指定的技师从哪里来（任务 2.39）

端点、请求、库表都没变。已实现，已推送 v2（2026-12-23），未部署。

### 各处写什么

| 入口 | 请求里有什么 | `requested_personnel_no` 写什么 |
|---|---|---|
| 顾客端预约 `PreviewMyAppointmentReq` | `requestedPersonnelNo`，就是顾客指定的人 | 每一项都写他；没填就留空 |
| 顾客端改约 `PreviewMyAppointmentChangeReq` | 同上；改约要把项目、时间、技师重新说一遍 | 按这一次说的写：换了人写新的，没填就清空 |
| 店里预约 `PreviewAppointmentReq` | `requestedAssignments`，只说由谁做 | 留空 |
| 店里改约、换技师 `PreviewAppointmentChangeReq`；到店开单时换人 `OpenAppointmentWorkOrderReq` | `assignments`，只说由谁做 | 同一项目沿用顾客原来的指定，添的项目留空 |
| 现场开单 `ReceiveWalkInReq` | `assignments`，只说由谁做 | 留空 |
| 加项 `AddWorkOrderItemReq` | `personnelNo`，只说由谁做 | 留空；原有各项不动 |
| 服务中换技师 `service-task/assign` | 换成谁 | 不碰这一列 |

- 同一项目约了几份的，按先后一一对应沿用。
- 顾客端指定的人记在那一版安排的快照里（`requestedPersonnelNo`），确认时写到各项。快照是内部存储，不对外返回。旧快照没有这一格，读出来为空。
- 已有的预约不补写：当时没记，事后分不出是指定还是系统排的。

### 缺口：店里分不出「顾客指定」和「店里安排」

现在只找到 Pocket 在调预约接口。下面几处补上之前，店里建的单指定标记仍然都是 0。

| 处 | 现状 | 为什么不能直接当成指定 |
|---|---|---|
| B12 代客预约 | 有「不指定」和技师名两种选法，后端收到的只有人 | 从时间线某位技师的空格点进来，会自动选中这位，不是顾客说的 |
| B12 改约 | 自动选中原来排到的技师 | 原来是「不指定」、系统排的，改个时间就会变成指定 |
| B04 换技师 | 与改约走同一个接口 | 这是店里换人，不能算顾客指定 |
| 现场开单 | 必须选一位有空的技师，没有「不指定」 | 店员选谁都得选一位 |
| B02 加服务 | 有「不指定」和技师名 | 选了人可能是顾客要的，也可能是店员派的 |
| 顾客端 H5 | 接口有，仓库里没找到调用它的页面；`MyAppointmentDetailVO` 不返回原来指定的人 | 做改约页时要先能读到原来的指定，否则只改时间也会把指定清掉 |

已定（用户 2026-12-23，任务 2.40）：默认不算，加一个「顧客指定」开关，打开才算；改约、换技师沿用原来的。见 [TDD-美业店里标明顾客指定](./TDD-美业店里标明顾客指定.md)。

### 对账

| 要求 | 测试 |
|---|---|
| 顾客指定的写上，不指定的留空 | `AppointmentBusinessIT#consumerChoiceOfTechnicianIsKeptOnEveryItem` |
| 顾客改约按新的算 | `AppointmentBusinessIT#consumerChangeReplacesTheChoiceOfTechnician` |
| 店里改约换人不改顾客的选择 | `AppointmentBusinessIT#storeChangeKeepsTheCustomersChoice`、`ReceptionBusinessIT#reassignsCheckedInWithFrozenRules` |
| 店里建的不冒充指定 | `AppointmentBusinessIT#storeBookingDoesNotClaimTheCustomerChose` |
| 加项留空，原来那项不动 | `WorkOrderItemIT#addedItemIsScheduledPaidServedAndClosed` |
| 从预约到开工，指定记 1；系统排到同一个人记 0 | `ServiceTaskWorkflowIT#startPauseStepCompleteAndClose`、`#technicianPickedBySystemIsNotDesignated` |
| 服务中换人，前一位记 1、后一位记 0，原选择不变 | `ServiceTaskHandoverIT#designationBelongsToEachPart` |

2026-12-23 beauty-core 全部测试 491 条，488 条通过。剩下 3 条是 `ServiceTaskStartGateIT` 数向零售查询的次数，多了一次；没改之前的代码上同样失败，与本节无关。

## §10 接不了手的也列出来，说清原因（任务 6.3）

名单为空时，App 只说「現在沒有人能接手」，店员看不出是没排班、不会做，还是剩下的班不够。最常见的是过了预约时间的单：换人后从此刻按原时长重排，接手的人快下班了就不列出来。**规则不改**，只把原因说出来。

### 契约

`GET /biz/x/beauty/service-task/assignee-candidate/list` 加一个可选参数，返回的每一行加一格：

| | 不传 `includeUnavailable`，或传 `false` | `includeUnavailable=true` |
|---|---|---|
| 列谁 | 只列现在能接手的，与原来完全相同 | 先列能接手的，再列接不了的；两段各自按名字排 |
| `personnelNo`、`displayName` | 不变 | 不变 |
| `unavailableReason` | 没有这一格 | 能接手的没有这一格；接不了的是下表之一 |

用参数而不是直接多列几行：返回体是数组，线上的旧版 App 会把列出来的每一位都当成能接手。新版 App 连旧后端时，参数被忽略，得到的是原来的名单，照旧显示。

| `unavailableReason` | 什么时候 | App 显示 |
|---|---|---|
| `OFF_DUTY` | 要接手的那一刻不在班：今天没班、已经下班，或还没上班 | 這段時間不在班 |
| `SHIFT_TOO_SHORT` | 接手时在班，班次不够做完整项 | 剩下的班次不夠做完 |
| `ON_LEAVE` | 有班，但请了假。只说请假，不带事由 | 請假 |
| `SKILL_MISSING` | 不会做这个项目 | 不會做這個項目 |
| `BUSY` | 那段时间有别的安排。不说是谁的 | 時間被占 |
| `SHARED_RESOURCE_UNAVAILABLE` | 不是他的问题：整项要重排，而同一项目的房间、设备或另一位技师没空 | 同一項目的房間、設備或另一位技師沒空 |
| `OTHER` | 其他，例如门店暂停营业 | 現在不能接手 |

App 认不得的原因按 `OTHER` 显示，以后可以再加。

### 规则

1. **原因就是准入第一处不过的地方。** `admitTakeover` 拒绝时带上是哪个资源、为什么；查名单和提交走的是同一段，没有另写判断。一个人有好几处不满足时只说第一处：按时间一格一格先看班表与请假，再看会不会做，最后看有没有被占。
2. **不过的是别的资源时，不算在这位技师头上**，记 `SHARED_RESOURCE_UNAVAILABLE`。
3. 几位一起做、由能管预约的人换的，能换下其中任何一位就算能接手；都不行时，说的是换下第一位时的原因。
4. **不增加查询**：班表和请假原来就读，原因用同一份数据算。带不带参数，每位技师查的次数一样。
5. 权限不变：看得到原来名单的人，才看得到原因。
6. 不列的人：正在做这一项的、已停用的、不在本店任职的。

### 模块

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api/.../dto/AssigneeUnavailableReason.java` | 原因 |
| 修改 | `beauty-api/.../dto/AssigneeCandidateVO.java`、`ServiceTaskWorkflowService.java`、`BizWorkOrderController.java` | 加一格、加一个参数 |
| 修改 | `booking/BeautyBooking.java` 与实现 | `canHandOver`、`canReassignItem` 改为 `handOverObstacle`、`reassignObstacle`：返回为什么不行，行就为空 |
| 修改 | `TaskReassignment.java` | 名单带原因、按能不能接分两段 |
| 修改 | Pocket B27（`ServiceTasks.kt`、`ServiceTaskEdit.kt`） | 接不了的置灰、写原因；都不能接时的提示指向下面的原因 |

库表、权限码、配置、错误码都没变。
