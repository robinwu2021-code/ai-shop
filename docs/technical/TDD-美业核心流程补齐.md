# TDD-美业核心流程补齐

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) §1.0 的 5.2、5.4、5.7、5.11、5.13、5.16、5.20、5.24、5.27、5.31；[TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)；[TDD-美业收退款异常待办](TDD-美业收退款异常待办.md)
代码基线：ai-shop `fcea012b53`
创建：2026-12-23 · 最后更新：2026-12-26（补 5.55 顾客名）

预约、到店、服务、结账四步里，有些事只有「建预约的那台机器」或店主才做得成。这一批把判断移到后端：结账按服务单认顾客，签到按店员的权限，名单和清单由后端一次给齐。只改后端；App 怎么接见 §3。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 5.20 结账不送顾客时，后端按服务单认：会员记为买家，散客没有买家 | `ServiceSubmissionServiceImpl`、`StoreSaleCheckout.Frozen#buyerUserNo` |
| AC2 | 5.20 送了顾客的照旧校验；券只能用在请求指定的会员或服务单自己的顾客身上，认不出账号就不能用券 | 同上 |
| AC3 | 5.11 有预约管理权限的店员，不要凭证就能签到本店预约；操作人留得下来 | `ReceptionCoordinator#checkIn`、审计 `APPOINTMENT_CHECK_IN` |
| AC4 | 5.11 带了凭证照旧核对；顾客自己签到的规则不变 | 同上，`checkInMine` 不动 |
| AC5 | 5.2 能看预约的人读得到本店技师：人员号、显示名、会做的项目、此刻在不在岗；没有电话 | `GET staff/list` |
| AC6 | 5.2 平台读不到人员时报错，不返回空名单 | 同上 |
| AC7 | 5.4 预约清单每行带称呼、遮罩电话、是不是会员、每项的项目与技师与起止、服务单、付款与做完状态 | `AppointmentSummaryVO`、`AppointmentBoardReader` |
| AC8 | 5.4 没有顾客资料权限的，称呼、电话、会员都不给；其余照给 | 同上 |
| AC9 | 5.4 可以按开始时间正序；不说就和以前一样倒序。查询次数不随行数增长 | `AppointmentQuery#sort` |
| AC10 | 5.27 退了一项、另一项还没退，仍列为「收了款没用上」；都退完才不列。后台提醒同一口径 | `TradeExceptionServiceImpl` |
| AC11 | 5.7 预约可以带会员号，会员要属于本主体；登记成会员而不是散客 | `PreviewAppointmentReq`、`CreateAppointmentReq` 的 `memberNo` |
| AC12 | 5.13 过了时间、还没到时间、被别人改过、没查全、暂时不可用，端上分得开 | 明细码，见 §2 |
| AC13 | 5.16 技师任务带项目名、预约时间、顾客称呼；没有顾客资料权限的只给遮罩称呼 | `MyTask` |
| AC14 | 5.24 工单账单的每张门店订单带单号和付款方式 | `IndustryStoreOrderPort.View#paymentMethods`、`SourceBillVO` |
| AC15 | 5.31 三处测试守卫与现状一致 | §2「测试守卫」 |
| AC17 | 5.55 店员看的页面与单据上，会员显示的是本店登记的名字，不是账号默认的「微信用户」；会员查不到时照旧显示昵称，清单与打印都不失败。顾客看得到的地方不出现这个名字 | `MemberQueryPort#membersAmong`、`DisplayNames`、`BeautyPrintSourceFactsPortImpl`，见 §2「顾客名」 |
| AC16 | 旧版 App 照常能用：不改已有字段的含义，默认排序不变，旧请求的重放摘要不变 | 只加可空字段 |

**孤立项**：没有落点的 AC 无；设计里没有挂不上 AC 的条目。

## §1 现状与影响面

- 结账：`SourceSelection.counterCustomer` 必填，App 只能拿本机存的散客凭证或会员号来填。别台登记的、顾客自己约的，这台机器填不出来。服务单上其实有 `identityKind`、`identityRef`。
- 签到：`BAPI-047` 要散客令牌或会员短时凭证。令牌只在登记那一次返回，只存在那台机器上。
- 技师名单：只有店主权限的排班接口能读。
- 预约清单：每行只有号、时间、状态。App 要逐笔取详情，还只能倒序取，超过 60 笔时当天最早的那些看不到。
- 收款异常：退过一分钱就算处理过了。
- 账单：没有付款方式，App 只能一律写「收銀」。

不受影响：餐饮、顾客 H5 的接口、权限码、库表。零售只多给两个只读事实（付款方式、按账号批量取称呼与会员）。

**不需要脚本**：不加表、不加列；`/biz/x/beauty/.+` 已在网关整段放行，新接口不用加规则。

## §2 方案

### 契约变更

库表、权限码、配置：都不动。

**新接口** `GET /biz/x/beauty/staff/list`（权限同预约列表：`biz:booking:view` 或 `biz:booking:manage`）→ `List<StaffBriefVO>`：

| 字段 | 说明 |
|---|---|
| `personnelNo`、`name` | 人员号、显示名 |
| `services[]` | 会做的项目：`goodsNo`、`skuNo`（空＝这个商品的每个规格都会） |
| `onDuty` | 此刻排了班，也没请假、没停约 |

只列在本店任职、已经是排班资源的人；还没进排班的约不了，也不在里面。

**加字段**（路径都在 `/biz/x/beauty/` 下）

| 接口 | 字段 | 说明 |
|---|---|---|
| `POST service-submission/create`、`service-submission/quote` | `source.counterCustomer` 可以不送 | 不送由后端认 |
| `POST arrival/create` | `identityProof` 可以不送 | 不送按店员权限签到 |
| `POST appointment/preview`、`appointment/create` | `memberNo` | 与 `customerRef`、`guestNo` 至多一个；两步要给同一个 |
| `GET appointment/list` 请求 | `sort` | `START_ASC` 按开始时间正序；不送＝倒序 |
| `GET appointment/list` 返回、详情里的摘要 | `customer`、`items`、`workOrderNo`、`workOrderStatus`、`paymentState` | 见下；详情里这些为空，详情已有各自的字段 |
| `GET service-task/mine` | `serviceName`、`plannedStartAt`、`plannedEndAt`、`customerName` | 时间是这一项自己的，不是整笔预约的 |
| `GET work-order/bill` | 来源的 `paymentMethods[]` | 单号 `storeOrderNo` 本来就有 |

预约摘要：

- `customer`：`name`、`phoneMasked`、`member`。没有顾客资料权限时整个为空。匿名预约也为空。
- `items[]`：`appointmentItemNo`、`skuNo`、`goodsNo`、`serviceName`、`staff[]`（`personnelNo`、`name`，一项可能有两位技师）、`startAt`、`endAt`。到店后加的项目也在里面，因为加项会更新当前安排。
- `paymentState`：`UNPAID` 一项都没付；`PARTLY_PAID` 付了一部分；`PAID` 都付清（退完的也算结清）。已取消、爽约、没排定的预约为空。
- 「待关单」＝`workOrderStatus` 是 `FINISHED` 且 `paymentState` 是 `PAID`，不另造状态。

**明细码**（`data.reason`；错误码本身不变）

| 码 | 什么时候 | 错误码 |
|---|---|---|
| `ARRIVAL_REQUIRES_RESCHEDULE`（已有） | 过了预约的结束时间 | 80105 |
| `APPOINTMENT_NOT_STARTED`（新） | 还没到约定的开始时间，不能记爽约 | 10409 |
| `APPOINTMENT_CHANGED`（新） | 预约被别人改过，要重新读一次再试 | 10409 |
| `SEARCH_INCOMPLETE`（新） | 可约的时间没能查全 | 80104 |
| `DEPENDENCY_UNAVAILABLE`（新） | 系统暂时不可用，可以重试 | 80107 |

后三个顾客也会遇到，H5 一并加词条；运营端五个都有。

### 各件的做法

1. **认顾客（5.20）**。请求送了就走原来的路。没送：服务单是会员的，直接用那个账号；是散客的，查登记，被认领过就用认领的账号，否则没有买家。结账原本就要「顾客资料」权限，这次没有改。这一步在事务外、重放判断之后做，所以重放不再问一次。账号存进冻结命令的 `buyerUserNo`，建单时交给零售。认不出账号又选了券的，直接回 `COUPON_NOT_APPLICABLE`。试算与送审用同一个判断。
2. **店员签到（5.11）**。权限由 `biz:booking:manage` 判，不再另要顾客资料权限；带凭证的仍要，因为要读顾客资料。操作人记在接待操作与预约上，再记一条审计。匿名预约仍回 80108：没有登记任何人，签到后也结不成会员的账，要先登记。
3. **技师简表（5.2）**。名单取自排班资源，任职与显示名问平台，技能取自行业库，在岗问预约引擎此刻的班次。任一处失败就报错。
4. **预约清单（5.4）**。`AppointmentBoardReader` 按一页批量取：安排、服务单、任务、绑定、送审各一次，名字各一次。项目名、技师名、顾客名读不到时该字段为空、记日志，清单照常给——它们只是显示用的，号都还在。
5. **还没退的项（5.27）**。已付且退过款的，按冻结的服务行向零售问每行退了几份；还有没退完的行就仍然列出。零售查不到时也列。**只按金额退、没分到行上的，行数没变，仍算没处理**：分不清退的是哪一项，宁可多提醒。
6. **会员预约（5.7）**。会员号按本主体换成账号，写进预约的顾客；创建时再核一次与预览是同一人。
7. **技师任务（5.16）**。遮罩称呼＝首字加 `**`，与配送单同一写法；任何情况都不给电话。
8. **付款方式（5.24）**。零售按收款流水给去重后的方式，用零售订单页同一套词（`CASH`、`CARD`、`EXTERNAL_POS` 外接刷卡机、`BANK_TRANSFER` 等；没记方式的线上付给支付渠道）。退款行不算。

### 顾客名（5.55，2026-12-26）

**原来**：有账号的顾客只取账号昵称，没改过的就是「微信用户」。会员端口只回答是不是会员，不带名字。

**名字在哪**：会员没有单独的姓名列。商家给会员登记的名字存在主体会员的 `mbr_member.remark`，Pocket 新增会员时填的「姓名」、会员名单上显示的名字都是它。

**端口**：`MemberQueryPort#membersAmong(entityNo, userNos)` 由返回账号集合改成返回 `账号 → MemberBrief(name)`。是不是会员与名字一次查出，不多一次查询。口径不变：只给本主体的有效会员，线索与拉黑的不在里面。这个方法只有美业在用；美业不直接读会员表。

**先后**：

| 顾客 | 显示 |
|---|---|
| 散客，这次登记了称呼 | 登记的称呼 |
| 有账号（含认领过、没留称呼的散客），是本店会员且登记了名字 | 会员名 |
| 其余有账号的 | 账号昵称 |

散客的称呼排在最前：那是店员为这一次来访登记的，原来就排在账号资料前面。

- 用到的地方：预约清单与详情、我的任务、服务单与任务单。Pocket 的服务单、结账、会员优惠标题用的都是预约清单这个名字。
- **顾客看得到的地方不用会员名**：它是店员随手写的备注（两端 App 都标成「备注」，例「三樓陳小姐」）。
  - 消费凭条（`SERVICE_COMPLETE`）照旧印账号昵称：打印目录写明它「交給顧客」。
  - 服务单（`SERVICE_ORDER`）、任务单（`SERVICE_START`）印会员名：任务单给技师；服务单写的是要做哪些、谁来做，带「施作前請看手機上的過敏提醒」这类给店员的提示，打印目录、模板设计与 Pocket 都没有说它交给顾客。店里若改成给顾客，要一起改回昵称。
  - 顾客端接口（`/mp/x/beauty`）都不带：`DisplayNames#customers` 只有商家的预约清单、详情、过时没处理的预约与技师任务在用；顾客自己的详情里 `customer` 固定为空。
- 会员查不到：清单与任务退回昵称，是不是会员留空；打印也退回昵称。都记日志。
- 遮罩不变：没有顾客资料权限的，任务上只给「首字＋**」，清单不给顾客。
- 打印单据的单号含内容摘要，名字变了就是新的一张；已经打过的那张不受影响。

### 测试守卫（5.31）

- 设计表清单补 `bty_service_aftersale`，它是现行表。
- `RetiredBeautyMigrationRefTest` 不再把 `shop.beauty.migration.mode` 当退役，美业迁移现在就靠它开关。
- `StoreSaleFixture` 的付款、退款事件补 `currency` 与 `userNo`，与真实事件一致。

### 模块设计

| 动作 | 路径（美业插件内省略前缀） | 说明 |
|---|---|---|
| 新增 | `service/impl/AppointmentBoardReader` | 预约清单一页的批量投影 |
| 新增 | `service/impl/DisplayNames` | 项目、技师、顾客的显示名，遮罩电话，是否会员；5.4、5.16 共用 |
| 新增 | `StaffDirectoryService` 与实现、`BizStaffController`、`StaffBriefVO` | 5.2 |
| 修改 | `ServiceSubmissionServiceImpl`、`StoreSaleCheckout`、`SubmitServicesReq` | 5.20 |
| 修改 | `ReceptionCoordinator`、`BeautyAudit`、`BeautyReasons` 与三处词条 | 5.11、5.13 |
| 修改 | `AppointmentServiceImpl`、`AppointmentPreparation`、预约的请求与返回体 | 5.4、5.7、5.13 |
| 修改 | `TradeExceptionServiceImpl` | 5.27 |
| 修改 | `ServiceTaskWorkflowServiceImpl` | 5.16 |
| 修改 | `WorkOrderBillServiceImpl`、`SourceBillVO`；零售 `IndustryStoreOrderPort`、其实现与收款流水查询 | 5.24 |
| 修改 | `UserQueryPort`、`PersonPort`、`MemberQueryPort` 与实现 | 各加一个批量读 |

## §3 App 要怎么接

路径都在 `/biz/x/beauty/` 下。**响应多出来的字段，旧后端就是没有这个键，按「不知道」处理，不要当成 0 或 false。请求多出来的字段，旧后端多半直接回 10400。** 先升后端再发 App，下面的退路只用来兜住版本不齐的那段时间。

| 件 | 接口 | App 做什么 | 旧后端怎么退回 |
|---|---|---|---|
| 5.20 | `POST service-submission/create`、`quote` | `source` 里不送 `counterCustomer`，不用再读本机存的散客凭证。只有用某位会员的券时才送 `{"kind":"USER","memberNo":…}` | 不送会回 10400。本机有凭证或会员号的，带上换新的幂等键再送一次；没有的，照旧提示 |
| 5.11 | `POST arrival/create` | 不送 `identityProof`，只送 `appointmentNo`、`expectedRevision`。登录的人要有「管理预约」 | 不送会回 10400。本机有凭证就带上再送一次，没有的照旧提示 |
| 5.11 | 同上 | 回 80108＝这笔预约没登记顾客，引导先登记 | 一样 |
| 5.2 | `GET staff/list` | 选技师、按人看、显示名字都用它，不再用店主才能读的排班接口。`skuNo` 为空表示这个商品的每个规格都会 | 回 404 就退回排班接口；报错要说「读不到」，不要显示成没有技师 |
| 5.4 | `GET appointment/list` | 加 `sort=START_ASC`，一页就够画清单，不用再逐笔取详情 | 旧后端忽略 `sort`，照旧倒序。**看返回的行有没有 `items` 这个键**：没有就是旧后端，自己翻页排序并逐笔取详情 |
| 5.4 | 同上 | `customer` 为空：没有权限，或没登记过顾客。`paymentState` 为空：这个状态不谈付没付，或查不出来，不要显示成未付 | 同上 |
| 5.4 | 同上 | 「待关单」＝`workOrderStatus` 是 `FINISHED` 且 `paymentState` 是 `PAID` | 同上 |
| 5.7 | `POST appointment/preview`、`appointment/create` | 选了会员就两步都带同一个 `memberNo`，不带 `customerRef`、`guestNo`。要「顾客资料」权限 | 回 10400 就按以前的散客登记走 |
| 5.13 | 各接口的 `data.reason` | 按 §2 的明细码显示；词条清单见 `backend-plugins/shop-industry-beauty/beauty-reasons.txt`，要把新的这份拷过去 | 没有 `reason` 就按错误码显示 |
| 5.16 | `GET service-task/mine` | 显示 `serviceName`、`plannedStartAt`、`plannedEndAt`、`customerName`（可能是「王**」） | 没有这些键就只显示单号 |
| 5.24 | `GET work-order/bill` | 收据印 `sources[].storeOrderNo` 与 `paymentMethods`。空表＝还没收到钱 | 没有 `paymentMethods` 就不印付款方式，不要写死「收銀」 |

## §5 对账三 · 实现 → 验证

| AC | 测试 |
|---|---|
| AC1 | `CoreFlowIT#checkoutRecognisesTheCustomerOfTheWorkOrder`、`BeautyBm04IngressTest#sourceSelectionAcceptsOnlyStoreSale` |
| AC2 | `CoreFlowIT#guestCheckoutHasNoBuyerUntilClaimed`；送了顾客照旧：`StoreSaleBenefitIT`、`StoreSaleCheckoutIT` |
| AC3 | `CoreFlowIT#staffCheckInNeedsNoProofAndIsAudited`、`#staffCheckInStaysInsideThePermissionAndTheStore` |
| AC4 | `ReceptionBusinessIT`（带凭证、顾客自己签到、匿名 80108） |
| AC5 | `CoreFlowIT#staffListShowsSkillsAndDuty`、`BeautyNoIdPathTest#staff_list_is_scoped_to_the_current_store` |
| AC6 | `CoreFlowIT#staffListShowsSkillsAndDuty` |
| AC7 | `CoreFlowIT#boardCarriesWhatTheCounterNeeds`、`DisplayNamesTest`、`MemberAudienceFlowTest#manyUsersAtOnce` |
| AC8 | `CoreFlowIT#boardHidesTheCustomerWithoutPermission` |
| AC9 | `CoreFlowIT#boardCarriesWhatTheCounterNeeds`、`DayOverviewIT#appointmentListsReadPaymentsInOneGo`（查询次数）、`BeautyNoIdPathTest#appointment_list_takes_an_optional_sort` |
| AC10 | `TradeExceptionIT#refundingOneOfTwoUnusedServicesKeepsItListed`、`#listedUntilTheUnusedServiceItselfIsRefunded` |
| AC11 | `CoreFlowIT#appointmentForAMember` |
| AC12 | `BeautyReasonsTest`、`CoreFlowIT#staffCheckInNeedsNoProofAndIsAudited`、`#noShowBeforeTheTimeSaysSo` |
| AC13 | `CoreFlowIT#myTasksSayWhatWhenAndForWhom`、`DisplayNamesTest#maskedNameKeepsOneWholeCharacter` |
| AC14 | `CoreFlowIT#billNamesOrdersAndPaymentMethods`、`IndustryStoreOrderPortImplTest#singleReadNamesThePaymentMethods`、`StoreOrderMysqlTest#industryReadsManyOrdersInAFixedNumberOfQueries` |
| AC15 | `RetiredBeautyMigrationRefTest`；`DesignTableNameTest` 里已没有美业的表，但还有别的模块没登记，这条测试仍是红的 |
| AC17 | `MemberAudienceFlowTest#manyUsersAtOnce`、`DisplayNamesTest#membersGoByTheNameTheStoreGaveThem`、`#memberNameSurvivesAMissingAccount`、`#unreachableMemberServiceLeavesMembershipOpen`、`BeautyPrintSourceFactsPortImplTest#membersArePrintedByTheNameTheStoreGaveThem`、`#receiptHandedToTheCustomerDoesNotShowTheStoresNote`；顾客端：`CoreFlowIT#customersNeverSeeTheStoresNote`；清单与任务：`CoreFlowIT` |
| AC16 | 原有的 `StoreSaleCheckoutIT`、`PricedCheckoutIT`、`AppointmentBusinessIT`（旧请求与重放） |

## §6 偏差与没做的

- 清单每一项的技师由单个改成 `staff[]`：有的项目要两位技师一起做。
- `ReceptionBusinessIT` 原来守着「有顾客的预约仍须带凭证」，5.11 改了这条规则，断言随之去掉。
- `TradeExceptionIT` 原来守着「退过一部分就不列」，5.27 改了口径，改成退掉那一项才不列。
- 预置角色「前台接待」只有看和管理预约，没有「顾客资料」。5.11 之后能签到，但开单会回 403。用户 12-23 定：加上，并能结账和收款。迁移 `db/n_base/V9__receptionist_front_desk_perms.sql`（主库 `n_base`，由 root 执行）补 `biz:customer`、`biz:order:view`、`trade:checkout:prepare`、`mch:pay:collect`、`pay:cash:receive`、`pos:shift:own`；不给退款和改价。模板在正式库仍是未发布的草稿，没有门店在用；迁移只改草稿，不发布。
- 会员号只加在预约上，现场直接开单（`walk-in/create`）没有加。
- 只按金额退、没分到行上的，仍列为没处理；要让它消失得在零售按行退。
- 5.55：b-app 新增会员时这一栏叫「备注」，店家可能写的不是名字；写了什么，店员的清单、服务单和任务单上就显示什么。交给顾客的消费凭条与顾客端接口不带。
