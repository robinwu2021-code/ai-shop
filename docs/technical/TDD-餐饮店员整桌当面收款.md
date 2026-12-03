# TDD-餐饮店员整桌当面收款（G-2 / D4）

状态：餐饮侧已实现；核心「后付单当面结清」（§2.4）由商品订单域会话实现，未落地
关联需求：[对齐矩阵](餐饮-API到表对齐矩阵与修复方案.md) §5.2 G-2；[优化清单](餐饮-复用商品订单基座-优化清单-2026-12-03.md) D4；
[扩展边界与契约](design/餐饮与商品订单基座-扩展边界与契约.md) §五 `CorePayment.confirmOffline`、§6.4、§6.5
创建：2026-12-03 · 最后更新：2026-12-03

档位：1 · 依据：上列三份 · 产出：本文件

## 背景与业务决定（2026-12-03 用户确认）

手持 App（pocket）要整桌结帐。查证（证据见 §1）：现有 `DiningCheckoutService` 只收顾客本人 H5 自取先付批次；
核心 `confirmOfflinePay` 只收 `WAIT_OFFLINE_PAY`；手持送单一律后付，主单停在 `WAIT_PAY`，**核心没有任何路径结清后付单**。
所以整桌结帐落在契约 §6.5「先做后付 → 后续结清」，不是 §6.4。

| # | 决定 |
|---|---|
| ① | 整桌收款**逐单确认、不分次**：每张根订单各自确认当面收款，画面显示合计 |
| ② | 收款方式三种：现金 `CASH`、刷卡 `CARD`、扫顾客付款码 `SCAN`（SCAN 走线上支付通道） |
| ③ | 权限沿用核心 `biz:receive`（`BizPerms.RECEIVE`），不另设审批、不新增餐饮权限码 |
| ④ | 本次**不支持**部分付款、混合支付：一张根订单只能用一种方式、按应收全额结清 |
| ⑤ | 核心交易改动（新状态边、付款后步骤）**交商品订单域会话**；本会话只做餐饮侧，核心未落地前不接真实现 |

不在范围：现金表 `fnb_cash_*` 去留（不删表、不写迁移）、当班/找零（CKO-17）、AA 与混合支付（CKO-19/20）、
付款后清台联动。

## 验收标准

- AC1: Given 帐单下有 N 个已受理（`ACCEPTED`）的后付批次 When 店员查看收款 Then 按批次列出根订单号、核心状态、币种、应收，合计只算未付的，全部已付时 `allPaid=true`
- AC2: Given 某根订单待付（`WAIT_PAY`）且请求金额等于核心应收 When 店员以 CASH/CARD/SCAN 收款 Then 以店员身份、该方式、全额、派生幂等键调用核心结清端口，并原样返回结果（SUCCESS / PENDING / FAILED）
- AC3: Given 请求金额或币种与核心应收不等（含部分付、多付） When 收款 Then `409 CONFLICT`，不调用核心结清
- AC4: Given 订单号不属于本帐单（或别店、先付批次、未受理批次） When 收款 Then `404 NOT_FOUND`
- AC5: Given 根订单已付 When 用同一个 `Idempotency-Key` 再收 Then 不再结清，返回核心按该键查到的原结果；SCAN 结果不明时同键重发即查询
- AC6: Given 方式为 SCAN 而无付款码，或 CASH/CARD 带付款码 When 收款 Then `400`
- AC7: Given 核心结清端口还没落地（无实现） When 收款 Then `PRICING_OWNER_UNSUPPORTED`，查看收款（AC1）照常可用
- AC8: 查看用 `biz:order:view`，收款用 `biz:receive`
- AC9: 独立部署经 `/internal/food/tender/*` 到达同一服务，传输错误码映射与现有 Remote 服务一致，写请求不重试

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `DiningTenderService#staffTender` → `DiningTenderServiceImpl`：读 `fnb_order_batch`（本店、本帐单、`POSTPAY`、`ACCEPTED`）⨝ `fnb_core_order_binding`（`BOUND`），逐单 `IndustryOrderPort#getForStore` 取核心状态与应收（`effectiveReceivableMinor` 优先，否则 `payAmountMinor`）；`GET /biz/x/food/checks/{checkNo}/tender` |
| AC2 | `DiningTenderService#staffCollect` → `DiningTenderGateway#collect`；`POST /biz/x/food/checks/{checkNo}/orders/{orderNo}:collect` |
| AC3 | `DiningTenderServiceImpl` 金额/币种比对（核心端口也必须再比一次，见 §2.4） |
| AC4 | 同上，按 `entity+store+check+paymentRootNo` 定位批次，找不到即 404 |
| AC5 | 核心状态 `PAID` → `DiningTenderGateway#query(…, requestKey)`；不调用 `collect` |
| AC6 | `CollectTenderReq` Bean Validation + 服务内方式/付款码互斥检查 |
| AC7 | `ObjectProvider<DiningTenderGateway>` 取不到 → `PRICING_OWNER_UNSUPPORTED` |
| AC8 | `BizTenderController` 上的 `@PreAuthorize` |
| AC9 | `DiningTenderInternalApi` + `InternalDiningTenderController`（food-server）+ `RemoteDiningTenderService`（food-web） |

**孤立项**：无。餐饮侧不新增表、不写库：幂等与收款事实全部在核心（见 §2.4）。

## §1 现状与影响面

- 店员送单 `DiningOrderServiceImpl#staffPlace`（403 行）强制 `POSTPAY` → 核心 `IndustryOrderServiceImpl#acceptUnpaidOriginal`（405–535 行）：主单留 `WAIT_PAY`、`paidAt` 空，子单进 `WAIT_FULFILL`，绑定 `ACCEPTED`，库存生命周期 3。
- 核心当面收款 `MerchantOrderServiceImpl#confirmOfflinePay`（398–445 行）只收 `WAIT_OFFLINE_PAY`；付款状态机 `PaymentMachine.java:40` 的 `OFFLINE_CONFIRMED` 只有 `WAIT_OFFLINE_PAY → PAID`。
- `OrderServiceImpl#markPaid`（约 3470 行）在调用方事务内只放行 `WAIT_OFFLINE_PAY + OFFLINE`；`WAIT_PAY` 要支付域已确认回执。`markPaidSource`（3564 行）按「子单全是 2 才走 2，否则走 1」调 `stockPort.confirm` —— 生命周期 3 的后付单会被当成 1。
- 支付域已有门店收款 `InStorePaymentService`（`chargeCustomerCode` 扫顾客付款码、`chargeCard` 刷卡，结果不明返回 `UNKNOWN` 须查单）；刷卡真渠道仍待读卡套件规格（代码清单 Q12）。
- 可复用：`IndustryOrderPort#getForStore`（店员身份读核心订单，餐饮已在 5 处使用）；`FoodBizStoreScope`；Remote/Internal 传输模式照 `RemoteDiningCheckoutService` / `InternalDiningCheckoutController`。
- **会被改到的已有功能**：无。新服务、新控制器、新内部接口，均为新增文件；三个自动配置类各加一个 bean。
- **明确不受影响**：顾客端 `MpSettlementController` 与 `DiningCheckoutService` 不动（顾客端检查零放宽）；`BizSettlementController` 不动；`CheckServiceImpl` 不动。

## §2 方案

### 2.1 契约变更

- 端点（新增 2 个，food-web，`api` profile）：
  - `GET /biz/x/food/checks/{checkNo}/tender` · `biz:order:view` · 响应 `CheckTenderVO`
  - `POST /biz/x/food/checks/{checkNo}/orders/{orderNo}:collect` · `biz:receive` · 头 `Idempotency-Key`（≤128）· 体 `CollectTenderReq` · 响应 `TenderReceiptVO`
- 内部端点（独立部署）：`POST /internal/food/tender/staff/view`、`POST /internal/food/tender/staff/collect`
- 库表 / 迁移：无
- 权限码：无新增（沿用 `biz:order:view`、`biz:receive`）
- i18n：无新增（只用已有 `ErrorCode`）
- 配置项：无

### 2.2 对外 JSON

```jsonc
// GET …/checks/C1/tender
{ "checkNo": "C1", "currency": "CNY", "dueMinor": 5800, "paidMinor": 2100, "allPaid": false,
  "orders": [
    { "batchNo": "FBAT1", "orderNo": "O1", "subOrderNo": "S1", "status": "PAID",     "currency": "CNY", "dueMinor": 2100 },
    { "batchNo": "FBAT2", "orderNo": "O2", "subOrderNo": "S2", "status": "WAIT_PAY", "currency": "CNY", "dueMinor": 5800 } ] }

// POST …/checks/C1/orders/O2:collect   Idempotency-Key: k-o2-1
{ "method": "CASH", "amountMinor": 5800, "currency": "CNY" }                       // 现金
{ "method": "CARD", "amountMinor": 5800, "currency": "CNY", "terminalRef": "POS-778" } // 刷卡（外部刷卡机凭证号，可空）
{ "method": "SCAN", "amountMinor": 5800, "currency": "CNY", "authCode": "134…" }      // 扫顾客付款码
// 响应
{ "orderNo": "O2", "method": "CASH", "status": "SUCCESS", "amountMinor": 5800, "currency": "CNY", "tradeNo": "…", "paidAt": 1764750000000 }
```

`status`：`SUCCESS` 已付；`PENDING` 结果不明（只会出现在 SCAN），**用同一个 `Idempotency-Key` 重发即查询**，不得换键重付；`FAILED` 本次未扣款，可换新键重试。
`dueMinor`（顶层）= 未付根订单应收之和；`paidMinor` = 已付之和；帐单内币种不一 → 409。

### 2.3 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `food-api/.../service/DiningTenderService.java` | `staffTender`、`staffCollect` |
| 新增 | `food-api/.../service/DiningTenderGateway.java` | 餐饮侧适配器接口，形状与 §2.4 核心端口一一对应；核心落地后由适配器实现 |
| 新增 | `food-api/.../dto/CheckTenderVO.java`、`CollectTenderReq.java`、`TenderReceiptVO.java` | 见 2.2 |
| 新增 | `food-api/.../spi/DiningTenderInternalApi.java` | 独立部署内部接口 |
| 新增 | `food-core/.../service/impl/DiningTenderServiceImpl.java` | 定位批次、读核心、比金额、派生幂等键、调适配器 |
| 修改 | `food-core/.../config/FoodAutoConfiguration.java` | `diningTenderService` bean |
| 新增 | `food-web/.../api/biz/BizTenderController.java` | 两个 `/biz` 端点 |
| 修改 | `food-web/.../config/FoodWebAutoConfiguration.java` | 控制器 bean |
| 新增 | `food-web/.../foodclient/RemoteDiningTenderService.java` | 独立部署客户端 |
| 修改 | `food-web/.../foodclient/FoodClientConfiguration.java` | Remote bean |
| 新增 | `food-server/.../server/api/InternalDiningTenderController.java` | 内部端点 |
| 新增 | 测试：`food-core/.../scenario/DiningTenderServiceTest.java`、`food-web/.../scenario/RemoteDiningTenderServiceTest.java` | |

餐饮侧派生幂等键：`requestKey = sha256("FOOD_TENDER_KEY_V1", entity, store, orderNo, Idempotency-Key)`，传给核心；
同键同单永远落到同一次结清。餐饮不落行：一次收款的权威事实只在核心。

### 2.4 给核心的需求（商品订单域会话实现）

**目标**：让「已受理的后付单」可以由店员当面结清，WAIT_PAY → PAID，零售与美业行为不变。

**新端口**（`shop-base` `ai.neargo.shop.spi.trade`，名称建议 `IndustryPostpayCollectionPort`；餐饮的 `DiningTenderGateway` 与之同形，到时写一个薄适配器）：

```java
public interface IndustryPostpayCollectionPort {
    enum Method { CASH, CARD, SCAN }
    record Command(PricingSourceFactsPort.Scope scope, String actorNo, String orderNo, Method method,
                   long amountMinor, String currency, String authCode, String terminalRef, String requestKey) { }
    /** status: SUCCESS / PENDING / FAILED */
    record Receipt(String orderNo, Method method, String status, long amountMinor, String currency,
                   String tradeNo, Long paidAt) { }
    Receipt collect(Command command);                                          // 调用方不得在事务内
    Receipt query(PricingSourceFactsPort.Scope scope, String actorNo, String orderNo, String requestKey); // 无此键 → NOT_FOUND
}
```
独立部署再照 `IndustryOrderInternalApi` 补一对内部端点（`/internal/trade/industry-postpay/collect|query`）。

**前置校验（核心必须自己再做，不信餐饮）**：
1. `scope` 是 MAIN、主体有效、门店归属（同 `getForStore`）；
2. `ord_industry_order_source`：`order_mode = POSTPAY`、`status = ACCEPTED`；子单 `inventory_lifecycle_version = 3`；
3. 主单 `WAIT_PAY`、`paid_at` 空；单店（`PaymentImpactPolicy.requireSingleStore`），无 `SERVICE_EXECUTION` 子单；
4. `amountMinor`/`currency` 等于当前有效应收（有改单调整时取调整后），否则 `CONFLICT` —— **不支持部分付、多付、混合**（决定④）。

**状态边**：付款状态机新增一条，**只为后付**：
`WAIT_PAY --POSTPAY_SETTLED (by MERCHANT, when POSTPAY_ACCEPTED)--> PAID`。
守卫条件 `POSTPAY_ACCEPTED` 由上面第 2 条给出；零售/美业的单没有 POSTPAY 绑定，永远不满足，走不到这条边。

**三种方式在核心的落法**：

| 方式 | 资金事实 | 核心落法 |
|---|---|---|
| CASH | 店员当面收现金 | 同 `confirmOfflinePayLocked` 的写法：记 `offline_confirmed_by/at`，`payChannel=OFFLINE`，`payTradeNo="OFFLINE:CASH:"+actor`；走新边；同步结果 SUCCESS |
| CARD | 外部刷卡机已刷成功（凭证号 `terminalRef`） | 与 CASH 相同，`payTradeNo="OFFLINE:CARD:"+(terminalRef 或 actor)`；资金不经我方支付域（支付域 `chargeCard` 真渠道仍待 Q12，届时可改走 SCAN 同一路） |
| SCAN | 扫顾客付款码，钱经线上支付通道 | 经支付域门店收款（`InStorePaymentService.create` + `chargeCustomerCode`，`outOrderNo` 用核心订单号）；**以支付域已确认回执为准**：`SUCCEEDED` 才走新边并带回执的 `payChannel/payTradeNo`；`UNKNOWN` → 返回 PENDING，不改订单，`query` 时查单补账；绝不凭终端点选标成功 |

**幂等**：`requestKey` 在核心持久（建议一张小表或复用付款尝试表 `(tenant, order_no, request_key)` 唯一）。同键同请求 → 返回原结果（PENDING 时先查单再返回）；同键不同请求 → `CONFLICT`；订单已被别的键结清 → `CONFLICT`。同一张单同一时刻只允许一个进行中的 SCAN。

**付款后步骤（修 markPaid 对生命周期 3 的误判）**：
- 后付单的库存在受理时已承诺（`acceptUnpaid`，生命周期 3）；结清时**不得**再调 `stockPort.confirm(orderNo, 1)`。建议 `markPaidSource` 计算生命周期时识别 3（全部为 3 → 交给库存 owner 的「已承诺转已付」或直接跳过），并补测试锁死「生命周期 1/2 的零售单仍按原值」。
- 子单此时已是 `WAIT_FULFILL/FULFILLING/COMPLETED`，现有循环只处理 `WAIT_PAY` 子单，会把会员入会、收款额度等「付款后统计」一起跳过。后付结清要对这些子单补跑**不改子单状态**的那几步（会员/额度/事件），不出码、不报发货、不参团。
- 发布已付事件（`SubOrderPaid` 等）与现在一致，餐饮的已付消费者据此更新。

**与契约 §6.5 的对应**：§6.5 禁止「拿一次总流水逐单调用 `markPaid`」。本方案是**逐单各自结清**（决定①）：每张根订单一次独立的收款事实（现金/刷卡各一次确认、扫码各一次支付单），合计只是显示；不存在一笔流水摊到多单。一次付款覆盖多单、混合支付仍需 §6.5 所说的基座收银与资金分配合同，本次不做。

**零售、美业不受影响的论证**：
1. 新端口是新增接口，现有入口（`confirmOfflinePay`、`IndustryCheckoutPort`、零售 `markPaid` 回调）签名与行为不变；
2. 新状态边的守卫要求 `ord_industry_order_source.order_mode=POSTPAY` 且生命周期 3：零售单没有行业绑定；美业服务单是 `SERVICE_EXECUTION`，在前置第 3 条即被拒；
3. `markPaidSource` 的生命周期改动只在「全部子单为 3」时分支，1/2 原样 —— 由核心补回归测试证明（零售先付、零售当面付、美业服务单各一条）。

### 2.5 pocket 接入要点

1. 进入结帐页：`GET /biz/x/food/checks/{checkNo}/tender`，显示 `dueMinor` 合计与每单状态。
2. 收款：对 `orders[]` 中每个 `status=WAIT_PAY` 的单依次 `POST …/orders/{orderNo}:collect`，`amountMinor` 必须等于该单 `dueMinor`，**每单一个独立 `Idempotency-Key`**，并在本地持久到该单结果明确为止。
3. 现金找零在端上算、只显示；服务端只收应收全额。
4. `PENDING`（扫码）→ 用同一个键重发查询，直到 SUCCESS/FAILED；网络中断也只能同键重发。
5. 全部单 SUCCESS 后再 `GET …/tender`，`allPaid=true` 才算整桌结清。
6. 核心未落地前，收款返回 `PRICING_OWNER_UNSUPPORTED`（HTTP 业务码），端上提示「暂不可用」；查看合计可以先接。
7. 账号需要 `biz:receive`（收银员/店长角色），只有 `biz:order:view` 的服务员只能看合计。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `DiningTenderServiceTest#tenderListsAcceptedPostpayOrdersAndSumsUnpaid` | ✅ |
| AC2 | `DiningTenderServiceTest#collectPassesStaffMethodFullAmountAndDerivedKey` | ✅ |
| AC3 | `DiningTenderServiceTest#partialOrOverOrOtherCurrencyIsConflictWithoutCollect` | ✅ |
| AC4 | `DiningTenderServiceTest#orderOutsideThisCheckIsNotFound` | ✅ |
| AC5 | `DiningTenderServiceTest#paidOrderReplaysByKeyWithoutCollectingAgain` | ✅ |
| AC6 | `DiningTenderServiceTest#scanNeedsAuthCodeAndCashRejectsIt` | ✅ |
| AC7 | `DiningTenderServiceTest#missingCoreGatewayIsUnsupportedButTenderStillReads` | ✅ |
| AC8 | `RemoteDiningTenderServiceTest#bizEndpointsUseOrderViewAndReceive` | ✅ |
| AC9 | `RemoteDiningTenderServiceTest#standaloneCallsReachInternalPathsAndMapConflicts` | ✅ |

测试输出（2026-12-03 09:57，读 `target/surefire-reports/TEST-*.xml`，时间戳已核对）：

```
DiningTenderServiceTest        tests="7" errors="0" skipped="0" failures="0"
RemoteDiningTenderServiceTest  tests="2" errors="0" skipped="0" failures="0"
```

红灯证据：服务先以抛 `UnsupportedOperationException` 的空实现跑 `DiningTenderServiceTest`，7 条全部报错；换真实现后 7 条通过。

## §6 对账二 · 设计 → 实现

文件与 §2.3 一一对应：food-api 6 个新文件（服务、适配器接口、3 个 DTO、内部接口），food-core 1 个实现 + 1 个测试 + 自动配置 1 处 bean，
food-web 控制器、Remote 服务、测试各 1 个 + 两个配置类各 1 处 bean，food-server 内部控制器 1 个。无 TDD 外的文件。

### 偏差说明
- 帐单下没有已受理后付批次时，`GET …/tender` 回空 `orders`、`allPaid=false`，不回 404（餐饮侧不另查 `fnb_check`，空帐单没有可收的单）。
- 远端读超时沿用结帐服务的 5 秒；SCAN 由核心返回 PENDING、端上同键重发查询，不靠拉长超时。

### 闸门
- 餐饮全套（`-Pfood-embedded`，food-core + food-web，`ai.neargo.shop.food.**`）：food-core 806 条 0 失败 0 错误（63 跳过，既有）；food-web 262 条 0 失败。
- food-server 编译（`-Pfood-embedded,food-verify`）通过。
- `ArchitectureTest`：不带餐饮 profile 27 条 0 失败（1 跳过）——但此时不扫餐饮类。
  带 `-Pfood-embedded,food-verify,commerce-embedded,food-commerce-embedded` 扫到餐饮：27 条 4 失败，**全部是既有问题**，不含本次任何类：
  `implsMustLiveInDedicatedPackage`（commerce/food 既有 Remote*Port 不在 `.port`）、`topLevelPackagesMustBeRegistered`（`commerce` 未登记）、
  `domainsMustNotTouchWebRuntime`（`FoodScopeSigningInterceptor`）、`portInterfacesOnlyInSpi`（`food.port.OfflineCartReplayPort`）。
  只带 `-Pfood-embedded` 时 shop-app 测试源 `FoodChannelVerticalNativeIT` 编译不过（缺 commerce 模块），也是既有。
- `BackendI18nParityTest`：未跑，本次无新 ErrorCode、无新词条。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-03 | 用户定 D4 五点；餐饮侧开始实现，核心需求发商品订单域会话 |
| 2026-12-03 | 餐饮侧已实现，测试与闸门见 §5、§6；商品订单域会话已收到 §2.4，排在其零售阻塞项之后 |
