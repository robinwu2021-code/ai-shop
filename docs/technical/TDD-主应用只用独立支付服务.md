# TDD-主应用只用独立支付服务

状态：已实现（待部署 81）· 创建 2026-12-03 · 同日改为「删除内嵌支付」
档位：1 · 依据：用户 2026-12-03 决定（下文 §0）· 产出：本文 + 删除 `pay-domain` / `pay-channel` / `pay-portal` / `pay-guard` / `pay-svc`，抽出 `pay-api`
（动了契约：新 ErrorCode `PAY_STANDALONE_UNAVAILABLE` 及三语词条；配置要求变了 —— 不再读 `shop.pay.datasource.*`、
`shop.pay.deployment`，必须绑 `shop.modules.member-marketing.datasource`；一批支付端点下线。不动库表、不加权限码）
上游：[TDD-支付域-双形态部署与装配](design/TDD-支付域-双形态部署与装配.md)（形态 A「内嵌」自本文起废止）·
[TDD-基础包分层与支付双形态](design/TDD-基础包分层与支付双形态.md) §3 ·
[开发计划-支付接入守卫与独立部署](开发计划-支付接入守卫与独立部署.md) M7.4 ·
`deploy/ume/v2-166-release/数据库更新清单.md` §2.7

## 背景

双形态设计（2026-08-31）要求「形态 B 下主应用只留 `pay-api`」。实际上 `ShopApplication` 的组件扫描不分形态，把
`ai.neargo.shop.pay.*`（约 310 个 bean）全部扫进来，`PayDataSourceConfig` 无条件建支付库连接池。于是 81、166 虽然配的是
`standalone`，主应用仍连着支付库（81 连 `nearpay_prod`），结算、积分运营、通道主数据等功能都在**本地读写支付库**，
只有普通订单的发起/确认支付走 near-pay。

第一版（同日）用条件装配把内嵌支付在 standalone 下关掉；用户随后决定「直接清理掉内嵌的方案，统一调用 near-pay 服务」，
并选了「一次全删模块」。本文按删除后的样子写。

## §0 需求（用户 2026-12-03）→ 设计

| # | 用户决定 | 落点 |
|---|---|---|
| R1 | 主应用清理掉内嵌支付，支付只用独立服务 near-pay（`http://192.168.3.80:18093`） | 删除 `pay/pay-domain`、`pay-channel`、`pay-portal`、`pay-guard`、`pay-svc`；契约（DTO、`pay.client.*`、查询接口、`PayCaller` 等）抽成 `pay/pay-api`，包名不变；主应用里直接用本地支付域的类一并删除（§1.2） |
| R2 | 服务端没有接口的功能先下线：没有 bean，或明确的「本形态不可用」，不悄悄走本地库，不做临时方案 | 核心域硬依赖的 SPI 由 `payclient.port` 给出报 `PAY_STANDALONE_UNAVAILABLE`（70135，回显能力名）的实现；其余直接删掉（端点 404） |
| R3 | 市场：暂不考虑，默认台湾，简化方案 | `TaiwanMarketPort`：任何非空市场码都回台湾（TW / TWD / 2 位 / Asia/Taipei / 展示汇率 4.4，取自 `V294__sys_market.sql`），改汇率报不可用 |
| R3a | 用户 2026-12-03「Enable SMS for TW」：市场固定台湾后，所有手机号（含 +86）都按 TW 的短信策略；TW 原缺省不开短信，发码一律 10515 | `V734` 写入 TW 策略「只记录、开短信」（`INSERT IGNORE`，运营已存的不覆盖）；`shop.sms.channel-ready-markets` 缺省改为 `CN,TW`（`SHOP_SMS_CHANNEL_READY_MARKETS`）。**过渡**：用户 2026-12-03 定原则「发送短信只根据手机号前缀或号码判断出的地区，按区号调用不同渠道，与市场无关」；正式方案由基础功能域按区号路由重做（准入与渠道都不依赖 `MarketPort`），与基础功能域已对齐（2026-12-03，其方案 `TDD-短信按号码区号路由.md`）：V734 保留不中和（新路由不再读 `platform.market-phone-policy.*`，自然失效）；`channel-ready-markets` 由基础功能域落地时整键废弃；`MarketPhonePolicyServiceImpl`、`SmsAdmissionPortImpl` 只由基础功能域改 |
| R4 | 会员营销与支付商户句柄没绑定时不再回落到支付三件套 | `ModuleDataSources.unboundTarget` 对二者回 null；`ModuleDataSourceRegistrar`：会员营销未绑定拒绝启动，支付商户未绑定不登记句柄 |

**孤立项**：无。**用户未拍板**：通道目录（`PayChannelMasterPort`）没有接口前按「不可用」处理 —— 收银台列可付通道会失败，见 §1.1。

## §1 下线清单与 near-pay 需要补的接口

「下线」= 没有这个 bean（端点 404）或调用报 `PAY_STANDALONE_UNAVAILABLE`。

### 1.1 核心域仍依赖的 SPI —— 报「不可用」

| SPI | 用在 | 现行为 | near-pay 需补 |
|---|---|---|---|
| `MarketPort` | 定价、商品 SKU、线下单、预约后付、储值、平台配置、触达时区 | **固定台湾**（R3），`saveRate` 不可用 | 市场主数据读写（`sys_market`）；补上后改为远程实现 |
| `PayChannelMasterPort` | 下单与行业收银的可付通道/通道币种、平台主数据、商家支付开通 | **全部不可用** —— ⚠ 收银台列可付通道会失败 | 通道目录：按市场列启用/可付通道、通道币种、支付方式、通道简表 |
| `SettlePort` | 下单支付、结算单生成、售后退款、退款凭据 | `initPayment`、`successPayment` 走 near-pay；其余不可用 | 结算单生成、分账回退、**零售单售后退款**（准备/确认/撤销/派发/刷新）、退款入账、退款凭据、支付币种、按售后单查退款 |
| `PaymentOperationPort` | 收银台支付操作（门店收银、线下收款） | 不可用 | prepare / initiate / query / confirmOffline |
| `SelfOperatedExposurePort` | 主体治理：自营未结算敞口 | 不可用 | 按主体查未结算账单数与金额 |
| `PointsPaymentSnapshotPort` | 积分退款恢复核对已验支付 | 不可用 | 已验支付快照（含按子单的收款路由） |
| `ShipmentSourcePort`（保留） | 物流登记取快照 | 照常；付款人 openid 取不到 → 微信物流键不给（按 SELF） | 「已付支付的付款人 openid + 商户单号」查询 |

行业来源的订单退款走 `OrdinaryRefundPort`（near-pay 远程），不受影响。

### 1.2 删除的能力（端点 404 / 任务不再跑）

| 能力 | near-pay 需补 |
|---|---|
| 结算 / 放款 / 应付 / 提现 / 结算统计 / 银行流水 / 对账 / 退款分账回退（运营端与 B 端结算页、结算批次任务） | 这些查询与操作接口；审批回调 |
| 资金不变量、支付巡检、渠道跟进、渠道消息保留、支付单回填、商户回填/比对、进件轮询等定时任务 | 由 near-pay 自己跑 |
| 积分（运营、商家、买家；订单积分预估） | 积分全套接口（账户/余额、发放、抵扣、退款、协议、规则、资金池、调整、巡检、工作台、对账单） |
| 通道运营与通道消息 | 通道主数据与费率的运营接口；渠道消息查询 |
| 本地支付派发 / 收银台支付操作 | 见 1.1 `PaymentOperationPort` |
| 支付商户镜像与读开关 | 支付商户查询（`PayMerchantQueryPort` 远程版） |
| 微信发货信息上传、运单绑定 | 「已付支付的付款人」查询（同 1.1 `ShipmentSourcePort`） |
| 平台商城收款、线下收款、商城收款恢复 | 商城收款接口；`commerce.mall.payment.enabled=true` 时启动即失败，写明原因 |
| 平台商城资金流水报表 | 按商城查资金流水；`cash()` 报不可用 |
| B 端收款码、收款单、开放应用授权、退款、对账单（`/biz/pay/**`） | 对应 near-pay 接口 |
| 储值写方能力内部口、开放 API 密钥导入 | 已在 near-pay |
| 渠道回调桩（`shop.pay.stub=true`） | 回调直接进 near-pay；测试里由 `support/StubPayCallbackController` 顶替 |
| 接入守卫（pay-guard） | 无：`/biz/pay/**`、`/ops/pay/**` 由三端链认人、端点判权 |

前端仍在调的这些端点登记在 `ops-web/known-mock-endpoints.txt`、`app-known-missing-endpoints.txt` 的「支付域下线」一节；
near-pay 补上并接回一条，就删一行。

## §2 模块设计

1. **pay-api**（新）：只依赖 `shop-base`、`svc-client`。facade 实现删掉，只留同名同包、装嵌套 record 的 final 持有类
   （`PayBizFacade`、`PayAccessOpsFacade`、`LegacyCoupon*`），调用方 import 不变。
2. **装配**：`ShopApplication` 不再有内嵌支付的排除/补扫；`ConditionalOnEmbeddedPay`、`EmbeddedPayConfiguration`、`PayDataSourceConfig` 删除。
3. **远程实现**（shop-gateway `payclient/port`）：`StandaloneSettlePort`、`TaiwanMarketPort`、`StandalonePayPortsConfiguration`、
   `StandalonePayChannelMasterPort`、`StandalonePaymentOperationPort`。
4. **网关**：`BizGatewayEnd`、`PayOpsGatewayEnd` 去掉 `GuardFilters`；`OpsApiKeyRoutes` 去掉 `GET /ops/settle/pay-channels`。
5. **物流**：`ShipmentSourcePortImpl` 不再读支付流水。
6. **数据源句柄**（shop-store-mybatis）：见 R4。
7. **错误码**：`ErrorCode.PAY_STANDALONE_UNAVAILABLE(70135, err.pay.standalone_unavailable)`，中 / 英 / 阿三语。
8. **集成登记**：`IntegrationRegistry` 的 pay 固定报 `standalone`。

## §3 部署（81、166）

- 启动参数**删掉** `shop.pay.datasource.*`、`shop.pay.deployment`（不再读；留着会让人以为它生效）。
- **必须**有 `shop.modules.member-marketing.datasource`（81 已绑 `member81` → `n_member`；166 部署前核对）。没绑启动即失败，报错写明。
- `shop.modules.payMerchant.datasource` 不需要（不登记）。
- `shop.services.targets.pay` 照旧指向 near-pay。
- 短信：`SHOP_SMS_CHANNEL_READY_MARKETS` 若显式配了，必须含 `TW`；V734 随 Flyway 自动执行。运营若早已把 TW 策略存成「不开短信」，V734 不覆盖，要在运营端打开。
- `scripts/deploy-backend.sh pay-svc` 不再可用：near-pay 在它自己的项目里发。

## §5 验收（实现 → 需求）

| 需求 | 测试 |
|---|---|
| R1 | `PayStandaloneAssemblyTest`（上下文不配支付库即可启动，没有内嵌支付 bean）；全 reactor 编译通过即证明主应用不再引用 `pay-domain` 等 |
| R2 | `PayStandaloneAssemblyTest#standaloneSpisAreExplicit`；`PlatformMallReportingTest`、`OpsPlatformMallControllerTest`（资金流水报不可用） |
| R3 | `PayStandaloneAssemblyTest#standaloneSpisAreExplicit`（`find("CN")` 回 TWD、空码回空） |
| R4 | `ModuleDataSourceRegistrarTest#unbound_member_marketing_fails_startup_and_pay_merchant_is_not_registered` |
| 下单付款主路径 | 场景测试用进程内假 near-pay（`support/FakeNearPay`，顶替 `OrdinaryPaymentInitiationPort` / `OrdinaryPaymentPort`）走 `/pay` → 付完 → `/pay-result` |

## §6 实现记录

见提交说明。测试：删掉只验内嵌支付行为的用例（积分、结算、零售售后退款、储值/权益写方、双进程等约 290 个类）；
保留的场景改用 `FakeNearPay`。
