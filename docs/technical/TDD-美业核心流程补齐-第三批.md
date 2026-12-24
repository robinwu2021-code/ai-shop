# TDD-美业核心流程补齐-第三批

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.34；上一批 [TDD-美业核心流程补齐-第二批](TDD-美业核心流程补齐-第二批.md)；[TDD-美业店里标明顾客指定](TDD-美业店里标明顾客指定.md)；[TDD-美业售后与按量退](TDD-美业售后与按量退.md)
代码基线：ai-shop `1ade335c42`
创建：2026-12-23 · 最后更新：2026-12-24

App 接完第二批后，有四处要等后端：售后页接着做刷卡退款、按项指定技师查时段、「顾客指定」按项记、技师印自己的任务单。只改后端；App 怎么接见 §3。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 售后的刷卡退款明细带退款申请号和状态，App 接着做那一笔 | `ServiceAftersaleVO.RefundLeg` |
| AC2 | 几笔收款分开退、部分已退、结果不明时，各笔分得清 | 同上，按 `payOrderNo` 对上；见 §2「终端退款」 |
| AC3 | 拿不到申请号时，售后照常能看，新字段为空 | `ServiceAftersaleServiceImpl#legs` |
| AC4 | 查可约时段能按项指定技师，与试算同一套匹配 | `AvailabilityQuery.requestedAssignments` |
| AC5 | 改约时按项查，不算自己占的时段；不带时与以前一样 | 同上 |
| AC6 | 「顾客指定」按项标：预约、改约、现场开单 | `AppointmentItemReq.requestedPersonnelNo` |
| AC7 | 店里改约时没说的沿用原来的，说了的按这次，也能取消指定 | `AppointmentCoordinator#arrange` |
| AC8 | 预约清单、详情、服务单按项返回顾客指定 | `AppointmentSummaryVO.Item`、`WorkOrderTaskVO` |
| AC9 | 业绩的「指定几项」按项算 | 开工时写的 `ind_assignment.designated`，原来就按项 |
| AC10 | 整单字段含义不变，旧 App 照常能用，旧请求的重放摘要不变 | 只加可空字段，空时不进 JSON |
| AC11 | 小票清单里的任务单带任务号，能只印一项 | `TicketVO.serviceTaskNo` |
| AC12 | 技师看得到、印得了自己的任务单，别人的不行 | `service-task-ticket/list`、`print`、`reprint` |

## §1 现状与影响面

- 售后退款走零售统一退款，刷卡那一笔零售会自动建好终端退款申请，但行业端口没带出申请号。App 只能让店员去订单页找。
- 可约时段只能给一个技师，对所有项目生效；试算已经能按项指派。两项由两个人做时，查出来的时段不准。
- 「顾客指定」请求里整单只有一个，库里（`bty_appointment_item.requested_personnel_no`）、开工比对和报表都已经是一项一个。所以**不加列**。
- 任务单一项一张，但清单里没有任务号，分不出哪张是哪一项。技师角色只有「做自己的任务」，没有打印中心的权限，一张也印不了。

影响面：美业插件；打印中心的小票清单加一个可空字段。零售、餐饮的代码与行为不变。

## §2 方案与计划

### 契约变更

库表、权限码、角色、配置、错误码和明细码都不动，没有要执行的脚本。

加字段（空时都不出现在 JSON 里）：

| 接口 | 字段 | 说明 |
|---|---|---|
| 售后各接口返回的 `refundLegs[]` | `payOrderNo` | 退的是哪一笔收款 |
| 同上 | `refundAttemptNo`、`attemptStatus` | 刷卡那一笔的退款申请号与状态；不是刷卡、或暂时拿不到时为空 |
| `availability/list` 请求 | `requestedAssignments` | 与 `appointment/preview` 的同名字段一样 |
| 各处的 `items[]`（预约、改约、现场开单、查时段） | `requestedPersonnelNo` | 这一项顾客指定的技师 |
| `appointment/change/preview` 请求 | `designationStated` | `true` 时顾客指定全按这次说的，没标的就是没指定；不给或 `false` 时没标的沿用原来的 |
| 预约摘要的 `items[]` | `requestedStaff` | `{personnelNo, name}`，这一项顾客指定的人 |
| 服务单的 `tasks[]` | `requestedPersonnelNo` | 同上，只有编号 |
| `GET /biz/print/ticket/list` 等返回的小票 | `serviceTaskNo` | 任务单是哪一项的；别的单据没有 |

新接口（`/biz/x/beauty/` 下，网关已整段放行；都要「做自己的任务」且帐号已关联技师）：

| 接口 | 参数 | 说明 |
|---|---|---|
| `GET service-task-ticket/list` | `workOrderNo` | 这张服务单里自己那几项的任务单，形状同打印中心的小票 |
| `POST service-task-ticket/print` | `workOrderNo`、`taskNo` | 印这一项 |
| `POST service-task-ticket/reprint` | `workOrderNo`、`taskNo`、`reason`；请求头 `Idempotency-Key` | 补印这一项 |

不是自己的那一项、已撤掉的、不存在的，都回 404。打印自己的拒绝（没开这种单、没有打印机、上一张还在印）与打印中心同一种错误形状。

### 终端退款

一次售后退款会按原来的收款分成几笔，每笔一条 `refundLegs`。`outcome` 是钱的结果，`attemptStatus` 是刷卡申请走到哪一步：

| `attemptStatus` | `outcome` | 含义 | App 做什么 |
|---|---|---|---|
| 没有 | `TERMINAL_REQUIRED` | 申请还没建成，或申请号暂时查不到 | 重新查一次；还是没有就去订单页 |
| `PREPARING`、`UNKNOWN` | `TERMINAL_REQUIRED` | 申请送出去了，结果不明 | 用申请号查，查到 `PREPARED` 再刷；不另建 |
| `PREPARED` | `TERMINAL_REQUIRED` | 等刷卡 | 接着刷这一笔 |
| `PROCESSING` | `PROCESSING` | 刷了，结果没回来 | 只查，不再刷 |
| `SUCCEEDED` | `SUCCEEDED` | 退成了 | 无 |
| `FAILED`、`EXPIRED` | `FAILED` | 没退成 | 走售后的「重试」，会换新的申请号 |

- **几条明细**：刷卡两笔就有两个申请号，逐笔做。现金那条是 `CASH_TO_RETURN`，没有申请号。
- **部分已退**：整张售后是「退款中」或「没退成」，各条看自己的 `outcome`。重试只退剩下的，明细换成新那一次的，之前退成的只算在 `refundedMinor` 里。
- **结果不明**：钱的结果以零售为准，申请状态查不到时只是两个新字段为空，明细照给。

零售原来的退款端口不带申请号，另加一个只读端口：

```java
// backend/shop-base …/spi/trade/IndustryTerminalRefundPort
List<Attempt> attempts(String entityNo, String storeNo, String storeOrderNo, String refundNo);
record Attempt(String payOrderNo, String refundAttemptNo, String status) { }
```

**零售的实现**（2026-12-24）：`IndustryTerminalRefundPortImpl`，在 `shop-core` 的 `trade/port`，不改库表和端口签名。

- 只读退款计划（`ord_refund_obligation`）和终端退款（`ord_terminal_refund`），不问通道、不改状态。没有刷卡的、查不到的回空表。
- 商家、门店、门店订单、退款号四样都对上才给，别的商家或门店查不到。
- 按退款键找申请，不按计划上回填的申请号。申请先落库，送完通道才回填；中途断掉的、被通道拒绝的，计划上没有号，按退款键仍查得到。
- 一次退款里的每笔刷卡收款至多一条。同一笔收款申请过几次时，只给这次退款自己的那一条：以前几次的已经结束，在订单页或终端另外发起的不属于这张售后，给出去会接着做错的那一笔。
- 状态与 `StoreTerminalRefundService.RefundView.status` 同名，照原样给，上表七个就是全部。不认识的给 `UNKNOWN` 并记日志：App 会拿申请号去查，不会当成退成，也不会另建一笔。

美业单独部署、没有零售代码时没有这个实现，两个新字段为空，App 去订单页退。

### 按项指派查时段

`requestedAssignments` 与试算同名字段共用校验（最多 30 条、不重复、每条都要对得上一个需求）和排法。`itemIndex` 是请求 `items` 的下标。顾客端的公开查询不收这个字段。

### 顾客指定按项

- 一项的指定 = 这一项的 `requestedPersonnelNo`，没有就用整单的 `requestedPersonnelNo`。
- 含义与整单的一样：没说由谁做时按他排；同时在 `assignments` 里说了别人做，以指派为准，指定照记。
- 同一项目约两份、各指定一个人：拆成两行，每行 `qty` 为 1。
- 店里改约：这一项标了按标的；没标的，`designationStated` 为 `true` 时是没指定，否则沿用原来的。沿用只是记录，不影响这次排谁。
- 现场开单受理后换机器恢复，按受理时的项目，指定跟着项目走。
- 顾客自己约、自己改也收这个字段，规则相同，只排得到对外可约的技师。

生效的指定以 `bty_appointment_item.requested_personnel_no` 为准，读接口都从这里取；换技师不改它。

### 任务单

- 打印中心的小票从单据内容里取任务号，不认美业。
- 技师的三个接口先按「本人任务」挑出那几张，再交给打印中心印。打印记录里的操作人是技师本人。
- 不给技师角色加打印中心的权限：那些权限管的是全店单据，会连服务单、别人的任务单一起放开。
- 有打印权限又看得到全店订单的人（店长、前台）照旧看全部。
- 打印中心没开、或美业单独部署时，回「依赖暂时不可用」。
- `PrintEndpoint` 注解从 `print-web` 挪到 `print-api`（包名改为 `ai.neargo.shop.print.api`），美业的接口标上它就用同一种错误形状。

### 计划

| 步 | 内容 | 提交 |
|---|---|---|
| 1 | TDD；终端退款：端口、售后明细、单测与连库用例 | 1 |
| 2 | 按项指派查时段 | 2 |
| 3 | 顾客指定按项：请求、排法、落库、读接口、业绩用例 | 3 |
| 4 | 任务单：小票任务号、技师的三个接口 | 4 |
| 5 | 受影响的单测与连库类、文档校验、回填 §5 §6 | 5 |

### 模块设计

`AppointmentMatching.Search`、`AppointmentCoordinator`、`ServiceAftersaleServiceImpl` 就地改。新增一个 `ServiceTaskTicketServiceImpl`（核本人任务、转交打印中心），与美业单据来源一起在打印开关下装配。没有新的抽象层。

## §3 App 要怎么接

**先判断后端新不新**：请求里多带字段，旧后端对 `items[]` 会回 400（10400），对其他位置会忽略。所以按下面做，不用版本号。

| 场景 | 怎么接 | 旧后端 |
|---|---|---|
| 售后页刷卡退款 | `refundLegs` 里 `kind=CARD` 且有 `refundAttemptNo` 的，用它接着做：先 `POST /biz/store-order/terminal-refund/get`（`storeOrderNo` 取售后上的），按上面的表走。做完重新查售后 | 没有申请号：去订单页 |
| 查可约时段 | 给每项选了技师时传 `requestedAssignments`，与试算传同一份；改约同时带 `appointmentNo` | 忽略这个字段。看返回的 `assignments` 里的人对不对，不对就不信这些时段，按选中的时间试算 |
| 标顾客指定 | 各项指定的是同一个人：照旧用整单字段。各项不同：标在各项的 `requestedPersonnelNo` 上，整单的留空 | 回 400：提示店里后端还没更新，请先不标或整单标同一位 |
| 改约时改指定 | 页面让店员改过指定的，传 `designationStated=true`，并把每项现在的指定都带上；没动过的不传 | 忽略 `designationStated`，沿用原来的 |
| 显示指定 | 预约用 `items[].requestedStaff`，服务单用 `tasks[].requestedPersonnelNo` | 没有就不显示 |
| 前台印一项的任务单 | `ticket/list?scene=SERVICE_START`，按 `serviceTaskNo` 挑出那张，用它的 `factNo` 印 | 没有任务号：只能整单都印 |
| 技师印自己的 | `service-task-ticket/list` 看印过没有；`jobs` 为空用 `print`，否则用 `reprint`。补印每次按下生成一个请求键，重试用同一个 | 404：隐藏按钮 |

技师印单的报错与前台印单同一种形状，提示可以共用。

## §5 对账三 · 实现 → 验证

| AC | 测试 |
|---|---|
| AC1、AC2 | `ServiceAftersaleRulesTest#cardRefundsCarryTheAttemptOfTheirOwnPayment` |
| AC1、AC3 | `ServiceAftersaleIT#cardRefundCanBeContinuedFromTheAftersale`（零售端口是替身） |
| AC1、AC2（零售端口） | `IndustryTerminalRefundPortTest`（支付通道与落帐是替身）：混合付款、逐个状态、范围隔离、空表、多次申请、结果不明与被拒、中途断掉 |
| AC4 | `AppointmentMatchingSearchTest#searchHonoursTheSameAssignmentsAsThePreview`、`AvailabilityQueryIT#assignmentsMustFitTheItems` |
| AC4、AC5 | `AvailabilityQueryIT#perItemAssignmentsListWhatThePreviewAccepts`，原有各条不变 |
| AC6 | `AppointmentMatchingSearchTest#eachItemFollowsItsOwnRequestedPerson`、`WalkInRecoveryIT#walkInKeepsThePersonAskedForOnEachItem` |
| AC6、AC7、AC8 | `AppointmentBusinessIT#eachItemKeepsItsOwnRequestedPerson` |
| AC8（服务单） | `WalkInRecoveryIT#walkInKeepsThePersonAskedForOnEachItem` |
| AC9 | `ServiceTaskWorkflowIT#onlyTheItemAskedForCountsAsDesignated`、`SchedulingReportIT` |
| AC10 | `ServiceAftersaleRulesTest#ordinaryAppointmentRequestsKeepTheirReplayHash`；整单字段的原有用例全过 |
| AC11 | `PrintTicketServiceTest#ticketsSayWhichServiceTaskTheyAreFor` |
| AC12 | `ServiceTaskTicketIT#technicianSeesAndPrintsOnlyOwnTicket`、`BeautyNoIdPathTest#own_task_tickets_are_listed_printed_and_reprinted` |

跑过的：美业 `beauty-core` 单测 158、受影响的 16 个连库类 274；`beauty-web` 104、`beauty-channel` 25（跳过 1）、`beauty-server` 52；打印中心 4 个类 13；`BeautyCatalogBeanNamesTest` 2。`ArchitectureTest` 带插件参数有 4 条红，都是原来就有的。全量由主会话跑。

零售端口（2026-12-24）：`IndustryTerminalRefundPortTest` 15，H2 与 MySQL 9.7 各跑一遍都过；退款键抽成一处后，统一退款的 5 个 `shop-core` 类 80、`StoreOrderMysqlTest` 退款相关 43、`FoodPaidOrderRefundTest` 15 全过；`ArchitectureTest` 36（跳过 1）。

**没验证的**：没有在真实打印中心上印过任务单，技师的接口只用替身验证到「交给打印中心」为止；从美业售后到刷卡机的整条链路没有用真实零售和真机走过。

## §6 偏差与没做的

- 小票清单没有按人过滤。技师角色本来就进不了打印中心的接口；自定义角色给了打印权限又给了看订单，就是让他看全店的，再过滤会让兼收银的人印不了服务单。
- 店里改约的试算结果里，沿用下来的顾客指定不显示，改完再读预约就有。
- 顾客自己约、自己改也能按项指定，是同一个请求形状带来的，H5 没有改。

## §7 要用户定的

没有。`IndustryTerminalRefundPort` 零售已实现（见 §2「终端退款」），随下一次换包生效；换包之前 App 照旧去订单页退。
