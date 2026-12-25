# TDD-手持收银机离线同步-第二批（离线订单导入、积分入账）

状态：**已实现**（2026-12-17，未合并、未上线；和设计不同的地方见 §6）
关联：[第一批](TDD-手持收银机离线同步-第一批.md)；[TDD-统一订单与开票资料](TDD-统一订单与开票资料.md)（门店零售单 `POST /biz/store-orders`）；
[TDD-手持收银机后端](TDD-手持收银机后端.md)（设备、操作人、班次的大设计，PR-2 起未开工）；
pocket 契约真源 `pocket/android/core/backend/.../BackendApis.kt`（`OfflineOrderImportRequest`、`points:credit`）。
创建：2026-12-02 · 最后更新：2026-12-17

档位：1（新端点 + `ord_order` 加列）· 产出：本篇

## 用户已拍板（2026-12-02）

| # | 问题 | 结论 |
|---|---|---|
| D1 | 导入与收款 | **分开调用**：先导入订单，再用现有 `POST /biz/payment/offline-records` 记收款 |
| D2 | 导入出来的订单是什么 | **离线来源的记账单**：不扣库存、不开票、不给积分、不核销券 |
| D3 | 第二批先审 TDD | 本篇确认前不改交易代码 |

## 审定结果（2026-12-02）

| # | 结论 |
|---|---|
| Q1 | **本期不做积分入账，另立一项**「门店零售单按规则给积分」（在线、离线都算，先定现金单支付快照与积分成本承担方）。本批不建 `points/credit` 端点，pocket 暂时隐藏入口；AC10 移出本批 |
| Q2 | 照收：离线成交价记账、不要求改价授权；SKU 已不存在降为自订行 |
| Q3 | 回溯 30 天；晚于服务端现在 5 分钟以上拒收 |
| Q4 | 卡类商品行拒收（`OFFLINE_ORDER_LINE_UNSUPPORTED`） |

## 审定前的选项（留档）

| # | 问题 | 选项 | 建议 |
|---|---|---|---|
| **Q1** | **积分怎么入账** | **A** 服务端按门店积分规则、对这张**已付清**的离线单算积分并入账；pocket 传来的 `points` 只做核对，不一致以服务端为准并回实际值 · **B** 照 pocket 契约：客户端说多少就入多少 · **C** 本期不做，离线单（与现在的在线门店零售单一样）不给积分，pocket 隐藏入口 | **A**。理由见 §3-1：积分是平台负债，积分域明文「只认已付订单的事实、不接受余额改动」（`PointsOperationsPort`）；B 等于让收银机任意发积分。**但要先知道**：现在门店零售单（在线）**也不给积分**（`points_integrated=false`），A 实际是「门店零售单开始给积分」，离线只是第一个用上的，范围比 pocket 这一个接口大 |
| Q2 | 离线单里的商品已删除 / 已下架 / 改了价 | **A** 照收：有 SKU 的行按离线时的成交价记，SKU 已不存在就降为自订行（保留品名、课税别）· **B** 拒收整单，让店员处理 | **A**。记账单的目的是「把已经发生的钱记进来」，拒收只会让单子卡在设备上 |
| Q3 | 离线单的时间窗 | 下单时间（`orderedAt`）最早可回溯多久 | **30 天**；晚于服务端当前时间 5 分钟以上视为设备钟错，拒收 |
| Q4 | 含储值卡 / 次卡等卡类商品的行 | **A** 拒收（卡要服务端开卡，离线卖不了）· **B** 当普通商品记账，不开卡 | **A**；pocket 离线时本来就不该卖卡 |

## 待并入（2026-12-02 pocket 提出，未审定）

订单域对齐（[专题 · 订单域](交易开发清单/10-关联/订单.md) §4 第 2、4 条）发现 D03 补传付款记录与服务端契约不合，pocket 要求：

| # | 端点 | 现状 | pocket 要的 | 待定 |
|---|---|---|---|---|
| A | `POST /biz/payment/offline-records` | `RecordBody` 只收 `amountMinor`、`currency`、`method`、`orderNo`、`bizNo`、`note`、`receivedAt`，未知字段一律 10400 | 另收 `receivedMinor`（实收，找零用）、`staffId`、`otherVia`（刷卡机 / 门店 QR / 转账）、`otherNote`、`reference`（凭证号） | 哪些落库（`ord_offline_record` 还是 `ord_payment`，受 `canonical-offline-records` 影响）；`staffId` 与登录人的关系（服务端以会话为准，端上传的只能作「代记人」快照）；`otherVia` 与 `method` 是否合并成一个枚举 |
| B | 按防重键回查付款记录 | `GET /biz/payment/offline-records` 没有 `idempotencyKey` 参数，返回分页 | 查不到回空、查到回单条 | 新加 `GET /biz/payment/offline-record?idempotencyKey=`（单条）还是在列表上加过滤参数 |

现金退款的 `expectedVersion`：取付款记录回应里的 `version`（`OfflineRecordView.version`），不改契约。

## §0 对账一 · 需求 → 设计

| AC | Given / When / Then | 落点 |
|---|---|---|
| AC1 | Given 设备离线时卖出一单 When 联网后 `POST /biz/store-orders/offline-import` Then 落一张门店零售单，渠道 `POS_OFFLINE`，状态待付款，回 `orderNo / subOrderNo / memberNo / duplicate=false` | `StoreOrderService#importOffline` |
| AC2 | Given 同一 `clientOrderNo` 再送（网络重试、重复补传）Then 不新建，回原单且 `duplicate=true`；同一幂等键换了 `clientOrderNo` 回 10409 | 复用 `create` 的门店内 `client_order_no` 唯一与幂等键校验 |
| AC3 | Given 导入的单 Then **不扣库存、不自动开票、不给积分、不核销券**：渠道 `POS_OFFLINE`、开票时机强制 `MANUAL`、拒收 `ACTIVITY` 调整 | 同上；`InvoiceAutoIssueConsumer` 对 `MANUAL` 本来就不开 |
| AC4 | Given 离线时的价格与现价不同 When 导入 Then 照离线成交价记，**不要求** `biz:order:reprice` | `importOffline` 跳过改价授权（Q2-A） |
| AC5 | Given 行的 SKU 已不存在 When 导入 Then 该行记为自订行，品名、课税别照送来的 | Q2-A |
| AC6 | Given 送来的 `totalMinor` 与服务端按行算出的不一致 Then 400 `OFFLINE_ORDER_TOTAL_MISMATCH`，不落单 | 新错误码 + i18n |
| AC7 | Given `orderedAt` 早于 30 天或晚于现在 5 分钟 Then 400 `OFFLINE_ORDER_TIME_INVALID` | Q3 |
| AC8 | Given 订单已导入 When 用 `POST /biz/payment/offline-records`（`orderNo`=子单号，`receivedAt`=离线收款时间）记满金额 Then 订单转已付，`paid_at` 取该笔收款的 `receivedAt`；**不重印小票、不推送「新订单」** | `StoreOrderSettlementServiceImpl#settle`、`OrderPrintFactRecorder`、`NotificationConsumer` 按渠道跳过 |
| AC9 | Given 带 `memberNo` Then 订单挂上该会员（只能是本店可挂的正式会员）。**2026-12-25 用户改定**：挂不上的（没有顾客账号、不存在、不是本店的、已拉黑）单照收、不挂会员，会员号写进订单备注，回应的 `memberNo` 为空；以后注册了也不自动补挂。只认 10404 与 40050，查会员时的其他错误照抛，等机台重送。见[零售-离线补传遇到没有顾客账号的会员](零售-离线补传遇到没有顾客账号的会员.md) | `StoreOrderServiceImpl#offlineMemberUser` |
| ~~AC10~~ | ~~积分入账~~ —— Q1 审定本批不做，另立一项 | — |
| AC12 | Given 断网时收了整桌的现金（`trade=DINE`、`sourceRef=T-{桌号}`）When 补传 Then 那桌还没结的帐对得上就结帐并回结帐建的门店订单，收款记在它上面，付清后自动关桌；对不上（换了客人、拼桌、金额或币别不同、已收过一部分、还有没受理完的菜）照旧另记一张，不拒收 | `OfflineTableBillPort`（餐饮实现 `OfflineTableBillPortImpl` → `DiningPostpayCheckout#checkoutPaid`） |
| AC11 | 下单人、设备、离线时间可查：订单上存 `operator_no`（离线时的店员）、`device_no`、`ordered_at` | 迁移加列 |

## §1 现状与影响面

- **门店零售单**：`shop-core/.../trade/service/StoreOrderService` + `impl/StoreOrderServiceImpl`（`POST /biz/store-orders`）。已有：门店内 `client_order_no` 唯一、幂等键、SKU 行 + 自订行、整单 `DISCOUNT` 调整、会员（经 `PosSaleMemberPort`）。**建单本来就不扣库存**；SKU 行成交价 ≠ 商品价要 `biz:order:reprice`。接口注释已写明「再送（含离线补传）返回原单」。
- **收款**：`POST /biz/payment/offline-records`（`receivedAt` 可回填）→ `StoreOrderSettlementServiceImpl#settle`：加总 ≥ 应付即转已付，`paid_at = now`，发 `ORDER_PAID` / `SUB_ORDER_PAID`。
- **`ORDER_PAID` 的消费者**：自动开票（门店零售单按 `invoice_timing`，`MANUAL` 不开）、打印事实（`OrderPrintFactRecorder`，会再出一张小票）、通知（`NotificationConsumer`）、报表修正（`ReportCorrectionConsumer`，要留）、卡类开卡（`CardSaleEventConsumer`）。
- **积分**：只经 `OrderPointsPaidFactServiceImpl` / `OrderPointsCoordinatorImpl` 从已验证的线上支付事实发放（`PointsEarnPort.GrantCommand` 带支付快照）；`PointsOperationsPort` 注明不接受余额改动。门店零售单 `points_integrated=false`，**现在不给积分**。
- **`ord_order` 没有**离线下单时间、操作人、设备列（TDD-手持收银机后端 V696 计划加 `member_no / operator_no / device_no`，未做）。
- **不受影响**：在线 `POST /biz/store-orders` 行为不变；第一批快照不变。

## §2 方案

### 契约变更

- **端点（新增）**：`POST /biz/store-orders/offline-import`（头 `Idempotency-Key`；权限 `biz:order:create`；门店取 `X-Store-No`）。
  - 请求体（对齐 pocket `OfflineOrderImportRequest`）：
    - `clientOrderNo`、`localNo`、`deviceId`、`staffId`、`orderedAt`（ISO-8601）、`currency`、`totalMinor`、`memberNo?`
    - `lines[]`：`{kind: GOODS|SERVICE|DISH|AMOUNT, name, qty, unitPriceMinor, discountMinor, gift, skuNo?, taxType?}`
    - `entityNo`：若带，必须与当前主体一致，否则 403
    - `source`：只收 `OFFLINE`
    - `trade`、`sourceRef`：`DINE` 加 `T-{桌号}` 是整桌收款，用来找那桌的帐（AC12）；`PAY` 且没有货号是快捷支付。本身不落库
    - `shiftId`、`staffName`、`originalPriceMinor`、`itemId`：收下不落库（班次表未建；`originalPriceMinor` 只用于将来对账）
  - 回应：`{orderNo, subOrderNo, memberNo?, duplicate}`。`memberNo` 只在真的挂上时才有值。
- ~~**端点（新增，视 Q1）**~~（Q1 审定不做，以下留档）：`POST /biz/member/points/credit`
  - 请求体：`{memberNo, orderNo, points?, occurredAt?}`
  - 回应：`{ledgerNo, memberNo, points, balance, duplicate}`
  - 路径按无编号规则，取代 pocket 的 `/biz/members/{memberNo}/points:credit`
  - 选 C 则不建，pocket 撤掉调用
- **行为变化**：`POST /biz/payment/offline-records` 付清 `POS_OFFLINE` 订单时，`paid_at` 取 `receivedAt`；`POS_OFFLINE` 订单的 `ORDER_PAID` 不出打印事实、不推送。
- **库表**：迁移 `V7xx__ord_order_offline_source.sql`（取实现时下一个空号）给 `ord_order` 加：
  - `ordered_at DATETIME(3) NULL`
  - `operator_no VARCHAR(64) NULL`
  - `device_no VARCHAR(64) NULL`
  - 列名沿用 TDD-手持收银机后端 V696 的计划，那份做 PR-2 时不必再加
- **错误码 + i18n 三语**：`OFFLINE_ORDER_TOTAL_MISMATCH`、`OFFLINE_ORDER_TIME_INVALID`、`OFFLINE_ORDER_LINE_UNSUPPORTED`（卡类行，Q4-A）。
- 权限码、配置项：无新增。

### 行的换算（离线行 → 门店零售单行）

| 离线行 | 门店零售单 |
|---|---|
| GOODS / SERVICE / DISH 且 `skuNo` 在本店存在 | `SKU` 行，单价 = `unitPriceMinor`（不校验改价授权） |
| 同上但 SKU 已不存在 | `CUSTOM` 行，品名 = `name`，课税别 = `taxType`（Q2-A） |
| AMOUNT 或无 `skuNo` | `CUSTOM` 行 |
| `gift=true` | 单价记 0 |
| 各行 `discountMinor` | 合计成**一条** `DISCOUNT` 调整（门店零售单只有整单优惠；按行分摊交给既有 `LineShares`） |

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../trade/service/StoreOrderService.java` | 加 `importOffline(Scope, OfflineCmd)` 与 `OfflineCmd / OfflineResult` |
| 修改 | `shop-core/.../trade/service/impl/StoreOrderServiceImpl.java` | `importOffline`：换算行 → 复用 `plan` / `insert`（带 `offline` 标记：渠道、开票时机、跳过改价授权、拒 ACTIVITY、写三列） |
| 修改 | `shop-core/.../trade/api/biz/BizStoreOrderController.java` | `POST /biz/store-orders/offline-import` 与请求体校验 |
| 修改 | `shop-core/.../trade/service/impl/StoreOrderSettlementServiceImpl.java` | `POS_OFFLINE` 付清时 `paid_at = receivedAt` |
| 修改 | `shop-core/.../trade/order/printing/OrderPrintFactRecorder.java`、`shop-core/.../message/NotificationConsumer.java` | `POS_OFFLINE` 跳过 |
| 修改 | `shop-core/.../trade/entity/OrdOrder.java` | 三个字段 |
| 新增 | `shop-app/src/main/resources/db/migration/V7xx__ord_order_offline_source.sql` | 加列 |
| 修改 | `ErrorCode` + 三语 `messages*.properties` | 三个码 |
| 新增 | `shop-app/src/test/java/ai/neargo/shop/trade/OfflineOrderImportMysqlTest.java` | AC1–AC9、AC11 |
| 修改 | `docs/technical/API清单/*`（重跑生成器） | 缺口剩积分入账（另立项）与售罄（待 pocket 改调） |

## §3 选型

### 3-1 积分（Q1）

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A 服务端按规则算 | 与线上同一套积分规则与负债口径；收银机拿不到「发多少」的权力 | 门店零售单（在线）也要一起开始给积分：要定现金单的支付快照怎么记、积分成本谁承担（商户 / 平台）；工作量明显大于一个接口 | ✅ 建议；若你认可，建议**拆成独立一项**（门店零售单积分），本批先交付订单导入 |
| B 客户端定额 | 一个接口就完 | 违反积分域「只认已付订单事实」；设备被拿走或改包即可无限发积分；对不上账 | ❌ |
| C 本期不做 | 零风险，导入可立即交付 | pocket 的离线会员积分体验缺一块 | 可接受的过渡 |

## §5 对账三 · 实现 → 需求（测试）

测试都在 `StoreOrderMysqlTest`（MySQL 9，2026-12-17 全类 107 条通过）。没有另建 `OfflineOrderImportMysqlTest`。

| 测试方法 | 管什么 |
|---|---|
| `h1OfflineOrderImportsAtItsOwnPriceAndSettlesWithTheOriginalTime` | 导入、离线成交价、操作人、机台、原始时间、付清 |
| `h1OfflineOrderIsRefusedWhenTimeTotalOrLinesAreWrong` | 时间超窗、金额对不上、不能收的行 |
| `h1OfflineOrderRefundsThroughTheUnifiedRefund` | 离线单退款走统一退款 |
| `h1OfflineTablePaymentLandsOnTheTablesOwnBill`、`h1OfflineTableWithoutAMatchingBillIsStillRecorded` | AC12 核心侧：记到结帐单、重送、对不上另记 |
| `offlineTableForAMemberWithoutAnAccountKeepsTheRemarkItHad`、`offlineTableAsksForTheMemberBeforeTheTableIsCheckedOut`、`offlineOrderWaitsWhenTheMemberCannotBeAskedRightNow` | AC9：备注接在原来的后面、超长不报错、重送不重复写；先认会员再结帐；查会员暂时失败时不收、重送挂得上 |
| `FoodOfflineOrderMemberNativeIT`（5 条，分库真接口） | AC9：柜台单、桌单、挂不上的几种情况、后来注册、已注册照旧挂上 |
| `DiningPostpayCheckoutTest#cashTakenOffline…`（3 条） | AC12 餐饮侧：认桌、结帐、关桌、对不上不动那桌 |

## §6 对账二 · 设计 → 实现

| 设计 | 实际 | 原因 |
|---|---|---|
| `ord_order` 加 `ordered_at`、`operator_no`、`device_no` 三列 | 没有加列。店员写 `operator_no`，下单时间写 `checkout_at`（`ord_store_order` 已有）；机台写进备注「離線單 {本机单号}（機台 {机台号}）」 | 订单已改为 `ord_store_order`；机台号只供查单时看，不为它加列。要按机台统计时再加 |
| 离线现金退款走 `offline-records` 的退款 | 走统一退款 `POST /biz/store-orders/refunds` | 有订单的收款都从订单退，见 [统一退款](TDD-订单改造C8-统一退款.md) |

限制：

- 断网超过 30 天的单补传会被拒，要人工处理。
- 补传扣库存要 `biz:stock` 权限，店员可能没有，库存那一步会失败。订单和收款不受影响。
- 餐饮整桌现金补传后自动关桌（AC12）。这些仍要人工结掉那桌：对不上帐的（见 AC12）、分开付的、餐饮独立部署的（没有这个端口）。补传另记了一张单，而下过菜的桌清不了台、只能再结一次帐，所以结掉那桌后要把另记的那张退掉，否则这笔钱记两次。
- 收银机补传完还会调一次它自己的「回写结帐」，目前固定回不支持，所以那台机器会一直显示「待同步」，要 pocket 端改。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | 草稿写成，待用户审 Q1–Q4 |
| 2026-12-02 | 用户审定：Q1 本期不做积分（另立一项），Q2 照收，Q3 30 天，Q4 卡类拒收 |
| 2026-12-17 | 实现完成（订单领域第 6 期 H1、H2），提交在 `claude/order-domain-a1`，未合并、未上线 |
