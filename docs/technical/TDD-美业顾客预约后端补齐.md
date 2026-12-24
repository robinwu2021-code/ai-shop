# TDD-美业顾客预约后端补齐

状态：已实现（未合并）
关联：[美业-任务清单](美业-任务清单.md) §1.0；[TDD-美业核心流程补齐-第三批](TDD-美业核心流程补齐-第三批.md)；[TDD-美业代客预约可选时段](TDD-美业代客预约可选时段.md)；[TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)
代码基线：ai-shop `4039d21fc7`
创建：2026-12-23 · 最后更新：2026-12-23

店里的预约、到店、服务、结账、退款都通了，剩下顾客自己约的后端和现场开单带会员号。本篇只改后端。H5 页面、顾客怎么登录都还没定，不在这里做；接口怎么接见 §3。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 顾客查可约时段能整单指定一位技师，也能按项指定 | `PublicAvailabilityQuery.requestedPersonnelNo`；按项的原来就收 |
| AC2 | 顾客能拿到可选技师名单，只有称呼和能做的项目 | `GET /mp/x/beauty/staff/list` |
| AC3 | 「我的预约」清单与详情带时间、项目、技师、门店、金额、付款状态，以及现在能不能改、取消、付款 | `MyBookingVO`，`AppointmentBoardReader#mine` |
| AC4 | 清单批量查，查询次数不随条数增长 | 同上 |
| AC5 | 改约查时段不算自己占的那段，只能用于本人的预约 | `PublicAvailabilityQuery.appointmentNo`，`queryMyAvailability` |
| AC6 | 别人的单号一律拒绝，看不出存不存在 | `AppointmentAccess#root`、`AppointmentPreparation#own` |
| AC7 | 顾客会遇到的拒绝原因 H5 都有词条 | §2「拒绝原因」 |
| AC8 | 现场开单能带会员号：是本主体的会员，登记成会员；同键重送结果不变；不带时照旧 | `ReceiveWalkInReq.memberNo` |

## §1 现状与影响面

核对后已经有的，不重做：

- 按项指定技师：查时段与试算的 `items[].requestedPersonnelNo` 顾客端已经收，只是没有整单的那一个。
- 清单与详情已有付款进度 `payment`；下单、改约、取消、去付款的接口都在。

缺的：

- 查时段不能整单指定；每 5 分钟试一次、最多 48 次，一次只能查 4 小时，页面要查一整天得发 6 次以上。
- 没有给顾客看的技师名单。
- 清单每行只有单号、版本、状态和付款进度。详情的 `availableActions` 只要是已确认就给「能取消」，过了自助取消时间、已经付款的也给，点了才被拒。
- 改约时自己占的那段算占用，原来的时间约不回去。
- 别人的单号回 403、不存在的回 404，能试出单号存不存在。预览号也一样。
- 过了自助取消时间、约不到、选的时间已过、预览过期、项目停售，都没有原因码；资源被占的下单回的是 `REJECTED`，也没有原因。
- 现场开单只收会员出示的凭据或散客号。

影响面：美业插件，H5 与运营端的词条文件。零售、餐饮不动。

## §2 方案与计划

### 契约变更

库表、权限码、角色、配置都不动，**没有要执行的脚本**。`/mp/x/beauty/**` 由网关整段放行、登录在业务层判，新接口不用登记权限或路由规则。

新接口：

| 接口 | 参数 | 说明 |
|---|---|---|
| `GET /mp/x/beauty/staff/list` | `storeNo` | 不用登录，与查时段一致。回 `[{personnelNo, name, services:[{goodsNo, skuNo}]}]`；`skuNo` 为空表示这个商品的每个规格都会 |

名单只列对顾客公开、在本店任职、有排班资源、至少会做一项的人。此刻在不在岗、电话、帐号都不给。

加字段：

| 接口 | 字段 | 说明 |
|---|---|---|
| `POST availability/list` 请求 | `requestedPersonnelNo` | 整单指定的技师；某一项自己指定了就按那一项的 |
| 同上 | `stepMinutes` | 每隔几分钟试一次，5 的倍数，最大 60；不给是 5 |
| 同上 | `appointmentNo` | 正在改约的本人预约，它自己占的不算。带了就要登录 |
| `GET appointment/list` 每行、`GET appointment/get` | `booking` | 见下表 |
| 下单、改约的返回 | `failureCode` | `operationState` 是 `REJECTED` 时为什么没约上；店里的下单、改约也带 |
| `POST /biz/x/beauty/walk-in/create` 请求 | `memberNo` | 会员号；与 `customerRef`、`guestNo` 三选一 |

`booking`（清单与详情同一个形状）：

| 字段 | 说明 |
|---|---|
| `storeNo`、`storeName` | 门店；名字暂时查不到时没有 |
| `startAt`、`endAt` | 预约时间 |
| `items[]` | 每一项：项目名、做这一项的技师称呼、起止时间、指定的技师；店里撤掉的不在里面 |
| `priceMinor`、`currency` | 各项价格合计；免费补做是 0。已经建了订单的，应付以 `payment.dueMinor` 为准 |
| `paymentState` | `UNPAID` / `PARTLY_PAID` / `PAID`；已取消、爽约的没有 |
| `availableActions` | 现在能做的：`CHANGE`、`CANCEL`、`PAY` |

详情最外层原有的 `availableActions` 改为与 `booking` 里的一致：不能自己取消的不再给 `CANCEL`，能付款的多一个 `PAY`。这个接口现在没有页面在用。

行为变化：顾客用别人的预约号或预览号，由 403 改为 404，与不存在的一样。店员的不变。

### 能不能改、取消、付款

与真正执行时同一套判断，页面拿到的只是当时的结果，提交时仍会再判：

| 动作 | 条件 |
|---|---|
| `CHANGE` | 已确认，且有生效的安排 |
| `CANCEL` | 已确认；门店允许自助取消，且还没过免费取消的时间；没有线上付清 |
| `PAY` | 不是免费补做；有一张还没付的线上订单，或已确认、没开服务单、还没建过有效的订单 |

「门店允不允许、过没过时间」只写在 `AppointmentMatching.Snapshot#customerMayCancel`，取消与清单都用它。

### 拒绝原因

| 情形 | 错误码 | 原因 |
|---|---|---|
| 约不到（没班、约满、技师不会做） | 10409 | `RESOURCE_UNAVAILABLE`（原来没有原因） |
| 选的时间已经过了 | 10400 | `PLAN_START_IN_PAST`（原来没有原因） |
| 预览过了 5 分钟才提交 | 10409 | `HOLD_NOT_LIVE`（原来没有原因） |
| 项目暂停销售 | 10409 | `GOODS_SALE_PAUSED`（原来没有原因，H5 补词条） |
| 去付款时项目超过今日限量 | 10409 | `GOODS_SALE_LIMIT_SHORT`（H5 补词条） |
| 过了自助取消时间，或门店不让自己取消 | 10409 | `SELF_CANCEL_CLOSED`（新增） |

错误码都不变，只是多了 `data.reason`；店里同样的情形也会带上。没有原因的冲突（同时有人在改等）H5 用通用那句「请刷新后再试」。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api` `MyBookingVO`、`PublicStaffVO` | 返回体 |
| 修改 | `beauty-api` `PublicAvailabilityQuery`、`MyAppointmentVO`、`MyAppointmentDetailVO`、`AppointmentVO`、`ReceiveWalkInReq`、`BeautyReasons` | 加字段、加原因 |
| 修改 | `beauty-api` `AppointmentAvailabilityService`、`StaffDirectoryService` | 各加一个方法 |
| 修改 | `beauty-core` `AppointmentAvailabilityServiceImpl`、`AppointmentMatching`、`AppointmentPreparation`、`AppointmentServiceImpl`、`AppointmentAccess` | 查时段、原因、归属 |
| 修改 | `beauty-core` `AppointmentBoardReader`、`AppointmentPersistence`、`RedoAppointments`、`DisplayNames`、`StoreSaleCheckout` | 一页可以跨主体，一次读完 |
| 修改 | `beauty-core` `StaffDirectoryServiceImpl`、`ReceptionCoordinator` 与两个配置类 | 公开名单、会员号 |
| 新增 / 修改 | `beauty-web` `MpStaffController`、`MpAvailabilityController` | 入口 |
| 修改 | `beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts`、`checkout-h5/src/beauty-reason.ts` | 词条 |

清单一页的预约可能来自几个主体、几家店。行业库各表按整页一次查；门店名一次取；项目名和技师称呼的平台接口按店问，所以每多一家**店**多问一次，与条数无关。

美业独立部署时，带 `appointmentNo` 的查时段与公开名单还没有远程实现，前者回 `DEPENDENCY_UNAVAILABLE`。现在都是同进程，用不到。

### 计划

1. 查时段、改约查时段与公开技师名单（AC1、AC2、AC5）。
2. 清单与详情（AC3、AC4）。
3. 归属与原因（AC6、AC7）。
4. 现场开单会员号（AC8）。
5. 一起编译，跑单元测试与受影响的连库用例。

## §3 H5 与 App 要怎么接

### H5 预约页

1. 选店、选项目：`GET store/get`、`GET service/get`（原有）。
2. 选技师（可跳过）：`GET staff/list?storeNo=`。每一项只列 `services` 里有它的人：`goodsNo` 相同，且 `skuNo` 为空或相同。
3. 选时间：`POST availability/list`，带 `storeNo`、`items`、`from`、`to`，指定了技师就带 `requestedPersonnelNo`，各项不同人就放在 `items[].requestedPersonnelNo`。查一天用 `stepMinutes: 30`（正好 48 次）。`complete=false` 时提示没查全，不要说成约满。
4. 试算：`POST appointment/preview`，参数同上加 `startAt`；5 分钟内提交。
5. 下单：`POST appointment/create`，带请求头 `Idempotency-Key`。**`operationState` 是 `REJECTED` 时没约上**，用 `beautyReason(lang, { reason: failureCode })` 出文案，回到选时间。
6. 去付款：`POST appointment/pay`，跳到返回的链接。

### H5「我的预约」

- 清单 `GET appointment/list?page=&size=`，可带 `from`、`to`、`status`；直接用每行的 `booking`。
- 按钮按 `booking.availableActions` 显示。不能取消、也不能改的，提示联系门店。
- 改约：`POST availability/list` 带 `appointmentNo` → `POST appointment/change/preview` → `POST appointment/change/create`。结果同样要看 `operationState` 与 `failureCode`。
- 报错统一用 `beautyReason(lang, data)`。10404 显示「找不到这笔预约」。

第 4 步以后都要顾客登录。登录方式还没定。

### Pocket

- 现场开单选了会员就送 `memberNo`，不再先登记成散客；`customerRef`、`guestNo`、`memberNo` 只送一个。换了顾客要换请求键。
- 店里下单、改约回 `REJECTED` 时，可以用 `failureCode` 出原因。
- 从 `beauty-reasons.txt` 拷一份，补 `SELF_CANCEL_CLOSED` 的词条。

## §4 没做的

- H5 页面与顾客登录：没定。
- 查时段、技师名单不用登录。限流另见 [TDD-免登录查询按IP限流](TDD-免登录查询按IP限流.md)。

## §5 对账三 · 实现 → 验证

连库用例都在新增的 `CustomerBookingIT`（真实 MySQL 与占用引擎，零售、会员、门店名是替身），另写了类名的除外。

| AC | 测试 |
|---|---|
| AC1 | `customersCanAskForATechnician` |
| AC2 | `publicStaffListOnlyHasPeopleACustomerCanPick`、`BeautyNoIdPathTest#public_staff_list_only_has_names_and_services` |
| AC3 | `listTellsWhatWasBookedAndWhatCanBeDone`、`lateCancellationAndArrival`、`RedoAppointmentIT#redoIsFreeFromBookingToClosing` |
| AC4 | `listTellsWhatWasBookedAndWhatCanBeDone`（一条与四条查询次数相同）、`DayOverviewIT#appointmentListsReadPaymentsInOneGo` |
| AC5 | `ownTimeIsFreeWhenRescheduling`、`BeautyNoIdPathTest#own_appointment_needs_a_login_when_asking_for_times` |
| AC6 | `someoneElsesNumbersLookLikeTheyDoNotExist` |
| AC7 | `refusalsCarryAReason`、`lateCancellationAndArrival`、`BeautyReasonsTest` |
| AC8 | `walkInWithAMemberNumber`、`WalkInRecoveryIT`（原有各条不变） |

跑过的：`beauty-core` 与 `beauty-web` 单测 266，受影响的 14 个连库类 228；`beauty-channel` 10（跳过 1）、`beauty-server` 32；宿主 `BeautyCatalogBeanNamesTest` 2。都通过。

## §6 偏差与没验证的

- 真实会员库没连，「别家的会员」由替身回 404；真实实现是 `MemberCodeResolveServiceImpl#requireCounterReference`，按主体查，预约带会员号用的就是它。会员要关联了有效账号才认得，这点也与预约一样。
- 一页跨几家店的只做了代码，用例里只有一家店。
- H5 与运营端的词条只查了有没有、语法对不对；本工作树没装前端测试工具，两端的单测没跑。
