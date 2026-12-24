# TDD-美业服务执行开工完工

> 档位：1 · 依据：[美业-交易边界与剩余任务清单](美业-交易边界与剩余任务清单.md) §4 H1、§9 P1-1；[TDD-美业系统-共用商品订单与服务工作流](TDD-美业系统-共用商品订单与服务工作流.md) §1.6–§1.7（状态机、B04）
> 产出：本文件 · 状态：**已实现（2026-12-09）**。§7 四问用户 12-09 按默认定；防重由「新表」改为「业务行上两列」（见 §2.4）。
> 范围：只动美业插件与 `n_industry`。交易侧「服务完成」事实（清单 P4-1）不在本 TDD。

## 起因

先付链在「开工前准备」之后断了：任务没有开工、暂停、完工的入口，步骤行从来没有被创建，资源占用不会开始或结束，工单停在 `OPEN`。
结果是任务停在 `PENDING`、占用停在 `CONFIRMED`、工单停在 `OPEN`，提成、耗料结算、资源释放都没有依据；Pocket #74 已把结账页改成只读，等后端提供开工和完工动作。

## 验收标准

| # | 验收 |
|---|---|
| AC1 | 已准备执行的任务，本人（`biz:service:task:self`）能开工；工单随第一个开工的任务进入 `IN_SERVICE`，预约进入 `IN_SERVICE`，资源占用开始 |
| AC2 | 进行中的任务能暂停、能恢复；暂停不释放资源占用 |
| AC3 | 开工时按定义版本的步骤模板建步骤行，第一步 `DOING`；完成一步，下一步自动 `DOING`；不能跳过未完成的前一步 |
| AC4 | 全部步骤完成后才能完工；完工写完成量与完工时间，任务 `DONE`，本人的服务参与段结束 |
| AC5 | 工单下所有任务 `DONE` 或 `VOIDED` 时，工单冻结范围并进入 `SERVICE_FINISHED`，资源占用结束（`rsv_booking` 结束、资源释放） |
| AC6 | 工单 `SERVICE_FINISHED` 后能关单（`CLOSED`）；关单前核对全部任务、绑定数量与参与段（沿用 `closeFrozenScope` 的条件）；预约进入 `COMPLETED` |
| AC7 | 每个动作带 `Idempotency-Key` 与期望版本：同键同参重放回原结果，同键异参 409，版本不对 409；冷启回读结果一致 |
| AC8 | 未付款或未准备执行（执行围栏不是 `EXEC_READY`）的任务开工被拒，说明原因 |

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `ServiceTaskWorkflowServiceImpl.start` → `ServiceTaskMapper.changeStatus(PENDING→IN_SERVICE)`、新增 `WorkOrderMapper.markInService`、`AppointmentMapper.advanceService`、`BeautyBookingService.start`；开工时为本人建参与段（`ind_assignment`，原来没有任何写入方） |
| AC2 | 同上 `changeStatus(IN_SERVICE↔PAUSED)` |
| AC3 | 开工时按冻结快照的步骤模板插入步骤行（第一步 `DOING`）；新增 `ServiceStepMapper.startStep`；已有 `completeStep` |
| AC4 | 已有 `ServiceTaskMapper.recordCompletion`、`ServiceParticipationMapper.endParticipation` |
| AC5 | 新增 `WorkOrderMapper.finishService`（复用 `freezeScope` 后置状态）、`BeautyBookingService.end` |
| AC6 | 已有 `WorkOrderMapper.closeFrozenScope`（关单条件改用工单自己的常量） |
| AC7 | 动作改哪一行，就在哪一行记键与参数摘要：任务四个动作记在 `bty_service_task.action_key_hash/action_hash`，关单记在 `bty_work_order` 的同名两列；与状态写入同一本地事务（`stampAction`） |
| AC8 | 读 `ServiceExecutionFenceMapper.findTask`：意向 `PREP_SEEN`、许可 `PREPARED`、无暂停意向、绑定版本一致（`EXEC_READY` 是开工原件行的状态，围栏上对应的是这两个值） |

## §1 现状与影响面

- 端点：`/biz/x/beauty/work-order/*` 已有建单、读单、提交、开工前准备、账单（`BizWorkOrderController`）。没有开工、暂停、完工、关单。
- Mapper：`changeStatus`、`recordCompletion`、`completeStep`、`closeFrozenScope`、`freezeScope`、`endParticipation` 已写好、有 SQL 守卫，**生产调用方 0**；没有建步骤、开始下一步、标工单 `IN_SERVICE` / `SERVICE_FINISHED` 的写法。
- 状态：任务建单时只写 `PENDING`（`WorkOrderCoordinator:637`）；DDL 注释写的 `TO_SOURCE/TO_EXEC/…` 是执行围栏的状态（`BtyServiceTask` 常量），不是任务状态（清单 M4）。工单关单 SQL 借用了任务常量 `SERVICE_FINISHED`。
- 资源引擎：`BeautyBookingService.start/end(scope, source, target, frozenPlan)` 按预约的占用（hold）整体开始、结束，一次预约一次；直客单也有预约与占用（B24）。
- 权限：`ServiceExecutionAccess.requireSelf` 按 `biz:service:task:self` 判本人任务，开工前准备已在用。
- 不受影响：预约、接待、提交、结账、开工前准备的现有行为；交易库。

## §2 方案

### 2.1 端点（路径不放编号，编号在请求体，照 TDD-美业接口路径不放编号）

| 方法 路径 | 请求体 | 回 |
|---|---|---|
| `POST /biz/x/beauty/work-order/task-starts` | `workOrderNo, taskNo, expectedTaskRevision`（PENDING 开工或 PAUSED 恢复） | 工单详情 `WorkOrderDetailVO` |
| `POST /biz/x/beauty/work-order/task-pauses` | `workOrderNo, taskNo, expectedTaskRevision` | `WorkOrderDetailVO` |
| `POST /biz/x/beauty/work-order/step-completions` | `workOrderNo, taskNo, stepNo, expectedTaskRevision, result`（JSON 对象，可省略） | `WorkOrderDetailVO` |
| `POST /biz/x/beauty/work-order/task-completions` | `workOrderNo, taskNo, expectedTaskRevision` | `WorkOrderDetailVO` |
| `POST /biz/x/beauty/work-order/closures` | `workOrderNo, expectedRevision` | `WorkOrderDetailVO` |

字段名跟详情对齐：任务的期望版本就是详情里任务的 `taskRevision`，关单的期望版本是工单的 `revision`（与已有的 `task-preparations`、`service-submissions` 同一套叫法）。四个任务动作都以任务版本为准：完成步骤也会推进任务版本，前端只需记一个版本号。

都要 `Idempotency-Key`；网关已登记 `/biz/x/beauty/.+`，不用改。前四个按 `biz:service:task:self`（本人任务），关单按店长权限（与建单同一个，见 §7 Q3）。

### 2.2 状态机（一套，替代 DDL 注释）

- 任务：`PENDING → IN_SERVICE ⇄ PAUSED → DONE`；开工前可 `VOIDED`（本 TDD 不加作废入口）。
- 步骤：开工时按任务冻结快照里的步骤模板建行，第一步 `DOING`、其余 `PENDING`；`completeStep` 后下一步 `PENDING → DOING`。现在每个定义只有一个步骤 `SERVICE`（`ServiceDefinitions.STEPS`），多步骤的写法已备好。
- 工单：`OPEN → IN_SERVICE`（第一个任务开工）`→ SERVICE_FINISHED`（全部任务 DONE/VOIDED，同时冻结范围）`→ CLOSED`。没开过工、任务因全额退款全部作废：`OPEN → VOIDED`（用户 12-22 定；同时冻结范围，和预约取消在同一事务，`StoreSaleCheckout#onRefunded`），之后不能开工、送审、加项、关单。新增工单常量 `BtyWorkOrder.OPEN/IN_SERVICE/SERVICE_FINISHED/CLOSED`，原来借用任务常量的三处 SQL 改用它（值仍是 `FINISHED`，不改数据）；任务常量 `BtyServiceTask.SERVICE_FINISHED` 删除，任务状态另立 `PENDING/IN_SERVICE/PAUSED/DONE/VOIDED`。
- 预约：`ARRIVED → IN_SERVICE`（工单进入服务）`→ COMPLETED`（关单）。跟着改两处读预约状态的地方：开工前准备接受 `IN_SERVICE` 的预约（同单第二个任务准备时预约已在服务中）；排班报表的到店人数、到店人员与热门项目把 `IN_SERVICE`、`COMPLETED` 也算作到店。

### 2.3 一次动作怎么写（一个行业库本地事务）

锁序沿用现有约定：工单根 → 任务 → 步骤/参与。每个动作：
1. 防重：任务（或关单时的工单）行上的 `action_key_hash` 等于本次键摘要时，参数摘要相同回当前详情，不同 409；锁行后再判一次。
2. `requireSelf` 判本人任务；锁工单与任务，比对 `expectedVersion`。
3. 开工（PENDING）：执行围栏须 `EXEC_READY`（AC8）→ `changeStatus` → 建步骤 → 工单第一次开工时 `markInService`、预约 `IN_SERVICE` → `BeautyBookingService.start`（每个任务都调，只开始这个项目的占用；引擎在同一行业库，同一事务）。
4. 完成步骤：`completeStep` → `startNext`。
5. 完工：`recordCompletion(qty - voided - done)` → `endParticipation`（本人在该任务未结束的段）→ `BeautyBookingService.end`（结束这个项目的占用）→ 若工单下任务全 DONE/VOIDED：`freezeScope` + `finishService`、`BeautyBookingService.finish`。
6. 关单：`closeFrozenScope`，预约 `COMPLETED`。
7. `stampAction` 在同一行记下键与参数摘要，提交。

任何一步影响 0 行就整笔回滚，回 409（版本或前态不符）。

### 2.4 防重两列（行业库，1 档；.61 脚本 `deploy/ume/beauty-execution-industry/01-action-columns.sql`，2026-12-10 已在 .61 执行）

草稿原拟新表 `bty_service_action`。实现时按用户 11-25 定的原则改掉：「数据库只存业务数据，防重属于功能能力，由应用层 + 业务行做，不建技术件」。
做法与门店策略修订行同一个思路（修订行就是回执）：动作改哪一行，就在哪一行记 `action_key_hash`（键摘要，含动作人的命名空间）与 `action_hash`（参数摘要）。

- `bty_service_task` 加两列：开工、暂停、完成步骤、完工记在这里。
- `bty_work_order` 加两列：关单记在这里。
- 代价：只认得**最近一次**动作的键。回应丢了立刻重试（常见情形）能重放；隔了别的动作再用旧键，按版本不对回 409，前端刷新即可。

设计 DDL（`06-n_industry.sql`、`retail-ddl/beauty-execution-tables.sql`）与测试行业库 V1 同步加列，两表 `status` 注释改成真实取值（M4）。

### 2.5 分批计划（每批单独提交，本地 v2，不推送）

| 批 | 内容 | 测试 |
|---|---|---|
| E1 | 设计 DDL 与测试行业库 V1 加两列；实体、常量；`startStep`、`markInService`、`finishService`、`stampAction`、`advanceService` | 集成测试建库即用新结构 |
| E2 | `ServiceTaskWorkflowServiceImpl`：开工、暂停/恢复、完成步骤、完工、关单；防重 | `ManualExecutionSourceIT$TaskWorkflow`（真 MySQL，复用开工前准备的夹具） |
| E3 | 五个端点、请求 DTO、装配 | 闸门 284 条；`check-app-backend-orphan --check` 未超基线 |
| E4 | 状态常量对齐（M4）：工单、任务、步骤、预约常量，DDL 注释 | 同上 |

实际一次提交完成四批（改动互相依赖，分开提交中间态编不过或测不了）。

## §3 选型

- 防重记在被改的业务行上，不复用宿主 `RequestIdempotencyPort`：后者写主库，与工单不在一个事务（H3 的同一个坑）；也不建专门的防重表（§2.4）。
- 不新增「开始步骤」端点：步骤顺序是强制的，开始下一步由完成上一步隐含，少一个可出错的入口。
- 完工一次做完全部剩余数量：美业任务 `qty` 通常为 1，部分完工没有需求（§7 Q2）。

## §4 风险

- 资源占用按**预约项目**开始和结束（2026-12-22 改，原来整张预约一起开始、全部做完才结束）：
  - 工单里第一个开工的项目要求此刻落在这张预约的任一段时段内，否则回 `ACTUAL_OUTSIDE_BOOKING`（§7 Q1 不允许提前开工）。**12-23 改为只拦提前**：晚于原时段也能开工，见 [全店排程与超时](TDD-美业全店排程与超时.md) §7 Q1；之后的项目不看时段，前一项超时或提前做完都能接着做。
  - 要用的技师、房间此刻须空着，提前做还不能占到别人约好的时段，否则回 `CAPACITY_UNAVAILABLE`。按此刻判断，不按五分钟一格：前一位超时，结束后下一位马上能开工。
  - 已作废、没开工的项目，作废时立即放掉自己的时段（用户 12-22 定；`BeautyBooking.releaseItem`，与作废同一事务），其他项目的占用不动；到店加项没有预约项目，跳过；释放被拒只记日志，退款照样记下。任务全部作废的，走整单释放、预约取消。`finish` 里仍会放掉剩下没开始的单元，作兜底。最后了结的若是作废（其余都已完工后整单退款），由退款那一步收尾工单（`ServiceCompletion#finishIfSettled`）；这时占用缺失、不是当前的或被拒，只记日志，工单照样收尾。
  - 没结束的服务占到预计结束时间（开工时已过预约结束的，按时长顺延）；超时占到此刻，不影响更晚的时段预约。
  - 用例：`BeautyBookingIT`、`StoreSaleCheckoutIT#prepaidAppointmentStartsBothItemsInTheirOwnWindows`、`#secondItemStartsLateAfterFirstOverruns`、`#voidedItemIsReleasedWhenTheRestFinishes`。
  - 限制：同一个项目内先后用到的不同技师或房间（服务定义 `offsetMin` 大于 0），仍从项目开工起一起算占用；步骤级占用等服务定义支持多步骤时再做。
- 工单没有来源预约时（不应发生，直客单也有预约与占用，B24），开工与完工不调资源引擎，也不推进预约。
- `.61` 两张表各加两列：脚本单列，报批；必须先于新包执行（§2.4）。

## §5 对账三 · 实现 → 需求（2026-12-09 真实输出）

`ManualExecutionSourceIT`（本机 MySQL 9.7，一次性库）：`Tests run: 31, Failures: 0, Errors: 0`，其中原有 26 条、新增 5 条：

| AC | 用例 |
|---|---|
| AC1、AC2、AC3、AC4、AC5、AC6 | `TaskWorkflow.startPauseStepCompleteAndClose`：开工 → 任务 `IN_SERVICE`、一个 `DOING` 步骤、技师 P 的参与段、工单与预约 `IN_SERVICE`、资源开始一次；暂停不调资源；恢复；步骤未完成时完工回 `STEPS_UNFINISHED`；完成步骤（结果 JSON 落库）；完工 → 任务 `DONE`、参与段结束、工单 `FINISHED` 且范围冻结、资源结束；别人（无店长权限）关单 403；店长关单 → `CLOSED`、预约 `COMPLETED`；关单同键重放回同一版本 |
| AC7 | `sameKeyReplaysDifferentRequestOrStaleVersionConflicts`：同键同参重放不重复建步骤、参与段、不重复开始资源；同键换动作 409；旧版本 409 |
| AC8 | `unpreparedTaskCannotStart`：未准备回 409 `EXECUTION_NOT_PREPARED`，不建步骤 |
| §7 Q1 | `bookingRefusalRollsBackTheWholeStart`：资源引擎拒绝（如 `ACTUAL_OUTSIDE_BOOKING`）时整笔回滚：任务、工单、预约原状，步骤与参与段 0 行 |
| 本人任务 | `unassignedTechnicianCannotStart`：未被安排的技师开工 403 |

资源引擎本身的开始与结束在 `BeautyBookingIT` 里测，这里用记录调用的引擎替身，只验工作流何时调它、被拒时是否回滚。

闸门（`scripts/check-beauty-plugin.sh`，在只含本改动的干净副本上）：284 条 *Test 全绿，embedded / standalone 装配通过。
美业集成测试全量（同一副本）：287 条，286 绿；红的 1 条是已登记的 `BeautyStandaloneEndToEndIT`（独立形态缺行业句柄，清单「P1 进展中新发现」）。

夹具顺带对齐生产：任务冻结的步骤模板由空改为 `[SERVICE]`（与种子定义、`WorkOrderPreparation` 的要求一致）；预约行带上开单时写入的 `work_order_no`。

## §6 对账二 · 设计 → 实现

见本提交的 `git show --stat`。未做：网关接口清单（`docs/api/网关接口清单*.md`，生成物）没有重生成——它在 HEAD 上已落后于许多无关端点，重生成会把别人的改动一起带进来，留给清单的维护者统一刷新。

## §7 待用户确认

| # | 问题 | 默认（不回复就按它做） |
|---|---|---|
| Q1 | 早于预约时间开工：资源引擎现在拒绝。要不要允许提前开工？ | 不允许，按引擎现有规则，前端提示「未到预约时间」 |
| Q2 | 完工是否支持部分数量（如 3 次疗程做 1 次）？ | 不支持，一次完工全部剩余数量 |
| Q3 | 关单谁能做？ | 与建单同一权限（店长/前台），技师不能关单 |
| Q4 | 暂停是否释放资源？ | 不释放，占用保持到完工 |

**用户 2026-12-09：四问都按默认。**

## §8 已知限制（实现时发现）

- 资源引擎按整个预约的占用开始，并要求当前时间落在**每一个**需求区间内。一张预约里有前后相接的两个项目（10:00–11:00、11:00–12:00）时，10:00 开第一个项目会因第二个区间未到而被拒。单项目预约不受影响。要支持，需要引擎按项目分段开始，记进清单另议。
