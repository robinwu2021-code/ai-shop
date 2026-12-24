# TDD-餐饮先付接收单v2

状态：代码完成（2026-12-22，方案经用户批准），未部署；真实 near-pay 与真实渠道未验
上游：[TDD-餐饮先付开放前补齐](TDD-餐饮先付开放前补齐.md) §7.2 第一项、[TDD-订单支付改走near-pay收单v2](TDD-订单支付改走near-pay收单v2.md)
创建：2026-12-22

档位 1：改对 near-pay 的调用，.81 要改配置。不动库表、权限码、i18n、端上接口。

## §0 对账一 · 需求 → 设计

| AC | 需求（`shop.pay.acquiring.mode=v2`） | 落点 |
|---|---|---|
| AC1 | 餐饮先付单能发起，拿到渠道参数；登记与发起是同一张支付单 | `AcquiringPaymentPort#open`、`AcquiringPaymentInitiationPort` |
| AC2 | 重复点付款不产生第二张支付单、第二笔尝试 | near-pay 按订单号幂等；`IndustryCheckoutServiceImpl#pay` |
| AC3 | 发起结果不明时先查单；仍未付可以再取同一笔的参数 | `IndustryCheckoutServiceImpl#pay`、`#queryPayment` |
| AC4 | 撤单、超时、店员当面收清后，关掉的是同一张支付单 | `PaymentPort` 的 v2 实现 |
| AC5 | 已付的单不能再发起；付清后订单转已付，只转一次 | `IndustryCheckoutServiceImpl` |
| AC6 | 退菜退款能找到这张支付单 | `PaymentPort` 的 v2 实现 |
| AC7 | `legacy` 行为不变；商城单发出的请求不变 | 新实现只在 `v2` 下装配 |

## §1 现状

以下来自读代码（near-pay 看 `origin/main` 与 166 发布过的 `a0b20841`），没有在 .81 或 166 上实测。

1. **行业单会先卡在 `open` 之前。** `pay` 先调 `openPayOrder`，走 `POST /internal/pay/v1/payments`。near-pay 从 2026-12-04 起对 `/internal/pay/v1/payments` 及其下的查单、关单默认回 410（`LegacyPaymentEntryGate`）。只补 `open` 仍然付不了。
2. **关单也走 v1**，同样 410。关单在事务提交后执行，失败只记日志，所以订单取消后支付单还开着。
3. **业务类型对不上。** 关单、退款按 `FOOD_CHECK`（或统一开关打开后的 `PAY_GROUP`）找单；v2 的发起、查单、退款端口写死 `MALL_ORDER`。照抄商城单，关单和退款会找不到支付单。
4. **回执核对过不了。** v2 查单不回 `entityNo`，还没发起时也没有渠道码，`matched` 会判冲突。
5. **发起失败后没有出路。** 状态进 `UNKNOWN` 后只查单，不再取参数。这对旧接口是对的；v2 的 `start` 会返回同一笔未决尝试，可以安全重取。
6. **商城单在 v2 下也付不了，不能当参照。** 它同样先调 v1 建单；而且普通商城单传给发起端口的 `PaymentOpen` 没有门店、没有主体，币种默认 `CNY`，`owner()` 会回 `BAD_REQUEST`。真实商城单在 v2 上的入账联调没有完成记录。

## §2 方案

### 一张支付单，一个业务类型

行业单的建单、发起、查单、关单、退款都用 `OnlinePaymentService#bizType(true)` 这一个来源。.81 打开 `shop.order.online-pay.unified`，行业单即为 `PAY_GROUP`：

| 选择 | 凭据 | 结果推送 | 结论 |
|---|---|---|---|
| `PAY_GROUP` | 已有的 `MALL` | `STORE_ORDER.*`，ai-shop 已能收 | **建议** |
| `FOOD_CHECK` | 要新配 `FOOD` | `FOOD.*`，ai-shop 的 MQ 消费端不认，会进死信 | 不用 |
| `MALL_ORDER` | 已有 | `MALL.*` | 不用；要改掉关单与退款现有的口径 |

### 流程

1. 冻结付款请求，状态 `OPENING`（不变）。
2. `open` → `POST /v2/payments`，`outOrderNo` 是合并支付单号。返回的 `payOrderNo` 存进 `payment_out_trade_no`。超时就停在 `OPENING`，下次重放拿回同一张。
3. `initiate` → 同样的建单请求（重放）→ `/v2/payments/start`。单号与第 2 步不同即报冲突。
4. 结果不明 → `UNKNOWN`。再次点付款时先查单：
   - 已付：转已付，不再发起；
   - 已关：状态 `CLOSED`，不再发起；
   - 未付：再调一次 `start`，由 near-pay 返回原来那笔尝试；渠道已明确失败的，由它在同一张支付单下另开一笔。
5. 最后一条只对 v2 放开：发起端口加一个「可安全重发」标记，默认否，`legacy` 仍然只发一次。

### 改动

| 动作 | 文件 | 说明 |
|---|---|---|
| 改 | `AcquiringPaymentPort` | 实现 `open`；查单先按 `MALL_ORDER`，查不到再按行业单的类型，商城单仍是原来那一次请求 |
| 改 | `AcquiringPaymentInitiationPort` | 新方法 `initiateIndustry` 用行业单的类型；商城单走原来的 `initiate`，不变 |
| 新增 | `AcquiringPayOrderPort`（`PaymentPort` 的 v2 实现） | 建单返回空（由上面两步建，避免建两张）；查单、关单走 v2；退款沿用 `/v1/refunds`，这个入口没有下线 |
| 改 | `AcquiringRefundPort` | 退款先按 `MALL_ORDER`，near-pay 回查无此单再按行业单的类型 |
| 改 | `PayClientConfig` | 按 `mode` 二选一装配 |
| 改 | `OrdinaryPaymentInitiationPort`、`IndustryCheckoutServiceImpl` | 重发标记；回执没带主体、未付时没带渠道码不算冲突，金额、币种、单号照旧核对 |

不需要交易库 DDL。美业共用 `IndustryCheckoutServiceImpl`，不改美业代码。

### 不做

- 商城单在 v2 下付不了（§1 第 6 条）。公用的 v1 调用会顺带修好，缺门店与币种那部分另立任务。
- 0 元先付单：near-pay 不收 0 元建单，v2 下仍不能走线上付款。
- **台币带角分的单**：near-pay 对台币只收整元，应付 99.60 元这种单 v2 下发起会被拒，结帐单停在「结果未知」。打开前要保证门店的菜价、折扣算出来是整元，或另定取整规则。
- 端上重试要沿用同一个 `Idempotency-Key`；换新键会被当成另一次付款而拒绝。

### .81 打开前要配

| 配置 | 说明 |
|---|---|
| `shop.order.online-pay.unified=true` | 行业单用 `PAY_GROUP`。**全店共用，商城单也受影响，打开前要连商城单一起验**，见下 |
| `shop.pay.internal-caller-credentials.MALL` | 12-11 已配，打开前确认还在 |
| near-pay 的 `STORE_ORDER` 投递目的地 | 打开前确认 166 上已列出并配好 |
| `shop.inventory.stock-authority=INVENTORY` 与独立库存服务 | `run.sh` 现在是 `PLATFORM`，行业单付款会直接拒绝 |
| 交易库的 `ord_industry_order_source` | 12-04 的记录说 `n_trade_full` 没有这张表；打开前只读核对 |

### 统一开关对商城单的影响

`shop.order.online-pay.unified` 不分行业。打开后，v2 下商城单仍以 `MALL_ORDER` 发起，变的是下面几处：

| 动作 | 打开后 | 依据 |
|---|---|---|
| 关单 | 先按 `PAY_GROUP` 关，查无再按 `MALL_ORDER` 关 | `AcquiringIndustryPaymentTest`；near-pay 业务类型不符回 `PAY_ORDER_NOT_FOUND`（读代码，`origin/main` 与 `a0b20841` 一致） |
| 按支付单退款 | 先按 `PAY_GROUP` 查，查无用 `MALL_ORDER` 退 | 同上 |
| 关单后才到账的退回 | 用到账记录里存的业务类型，不看开关 | 读代码，`LateCollectionReturnJob` |
| 售后退款 | 与开关无关：商城单这条路现在就不可用，`StandaloneSettlePort` 没有实现 | 读代码 |

打开前在验收环境用商城单各验一次：发起、付款后转已付、未付关单、关单后到账自动退回。商城单在 v2 下的发起要先由另立的任务补好。

## §5 对账三 · 测试

2026-12-22 本机结果，都没有失败：

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC2、AC4、AC5 | `AcquiringIndustryPaymentTest`：同一张单、重复不新增、金额变了拒绝、已付不能再发起、关的是同一张、按 `mode` 只装一个 `PaymentPort`、统一开关下商城单的关单与退款 | 8/8 |
| AC7 | `AcquiringPaymentPortTest`、`AcquiringPaymentInitiationPortTest`、`RemoteOrdinary*Test`：商城单请求与 `legacy` 不变 | 4/4、5/5、6/6 |
| AC6 | `AcquiringRefundPortTest`、`OnlinePaymentServiceTest`、`RefundFinancialOwnerServiceTest` | 5/5、3/3、1/1 |
| AC2、AC3、AC5 | `IndustryCheckoutServiceTest`：不明后先查单再取同一笔参数、已付已关不再发起、`legacy` 只发一次 | 15/15 |
| AC3 | `DiningCheckoutServiceTest`：重放同一次付款不另起一笔 | 过 |
| 整条，v2 | `FoodPrepayAcquiringFlowNativeIT`：第一次发起丢应答 → 重试拿到参数 → 付清 → 受理 → 开工 → 退一道菜；另一条撤单 | 3/3 |
| 整条，`legacy` 假端口 | `FoodPrepayFlowNativeIT` | 4/4 |

`ArchitectureTest` 有 2 条不过，点名的是 `StoreOrderCollectionRefunds`、`StoreOrderCollectionStatuses`、`StoreOrderOpenCollections`、`OnlinePaymentService`，本次都没有改。

没有验：near-pay 真接口的 HTTP 编解码与鉴权、真实渠道。没有做真实扣款。

## §6 对账二 · 实现与方案的偏差

- **识别行业单用单独的方法，不看 `entityNo` 是否为空。** `OrdinaryPaymentInitiationPort` 加 `initiateIndustry`，缺省就是 `initiate`，`legacy` 不受影响。
- **`AcquiringRefundPort` 也要改。** 方案只写了 `PaymentPort`；行业单另有一条退款路径经过这个端口，原来写死 `MALL_ORDER`，退款会找不到支付单。
- **订单已付、已取消或过了付款截止时间，不再建支付单、也不再发起。** 这条在 `IndustryCheckoutServiceImpl`，`legacy` 同样生效：只少发请求，不多发。
- **没配凭据的调用方不去查。** 切到统一口径后，关单仍会按旧类型 `FOOD_CHECK` 找一次；`FOOD` 没有凭据，就不可能有它建的单，直接当作查无。
- **餐饮结帐单也要改（`DiningCheckoutServiceImpl#customerPay`）。** 它原来只在第一次点付款时交给交易核心，之后只查单，核心里的「重取参数」走不到，顾客会一直停在「结果未知」。现在重放同一次付款也交给核心判断；冻结的命令不变，`legacy` 下核心仍只发一次。
- 整链测试用的是进程内的 near-pay 接口（`InMemoryAcquiring`），规则照 near-pay 代码写。HTTP 编解码、签名和真实渠道没有覆盖。

## §7 补充：支付方式、跳回地址、外带当面收款（2026-12-22，先付后吃 B 包）

- **支付方式**：`IndustryCheckoutPort.ChannelVO` 加 `name`，结帐单的 `payMethods` 只取 `available` 的。能不能付沿用 `channelViews` 的判断（通道启用、可付、币种一致、这家店有生效的收款号）；目录取不到时是空列表，结帐单照常返回，这时发起付款会被拒。
- **跳回地址**：`customerPay` 按 `shop.food.h5.return-origins`（环境变量 `SHOP_FOOD_H5_RETURN_ORIGINS`）核过后，经 `PayCommand.returnUrl` 传到 `OrdinaryPaymentInitiationPort.initiateIndustry(request, returnUrl)`。不进冻结的支付内容和请求摘要；重放换了地址仍是同一笔，用第一次的地址。
- **near-pay 还收不到跳回地址**：`AcquiringOrderApi.StartOrder` 与 near-pay 自己的 `InternalOrderPort.StartOrder` 都没有这个字段，上面那个方法现在直接忽略它。要补：两边的 `StartOrder` 各加可空 `returnUrl`，near-pay 把它放进通道参数的 `returnUrl`，并在自己那边再核一次来源；之后在 `AcquiringPaymentInitiationPort` 覆盖这个方法。
- **顾客自己下的外带、店员当面收款**：原来只有结帐单收尾这一条路，当面收款不经过它，批次一直停在「待付」。现在零售已付后问交易核心 `counterPaidReady`：是当面收清、库存也确认给它了才受理；库存还没确认就补确认同一份预占（幂等），没成等下一轮。线上付的仍由结帐单收尾。
