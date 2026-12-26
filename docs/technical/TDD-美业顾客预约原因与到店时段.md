# TDD-美业顾客预约原因与到店时段

状态：已实现，未部署（用户 2026-12-24「都照建议做，补预约接口，不部署」）
档位：1（改接口返回与预约判断；不动库表、权限、配置）
关联：[TDD-美业顾客网页预约](TDD-美业顾客网页预约.md) §4 的 G3–G7、G9、G11 · [TDD-美业顾客可约项目清单](TDD-美业顾客可约项目清单.md)（G1、G2、G8） · [TDD-限量与临时停售](TDD-限量与临时停售.md)
创建：2026-12-24 · 最后更新：2026-12-26（补 5.56 标价 0 元，见 §2.3）

顾客约不上、不能取消时，接口要说得出原因；售卖时段按到店时间判断，不按下单那一刻。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 设了售卖时段的项目，时段外也能预约时段内的时间；约时段外的时间拒绝并说明原因（G4） | `AppointmentMatching#allocatePlan` 按这次安排的开始时间判，原因 `OUTSIDE_SALE_HOURS` |
| AC2 | 顾客预约、店员代约、改约、现场开单、加项、到店后重排用同一条判断 | 都经过 `allocatePlan` |
| AC3 | 查时段没有结果时，分得出「这天不提供」与「约满」（G3） | 查时段返回加 `reason` |
| AC4 | 看好时间后项目改了价格、时长，提交时说得出原因（G7） | `AppointmentPreparation#prepareAppointment`、`AppointmentMatching#loadInputs`，原因 `SERVICE_CHANGED` |
| AC5 | 取消被拒时带原因（G9） | `AppointmentPreparation#requireChangeable` 补 `APPOINTMENT_CHANGED` |
| AC6 | 我的预约带门店地址、自己取消的截止时间、不能取消的原因（G5） | `MyBookingVO` 加三个字段 |
| AC7 | 我的预约能按时间正序（G11） | `MyAppointmentQuery.sort=START_ASC` |
| AC8 | 新原因码三端都有词条 | `ops-web`、`checkout-h5`、Pocket |
| AC9 | 标价 0 元的项目不能约、不能改约、不能现场开单、不能加项，并说明原因（5.56） | `AppointmentMatching#loadInputs`，原因 `SERVICE_PRICE_ZERO`，见 §2.3 |
| AC10 | 不误拦：免费补做、打折、随单商品、已约好或已开单的旧数据（5.56） | §2.3 |

不做：门店电话（G6，另见 [TDD-门店对外电话](TDD-门店对外电话.md)）、付完跳回（G10）、顾客网页页面。

## §1 现状

**售卖时段（G4）**：时段存在门店的售卖目录，只有美业在用它判断。零售的线上下单、柜台、行业建单都不看，所以这次不动零售。

| 路径 | 入口 | 原来怎么判 |
|---|---|---|
| 顾客预约、查时段 | `match`、`search` → `loadInputs` | 此刻在不在时段内 |
| 店员代约、改约（店员与顾客） | `match` → `loadInputs` | 同上 |
| 现场开单 | `matchWalkIn` → `loadInputs` | 同上 |
| 到店后加项 | `matchAddition` → `loadInputs` | 同上 |
| 到店后重排 | `matchFrozen` | 同上，拒绝时没有原因码 |
| 零售卖服务 | `StoreOrderServiceImpl` | 不看售卖时段 |

**临时停售与限量**：是另一套规则（`SaleRestrictionPort`），在零售建单时判。服务在那里只计数、不拦（该 TDD 的 AC6a）。预约这边从来没有查过它，这次改动前后都一样，见 §3。

**下架**：查项目时就回 10404，与约满本来就分得开。

## §2 设计

### 2.1 契约（只加可空字段）

| 接口 | 变化 |
|---|---|
| `POST /mp/x/beauty/availability/list` 与商家查时段 | 返回加 `reason`。查完没有可约时间、且每个试过的时间都在售卖时段外：`OUTSIDE_SALE_HOURS`。查的途中项目资料变了：`SERVICE_CHANGED`，`complete=false`。约满没有 `reason` |
| 试算（约、改约、现场开单、加项、重排） | 时间在售卖时段外：10409 `OUTSIDE_SALE_HOURS`，不再回 `GOODS_SALE_PAUSED` |
| 约、改约提交 | 项目与试算时不一样：10409 `SERVICE_CHANGED` |
| `POST /mp/x/beauty/appointment/cancel` 与商家取消 | 预约已取消、已到店等不能再取消的：10409 `APPOINTMENT_CHANGED`，原来没有原因。返回结构不变 |
| `GET /mp/x/beauty/appointment/list`、`get` | `booking` 加 `address`、`cancelUntil`、`cancelBlockedReason` |
| `GET /mp/x/beauty/appointment/list` | 参数加 `sort`，只收 `START_ASC`；不给照旧倒序 |
| `GET /mp/x/beauty/service/list`（还没发布） | `saleableNow` 换成 `windows`：售卖时段，空表是随时。「此刻能不能卖」已经不决定能不能约 |

- 判断用的时间是这次安排的**开始时间**，时区用售卖目录自己的。一次约几项的，都按到店那一刻判。时段含开始、不含结束。
- `cancelUntil`：在这之前可以自己取消。门店不让自己取消的、预约不在「已确认」状态的为空。
- `cancelBlockedReason`：与真的去取消时报的一样，先判 `SELF_CANCEL_CLOSED`，再判 `APPOINTMENT_PAID_CONTACT_STORE`。能取消、或预约不在「已确认」状态的为空。`SELF_CANCEL_CLOSED` 时看 `cancelUntil`：有值是过了时间，空是门店不让。

### 2.2 模块

| 动作 | 位置 | 说明 |
|---|---|---|
| 改 | `beauty-api` `BeautyReasons` | 两个新码；`reasonOf` 取异常里的明细码 |
| 改 | `beauty-api` 各 VO、`MyAppointmentQuery`、`ServiceSalesVO#saleableAt` | 见 2.1 |
| 改 | `beauty-core` `AppointmentMatching`、`AppointmentAvailabilityServiceImpl`、`AppointmentPreparation`、`AppointmentServiceImpl`、`AppointmentBoardReader`、`DisplayNames`、`ServiceCatalogQueryServiceImpl` | |
| 改 | `beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts`、`checkout-h5/src/beauty-reason.ts`、Pocket `BeautyReasonText.kt` 与 `beauty-reasons.txt` | 词条 |

计划：先加原因码与字段，再改判断，最后补词条与测试。独立部署时宿主与美业两边一起发。

### 2.3 标价 0 元的项目（5.56，2026-12-26）

**原来**：标价 0 元（多半是还没定价）的项目能约、能开单，到结账才发现结不了：零售没有 0 元结清的办法，单付不清，也就开不了工。

**改成**：从源头拦，10409 `SERVICE_PRICE_ZERO`。不沿用 `ZERO_AMOUNT`：那个说的是整张账单合计 0 元、请到柜台，顾客付款时才有；这个说的是项目本身，要做的是去设价格。

**判断只有一处**：`AppointmentMatching#loadInputs`，读到项目的现价时判。

| 动作 | 拦不拦 |
|---|---|
| 顾客约、店员代约、改约、现场开单、店员加项、请顾客确认加项（发起与同意都算） | 拦。逐项判，同一单里别的项目有价也不放行 |
| 顾客查新约的时段 | 拦：空表，带 `reason=SERVICE_PRICE_ZERO`，`complete=false`（与 `SERVICE_CHANGED` 同一个出口） |
| 店员查时段、改约时查时段 | 不拦。查询里分不出是不是补做或已付，试算时再拦 |
| 免费补做：排、改时间 | 不拦，本来就不收钱 |
| 已付的预约只改时间或技师（项目与数量没变） | 不拦，钱已经收过。换了项目照拦 |
| 到店后重排 | 不拦。走 `matchFrozen`，用约好时的内容 |
| 早先约好或已开单的：看、取消、到店开单、撤单、关单 | 不拦，不经过这里 |
| 有价格、用优惠或改价打到 0 元 | 不拦。判的是标价，优惠在结账时才算 |
| 随单商品 | 不拦，走商品报价，不经过这里 |

**顾客可约清单**：`GET /mp/x/beauty/service/list` 不列标价 0 元的。清单说的就是「可约」，不列比加一个「不可约」字段小，网页也不用改。单查 `service/get` 照旧查得到。

没做：0 元免收结清、零售收款的改动。

## §3 查到但没有做的

**G6 门店电话**：没有能直接对外的字段。

- 门店只有 `mch_store.contact_phone`，代码注明是「门店日常联系人」，和联系人姓名成对填写。现在只给有权限的商家看，没有任何顾客接口给过。开店时它又当「门店电话」收，里面可能是店主或员工的私人手机。
- `ship_sender_phone` 是寄件人电话，空的时候用店主登录手机，更不能给。
- 建议：给门店加一个单独的「对外电话」，由店主自己填，不从旧号码带过去。要加一列（`n_base` 的 `mch_store`），还要一个填写的地方。用户 2026-12-25 同意，已做，见 [TDD-门店对外电话](TDD-门店对外电话.md)。

**临时停售没有拦预约**：店里把一个服务设成「临时停售」，顾客和店员照样能约。这是原来就有的，不是这次造成的。建议预约也看停售，按到店时间判：停到今天 18:00 的，明天仍可约；没写到期时间的，都不能约。限量是按「今天卖几件」算的，套到以后的预约上要另外定规则，建议先不管。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `AppointmentMatchingSearchTest#saleHoursFollowTheVisitNotTheMomentOfBooking` |
| AC2 | `AppointmentMatchingSearchTest#everyWayToArrangeAVisitFollowsSaleHours`：改约、现场开单、加项、重排各验时段内与时段外；新约见 AC1 |
| AC3 | `AppointmentMatchingSearchTest#emptyAvailabilityTellsNotOfferedFromFullyBooked` |
| AC4 | `CustomerBookingIT#changedServiceIsNamedWhenBooking` |
| AC5 | `CustomerBookingIT#cancellingWhatCanNoLongerBeCancelledSaysWhy`、`#lateCancellationAndArrival` |
| AC6 | `CustomerBookingIT#listTellsWhatWasBookedAndWhatCanBeDone`、`#lateCancellationAndArrival` |
| AC7 | `CustomerBookingIT#listTellsWhatWasBookedAndWhatCanBeDone` |
| AC8 | `BeautyReasonsTest`；Pocket `BeautyReasonTextTest` |
| AC9 | `AppointmentMatchingSearchTest#zeroPricedServiceCannotBeArranged`、`CustomerBookingIT#zeroPricedServiceCannotBeBookedButOldBookingsStayUsable`、`ItemProposalIT#zeroPricedServiceIsNotAdded`、`PublicCatalogIT#zeroPricedServicesAreNotListed` |
| AC10 | `AppointmentMatchingSearchTest#zeroPriceDoesNotStopWhatIsAlreadySettled`、`RedoAppointmentIT#redoIgnoresAZeroPrice`、`CustomerBookingIT#zeroPricedServiceCannotBeBookedButOldBookingsStayUsable` |

2026-12-24 本机，一次性 MySQL，都通过：`AppointmentMatchingSearchTest` 16、`CustomerBookingIT` 10、`AppointmentBusinessIT` 24、`ReceptionBusinessIT` 22、`StoreSaleCheckoutIT` 49、`WorkOrderItemIT` 19、`WorkOrderGoodsIT` 8、`WorkOrderScopeIT` 23、`RedoAppointmentIT` 4、`PublicCatalogIT` 9、`GuestClaimReceiptIT` 8、`DayOverviewIT` 4、`BeautyReasonsTest` 5，另有传输、控制器、架构与装配的类；Pocket `BeautyReasonTextTest` 5。

**没验证的**：没有启动整个后端实际请求。没有查过线上有没有门店在用售卖时段。`checkout-h5` 本机没装依赖，词条只由 `BeautyReasonsTest` 核对。

## §6 偏差说明

- G9 原建议给取消的返回加 `failureCode`。实现时查明：占用引擎对取消只有做成或直接报错，不会回「被拒」，加了永远是空的。改成在真正拒绝的地方带原因。
- Pocket 词条在 Pocket 仓库分支 `claude/beauty-booking-reasons`，没有推送。Pocket 查时段的页面还没有用 `reason`，仍显示没有可约时间。
- `SERVICE_PRICE_ZERO` 的 Pocket 词条还没加，Pocket 目前显示通用提示。
