# TDD-美业当日概览与服务历史

状态：已实现，已合入本地 v2 与 Pocket main，未推送、未部署（2026-12-23）
关联：[美业-任务清单](美业-任务清单.md) 1.29、2.25、2.23、2.24；[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q21；[TDD-美业全店排程与超时](TDD-美业全店排程与超时.md)；[TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)
代码基线：ai-shop `876ada0d6b`，Pocket main `f56aa9f6`
创建：2026-12-23 · 最后更新：2026-12-23

四件只读的事：看今天的来客与营收、看一位顾客做过什么、技师看自己的安排、顾客看自己的记录。前三件接到 Pocket，最后一件只做后端。另外把预约列表逐行查零售订单改成一次查齐。

![四个使用的地方经只读口取数：人数、时间、服务内容来自行业库，金额只来自零售](./diagrams/beauty-daily-reads.svg)

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 顾客的预约列表带付款状态时，查询次数不随行数增长，每行的内容与以前一样 | 端口 `IndustryStoreOrderPort#list`；`listMyAppointments` |
| AC2 | 商家的预约列表不再逐行查行业库 | `listAppointments` 直接用行里的修订号 |
| AC3 | 端口的批量读与单张读结果一致；查不到的单不返回；别家的单读不到 | 零售实现 |
| AC4 | 店长、前台看到今天的预约、来客、待到店、待服务、进行中、完工 | `GET day-overview/get`；B10 |
| AC5 | 营收与订单页、收款页同一个数；没有收款统计权限的人看不到营收，也不出错 | `GET /biz/order/money-summary`；B10 |
| AC6 | 前台看一位会员在本店做过的服务：日期、项目、技师、状态；换台机器也一样 | `GET /biz service-history/list`；B21 |
| AC7 | 代客预约（登记成访客、结账时选了会员）的服务也算在这位会员名下 | 同上，见 §2「哪些服务单算他的」 |
| AC8 | 金额只给有「看订单与金额」权限的人；零售查不到时记录照样列，金额空着 | 同上 |
| AC9 | 技师看到自己某一天的预约、正在做的、做完的，看不到别人的，看不到金额 | `GET my-schedule/get`；B23 |
| AC10 | 技师角色打开「我的今天」不再被拒绝 | B23 不再读全店看板 |
| AC11 | 顾客看到本人在各家店的服务与付款，看不到别人的，也看不到技师编号 | `GET /mp service-history/list` |
| AC12 | 旧版 Pocket 不受影响 | 只加接口，不改现有字段 |

**没落点的**：顾客的 H5 页面归任务 1.21；技师的业绩、提成归业绩那几项，这里不给数。

## §1 现状与影响面

- `AppointmentServiceImpl#listMyAppointments` 每行调一次 `StoreSaleCheckout#payment`：先查一次送审行，再调一次零售 `get`。零售的 `get` 又要查订单行、收款、退款、发票。一页 20 行就是 20 组。
- `#listAppointments` 不带付款，但每行为修订号多查一次行业库，而修订号本来就在行里。
- Pocket B10 用看板自己数：读三天的预约，再逐笔取详情，最多 60 笔，多了数不全。`BeautyBoard.revenue` 没人赋值，正式包恒为 0。
- 零售已有 `GET /biz/order/money-summary`：按钱进出的时间算收、退，订单页、收款页都用它。
- B21 的来店记录存在本机，只有这台机结过的。
- Pocket 代客预约先登记访客，会员号只记在本机；到结账才把会员号交给后端，写在送审行的冻结命令里，零售据此记买家。所以只按预约上的顾客找，会漏掉这类服务单。
- B23 调的是全店预约列表，要 `biz:booking:view`。技师角色只有 `biz:service:task:self`，会得到 403。

不受影响：餐饮（端口新方法有默认实现）、运营端、库表、权限码、错误码、i18n、配置。

## §2 方案

### 选择

- **不改库，不加迁移。** 现有索引够商家用；顾客那个口要加的索引见「性能」，等 H5 页面定了再加。
- **营收不新开口。** Pocket 直接读零售的金额统计。同一个数只有一处算法，权限也沿用零售的 `mch:pay:statement`。
- **技师的一天复用全店排程的算法**，只留他本人那一行，不另写一套。
- **服务历史按服务单列，不按零售订单列。** 店里问的是「上次做了什么、谁做的」，订单回答不了；金额附在后面。

### 契约变更

四个新接口，用 `scripts/check-url-naming.py --explain` 核过，合规：

| 接口 | 参数 | 权限 |
|---|---|---|
| `GET /biz/x/beauty/day-overview/get` | `?date=`，不给就是门店当地的今天，前后各 31 天 | 同预约列表 |
| `GET /biz/x/beauty/service-history/list` | `?memberNo=&page=&size=`，每页最多 50 | `biz:customer`；金额另要 `biz:order:view` |
| `GET /biz/x/beauty/my-schedule/get` | `?date=`，同上 | `biz:service:task:self`，且账号已绑定人员 |
| `GET /mp/x/beauty/service-history/list` | `?page=&size=` | 顾客本人 |

行业端口加一个方法，不带行业字样：

```text
IndustryStoreOrderPort.list(Collection<Ref(entityNo, storeNo, storeOrderNo)>) → List<View>
```

顺序不保证，查不到的不在结果里。带默认实现（逐张 `get`），餐饮的远程实现不用改；零售自己的实现一次查齐。美业与零售在同一个进程里，不加内部 HTTP 接口。

当日概览返回：

```text
date, zoneId
booked      当天的预约，不含已取消
expected    其中还没到店的
visitors    当天到店的
waiting     到了，还没开始做
inService   正在做
finished    做完了
```

服务历史一行是一张服务单：

```text
workOrderNo, appointmentNo, storeNo, status, openedAt, startedAt, finishedAt
items[]:   skuNo, status, qty, doneQty, startedAt, finishedAt, personnelNos[]
orders[]:  storeOrderNo, status, currency, totalMinor, paidMinor, refundedMinor
```

没有看金额权限时 `orders` 不给；顾客看时 `personnelNos` 不给。`my-schedule` 的返回与 `schedule-board` 相同，`resources` 至多一行。

### 规则：当日概览

1. 「当天」按门店当地日期。
2. `booked`、`expected` 按预约的开始时间算。占着时段还没确认的（`HELD`）不算预约；爽约的算预约，不算待到店。
3. `visitors` 按到店时间算，含现场客。一张预约算一位，系统现在不记同行人数。到店后又取消的也算来过，与排班报表一致，所以 `visitors` 可能大于后三项之和。
4. `waiting`、`inService`、`finished` 只数当天到店的那批人。昨晚到店、过了零点才做完的算昨天。
5. 「做完了」看服务单：项目都做完，或已经关单。预约本身要到关单才变成已完成，只看预约的话，做完还没结账的会一直算在「正在做」里。

### 规则：营收

`netMinor` = 收 − 退 − 退回的异常款，全店、当天、按钱进出的时间算。零售现有口径直接沿用：储值在充值时算，用余额付不再算一次；卖商品的钱也在里面。日期固定按 +08:00，与零售一致。

### 规则：哪些服务单算这位会员的

本店、没作废，满足任意一条：

1. 服务单登记的顾客就是他。
2. 登记的是访客，而这位访客已被他认领。
3. 结账时选的会员是他，且那次结账没被拒绝、没取消。

按开单时间从新到旧。没开工的也列，状态会写明：钱可能已经付了。金额取这张服务单下没被拒绝、没取消的门店订单，包括预约时线上付的。零售暂时查不到时 `orders` 里只有单号与已知的已付金额，其余为空。

### 规则：技师本人的一天

先认出登录账号绑定的人员，再按人员号从本店资源里取他那一行，请求里不接受人员号。没有班、没有安排的日子返回空的 `resources`。占用里没有顾客姓名，也没有金额。

### 规则：顾客本人

服务单登记的是他，或登记的访客此刻被他认领。认领要向会员侧现查，与看单张服务单同一要求，不只看本地回执。结账时店员选了他、但服务单登记的是别的访客的，不给他看：选错会员时不能把别人的记录给出去。

### 性能

一页历史固定查：服务单、任务、参与人员、送审行、零售批量读各一次，与行数无关。零售批量读固定三句：订单、行合计、收款。

- 当日概览走 `idx_bty_appointment_1`。到店不可能晚于预约结束，所以按开始时间往前多看一天就够，不必扫全表。
- 第 3 条「结账时选的会员」要在本店的送审行里找 JSON 里的会员号，没有索引。单店几万笔以内可以接受。
- 顾客那个口按服务单上的顾客身份跨店找，没有合用的索引，会扫全表。**建议美业 V5 加两个索引**，等 H5 页面定了一起上：`bty_work_order(tenant_no, identity_kind, identity_ref, created_at)`、`bty_service_submission(tenant_no, entity_no, work_order_no)`。这次没有写迁移。

### 模块设计

| 处 | 改动 |
|---|---|
| `IndustryStoreOrderPort`（宿主） | 加 `Ref` 与 `list` |
| `StoreOrderService`、`StoreOrderSettlementService`（宿主） | 批量读金额与已收 |
| `StoreSaleCheckout` | 付款状态改为按一批预约取，单笔也走它 |
| `ScheduleBoardService` | 加 `mine` |
| `DayOverviewService`、`ServiceHistoryService`（新） | 见上 |
| `beauty-web` | `BizScheduleBoardController` 加两个口；新 `BizServiceHistoryController`、`MpServiceHistoryController` |

### Pocket

- **B10**：統計條改读当日概览：預約、待到店、待服務、服務中、已完成，營收另取，写成「今天營收」一行。没有 `mch:pay:statement` 不请求、不显示营收；读不到显示「—」，不显示 0。
- **B21**：服務紀錄改读后端，分页；标题「來店（這台結帳的）」改成「來店」。没有看金额权限的不显示金额。
- **B23**：改读 `my-schedule`，可以前后换日期。同一笔预约的几项并成一行，写时段与服务名；没有顾客姓名、金额和过敏提醒，因为这个口不给。开始、完成照旧。业绩、提成在正式包一直是 0，不再显示。
- **B23 的入口**：正式包里原来没有任何地方能打开它。现在从 M14「我的」的「工作任務」进，只在美业店、有「我的服務任務」权限时出现；页面的门槛也从看预约改成这项权限。

旧后端没有新接口时，B10、B21、B23 显示读取失败，可以重试。**后端先上，再发 Pocket。**

### 不做

- 顾客的 H5 页面（1.21）。技师业绩、提成。
- `TradeExceptionServiceImpl` 的待办也是逐条查零售，正由售后那边改，这次不碰；以后可以换成 `list`。
- 多店合并的概览。

### 实施顺序

1. 端口批量读、预约列表、当日概览，B10。
2. 会员的服务历史，B21。
3. 技师本人的一天，B23；顾客本人的服务记录。

## §7 需要用户确认

没有。营收沿用零售口径，权限沿用现有权限码，都有已定的依据。

## §5 对账三 · 实现 → 需求（测试）

后端集成用例连本机真实 MySQL。Pocket 的写明 Pocket。

| AC | 测试 |
|---|---|
| AC1 | `DayOverviewIT#appointmentListsReadPaymentsInOneGo`（数 SQL 与端口调用次数） |
| AC2 | 同上 |
| AC3 | `StoreOrderMysqlTest#industryReadsManyOrdersInAFixedNumberOfQueries`、`IndustryStoreOrderPortImplTest` |
| AC4 | `DayOverviewIT`：`countsFollowAVisitFromBookingToFinish`、`dayBoundariesAndStatusesCount`、`permissionAndRange`；`BeautyNoIdPathTest#day_overview_takes_an_optional_date`；Pocket `BeautyReadsTest`：`todayComesFromTheServer`、`demoCountsFollowTheBoard` |
| AC5 | Pocket `BeautyReadsTest`：`revenueIsRetailNetOfToday`、`revenueNeedsPermissionAndFailureIsNotZero`，`ReceptionUiTest#homeShowsTodayAndRevenueByPermission` |
| AC6 | `ServiceHistoryIT`：`showsWhatWasDoneByWhomAndWhatWasPaid`、`pagesAreReadInAFixedNumberOfQueries`；`BeautyNoIdPathTest#service_history_is_paged_per_member_or_self`；Pocket `BeautyReadsTest#historyNamesServicesTechniciansAndNetPaid`、`ReceptionUiTest#customerHistoryPagesAndHidesMoney` |
| AC7 | `ServiceHistoryIT#belongsToTheMemberByIdentityClaimOrCheckout` |
| AC8 | `ServiceHistoryIT#moneyNeedsPermissionAndRetail`；Pocket `ReceptionUiTest#customerHistoryPagesAndHidesMoney` |
| AC9 | `ScheduleBoardIT#technicianSeesOnlyHisOwnDay`；`BeautyNoIdPathTest#my_schedule_takes_only_a_date`；Pocket `BeautyReadsTest#myDayGroupsItemsByAppointment`、`ReceptionUiTest#technicianDay` |
| AC10 | 后端权限由 AC9 的用例守住；Pocket 从「我的」点进 B23 这一步没有自动测试 |
| AC11 | `ServiceHistoryIT#customerSeesOnlyHisOwn` |
| AC12 | 没有删改现有字段；原有用例不改就过 |

结果：

| 范围 | 用例 | 结果 |
|---|---:|---|
| 宿主：`StoreOrderMysqlTest`、`IndustryStoreOrderPortImplTest` | 133 + 6 | 全过 |
| 美业：`DayOverviewIT`、`ServiceHistoryIT`、`ScheduleBoardIT`、`BeautyNoIdPathTest`、`BeautyBookingRoutesTest` | 4 + 5 + 8 + 18 + 1 | 全过 |
| 美业回归（第一批之后跑）：`AppointmentPersistenceIT`、`PricedCheckoutIT`、`SchedulingReportIT`、`StoreSaleCheckoutIT` | 5 + 26 + 3 + 46 | 全过 |
| Pocket：`BeautyControllersTest`、`BeautyReadsTest`、`ReceptionUiTest`、`RemoteBeautyTest`、`ScheduleBoardTest`、`MyselfTest` | 37 + 6 + 18 + 54 + 7 + 7 | 全过 |

没跑：两边的全量套件、.81 与真机。按 12-23 的约定，开发期只跑改到的单元测试，合并后统一跑。

`StoreOrderMysqlTest` 在基线上起不来，缺 `StoredValueReturnPort` 的替身。当时自己补了一个，合并时改用零售第六拨的那个。

## §6 对账二 · 设计 → 实现

ai-shop 三次提交 `077bd221c5`、`fda29d5a3f`、`bcd15b457a`，Pocket 一次 `f119f22a`。没动库表、迁移、权限码。与 §2 不同的：

| 处 | 设计 | 实现 |
|---|---|---|
| Pocket 的提交 | 每批一个 | 三批合成一个：B10、B21、B23 共用同一个读口文件，拆开后中间的提交编译不过 |
| 会员来过几次 | 没写 | 取服务历史的总数，读不到就不写；签到页的「第幾次到店」也改用它 |
| 结账后记一笔来店 | 没写 | 不再写本机，旧版留在本机的不再显示 |

## §8 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-23 | 建档 | 任务 1.29、2.23、2.24、2.25 |
| 2026-12-23 | 「做完了」改看服务单，不看预约 | 预约要到关单才变完成，做完没结账的会一直算正在做 |
| 2026-12-23 | 实现完；索引建议改到实际查询的列；补 B23 的入口 | 见 §6 |
