# TDD-餐饮点餐事件与旁路（M10）

状态：草稿（P1、P2a、P3、P4、P2b 打印中心侧已提交；P2b·K2 餐饮独立部署打印、P2b 餐饮侧退菜单催菜单换台单已实现，未提交）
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
| AC4 | 退菜通过出退菜单；催菜出催菜单；发起结帐出预结单；付清出结帐单；换台出换台单（并桌不出，见 P2b 出入 2） | P2：同上，场景 `KITCHEN_VOID`、`URGE`、`PRE_BILL`、`CHECKOUT`，新场景 `TABLE_TRANSFER` |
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

### 顺带发现（不在 M10 主线修，12-21 在独立工作树处理完）

- ~~`DiningKdsEventConsumer` 组了一个 `draft` 却没有存也没有发，只有刷新信号起作用~~ → **删**。
  本意是给事件打印定格单据，但厨显事件表已退役，打印改由 P2 的 `food-print-v1` 经 `PrintSourceFactsPort` 出，
  草稿与组装它的 body 再无去处。消费者只读事件里的门店与工位、照旧核对信封聚合；
  `FoodKdsContracts.EventDraft` 也再无引用，一并删掉。测试补了接单、改单、账单三种「全店厨显刷新」的分支。
- ~~`DiningStationRuntimeChanged` 定义了没有任何地方发~~ → **删**。工位开停与语音指令按
  TDD-Outbox收缩与直接调用 E2 已改为工位服务直接发刷新信号，路由里刻意没有这一类（`FoodServerProducerOutboxTest`
  断言 `DELIVERY_TARGETS` 不含它），补发到发件箱反而倒退。消费者测试改用事件类型字面量继续验证「旧记录拒收」。
- ~~两个配置各定义一个进程内刷新器~~ → **合成一处**。`FoodKdsAutoConfiguration` 只在有 `MessageBroker`
  时建广播刷新器（`@ConditionalOnBean`；中间件配置随主程序扫描注册，早于自动配置）；本进程刷新器只在
  `FoodKdsWebAutoConfiguration` 定义一次。工位服务改为可选注入：嵌入部署无中间件时拿到 web 侧那一个，
  独立餐饮进程（不连屏）沿用服务自带的兜底。多实例且配了中间件时用的必定是广播那个。
  新增 `FoodDeviceRefreshWiringTest` 三条（有中间件 → 广播且注入工位服务；无中间件 → 核心不建；有接请求侧的 → 注入它）。
- 生成类文档（方法清单、DTO 字段字典等）里仍有这两个类型的条目：重跑生成器差异过大（既有漂移），本次不顺带刷新。
- 验证：餐饮整套（food-core / food-web / food-server，`-Dtest='ai.neargo.shop.food.**'`）与基线一致——
  food-core 862 条仅原有 2 个 `FoodSchemaValidatorTest` 失败；food-web 全过；food-server 70 条仍是原有 9F+2E
  （部署契约、打包 IT、`DiningPostpayCheckout` 架构规则，均与本次无关）。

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

## P2 打印：接入核对与细化方案（12-21，用户定先做 P2a）

### 打印中心怎么接（核对结果）

- 来源方实现一个 `PrintSourceFactsPort`（`print-api`，放在 `..port..` 包）：`sourceTypes()`、`scenes()`、`resolveReference`、
  `snapshot`（返回冻结的单据 JSON 与哈希）、`scan`（对帐补漏）、`executionGuard`（出纸前再问一次能不能打）。
  打印中心按 `sourceTypes()` 收集所有实现，同一类型两家会启动失败。
- 来源方把单据**冻结成事实**存在自己的表里（发票就是这样，不用交易库的 `biz_print_fact`），同一事务发
  `BUSINESS_PRINT_FACT_READY`；打印中心的消费者 `print-fact-ready` 收到后调 `onFact`。同一事实重投不会出两张。
- 门店设定（打不打、哪些触发、打到哪台）由打印中心自己判断，来源方不查。按工位分单靠单据里的 `fields.stationNo` 走路由。
- 员工手动打、重打打印中心已有端点：`POST /biz/print/requests`（`biz:print:submit`）、`/biz/print/reprints`（`biz:print:reprint`），
  只能打**已冻结的事实**。
- 场景表里餐饮的六个场景都在，来源类型与必填栏位已定：

| 场景 | 来源类型 | 触发 | 一张单是什么 |
|---|---|---|---|
| `KITCHEN` | `KITCHEN_RELEASE` | `KITCHEN_RELEASED` | 本桌第一批 × 一个工位 |
| `KITCHEN_ADD` | `KITCHEN_ADDITION` | `KITCHEN_ADDITION_RELEASED` | 之后的批次 × 一个工位 |
| `KITCHEN_VOID` | `KITCHEN_VOID` | `KITCHEN_VOID_CONFIRMED` | 退菜通过 × 一个工位 |
| `URGE` | `KITCHEN_URGE` | `KITCHEN_URGED` | 催菜 × 一个工位 |
| `PRE_BILL` | `FOOD_BILL` | `MANUAL_PRE_BILL` | 一桌当前应收（员工按了才打） |
| `CHECKOUT` | `FOOD_SETTLEMENT` | `FOOD_SETTLEMENT_CONFIRMED` | 一张已付清的结帐单 |

### 三个卡点

| # | 卡点 | 影响 |
|---|---|---|
| K1 | 打印中心自动出单时不给「原单状态」，编译器对 `KITCHEN_VOID`、`URGE` 一律报 `print.originalTicketEvidenceRequired` | 退菜单、催菜单自动打不出来，要改打印中心（`DefaultPrintFacade.generate` 与编译器），属打印中心的模块 |
| K2 | 打印中心没有远程入口，`snapshot` 在 shop-app 里调；餐饮独立部署时 shop-app 只有 `food-web` | 独立部署要多一条内部接口（food-server 提供、food-web 的远程适配器调），照报表事实那套做 |
| K3 | 换台单没有场景，要在打印中心加场景、模板、示例 | 属打印中心的模块 |

### 建议的做法

- **表**：行业库新表 `fnb_print_fact`：`print_fact_no`、`entity_no`、`store_no`、`source_type`、`source_no`（批次号、结帐单号、预点单号）、
  `station_no`、`scene`、`trigger_type`、`biz_revision`、`snapshot`（JSON）、`snapshot_hash`、`occurred_at`；
  唯一键（`source_type`, `source_no`, `station_no`, `biz_revision`）。
- **谁写事实**：消费者 `food-print-v1` 收 `DINING_ORDER_ACCEPTED`（按工位拆成厨打单或加菜单）与 `DINING_SETTLEMENT_CHANGED:SETTLED`（结帐单），
  在一个事务里写事实、发 `BUSINESS_PRINT_FACT_READY`。预结单由手动端点 `POST /biz/x/food/check/print` 现场冻结后同样发。
- **分两步**：
  - **P2a（不动别的模块）**：`KITCHEN`、`KITCHEN_ADD`、`CHECKOUT`、`PRE_BILL`，嵌入部署。
  - **P2b（要打印中心配合）**：K1 退菜单、催菜单；K3 换台单；K2 独立部署的远程入口。
- **权限码**：手动预结单用现有 `biz:print:submit`，不新增。

## P2a 实现记录（12-21）

做法（只读出品、点单、结帐的表，只写新表 `fnb_print_fact`）：

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | 行业库表 `fnb_print_fact`（测试建表 `db/n_industry/V2` 第七节、设计稿 `06-n_industry.sql` 末尾、部署脚本 `deploy/ume/food-print-fact/`） | 冻结的打印文档按文本存（JSON 列会重排键，摘要就对不上）；唯一键（主体、来源类型、来源单号、工位、版本）兜住重复冻结 |
| 新增 | `entity/FnbPrintFact`、`FoodMappers.PrintFactMapper`（行业句柄）、`FoodIndustryTables` 登记 | |
| 新增 | `service/impl/FoodPrintServiceImpl`（实现 `food-api` 新接口 `FoodPrintService`） | `kitchen`：受理的一批按工位各冻结一张，这桌第一批（按受理时间）是 `KITCHEN`，之后是 `KITCHEN_ADD`（`originalReleaseNo` 记第一批的出品单号）；`checkout`：付清的后付结帐单冻结 `CHECKOUT`，付款一条（门店订单号、「门店订单」、应收）；`preBill`：这桌正在收款的结帐单冻结 `PRE_BILL` |
| 新增 | `port/FoodPrintSourceFactsPortImpl` | 照发票：只读冻结的文档；`scan` 按创建时间加单据号水位；守卫一律「历史单据照出」 |
| 新增 | `service/support/FoodPrintConsumer`（`food-print-v1`） | 收 `DINING_ORDER_ACCEPTED`、`DINING_SETTLEMENT_CHANGED:SETTLED`；出品单还没建好抛可重试 |
| 新增 | `config/FoodPrintAutoConfiguration` | 只在嵌入部署且 `shop.print.enabled=true` 时装配 |
| 新增 | `food-web/.../BizCheckPrintController`（`FoodWebAutoConfiguration` 里登记）：`POST /biz/x/food/check/print`（`biz:print:submit`），请求体 `{checkNo}` | 回 `PrintFactVO`；没有实现（打印中心没开、独立部署）时回「打印不可用」 |
| 修改 | `food-core/pom.xml` 加 `print-api` | 只依赖打印中心的契约包，不碰 `ai.neargo.shop.printing..` |

文档：`scene`、`payloadSchemaVersion`、`store{name,timezone}`、`source{type,no,factNo,revision,occurredAt}`、`fields`，
整单类另有 `currency`、`lines`（`lineAmount`）、结帐单有 `payments`；按键排序再算 SHA-256。门店名取门店卡片，时区取门店策略（没有或非法用 UTC），
桌号取这桌在坐的桌（并台用 `+` 连），没有桌写用餐方式；菜名取商品目录，取不到写商品号。出品单的 `fields` 多带 `stationNo`、`fulfillment` 给打印中心的路由用。

与方案的出入：

| 项 | 方案 | 实际 | 原因 |
|---|---|---|---|
| 写事实与发就绪事件 | 一个事务 | 行业事务存事实，之后另开主库事务发事件 | 事实在行业库、发件箱在主库，一个事务只写一个模块（一个库）；发丢了打印中心的对账扫描照样找得到 |
| 路由登记 | `DINING_SETTLEMENT_CHANGED` 从只归档移到 `DELIVERY_TARGETS`，`food-print-v1` 加进受理事件、`BUSINESS_PRINT_FACT_READY` 加 `print-fact-ready` | `FoodOutboxRouting` 不动 | 嵌入部署按已注册的消费者自动路由，只归档名单只在没有消费者时才跳过；独立部署没有 `food-print-v1`，登记进去事件会积成「无消费者」 |
| 预结单 | 冻结后同样发就绪事件 | 只冻结、回单据号，不发 | 场景目录里 `PRE_BILL` 不自动出纸（`autoTrigger=false`、`CURRENT_VERSION`）：前端拿单据号调 `POST /biz/print/requests`（场景 `PRE_BILL`、来源 `FOOD_BILL`、`factNo`）出纸 |
| 预结单的时机 | 发起结帐时 | 要先有正在收款的结帐单，否则冲突 | 方案定的：应收与明细取结帐时冻结的门店订单行；结帐前要打的「暂结单」另议 |
| 定时出品 | 一并出单 | 没到点（无出品单或出品单为 SCHEDULED）不打 | 到点由 `food-scheduled-dispatch` 建好任务后直接登记（丙7，12-26 补；原来没人再触发，永远不出票）。同一批同一工位只有一份，登记失败下一轮重来。票上时刻记下厨那一刻：记受理时刻的话，中间改过打印设定就不会自动出纸。跑这个任务的进程也要开 `shop.print.enabled` |
| 启动校验 | — | 校验器不查 `fnb_print_fact` | 嵌入部署不开打印中心时这张表用不上；缺表只会让打印消费者重试、预结单报错，不挡启动 |
| 接口清单 | 更新 `API清单` | 没改 | 那一目录有别的会话未提交的改动，没有可单独跑的生成器；留给提交时一并补 |

**部署前提**：.61 的 `n_industry` 先执行 `deploy/ume/food-print-fact/01-create.sql`，再部署含本改动的包。

没有测到的：真打印中心收到就绪事件后的出纸、路由按 `stationNo` 分机（打印中心的事，配好路由才看得到）；
`MySQL` 上的建表脚本（只在 H2 上按清洗后的脚本建表跑过）；独立部署（不装配）。

整套餐饮测试：api 51、渠道 42、接口 265 全过（多 1 条预结单端点）；核心 858（多 6 条）只有原来 `FoodSchemaValidatorTest` 的 2 个失败；
服务端只有原来的 9 失败 + 2 错误（`FoodDeploymentContractTest` 7、`FoodMigrationPackagingIT` 3、`FoodArchitectureTest` 1，后者指的是 `DiningPostpayCheckout` 的命名）。

## P2b 打印中心侧（12-21，用户确认「全部照建议」）

打印中心归平台，另开会话改；餐饮侧（退菜、催菜、换台的事实与独立部署）由餐饮会话接。

### 实现记录（K1、K3）

| 动作 | 路径（`backend/print/print-core` 除特别注明） | 说明 |
|---|---|---|
| 新增 | `printing/center/service/OriginalTicketStateResolver` | K1：场景必填字段里有 `system.originalTicketState`（`KITCHEN_VOID`、`URGE`）才查；按快照 `fields.originalTicketNo` 找同门店 `biz_no` 等于它、场景 `KITCHEN`/`KITCHEN_ADD` 的请求，取同一打印机上最新的任务（按 id，含补打），没有取任一打印机上最新的；状态取任务的投递阶段，版本取任务版本，观测时间取当下。找不到（没开自动、被跳过、还没生成、快照没填）**不拦**，记 `UNKNOWN`、`jobNo` 为空 |
| 修改 | `service/impl/DefaultPrintFacade` | 生成每张任务时按目标打印机调上面的类，填 `originalTicketState`、`originalTicketNo`（原任务号）；`UNKNOWN` 时加「原票结果待核实」警示（与示例单的做法一致） |
| 修改 | `resources/print/print-scene-catalog.json`、`print-template-definitions.json`、`print-scene-examples.json` | K3：场景 `TABLE_TRANSFER`，模板 `STANDARD_58/80`，示例一份 |
| 修改 | `b-app/src/i18n/locale/{zh-CN,en,ar}.ts` 的 `scene` | 换台单 / Table transfer slip / قسيمة نقل الطاولة |
| 修改 | `docs/technical/design/打印中心-场景与小票模板设计.md` | 场景表加一行；原票号约定改成下面的写法 |

`TABLE_TRANSFER`：

| 项 | 值 |
|---|---|
| 来源类型 / 触发 | `FOOD_TABLE_TRANSFER` / `FOOD_TABLE_TRANSFERRED`（自动出单，`EXISTING_FACT_ONLY`） |
| 一张单 | 一次换台 × 一个工位，只列这个工位还没出完的菜；没有剩菜的工位不出单 |
| 必填 | `fields.transferNo`、`fields.fromTableLabel`、`fields.toTableLabel`、`fields.stationName`、`lines`（KITCHEN 行，1–500） |
| 其他 | 执行单据、非关键单；`fields.stationNo` 照出品单带上，给路由分机 |

**与原设计的出入**：《打印中心-场景与小票模板设计》原写「`fields.originalTicketNo` 必须与原任务号一致」。来源方拿不到打印中心的任务号，
改成来源方填**原出品单的打印事实号**，任务号由打印中心查出后放在 `system.originalTicketState.jobNo` 与 `system.originalTicketNo`。

**餐饮侧要配合的约定**：

- 退菜单（`KITCHEN_VOID`）、催菜单（`URGE`）的快照 `fields.originalTicketNo` 填原出品那张的 `fnb_print_fact.print_fact_no`（同一批次 × 同一工位的 `KITCHEN`/`KITCHEN_ADD` 事实）；
  其余必填照场景目录（`voidNo`/`urgeNo`、`originalReleaseNo`、`stationName`、退菜另有 `voidReason`、`lines`）。
- 换台单照上表；来源类型在 `PrintSourceFactsPort.sourceTypes()`、场景在 `scenes()` 里登记。

没有测到的：真打印机上的退菜单出纸（只测了查原票与渲染）；`docs/technical/design/schema/` 下三份 JSON 早已与代码版本不一致，本次没有同步。

测试：`OriginalTicketStateResolverTest` 5 条（同机、异机回退、补打取最新、找不到、快照没填）；
打印模块全部 90 条通过（含按场景逐个渲染的 `ReceiptSoftwareAcceptanceTest`，`TABLE_TRANSFER` 两种纸宽在内；`PrintDatabaseAcceptanceTest` 17 条）。

### K2 独立部署：方案（待餐饮会话实现）

**结论：打印中心不用改。** `PrintSourceRegistry` 只收集同进程的 `PrintSourceFactsPort`，不管实现是查本地表还是走远程；
独立部署时 shop-app 里有打印中心与 `food-web`，照报表事实那套（`FoodReportFactsAutoConfiguration` + `InternalHttp`）在 `food-web` 放一个远程实现即可，
即「打印中心收到就绪事件后经内部接口回拉餐饮的快照」。

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `food-api/.../spi/FoodPrintFactsInternalApi` | 四个操作对应端口：解析引用、取快照、扫描（游标 + 条数）、执行前校验；请求体带主体、门店 |
| 新增 | `food-server` 内部控制器 | 委托现有 `FoodPrintSourceFactsPortImpl`（只读 `fnb_print_fact`） |
| 新增 | `food-web/.../port/RemoteFoodPrintSourceFactsPort` | 实现 `PrintSourceFactsPort`，`sourceTypes()`/`scenes()` 写死与本地实现一致；条件：`shop.food.deployment=standalone`、`shop.print.enabled=true`、有 `InternalHttp` |
| 修改 | `FoodPrintAutoConfiguration` | 写事实的一半（`FoodPrintServiceImpl`、消费者 `food-print-v1`）在 food-server 也装配；来源端口的一半仍只在嵌入部署装配 |
| 修改 | `FoodOutboxRouting` | 独立部署时 `BUSINESS_PRINT_FACT_READY` 投给 `print-fact-ready`，`DINING_ORDER_ACCEPTED`、`DINING_SETTLEMENT_CHANGED` 加 `food-print-v1`；嵌入部署仍按已注册消费者自动路由（避免 P2a 记下的「无消费者」积压） |

前提：跨进程投递依赖 `shop.events.transport=rabbitmq`（E-1）；就绪事件丢了，打印中心的对账扫描经远程 `scan` 照样补上。

## P3 同步推送：细化方案（12-21，用户确认照建议做）

### 核对结果

- 厨显的推送（`FoodKdsStreamTransportImpl`）：连上先推一次全量刷新，之后收信号就推，每 30 秒重新核验身份并兜底推一次；
  信号走 `FoodDeviceRefresh`（配了中间件就广播到每个实例，没配只在本进程）。信号只带门店、种类、工位，不带业务数据。
- 前端两端都还没用过 SSE。顾客端要带 `X-Food-Session` 头，浏览器的 `EventSource` 带不了头，
  所以两端都得用 `fetch` 流（H5）或分块请求（小程序）来接；这两种都能发 POST。
- 顾客会话的核验在 `CheckCartServiceImpl`（令牌哈希、会话没撤没过期、挂了预点单就要求预点单还在桌上）。
- 现有事件里能定位到桌的：`FOOD_CHECK_CHANGED`、`DINING_ORDER_CHANGED`、`DINING_ORDER_ACCEPTED`、`DINING_SETTLEMENT_CHANGED`、
  `FOOD_CART_CHANGED` 都带 `checkNo`；`FOOD_SESSION_CHANGED` 带 `checkNo`，没开单时带 `tableNo`；
  出品进度 `DINING_SERVICE_EVENT` 只带 `batchNo`，要查一次批次拿 `checkNo`。

### 建议的做法

| 项 | 做法 | 和原稿不同处 |
|---|---|---|
| 信号 | `FoodDeviceRefresh` 加一种 `TABLE`；`Signal` 加一栏 `refs`（`CHECK:<no>`、`TABLE:<no>`），旧的四栏构造照留 | 不另起一条广播 |
| 消费者 | `food-table-sync-v1`：上面六种事件 → 算出 `refs` → 发 `TABLE` 信号。只发信号不写库，失败不重试（丢了靠 30 秒兜底） | — |
| 顾客推送 | `POST /mp/x/food/table/stream`，body `{sessionNo}`，头 `X-Food-Session`。按会话认出桌和预点单，只推这张单（或这张桌）的信号；每 30 秒重新核验会话，撤了、过期了就断开 | 原稿是 GET；改 POST 合餐饮约定，前端本来就得用 fetch 流 |
| POS 推送 | `POST /biz/x/food/check/stream`，门店取自登录上下文，推本店所有 `TABLE` 信号（带 `refs`，POS 自己决定刷哪张桌）；权限 `biz:order:view` | 同上，改 POST |
| 桌面视图 | `POST /mp/x/food/table/view`，body `{sessionNo}`：桌号、预点单号与状态、版本；同桌会话人数；看得到的购物车（一人一码只看自己的）的编号与版本；已下批次的编号、状态、行数；正在收款或已付清的结帐单号与状态 | 只给摘要，明细照旧走现有的 `/cart/get`、`/batch/get`、`/settlements/...`，不重复一份 |
| 部署 | 推送连接只能连在服务所在的进程：嵌入部署直接用；独立部署照厨显的做法，消费者在餐饮服务里发信号，经中间件广播 | 多实例仍要先切 MQ（E-1） |

不加表、不加权限码、不加配置项。i18n 只有错误码沿用现有的。

## P3 实现记录（12-21）

**做了什么**

| 项 | 落点 |
|---|---|
| 信号 | `FoodDeviceRefresh` 加种类 `TABLE`；`Signal` 加第五栏 `refs`，原四栏构造照留，空值读成空表；`Signal.table(...)` 建桌面信号。厨显只认 `KITCHEN`/`STATION`/`QUEUE`，不受影响 |
| 消费者 | `food-web/.../event/FoodTableSyncConsumer`（`food-table-sync-v1`）：七种事件（预点单变更、改单、受理、出品进度、结帐、购物车、入桌）→ `CHECK:`/`TABLE:` → 发信号。出品进度经 `FoodTableViewService.checkOfBatch` 查批次拿预点单；查不到或查失败都不发、不重试。12-24 起自取、外送的批次（受理、下单与撤单、退菜、出品进度）发一次本店的 `TABLE` 信号，`refs` 为空，只有店员端收；受理与下单看事件自带的取餐方式，另两种经 `fulfillmentOfBatch` 查批次；堂食查不到桌仍不发 |
| 路由 | `FoodOutboxRouting.DELIVERY_TARGETS` 七种事件加 `food-table-sync-v1`；结帐、入桌、购物车三种从 `ARCHIVE_ONLY` 移到 `DELIVERY_TARGETS`（只归档 9 → 6，有投递的 5 → 8） |
| 会话核验 | `CheckCartServiceImpl.authenticatedSession`：和看车、改车同一套核验（凭证、没撤没过期、挂了预点单就要求单还在桌上），只读 |
| 服务 | `food-api` 新 `FoodTableViewService`（`customerAccess`、`customerView`、`checkOfBatch`）与 `TableContracts`；实现 `FoodTableViewServiceImpl`；独立部署走 `FoodTableViewInternalApi` → `food-server` 的 `InternalFoodTableViewController`，网关侧 `RemoteFoodTableViewService` |
| 推送 | `FoodTableStreamTransportImpl`：连上推一次 `ALL`；收本店 `TABLE` 信号，顾客只收 `refs` 含自己单或桌的，POS 收全店；每 30 秒兜底推 `ALL`，顾客连接这时重新核验会话（撤了断开；后来挂上了预点单就从这时起也收这张单）。推的内容 `{kind, refs}` |
| 端点 | `POST /mp/x/food/table/stream`、`POST /mp/x/food/table/view`（`MpTableController`，body `{sessionNo}`，头 `X-Food-Session`，查询串一律拒绝）；`POST /biz/x/food/check/stream`（`BizCheckStreamController`，`biz:order:view`，门店取自登录上下文）。装配在 `FoodTableSyncWebAutoConfiguration`（`api` 档） |

**和方案不一样的地方**

1. 方案写「独立部署时消费者在餐饮服务里发信号，经中间件广播」不准确。厨显的消费者实际在网关侧（`food-web`，由平台的发件箱投递），
   独立部署的 `food-server` 不跑消费者。桌面同步照厨显：消费者与推送连接都在网关进程，信号在本进程内传递；要查的两件事经内部接口问餐饮核心。
   所以多个网关实例时，一个实例收到的事件只推给连在它上面的连接，别的实例靠 30 秒兜底——上多实例前仍要切 MQ（E-1），
   且那时网关侧也要用中间件广播的刷新（现在网关侧是 `InProcessFoodDeviceRefresh`，厨显同样如此）。
2. 购物车只挂在自己会话上（没挂预点单）的车改了，事件里没有会话号，不发信号；改车的就是这个人自己，不需要推给别人。
3. 桌面摘要里「看得到的车」照看车的规则：有共用车授权的会话看这张单的车，加上只挂自己会话的车；没入桌的会话只看自己的。

**没测的**：多实例广播（单进程内传递已测）；真实前端的 fetch 流与小程序分块请求接法；MySQL 上的桌面摘要查询（H2 上跑过）。
**API 清单**：`docs/technical/API清单` 有别的会话未提交的改动，这次没动，三个新端点待补。

**测试**：`FoodTableSyncTest` 7 条（顾客流只推本单本桌、撤了会话兜底时断开、会话不对不建流、查询串拒绝、桌面摘要、POS 流按门店与权限、
消费者七种事件的映射与查不到不发、信号 JSON 往返含旧格式、路由）；`CartServiceTest#tableViewFollowsTheCartRulesAndSummarisesTheCheck`
（共用车可见性、同桌人数、批次行数、结帐单、凭证错与撤会话认不出）。`FoodServerProducerOutboxTest` 数目随路由改。
整套餐饮测试：api 51、渠道 42、接口 272 全过；核心 859 只有原来 `FoodSchemaValidatorTest` 的 2 个失败；服务端回到原来的 9 失败 + 2 错误。

## P4 通知：细化方案（12-21，用户定「继续做 P4」，未另出确认单）

### 核对结果

- 照着做的领取、确认：工位语音指令（`FoodStationRuntimeServiceImpl.claim/acknowledge`）——设备用店员账号登录，
  先核对设备在册、在用，领到的带 30 秒租约凭证，确认凭凭证；权限都是「接单」`biz:receive`。
- 设备：行业库 `ind_store_device`，类型 `ORDER_SCREEN`（点单屏）、`KDS`（厨显，按订阅看哪些工位）、`CALL_SCREEN`、`OFFLINE_POS`（收银机）。
- 门店设定类端点（设备登记、停用）用「门店管理」`biz:store:admin`。
- 部署：P3 核对过，独立部署时消费者在网关、餐饮服务不跑消费者；通知的两张表在行业库、归餐饮服务。
  要在独立部署里做，得给「生成待播、规则读写、领取、确认」补一套内部接口。

### 做法

| 项 | 做法 | 和原稿不同处 |
|---|---|---|
| 部署 | **只在嵌入部署装配**（与 P2a 打印一样）；独立部署时四个端点回「依赖不可用」，消费者不注册、事件照旧 | 原稿没说；内部接口留到独立部署真要上线时 |
| 目标 | `CASHIER`、`WAITER`、`STATION` 三种。工位通知给订了这个工位的厨显；收银、服务员通知填了设备号的给那一台，不填的分别给收银机、点单屏里先来领的一台 | 不做 `CUSTOMER`：顾客那头的变化走 P3 桌面同步，不另播 |
| 事件 | 规则只能挂六种：预点单变更、改单、受理（动作记 `ACCEPTED`）、结帐、入桌、出品进度 | 购物车改行太碎，不给挂 |
| 文案 | `{字段}` 换成事件里同名的文本或数字字段，另有 `{tableLabel}`（按预点单的在桌占台取桌号，出品进度经批次找预点单）；没有的字段换成空 | 不做多语默认文案：文案是门店自己写的 |
| 过期 | 待播在事件发生 10 分钟后过期；事件投到时已超过 10 分钟就不生成 | — |
| 领取 | 一次最多 10 条；先把本店过期的标 `EXPIRED`，再领 `PENDING` 与租约已过的 `CLAIMED` | 表加 `claim_device_no`（谁领的）、`result`（播了没） |
| 确认 | 凭证对、租约没过才改 `DONE`；同一结果重复确认回原样，换结果冲突 | 请求体不带设备号：凭证就是领取时发给那台设备的 |
| 规则保存 | （门店, 事件, 动作, 目标种类, 目标）认定一条；新建与修改同一个端点，按读到的版本改（新建传 0） | 不删规则，停用即可 |

不加权限码、不加配置项。

## P4 实现记录（12-21）

**做了什么**

| 项 | 落点 |
|---|---|
| 表 | 行业库 `fnb_notice_rule`、`fnb_notice_delivery`：测试建表脚本 `V2__industry_supplement.sql` 第八节、设计稿 `06-n_industry.sql` 末尾、部署脚本 `deploy/ume/food-notice/01-create.sql`（带 README）；`FoodIndustryTables` 已登记；实体 `FnbNoticeRule`、`FnbNoticeDelivery`，行业库映射器 `NoticeRuleMapper`、`NoticeDeliveryMapper` |
| 契约 | `food-api` 的 `NoticeContracts`（规则、领取、确认的请求与返回，可挂的事件与目标）、`FoodNoticeService` |
| 服务 | `FoodNoticeServiceImpl`：规则读写、`ingest`（事件 → 待播，每条各自一个行业库事务，撞唯一键即重投、跳过）、领取、确认 |
| 消费者 | `FoodNoticeConsumer`（`food-notice-v1`），生成失败抛出去由发件箱重试 |
| 装配 | `FoodNoticeAutoConfiguration`：开了持久化时装配；独立部署的网关侧由 `FoodNoticeWebAutoConfiguration` 经内部接口调（2026-12-23，见 TDD-餐饮打印推送与出品字段补齐） |
| 端点 | `BizFoodNoticeController`：`POST /biz/x/food/notice-rule/get`、`/notice-rule/save`（`biz:store:admin`），`/notice/claim`、`/notice/acknowledge`（`biz:receive`）；门店取自登录上下文；没有实现时回 `RESOURCE_DEPENDENCY_UNAVAILABLE` |

**和方案不一样的地方**

1. 路由没改：和 P2a 一样，嵌入部署按已注册的消费者自动投递；独立部署不注册它，登记进 `FoodOutboxRouting` 反而会积出没人收的投递。
2. 规则新建时传版本 0；若同一条已存在且版本也是 0，按修改处理（不冲突）。并发两人同时新建时，后到的撞唯一键回冲突。
3. 启动校验不查这两张表：缺表不挡启动，只会让通知消费者重试、四个端点报错。

**没测的**：MySQL 上的领取查询与并发抢领（H2 上测了单线程；抢领靠「按版本改、0 行就让出」）；真实设备的轮询节奏；独立部署。
**API 清单**：`docs/technical/API清单` 有别的会话未提交的改动，这次没动，四个新端点待补。
**部署前**：.61 的 `n_industry` 先执行 `deploy/ume/food-notice/01-create.sql`。

## P2b·K2 实现记录（12-21，餐饮独立部署的打印，用户确认「全部照建议」）

**核对结论**：独立部署时打印中心与平台发件箱的投递都在网关进程，`food-server` 只写发件箱、不跑消费者（P3 已核实）。
所以打印消费者 `food-print-v1` 和厨显、桌面同步一样放在网关侧；冻结单据要写行业库的 `fnb_print_fact`，只能在餐饮服务里做，
网关侧经内部接口调过去。打印中心不用改：它按来源类型找同进程的 `PrintSourceFactsPort`，网关侧给一个回拉的实现即可。

| 项 | 落点 |
|---|---|
| 冻结服务接口 | `food-api` 的 `FoodPrintService` 加 `freezeKitchen`（出品单没建好回 `false`）、`freezeCheckout`；来源类型 → 场景对照 `SCENE_OF` 挪进接口，本地与远程端口共用 |
| 内部接口 | `food-api/.../spi/FoodPrintFactsInternalApi`（`/internal/food/print/`）：`kitchen`、`checkout`、`pre-bill` 三个冻结；`resolve`、`snapshot`、`scan`、`guard` 四个读。读的四个把打印中心的失败键（`PrintFailure.key`）放进结果带回，不靠状态码；记录直接用 `print-api` 的（`food-api` 因此依赖 `print-api`，原来在 `food-core`） |
| 餐饮服务 | `food-server/.../InternalFoodPrintController`，只在 `shop.print.enabled=true` 时有；`FoodPrintAutoConfiguration` 去掉「只嵌入部署」的条件，开了打印就装冻结服务与本地来源端口 |
| 网关侧 | `food-web/.../foodclient/RemoteFoodPrintService`、`food-web/.../port/RemoteFoodPrintSourceFactsPort`（键为空也没值时按 `print.sourceUnavailable`）；装配在 `FoodPrintWebAutoConfiguration`（独立部署 + 开打印 + 有 `InternalHttp`） |
| 消费者 | `FoodPrintConsumer` 从 `food-core` 挪到 `food-web/.../event/`，改依赖 `FoodPrintService` 接口：嵌入部署用本进程实现，独立部署用远程实现；餐饮服务不通（`ServiceCallException`）交回发件箱重试 |
| 路由 | `FoodServerOutboxConfiguration` 在 `shop.print.enabled=true` 时登记：受理、结帐两种事件加 `food-print-v1`；`BUSINESS_PRINT_FACT_READY` → `print-fact-ready`（非外部流程，和打印中心消费者一致）。没开打印不登记，`FoodOutboxRouting` 不动，嵌入部署不受影响 |
| 预结单端点 | 原样：`BizCheckPrintController` 拿到的 `FoodPrintService` 在独立部署时就是远程实现，业务拒绝（409 等）还原成同样的错误码 |

**部署要点**：独立部署时网关与餐饮服务**都要**配 `shop.print.enabled=true`（网关装消费者与远程端口，餐饮服务装冻结服务、
内部接口与路由），只配一边要么事件积成「无消费者」，要么网关调过去 404。行业库仍要先有 `fnb_print_fact`（P2a 的建表脚本）。

**测试**：`FoodPrintStandaloneTest` 4 条（消费者没建好与服务不通都重试、只在付清时冻结结帐单；远程服务的错误还原；
真走 HTTP 的来源端口往返——冻结文档、时刻、枚举不变，失败键还原；装配按部署方式与打印开关）；`InternalFoodPrintApiTest` 2 条
（要令牌、冻结与读的路由、失败键带回、没开打印没有路由）；`FoodServerProducerOutboxTest#printRoutesExistOnlyWhenPrintingIsEnabled`。
`FoodPrintServiceTest` 的重试一条改成看 `freezeKitchen` 的返回值。整套：api 51、渠道 42、接口 278 全过；核心 868 只有原来
`FoodSchemaValidatorTest` 的 2 个失败；服务端仍是原来的 9 失败 + 2 错误。

**没测的**：真实的两进程部署（网关 + 餐饮服务）端到端；打印中心按来源类型回拉时的超时与重试表现（内部接口 10 秒超时）。

## P2b 餐饮侧实现记录（12-21，退菜单、催菜单、换台单，用户确认「全部照建议」）

打印中心侧（原票状态、`TABLE_TRANSFER` 场景）已在 v2（`ad61dd210`）；这里补餐饮产出这三种事实。

| 场景 | 来源类型 / 触发 | 从哪来 | 一张单 | 来源单号（去重键） |
|---|---|---|---|---|
| `KITCHEN_VOID` 退菜单 | `KITCHEN_VOID` / `KITCHEN_VOID_CONFIRMED` | `DINING_SERVICE_EVENT` 动作 `VOID`（后厨对一条制作任务撤销未开做的量；厨房退菜选「取消」也经任务动作 `VOID` 走这里；退菜审批另有路径的未核） | 一次撤销 × 一条任务 | 后厨事件号 |
| `URGE` 催菜单 | `KITCHEN_URGE` / `KITCHEN_URGED` | `DINING_SERVICE_EVENT` 动作 `URGE`（已有的 `POST /biz/x/food/tasks/{taskNo}:urge`） | 一次催菜 × 一条任务 | 后厨事件号 |
| `TABLE_TRANSFER` 换台单 | `FOOD_TABLE_TRANSFER` / `FOOD_TABLE_TRANSFERRED` | `FOOD_CHECK_CHANGED` 动作 `TRANSFER`（`before`/`after` 的桌号） | 一次换台 × 一个工位，只列还没上桌的量（目标 − 已上 − 撤销 > 0；12-24 起，原来是「没出完」，做好没端走的不列） | 换台操作号 |

- 退菜单、催菜单的 `fields.originalTicketNo` 填同一批次同一工位出品单（`KITCHEN`/`KITCHEN_ADD`）的打印事实号；
  原出品单没冻结过（打印开得晚）退回出品单号，打印中心查不到就记「原票结果待核实」照出（打印中心侧约定）。
  `originalReleaseNo` 填任务所在出品单号；退菜原因空时写「退菜」。只打制作任务（`MAKE`），与出品单一致。
- 消费者 `food-print-v1` 多收 `DINING_SERVICE_EVENT`、`FOOD_CHECK_CHANGED`，别的动作直接确认；嵌入部署按已注册消费者自动投递，
  独立部署在 `FoodServerOutboxConfiguration` 开打印时把这两种也登记给 `food-print-v1`；内部接口加 `/task-event`、`/transfer`。

**与方案的出入**
1. **催菜**：已有店员催菜动作（任务动作 `URGE`，发 `DINING_SERVICE_EVENT`），直接接上，没有新加业务功能；顾客催菜仍是 M7 的剩余项。
2. **并桌不出换台单**：并桌（`COMBINE`）是加桌，菜不改送别处；只有 `TRANSFER` 出单。要的话再加。
3. **退菜、催菜一条任务一张**：后厨事件按任务发，一次退多道菜会出多张；合并成一张要按批次攒事件，这次不做。

**改动**：`FoodPrintService`（`SCENE_OF` 加三种、`freezeTaskEvent`、`freezeTransfer`）、`FoodPrintFactsInternalApi`、
`FoodPrintServiceImpl`、`RemoteFoodPrintService`、`InternalFoodPrintController`、`FoodPrintConsumer`、`FoodServerOutboxConfiguration`；
测试 `FoodPrintServiceTest` +2、`FoodPrintStandaloneTest` +1（并更新来源类型断言）、`FoodServerProducerOutboxTest`（路由断言）、`CheckApiTest`（替身补两个方法）。

**测试**（H2）：api 51、渠道 42、web 279 全过；core 870 只剩原有 2 个 `FoodSchemaValidatorTest`；server 73 仍是原有 9F+2E。
**没测到**：真打印机出纸、独立部署两进程端到端、MySQL 上的查询。

## 厨房票版式（12-24，用户定「照建議改」）

先改制作、加菜、退菜、催菜四种票；同日用户定「兩種都印」，叫起单、换台单也用这个版式，内容见[打印推送与字段补齐 §2.1](TDD-餐饮打印推送与出品字段补齐.md)。版面规则见[打印中心场景与模板设计 §4.0](design/打印中心-场景与小票模板设计.md)；餐饮在这六种票的 `fields` 里多冻结：

| 字段 | 内容 | 哪些票有 |
|---|---|---|
| `placeTitle` | 票面最大的一行：`5 號桌`、`5+6 號桌`、`A08 桌`、中文桌名照写、`外帶 7K3M`；没有桌也不是外带的写用餐方式；换台单是 `5 → 8 號桌` | 都有 |
| `callName` | 外带称呼（像电话的不写） | 有称呼的外带 |
| `diningMode` | 內用、外帶、外送（简体店仍是堂食、自取、外送） | 都有（原来只有制作单） |
| `batchNo`、`batchSeq` | 完整批次号；这桌这一餐第几批，按受理时间排 | 退菜、催菜写原来那批；叫起单、换台单跨了几批就不写 |
| `locale` | `zh-Hant`，门店市场是台湾、香港、澳门时写，判断沿用 `NoticeTexts.traditional` | 繁体店 |

- `tableLabel` 与其他票（等叫、结帐单、预结单）的内容不变。
- 没有新表、新脚本；换包前已冻结的票没有这些字段，照样印得出来。
- **末四码会不会撞**：批次号末四位有 32⁴（约 105 万）种。一家店一天 100 单，当天出现同号的机会约 0.5%，300 单约 4%。
  撞了用同一张票上的桌号（或称呼）、时分、第几批分开；完整批次号在快照的 `fields.batchNo`。
  商城的批次列表能按营业日筛，还不能直接搜末四码。

测试：`KitchenTicketLayoutTest`（版面）、`UnchangedReceiptLayoutTest`（其余 21 种票的首印与补打逐坐标不变）、
`FoodPrintServiceTest#taiwanKitchenTicketsAreWrittenInTraditionalChinese`、`#placeTitleReadsNaturally`。

## 汇总合并、推送与验收环境部署（12-21，用户定「全程自动，不再确认」）

用户原话：「监控子任务完整状态，SSE 模块完成后把点餐流程接入 SSE 模块，其他子任务完成后统一合并到 v2，推送，再部署到服务器测试。全程自动进行。」

| 顺序 | 做什么 | 谁做 | 完成标志 |
|---|---|---|---|
| 1 | M9 做完 7c、7a（收款时连支付单标已付）；步骤 2、3 卡在支付服务（另一仓库），本期不做，记进 M9 TDD | 会话 order-m9 | 分支干净、测试与基线一致 |
| 2 | M9 合回 v2：变基到 v2、快进、跑 food-core/food-web 全套、删会话与分支 | 本会话 | v2 含 M9 |
| 3 | M11 变基到 v2，做 3b、5、6（依赖 M9 的部分），做完合回 v2 | 会话 food-m11 → 本会话 | v2 含 M11 |
| 4 | SSE 模块本身（§9 第一步），§8 待定项一律按该 TDD 的建议；本机与测试用进程内 MQ 替身 | 会话 sse-push-review | 分支提交、测试通过 |
| 5 | SSE 合回 v2 后，点餐接入 SSE（§9 第二步），以合入 M9、M11 之后的 v2 为底 | 会话 sse-push-review → 本会话 | v2 含接入 |
| 6 | 全量构建、餐饮全套与相关模块测试、界面清单校验，推送 `origin/v2` | 本会话 | 远端 v2 更新 |
| 7 | 部署到验收环境（166 + .61）：先照部署交接核对机器与配置，.61 执行本批库脚本（备份在先、逐份执行、记录进脚本目录 README），再换包、看日志、冒烟 | 部署会话 | 应用起来、启动校验通过、冒烟记录 |

本批要在 .61 执行的库脚本：`n_industry` 的 `deploy/ume/food-print-fact/01-create.sql`、`deploy/ume/food-notice/01-create.sql`；
`n_trade_full` 的分帐 V6（用户已批审查单）；SSE 收件箱 `rt_inbox`（`n_service`）；M11 若有则一并列入。
不做：换库（17 张表搬行业库，仍等用户排）；打开「后付不建零售订单」开关；重启 nearpay（要先通知 Oscar 会话）；真实扣款。

## §5 对账三 · 实现 → 需求

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `DiningPostpayCheckoutTest#paidStoreOrderSettlesAndClosesCheck`（转结帐中 → 开始收款 → 付清 → 关单，按顺序各一条）、`#checkoutRightAfterCancelOpensANewOne`（取消 → 退回开着 → 再结）；`BusinessReturnServiceTest#returnInvalidatesCurrentOwnerSharesBeforeLaterFreeze`（员工申请） | ✅ 12、17 条全过 |
| AC2 | `CartServiceTest#createsOneSharedCartAndKeepsSameSkuDifferentSourceLines`（两次改行两条、回放不发）；`DiningSessionTest#checkThatLeftTheTableLosesOnlyItsOwnSessionsAndRepeatIsHarmless`（两人入桌、撤会话一条、重投不发） | ✅ 19、17 条全过 |

P1 没有单独测试的：审批通过、顾客申请退菜、协作的挪动与冻结（现有测试照跑通过，事件没断言）。
`FoodServerProducerOutboxTest` 把只归档的数量从 6 改成 9。整套餐饮测试：接口 264、渠道 42、api 51 全过；核心 852 只有原来的 2 个失败；
服务端只有原来的 9 失败 + 2 错误。
| AC3 | `FoodPrintServiceTest#firstBatchPrintsOneKitchenTicketPerStationAndReplaysTheSame`（两个工位两张、内容与摘要、重放不多出）、`#laterBatchOfTheSameCheckIsAnAddition`、`#ticketNotBuiltYetIsRetriedAndScheduledBatchWaits`（消费者交回重试、定时出品没到点不打）、`#scheduledBatchPrintsOnceWhenItIsDue`、`#scheduledBatchStillReachesTheKitchenWithoutPrinting`（丙7） | ✅ `FoodPrintServiceTest` 6 条全过 |
| AC4 | 结帐单 `FoodPrintServiceTest#settledCheckoutPrintsTheBillWithItsPayment`；预结单 `#preBillNeedsACollectingCheckoutAndIsFrozenOnce`；退菜单、催菜单 `#kitchenVoidAndUrgePointAtTheOriginalKitchenFact`；换台单 `#tableTransferListsOnlyUnfinishedDishesPerStation`；消费者 `FoodPrintStandaloneTest#consumerFreezesVoidUrgeAndTransfer` | ✅（H2；并桌不出换台单，见 P2b 餐饮侧记录） |
| AC5 | `CheckApiTest#preBillUsesPrintSubmitAndFailsCleanlyWithoutPrintCenter`（权限、没有打印实现时的回复、请求体取单号）；来源端口 `FoodPrintServiceTest#sourcePortScansPagesAndRefusesAmbiguousReferences`（分页扫描、按单据号找回、只给批次号时拒绝、别的门店读不到）；重打走打印中心现有补印 | ✅ |
| AC6 | `FoodTableSyncTest#consumerTurnsEachEventIntoTheCheckOrTableItTouches`（事件 → 正确的单或桌）、`#customerStreamPushesOnlyItsCheckAndTableAndClosesWhenTheSessionIsRevoked`、`#posStreamPushesEveryTableSignalOfItsStoreAndNeedsOrderView`；桌面视图 `CartServiceTest#tableViewFollowsTheCartRulesAndSummarisesTheCheck`（只看得到自己的车） | ✅ 7 条、20 条全过；多实例未测 |
| AC7 | `FoodNoticeServiceTest#rulesAreSavedByVersionAndConflictWhenStale`（新建、按版本改、旧版本冲突、只能挂规定的事件、工位要填工位号）；端点 `CheckApiTest#noticeRoutesUseStoreAdminAndReceive`（权限、门店取自登录、没有实现时依赖不可用） | ✅ |
| AC8 | `FoodNoticeServiceTest#eventMakesOneDeliveryPerTargetAndReplayAddsNone`（一个目标一条、重投不多、停用与别的动作不生成、桌号）、`#staleEventAndUnmatchedEventMakeNothing`（过时事件不生成、出品进度经批次找桌）、`#devicesClaimTheirOwnLeaseAndAcknowledge`（收银机、厨显、点单屏各领各的，重复确认）、`#lapsedLeaseIsReclaimedAndTheOldTokenIsRejected`、`#expiredDeliveriesAreNotClaimed` | ✅ 6 条全过 |

## §6 对账二 · 设计 → 实现（实现后填）

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-21 | 草稿 |
| 2026-12-21 | D-2（全走发件箱）、D-3（换台场景本会话加、接法照零售）按建议定；P1 已实现，未提交 |
