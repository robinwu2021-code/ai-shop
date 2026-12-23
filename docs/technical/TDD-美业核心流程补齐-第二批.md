# TDD-美业核心流程补齐-第二批

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.32、5.15、5.29、5.25、5.17、5.26；上一批 [TDD-美业核心流程补齐](TDD-美业核心流程补齐.md)；[TDD-美业售后与按量退](TDD-美业售后与按量退.md)
代码基线：ai-shop `9da5a6bfc0`
创建：2026-12-23 · 最后更新：2026-12-23

上一批让任何一台机器都能接待和结账。这一批补剩下的断头路：没登记顾客的预约能补登记，接待异常能了结，批准了的补做能排能做，建单结果不明时换台机器也能接着收。只改后端；App 怎么接见 §3。

过敏提醒（5.17）和几张单一起收（5.26）查清后都不能直接做，方案在 §4，要用户定的在 §7。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 5.32 没登记顾客、还没开单的预约，能补登记会员或散客；留审计 | `POST appointment/customer/update` |
| AC2 | 5.32 已登记了别人的、已开单的不能改，原因分得开；同一人重复提交回现状 | 同上 |
| AC3 | 5.32 清单与详情分得开「没有权限看」和「没登记」 | `AppointmentSummaryVO.customerState` |
| AC4 | 5.32 预约详情带顾客、付款状态，规则与清单相同 | `AppointmentServiceImpl#getAppointment` 改用 `AppointmentBoardReader` |
| AC5 | 5.32 清单带线上付款的进度 | `AppointmentSummaryVO.onlinePaymentState` |
| AC6 | 5.32 技师名单能带上排不了班、但出现在本店单据上的人，并标明；不要求时名单不变 | `GET staff/list?includeUnschedulable=true`、`StaffBriefVO.schedulable` |
| AC7 | 5.15 列得出没了结的接待异常 | `GET reception-exception/list` |
| AC8 | 5.15 能了结，记处理方式、处理人、时间、备注；重复提交不改第一次的结果 | `POST reception-exception/resolve` |
| AC9 | 5.29 批准了「补做」的能排一次，占住技师与时段；顾客认原服务单上的 | `appointment/preview`、`appointment/create` 的 `aftersaleNo` |
| AC10 | 5.29 不建零售订单、不用付款就能开工；只认这条售后、只放行那一项 | `RedoAppointments`、`ServiceTaskWorkflowServiceImpl#requireStartable` |
| AC11 | 5.29 一条售后同时只能排一笔；取消、爽约、撤掉或一点没做的可以重排 | `RedoAppointments#schedule`、唯一键 |
| AC12 | 5.29 做完（含提前结束但做了一部分）售后自动了结；能关单，账单不说少收 | `ServiceTaskWorkflowServiceImpl`、`closeFrozenScope`、`WorkOrderBillServiceImpl` |
| AC13 | 5.29 业绩：技师算做了一项，金额 0 | 参与记录照常写，不建订单 |
| AC14 | 5.25 按服务单查得到正在进行的送审和进度 | `GET service-submission/list` |
| AC15 | 5.25 换人、换机器用送审号接着建单，不会多出一张 | `POST service-submission/resume` |
| AC16 | 5.25 重送被挡时有认得出的原因 | `CHECKOUT_IN_PROGRESS`、`TASK_BILLED` |
| AC17 | 旧版 App 照常能用；旧请求的重放摘要不变 | 只加可空字段与新接口 |

**没有落点的**：5.17、5.26 只有方案，见 §4。

## §1 现状与影响面

- 匿名预约（顾客那一栏是占位号）能建、能约，但签到、开单都回 80108，只能取消重约。
- 接待异常登记后停在 `PENDING_REVIEW`，没有接口列出或了结。
- 售后批准补做后停在「待补做」，只能手工点「已补做」。重新约一次会当成新的服务，不付钱开不了工。
- 送审的防重键含操作人与请求键。请求键只在那台机器上，换台机器重送被挡，只回一个没有原因的冲突。`StoreSaleCheckout.place` 本来就能凭送审行续建：建单号由送审号推出，零售同号回同一张单。

## §2 方案与计划

### 契约变更

库表：`bty_service_aftersale` 加一列一键，脚本 `V12__redo_appointment.sql`（行业库，不依赖 V8–V11，要在换包前执行；步骤见 [现场说明](../../deploy/ume/beauty-redo-appointment-industry/README.md)）。权限码、配置不动。新接口都在 `/biz/x/beauty/` 下，网关已整段放行。

| 接口 | 权限 | 说明 |
|---|---|---|
| `POST appointment/customer/update` | 管理预约 + 顾客资料 | `appointmentNo`、`expectedRevision`，加 `memberNo` 或 `guestNo` 恰一个 → 预约详情 |
| `GET reception-exception/list` | 看预约 | `open`（默认 true）、`appointmentNo` 可空 → 最近 100 条。行里 `exception` 是那条异常，其余是登记时的说明与预约现在的状态 |
| `POST reception-exception/resolve` | 管理预约 | `requestNo`、`resolution`、`note` → 那一条 |
| `GET service-submission/list` | 同 `service-submission/get` | `workOrderNo` → 还在进行的结账，付清的不在里面；含没建成的预约线上付 |
| `POST service-submission/resume` | 同结账 | `submissionNo` → 送审现状 |

加字段：

| 接口 | 字段 | 说明 |
|---|---|---|
| `appointment/list`、`appointment/get` 的摘要 | `customerState` | `REGISTERED` 登记了且看得到；`UNREGISTERED` 没登记过；`NO_PERMISSION` 没有顾客资料权限。没登记的不论有没有权限都说没登记 |
| 同上 | `onlinePaymentState` | 顾客线上付那张单的进度，词同 `payment.tradeState`；没有为空 |
| 同上 | `aftersaleNo` | 这笔预约是给哪条售后补做的；不是为空 |
| `appointment/get` 的摘要 | `customer`、`items`、`workOrderNo`、`workOrderStatus`、`paymentState` | 原来为空，现在与清单同一份 |
| `staff/list` 请求、返回 | `includeUnschedulable`、`schedulable` | 不带就和以前一样，只有排得了的 |
| `appointment/preview`、`appointment/create` | `aftersaleNo` | 与三个顾客字段互斥，两步给同一个 |
| 售后各接口的返回 | `redoAppointmentNo` | 正占着这条售后的那笔预约；没有、或已取消可以重排为空 |
| 服务单详情的任务、`service-task/mine` | `aftersaleNo` | 免费补做的那一项；不用结账 |

明细码（都是 10409）：

| 码 | 什么时候 | 顾客会遇到 |
|---|---|---|
| `APPOINTMENT_CUSTOMER_SET` | 预约已经登记了别人 | |
| `WORK_ORDER_OPENED` | 已经开单，不能再改预约的顾客 | |
| `EXCEPTION_RESOLVED` | 这条异常别人已经用别的方式了结 | |
| `REDO_SCHEDULED` | 这条补做已经排了预约：不能再排，也不能手工点「已补做」 | |
| `REDO_ITEMS_FIXED` | 补做只能是原来那一项 | 是 |
| `REDO_FREE` | 免费补做，不用付款 | 是 |
| `CHECKOUT_IN_PROGRESS` | 选的项目正在另一次结账里 | |
| `TASK_BILLED` | 选的项目已经结过账 | |

### 各件的做法

1. **补登记（5.32）**。锁住预约再判：已经是这个人就回现状，不看版本，所以重复提交无害；登记了别人、开了单、版本变了各回各的原因。只收「已确认、已到店」的。只改预约单的顾客两列，历史修订不动；以后的修订照新的顾客写。审计 `APPOINTMENT_CUSTOMER`。
2. **清单与详情（5.32）**。两处都走 `AppointmentBoardReader`，规则只有一份。线上付款进度取自美业自己记的送审，不逐单问零售；详情的 `payment` 仍现问零售。顾客端详情不变。
3. **技师名单（5.32）**。多出来的人取自本店近 90 天及以后的占用，和近 90 天的服务参与，减去名单里已有的。已经离职的平台不给名字，`name` 为空，技能为空，`onDuty` 与 `schedulable` 为 false。
4. **接待异常（5.15）**。不加表列。登记那一行就是异常本身，了结写在它的 `result` 里：`state` 由 `PENDING_REVIEW` 变 `RESOLVED`，加 `resolution`、`note`、`resolvedBy`、`resolvedAt`。处理方式：`RESCHEDULED` 已改约、`KEPT` 照常接待、`CANCELLED` 已取消、`OTHER` 其他（要写备注）。只记录，不替人改预约。同样内容再提交回原结果。旧记录自然在没了结的清单里。
5. **补做（5.29）**。
   - 售后行记下它排的那笔预约（`redo_appointment_no`），这一列就是唯一凭据。登记与建预约在同一个事务；资源被拒时不登记。
   - 「还占着」在排的那一刻看那笔预约：取消、爽约，或那一项已作废，就能重排。不在各个取消入口逐处清。
   - 哪一项是免费的：那笔预约开单时带进来的那一项（服务范围第 1 版）。到店后加的项目照旧要付清。
   - 开工、关单、账单、结账、清单的付款状态都问同一处（`RedoAppointments`）。开工、暂停、完工、关单的更新语句本来就各带一道「绑单份数对得上」的门槛，那里写同一个判断，其余任务照旧拦。
   - 改约只能改时间和技师。顾客自己也能改时间、取消，规则同普通预约。
   - 完工，或提前结束但做了一部分：同一事务里把售后记成已补做，处理人是做的人。一点没做的，售后仍待补做。
   - 预约里冻结的价格不改，它是排的时候的门店价；`paymentState` 给 `PAID`（没有要收的）。
   - **业绩**：按「技师做了一项、金额 0」。参与记录照常写，做过项数与时长的报表会算上；没有订单，按销售额算的提成是 0。原来那位的业绩不扣。用户 12-23 确认。
6. **接着建单（5.25）**。`resume` 走原来的续建路径，操作人换成当前的人，不重新冻结选择与价格；已建好的只回现状。顾客线上付的那张结果不明时还没挂到服务单上，清单按预约把它带出来；它没了结之前，前台不能对开单时的项目另起结账，免得收两次。重叠的判断提到版本判断之前：付款或建单会改任务版本，先说「正在结账」比说「版本变了」有用。

### 计划

1. 5.32：DTO、`AppointmentBoardReader`、补登记、技师名单；`CoreFlowIT` 与接入测试。
2. 5.15：清单与了结；`ReceptionBusinessIT`。
3. 5.29：V12、`RedoAppointments` 与各接入点；新建 `RedoAppointmentIT`。
4. 5.25：两个接口与明细码；`StoreSaleCheckoutIT`。
5. 5.17、5.26：§4、§7。

### 模块设计

| 动作 | 路径（`beauty-core` 的 `service/impl` 省略前缀） | 说明 |
|---|---|---|
| 新增 | `RedoAppointments` | 补做预约的登记、归属与了结，唯一判断处 |
| 修改 | `AppointmentServiceImpl`、`AppointmentPreparation`、`AppointmentBoardReader` | 5.32、5.29 |
| 修改 | `StaffDirectoryServiceImpl` | 5.32 |
| 修改 | `ReceptionCoordinator` | 5.15 |
| 修改 | `ServiceTaskWorkflowServiceImpl`、`WorkOrderQuery`、`WorkOrderBillServiceImpl`、`ServiceAftersaleServiceImpl`、`ServiceSubmissionServiceImpl`、`PricedCheckout`、`BeautyMappers`（`changeStatus`、`recordCompletion`、`closeFrozenScope`）、`BeautySchemaCheck` | 5.29 |
| 修改 | `ServiceSubmissionServiceImpl`、`BizServiceSubmissionController` | 5.25 |

## §3 App 要怎么接

**Pocket 已按下表接好**（5.33，12-23，未合并、未发版），见 Pocket 仓库 `docs/NearShop-Pocket美业核心流程修正-2026-12-23.md` §9。

响应多出来的字段，旧后端没有这个键，按「不知道」处理。请求多出来的字段，旧后端多半回 10400；新接口回 404。先升后端再发 App。

| 件 | App 做什么 | 旧后端怎么退回 |
|---|---|---|
| 5.32 补登记 | `customerState` 是 `UNREGISTERED` 且 `workOrderNo` 为空时给「登记顾客」。先选会员，或走原来的散客登记拿 `guestNo`，再调 `appointment/customer/update`。`expectedRevision` 用 `appointment.revision` | 404：提示取消后重约 |
| 5.32 看不到顾客 | `NO_PERMISSION` 写「没有权限查看顾客」；`REGISTERED` 而 `customer` 为空写「暂时读不到」 | 没有这个键：照旧写「未登记或无权限」 |
| 5.32 线上付款 | `onlinePaymentState` 是 `AWAITING_PAYMENT` 写「等待线上付款」；与 `paymentState` 一起看，后者才说整笔付没付 | 没有这个键：清单不显示，详情看 `payment` |
| 5.32 技师名单 | 「按人看」用 `includeUnschedulable=true`；**选技师约人的地方不要带**。`schedulable=false` 的只能看不能约；`name` 为空显示「已离店人员」 | 旧后端忽略这个参数，也没有 `schedulable`：按都能约处理 |
| 5.15 | 「待处理」里列 `reception-exception/list`；了结时选处理方式，选「其他」必须写备注。要改约、取消的，先去预约上做完再了结 | 404：不显示这一组 |
| 5.29 | 售后是 `REDO_PENDING`：`redoAppointmentNo` 为空给「安排补做」，不为空给「看预约」。预览与建约都带 `aftersaleNo`，`items` 只放原来那个 `skuNo`、`qty` 1，不带顾客字段；价格显示「免费补做」 | 10400：照旧只能手工点「已补做」 |
| 5.29 | 结账时跳过 `aftersaleNo` 不为空的任务，它没有要收的；其余项目照常结 | 没有这个键 |
| 5.25 | 进结账页先查 `service-submission/list`。`PLACING`、`UNKNOWN` 调 `resume`，按返回的 `tradeState` 走；`AWAITING_PAYMENT` 直接接着收款。遇到 `CHECKOUT_IN_PROGRESS` 也走这条路 | 404：只有原来那台机器能用原请求键重送 |

明细码词条清单 `backend-plugins/shop-industry-beauty/beauty-reasons.txt` 要拷到 Pocket。

## §4 只有方案的两件

### 5.17 过敏提醒

**查到的**：现在没有任何地方存过敏、禁忌或偏好。

- 会员库的会员只有生日、分层与一个商家备注（`mbr_member.remark`）；标签是商家自己起的营销标签，任何名字都行，认不出哪个是过敏。
- 设计里有 `mbr_customer_profile`（肤质、过敏史、忌口、偏好，按条目），代码没用过。会员营销库收敛时已定移出，目标库建议「美业行业库」，状态是待确认。
- 打印件上的注意事项取自服务项目，不是顾客资料。

**建议**：放美业行业库，一位顾客一行，不照搬按条目的旧设计。

| 问题 | 建议 |
|---|---|
| 存什么 | 一段「服务提醒」（最多 200 字，如「对染膏过敏」）和更新人、更新时间。偏好、肤质以后再说 |
| 按谁存 | 主体 + 顾客身份（账号，或散客号）。散客被认领后，读的时候按认领关系找到原来那行，认领时并到账号名下 |
| 匿名预约 | 没有身份，存不了；先补登记（5.32） |
| 谁能写 | 有「顾客资料」权限的，和正在做这位顾客的技师；写入留审计，审计不写内容 |
| 谁能看 | 预约详情、服务单：能看这张单的。技师任务：本人任务只给这段提醒，不给电话与其他资料 |
| 顾客自己 | 第一步不给顾客看或填；要给须先定同意与删除的规则 |

过敏属于健康资料，存不存、存多久、谁能看得用户定，所以这次不建表。定了以后后端约要加一张表、一个读写接口，和三处返回各一个 `serviceNotice` 字段。

### 5.26 几张服务单一起收

**查到的**：零售现在做不到，美业侧也绕不过去。

- 行业端口 `IndustryStoreOrderPort` 一次建一张门店订单，建单时付款分组固定为空（`StoreOrderServiceImpl#create`：单店没有合并支付单）。
- 能放多张的付款分组 `ord_pay_group` 只由顾客线上跨店下单产生，一次建好、不能事后把已有订单加进去。
- 出码、付款链接、刷卡、现金都按一张门店订单算应收、按一张订单占位（ADR-071 收款尝试），没有「这几张一起」的入口。
- 走试算的门店，送审行上的 `pay_group_no` 有值，但那一组固定只有一张门店订单（`IndustryOrderServiceImpl` 一次建一组一张），两次送审就是两组，也不能事后并。

**如果零售要支持**，几个问题的口径（线上合并支付已有先例，见 [TDD-订单改造K4](TDD-订单改造K4-多店合并支付分摊.md)）：

| 问题 | 建议口径 |
|---|---|
| 分摊 | 一笔收款按各单应收分到每张订单，每张各记一行收款；各单各自付清 |
| 部分退款 | 仍按单退（`IndustryOrderRefundPort` 不变），上限是那张单分到的钱；原路退到同一笔付款，刷卡机能不能部分退要看收单 |
| 开票 | 仍一张订单一张票，不合开 |
| 其中一张取消 | 没付之前：整组收款作废，剩下的重新算；付了之后：只能对那一张退款 |
| 收款中 | 整组锁住：任一张在别处收款就不能进组，进了组也不能单独收 |

要零售补一个 `spi` 端口（现有的都不改）：

```java
/** 把本店几张还没收款的门店订单放在一起收；钱、分摊、占位都在零售。 */
public interface StoreOrderGroupCollectionPort {
    /** 同一 requestKey 回同一组；有一张已付、正在收款、币种或门店不同就整组拒绝。 */
    Group open(String entityNo, String storeNo, String operatorNo, List<String> storeOrderNos, String requestKey);
    Group get(String entityNo, String storeNo, String groupNo);
    /** 还没收到钱才能散。 */
    Group close(String entityNo, String storeNo, String operatorNo, String groupNo);
    record Group(String groupNo, String status, String currency, long dueMinor, long paidMinor,
                 List<String> storeOrderNos) { }
}
```

以及出码、刷卡、现金三个收款入口都要认 `groupNo`。美业侧只要把几张 `AWAITING_PAYMENT` 的送审的门店订单号交给它；付款事件仍按每张订单来，美业现有的处理不用改。

牵涉收款占位与到帐分摊，是零售的一件独立工作，这次不做。现在的办法：一张一张收。

## §5 对账三 · 实现 → 验证

| AC | 测试 |
|---|---|
| AC1 | `CoreFlowIT#customerIsRegisteredAfterwards`、`BeautyNoIdPathTest#appointment_customer_takes_exactly_one_reference` |
| AC2 | `CoreFlowIT#customerIsRegisteredAfterwards`、`#guestIsRegisteredOnlyBeforeOpening` |
| AC3、AC4、AC5 | `CoreFlowIT#detailSaysTheSameAsTheBoard` |
| AC6 | `CoreFlowIT#staffListCanIncludeThoseWhoCannotBeScheduled`、`BeautyNoIdPathTest`（`staff/list` 一条） |
| AC7、AC8 | `ReceptionBusinessIT#exceptionIsListedAndResolvedOnce`、`BeautyNoIdPathTest#reception_exceptions_are_listed_and_resolved` |
| AC9、AC13 | `RedoAppointmentIT#redoIsFreeFromBookingToClosing` |
| AC10 | `RedoAppointmentIT#onlyTheApprovedServiceIsFree`；没付的照旧开不了工：`ServiceTaskStartGateIT` |
| AC11 | `RedoAppointmentIT#oneRedoAtATime`、`#stoppedRedoCountsOnlyWhenSomethingWasDone`。爽约与取消同一处判断，没有单独的用例；两人同时排只靠版本比对与唯一键，没有并发用例 |
| AC12 | `RedoAppointmentIT#redoIsFreeFromBookingToClosing`、`#stoppedRedoCountsOnlyWhenSomethingWasDone` |
| AC14、AC15 | `StoreSaleCheckoutIT#anotherOperatorResumesTheUnknownCheckout`、`#unknownAppointmentPaymentIsResumedInsteadOfBilledAgain`、`BeautyNoIdPathTest#active_checkouts_are_listed_and_resumed` |
| AC16 | 同上两条 `StoreSaleCheckoutIT` |
| AC17 | `ServiceAftersaleRulesTest#ordinaryAppointmentRequestsKeepTheirReplayHash`，及原有的 `AppointmentBusinessIT`、`StoreSaleCheckoutIT`、`PricedCheckoutIT` |
| V12 | `BeautySchemaMigrationIT`：建库、接管、与定稿 DDL 同形；单独手工执行也成立，没执行时新包拒绝启动 |

## §6 偏差与没做的

- 5.17、5.26 没写代码，只有 §4 的方案。
- 补做只能排到原来的门店；跨店补做不支持。
- 独立部署的远程实现没接这几个新接口，回「暂时不可用」。现在的部署是内嵌的，不受影响。
- 旧包不认识免费补做：排过补做之后退回旧包，那笔预约会被当成没付款，开不了工。
- 只跑了受影响的测试类，全量由主会话统一跑；没有部署，没有连正式库。

## §7 要用户定的

| 问题 | 建议 |
|---|---|
| 过敏提醒存不存、谁能看、存多久 | 存。放美业行业库，一位顾客一段文字；能看这张单的人和做这位顾客的技师能看，见 §4。顾客要求就删，不另设期限 |
| 几张服务单一起收要不要做 | 先不做，一张一张收。真要做，由零售排一件独立工作，接口见 §4 |

已定：补做的业绩算技师做了一项、金额 0，原来那位的业绩不扣（用户 2026-12-23）。
