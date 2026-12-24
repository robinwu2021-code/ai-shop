# TDD-美业结账改走零售门店订单

状态：部分实现（S1–S7、S9–S11 已合入 v2，2026-12-22 已部署 .81、未真机验收；S8 .61 迁移已执行，主链路回归与 S12 H5 预约页未做）
档位：2（跨美业插件与零售交易、改行业库表、改端上契约；最后的旧链路退役不可逆，届时另开 ADR）
关联需求：[美业系统-多端功能矩阵](../requirements/美业系统-多端功能矩阵.md) BTY-H01、H02、H07、I01、I02、I03、I04、I05、N02，及顾客端（C）预约，及「开工前建单与付款时点（2026-11-30 用户确认）」
上游设计：[美业-节点清单与流程](美业-节点清单与流程.md)（12-21 用户定：涉及零售的调零售基础服务；执行授权搬回行业库）
任务：[美业-任务清单](美业-任务清单.md) 阶段一
创建：2026-12-21 · 最后更新：2026-12-22

## 摘要

柜台先付这条链，美业现在经宿主里只给美业开的一套交易代码走：送审建 `ord_checkout_*` 报价 → 端上调宿主 `counter-quotes/{op}/acceptances`、`/orders` 建单 → 通用收款 → 宿主在结算事务里写人工准入 `ord_manual_service_admission` → 开工前在交易库建执行授权 `ord_service_execution*`。本设计把它换成零售的通用能力：

1. **送审即建零售门店销售单**：美业按零售的门店价组好服务行，调 `IndustryStoreOrderPort.create`（餐饮后付一桌结帐用的同一个接口），得到一张普通的门店销售单（`admission_kind=STORE_SALE`），端上直接用通用门店订单收款。
2. **付款结果回到行业库**：美业插件自己消费 `STORE_ORDER_PAID` / `_CANCELLED` / `_REFUNDED`，把结果记在送审记录 `bty_service_submission` 上。
3. **开工看行业库**：开工条件改为「任务绑定的那张门店订单已付」；事件丢了就在开工时向零售查一次。不再建交易库执行授权，`task-preparations` 对新单不再需要。
4. **H5 顾客预约（12-21 补）**：顾客在 H5 预约时选「线上付」或「到店付」。选线上付，预约确认后美业就建同一种门店销售单（挂在预约上），再向零售要一条付款链接，顾客在 near-pay 收银台付；到店开单时任务直接绑到这张单，不再走柜台送审。没付的到店照样在柜台用通用收款收这同一张单。选到店付就是第 1 条的柜台流程。

零售侧只改一处：门店订单的行业策略表加 `BEAUTY`——允许 `caller=BEAUTY`、`fulfillment=STORE_VERIFY`，行按门店现价校验（美业不自定价），付清即交付（与柜台零售一样落 `COMPLETED`）。

**术语**：

- **送审**：前台（或 H5 预约）把一批服务交去结账的一次动作，接口是 `service-submissions`（H5 是建约时自动做）。
- **送审行**：每次送审在行业库 `bty_service_submission` 里记的一行，号 `BTSU…`。本设计里**一次送审对应一张零售门店订单**，所以送审行就是「美业这边对那张订单的记账」：记着订单号、绑了哪些任务（经 `bty_trade_binding`）。柜台送审的行挂工单，H5 预约的行（`action=APPOINTMENT_PREPAY`）先挂预约、到店再补工单。
- **交易状态 `trade_state`**：送审行上新加的一列，记那张零售订单走到哪一步——`PLACING` 正在建、`UNKNOWN` 建单结果不明、`AWAITING_PAYMENT` 已建待付、`PAID` 已付、`CANCELLED` 已取消、`REFUNDED` 已全额退。它是美业对零售订单状态的**观察值**，钱的真相在零售；开工闸门、账单、H5 预约详情都读它，不准时就向零售查一次刷新。

**和节点文档 §4.1 的出入**（读代码后的调整，已回写任务清单）：

| 节点文档原计划 | 本设计 | 原因 |
|---|---|---|
| 试算走 `PricingCheckoutPort` + 美业实现 `PricingSourceFactsPort`（任务 1.10） | 第二期 | 零售试算现在只认 `FOOD` 的定价配置与模板（`PricingConfigEvidenceServiceImpl:131,150-152`），且市场必须是 CN/CNY（`:104`）；台湾门店一律被挡。要零售定价先做多行业、多市场 |
| 下单走 `IndustryOrderPort.placeForStore`（`PREPAY`） | 改用 `IndustryStoreOrderPort.create` | `IndustryOrderPort` 员工建单只放 `POSTPAY`（`IndustryOrderServiceImpl:1409-1423`）、要求 `stock-authority=INVENTORY`（`:326`，.81 是 `PLATFORM`）、建的单 `admission_kind=LEGACY_FUNDED` 不能走通用门店收款（`StoreOrderGate:15-16`） |
| 零售放开四处 `FOOD`/`CART` 写死（任务 1.11） | 第二期 | 随试算一起；本期只需放开门店订单的行业白名单 |
| 完工调 `IndustryFulfillmentPort.fulfill` 记履约（任务 1.15） | 本期不做：美业门店单付清即 `COMPLETED`，服务完成事实留在行业库 | `IndustryFulfillmentPort` 只认 `FOOD`（`IndustryFulfillmentServiceImpl:1147-1170`）；若让单停在待履约，现金退款要求 `COMPLETED`（`StoreOrderSettlementServiceImpl:156`）会把「已付未做」的退款挡住。见 §3 第一行 |

## §0 对账一 · 需求 → 设计

需求矩阵只有功能条目，这里按本期范围补 AC（Given / When / Then）。

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | Given 工单有未结任务，When 前台送审结账（`mode=STORE_SALE`），Then 零售建一张 `caller=BEAUTY` 的门店销售单，每个任务绑定到它；同一请求键重放返回同一张单（BTY-H01、I01） | `ServiceSubmissionServiceImpl` 新分支 → `StoreSaleCheckout#place` → `IndustryStoreOrderPort.create`；`bty_service_submission.store_order_no`；`bty_trade_binding`（`admission_kind=STORE_SALE`） |
| AC2 | Given 某行单价不等于门店现价，When 建单，Then 零售拒绝，不建单（价格归零售） | `StoreOrderServiceImpl` 行业策略 `BEAUTY → 按门店价校验` |
| AC3 | Given 门店订单经通用收款收齐，When 收到 `STORE_ORDER_PAID`，Then 送审记录 `trade_state=PAID`，绑定的任务可以开工（BTY-I03、I04） | `BeautyStoreOrderEventConsumer` → `StoreSaleCheckout#onPaid` |
| AC4 | Given 付款事件丢了，When 技师开工，Then 开工先向零售查一次订单，已付则正常开工 | `ServiceTaskWorkflowServiceImpl#requireStartable` → `IndustryStoreOrderPort.get` |
| AC5 | Given 订单未付，When 技师开工，Then 拒绝，业务码 10409、明细 `TRADE_ORDER_UNPAID`（BTY-H02：合法付款后开工） | `requireStartable` |
| AC6 | Given 订单被取消，When 收到 `STORE_ORDER_CANCELLED`，Then 绑定它的未开工任务回到未结，可以再送审 | `StoreSaleCheckout#onCancelled`；任务 `binding_revision` 前进到无绑定的新版本 |
| AC7 | Given 已付未开工，When 全额退款（`STORE_ORDER_REFUNDED`，`full=true`），Then 未开工任务作废、资源释放；工单无剩余任务时预约取消、工单作废（BTY-N02） | `StoreSaleCheckout#onRefunded` → 现有作废与资源释放 |
| AC8 | Given 工单挂着门店订单，When 看账单，Then 每张订单显示应收、已收、状态（取自零售）；GET 不写库（BTY-I04） | `WorkOrderBillServiceImpl` 新分支 |
| AC9 | Given 建单调用结果未知，When 恢复任务或同键重送，Then 用同一 `clientOrderNo` 再调，零售送回原单，不重复建单（BTY-I05） | `StoreSaleCheckout#recover`；`BeautyStoreSaleRecoveryJob` |
| AC10 | Given V4 旧单（`MANUAL_OFFLINE`），When 它们收款、开工、退款，Then 仍走原链路直到结清，不受新链路影响。**2026-12-22 作废**：旧路已从插件删除，旧单开工回 `TRADE_ORDER_UNPAID`，见 §2「旧路退场」 | 开工闸门按绑定的 `admission_kind` 分流；宿主旧消费者对无准入行的单直接跳过（`ManualServiceAdmissionServiceImpl:709-715,741-746`） |
| AC11 | Given Pocket 结账，When 前台点结账，Then 只调一次 `service-submissions` 拿到门店订单号，再进通用收款页；不再调 `counter-quote/acceptances`、`/orders` | Pocket `RemoteBeauty.kt` |
| AC12 | Given 顾客已登录 H5，When 预约时选 `payTiming=ONLINE` 且预约确认，Then 美业建一张挂在该预约上的门店销售单（买家 = 顾客本人，门店价），预约详情可见应付与付款状态（C 端预约、BTY-I01） | `AppointmentServiceImpl` 建约提交后 → `StoreSaleCheckout#placeForAppointment`；送审行 `action=APPOINTMENT_PREPAY`、`appointment_no` |
| AC13 | Given 预约有未付的门店单，When 顾客点「去付款」，Then 拿到 near-pay 付款链接；同一请求键重放回同一条，新键换一组（旧的作废）（BTY-I02） | `POST /mp/x/beauty/appointments/{appointmentNo}/payments` → `StoreOrderCollectionPort.link` |
| AC14 | Given 顾客在链接上付清，When 收到 `STORE_ORDER_PAID`，Then 预约的送审行 `PAID`，H5 预约详情显示已付（BTY-I02、I05） | 同 AC3 的消费者；按 `store_order_no` 找到的是预约送审行 |
| AC15 | Given 预约挂着门店单，When 到店开单（前台或 H5 签到），Then 按预约项把任务绑到这张单，不需要柜台送审；已付即可开工，未付在柜台用通用收款收同一张单（BTY-H01、H02） | `ReceptionCoordinator` 开单提交后 → `StoreSaleCheckout#bindAppointmentOrder` |
| AC16 | Given 预约挂着未付的门店单，When 顾客改项目或取消、或爽约，Then 取消这张单（改项目的再按新项目建一张）；已付的预约 H5 不能取消或改项目，回 `APPOINTMENT_PAID_CONTACT_STORE`，由门店退款（退款事件按 AC7 收口） | `AppointmentChange`、取消、爽约 → `IndustryStoreOrderPort.cancel` |
| AC17 | Given 到店时实际项目与预约不同，When 开单绑定，Then 只绑对得上的预约项；新加的项目走柜台送审另建一张单；预约里没做的项目在账单标「已付未用」由前台退款 | `bindAppointmentOrder` 按 `appointment_item_no` 对行 |

**孤立项**：

- 没落点的 AC：无。
- 挂不上 AC 的设计：`beauty-channel` 的远程门店订单客户端（独立部署用）。目前没有环境用独立部署（餐饮文档 §8 已核），列为可后补，不进本期验收。

**不做（Out of Scope）**：后付（节点文档 §3.4，要零售核准未收款执行）；顾客线上下单走零售试算与 `IndustryOrderPort`（第二期，本期线上付用门店单的付款链接）；定金、违约扣款与爽约政策（BTY-F06，P4）；临客 H5 预约线上付（临客没有登录身份，只能到店付）；试算、券、改价；耗料预留（.81 `inventory.enabled=false`，旧链路的库存保留随执行授权一起不用，第二期按库存接口另设计）；完工记履约；退役宿主旧代码与旧表（任务 1.17，另开 ADR）。

## §1 现状与影响面

### 现有链路（代码核对，2026-12-21）

| 步 | 现在 | 证据 |
|---|---|---|
| 送审 | `POST /biz/x/beauty/work-order/service-submissions`，`mode=MANUAL_PREPARE` → `ManualServiceAdmissionPort.prepareCounter` 建 `ord_checkout_*` 柜台报价；订单未建时提交停在 `TO_SOURCE`（`AWAITING_CUSTOMER`） | `ServiceSubmissionServiceImpl:229,1228-1330` |
| 接受、下单 | Pocket 直接调宿主 `/biz/service-orders/counter-quote/acceptances`、`/orders`（网关别名 → `counter-quotes/{op}/*`） | `RemoteBeauty.kt:597,606`；`biz-noid-aliases.tsv:72-73` |
| 绑定 | Pocket 用同键同内容再送审一次；插件拉宿主 `source()`，人工准入 `ADMITTED` 后才写 `bty_trade_binding`，任务 `binding_revision 0→1` | `RemoteBeauty.kt:611`；`ServiceSourceBinding:111,182-476`；`BeautyMappers:699` |
| 收款 | 通用门店订单收款；收齐时宿主在结算事务里 `admitStoreOrderPaid` 写人工准入 | `StoreOrderSettlementServiceImpl:538-557`；`ManualServiceAdmissionServiceImpl:621-707` |
| 插件得知已付 | **没有推送**，只在读送审、读账单、重送时拉宿主 `source()` 刷新 `bty_source_observation` | `ServiceSourceObservation:887-996` |
| 开工 | 要求执行围栏 `PREP_SEEN`（`task-preparations` 在交易库建授权）；Pocket 不调准备，所以开工一律 10409 | `ServiceTaskWorkflowServiceImpl:280-288` |
| 完工、关单 | 只校验绑定数量，不看付款 | `BeautyMappers:~600-660,495` |

### 会被改到的

- 美业插件：送审（新增一个 `mode`）、开工闸门、账单、追踪；新增事件消费者与恢复任务。
- 零售：`StoreOrderServiceImpl` 的行业白名单与价格校验；`IndustryStoreOrderPort.CreateCommand` 加可选会员号。
- 行业库：`bty_service_submission` 加列、`bty_trade_binding` 放开一种 `admission_kind`。
- Pocket：结账流程。

### 明确不受影响的

- 预约、到店、开单、开工后的暂停、步骤、完工、关单逻辑（只换开工前的闸门）。
- 通用门店订单收款、退款、取消（零售侧一行不改）。
- 餐饮：`INDUSTRY_CALLERS` 里 `FOOD` 的行为不变；`CreateCommand` 加字段用兼容构造器。
- V4 旧单的整条链路（AC10）。

### 可直接复用

- `IndustryStoreOrderPort`（嵌入部署直调；独立部署有内部端点 `POST /internal/trade/store-orders`），同一门店同一 `clientOrderNo` 只建一张、再调送回原单（`StoreOrderServiceImpl:268`；并发由唯一键兜住，`:294`）。
- `ServiceProductFactsPort.Fact.priceMinor`：零售给的门店价（「Product owns service duration and price」）。
- `PayloadOutboxConsumer`：餐饮 `DiningPaidEventConsumer` 的做法（`handlerId` 稳定、`afterCommitOnly=true`、自带轮询兜底）。
- 事件载荷：`StoreOrderPaid(storeOrderNo, payGroupNo, caller, entityNo, storeNo, payAmount, payChannel)`、`StoreOrderCancelled(…, event, reason)`、`StoreOrderRefunded(…, refundNo, refundMinor, refundedMinorTotal, full)`（`OrderEvents.java:22-44`）。没有来源号，美业按 `storeOrderNo` 反查。

## §2 方案

### 契约变更

**端点**

| 端点 | 变更 |
|---|---|
| `POST /biz/x/beauty/work-order/service-submissions` | `source.mode` 新增 `STORE_SALE`：带 `counterCustomer`（会员或临客，同 `MANUAL_PREPARE`），不带 `payMode`、`lines`、`checkoutOperationNo`。响应 `ServiceSubmissionVO` 新增 `storeOrder{storeOrderNo, status, currency, totalMinor, paidMinor}`，`status=BOUND` 时即可去收款 |
| `GET /biz/x/beauty/service-submission` | 同上返回 `storeOrder`；对 `STORE_SALE` 只读本地与零售，不写库 |
| `GET /biz/x/beauty/work-order/bill` | `sources[]` 新增 `kind=STORE_SALE` 一类：`storeOrderNo`、`status`、`dueMinor`、`paidMinor`、`tradeState`；`complete` 的口径对它是「零售订单已付」 |
| `POST /biz/x/beauty/work-order/task-starts` | 对 `STORE_SALE` 绑定的任务：未付回 10409 + `TRADE_ORDER_UNPAID`（不再是 `EXECUTION_NOT_PREPARED`） |
| `POST /biz/x/beauty/work-order/task-preparations` | 对 `STORE_SALE` 绑定的任务回 409 `NOT_REQUIRED`；旧单不变 |
| `POST /mp/x/beauty/appointments` | 请求加 `payTiming`：`ONLINE` 或 `AT_STORE`（缺省 `AT_STORE`，即现在的行为）；`ONLINE` 要求已登录会员。响应加 `payment`（见下） |
| `GET /mp/x/beauty/appointments/{appointmentNo}`、`GET /mp/x/beauty/appointments` | 响应加 `payment{storeOrderNo, tradeState, currency, dueMinor, paidMinor}`；没有门店单时为 null |
| `POST /mp/x/beauty/appointment/payments`（新） | body `{appointmentNo}`；要 `Idempotency-Key`。没建单先建（同 AC12，幂等），再要付款链接；回 `{storeOrderNo, payUrl, expireAt}`。已付回 409 `ALREADY_PAID` |
| `POST /mp/x/beauty/appointments/{appointmentNo}/changes`、`/cancellations` | 挂着已付门店单时：改时间、改技师照常；改项目或取消回 409 `APPOINTMENT_PAID_CONTACT_STORE`。未付的按 AC16 取消旧单 |
| `GET /biz/x/beauty/appointments/{appointmentNo}`（Pocket 预约详情） | 同样带 `payment`，前台到店前就能看到是否已线上付 |

**SPI（`shop-base`）**

```java
// IndustryStoreOrderPort.CreateCommand：末尾加可选会员号；原 10 参构造器保留（餐饮不改）
record CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
        String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor,
        String memberNo) { … }
```

```java
// IndustryStoreOrderPort：加取消（未付的预约单在改项目、取消、爽约时用）；内部端点同步加 /cancel
View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason);

// 新 SPI StoreOrderCollectionPort（shop-base），宿主实现委托 shop-gateway 的 StoreOrderCollectionService
// （/biz/store-orders/collections 已在用的那一套：金额 = 应付减已收，有效期 ≤ 24 小时，同 requestKey 回同一条）
public interface StoreOrderCollectionPort {
    record LinkCommand(String entityNo, String storeNo, String operatorNo, String storeOrderNo,
            String requestKey, Integer expireMinutes) {}
    record Link(String storeOrderNo, String payOrderNo, String payUrl, java.time.OffsetDateTime expireAt) {}
    Link link(LinkCommand command);
}
```

H5 建单、取消、要链接都没有店员：`operatorNo` 记 `SYSTEM`，顾客身份记在订单买家（`memberNo`）上。

**库表（`n_industry`，无运行时迁移：改设计 DDL、测试夹具，出 .61 脚本由 root 执行）**

```sql
ALTER TABLE bty_service_submission
  ADD COLUMN store_order_no   varchar(32) NULL COMMENT '零售门店订单号（STORE_SALE 送审）',
  ADD COLUMN trade_state      varchar(16) NULL COMMENT 'PLACING|UNKNOWN|REJECTED|AWAITING_PAYMENT|CANCELLING|PAID|CANCELLED|REFUNDED',
  ADD COLUMN trade_paid_minor bigint      NULL COMMENT '零售已收（观察值，不是资金事实）',
  ADD COLUMN trade_observed_at datetime(3) NULL,
  ADD COLUMN appointment_no   varchar(32) NULL COMMENT '预约号（APPOINTMENT_PREPAY 送审，此时 work_order_no 为空）',
  ADD KEY idx_bty_service_submission_appointment (tenant_no, entity_no, appointment_no),
  ADD KEY idx_bty_service_submission_store_order (tenant_no, entity_no, store_order_no),
  ADD CONSTRAINT ck_bty_service_submission_trade CHECK (trade_state IS NULL OR trade_state IN
      ('PLACING','UNKNOWN','REJECTED','AWAITING_PAYMENT','CANCELLING','PAID','CANCELLED','REFUNDED'));
-- bty_trade_binding.ck_bty_trade_binding_manual_domain：加一支
--   admission_kind='STORE_SALE' AND source_revision IS NULL AND source_snapshot_hash IS NULL
--   AND manual_source_revision IS NULL AND manual_source_hash IS NULL
```

送审行的 `action` 新增 `APPOINTMENT_PREPAY`（一个预约最多一行未取消的）。状态取值走枚举常量（`BtyServiceSubmission.TradeState`、`Action`），代码与注解 SQL 不写字面量。

**权限码、配置**：无新增。**i18n**：见评审修订 R15。`TRADE_ORDER_UNPAID`、`NOT_REQUIRED` 是 10409 的明细串，与现有 `EXECUTION_NOT_PREPARED` 同一用法。

### 旧路退场（2026-12-22，`TDD-美业与零售隔离.md` 任务 A）

插件里只剩零售门店订单一条路。下面以本节为准，前文「旧单不变」「按 `admission_kind` 分流」的说法作废。

**删除的端点**

| 端点 | 说明 |
|---|---|
| `POST /biz/x/beauty/work-order/task-preparations` | 开工不再需要准备 |
| `POST /biz/x/beauty/service-submission/recovery-requests` | 门店订单由 `beauty-store-sale-recovery` 任务自动补齐 |
| 内部 `ServiceExecutionSourceInternalApi`（两个动作）、`/internal/beauty/task-preparations/prepare`、`/internal/beauty/reception/requestSubmissionRecovery`、`/internal/beauty/reception/recoverPending` | 只服务旧路；任务 `beauty-service-execution-recovery` 一并删除 |

**出入参变化**

| 端点 | 变化 |
|---|---|
| `POST …/work-order/service-submissions` | `source.mode` 只收 `STORE_SALE`，`counterCustomer` 必填；`activityChoices`、`lines` 可以不带，带了必须为空。`customerRef`、`payMode`、`couponNo`、`remark`、`checkoutOperationNo`、`subOrderNo`、`sourceRevision`、`sourceHash` 不再接受 |
| `GET …/service-submission` 及上一条的响应 | 去掉 `checkoutOperationNo`、`quote`、`orderNo`、`subOrderNo`、`source`、`counterQuote`；交易信息只看 `storeOrder` |
| `GET …/work-order/bill` | 来源去掉 `receipts`、`observation`、`manualReceipt`、`manualDeclaredMinor`；币别合计去掉 `manualDeclaredMinor`、`manualRefundedMinor` |
| `GET …/operation`、`POST …/operation/recoveries` | 响应去掉 `taskPreparation`；不再处理开工准备与旧送审 |
| `POST …/work-order/task-starts` | 任务当前绑定不是已付的门店订单，一律 10409 + `TRADE_ORDER_UNPAID`；`EXECUTION_NOT_PREPARED` 不再出现 |

Pocket 分支 `origin/beauty-store-sale-checkout` 已核对：没有调用被删的端点，送审请求体与上表相容，读到的已删字段都按可空处理。

**旧单（`MANUAL_OFFLINE`、`LEGACY_FUNDED` 绑定）在新代码里的样子**：账单不列它为来源，标 `SOURCE_INCOMPLETE`、合计不给数；送审详情回 404；开工回 `TRADE_ORDER_UNPAID`，也不能重新送审，只能作废。换包前要核一次库里有没有未结旧单。

**停用、不删的表和列**（V1/V2 不改；列都可空，新行不写）

| 对象 | 内容 |
|---|---|
| 表 | `bty_source_observation`、`bty_service_execution_fence`、`bty_service_execution_stock_intent` |
| `bty_trade_binding` | `source_revision`、`source_snapshot_hash`、`customer_kind`、`guest_no`、`identity_revision`、`buyer_no`、`manual_source_revision`、`manual_source_hash` |
| `bty_source_allocation_guard` | `source_revision`、`source_hash`、`customer_kind`、`guest_no`、`identity_revision`、`buyer_no`、`manual_source_revision`、`manual_source_hash` |
| `bty_service_submission` | `next_retry_at` |

启动列校验不再要求这三张表，有没有都能启动（`BeautySchemaMigrationIT#retiredCheckoutTablesAreNotRequired`）。插件能引用哪些零售端口由 `BeautyArchitectureTest` 的类名白名单守住。

开工时先向零售查付款，再核一次本人关联（原来顺序相反，查询期间解除关联仍能开工；`ServiceTaskWorkflowIT#currentLinkIsRepeatedAfterAskingRetail`）。

验证（2026-12-22，本机 MySQL）：插件单测 254 条全过；IT 270 条，只剩既有失败 `BeautyStandaloneEndToEndIT`（基线同因：缺 `SqlSessionFactory`）。宿主测试没有跑。

### 评审修订（2026-12-21，独立审查 15 条，以本节为准）

下面各条覆盖后文规则、模块表、实施顺序里与之冲突的写法。

| # | 问题 | 修订 |
|---|---|---|
| R1 | `bty_trade_binding.guard_no` 非空、指向 `bty_source_allocation_guard`，其约束只放行 `LEGACY_FUNDED`/`MANUAL_OFFLINE`（06-n_industry.sql:1002,~1118） | 仲裁表约束同样加 `STORE_SALE` 一支；规则 3 的事务 2 每行先建或锁仲裁行（`source_qty` = 行数量），再插绑定 |
| R2 | H5 身份是 userNo，`memberNo` 经 `posMembers.requireUser` 换号，非会员 NOT_FOUND（StoreOrderServiceImpl:489-490） | `CreateCommand` 改加两个可空字段：`memberNo`（柜台）与 `buyerUserNo`（H5，直接写买家 userNo），二选一 |
| R3 | `checkout-h5` 是 near-pay 收银台，无顾客登录、有首屏体积闸门 | **S12 挂起**：预约页放哪个 H5、怎么登录待用户定；后端 S10/S11 照做，端点先由测试与 Pocket 预约详情验证 |
| R4 | 付款链接把 `SecurityUtils.currentUserNo()` 当操作员传 near-pay，mp 请求里是顾客号、任务里为 null（RemoteBizPaymentAppService:165,356） | `StoreOrderCollectionPort.link` 照立牌收款 `collectStandee`（:178）走不带操作员的变体；`LinkCommand` 去掉 `operatorNo` |
| R5 | 行业单查不到 SKU 时按行业给的品名收（StoreOrderServiceImpl:396-405）可绕过价格校验；美业取价走 `bookingSnapshot`，零售比价走 `flashOffers`，闪购时不一致 | 策略表「门店价」的行业：查不到 SKU 直接拒；比价用与 `ServiceProductFactsPort` 同源的 `bookingSnapshot` |
| R6 | 推到「无绑定的空版本」现有 `switchBindingRevision` 做不到（要求合计 = qty）；另有 4 处把 `binding_revision==0` 当未结（WorkOrderQuery:207、WorkOrderBillServiceImpl:174、ServiceSourceBinding:363、ServiceSubmissionServiceImpl:1563） | 新 mapper `advanceToEmptyBinding`；「当前版本没有绑定行」封成一个 helper（`TaskBindingState.unbound(task)`），五处统一改用，加约束测试守住（放在 S2，C 组不再抢文件） |
| R7 | 送审行 NOT NULL 列、旧恢复 `selectDueForUpdate` 不按 action 过滤、重叠检查看不到 PLACING、预约改项目重建撞唯一键 | 新行：`action` = `STORE_SALE` / `APPOINTMENT_PREPAY`；`status=BOUND`（交易进度只看 `trade_state`）；`next_retry_at` 为空；`frozen_command` schemaVersion=4；旧恢复只扫旧 action；重叠检查把 `trade_state ∈ {PLACING, UNKNOWN, AWAITING_PAYMENT, PAID}` 的同工单行算进去；预约行的请求键带「代次」 |
| R8 | 零售确定性拒绝（价格不符、停业）被记 UNKNOWN，恢复无限重试 | `trade_state` 加 `REJECTED` 终态与 `failure_code`；只有超时、5xx、连接失败记 `UNKNOWN`。被拒的送审行不绑定，任务保持未结 |
| R9 | 开工 `start` 在 `industryTx` 内持 FOR UPDATE（ServiceTaskWorkflowServiceImpl:196-227），规则 5 在里面调零售 | 事务外先 `refresh` 一次，事务内只核 `trade_state` |
| R10 | 未付单取消在收款尝试进行中会被拒（StoreOrderServiceImpl:796-812） | H5 改项目、取消回 409 `PAYMENT_IN_PROGRESS` 稍后再试；爽约与恢复任务遇此把 `trade_state` 记 `CANCELLING`，恢复任务下一轮再取消 |
| R11 | 12-10 用户定建库只认模块 Flyway；美业表没有迁移 | 新增 **S2a 美业 Flyway 基线**：照餐饮 `FoodSchemaValidator`（独立历史表 `fnb_flyway_history`、`db/industry/food`）建 `bty_flyway_history`、`db/industry/beauty/V1__beauty_baseline.sql`（现有 bty_*/rsv_* 设计 DDL）+ `V2__store_sale.sql`（本期增量）；已有库用 baseline 1 再迁 V2。.61 应用账号无 DDL 权限，V2 仍由 root 执行（S8，批准后） |
| R12 | 按预约开单在 `WorkOrderCoordinator#openFromAppointment`（:94），不在 `ReceptionCoordinator` | S11 改 `WorkOrderCoordinator` |
| R13 | Pocket 读 `currencies[].manualDeclaredMinor`、`sources[0].manualReceipt`（RemoteBeauty.kt:626-639）；已付预约到店仍无条件送审 | 账单对 `STORE_SALE` 来源给 `storeOrder{…}` 与 `currencies[].netReceivedMinor`，Pocket 改读它们（S7 依赖 S6）；S11 后补 Pocket：工单任务已结则不送审，直接看应收 |
| R14 | 新美业单不是 `beautyCounter`，会发 `OrderPaid`/`SubOrderPaid`/`SubOrderRefunded`，被通知与报表消费 | §1 影响面写明；这是期望行为（美业收入进零售报表），S1 加一条测试确认事件照发 |
| R15 | 小出入 | `SubmitServicesReq` 给 `STORE_SALE` 单开一支，`lines` 传 `[]`；SchemaCheck 是 6 列；TWD 付款链接金额须整元（StoreOrderCollectionService:184，门店价本来是整元）；`ALREADY_PAID`、`APPOINTMENT_PAID_CONTACT_STORE`、`PAYMENT_IN_PROGRESS`、`TRADE_ORDER_UNPAID` 要三语文案（**i18n 有新增**）；新 mp 端点同步 `beauty-api-design.json` 与 `BeautyBm04AssemblyTest` 的接口数 |

**修订后的实施分组**（文件互不重叠的才并行）：

| 波次 | 组 | 步 | 文件范围 |
|---|---|---|---|
| 1 | A 零售 | S1 + S9（含 R2、R4、R5、R14） | shop-base `spi/trade/*`；shop-core `StoreOrderServiceImpl`、`StoreOrderSettlementServiceImpl`、`IndustryStoreOrderPortImpl`；shop-app 内部端点；shop-gateway `paybridge` |
| 1 | B1 美业库表 | S2a + S2（含 R1、R6 helper、R7 列与 action） | `db/industry/beauty/*`、beauty 实体、Mapper、SchemaCheck、设计 DDL、测试夹具 |
| 2 | B2 送审建单 | S3（`StoreSaleCheckout` 全部方法签名与 `place`/`refresh`/`recover`、`ServiceSourceBinding`、`ServiceSubmissionServiceImpl`、DTO） | 依赖 A、B1 |
| 3 | C1 / C2 / C3 | S4 事件与恢复；S5 开工闸门；S6 账单与查询 | 三路并行，文件不重叠 |
| 3 | D Pocket 柜台 | S7（另一仓库），依赖 S3、S6 的契约 | `../pocket` |
| 4 | E 预约 | S10 → S11 → Pocket 到店补丁 | 串行 |
| — | 挂起 | S12 H5 页面（R3）；S8 .61 执行（批准后） | |

### 流程图

主流程（预约到店 → 送审建单 → 通用收款 → 已付 → 开工到关单）。蓝 = 美业本期新增或改，琥珀 = 零售行业策略表改动，灰 = 已有：

![美业柜台先付改走零售门店订单主流程](./diagrams/beauty-store-sale-main-flow.svg)

送审行 `trade_state` 的前进、取消与退款时行业库做什么、谁推动状态（事件、开工按需查、恢复任务）：

![送审行交易状态逆向与恢复](./diagrams/beauty-store-sale-trade-state.svg)

H5 顾客预约（选线上付）：预约即建单 → 付款链接 → 到店开单直接绑定。预约送审行的状态与逆向同上图：

![美业H5预约线上付流程](./diagrams/beauty-store-sale-h5-booking.svg)

改下面的关键规则时同步改这三张图。

### 关键规则

1. **一次送审 = 一张门店订单**。`clientOrderNo` 与 `idempotencyKey` 都用送审号 `BTSU…`，所以同键重送、恢复任务重调都拿回同一张单。
2. **行**：按 SKU 合并任务，每行 `Line(sourceBatchNo=clientLineRef「BTSL…」, skuNo, name, quantity, amountMinor=门店价×数量)`；门店价取 `ServiceProductFactsPort`。`fulfillment=STORE_VERIFY`，`discountMinor=0`，币种取门店所在市场（与零售收银同源）。零售对 `BEAUTY` 的行按门店现价校验，对不上就拒。
3. **事务**：先在行业库事务里锁工单与任务、写送审行（`trade_state=PLACING`）；**事务外**调零售建单；再开行业库事务写 `store_order_no`、`trade_state=AWAITING_PAYMENT`（零售回的若已付则 `PAID`）、插 `bty_trade_binding`（`admission_kind=STORE_SALE`、`source_kind=STORE_ORDER`、`source_no=门店订单号`、`source_line_ref=clientLineRef`）并把任务 `binding_revision` 从 0 推到 1。调用异常或超时则 `trade_state=UNKNOWN`，等恢复。
4. **付款结果**：消费者只认 `caller=BEAUTY`，按 `store_order_no` 找送审行，找不到（旧单）直接忽略。只前进不后退：`AWAITING_PAYMENT→PAID→REFUNDED`，`AWAITING_PAYMENT→CANCELLED`；重复事件幂等。
5. **开工闸门**：任务当前绑定是 `STORE_SALE` → 送审行 `trade_state=PAID` 才放行；不是 `PAID` 先调一次 `IndustryStoreOrderPort.get` 刷新再判。绑定是旧的 `MANUAL_OFFLINE` → 走原 `requirePrepared`。
6. **取消**：绑定该单、未开工的任务把 `binding_revision` 推到一个没有绑定行的新版本（视为未结），可再送审；`firstBinding()` 的条件从 `binding_revision==0` 放宽为「当前版本没有绑定行」。
7. **全额退款**：未开工任务作废，同时释放该预约项目的占用（全部作废、从没开过工则占用整单释放、预约取消、工单 `OPEN → VOIDED`；预约因占用不能释放而保持原状时，工单也不动）；其余任务都已完工的，工单随即服务完成；已开工的任务不动（部分退款、已做部分归售后，第二期）。
8. **兜底**：`BeautyStoreSaleRecoveryJob` 扫 `trade_state ∈ {PLACING, UNKNOWN}` 超过 30 秒、以及 `AWAITING_PAYMENT` 超过 5 分钟的送审行，按规则 1 重调或 `get` 刷新。

H5 预约（规则 1–8 照用，以下是补充）：

9. **预约即建单**：`payTiming=ONLINE` 的建约事务提交后，事务外写预约送审行（`action=APPOINTMENT_PREPAY`、`appointment_no`、`work_order_no` 为空）并按规则 1、3 建单；建单失败不回滚预约（预约已占资源），送审行留 `UNKNOWN` 等恢复，H5「去付款」也会补建。**按预约项出行**（不按 SKU 合并）：`sourceBatchNo` = 「BTAP」+ 预约项号摘要，这样到店能按 `appointment_item_no` 对上。
10. **付款链接**：`POST …/appointment/payments` 先确保有单，再调 `StoreOrderCollectionPort.link`（`requestKey` = 顾客 + 预约 + 请求键的摘要，有效期 30 分钟）；零售那边同一订单同一时刻只有一笔收款尝试（ADR-071），顾客与柜台不会双收。
11. **到店绑定**：开单事务提交后，若预约有未取消的预约送审行，按 `appointment_item_no` 把新任务绑到它（`bty_trade_binding`，`binding_revision 0→1`），送审行补记 `work_order_no`；对不上的任务保持未结、走柜台送审（规则 1）。已付即可开工；未付的柜台直接对这张单用通用收款。
12. **预约逆向**：未付时改项目、取消、爽约 → `IndustryStoreOrderPort.cancel`，`CANCELLED`（改项目的按规则 9 再建一张）；已付时 H5 改项目、取消回 `APPOINTMENT_PAID_CONTACT_STORE`，门店在 Pocket 退款，`STORE_ORDER_REFUNDED`（`full=true`）且还没到店 → 取消预约、释放资源。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-base/.../spi/trade/IndustryStoreOrderPort.java` | `CreateCommand` 加 `memberNo`，保留旧构造器 |
| 修改 | `backend/shop-core/.../trade/port/IndustryStoreOrderPortImpl.java` | 把 `memberNo` 传给 `StoreOrderService.CreateCmd` |
| 修改 | `backend/shop-core/.../trade/service/impl/StoreOrderServiceImpl.java` | `INDUSTRY_CALLERS` 改成行业策略表「行业 → 允许的履约方式、定价方式、付清即交付」：`FOOD → {DINE_IN}, 行业报价, 是`；`BEAUTY → {STORE_VERIFY}, 门店价, 是`。价格校验（`:413`）对「门店价」的行业照零售规则执行 |
| 修改 | `backend/shop-core/.../trade/service/impl/StoreOrderSettlementServiceImpl.java` | `deliveredAtCheckout`（`:617`，现在只看 fulfillment 为空或 `DINE_IN`）改为查同一张策略表；零售与餐饮结果不变 |
| 新增 | `backend/shop-core/src/test/.../StoreOrderServiceImplIndustryCallerTest.java` | AC2；`FOOD` 行为不变 |
| 修改 | `beauty-api/.../dto/SubmitServicesReq.java`、`ServiceSubmissionVO.java`、`WorkOrderBillVO.java` | 新 `mode`、`storeOrder`、账单来源 |
| 新增 | `beauty-core/.../service/impl/StoreSaleCheckout.java` | 建单、回写、恢复、`onPaid/onCancelled/onRefunded`（规则 1–8） |
| 修改 | `beauty-core/.../service/impl/ServiceSubmissionServiceImpl.java` | `STORE_SALE` 分支交给 `StoreSaleCheckout`；`getSubmission` 对它只读 |
| 修改 | `beauty-core/.../service/impl/ServiceSourceBinding.java` | 新增 `bindStoreSale`（规则 3 的第二个事务）；`firstBinding` 条件按规则 6 放宽 |
| 修改 | `beauty-core/.../service/impl/ServiceTaskWorkflowServiceImpl.java` | `requirePrepared` 换成按绑定种类分流的 `requireStartable`（规则 5） |
| 修改 | `beauty-core/.../service/impl/ServiceTaskPreparationServiceImpl.java` | `STORE_SALE` 绑定回 `NOT_REQUIRED` |
| 修改 | `beauty-core/.../service/impl/WorkOrderBillServiceImpl.java` | `STORE_SALE` 来源读 `IndustryStoreOrderPort.get`；不写观察表 |
| 修改 | `beauty-core/.../mapper/BeautyMappers.java` | 送审行交易列的读写、按门店订单号查；绑定插入带 `STORE_SALE` |
| 修改 | `beauty-core/.../entity/BtyServiceSubmission.java` | 新列与 `TradeState` 常量 |
| 新增 | `beauty-core/.../job/BeautyStoreOrderEventConsumer.java` | `handlerId=beauty-store-sale`，`afterCommitOnly=true`，三个事件 |
| 新增 | `beauty-core/.../job/BeautyStoreSaleRecoveryJob.java` | 规则 8 |
| 修改 | `beauty-core/.../config/BeautyIndustrySchemaCheck.java` | 启动校验加送审行四个新列 |
| 修改 | `beauty-core/.../config/*Configuration.java` | 装配 `IndustryStoreOrderPort`、消费者、恢复任务 |
| 新增（可后补） | `beauty-channel/.../port/RemoteIndustryStoreOrderPort.java` | 独立部署经 `/internal/trade/store-orders`，照 `food-channel` 的 `CoreIndustryStoreOrderPortImpl` |
| 修改 | `docs/technical/design/schema/ddl/06-n_industry.sql`；`beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql` | 上面的 DDL |
| 新增 | `deploy/ume/beauty-store-sale/01-submission-store-order.sql`、`README.md` | .61 执行脚本；执行前备份并核对有 INSERT 行，**用户批准后由 root 执行** |
| 新增 | `beauty-core/src/test/.../StoreSaleCheckoutIT.java`、`ServiceTaskStartGateIT.java`、`BeautyStoreOrderEventConsumerTest.java` | §5 |
| 修改 | Pocket `feature/beauty/.../RemoteBeauty.kt`（另一仓库） | 结账：`service-submissions(mode=STORE_SALE)` → 通用收款；删接受、下单、重送三步 |
| 修改 | `backend/shop-base/.../spi/trade/IndustryStoreOrderPort.java`、`IndustryStoreOrderInternalApi.java`；`shop-core/.../IndustryStoreOrderPortImpl.java`；`shop-app/.../InternalIndustryStoreOrderEndpoint.java` | 加 `cancel`（委托 `StoreOrderService` 现有取消） |
| 新增 | `backend/shop-base/.../spi/trade/StoreOrderCollectionPort.java`；`shop-gateway/.../paybridge/StoreOrderCollectionPortImpl.java` | 付款链接，委托 `StoreOrderCollectionService#collection(presentAs=LINK)` |
| 修改 | `beauty-web/.../api/mp/MpAppointmentController.java`；`beauty-api/.../dto/*Appointment*` | `payTiming`、`payment`、新端点 `/appointment/payments` |
| 修改 | `beauty-core/.../service/impl/AppointmentServiceImpl.java`、`AppointmentChange.java` | 建约后建单（规则 9）、改约与取消的逆向（规则 12） |
| 修改 | `beauty-core/.../service/impl/ReceptionCoordinator.java` | 开单提交后调 `StoreSaleCheckout#bindAppointmentOrder`（规则 11） |
| 修改 | `checkout-h5/src/*`（美业预约页） | 预约选付款时点、预约详情显示应付与状态、「去付款」跳 near-pay 收银台；回到页面按预约详情刷新 |

### 关键接口

```java
/** 美业插件内：一次送审对应一张零售门店销售单。调零售都在事务外。 */
final class StoreSaleCheckout {
    ServiceSubmissionVO place(SubmissionContext ctx, List<FrozenTask> tasks, CounterCustomer customer);
    boolean recover(String entityNo, String submissionNo);          // PLACING / UNKNOWN / AWAITING_PAYMENT
    void onPaid(String entityNo, String storeOrderNo);
    void onCancelled(String entityNo, String storeOrderNo);
    void onRefunded(String entityNo, String storeOrderNo, boolean full);
    TradeState refresh(String entityNo, String storeNo, String storeOrderNo);  // 开工闸门用
    // H5 预约
    PaymentVO placeForAppointment(String entityNo, String storeNo, String appointmentNo, String memberNo);   // 规则 9，幂等
    PaymentLinkVO link(String entityNo, String storeNo, String appointmentNo, String memberNo, String key);  // 规则 10
    void bindAppointmentOrder(String entityNo, String storeNo, String workOrderNo);                         // 规则 11
    void reverseAppointment(String entityNo, String storeNo, String appointmentNo, String reason);           // 规则 12
}
```

### 实施顺序（每步先写测试）

| 步 | 内容 | 验收 |
|---|---|---|
| S1 | 零售：`CreateCommand.memberNo`、行业策略表加 `BEAUTY`（门店价校验、付清即交付） | `StoreOrderServiceImplIndustryCallerTest`；餐饮相关测试不变绿 |
| S2 | 行业库 DDL（设计 DDL + 测试夹具）、实体与 Mapper | 美业 `*IT` 建库通过 |
| S3 | `StoreSaleCheckout#place` + `bindStoreSale` + 送审新分支 | AC1、AC9 |
| S4 | 事件消费者与恢复任务 | AC3、AC6、AC7 |
| S5 | 开工闸门分流、准备端点对新单回 `NOT_REQUIRED` | AC4、AC5、AC10 |
| S6 | 账单、追踪 | AC8 |
| S7 | Pocket 结账流程 | AC11（模拟器走真实界面） |
| S8 | .61 脚本（批准后执行）、发 .81、主链路回归 | 任务清单 1.8、1.9 |
| S9 | 零售：`IndustryStoreOrderPort.cancel`、`StoreOrderCollectionPort` | 端口测试；`/biz/store-orders/collections` 行为不变 |
| S10 | H5 预约建单、付款链接、预约逆向（规则 9、10、12） | AC12、AC13、AC14、AC16 |
| S11 | 到店绑定预约单（规则 11） | AC15、AC17 |
| S12 | `checkout-h5` 美业预约页 | H5 走真实界面：预约 → 付款 → 前台到店开单 → 技师开工 |

S1 与 S2 互不依赖；S3 依赖两者；S4–S6 依赖 S3，彼此独立；S7 依赖 S3。H5 预约 S9 可与 S1 并行，S10 依赖 S3、S9，S11 依赖 S10，S12 依赖 S10。柜台主链（S1–S8）先上线不等 H5。

## §3 选型

| 问题 | 方案 | 结论 |
|---|---|---|
| 美业门店单付清后的状态 | A：付清即 `COMPLETED`（同柜台零售） | ✅ 通用收款、现金退款、取消都按零售现有规则走；服务进度看美业工单 |
| | B：`STORE_VERIFY` 默认去向待履约（`OrderMachine#paidTarget`），关单时调 `FulfillmentQueryPort.complete` 收口 | ❌ 现金退款要求 `COMPLETED`（`StoreOrderSettlementServiceImpl:156`），「已付未做」退不了；要改零售退款规则，放第二期与履约一起做 |
| 建单接口 | A：`IndustryOrderPort.placeForStore`（按来源取价） | ❌ 员工只放 `POSTPAY`；要求 `stock-authority=INVENTORY`；建的单不能走通用门店收款；还要先做零售试算 |
| | B：`IndustryStoreOrderPort.create`（门店销售单） | ✅ 能直接走通用收款、退款、取消；零售只改白名单与价格校验。价格由零售门店价校验，不由美业定 |
| | C：继续用宿主 `counter-quotes` | ❌ 与 12-21 用户定的方向相反 |
| 付款结果记在哪 | A：复用 `bty_source_observation` | ❌ 该表的约束绑死 `LEGACY_FUNDED`/`MANUAL_OFFLINE` 两种语义（`ck_bty_manual_*`），改约束会牵动旧链路 |
| | B：新建一张「工单 ↔ 门店订单」表 | ❌ 与送审记录一一对应，是同一业务概念的重复建模 |
| | C：`bty_service_submission` 加列 | ✅ 一次送审就是一张订单；旧链路的观察表、分配表随第二期退役 |
| H5 线上付怎么付 | A：顾客端下单 `IndustryOrderPort.place`（PREPAY）+ `/mp/order/{orderNo}/pay` | ❌ 同建单接口 A 的问题，且顾客端下单只认 `FOOD`（`IndustryOrderServiceImpl:1449-1472`） |
| | B：美业建门店销售单 + 零售付款链接（`/biz/store-orders/collections` 那一套，ADR-071） | ✅ 与柜台同一种单、同一套收款尝试与互斥；顾客在 near-pay 收银台付，结果照样发 `STORE_ORDER_PAID` |
| 预约单挂在哪 | A：`bty_appointment` 加订单列（表里已有未用的 `deposit_status`） | ❌ 「一次送审 = 一张单」是同一概念，挂两处要两套恢复与逆向；`deposit_status` 是定金（P4）的语义 |
| | B：预约送审行（`action=APPOINTMENT_PREPAY`、`appointment_no`） | ✅ 规则 1–8 原样复用，到店只是补 `work_order_no` 与绑定 |
| 开工怎么知道已付 | A：只靠事件 | ❌ 消费者是提交后通知型，丢一次可以接受，不能单独做闸门 |
| | B：事件 + 开工时按需查一次 + 恢复任务 | ✅ 正常路径不多一次调用；事件丢了也不挡开工 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 美业门店单付清即 `COMPLETED`，订单页显示「已完成」而服务还没做 | 订单状态与服务进度不一致；订单完成事件（评价、结算计时）提前 | 本期接受（§3 第一行）：服务进度看美业工单。第二期按方案 B 做：待履约 + 关单收口 + 零售现金退款放宽 |
| 已付已开工后全额退款 | 已做的服务被退钱，美业只作废未开工任务 | 已开工部分不自动处理，账单标出；售后（N53）第二期 |
| 门店价变动发生在送审与建单之间 | 零售拒绝建单 | 送审回 `PRICE_CHANGED`，前台重送即可 |
| 建单成功、回写行业库前进程中断 | 订单在零售、任务未绑定 | 送审行已是 `PLACING`；恢复任务用同一 `clientOrderNo` 取回原单再绑定（AC9） |
| V4 旧单与新单并存 | 两套开工闸门 | 2026-12-22 旧路已删，不再并存；换包前核对有没有未结旧单 |
| H5 预约选线上付却一直不付 | 订单挂着 `WAIT_PAY`，资源照占 | **不自动取消**（12-21 用户定）：到店在柜台收同一张单；爽约时按规则 12 取消订单。付款链接过期后顾客可再点「去付款」换新链接 |
| 已付预约顾客想取消 | H5 不能自助退 | 回 `APPOINTMENT_PAID_CONTACT_STORE`，由门店退款；自助退与违约扣款属 BTY-F06（P4） |
| 链接付款与柜台收款同时发生 | 双收 | 零售收款尝试同单互斥（ADR-071 决策 2） |
| .61 DDL 需要 root | 不执行则新代码写不进去 | S8 出脚本、备份、批准后执行；`BeautyIndustrySchemaCheck` 启动时校验新列 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `StoreSaleCheckoutIT#submitCreatesOneStoreOrderAndBindsEveryTask`、`#sameKeyReturnsSameStoreOrder` | |
| AC2 | `StoreOrderServiceImplIndustryCallerTest#beautyLineMustMatchStorePrice`、`#beautyPaidInFullCompletes`、`#foodUnchanged` | |
| AC3 | `BeautyStoreOrderEventConsumerTest#paidMarksSubmissionPaid`、`#ignoresUnknownStoreOrder` | |
| AC4 | `ServiceTaskStartGateIT#startRefreshesFromRetailWhenEventLost` | |
| AC5 | `ServiceTaskStartGateIT#unpaidStoreSaleRejectedWithTradeOrderUnpaid` | |
| AC6 | `StoreSaleCheckoutIT#cancelledOrderReturnsTasksToUnbound` | |
| AC7 | `StoreSaleCheckoutIT#fullRefundVoidsUnstartedTasksAndReleasesResources` | |
| AC8 | `WorkOrderBillServiceImplTest#storeSaleSourceReadsRetailWithoutWriting` | |
| AC9 | `StoreSaleCheckoutIT#unknownPlacementRecoversSameOrder` | |
| AC10（已作废，见 §2「旧路退场」） | `ServiceTaskStartGateIT#taskWithoutStoreOrderNeverStarts`、`StoreSaleBillIT#legacyBindingKeepsTheBillIncomplete` | |
| AC11 | Pocket 模拟器：送审 → 通用收款 → 技师开工，截图与请求日志 | |
| AC12 | `StoreSaleCheckoutIT#onlineAppointmentCreatesStoreOrderForBuyer`、`#placementFailureKeepsAppointment` | |
| AC13 | `StoreSaleCheckoutIT#paymentLinkReplaysSameKey`、`StoreOrderCollectionPortImplTest#delegatesToCollectionService` | |
| AC14 | `BeautyStoreOrderEventConsumerTest#paidMarksAppointmentSubmissionPaid` | |
| AC15 | `StoreSaleCheckoutIT#arrivalBindsTasksToAppointmentOrder`、`ServiceTaskStartGateIT#paidAppointmentOrderStartsWithoutCounterCheckout` | |
| AC16 | `StoreSaleCheckoutIT#unpaidAppointmentCancelCancelsOrder`、`#paidAppointmentCancelRejected`、`#refundBeforeArrivalCancelsAppointment` | |
| AC17 | `StoreSaleCheckoutIT#arrivalBindsOnlyMatchingItems` | |
| H5 | `checkout-h5` 真实界面：预约选线上付 → near-pay 测试付款 → 预约详情已付 → Pocket 到店开单 → 技师开工 | |

## §6 对账二 · 设计 → 实现

分组并行实现，各组在独立工作树提交后合入 v2（Pocket 分支只在本地，未合并、未推送）：

| 步 | 提交 | 与设计的出入（已按实现为准） |
|---|---|---|
| S1 + S9 零售 | `56caccb40` | 买家 userNo 放在 `StoreOrderService.Source.buyerUserNo`（不改 `CreateCmd` 几十处调用点）；策略表为 `trade/order/StoreOrderIndustryPolicy`，退款还库存（`restoresCoreStock`）也改查它——美业单建单不锁库存，全额退款不再「还」；门店价行业不收手输金额行；付款链接走 `StoreOrderCollectionService#unattendedLink`，近付操作员为空、收款尝试发起人记 `SYSTEM`；比价不符回现有 `PRICE_CHANGED`（20002） |
| S2a + S2 库表 | `83cbd2be5` | 迁移入口 `BeautySchemaCheck`（`bty_flyway_history`、`db/industry/beauty`、`shop.beauty.migration.mode`）；没有历史表的库在 validate 模式只核列并告警；基线不含三张餐饮美业共用的 `ind_*` 表；`STORE_SALE` 约束还要求 `source_kind='STORE_ORDER'`、顾客四列为空；`TradeState.ACTIVE` 含 `CANCELLING` |
| S3 送审建单 | `5ec7e6bad` | `place` 拆成 `accept`（事务 1 内）+ `place(row, actor)`（事务外建单 + 事务 2）；事务 2 的绑定写在 `StoreSaleCheckout`，没有新增 `ServiceSourceBinding#bindStoreSale`；零售已建单但本地绑不上（任务被作废、工单已关）时调 `cancel`；冻结命令 v4 是独立的 `Frozen` 记录 |
| S4 事件与恢复 | `0ab400207` | `onPaid` 多一个 `paidMinor`（取事件载荷，不回查）；插件没有现成的「作废任务」与「到店后取消预约」入口，新增 `ServiceTaskMapper.voidUnstarted`，预约取消照 `AppointmentCoordinator` 写法（不写 `CANCEL` 修订）；恢复任务 `beauty-store-sale-recovery` 每 30 秒、每轮 100 行 |
| S5 开工闸门 | `b9eea0c6c` | 「任务当前绑定是不是 STORE_SALE」收在 `TaskTradeAdmission` 一处；事务内读送审行不加锁（避免与退款链反向锁序）；零售查询出错交框架层，不当作未付 |
| S6 账单与追踪 | `f78a9d60e` | 来源用平铺字段（`kind`、`storeOrderNo`、`status`、`paidMinor`、`tradeState`、`unusedLines[]{sourceLineNo,qty}`），不嵌套 `storeOrder{}`；新阻断原因 `SOURCE_UNPAID`；`financialVerification=RETAIL_STORE_ORDER`；全额退款的来源算完整（沿用旧来源「退完即完整」）；「已付未用」只有行号与数量（零售 `View` 不带行金额） |
| S10 + S11 H5 预约与到店绑定 | `99e00c47e` | 新端点记在 `beauty-api-design.json` 的 `implementationEndpoints`（`modules` 有基线断言）；网关按 `/mp/x/beauty` 前缀转发，无需改；到店绑定先按预约项号、再按同 SKU 兜底（改约会重生成项号）；商户在已付时仍可取消/改项目（由门店退款），只拦 H5 顾客；只有 `CONFIRMED` 且未开工单的预约才建新一代订单；已付但绑定失败只靠开单重放补救；预约列表每行多一次零售查询；独立部署暂不支持付款链接（`BEAUTY_DEPENDENCY_UNAVAILABLE`） |
| S7 Pocket 柜台 + 到店 | Pocket `0ae75b10`、`842136d1`（分支 `beauty-store-sale-checkout`） | 提示文案照模块现状写在 Kotlin 里（zh-TW），两个模块没有字串资源化 |

**实现中发现、尚未处理**：

1. **错误明细码没有翻译机制**：`BizException.of(CONFLICT, "TRADE_ORDER_UNPAID")` 的明细只作参数，`err.conflict` 文案没有占位符，三语文案（R15）无处挂；要做需另建「明细码 → 文案」机制。
2. **退款作废后工单收尾**：部分任务已完工、其余因退款全部作废的，**已修**：作废的同时工单进入服务完成、占用收掉，之后能关单（`ServiceCompletion#finishIfSettled`，完工与退款共用；用例 `StoreSaleCheckoutIT#refundAfterTheRestIsDoneFinishesTheWorkOrder`）。从没开过工、全部作废的，**已修**：预约取消、占用释放，工单进入新状态 `VOIDED` 并冻结范围（`WorkOrderMapper.voidUnstarted`；没有预约的现场单同样作废；分几张单付的，退完最后一张才作废）。预约因占用不能释放而保持原状时，工单也停在 `OPEN`，只记日志，由门店处理（用例 `StoreSaleCheckoutIT#fullRefundVoidsUnstartedTasksAndReleasesResources`、`#refundingEverySaleOfAnUnstartedWalkInVoidsTheWorkOrder`、`#unstartedWorkOrderStaysWithItsAppointmentWhenTheHoldCannotBeReleased`）。退款时占用缺失或已不是当前的，退款照记、工单照常收尾，只记日志（`#refundIsRecordedEvenWhenTheHoldIsGone`）。
3. 部分任务作废时占用不释放：**已修**，作废的项目立即释放自己的时段（用例 `StoreSaleCheckoutIT#voidedItemIsReleasedAtOnceWhileTheOtherIsInService`、`#voidingOneItemBeforeAnyStartLeavesTheOtherStartable`、`#voidingItemsOneByOneStillReleasesTheWholeBooking`）。
4. 多项预约到店无法开工：**已修**（`a1a8584e8`）。占用引擎 `BeautyBookingService.start` 改为此刻落在冻结计划任一段内即可开工，段外与两段之间的空档仍回 `ACTUAL_OUTSIDE_BOOKING`。12-23 起只有早于第一段才回这个原因，见 [全店排程与超时](TDD-美业全店排程与超时.md) §7 Q1。
5. 占用范围过宽：**已修**（`0b70939ea`）。占用按预约项目开始和结束；前一项超时，后一项照常开工、预计结束顺延；作废的项目立即释放（见 3）。规则见 `TDD-美业服务执行开工完工.md` §4。

**合并后整体验证**（v2 `33b94281d`，本机 MySQL）：后端零售相关 33 条全过；美业单元 303 条、IT 331 条，只剩已知的 `RemoteManualServiceAdmissionPortTest.preOrderSource…` 与 `BeautyStandaloneEndToEndIT`；餐饮 food-channel 42、food-api 51 全过；生成文档、界面清单、美业 API 设计闸门通过；SQL 可移植性闸门美业基线已清零（剩余命中全是改造前就有的文件）。美业 V1 基线去掉了表级 `COLLATE`（跟随餐饮先例），前提是它尚未在任何库上由 Flyway 执行。


## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-21 | 草稿；待用户确认 §2 方案与 §3 选型 |
| 2026-12-21 | 补 H5 顾客预约（AC12–AC17、规则 9–12、S9–S12、第三张图）。待定：选线上付但不付，是否限时自动取消预约 |
| 2026-12-21 | 用户定：选线上付但不付**不自动取消预约**，到店柜台收同一张单，爽约时取消订单 |
| 2026-12-21 | 评审后按 R1–R15 修订；用户定「审查完直接并行执行」，S1–S7、S9–S11 实现并合入 v2，验证结果见 §6 |
| 2026-12-22 | 旧路从美业插件删除（隔离任务 A），契约变化见 §2「旧路退场」；宿主侧端口与实现由任务 B 删 |
