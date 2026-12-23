# TDD-美业下线不经预约开工单

> 状态：已实现，在分支 `claude/beauty-slots-9ec2d1`，未合并、未推送、未部署 · 2026-12-23 · 任务 2.37 · 问题 Q17 · 用户 2026-12-23 定：连同测试夹具一起改掉再删

## §1 要做什么

`POST /biz/x/beauty/work-orders` 可以不带预约号开工单，开出来的单没排人，付了钱也开不了工。
Pocket、H5、运营端都没有调它。约好的顾客走 `POST /biz/x/beauty/appointment/work-orders`，直客走 `POST /biz/x/beauty/walk-ins`。

| # | 验收 |
|---|---|
| AC1 | 这个接口和内部接口 `/internal/beauty/reception/openWorkOrder` 都没有了 |
| AC2 | 按预约开单、现场开单的行为不变：同键重放、并发、权限、改到店后的安排 |
| AC3 | 以前经这个接口受理的操作行还能读；带预约号的，按预约开单同键重放、恢复都回原工单，不改写旧行 |
| AC4 | 以前没有预约号的工单仍能看。没做完的旧操作不再往下开，回冲突 |

## §2 怎么做

1. 测试夹具 `SourceFixture#open` 改成预约、到店、按预约开单，9 个测试类跟着走真实路径。
2. 删接口、内部接口、远程客户端、`OpenWorkOrderReq`、`WorkOrderCoordinator#open`、`WorkOrderPreparation#unassigned`。
3. 不改库。操作行里的 `BAPI-054` 只剩读取：查询、恢复、同键重放认它，不再写入。

## §6 对账二 · 设计 → 实现

| 验收 | 测试 |
|---|---|
| AC1 | `BeautyBm04AssemblyTest`（内部接口 17 → 16）；`known-url-naming.txt` 少两行 |
| AC2 | `WorkOrderScopeIT`、`WalkInRecoveryIT`、`ReceptionBusinessIT` |
| AC3、AC4 | `WorkOrderScopeIT#rowsLeftByTheRetiredEndpointStillReplay`；`WorkOrderItemIT#workOrderWithoutAppointmentCannotTakeMoreItems` |

夹具换掉之后，任务真的占着时段，没到预约时间开不了工；`ServiceTaskStartGateIT` 因此把门店时钟拨到预约时间。

2026-12-23：受影响的 15 个集成测试类 259 条（真实 MySQL）、美业插件单元测试 274 条，全部通过。
没有在真机或模拟器上点过。
