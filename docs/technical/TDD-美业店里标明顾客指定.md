# TDD-美业店里标明「顾客指定」

> 任务 2.40 · 1 档 · 2026-12-23 · 基线 v2@876ada0d6b、Pocket main@f56aa9f6 · 状态：已实现，后端与 Pocket 各在自己的分支，未合并、未推送、未部署
> 不改库、不加端点。接在 [TDD-美业换人接手与提前结束](./TDD-美业换人接手与提前结束.md) §9（顾客自己预约时的指定，任务 2.39）后面。

## §0 对账一 · 需求 → 设计

用户 2026-12-23 定：店里选了技师，默认不算顾客指定；加一个「顧客指定」开关，打开才算。改约和换技师沿用原来的值。

| AC | 要求 | 设计 |
|---|---|---|
| AC1 | 代客预约、现场开单、加项可以标明顾客指定的技师，写进预约项目 | 三个请求各加 `requestedPersonnelNo` |
| AC2 | 不标就不算；旧版 Pocket 不带这个字段，结果同今天 | 字段可空，空＝没指定 |
| AC3 | 店里改约、换技师、加项，不改原来各项的指定 | 改约请求不加字段；沿用 §9 的「同一项目沿用」 |
| AC4 | 开工时的指定标记跟着对 | 不改。照旧比「开工的人是不是预约项目上指定的人」 |
| AC5 | Pocket 三处选了技师才出现开关，默认关；换技师就关回去 | B12、B24、B02 加服务 |

不做：改约页改指定、把指定显示在预约详情上；历史数据不补。

## §1 现状与影响面

店里三个请求只说「由谁做」，`bty_appointment_item.requested_personnel_no` 一律留空，指定标记（`ind_assignment.designated`）都是 0。
顾客端已有 `requestedPersonnelNo`，意思就是「顾客指定的技师」，这次店里沿用同一个名字和含义，不另造一个是否字段。

影响：beauty-api 三个请求、beauty-core 试算与落库、Pocket 三个页面和离线草稿。网关、权限、库表不变。

## §2 方案

### 接口

| 端点 | 请求加的字段 | 规则 |
|---|---|---|
| `POST /biz/x/beauty/appointments/previews` | `requestedPersonnelNo` | 可空，1～32 字，否则 10400 |
| `POST /biz/x/beauty/walk-ins` | 同上 | 同上 |
| `POST /biz/x/beauty/work-order-item/create` | 同上 | 同上 |

- 「由谁做」仍由 `requestedAssignments`、`assignments`、`personnelNo` 说；没说时排顾客指定的人，同顾客端。
- 两者可以不同：顾客要甲、甲没空改由乙做，记下甲，开工时乙不算指定。
- 整张预约指定一位，写到每一项，同顾客端。

### 落库

1. 安排快照的 `requestedPersonnelNo` 不再只收顾客端的，店里试算也照请求记。
2. 新约（`CREATE`）按快照写到每一项；改约仍分两种：顾客改的按这一次说的，店里改的同一项目沿用原来的。
3. 现场开单的受理内容（`bty_reception_operation.frozen_payload`）带上这个字段，断了恢复也写得对。旧的受理内容没有它，读出来为空。
4. 加项写到新加的那一项，原来各项不动。

### Pocket

- 选了技师才出现「顧客指定」开关，默认关。改选技师、改回不指定、因换服务技师被拿掉，都关回去。从时间线某位技师的空格点进来也是关。
- 改约时不出现开关：指定沿用原来的。
- 离线草稿带上开关；旧草稿没有，按关处理。
- 关着就不带这个字段：旧后端的现场开单不认识的字段会整笔拒绝，不带就不受影响。

### 上线次序

后端先上，再发 Pocket。反过来，打开开关的现场开单会被旧后端拒绝，代客预约和加项则会静静丢掉指定。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 代客预约 | `AppointmentBusinessIT#storeBookingRecordsWhomTheCustomerAskedFor` |
| AC1 现场开单 | `WalkInRecoveryIT#walkInRecordsWhomTheCustomerAskedForEvenAfterRecovery` |
| AC1 加项 | `WorkOrderItemIT#addedItemCanBeTheCustomersChoice` |
| AC2 | `AppointmentBusinessIT#storeBookingDoesNotClaimTheCustomerChose`、`WorkOrderItemIT#addedItemIsScheduledPaidServedAndClosed` |
| AC3 | `AppointmentBusinessIT#storeChangeKeepsWhatTheStoreRecorded`、`#storeChangeKeepsTheCustomersChoice` |
| AC4 | `ServiceTaskWorkflowIT`、`ServiceTaskHandoverIT`（不改，照旧通过） |
| AC5 | Pocket `BeautyControllersTest`、`RemoteBeautyTest`、`BeautyOfflineTest` |

## §6 对账二 · 设计 → 实现

| 设计 | 实现 |
|---|---|
| 三个请求加字段 | `PreviewAppointmentReq`、`ReceiveWalkInReq`、`AddWorkOrderItemReq` |
| 快照照请求记；现场开单传下去 | `AppointmentMatching#allocatePlan`、`#matchWalkIn` |
| 新约按快照写，店里改约沿用 | `AppointmentCoordinator#arrange` |
| 现场开单断了恢复也写得对 | `ReceptionPreparation.WalkInPayload` |
| 加项只写新的那一项 | `WorkOrderItemServiceImpl#append` |
| 三处开关、换技师关回去、草稿带上 | Pocket `BookController`、`WalkInController`、`OrderController`、`TechAskedRow`、`AppointmentDraftBody` |

现场开单和加项的防重摘要里多了这个字段：部署前送出、部署后用同一个键重试的那一次会被当成不同请求拒绝，换新键再送即可。

2026-12-23：美业插件单元测试 274 条、Pocket `feature:beauty` 184 条，全部通过。

**写了没跑的集成测试**（用户 2026-12-23 定：所有任务合并后统一跑）：`AppointmentBusinessIT`、`WalkInRecoveryIT`、
`WorkOrderItemIT` 里新加的几条。没有在真机或模拟器上点过。
