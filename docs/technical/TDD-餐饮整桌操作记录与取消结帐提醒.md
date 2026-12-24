# TDD · 餐饮整桌操作记录与取消结帐提醒（B4.3、B4.2）

| | |
|---|---|
| 状态 | §2 操作记录、§3 提醒都已写；取消与收款的操作人已接上零售只读接口（交接清单 X19，任务 2.9，2026-12-24） |
| 分支 | `claude/food-prepay-table-0adaf1` |
| 库表 | 不改，不新建 |

## 1. 现状核对（2026-12-23，基线 `8c0febd8f7`）

现有接口只有 `POST /biz/x/food/check/action/list`：只读 `fnb_operation_receipt` 里 `object_type=CHECK` 的行，
返回操作人编号，没有姓名。先付桌没有预点单，用不了它。

| 动作 | 记在哪 | 有操作人 | 有原因 | 现有接口返回 |
|---|---|---|---|---|
| 开台、换桌、并台、改座位、清台、作废 | `fnb_operation_receipt`（CHECK） | 有 | 有填就有 | 返回 |
| 移菜、移批次、冻结与解冻 | `fnb_operation_receipt`（CHECK） | 有 | 有 | 返回 |
| 先付桌换桌 | `fnb_table_operation` | `created_by` | 有 | 占用历史只返回 `operatorNo` |
| 购物车加菜、改菜、删菜 | `fnb_operation_receipt`（CHECK_CART） | 有（顾客自己加的是顾客号） | 没有 | 不返回 |
| 下单、加单 | `fnb_order_batch` 的 `operator_no`、`created_at`、`accepted_at` | 有 | 不需要 | 不返回 |
| 撤回下单 | `fnb_operation_receipt`（ORDER_BATCH） | 有 | 有 | 不返回 |
| 后付外带未收款交餐、作废 | `fnb_operation_receipt`（ORDER_BATCH） | 有 | 有 | 不返回 |
| 做菜、出菜、上菜、重做、报损、交接 | `fnb_kitchen_event` | `created_by` | 有填就有 | 不返回 |
| 申请、撤回、驳回、处理退菜 | `fnb_return_action` | 有 | 有 | 不返回 |
| 批准退菜 | `fnb_return_amendment` | `actor_no` | 在请求快照里 | 不返回 |
| 顾客入桌、驳回入桌 | `fnb_operation_receipt`（GUEST_SESSION） | 有 | 没有 | 不返回 |
| 发起结帐 | `fnb_settlement` 的 `created_by`、`created_at` | 有 | 不需要 | 不返回 |
| **取消结帐** | **行业库只有状态变成 CANCELLED** | **没有** | **没有** | 不返回 |
| **收款** | **行业库只有状态变成 SETTLED** | **没有** | 不需要 | 不返回 |

两处要零售配合。店员取消结帐走零售的 `/biz/store-orders/{storeOrderNo}/cancel`，收款也在零售做。
`STORE_ORDER_CANCELLED` 带原因、不带操作人；`STORE_ORDER_PAID` 带金额、渠道、时间，不带操作人。
零售的 `ord_status_log` 有事件、操作人、时间三栏，取消时写了操作人；收款时有没有写成收银员，要零售确认。

目前帐单退回开着时，`fnb_check.updated_by` 写的是**发起结帐的人**，不是取消的人，不能拿它当取消人。

各表时间口径不同，合并排序前必须先换算，否则会差出时区的小时数：

| 口径 | 行 |
|---|---|
| 本机时区 | CHECK、CHECK_CART、GUEST_SESSION、`fnb_return_action` 的「已处理」、`fnb_return_amendment`、`fnb_settlement.updated_at` |
| UTC | ORDER_BATCH、`fnb_kitchen_event`、`fnb_settlement.created_at`、归属表的 `attached_at`、`fnb_table_occupancy`、`fnb_order_batch`、`fnb_return_action` 其余动作 |

## 2. 操作记录（2026-12-23 主会话批准，已写）

### 2.1 新接口

`POST /biz/x/food/table/record/list`，权限 `ORDER_VIEW`，与现有动作日志相同。旧接口不动。

| 请求字段 | 说明 |
|---|---|
| `checkNo`、`batchNo` | 必须给且只给一个，否则 10400。先付桌、外带用 `batchNo`；给先付桌的任一批，返回同一桌客人的全部批次 |
| `includeCart` | 可空；`true` 才带购物车加改删 |
| `page`、`size` | 默认 1、20；`size` 最大 100 |

别的主体或门店的编号回 10404；挂了预点单的批次用 `batchNo` 查也回 10404，要用它的 `checkNo` 查。

| 返回字段 | 说明 |
|---|---|
| `recordNo` | 来源加原编号，去重用 |
| `action` | 动作码；不认识的码客户端显示原文，不能丢行 |
| `occurredAt` | 时刻，已统一口径 |
| `actorKind` | `STAFF`、`CUSTOMER`、`SYSTEM`；不知道是谁为空 |
| `actorNo` | 员工号；顾客只给种类，不给编号 |
| `actorName` | 员工姓名；老板没填姓名时是「店主」（跟着请求的语言）；员工查不到为空，客户端显示员工号 |
| `reason` | 原因，没填为空 |
| `items` | 涉及的菜 `[{name, quantity}]`，没有为空。一次下单、退菜、移菜可以有好几道，所以是清单 |
| `amountMinor`、`currency` | 涉及的金额，没有为空。一批被拆到两桌时，下单那行不给金额 |
| `fromCheckNo` | 移来的菜原来的预点单；本来就在这张上的为空 |
| `fromTable`、`toTable` | 桌号，并桌写成「5+6」。换桌、并桌、移菜时是前后两边；移来的菜早先的记录只有 `fromTable`，是当时那张桌 |

主要动作码：`OPEN_CHECK`、`SEATED`（先付入座）、`TRANSFER`、`COMBINE_TABLES`、`CHECK_LINE_MOVE`、`CHECK_BATCH_MOVE`、
`PLACE_ORDER`、后厨事件原码（`START`、`READY`、`SERVE` 等）、`RETURN_REQUEST`、`RETURN_APPROVE` 与其他 `RETURN_*`、
`CHECKOUT_START`、`CHECKOUT_CANCEL`、`PAID`、放台与清台（见下表）、
`CANCEL`（放台后作废帐单）、`RELEASE_UNPAID`（后付外带没收款先交餐）、`CANCEL_UNPAID`（后付外带作废）。
`CANCEL`、`RELEASE_UNPAID`、`CANCEL_UNPAID` 三行的 `amountMinor` 是当时没收的金额。
`CHECKOUT_DISCOUNT`（结帐时的人工折扣）的 `amountMinor` 是减掉的金额，`reason` 是打折原因。

**放台与清台**：放台是客人离开、占桌结束，桌子转待清；清台是店员收拾好，待清转空桌。

| 动作码 | 意思 | 谁做的 | 原因 | 来源 |
|---|---|---|---|---|
| `CLEAR` | 放台：没点菜或已全退、不欠钱，帐单随之作废。并桌只退其中几张桌也是它 | 店员 | 有 | `check/clear` 的操作日志 |
| `CHECK_SERVICE_RELEASE` | 放台：帐还没结，帐单留着，之后要么 `PAID`、要么 `CANCEL` | 店员 | 有 | `releaseService` 的操作日志 |
| `TABLE_RELEASED` | 放台：付清后，或先付桌用餐到时 | 系统 | 没有 | 没有操作日志，取占用历史的结束时间 |
| `CLEAN_TABLE` | 清台：待清转空桌。先付客人提早离开时店员直接清台，只有这一笔 | 店员 | 没有 | 操作日志（TABLE），按桌与时间对上 |

- `CLEAR` 与 `CHECK_SERVICE_RELEASE` 不会同时写：放台后服务状态不再是开着，`check/clear` 会拒绝；反过来帐单已作废，也不能再放台。
- 没结帐放台时没有记欠多少，所以那行没有金额；当时没结看动作码，最后没收多少看 `CANCEL`。
- 上一次菜后厨会记好几笔（端走、交接、整批交接完），这里只留一笔：堂食是 `SERVE`，外带、外送是 `CUSTODY_HANDOVER`。
- 付清到转待清由维护任务补做，`TABLE_RELEASED` 会比 `PAID` 晚一会儿。
- 清台按桌记，不带单号。并桌每张桌各一笔，`fromTable` 是那张桌。

**次序**：时间倒序，同一时刻按 `recordNo` 倒序，次序固定。翻页途中有新记录插到最前时，后一页可能重出看过的行，客户端按 `recordNo` 去重。

**移菜**：记录跟着菜现在所在的桌。移动记录写操作日志时改用归属表同一个操作号，才看得出移到哪张单；
改之前移的菜，移动那行没有原因与原桌，下单、出品照样跟得到。

**取消与付清的时间**用零售记的。零售查不到时才用行业库的：取消用结帐单的更新时间，补做收尾会再改一次，只是大约；
付清用预点单关闭、批次受理或外带收清的时间，都没有时才用结帐单更新时间。

服务端按上表逐张读，换算时间后合并分页。一桌的记录量小，在内存里合并。只读，不加表。
员工姓名在 Web 层用 `FoodStaffNames` 查，餐饮独立部署时也一样。

### 2.2 补写缺的记录

行业库这边不加表、不补写：发起结帐从结帐单读得到。取消与收款的人在零售，请零售加一个只读接口：

> 按 `entityNo`、`storeNo` 与一批门店订单号，返回每张单的付清、取消记录：事件、操作人种类与编号、时间、原因、收款方式与金额。
> 数据取自 `ord_status_log` 与收款记录，不改交易库结构。

零售已写成 [`IndustryStoreOrderPort#closings`](零售-门店订单收款与取消记录只读接口.md)，餐饮已接上（`TableRecords#closings`），一次查询只问一次：

| 行 | 门店订单号从哪来 | 人、时间、原因 |
|---|---|---|
| `CHECKOUT_CANCEL`、后付的 `PAID` | 结帐单的 `core_cashier_ref` | 零售的 |
| 先付单的 `PAID` | 批次绑定的 `store_order_no` | 零售的 |
| `CANCEL_PLACEMENT`（先付单没付就撤掉，原来没有这一行） | 同上 | 零售的；零售查不到就不出这一行 |

- 分几笔收、由几位店员收的，`PAID` 只写收最后一笔的人；每一笔谁收的看订单详情。
- 顾客自己付、系统到时关单的只有 `actorKind`。原因只在店员操作时给：系统和顾客取消时零售写的是代码。
- 零售查不到这张单、版本旧或一时连不上：行照出，人留空，不拿发起结帐的人顶替。

## 3. 取消结帐的提醒（已写）

原来的情况：取消后会发「结帐变了」与「预点单变了」，各台手持机收到 `FOOD_TABLE` 刷新，但没有文字或语音。

现在：一桌的结帐取消后，没设过规则的门店默认播「5 桌结帐已取消，帐单重新打开」，繁体市场用繁体。

- 走现有的门店通知（`fnb_notice_delivery` 加 `FOOD_NOTICE`），事件 `DINING_SETTLEMENT_CHANGED`、动作 `CANCELLED`。
- 门店设过这条规则的照门店的；设过又停用的不播。
- 先付与外带的结帐单没有帐单可重新打开，默认不播。

**限制**：服务员通知由先来领的一台播，不是每台都播。要每位店员都看到，由 Pocket 做：
收到 `FOOD_TABLE` 刷新后，发现这桌从 `SETTLING` 变回 `OPEN`，就在桌台上提示「结帐已取消，帐单重新打开」。
后端不用改，每台连着的手持机都会收到这个刷新。

## 4. 验证

操作记录：

- `TableRecordsTest`（H2，固定台北时区）：每种来源至少一条并逐条核对时刻；移菜两次后跟到第三桌；整批移、并桌的前后桌；
  同一时刻翻页不重不漏；二选一与主体、门店隔离；先付换桌；后付外带；放台与清台分开、不混进下一桌。
- `TableConfigurationApiTest`、`InternalTableConfigurationApiTest`：权限、参数上限、姓名、独立部署的内部接口。
- 真 MySQL 单库整链：`FoodPostpayFlowNativeIT` 拆桌、没结帐放台后作废各一条，`FoodPostpayCompletionNativeIT` 付清后系统放台一条，
  `FoodPrepayTableTransferNativeIT` 换桌后两张桌各清台一条。
- 真 MySQL 单库整链 `FoodMenuPricePostpayNativeIT#aWaitersCheckoutIsHandedToTheCashierAndTheRecordRunsFromOpenToPaid`：
  服务员发起结帐、自己取消被拒（`70006`），收银员取消后桌台回到用餐中，加菜再结；开台、两次下单、两次发起、取消、收款都有记录，
  发起结帐的人有姓名。
  取消、收款写的是收银员与他填的原因，不是发起结帐的服务员。
- 收款与取消的人：`TableRecordsTest#whoCollectedAndWhoCancelledComeFromRetail`、`#prepaidOrdersSayWhoCollectedOrWithdrewThem`；
  独立部署的转发 `CoreIndustryStoreOrderPortImplTest#closingsAreAskedOfTheCore`；
  整链 `FoodPrepayFlowNativeIT#staffCancelsAnUnpaidPrepayOrderAndTheRetailOrderCloses`（下单与撤单是两个人）。
- 没验：餐饮独立部署整链、Pocket 页面。

提醒：

`FoodNoticeServiceTest`：取消只播一次、重投不多播；开始收款、付清、没有帐单的结帐单不播。
真机播报没有验。
