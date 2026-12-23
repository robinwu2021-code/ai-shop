# TDD-美业核心流程补齐-第三批

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.34（后端）、5.33（Pocket）；上一批 [TDD-美业核心流程补齐-第二批](TDD-美业核心流程补齐-第二批.md)；[TDD-美业店里标明顾客指定](TDD-美业店里标明顾客指定.md)、[TDD-美业售后与按量退](TDD-美业售后与按量退.md)、[TDD-美业通知提醒与单据打印](TDD-美业通知提醒与单据打印.md)
代码基线：ai-shop `2d9a983517`
创建：2026-12-23 · 最后更新：2026-12-23

App 做 D 批时查出后端还缺四处：刷卡退款直达不了、可约时段不能按项指定技师、「顾客指定」只能整单标一位、分不出哪张任务单是哪一项。这一批补上。只改美业插件；不改库表、权限码、词条，不加端点，不动零售代码。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 从售后能准确找到它那一次退款里要到终端退的那一笔，后来又有别的退款也不会认错 | 售后返回加 `refundNo` |
| AC2 | 查可约时段时每一项可以各指定一位技师；列出来的时段，那几位都有空 | `items[].requestedPersonnelNo` |
| AC3 | 要几位技师一起做的项目，指定的那位做其中一个位置，其余照常排 | `AppointmentMatching#allocatePlan` |
| AC4 | 「顾客指定」可以按项标，写到各自的预约项目上；没标的项目不算指定 | 同一个字段，`AppointmentCoordinator#arrange` |
| AC5 | 店里改约不改原来的指定；改约请求里带了就拒绝，不静静忽略 | `PreviewAppointmentChangeReq` |
| AC6 | 拿任务号就能查、打、补打那一项的任务单 | `BeautyPrintSourceFactsPortImpl` 认任务号 |
| AC7 | 旧版 App 照常能用；旧请求的重放摘要不变 | 新字段都可空，为空时不写进 JSON |

## §1 现状与影响面

- 售后详情的 `refundLegs` 只有种类、金额和结果。终端退款要带「终端退款申请号」才会接着做已建好的那一笔，不带就另起一笔。App 现在只能让人去门店订单页，那里只显示最近一次退款。
- `availability/list` 只认整单一位技师。App 先问不指定的，再自己对照排程删，会漏掉「指定的人有空、但后端替不指定的人排了别人」的时段。
- 「顾客指定」落在每个预约项目上（`bty_appointment_item.requested_personnel_no`），请求却只能给整单一位。
- `print/ticket/list` 按工单号回几张任务单，行里没有任务号，分不出哪张是哪一项。

不受影响：餐饮、零售、权限码、库表、词条、网关。顾客端用的是同一种项目请求，因此也能按项指定；H5 这次不接。

## §2 方案与计划

### 契约变更

| 接口 | 字段 | 说明 |
|---|---|---|
| `service-aftersale/*` 的返回 | `refundNo` | 这次退款的统一退款号；还没退过、或看不到金额的人为空（不带这个键）|
| `availability/list` 请求 | `items[].requestedPersonnelNo` | 可空，1～32 字，否则 10400。只列这位技师做得了这一项的时段 |
| `appointment/preview`、`walk-in/create` 请求 | `items[].requestedPersonnelNo` | 可空。这一项顾客指定的技师，记到这一项上 |
| `appointment/change/preview`（店里改约） | `items[].requestedPersonnelNo` | 不收，带了回 10400：店里改约沿用原来的指定 |
| `GET /biz/print/ticket/list`、`POST …/print`、`…/reprint` | `sourceNo` 可以是任务号 | 只有那一项的任务单（场景 `SERVICE_START`）。给工单号的照旧 |

规则：

- 项目上的 `requestedPersonnelNo` 优先；没给的项目照旧看整单的 `requestedPersonnelNo`。
- 「由谁做」仍由 `requestedAssignments`、`assignments` 说。那一项已经说了由谁做，就按说的排，指定只记下来。
- 一个项目约了几份（`qty` 大于 1），每一份都是这位技师。

### 各件的做法

1. **刷卡退款直达**。售后行本来就存着统一退款号。App 拿它问零售现成的 `store-orders/refunds/get {storeOrderNo, refundNo}`，回来的就是那一次的各笔，刷卡那笔的 `refundNo` 就是终端退款申请号。这样不用改零售端口，也认得准。读那个接口要有退款权限，能到终端退款的人本来就要有。零售端口要不要直接带出来，见 §4。
2. **按项指定**。试排时先照常列出每个位置能用的人，再把指定的那位钉在他能做的一个位置上；他能做几个位置时，钉在可选人数最少的那个，免得把只有他会的位置让出去。一个都做不了就是没空。
3. **按项标明顾客指定**。安排快照加 `requestedByItem`（预约项目号 → 技师），新约和顾客自己改约按它写到各项；为空时不写进快照，旧快照读得出来。现场开单的受理内容里本来就有项目清单，断了恢复也写得对。
4. **任务单**。打印中心拿单号问每个来源；美业的来源除了工单号，也认任务号，只回那一项的任务单。已撤的项目、别家门店的，查不到。

### 计划

1. DTO：`AppointmentItemReq`、`PreviewAppointmentChangeReq`、`ServiceAftersaleVO`。
2. `AppointmentMatching`、`AppointmentCoordinator` 与带快照的两处。
3. `ServiceAftersaleServiceImpl`、`BeautyPrintSourceFactsPortImpl`。
4. 测试，跑直接相关的。

### 模块设计

| 动作 | 路径（美业插件内省略前缀） | 说明 |
|---|---|---|
| 修改 | `dto/AppointmentItemReq`、`dto/PreviewAppointmentChangeReq`、`dto/ServiceAftersaleVO` | 契约 |
| 修改 | `service/impl/AppointmentMatching`、`AppointmentCoordinator` | 按项指定与落库 |
| 修改 | `service/impl/WorkOrderItemServiceImpl`、`TaskReassignment` | 加项、换人时快照照带 |
| 修改 | `service/impl/ServiceAftersaleServiceImpl` | 带出退款号 |
| 修改 | `port/BeautyPrintSourceFactsPortImpl` | 认任务号 |

## §3 App 要怎么接

先升后端再发 App。**Pocket 已按下表接好**（5.33，12-23，未合并、未发版），见 Pocket 仓库 `docs/NearShop-Pocket美业核心流程修正-2026-12-23.md` §9。

| 件 | App 做什么 | 旧后端怎么退回 |
|---|---|---|
| 刷卡退款 | 有一笔 `TERMINAL_REQUIRED` 且有 `refundNo`：先读 `store-orders/refunds/get`，带 `refundNo`，拿到刷卡那笔的退款号，再开终端退款页。找不到那一笔就去订单页，**不要不带号开终端** | 没有 `refundNo`：照旧去门店订单页 |
| 可约时段 | 逐项选时，把技师放在各自项目的 `requestedPersonnelNo` 里查，不用再对照排程 | 回 10400：照旧问不指定的，再自己对照排程 |
| 顾客指定 | 逐项选时每项各有开关；打开的才在 `appointment/preview` 的那一项带 `requestedPersonnelNo`。由谁做仍走 `requestedAssignments` | 可约时段那一步回过 10400 就是旧后端：不显示逐项的开关，也不带 |
| 任务单 | 用任务号当 `sourceNo` 查和打；技师在自己的任务里印自己那一张 | 回空清单：不显示单项的「列印」，照旧整单一起印 |

## §4 给零售的端口建议（没做，要零售定）

如果希望售后详情直接带终端退款申请号、少一次查询，零售要在 `spi.trade.IndustryOrderRefundPort.Leg` 末尾加一个字段：

```java
/** @param refundNo 这一笔的退款号，与 StoreOrderRefundService.Leg#refundNo 同义：终端是退款尝试号；还没拿到为空 */
record Leg(String kind, String paymentMethod, String payOrderNo, long amountMinor, String outcome,
           String failCode, String refundNo) { }
```

- 实现只有一处：`IndustryOrderRefundPortImpl#view` 多传 `l.refundNo()`。内部接口 `/internal/trade/order-refunds/*` 跟着多一个键，旧的一方读不到就是空。
- 构造它的还有餐饮的 `PaidReturnRefundTest` 与美业的 `ServiceAftersaleIT`，要一起改。
- 零售加了以后，美业在 `ServiceAftersaleVO.RefundLeg` 加 `refundNo` 照抄出去，App 就不用多查一次。

现在的做法已经满足要求，这一项只是省一次请求，不急。

## §5 对账三 · 实现 → 验证

| AC | 测试 |
|---|---|
| AC1 | `ServiceAftersaleIT#handlerApprovesWithAnotherAmountAndMoneyGoesBack`、`ServiceAftersaleRulesTest#amountsAreShownToThoseWhoMaySeeThemAndToTheApplicant` |
| AC2 | `AvailabilityQueryIT#eachItemMayNameItsOwnTechnician`、`AppointmentMatchingSearchTest#everyItemMayNameItsOwnPerson`、`BeautyBookingIngressTest#publicAvailabilityRemainsAnonymous` |
| AC3 | `AppointmentMatchingSearchTest#personOfOneItemTakesOnlyOnePlace`、`#arrangementWinsOverThePersonOfTheItem` |
| AC4 | `AppointmentBusinessIT#storeRecordsWhomTheCustomerAskedForPerItem`、`WalkInRecoveryIT#walkInRecordsWhomTheCustomerAskedForEvenAfterRecovery` |
| AC5 | `AppointmentBusinessIT#storeRecordsWhomTheCustomerAskedForPerItem`；沿用原来的：`#storeChangeKeepsTheCustomersChoice` |
| AC6 | `BeautyPrintSourceFactsPortImplTest#taskNumberFindsOnlyItsOwnTicket` |
| AC7 | `ServiceAftersaleRulesTest#ordinaryAppointmentRequestsKeepTheirReplayHash`，及原有的 `AppointmentBusinessIT`、`WalkInRecoveryIT`、`WorkOrderItemIT`、`ServiceTaskHandoverIT`、`RedoAppointmentIT` |

2026-12-23 在本机 MySQL 9.7 跑了直接相关的 15 个测试类：`beauty-core` 168 条、`beauty-web` 81 条，全部通过。

## §6 偏差与没做的

- 任务清单写的是「退款明细带终端退款申请号」，这里给的是那一次退款的统一退款号，App 多查一次拿到申请号。原因：带到明细上要改零售端口，见 §4。
- 任务清单写的是「打印清单带任务号」，这里改成拿任务号去查。打印清单是各业态共用的，不为美业加一栏；工单的那份清单仍分不出哪张是哪一项。
- 「拿任务号打印」只测到美业这一侧的来源，没有连着打印中心从接口走一遍。
- 技师能不能自己印，还要看他有没有「读打印」「提交打印」权限；这次没有动任何角色的权限。
- 顾客 H5 没有接按项指定。
- 没有部署，没有连正式库。
