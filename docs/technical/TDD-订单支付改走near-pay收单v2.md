# TDD-订单支付改走near-pay收单v2

状态：草稿（范围：零售商城单 + 支付；美业见 #77。推送 D6 暂缓；G6、G7 待 near-pay 补）
关联：[TDD-主应用对接near-pay-v2](./TDD-主应用对接near-pay-v2.md)（near-pay 对接主线）· near-pay 契约以其仓库 v2 分支 `29d1d9464` 的 `deploy/nearpay/v2-acq-newebpay-166/smoke.sh` 与 `AcqInternalPaymentHttpTest` 为准
创建：2026-12-04 · 最后更新：2026-12-04

档位：1（动了配置项、新增一张表、改了对 near-pay 的调用契约；对端上的接口不变）。

## 背景

near-pay 已把收款切到收单库 `n_pay_acquiring` 的新链路，对外是三组内部接口：

| 动作 | near-pay 新接口 |
|---|---|
| 建支付单 | `POST /internal/pay/v2/payments` |
| 发起（拿渠道参数） | `POST /internal/pay/v2/payments/start` |
| 查单 | `POST /internal/pay/v2/payments/query` |
| 退款 | `POST /internal/pay/v1/refunds`（路径名仍是 v1，已接新链路） |

ai-shop 现在调的是旧的普通订单接口 `/internal/pay/payments/{initiate,open,query,refresh,success,channel-query}` 与 `/internal/pay/refunds/{request,query}`，它们读写的是已废弃的旧库。**旧库一下线，ai-shop 的订单付款、确认、退款整条断掉。** 本 TDD 把这几处调用改到新链路。

2026-12-04 门店 1121（`ST2611210W463ZZ12A`，平台商户 `PM2026120414560001`）已在新链路上开通蓝新信用卡，H5 扫码冒烟走到了蓝新 MPG 表单，可作联调对象。

## 验收标准

- AC1：Given 门店已在 near-pay 新链路开通蓝新信用卡，When 买家对该店的订单（商城单或美业单）发起付款，Then ai-shop 调 `/v2/payments` + `/v2/payments/start`，端上拿到蓝新 MPG 自动提交表单（`formAction` + 字段）。
- AC2：Given AC1 的付款在蓝新成功，When 端上轮询付款结果（`/mp/order/{orderNo}/pay-result` 或美业查单），Then ai-shop 调 `/v2/payments/query` 看到 `SUCCEEDED`，订单变为已付款，且只变一次。
- AC3：Given 同一订单重复点「付款」或付款表单过期，When 再次发起，Then 不新建支付单（同一 `outOrderNo` 幂等），由 near-pay 决定复用原尝试还是开新尝试。
- AC4：Given 已付款订单发起全额或部分退款，When ai-shop 执行退款，Then 调 `/v1/refunds`（`outRefundNo` = 执行号），重试时用同一请求体拿回同一笔退款的最新状态。
- AC5：Given 开关 `shop.pay.acquiring.mode` 未设或为 `legacy`，Then 行为与现在完全一致（仍走旧接口），可一键回退。
- AC6：Given TWD 订单金额不是整数元，When 发起付款，Then ai-shop 直接拒绝，不调 near-pay。near-pay `ea6c20d67` 起也会拒绝，返回 `BAD_REQUEST`，见缺口 G4。
- AC7：Given near-pay 推来一条 `PAYMENT_SUCCEEDED`（可能重复、可能乱序），When ai-shop 收到，Then 回查 near-pay 确认已成功后把订单置为已付款；重复推送不重复入账，都回 200；回查失败回非 2xx，让 near-pay 重试。
- ~~AC8 美业单在新交易库上结账~~：移交 [#77](https://github.com/robinwu2021-code/ai-shop/issues/77)。三个端口的新实现同样供美业流程使用，但本次只用商城单验收。

**不做**：
- 端上（商户 App、C 端、Pocket）任何改动；
- near-pay 的结果推送（订单仍以回查为准）；
- H5 扫码收款（走 near-pay 收银台，不经 ai-shop）；
- LINE Pay 等其他渠道：新链路目前只有蓝新驱动，其余产品会返回 `PAY_CHANNEL_UNAVAILABLE`，ai-shop 原样报「渠道不可用」；
- 零售售后退款：独立部署下本来就不可用（`NearPayCapability.RETAIL_REFUND`），不在本次范围。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `AcquiringV2PaymentPort#open` / `#initiate`（新增，实现 `OrdinaryPaymentPort` 与 `OrdinaryPaymentInitiationPort`）；`AcquiringV2Api`（新增 HTTP 接口）；`payParams` → `PayInstruction.FormPost.asParams()` 格式 |
| AC2 | `AcquiringV2PaymentPort#query` / `#refresh` / `#success`：按订单号（`outOrderNo`）向 near-pay 查单（D3） |
| AC3 | `AcquiringV2PaymentPort#open` 按 `outOrderNo` 幂等建单 |
| AC7 | `InternalAcquiringResultController`（新增，`POST /internal/pay/v2/payment-results`）→ `AcquiringPaymentResultService` |
| AC4 | `AcquiringV2RefundPort#request` / `#query`（新增，实现 `OrdinaryRefundPort`） |
| AC5 | 配置 `shop.pay.acquiring.mode`；现有 `Remote*` 三个类加 `@ConditionalOnProperty(havingValue="legacy", matchIfMissing=true)` |
| AC6 | `AcquiringV2PaymentPort` 发起前的整数元校验 |

**孤立项**：
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。

## §1 现状与影响面

### 订单侧只经三个端口调支付

接口在 `shop-base/.../spi/settle/`，现有实现在 `shop-gateway/.../payclient/port/`：

| 端口 | 现实现 → 旧接口 | 调用方 |
|---|---|---|
| `OrdinaryPaymentInitiationPort#initiate` | `RemoteOrdinaryPaymentInitiationPort` → `/payments/initiate` | 商城单：`OrderServiceImpl#pay` → `StandaloneSettlePort#initPayment`；美业单：`IndustryCheckoutServiceImpl`（open 之后再 initiate） |
| `OrdinaryPaymentPort#open` | `RemoteOrdinaryPaymentPort` → `/payments/open` | `IndustryCheckoutServiceImpl`（先登记支付意向，拿 `outTradeNo` 存进 `ord_industry_order_source.payment_out_trade_no`） |
| `#refresh` | → `/payments/refresh` | `IndustryCheckoutServiceImpl#queryPayment`（美业查单） |
| `#query` | → `/payments/query` | `PaymentLifecycleServiceImpl#readConfirmed`（行业单分支）、`RefundFinancialOwnerServiceImpl` |
| `#success` | → `/payments/success` | `StandaloneSettlePort#successPayment`（商城单确认）、`IndustryCheckoutServiceImpl`（发起前查重） |
| `#queryChannel` | → `/payments/channel-query` | 运营排查 |
| `OrdinaryRefundPort#request` / `#query` | `RemoteOrdinaryRefundPort` → `/refunds/request`、`/refunds/query` | `RefundFinancialOwnerServiceImpl`、`PaymentResolutionOpsServiceImpl` |

**结论**：只换这三个端口的实现即可，订单、美业、退款的业务代码不动（「一处改动一处改」）。

### 会被改到的

- `shop-gateway/.../payclient/port/` 下三个 `Remote*` 类：只加条件注解。
- `NearPayClients`：注册新 HTTP 接口。
- 新增一个内部接收端点（支付成功推送，暂缓，见 D6）。

### 明确不受影响的

- 端上接口（`/mp/order/{orderNo}/pay`、`/pay-result`、美业结账接口）的请求和响应。
- 门店同步、来源关联、B 端申请支付服务（已在 v2）。
- 收款码收款推送端点 `/internal/payment-results/merchant-collections`。

### 顺带发现（移交 #77，见 D4）

- .81 绑定的交易库 `n_trade_full` 里**没有** `ord_industry_order_source` 表（只在 `n_retailqa166_trade` 有）：新设计已把它并进 `ord_sub_order`，但代码没跟上。

## §2 方案

### §2.0 决定

| # | 决定 | 结论 |
|---|---|---|
| D1 | 美业、服务业订单的 `bizType` | **已定（用户 2026-12-04）：先用 `MALL_ORDER`**。near-pay 只接受 `MALL_ORDER`、`FOOD_CHECK`；要单独分类需 near-pay 先加类型 |
| D2 | ai-shop 用什么当「我方支付单号」（端口里的 `outTradeNo`） | **已定（用户 2026-12-04）：用 near-pay 的 `payOrderNo`**。渠道单号（`attempt.outTradeNo`）要发起后才有，且一张支付单可能有多次尝试；美业流程在 open 时就要存一个稳定的单号，`payOrderNo` 建单即有、全程不变 |
| D3 | 订单号与 near-pay 支付单号怎么对应 | **已定（用户 2026-12-04）：「在支付订单中增加业务订单号字段」，ai-shop 不建映射表。** near-pay 支付单已经带 `outOrderNo`（等于 ai-shop 订单号），要补的是按它定位支付单：`/v2/payments/query` 与 `/v2/payments/start` 接受 `{bizType, outOrderNo, owner}`，与 `payOrderNo` 二选一。理解依据：设计稿里 ai-shop 的 `ord_order` 本身就是「支付单」，订单号就是它的主键，字段只能加在 near-pay 的支付单上。**依赖 near-pay 先补这一能力（缺口 G6）** |
| D4 | 美业结账的 `ord_industry_order_source` 在 .81 交易库里不存在 | **已定（用户 2026-12-04）：本次只做零售（商城单）和支付；美业整理成 issue [robinwu2021-code/ai-shop#77](https://github.com/robinwu2021-code/ai-shop/issues/77) 另做。** 下方分析留作 #77 的输入 |
| D5 | 支付单过期时间 `expireAt` | 取订单 `pay_deadline_at`，查不到时按 30 分钟。near-pay 判断「同一请求」不看 `expireAt`，重复建单不会冲突 |
| D6 | 支付成功推送 | **已定（用户 2026-12-04，经 pay 会话转达）：接 near-pay 的 `PAYMENT_SUCCEEDED` 推送。** 推送只作触发，入账前仍回查 near-pay 确认，轮询保留作兜底。用户随后要求「先找之前的方案」：near-pay 已有发给 ai-shop 的「商户收款结果投递」（接收端 `/internal/payment-results/merchant-collections`）。下方「支付成功推送接收」**暂缓**，待与该方案对齐后决定合并成一套还是分开 |

#### D4 美业付款状态的落点（移交 #77，本次不做）

新库设计把 `ord_industry_order_source` 并进了 `ord_sub_order`，但只并了 `source_system`、`quote_no`、`inventory_owner` 三列。美业结账依赖的付款状态列在新设计里没有落点：`buyer_no`、`status`（BOUND）、`payment_channel`、`payment_state`（OPENING / OPEN / DISPATCHING / READY / UNKNOWN / SUCCESS / CLOSED）、`payment_request_json`、`payment_out_trade_no`、`pay_params_json`、`params_expires_at`。`IndustryCheckoutServiceImpl`、`PaymentLifecycleServiceImpl#readConfirmed` 仍读写原表，所以 .81（交易库 `n_trade_full`）上美业结账整条不可用，和本次换接口无关但同样挡住美业付款。

| 选项 | 做法 | 评价 |
|---|---|---|
| A | 改代码：美业付款状态改由 near-pay 支付单承担，`ord_sub_order` 只存设计里已有的列。D3 之后，按订单号就能在 near-pay 查到支付单和状态，本地不必再存 `payment_out_trade_no`、`payment_state`、`pay_params_json` | 符合「库里只存业务数据」和新设计；改动集中在 `IndustryCheckoutServiceImpl`，要重写它的状态机（OPENING → DISPATCHING → READY），工作量最大 |
| B | 设计补列：把上述付款状态列补进 `ord_sub_order`（或单独一张交易库表），代码改为读写新位置 | 改动比 A 小，但等于把支付侧状态复制一份放在交易库 |
| C | 在交易库按原结构补建 `ord_industry_order_source` | 改动最小，但违背「不补旧表」和新设计 |

建议 A；若要先打通美业付款，可先 B 后 A。由 #77 定。

### 契约变更

- **端点**：ai-shop 对外无变更。对 near-pay 的调用：新增 `POST /internal/pay/v2/payments`、`/v2/payments/start`、`/v2/payments/query`、`POST /internal/pay/v1/refunds`；`mode=v2` 时不再调 `/internal/pay/payments/*`、`/internal/pay/refunds/*`。
- **对 near-pay 的新要求**（D3，缺口 G6）：`/v2/payments/query` 与 `/v2/payments/start` 支持按 `{bizType, outOrderNo}` 定位支付单，`owner` 可选、给了就核对；返回体里带 `payOrderNo`。
- **ai-shop 新增内部端点**：`POST /internal/pay/v2/payment-results`，接 near-pay 的支付成功推送（见下）。只在 `mode=v2` 时注册，不经 nginx 对外。
- **库表**：无（D3 不建映射表；美业落点移交 #77）。
- **权限码**：无。
- **i18n**：无。金额非整数元复用现有 `ErrorCode.BAD_REQUEST`；near-pay 拒绝统一转 `PAY_CHANNEL_UNAVAILABLE`（与现在一致）。
- **配置项**：
  - `shop.pay.acquiring.mode`：`legacy`（缺省）/ `v2`。
  - ~~`shop.pay.acquiring.caller`~~（实现时取消，见 §6 偏差）：调用方码按业务类型定，MALL_ORDER 对应 `MALL`，与现有 `RemotePaymentPort` 一致。凭据取 `shop.pay.internal-caller-credentials.MALL`，必须配置。
  - `shop.pay.acquiring.order-ttl`：缺省 `30m`（D5 的兜底）。
  - `shop.pay.acquiring.result-push.allowed-ips`：接收推送的来源白名单，缺省空即拒收；.81 配 `192.168.3.166`。

### 支付成功推送接收

near-pay 只推 ai-shop 经 `/v2/payments` 建的单，支付单变成 `SUCCEEDED` 时推一条：

- **请求**：`POST /internal/pay/v2/payment-results`，从 166 内网直连 .81:18190。
  - 头：`X-Source-App: MALL`、`X-Event-No`、`X-Event-Type: PAYMENT_SUCCEEDED`。
  - 体：`{eventId, eventType, payOrderNo, outOrderNo, bizType, bizNo, market, currency, amountMinor, paidMinor, paymentNo, outTradeNo, payChannel, channelTradeNo, succeededAt, merchantNo, storeNo}`。
- **鉴权**：推送不签名，接收端只认白名单来源 IP；near-pay 加了内部凭据头后再一并校验。
- **处理**：
  1. 校验头、`eventType`、`bizType=MALL_ORDER`，按 `outOrderNo` 找订单；找不到回 200 并记 WARN（重试也找不到）。
  2. **不直接信推送体**：回查 `/v2/payments/query`（按 `outOrderNo`），确认 `SUCCEEDED`、金额与订单应付一致、`payOrderNo` 一致。
  3. 商城单调 `markPaid(orderNo, 订单请求的渠道码, channelTradeNo)`；美业单走结账查单路径（与端上轮询同一段代码）。
  4. 回查失败或不确定回 503，让 near-pay 退避重试。
- **去重**：不建去重表（「防重是功能能力，业务库不建技术件」）。`markPaid` 本身幂等，已付款直接返回，所以重复推送回 200 且不重复入账。
- **轮询保留**：端上轮询与查单仍是兜底，推送只是让订单更快变成已付款。
- **推送里的 `channelTradeNo` 与 `succeededAt`**：用来补查单接口缺的两个字段（缺口 G2）。查单补了字段后，以查单结果为准。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `pay/pay-api/.../client/AcquiringV2Api.java` | 四个接口；响应信封 `{value, errorCode, args}` |
| 新增 | `shop-gateway/.../payclient/port/AcquiringV2PaymentPort.java` | 实现 `OrdinaryPaymentPort` 与 `OrdinaryPaymentInitiationPort`，见「映射规则」 |
| 新增 | `shop-gateway/.../payclient/port/AcquiringV2RefundPort.java` | 实现 `OrdinaryRefundPort` |
| 新增 | `shop-gateway/.../payclient/port/AcquiringOwnerResolver.java` | 建单时：主体 → 平台商户号（`PaySourceLinkApi#status` 的 `merchantRef`，进程内缓存 5 分钟），门店号取 `PaymentOpen.stores[].route.storeNo`，只允许一家 |
| 新增 | `shop-app/.../portal/internal/InternalAcquiringResultController.java` | 推送接收端点，只做来源校验和转发 |
| 新增 | `shop-gateway/.../paybridge/AcquiringPaymentResultService.java` | 推送处理：回查、核对、入账 |
| 修改 | `RemoteOrdinaryPaymentInitiationPort`、`RemoteOrdinaryPaymentPort`、`RemoteOrdinaryRefundPort` | 加 `@ConditionalOnProperty(name="shop.pay.acquiring.mode", havingValue="legacy", matchIfMissing=true)` |
| 修改 | `NearPayClients` | 注册 `AcquiringV2Api`；v2 收单请求的调用方头取 `shop.pay.acquiring.caller` |
| 新增 | 上述新类的单测 | 用 MockWebServer 打桩 near-pay 响应 |

### 映射规则

| 端口方法 | 新链路 | 要点 |
|---|---|---|
| `open(PaymentOpen)` | `POST /v2/payments` | 请求：`{bizType, bizNo:orderNo, outOrderNo:orderNo, owner:{merchantNo, storeNo}, amountMinor, currency, subject, expireAt}`。按 `outOrderNo` 幂等。返回 `Attempt`：`paymentNo=outTradeNo=payOrderNo`、`status=OPEN` |
| `initiate(PaymentOpen)` | 先 `open`（幂等），再 `POST /v2/payments/start` | 请求：`{bizType, payOrderNo, owner, platformProduct:payChannel}`。`payParams` 若是 `FORM_POST`，转成 `fieldsJson` 展开的字段加上 `formAction`，与 `PayInstruction.FormPost.asParams()` 同形。返回 `PayInitResult(success, outTradeNo=payOrderNo, payChannel, payParams)`。发起前先做整数元校验（AC6） |
| `query` / `refresh(Reference)` | `POST /v2/payments/query`，按 `outOrderNo=orderNo`（D3） | 核对 `outTradeNo == payOrderNo`。单状态 `SUCCEEDED / PARTIALLY_REFUNDED / REFUNDED` 映射为 `SUCCESS`，`CLOSED` 映射为 `CLOSED`，其余为 `PENDING`。`payChannel` 取 near-pay 回带的产品码（缺口 G7）；`tradeNo` 见缺口 G2。买家核对仍由调用方（订单侧）做 |
| `success(OrderReference)` | 同上 | 只有 `SUCCESS` 才 `found=true`；near-pay 查无此单返回 `found=false` |
| `queryChannel(Reference)` | 同 `query` | `SUCCESS` 映射为 `PAID`，其余为 `UNKNOWN`（新链路没有单独的渠道查询，见缺口 G3） |
| `OrdinaryRefundPort#request(Execution)` | `POST /v1/refunds` | `payOrderNo` 直接取 `Execution.originOutTradeNo`（D2 后它就是 `payOrderNo`）。`{bizType, payOrderNo, outRefundNo:executionNo, amountMinor, reason, operatorNo:requestedBy 或 "system"}`。状态：`SUCCEEDED` 为 `SUCCEEDED`，`FAILED / REJECTED` 为 `FAILED`，其余为 `ACCEPTED` |
| `OrdinaryRefundPort#query(Execution)` | 用**同一请求体**重放 `POST /v1/refunds` | near-pay 按 `app + outRefundNo` 幂等，重放返回同一笔退款的当前状态。这是没有退款查询接口时的替代，见缺口 G1 |

near-pay 返回 `errorCode` 时：`PAY_ORDER_NOT_FOUND`（门店未核验、归属不符也报这个）、`PAY_CHANNEL_UNAVAILABLE`、`PAY_CHECKOUT_EXPIRED` 转 `PAY_CHANNEL_UNAVAILABLE`；`PAY_ORDER_CONFLICT`、`CONFLICT` 转 `CONFLICT`；`PAY_REFUND_EXCEEDS` 转退款失败。原码写进日志。HTTP 4xx/5xx 一律按「不确定」处理，不重试写操作，与现有 `Remote*` 一致。

### near-pay 缺口（先绕开，补了再换）

| # | 缺口 | 本次怎么绕 |
|---|---|---|
| G1 | 没有退款查询接口 | 用同一请求体重放 `/v1/refunds` |
| G2 | 查单不返回渠道交易号（蓝新 TradeNo）和成功时间 | 推送里带这两个字段，入账优先用推送值；只有轮询时 `tradeNo` 暂用成功那次尝试的 `outTradeNo` 并记日志。near-pay 补字段后统一用渠道交易号 |
| G3 | 没有单独的渠道补查（旧 `refresh` / `channel-query` 的语义） | 都映射到 `/v2/payments/query`；near-pay 自己以「回调 + 补查」为准 |
| G4 | 非整数元的 TWD 金额 | near-pay `ea6c20d67`（未部署到 166）起在 start 时返回 `BAD_REQUEST`、不开尝试；ai-shop 仍在发起前先拦（AC6） |
| G5 | 没有关单接口 | 订单超时关单只关 ai-shop 本地订单，near-pay 支付单由其过期时间失效 |
| G6 | 查单、发起只接受 `payOrderNo` | **需 near-pay 补**：支持按 `{bizType, outOrderNo}` 定位（D3）。补之前 ai-shop 无法只凭订单号查单 |
| G7 | 尝试里的 `payChannel` 是渠道名（如 `NEWEBPAY`），不是 ai-shop 请求的产品码 | **需 near-pay 补**：查单与推送回带 `platformProduct`。ai-shop 订单侧按产品码比对渠道 |

### 上线步骤

1. near-pay 补 G6、G7 并部署到 166。
2. 发新包，先保持 `mode=legacy`，确认行为不变。
3. .81 设 `shop.pay.acquiring.mode=v2`，重启。推送方案定下后再配推送。
4. 用门店 1121 的商城单联调 AC1–AC4（推送定下后加 AC7）。
5. 出问题时改回 `legacy` 即可回退。已在新链路建过单的订单不会回到旧账本，需人工处理。

## §5 对账三 · 实现 → 需求（测试）

第一批（2026-12-04）已跑：`mvn -o -pl shop-app -am test -Dtest='Acquiring*Test,RemoteOrdinary*Test'`，15 条全部通过：

```
AcquiringPaymentInitiationPortTest  tests=5 failures=0 errors=0
AcquiringRefundPortTest             tests=4 failures=0 errors=0
RemoteOrdinaryPaymentInitiationPortTest tests=1 failures=0 errors=0
RemoteOrdinaryPaymentPortTest       tests=3 failures=0 errors=0
RemoteOrdinaryRefundPortTest        tests=2 failures=0 errors=0
```

已覆盖 AC1（`initiateCreatesThenStartsAndReturnsFormPost`、`rejectedDispatchIsNotSuccessAndCarriesNoParams`、`payRejectionIsReportedAsUnsuccessfulWithItsCode`、`entityWithoutPlatformMerchantCannotPay`）、AC4（`AcquiringRefundPortTest` 全部）、AC6（`rejectsNonWholeDollarTwdWithoutCallingPay`）。AC2、AC3、AC5 的接线测试、AC7 待查单批次补。

原计划：

| AC | 测试 |
|---|---|
| AC1 | `AcquiringV2PaymentPortTest#initiateCreatesThenStartsAndReturnsFormPost` |
| AC2 | `AcquiringV2PaymentPortTest#successMapsSucceededOrderToSuccessReceipt`；`#queryRejectsForeignBuyerOrReference` |
| AC3 | `AcquiringV2PaymentPortTest#openIsIdempotentByOrderNo` |
| AC4 | `AcquiringV2RefundPortTest#requestMapsStatuses`；`#queryReplaysSameBody` |
| AC5 | `AcquiringModeWiringTest#legacyByDefault`；`#v2WhenConfigured` |
| AC6 | `AcquiringV2PaymentPortTest#rejectsNonWholeDollarTwdWithoutCallingPay` |
| AC7 | `AcquiringPaymentResultServiceTest#confirmsByQueryThenMarksPaidOnce`；`#duplicateReturnsOkWithoutSecondMark`；`#queryFailureAsksForRetry`；`InternalAcquiringResultControllerTest#rejectsUnlistedSource` |
| 联调 | .81 对 166，门店 1121 商城单：付款 → 蓝新测试卡 → 回查（或推送）置已付款 → 退款 |

## §6 对账二 · 设计 → 实现

### 第一批：付款发起与退款（用户 2026-12-04「开始实现付款发起和退款」）

查单（`OrdinaryPaymentPort`）等 near-pay 补 G6、G7 后做，本批不动，仍走旧实现。

| 文件 | 动作 | 对应 |
|---|---|---|
| `pay/pay-api/.../client/AcquiringOrderApi.java` | 新增 | 建单、发起两个接口（设计里的 `AcquiringV2Api`，改名对齐现有 `PaymentInternalApi`） |
| `shop-gateway/.../payclient/port/AcquiringPaymentInitiationPort.java` | 新增 | `OrdinaryPaymentInitiationPort` 的 v2 实现：整数元校验 → 解析 owner → 建单 → 发起 → payParams 转 FormPost |
| `shop-gateway/.../payclient/port/AcquiringRefundPort.java` | 新增 | `OrdinaryRefundPort` 的 v2 实现 |
| `shop-gateway/.../payclient/port/AcquiringCallers.java` | 新增 | 调用方码（MALL / FOOD）与凭据查找 |
| `RemoteOrdinaryPaymentInitiationPort`、`RemoteOrdinaryRefundPort` | 修改 | 加 `mode=legacy`（缺省）条件 |
| `NearPayClients` | 修改 | 注册 `AcquiringOrderApi` |
| `shop-app/src/test/.../AcquiringPaymentInitiationPortTest`、`AcquiringRefundPortTest` | 新增 | Mockito 打桩 near-pay 接口 |

### 偏差说明

- **退款复用已有接口**：现有 `PaymentPort#requestRefund`（`RemotePaymentPort`）走的就是 `POST /internal/pay/v1/refunds`，调用方码按业务类型取（MALL），所以退款不再新建 HTTP 接口，`AcquiringRefundPort` 直接委托它（「先复用」）。
- **owner 解析内联**：没有单独建 `AcquiringOwnerResolver`，也不做 5 分钟缓存，每次发起调一次 `source-links/status`。一笔付款只调一次，缓存收益小，还会带来商户变更后的过期问题。
- **调用方头**：不改全局拦截器 `PayCallerHeaders`。接口方法上显式带 `X-Internal-Caller`，拦截器见到已有调用方头就不覆盖；这与 `PaymentInternalApi` 的做法一致。因此不新增配置 `shop.pay.acquiring.caller`，调用方码由业务类型定（MALL_ORDER 对应 MALL）。
- **凭据必须配置**：与 `RemotePaymentPort` 一样，没有 `shop.pay.internal-caller-credentials.MALL` 就直接报错。.81 上目前只配了 `AI_SHOP_UME`，切 `mode=v2` 前要补 MALL 这一项。166 是开放模式，值不校验，但必须有。
- **凭据只有一种取法**（2026-12-25）：收款（`AcquiringCallers`）原来不分大小写，退款（`RemotePaymentPort`）只认大写键，键写成小写就收得进、退不出，退款停在「退款中」。现在收款、退款、调用方头都走 `pay-api` 的 `InternalCallerCredentials`：写法完全一致的键优先，其次不分大小写与分隔符，空白等于没配。
  - 只写在环境变量 `SHOP_PAY_INTERNAL_CALLER_CREDENTIALS_<码>` 里的，原来绑不进凭据表（Boot 还原不出名字里的横线），现在按 `MALL`、`FOOD`、`shop.pay.internal-caller` 三个码补取。环境变量与配置文件都有时，生效的仍是环境变量那把，和以前一样。
  - 启动时缺 `MALL` 记一条 WARN；开了餐饮、又没开 `shop.order.online-pay.unified` 时，缺 `FOOD` 也记。只警告，不拦启动。没有新增配置键。
  - 测试：`InternalCallerCredentialsTest`。
- **`expireAt`**：按「当前时间 + `shop.pay.acquiring.order-ttl`（缺省 30 分钟）」，没有取订单付款截止时间（D5）。`PaymentOpen` 里没有截止时间，为它再查一次订单不值；near-pay 判断「同一请求」不看 `expireAt`。
- **发起结果映射**：`dispatchStatus=ACCEPTED` 才算成功并给参数。REJECTED、UNKNOWN、CLAIMED 都返回不成功、不给参数，`message` 带状态。商城单会因此报「渠道不可用」；near-pay 业务拒绝时 `message` 带它的错误码。
- **0 元单（FREE 渠道）未处理**：near-pay 建单要求金额大于 0，v2 模式下 0 元单会被拒。旧链路由 near-pay 直接结清。是否改为 ai-shop 本地结清，待定。
- **`mode=v2` 暂不能端到端使用**：本批之后，付款确认（`success` / `query`）仍走旧接口，查不到新链路的单，订单会停在待付款。查单改完之前不要在 .81 打开 `mode=v2`。

### 第二批：查单与商城单支付成功推送（用户 2026-12-04「继续对接商城单支付结果推送」「开始写」）

near-pay 已上线 G6（按 outOrderNo 查单）、G7（回带 platformProduct），见 near-pay `869a3c7d`；商城单推送的签名版见 near-pay origin/v2。

| 文件 | 动作 | 对应 |
|---|---|---|
| `pay/pay-api/.../client/AcquiringOrderApi.java` | 修改 | 新增 `query`（`OrderQuery` 二选一，空字段不发）；`OrderView`、`AttemptView` 加 `platformProduct` |
| `shop-gateway/.../payclient/port/AcquiringPaymentPort.java` | 新增 | `OrdinaryPaymentPort` 的 v2 实现：`success / query / refresh / queryChannel` 都按订单号查；`open` 起初不支持，2026-12-22 随行业单接入补上，见 [TDD-餐饮先付接收单v2](TDD-餐饮先付接收单v2.md) |
| `RemoteOrdinaryPaymentPort` | 修改 | 加 `mode=legacy`（缺省）条件 |
| `shop-gateway/.../paybridge/OrderPaymentResultService.java`、`impl/OrderPaymentResultServiceImpl.java` | 新增 | 推送处理 |
| `shop-app/.../portal/internal/InternalOrderPaymentResultController.java` | 新增 | `POST /internal/payment-results/orders`，复用 `PaymentCollectionSecurity` 验签 |
| `shop-app/src/test/.../AcquiringPaymentPortTest`、`OrderPaymentResultServiceTest` | 新增 | |

**推送契约**（与 pay 会话 12-04 对齐，取代上方「支付成功推送接收」里的草案）：
- 地址 `POST /internal/payment-results/orders`；签名同商户收款推送（`X-Payment-Timestamp / Nonce / Environment / Signature`，HmacSHA256，密钥 `shop.payment-collections.secrets.PRODUCTION`），`eventId=PAYMENT_SUCCEEDED|<payOrderNo>|2`。
- 回执在顶层：`{eventId, payloadSha256, status, receiptNo}`。
- 处理顺序：
  1. 订单不存在，或不是 WAIT_PAY、也不是 PAID：回 IGNORED，记 WARN。
  2. 已是 PAID：回 DUPLICATE。
  3. 否则按订单号回查 near-pay：
     - 回查成功，且金额、payOrderNo 一致：`markPaid`，回 APPLIED。
     - 回查不符：回 409。
     - 回查失败：回 503。
- near-pay 对非 2xx 一律退避重试，12 次后转人工。

### 第二批偏差说明

- **去重不用 `sys_event_consumed`**：按订单状态判 DUPLICATE。`markPaid` 本身幂等，多一张技术表没有收益，也符合「业务库不建技术件」。
- **入账交易号用回查结果的，推送里的 `channelTradeNo` 暂不使用**：`markPaid` 内部会再回查一次并核对渠道与交易号，用推送值会对不上。near-pay 查单补上渠道交易号（G2）后再统一。
- **接收端需要商户收款推送那套密钥**：`PaymentCollectionSecurity` 只在 `shop.payment-collections.enabled=true` 时存在。没开时回 503，让 near-pay 重试，不让应用启动失败。
- **上 .81 前要配的**（要用户批准）：
  - `shop.pay.internal-caller-credentials.MALL`；
  - `shop.pay.acquiring.mode=v2`；
  - 166 放开 MALL 投递（pay 会话）。

### 第三批：商城单能在 v2 下付款（用户 2026-12-22 确认方案）

第一、二批之后，商城单在 v2 下仍付不了：请求不带门店与主体，near-pay 建单要求恰好一家门店；下单时币种写死 `CNY`，而 near-pay 建单要求币种与门店市场一致、入账（`PaymentLifecycleServiceImpl#requireConfirmed`）又核对订单币种。

| 决定 | 做法 |
|---|---|
| 门店、主体 | 发起时按合并支付单号读子单（`ord_store_order` 的 `store_no`、`entity_no`），只在 v2 的 `AcquiringPaymentInitiationPort` 里读；`legacy` 的请求不变 |
| 币种 | v2 下预览与下单都按主体所在市场取（`PricingMarketPolicy`，独立支付形态固定为 `TWD`），付款请求用订单上的币种；`legacy` 仍是 `CNY` |
| 多门店 | 线上付款的单在下单时拒绝，返回 `PAY_MODE_NOT_SUPPORTED`，与线下付款同一条规则。一张支付单只归一家门店，本形态又没有分账，记在第一家会让另一家收不到钱。预览不拦。发起时再挡一次，防切换前建的单 |
| 重复提交 | 沿用 near-pay 按订单号去重：同一张支付单、同一笔未决尝试 |

| AC | 测试 |
|---|---|
| 单店商城单从下单、发起到确认已付，币种 `TWD`；重复发起只有一笔；没付时回查不转已付 | `MallAcquiringPayFlowTest#singleStoreOrderIsPaidOnce` |
| 两家店的线上单下单时拒绝，不留订单 | `MallAcquiringPayFlowTest#multiStoreOnlineOrderIsRejectedAtPlacement` |
| 发起时门店不是恰好一家就拒绝，不调 near-pay | `AcquiringPaymentInitiationPortTest#mallOrderMustBelongToExactlyOneStore` |
| `legacy` 下多门店照常下单、币种仍是 `CNY` | `StoreSplitOrderFlowTest#sameEntityTwoStoresTwoSubOrders` |
| 行业单不变 | `AcquiringIndustryPaymentTest`、`IndustryCheckoutServiceTest` |

| 文件 | 动作 |
|---|---|
| `shop-gateway/.../payclient/port/AcquiringPaymentInitiationPort.java` | 商城单补主体、门店 |
| `shop-core/.../trade/service/impl/OrderServiceImpl.java` | v2 下的币种、多门店拒绝 |
| `MallAcquiringPayFlowTest`（新增）、`AcquiringPaymentInitiationPortTest`、`InMemoryAcquiring`、`StoreSplitOrderFlowTest` | 测试 |

不动库表、端点、权限码、词条和配置项。

**不做与限制**：
- 0 元单在 v2 下仍付不了：near-pay 要求金额大于 0。
- 积分单仍按 `CNY` 落单（积分草稿与付款凭证按 `CNY` 核对），积分在独立支付形态下已停用。
- 切换前建的 `CNY` 待付款单不转换，在 v2 下付不了。
- 已迁移的旧券在订单取消、退款时只认 `CNY`（`LegacyCouponHistoricalReturnServiceImpl`），`TWD` 订单用了这种券会退不回，开放旧券前要先处理。
- `.81` 已开 v2，2026-12-22 只读查过进程参数；[12-04 盘点](./C端商城下单链路-新分库缺表盘点-2026-12-04.md)记录那里缺商城下单的表，没有做真实联调。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-04 | 草稿。near-pay 契约来自 pay 会话 12-04 的答复（Q1–Q8） |
| 2026-12-04 | 用户定 D1（MALL_ORDER）、D2（payOrderNo）、D3（不建映射表，near-pay 按业务订单号定位）、D4（美业缺表并入本次）、D6（接支付成功推送）。D4 的落点方案待用户选 |
| 2026-12-04 | 用户定：美业整理成 issue #77，本次只做零售与支付；推送先对齐既有的「商户收款结果投递」方案，D6 暂缓 |
| 2026-12-04 | 第二批：v2 查单与商城单支付成功推送接收端已实现（契约与 pay 会话对齐） |
| 2026-12-22 | 用户确认第三批方案（商城单门店、主体、币种来源，多门店线上单拒绝），已实现，未部署 |
