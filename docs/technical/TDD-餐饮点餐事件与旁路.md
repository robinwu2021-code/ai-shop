# TDD-餐饮点餐事件与旁路（M10）

状态：草稿（P1 已实现，未提交；P2–P4 未开工）
关联需求：[餐饮点餐-开发方案](design/餐饮点餐-开发方案.md) §M10；[开发任务与接口清单](design/餐饮点餐-开发任务与接口清单.md) §1、§2.10–2.12、任务 01、03、09、13
上游 TDD：[TDD-餐饮点餐主链-迁行业库与状态加补偿](TDD-餐饮点餐主链-迁行业库与状态加补偿.md)（主链 M0–M8）
创建：2026-12-21 · 最后更新：2026-12-21

档位：1（新事件类型、新端点、行业库新表两张、打印中心加一个场景）。

M10 是旁路，**不改主链**：主链模块在已有的事务里多发几种事件，打印、同步推送、通知三个模块各是一个新消费者。
主链丢一个旁路事件，最多是少打一张单、屏晚刷新一下、少播一句话，主链本身不受影响。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 开发方案 §1.3 列的节点都有事件：预点单冻结、解冻、挪批次、挪行、改人数；退菜申请、撤回、通过、驳回；发起结帐、取消、付清 | P1：`CheckChanged`、`DiningOrderChanged` 补动作；新事件 `DINING_SETTLEMENT_CHANGED` |
| AC2 | 顾客入桌、离桌、改购物车时，同桌其他人与 POS 能感知 | P1：新事件 `FOOD_SESSION_CHANGED`、`FOOD_CART_CHANGED` |
| AC3 | 批次受理后自动出厨打单（第一批）或加菜单（之后的批次） | P2：消费者 `food-print-v1` → 打印中心场景 `KITCHEN` / `KITCHEN_ADD` |
| AC4 | 退菜通过出退菜单；催菜出催菜单；发起结帐出预结单；付清出结帐单；换台、并桌出换台单 | P2：同上，场景 `KITCHEN_VOID`、`URGE`、`PRE_BILL`、`CHECKOUT`，新场景 `TABLE_TRANSFER` |
| AC5 | 员工可手动打预结单、重打 | P2：`POST /biz/x/food/check/print` |
| AC6 | 同桌顾客、POS 在几秒内看到桌上的变化；信号丢了 30 秒内自己拉到 | P3：消费者 `food-table-sync-v1`、两条推送连接、桌面视图 |
| AC7 | 门店能设定哪些事件播报、播给谁、用什么文案 | P4：`fnb_notice_rule`，规则读写端点 |
| AC8 | 设备领取待播通知、播完确认；同一事件同一目标不重复播；过期不播 | P4：`fnb_notice_delivery`，领取、确认端点 |

**孤立项**
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。
- 本文**不做**：顾客请求结帐、呼叫服务员（`FOOD_SERVICE_CALL`，属任务 12，要等 M8+、09）；先付的 `DINING_ORDER_PLACED`（属 M11）；
  赠菜（E-4 待定）；顾客催菜（M7 的剩余项）。这些事件的发布方做出来时再补。

## §1 现状与影响面

### 事件：现在发了什么（12-21 核对）

| 事件 | 现在发的动作 | 发布方 |
|---|---|---|
| `FOOD_CHECK_CHANGED` | `OPEN_CHECK`、`OPEN_RESERVED_CHECK`、`SHARE_TABLE`、`SAVE_SEATS`、`CLEAR`、`TRANSFER`、`COMBINE_TABLES`；付清关单 `CLOSE` | `CheckServiceImpl` 的 `changed(...)`；`DiningPostpayCheckout` |
| `DINING_ORDER_CHANGED` | `RETURN_REQUEST`、`RETURN_CANCEL` | 只有 `BusinessReturnServiceImpl`；审批、顾客退菜、厨房退菜都**没发** |
| `DINING_ORDER_ACCEPTED`、`DINING_SERVICE_EVENT`、`DINING_CUSTODY_HANDOVER` | 已有 | 下单、出品 |
| 结帐、入桌、购物车 | **没有事件类型** | — |

- 底座：`OutboxPublisher.publish(事件, PublishOptions(streamKey, schemaVersion))`，加入调用方的事务（必达）。
  路由在 `FoodOutboxRouting.DELIVERY_TARGETS`（事件类型 → 消费者），`FoodServerOutboxConfiguration` 注册。
- 平台有「提交后直接投递、不落发件箱」的路子（`AfterCommitNotifications`），但只给 `afterCommitOnly()` 的订阅者用，餐饮没用过。
- 广播：`MessageBroker` 的 `BrokerSubscription.broadcast(...)`，每个实例一份，不持久、不重投。餐饮已有一处在用：
  `BrokerFoodDeviceRefresh`（订阅名 `food-device-refresh`）；没有 MQ 时退回进程内的 `InProcessFoodDeviceRefresh`（只单实例）。
- 现有消费者对**不认识的动作**都不报错：厨显（`DiningKdsEventConsumer`）原样透传只发刷新信号；
  会话撤销（`CheckClosedSessionConsumer`）只看 `after.status`；渠道履约只认交接动作，其余直接确认。
  所以给已有事件类型加动作是安全的（**E-3 的结论：加动作，不另起类型**）。

### 打印

- 打印中心在本仓库 `backend/print/*`。场景定义在 `print-core/src/main/resources/print/print-scene-catalog.json`，
  `KITCHEN`、`KITCHEN_ADD`、`KITCHEN_VOID`、`URGE`、`PRE_BILL`、`CHECKOUT` 都有，**没有换台单**。
- 提交入口 `PrintFacade`：`submit(PrintIntent, PrintActor)`、`submitBySource(SubmitPrintRequestReq, PrintActor)`、`onFact(PrintFactRef)`。
  业务方接入的现成做法是实现 `PrintSourceFactsPort`（场景、按引用取快照、扫描、执行前校验），由事件 `BUSINESS_PRINT_FACT_READY` 唤醒；
  现在零售订单、退款、储值、业务单四家这样接（`shop-gateway/.../printbridge/port/*`）。
- 餐饮**一处都没接**。打印中心的表不在行业库。

### 同步推送

- 厨显已有一整套：`GET /biz/x/food/kitchen-stream`（SSE），只推 `{kind, stationNos}` 信号，屏自己拉；30 秒兜底全量刷新；
  多实例靠广播。
- 顾客 H5 没有桌面视图、没有推送：只能逐个拉 `/mp/x/food/cart/get`、`/batch/get`、`/settlements/{settlementNo}`。

### 通知

- 只有工位手动叫号：`POST /biz/x/food/stations/{stationNo}/runtime`（CALL）、`/devices/{deviceNo}/voice:claim`（30 秒租约）、
  `:acknowledge`，表 `fnb_kds_voice_command`。通知模块的领取、确认照它做。

### 顺带发现（不在本文修）

- `DiningKdsEventConsumer` 组了一个 `draft` 却没有存也没有发，只有刷新信号起作用；
- `DiningStationRuntimeChanged` 定义了没有任何地方发。
- `FoodKdsWebAutoConfiguration` 与 `FoodKdsAutoConfiguration` 各定义了一个进程内刷新器，多实例时要确认用的是广播那个。

### 会改到 / 不受影响

- 改到：`CheckServiceImpl`（冻结、解冻、挪动、改人数处补发）、四个退菜服务（补发）、`DiningPostpayCheckout` 与
  `DiningCheckoutServiceImpl`（结帐事件）、入桌与购物车服务（直发事件）、`FoodOutboxRouting`、打印中心的场景表。
- 不受影响：主链的状态、事务边界、补做作业；厨显与渠道履约（只是多收到几种动作）。

## §2 方案

### 契约变更

**事件**（事件只带编号、动作、版本，消费者要内容按编号查）

| 事件 | 动作 | 聚合 / 流键 | 走法 |
|---|---|---|---|
| `FOOD_CHECK_CHANGED`（补） | `SETTLING`（发起结帐冻结）、`REOPEN`（解冻、取消结帐）、`MOVE_BATCH`、`MOVE_LINES`、`SET_GUESTS` | `FOOD_CHECK:<checkNo>` | 必达 |
| `DINING_ORDER_CHANGED`（补） | `RETURN_APPROVED`、`RETURN_REJECTED`（驳回做出来时）、顾客申请也发 `RETURN_REQUEST`、厨房退菜发 `KITCHEN_RETURN` | `FOOD:BATCH:<batchNo>` | 必达 |
| `DINING_SETTLEMENT_CHANGED`（新） | `STARTED`、`CANCELLED`、`SETTLED`；带 `settlementNo`、`checkNo`、`storeOrderNo`（结帐单没有版本栏位，不带版本） | `FOOD_CHECK:<checkNo>` | 必达 |
| `FOOD_SESSION_CHANGED`（新） | `JOINED`、`LEFT`、`REVOKED`；带 `sessionNo`、`checkNo`、`tableNo` | `FOOD_CHECK:<checkNo>`（没有预点单时按桌号） | 见 D-2 |
| `FOOD_CART_CHANGED`（新） | `LINE_ADDED`、`LINE_CHANGED`、`LINE_REMOVED`、`CLEARED`；带 `cartNo`、`version` | `FOOD_CART:<cartNo>` | 见 D-2 |

**端点**（按餐饮约定：POST、固定路径、编号放 body；推送连接是 SSE，只能 GET，编号从会话头或登录上下文取，路径里也不放编号）

| 端点 | 说明 | 任务 |
|---|---|---|
| `POST /biz/x/food/check/print` | body：`checkNo`、`scene`（`PRE_BILL`/`CHECKOUT`/…）、`reprint`。手动打、重打 | 03 |
| `GET /mp/x/food/table/stream` | 顾客推送连接，会话取自 `X-Food-Session` | 09 |
| `POST /mp/x/food/table/view` | 桌面视图：同桌的人、购物车（一人一码只看自己的）、已下的菜与进度、结帐状态 | 09 |
| `GET /biz/x/food/check/stream` | POS 推送连接：本店所有桌的变化，门店取自登录上下文 | 09 |
| `POST /biz/x/food/notice-rule/get`、`/notice-rule/save` | 门店通知规则 | 13 |
| `POST /biz/x/food/notice/claim`、`/notice/acknowledge` | body：`deviceNo`（领取）；`deliveryNo`、`leaseToken`、结果（确认） | 13 |

清单原稿里的 `/checks/{checkNo}:print`、`/mp/sessions/{sessionNo}/stream`、`/stores/{storeNo}/notice-rules`、
`/devices/{deviceNo}/notices:claim` 按上面改成固定路径；《开发任务与接口清单》§2.10–2.12 随实现一并改。

**库表**（行业库；迁移号实现时取行业库迁移链的下一号，不进餐饮私有 Flyway 链）

- `fnb_notice_rule`：`entity_no`、`store_no`、`event_type`、`action`、`target_kind`（`CASHIER`/`WAITER`/`STATION`/`CUSTOMER`）、
  `target_ref`、`template`、`voice`（是否语音）、`enabled`、`version`；唯一键（门店, 事件, 动作, 目标）。
- `fnb_notice_delivery`：`delivery_no`、`entity_no`、`store_no`、`source_event_no`、`target_kind`、`target_ref`、`text`、`voice`、
  `status`（`PENDING`/`CLAIMED`/`DONE`/`EXPIRED`）、`lease_token`、`lease_until`、`expires_at`；
  唯一键（`source_event_no`, `target_kind`, `target_ref`）——重复投递不会播两遍。

**打印中心**：`print-scene-catalog.json` 加场景 `TABLE_TRANSFER`（换台单）。打印中心归平台，不是餐饮；改动小，按 D-3 定由谁改。

**权限码**：手动打印用现有的打印权限；通知规则读写、设备领取各用现有的门店设置、设备权限（实现时对照 `BizPerms` 定，新增就列进本节）。
**i18n**：通知文案模板的默认值、打印场景名（`TABLE_TRANSFER`）三语。
**配置项**：无新增；多实例依赖 `shop.events.transport=rabbitmq`（E-1）。

### 分阶段

| 阶段 | 做什么 | 依赖 | 能不能现在开工 |
|---|---|---|---|
| P1 事件补齐（任务 01） | 上表五种事件的补发与新增；`FoodOutboxRouting` 登记；不加消费者时只是归档 | 无 | 能，必达的三种（预点单、改单、结帐）先做；入桌、购物车等 D-2 |
| P2 打印（任务 03） | 消费者 `food-print-v1`；餐饮实现 `PrintSourceFactsPort`（场景 + 按预点单/批次/退菜单号取快照）；手动打印端点；换台场景 | P1；D-3 | P1 之后 |
| P3 同步推送（任务 09） | 消费者 `food-table-sync-v1`：事件 → 受影响的桌 → 广播桌面刷新信号；两条 SSE 连接照厨显的 `FoodKdsStreamTransportImpl` 做；桌面视图端点 | P1；E-1（多实例） | 单实例能先做；上线多人扫码前环境必须切 MQ |
| P4 通知（任务 13） | 两张表、规则读写、消费者 `food-notice-v1` 生成待播、领取与确认照工位叫号做 | P1 | P1 之后 |

### 模块设计

| 动作 | 路径（`food-core` 除特别注明） | 说明 |
|---|---|---|
| 修改 | `service/impl/CheckServiceImpl` | 冻结、解冻、挪批次、挪行、改人数处调现有 `changed(...)` |
| 修改 | `service/impl/BusinessReturnApprovalServiceImpl`、`DiningReturnServiceImpl`、`KitchenReturnServiceImpl` | 补发 `DiningOrderChanged`；发布逻辑从 `BusinessReturnServiceImpl` 提成 `service/support` 里的一个小类共用 |
| 新增 | `food-api/.../spi/DiningSettlementChanged`、`FoodSessionChanged`、`FoodCartChanged` | 事件记录 |
| 修改 | `DiningPostpayCheckout`、`DiningCheckoutServiceImpl` | 发起、取消、付清发 `DiningSettlementChanged` |
| 修改 | `food-api/.../FoodOutboxRouting` | 登记新事件与新消费者 |
| 新增 | `food-web/.../event/FoodPrintConsumer`、`food-core/.../port/FoodPrintSourceFactsPort` | P2 |
| 新增 | `food-web/.../event/FoodTableSyncConsumer`、`food-web/.../api/stream/FoodTableStreamTransport`、`MpTableViewController`、`BizCheckStreamController` | P3 |
| 新增 | `entity/FnbNoticeRule`、`FnbNoticeDelivery`、`service/impl/FoodNoticeServiceImpl`、`food-web/.../event/FoodNoticeConsumer`、两个控制器 | P4 |
| 修改 | `backend/print/print-core/.../print-scene-catalog.json` | 加 `TABLE_TRANSFER`（D-3） |

## 待定（要用户定）

| 编号 | 问题 | 建议 |
|---|---|---|
| E-1 | 各环境什么时候切到 MQ | 多人扫码上线前切；P3 代码不等它 |
| D-2（原 E-2） | 入桌、购物车事件走「直发」还是也走发件箱 | **先全走发件箱（必达）**：餐饮没用过直发，平台的直发路子只给特定订阅者；发件箱多写一行，换来不用另接一套。量大了再改直发 |
| D-3 | 打印中心加换台场景由谁改；餐饮按 `PrintSourceFactsPort` 接（和零售四家同一种做法） | 场景这一行本会话顺手加，打印中心的会话审一下；接法照零售 |
| E-4 | 赠菜要不要做、要不要审批 | 不在本文 |

## P1 实现记录（12-21，D-2、D-3 按建议定）

做法：

- **新事件三种**（`food-api/.../food/spi`）：`DiningSettlementChanged`、`FoodSessionChanged`、`FoodCartChanged`。
  还没有消费者，登记在 `FoodOutboxRouting.ARCHIVE_ONLY`：发布器看到只归档又没有投递目标就直接返回，不写发件箱、
  也不要求主库事务。P2–P4 的消费者做出来时从这里移到 `DELIVERY_TARGETS`。
- **预点单变了**：`CheckSettlementState` 装上发布器后，转结帐中（`SETTLING`）、退回开着（`REOPEN`，含取消结帐与超时解冻）
  在自己的事务里改状态并发事件；它的 `publish(...)` 也给付清关单（`CLOSE`，原来写在结帐里的那段改调它）和协作服务用。
  协作服务（`CheckCollaborationServiceImpl`）挪批次（`MOVE_BATCH`，两张预点单各一条）、挪行（`MOVE_LINES`，两张各一条）、
  冻结（`FREEZE`）、解冻（`UNFREEZE`）在原来的事务里发。`after.status` 都是开着或结帐中，入桌一侧不会因此撤会话。
- **批次变了**：发布逻辑提成 `OrderChangeEvents`；审批通过（`RETURN_APPROVED`，没有零售订单的直接核准、零售确认了的两条路都发；
  零售结果未知时不发）、顾客申请退菜（`RETURN_REQUEST`）补发。
- **结帐变了**：后付结帐建好门店订单开始收款（`STARTED`）、门店订单取消（`CANCELLED`）、付清（`SETTLED`），在写结帐单的同一个事务里。
- **入桌变了**：扫码入桌、店员确认入桌、顾客开台挂上会话（`JOINED`），离桌（`LEFT`），关单或清台撤会话（`REVOKED`，撤到了才发，
  不带会话号）。顾客开台挂会话原来不在事务里，为了和事件同提交包了一个。
- **购物车变了**：改行 `LINE_CHANGED`、删行 `LINE_REMOVED`、关车 `CLEARED`，带改完的版本；在写操作记录的同一个事务里，回放不再发。

与 §2 的偏差：

| 项 | 原设计 | 实际 | 原因 |
|---|---|---|---|
| 改人数 `SET_GUESTS` | 补发 | 没加 | 改人数走「改座位」，已经发 `SAVE_SEATS` |
| 购物车 `LINE_ADDED` | 与改行分开 | 都是 `LINE_CHANGED` | 购物车只有「替换一行」一个写法，分不出加与改；同步推送只要知道变了 |
| 厨房退菜 `KITCHEN_RETURN` | 补发 | 没加 | 厨房处理的是已有退菜单，作废任务时出品本来就发 `DINING_SERVICE_EVENT` |
| 冻结、解冻 | 指结帐中 | 结帐中、退回开着之外，协作的「冻结帐单」也发 `FREEZE`、`UNFREEZE` | 那也是预点单不能改的一种状态，屏要知道 |
| 先付结帐（`DiningCheckoutServiceImpl`）的结帐事件 | 一起发 | 没加 | 先付属 M11 |
| 桌码轮换、作废时撤会话 | — | 没发 | 那是员工换码，桌上本来就没人用旧码；要的话 P3 再加 |

## §5 对账三 · 实现 → 需求

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `DiningPostpayCheckoutTest#paidStoreOrderSettlesAndClosesCheck`（转结帐中 → 开始收款 → 付清 → 关单，按顺序各一条）、`#checkoutRightAfterCancelOpensANewOne`（取消 → 退回开着 → 再结）；`BusinessReturnServiceTest#returnInvalidatesCurrentOwnerSharesBeforeLaterFreeze`（员工申请） | ✅ 12、17 条全过 |
| AC2 | `CartServiceTest#createsOneSharedCartAndKeepsSameSkuDifferentSourceLines`（两次改行两条、回放不发）；`DiningSessionTest#checkThatLeftTheTableLosesOnlyItsOwnSessionsAndRepeatIsHarmless`（两人入桌、撤会话一条、重投不发） | ✅ 19、17 条全过 |

P1 没有单独测试的：审批通过、顾客申请退菜、协作的挪动与冻结（现有测试照跑通过，事件没断言）。
`FoodServerProducerOutboxTest` 把只归档的数量从 6 改成 9。整套餐饮测试：接口 264、渠道 42、api 51 全过；核心 852 只有原来的 2 个失败；
服务端只有原来的 9 失败 + 2 错误。
| AC3–AC5 | `FoodPrintConsumerTest`（受理第一批 → `KITCHEN`、之后 → `KITCHEN_ADD`；退菜通过、结帐、换台；同一事件只提交一次）；手动打印端点测试 | |
| AC6 | `FoodTableSyncConsumerTest`（事件 → 正确的桌收到信号）；桌面视图一人一码过滤 | |
| AC7–AC8 | `FoodNoticeServiceTest`（规则命中生成待播；同一事件同一目标只一条；领取租约、确认、过期） | |

## §6 对账二 · 设计 → 实现（实现后填）

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-21 | 草稿 |
| 2026-12-21 | D-2（全走发件箱）、D-3（换台场景本会话加、接法照零售）按建议定；P1 已实现，未提交 |
