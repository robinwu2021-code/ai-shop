# TDD-美业服务执行开工完工

> 档位：1 · 依据：[美业-交易边界与剩余任务清单](美业-交易边界与剩余任务清单.md) §4 H1、§9 P1-1；[TDD-美业系统-共用商品订单与服务工作流](TDD-美业系统-共用商品订单与服务工作流.md) §1.6–§1.7（状态机、B04）
> 产出：本文件 · 状态：**草稿（2026-12-08），§7 的问题待用户确认后开工**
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
| AC1 | `ServiceTaskWorkflowServiceImpl.start` → `ServiceTaskMapper.changeStatus(PENDING→IN_SERVICE)`、新增 `WorkOrderMapper.markInService`、`AppointmentMapper` 状态、`BeautyBookingService.start` |
| AC2 | 同上 `changeStatus(IN_SERVICE↔PAUSED)` |
| AC3 | 新增 `ServiceStepMapper.insertForTask`（开工时建）、`startNext`；已有 `completeStep` |
| AC4 | 已有 `ServiceTaskMapper.recordCompletion`、`ServiceParticipationMapper.endParticipation` |
| AC5 | 新增 `WorkOrderMapper.finishService`（复用 `freezeScope` 后置状态）、`BeautyBookingService.end` |
| AC6 | 已有 `WorkOrderMapper.closeFrozenScope`（关单条件改用工单自己的常量） |
| AC7 | 行业库防重：新表 `bty_service_action`（一动作一行，`request_key_hash` 唯一、`request_hash` 比对），与工单写入同一本地事务 |
| AC8 | 读 `ServiceExecutionFenceMapper.findTask`，状态须 `EXEC_READY` |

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
| `POST /biz/x/beauty/work-order/task-starts` | `workOrderNo, taskNo, expectedVersion`（PENDING 开工或 PAUSED 恢复） | 工单视图 `WorkOrderVO` |
| `POST /biz/x/beauty/work-order/task-pauses` | `workOrderNo, taskNo, expectedVersion` | `WorkOrderVO` |
| `POST /biz/x/beauty/work-order/step-completions` | `workOrderNo, taskNo, stepNo, expectedVersion, result`（JSON 对象，可空对象） | `WorkOrderVO` |
| `POST /biz/x/beauty/work-order/task-completions` | `workOrderNo, taskNo, expectedVersion` | `WorkOrderVO` |
| `POST /biz/x/beauty/work-order/closures` | `workOrderNo, expectedVersion` | `WorkOrderVO` |

都要 `Idempotency-Key`；网关已登记 `/biz/x/beauty/.+`，不用改。前四个按 `biz:service:task:self`（本人任务），关单按店长权限（与建单同一个，见 §7 Q3）。

### 2.2 状态机（一套，替代 DDL 注释）

- 任务：`PENDING → IN_SERVICE ⇄ PAUSED → DONE`；开工前可 `VOIDED`（本 TDD 不加作废入口）。
- 步骤：开工时按定义版本的步骤模板建行，第一步 `DOING`、其余 `TODO`；`completeStep` 后下一步 `TODO → DOING`。
- 工单：`OPEN → IN_SERVICE`（第一个任务开工）`→ SERVICE_FINISHED`（全部任务 DONE/VOIDED，同时冻结范围）`→ CLOSED`。新增工单常量 `BtyWorkOrder.SERVICE_FINISHED`，关单 SQL 改用它（值仍是 `FINISHED`，不改数据）。
- 预约：`ARRIVED → IN_SERVICE`（工单进入服务）`→ COMPLETED`（关单）。

### 2.3 一次动作怎么写（一个行业库本地事务）

锁序沿用现有约定：工单根 → 任务 → 步骤/参与。每个动作：
1. 防重：按 `(entity, request_key_hash)` 查 `bty_service_action`；同参回存的结果，异参 409。
2. `requireSelf` 判本人任务；锁工单与任务，比对 `expectedVersion`。
3. 开工（PENDING）：执行围栏须 `EXEC_READY`（AC8）→ `changeStatus` → 建步骤 → 工单第一次开工时 `markInService`、预约 `IN_SERVICE`、`BeautyBookingService.start`（引擎在同一行业库，同一事务）。
4. 完成步骤：`completeStep` → `startNext`。
5. 完工：`recordCompletion(qty - voided - done)` → `endParticipation`（本人在该任务未结束的段）→ 若工单下任务全 DONE/VOIDED：`freezeScope` + `finishService`、`BeautyBookingService.end`。
6. 关单：`closeFrozenScope`，预约 `COMPLETED`。
7. 写 `bty_service_action`（结果快照），提交。

任何一步影响 0 行就整笔回滚，回 409（版本或前态不符）。

### 2.4 新表 `bty_service_action`（行业库，1 档，DDL 走 P1-4 一起上 .61）

`tenant_no, entity_no, store_no, action_no, work_order_no, task_no, action（START/PAUSE/STEP/COMPLETE/CLOSE）, request_key_hash, request_hash, actor_no, result_snapshot, created_at`；唯一键 `(tenant_no, entity_no, request_key_hash)`。只插不改。理由：现有防重都在行业库本地（ADR / TDD-美业预约收口行业库 §2.3 不再写 `sys_idempotent`），动作与状态写在同一事务里才不会出现「状态已改、回执未写」。

### 2.5 分批计划（每批单独提交，本地 v2，不推送）

| 批 | 内容 | 测试 |
|---|---|---|
| E1 | 设计 DDL `06-n_industry.sql` 与测试行业库 `V2` 加 `bty_service_action`；实体、Mapper；`startNext`、`insertForTask`、`markInService`、`finishService` | `BeautyIndustryDatabaseIT` 认得新表 |
| E2 | `ServiceTaskWorkflowService`：开工、暂停/恢复、完成步骤、完工、关单；防重 | 新 `ServiceTaskWorkflowIT`（真 MySQL）：AC1–AC8 各一条 |
| E3 | 五个端点、请求 DTO、`BeautyArchitectureTest` 端点数、API 清单 | `BizWorkOrderController` 切片测试；`check-app-backend-orphan` 登记（Pocket 接上前） |
| E4 | 状态常量对齐（M4）：工单常量、DDL 注释 | 闸门全绿 |

## §3 选型

- 防重放行业库新表，不复用宿主 `RequestIdempotencyPort`：后者写主库，与工单不在一个事务（H3 的同一个坑）。
- 不新增「开始步骤」端点：步骤顺序是强制的，开始下一步由完成上一步隐含，少一个可出错的入口。
- 完工一次做完全部剩余数量：美业任务 `qty` 通常为 1，部分完工没有需求（§7 Q2）。

## §4 风险

- 资源引擎 `start` 要求当前时间落在占用区间内（`now.isBefore(startAt)` 被拒）：提前开工会失败。按 §7 Q1 定。
- 直客单若没有占用（不应发生，B24 有），开工时跳过资源引擎并记日志。
- `.61` 要加一张表：随 P1-4 一起报批。

## §5 对账三 · 实现 → 需求（实现后回填真实输出）

待 E2 回填。

## §6 对账二 · 设计 → 实现

待实现后贴 `git show --stat`。

## §7 待用户确认

| # | 问题 | 默认（不回复就按它做） |
|---|---|---|
| Q1 | 早于预约时间开工：资源引擎现在拒绝。要不要允许提前开工？ | 不允许，按引擎现有规则，前端提示「未到预约时间」 |
| Q2 | 完工是否支持部分数量（如 3 次疗程做 1 次）？ | 不支持，一次完工全部剩余数量 |
| Q3 | 关单谁能做？ | 与建单同一权限（店长/前台），技师不能关单 |
| Q4 | 暂停是否释放资源？ | 不释放，占用保持到完工 |
