# TDD-主应用对接near-pay-v2

状态：S1–S3 已实现（用户 2026-12-03「確認，開始做」）；S4–S6 未开始 · 创建 2026-12-03
档位：1 · 依据：用户 2026-12-03「确认对接」「清理完内嵌的支付，要开始对接 nearpay 微服务」「要进行封装，整理对接的功能清单，然后再执行」
上游：[TDD-主应用只用独立支付服务](TDD-主应用只用独立支付服务.md)（内嵌支付已删，分支 `pay-standalone-only`）·
near-pay 侧对照：near-pay 仓库 `docs/database/v2/ai-shop接口对照-2026-12-03.md`（pay-v2 会话出，v2 分支未提交）·
调用方清单：会话共享笔记 `near-pay-接口清单-shop-app-31d0d435a.md`（284 条逐条）
（动了契约：应用授权改调 near-pay v2 路径；near-pay 地址统一由服务发现给出，去掉三处独立 base-url 配置。不动库表、不加权限码）

## §0 需求 → 设计

| # | 需求 | 落点 |
|---|---|---|
| R1 | 主应用对接 near-pay 微服务（测试环境 Nacos 服务名 `near-pay-test`，166:18083；生产 `near-pay`，.80:18093） | 地址只走服务发现 `PAY`（§2.1-②）；环境差异只在 `shop.nacos.services.PAY` 一个键 |
| R2 | 先封装：所有 near-pay 调用收进一层 | `payclient.nearpay` 封装层（§2.1）：客户端只建一处、认证头一处、错误翻译一处、「暂不可用」一处 |
| R3 | 先整理对接功能清单，确认后再执行 | §1 功能清单；§2.2 分步计划，每步可单独上线 |

## §1 对接功能清单

状态说明：**通** = near-pay v2 路径和参数不变，本次不改调用；**改** = 要改调用；**缺** = near-pay 没有接口，保持下线；
**166** 列 = near-pay-test 现在能否真跑通（受新收单库数据、网络、调用方登记限制）。

### 1.1 已在调用、路径不变（约 270 条）

| 功能 | 端 / 入口 | near-pay 接口 | 状态 | 166 |
|---|---|---|---|---|
| 普通订单收款：发起、开单、查询、刷新、成功查询、渠道查询 | C 端下单付款、付款结果回查、`order-paid-remote-recon` | `/internal/pay/payments/*` | 通 | ✗ 渠道/产品目录为空，路由失败；等目录有数据 |
| 普通订单退款：请求、查询 | 行业来源订单售后 | `/internal/pay/refunds/request|query` | 通 | 有支付单后可用 |
| 代客收款、收款码、付款链接、v1 下单 | B 端收银、运营 | `/internal/pay/v1/payments`、`/internal/pay/v1/biz/stores/{storeNo}/**` 其余 23 条 | 通（`payments` 请求体 `storeId` 仍接受） | ✗ 同收款 |
| 储值（发行方、方案、充值、钱包、核销报价、迁移等） | B 端储值、C 端钱包、下单抵扣 | `/internal/pay/stored-value/**` 100 条 | 通 | ✓ 未迁表 |
| 权益 / 券（目录、发放、使用、查询、批次、码、异常、对账、生命周期、旧券迁移） | 运营、B 端、C 端、下单 | `/internal/pay/entitlement/**` 91 条 | 通 | ✓ |
| 结算发票、费率 | 运营端 | `/internal/pay/settle-invoices/**`、`/internal/pay/fee-rules/**` 5 条 | 通 | ✓ 读口 |
| 商户进件、主体资料、来源关联、门店认领、门店同步 | B 端开通支付、建店、门店变更 | `/internal/pay/v2/**`（source-links、store-claims、store-projections/sync）、`entity-profiles` 13 条 | 通（`entity-profiles` 需 near-pay 开 `near-pay.entity-profiles.enabled=true`） | ✓ 新库从空重建 |
| 运营支付查询与动作（订单、收款码、应用、通知、日志、密钥…） | 运营端 | `/internal/pay/v1/ops/**` 13 条 | 通（`orders`、`qr-codes` 的 `storeId` 仍接受） | ✓ |
| 进件 / 通道账户认领转发 | B 端 | 转发器 → `/biz/pay/v2/**`（55 条路由） | 通 | ✓ |
| 报表支付事实 | 报表 | `report-facts/snapshot` | 通 | ✓ |

### 1.2 必须改（near-pay v2 不再支持旧调用）

| 功能 | 现调用 | v2 行为 | 改为 |
|---|---|---|---|
| B 端门店应用授权：查、授权、撤销 | `GET/POST/DELETE /internal/pay/v1/biz/stores/{storeNo}/app-grants[/{id}]` | 固定 409 | 授权：内部口 `POST /internal/pay/v2/biz/stores/{storeNo}/app-grants/{appNo}`；查、撤销：v2 只有会话认证的 `GET /biz/pay/v2/stores/{storeNo}/app-grants`、`POST …/{appNo}/revoke`（按 appNo，不再用数字授权 id）→ **待定 D4** |
| 运营退款审批结果回写 | `POST /internal/pay/v1/ops/refunds/{payRefundNo}/approval-outcome`（`PayRefundReviewApprovalSubject`） | v2 没有 | 先下线（报 `PAY_STANDALONE_UNAVAILABLE`），near-pay 新增或改走审批回调后接回 |

### 1.3 近期可接回（near-pay 已有或小改即有）

| 功能 | 现状 | near-pay | 接法 |
|---|---|---|---|
| 收银台可付通道（`PayChannelMasterPort`）⚠ 最急 | 报不可用，收银台列通道失败 | 内部目录读口 pay-v2 正在补（12-03 开工，路径与返回结构待告知） | 新口上线后实现远程版；**建议按门店查实际开通方式**（D3） |
| 收银台 prepare / initiate / query（`PaymentOperationPort`） | 报不可用 | 已有 `/internal/pay/payments/*` 或 v2 下单三件套 | 实现远程版 |
| 收银台线下确认 confirmOffline | 报不可用 | 需新增（1–2 天） | 新口上线后接 |
| 积分退款恢复的已验支付快照、微信发货的付款人 openid | 报不可用 / 按 SELF | 需新增只读口（约 1 天） | 新口上线后接 |
| 运营：结算、放款、提现、对账差异、渠道账单、通道主数据、渠道费率、渠道消息、支付商户 | 404（已下线） | `/pay-ops/v2/**` 已有 | 打开网关透传 `shop.gateway.ops.pay-ops-proxy.enabled`；**ops-web 页面改调 `/ops/pay-ops/v2/**`**（前端工作，另开） |
| B 端：收款码、收款单、应用授权、成员、终端 | 404（已下线） | `/biz/pay/v2/**` 已有 | 打开 `shop.gateway.biz.pay-proxy.enabled`；**b-app 页面改调 `/biz/pay/v2/**`**（前端工作，另开） |
| 平台商城收款 | 启用即拒绝启动 | `/internal/pay/v1/platform-mall/**` 15 条已有 | 恢复 `ShopMallPlatformPaymentAdapter` 的远程版 |

### 1.4 继续下线（near-pay 没有，或要先定归属）

| 功能 | 依赖 |
|---|---|
| 零售售后退款两阶段、按售后单查退款、退款凭据、结算单生成、分账回退 | near-pay P4 结算（暂停中） |
| 自营未结算敞口 | P4 |
| 平台商城资金流水、结算统计、银行流水、应付 | near-pay 逐项评估 |
| 积分全套（运营、商家、买家） | **D1** 归属未定（near-pay 里 0 条） |
| 市场主数据（现固定台湾） | **D2** 归属未定 |

## §2 封装设计与改造计划

### 2.1 封装层 `ai.neargo.shop.payclient.nearpay`（shop-gateway）

现状问题：
- 约 16 个类各自 `InternalHttp.client(ServiceName.PAY, …)` 建客户端，超时、拦截器各写各的；
- 3 处不走服务发现：`BizOnboardingForwarder`、`PayChannelAccountClaimForwarder` 读 `NEARPAY_BIZ_ORIGIN`，`NearPayStoreSyncConsumer` 读 `shop.nearpay.store-sync.base-url`。切 `near-pay-test` 时这三处不会跟着切，最容易配错；
- 「暂不可用」散在 6 个 `Standalone*Port` 和 `PlatformMallReporting` 等处；
- 留着无人实现的接口（如 `OpsBankFlowAppService`、`OpsPayableAppService`）。

设计：

| 件 | 职责 |
|---|---|
| ① `NearPayClients`（`@Configuration`） | 唯一建客户端的地方：每个 HTTP Interface（`PayInternalApi`、`PayBizInternalApi`、`PayOpsInternalApi`、`PaymentInternalApi`、`PaySourceLinkApi`、`PayEntityProfileApi`、`SandboxPaymentReadApi`、报表）各一个 bean，统一超时（默认 5s，报表 10s），统一挂 `PayCallerHeaders`、调用来源、网关签名。业务类只注入接口 bean，不再自己建 |
| ② 地址 | 只用 `ServiceLocator` 的 `PAY`：Nacos `shop.nacos.services.PAY`（生产 `near-pay`、测试 `near-pay-test`），回落 `shop.services.targets.PAY`。两个转发器和门店同步改用同一解析，删掉 `NEARPAY_BIZ_ORIGIN`、`shop.pay.biz-onboarding.base-url`、`shop.pay.channel-account-claims.base-url`、`shop.nearpay.store-sync.base-url` |
| ③ 认证 | 一处给齐三样：`X-Internal-Token`（**near-pay 校验**：储值、权益、来源关联、门店同步、进件资料、普通收付退、结算发票等内部端点经 `InternalServiceResponses.invoke` 比对，值须与 near-pay 的 `shop.services.internal-token` 相同）、`X-Internal-Caller` / `X-Internal-Credential`（`PayCallerHeaders`）。启动时缺令牌或调用方码就记 WARN |
| ④ 错误 | `NearPayErrors` 一处翻译：near-pay 业务错误码原样透给前端（现 `PortResult` / `PayBizException` 的做法收拢到这里）；连不上 / 超时 → 统一错误码并带服务名；409「接口已迁到 v2」单独识别并记 ERROR（防再出现 1.2 那种情况） |
| ⑤ 能力开关 | `NearPayCapabilities`：§1.3、§1.4 每项一个能力名，未接回时统一抛 `PAY_STANDALONE_UNAVAILABLE`（回显能力名）。接回一项 = 换成远程实现 + 从清单删一行。6 个 `Standalone*Port` 改为用它 |
| ⑥ 清理 | 删无实现、无调用的 `payclient` 接口 |

不变：`pay-api` 里的 HTTP Interface、DTO、路径常量（包名不变）；业务侧的 SPI（`SettlePort`、`PayChannelMasterPort` 等）签名不变。

### 2.2 分步计划（每步单独提交、可单独部署到 81）

| 步 | 内容 | 依赖 | 验证 |
|---|---|---|---|
| S1 | 封装层 ①–④、⑥：客户端收口、地址统一、认证与错误收口。**行为不变** | 无 | `PayStandaloneAssemblyTest` 增「每个 near-pay 客户端都来自 `NearPayClients`」「三处转发 / 同步走 `PAY` 解析」；现有收款、储值、权益场景测试不回归 |
| S2 | 能力开关 ⑤；运营退款审批回写下线 | S1 | `standaloneSpisAreExplicit` 扩到全部能力名 |
| S3 | 应用授权改 v2（按 D4 结论） | S1、D4 | 新增 `BizAppGrantRemoteTest`：授权按 appNo、撤销按 appNo、查询走 v2 |
| S4 | 81 切 `near-pay-test`：`shop.nacos.services.PAY=near-pay-test` | 166 防火墙与 `NEARPAY_INTERNAL_ALLOWED_IPS` 加 81、166 登记 ai-shop 调用方码与凭据、166 的 `shop.services.internal-token` 与 81 配同一把（pay-v2 / 用户安排） | 81 上逐区冒烟：储值、权益、门店同步、进件可用；收款按 166 目录数据情况 |
| S5 | 逐项接回 §1.3（近期可接回）：通道目录 → 收银台操作 → 付款人 / 快照 → confirmOffline → 平台商城收款 | near-pay 各口上线 | 每项一个远程实现测试 + 从能力清单删一行 |

> **S5 · 通道目录的 near-pay 契约**（pay-v2 2026-12-03 告知；near-pay 提交 `09d1f3d8`，本地未推、166 未部署）：
> - 接口：`GET /internal/pay/v2/catalog/channels?market=TW`（market 为空 = 全部地区，未知地区 400）；`GET …/catalog/channels/{channelCode}`（没有返回 404）。
> - 鉴权与入口：`X-Internal-Token`；走内部入口的来源 IP 白名单。
> - 每项字段：`channelCode, name, market, channelType, status, enabled, payable, sortNo, currencies[], payMethods[], products[]`。
> - 映射到 `PayChannelMasterPort`：
>   - `enabledChannels` = `enabled`；`payableChannels` = `payable`；
>   - `currencyOf` 在恰好一个币种时取它，否则 null；
>   - `payMethodsOf` = `payMethods`；`enabledBriefs` = `enabled` 项。
> - 这是实例级目录，没有门店维度（D3 仍要按门店查）。166 的收单库目录没数据前回空数组。
| S6 | 前端改调 v2：ops-web `/ops/pay-ops/v2/**`、b-app `/biz/pay/v2/**`，打开两个透传开关 | S1；前端会话 | 前端契约闸门（`check-ops-contract`、`check-app-contract`）基线随之变短 |

**生产**：只在 S4 之后、near-pay 生产实例同版后另议；本计划不改生产的 `shop.nacos.services.PAY`。

### 2.3 待用户决定

| # | 问题 | 建议 |
|---|---|---|
| D1 | 积分归谁（near-pay 现在 0 条） | 待定；未定前保持下线 |
| D2 | 市场主数据归谁 | 待定；未定前固定台湾 |
| D3 | 收银台「可付通道」按市场列全量通道，还是按门店查实际开通方式 | 按门店查（near-pay 建议，也更准） |
| D4 ✅ 已按建议执行（near-pay `b89aa4b5`） | 门店应用授权的查询、撤销：请 near-pay 补内部口（与授权同在 `/internal/pay/v2/biz/stores/{storeNo}/app-grants/**`），还是 b-app 直接走 `/biz/pay/v2` 透传 | 请 near-pay 补内部口（ai-shop 侧仍由三端链认人、端点判权，不依赖透传开关） |
| D5 ⚙ 代码已就绪，开不开待定 | 两个转发器（`BizOnboardingForwarder`、`PayChannelAccountClaimForwarder`）转发的是用户令牌，原要求 near-pay 地址为 https（本机除外）；`near-pay-test` 在 166 是 `http://…:18083` | 已实现：`base-url` 留空时每次按 `PAY` 现查（与透传同源），内网 IPv4 明文只在 `shop.pay.forwarders.allow-private-http=true`（`NEARPAY_FORWARDERS_ALLOW_PRIVATE_HTTP`）时放行，缺省关、按连不上回 502。**81 上开这个开关，还是给 near-pay-test 上 https，仍由用户定** |

## §5 验收（实现 → 需求）

| 需求 | 测试 |
|---|---|
| R1 | S4 在 81 的逐区冒烟记录；`PayStandaloneAssemblyTest#nearPayClientsComeFromOnePlace`（客户端只在 `NearPayClients` 建、门店同步不再有单独地址）；`NearPayStoreSyncTest#addressFollowsServicePayAndMissingAddressIsRetried` |
| R2 | `PayStandaloneAssemblyTest#standaloneSpisAreExplicit`（退款复核回写、应用授权查询 / 撤销报不可用并回显能力名）；`BizAppGrantRemoteTest`（授权走 v2 内部口、按 appNo、首次授权版本 0；near-pay 拒绝不吞） |
| R3 | 本文 §1 经用户确认 |

## §6 实现记录

**S1**（封装层）：
- 新增 `payclient.nearpay.NearPayClients`：9 个 near-pay HTTP Interface 的唯一出处，统一超时（5s，报表 10s）、调用方头、启动自检（缺令牌 / 调用方码记 WARN）。`PayClientConfig`、`RemoteBiz/OpsPaymentAppService`、`RemoteCollectingAccountPort`、`PaymentReadRouter`、`RemotePaymentReportFactsPort` 不再自己建客户端。
- 门店同步 `NearPayStoreSyncConsumer` 每次按 `ServiceLocator` 的 `PAY` 现查地址，没地址按可重试处理。删掉 `shop.nearpay.store-sync.base-url`（部署参数里有的要删，留着也不再生效）。
- 两个转发器按 D5 暂不改。
- 删掉无实现、无调用的 6 个接口：`OpsBankFlow` / `OpsPayable` / `OpsPayoutList` / `OpsWithdraw` / `OpsRefundSplitBack` / `OpsSettleStats` `AppService`。
- ④ `NearPayErrors` 未单独抽：现有 `RemoteBizPaymentAppService.unwrap`（v1 `PortResult`）与新增 `unwrapV2`（v2 门户壳）已覆盖两种回包。409「已迁 v2」的识别随 S5 第一个踩到的口再加。

**S2**：新增 `payclient.nearpay.NearPayCapability`（能力名枚举，`unavailable()` 抛 `PAY_STANDALONE_UNAVAILABLE`）。6 个 `Standalone*Port`、`TaiwanMarketPort`、`PlatformMallReporting` 改用它，回显文字不变。运营退款复核结果回写下线：`RemoteOpsPaymentAppService.applyRefundApproval` 报不可用，`PayOpsInternalApi.applyRefundApproval` 删除。

**S3**（含 D4，near-pay 提交 `b89aa4b5` 补齐内部查询 / 撤销口）：
- 新增 `pay.client.PayBizV2InternalApi`，回包是 near-pay 门户壳 `V2Response`，三个口：
  - 授权 `POST …/app-grants/{appNo}`；
  - 查询 `GET …/app-grants?operatorNo=`，含已撤销的；
  - 撤销 `POST …/app-grants/{appNo}/revoke`。
- 授权与撤销的 `expectedVersion` 取查询回的当前版本，没授权过为 0。
- 删掉 `PayBizInternalApi` 的 v1 三口（v2 固定 409）。
- **端点变更**：`DELETE /biz/payment/app-grant/{id}` → `/{appNo}`。b-app 的 `mPayRevokeGrant` 改传 appNo，列表去重也按 appNo；`PayAppGrant.id` 恒为 null。

**S5 · 通道目录**：
- 新增 `pay.client.PayCatalogInternalApi` 与 `payclient.port.RemotePayChannelMasterPort`，替换掉报不可用的 `StandalonePayChannelMasterPort`；能力名 `CHANNEL_CATALOG` 删除。
- 市场码经 `MarketPort` 归一到台湾，空 = 全部地区。
- 映射：`currencyOf` 只在恰好一个币种时给值；没有的渠道（404）给 null 或空列表；其他失败照常抛。
- 前提：near-pay 部署 `09d1f3d8`，且收单库目录有数据，否则列表为空。
- 测试：`RemotePayChannelMasterPortTest`。

**修红测（删内嵌支付后的全量回归，基线 `4668199f0`）**：
- 场景测试的 near-pay 替身（`shop-app` 测试 `support/FakeNearPay*`，`@Primary`，业务代码不变）：通道目录、支付单建单 / 查单 / 关单、主体渠道账户、收款就绪、权益 / 储值能力就绪（按原内嵌读的同一组开关回答，缺省关）、门店换品牌的储值影响（如实回「无储值」）。
- 只验已下线能力的用例删除：零售售后退款执行与退款回调、支付单表、进件轮询与开户写方式、市场主数据写、自营敞口清单、结算收据、权益 / 储值 / 积分写方、旧券迁移、微信发货上传与付款人 openid、按券归属拒券（归 near-pay）。架构测试的基线清单同步删去已不存在的端点、表名与文件。
- **两处主代码修正**（删内嵌后 `/pay-result` 成了确认支付的唯一路径才暴露）：
  - `MerchantPortImpl.accruePayQuota`：小微额度累加的 UPDATE 绕开数据域，与同方法里的读同口径。此前在买家请求里被数据域过滤成 0 行，抛「额度累加未落库」，订单停在「暂未确认支付」—— 81 上有收款号的门店会遇到。
  - `StoreRelinkPrecheck`：near-pay 的 relink-check 经 `ServiceCalls` 调，连不上落到 `PAY_SERVICE_UNKNOWN`，不再 500。
- 与基线相同的红（不属本次）：commerce-persistence / invoice 的 MySQL 用例、`StoreOrderMysqlTest`、评价 `like_count` 缺省值（`BizDashboardAndReviewFlowTest` 等）、连锁三个类、架构测试五条（见提交说明）。

**D5**（转发器地址）：
- 新增 pay-api `NearPayOrigin`：两个转发器共用的地址规则（纯 origin；https 任意；本机 http；私网 IPv4 http 要开关；域名不解析、按公网对待）。
- 转发器多一个「每次现查」的构造：`base-url` 配了照旧固定地址、启动即校验；留空则按 `ServiceLocator.baseUrlOf(PAY)` 每次现查，查不到或不合规则按 `IOException` 报，入口照常回 502。
- 新配置 `shop.pay.forwarders.allow-private-http`（缺省 false）。81 若要用 near-pay-test 的 http 地址：清空 `NEARPAY_BIZ_ORIGIN` 并打开此开关 —— 这是 81 写操作，需用户批准。
- 测试：`NearPayOriginTest`（3 例）；现有转发器、来源委托、`PayStandaloneAssemblyTest` 不回归。

**S4**（shop 端准备，切换本身未做）：
- 81 现状：`run.sh` 直接 `--shop.services.targets.pay=http://192.168.3.80:18093`，即 .80 的 near-pay，不是 near-pay-test。
- `deploy/ume/v2-166-release/beauty81/run.sh` 改成读 `$B/conf/pay-target`（缺省仍是 .80），切换 / 撤回只写或删这一个文件再 restart，不改脚本。
- 切换清单（都需用户批准，按序）：① 166 防火墙与 `NEARPAY_INTERNAL_ALLOWED_IPS` 放行 81；② 166 登记 ai-shop 调用方码与凭据，81 env 配 `shop.pay.internal-caller` / 凭据；③ 81 与 166 的 `shop.services.internal-token` 同一把；④ 核对 81 env 有没有 `shop.nacos.discovery.services.PAY`（有则它优先于 targets，要一并改成 `near-pay-test` 或删掉）；⑤ 写 `pay-target`，按 D5 清空 `NEARPAY_BIZ_ORIGIN`、打开 `NEARPAY_FORWARDERS_ALLOW_PRIVATE_HTTP`；⑥ restart 后逐区冒烟（R1）。
- shop 端代码无需再改：内部令牌、调用方头、能力开关、地址现查都已就位（S1–S3、D5）。

**S6**（前端；只做了 v2 已有对应口的部分）：
- 运营端支付中心走网关：代码早已就绪（`resolvePayOpsBase`），构建参数 `NEXT_PUBLIC_PAY_OPS_API_BASE=/ops-shop-v2/ops/pay-ops/v2`、`NEXT_PUBLIC_NEARPAY_ACCESS_URL=…/me/access` 与后端 `shop.gateway.ops.pay-ops-proxy.enabled=true` 属部署配置，本次不改代码。
- 旧页签改跳支付中心（`ops-web/lib/pay-ops/moved-tabs.ts`）：`/finance?tab=settle-batches` → 结算记录、`channel-messages` → 渠道调用、`/orders?tab=pay|repair` → 对账差异、`/finance?tab=pay-channels` → 支付渠道（费率在同组「渠道成本」；pay-v2 定 ⑤ 不另做适配口）。其余旧页签没有 v2 对应，留着等 near-pay 补口。
- `scripts/check-ops-contract.mjs` 补认 `client.get<T>(…)`：此前漏了 16 个缺口，已列入 `ops-web/known-mock-endpoints.txt`（97 条）。
- b-app 不改：收款、收款码、应用授权仍走 ai-shop `/biz/payment/**` 门面（经内部口调 near-pay，能用）。改直连 `/biz/pay/v2` 要先开 `shop.gateway.biz.pay-proxy.enabled`，前提是 near-pay 按统一认证判权（§5 阶段 2），由用户定。
- near-pay 缺口清单（运营端 8 组、B 端 4 组、C 端 1 组，积分整套受 D1 约束）已发 pay-v2，正文在会话共享笔记 `near-pay-缺口清单-S6-2026-12-04.md`。
- 验证：`lib/pay-ops/moved-tabs.test.ts`（2 例）+ 支付中心等 19 个文件 126 例 vitest 通过；`tsc --noEmit` 干净；界面清单无变化。
- pay-v2 回覆（2026-12-04）：①②③④⑥⑨⑩ 随 P4（结算迁 n_pay_settle，暂停中）排；⑦⑪⑫ 积分受 D1，下一期；⑤ 前端改用 /channels + /channel-costs（已做）；⑧ 看是否开 B 端透传，method-preferences / collection-methods 可复用内部口，refunds / statement 随 P4。
- 用户确认（经 pay-v2 转达，2026-12-04）：P4 继续暂停，结算类缺口与 ⑧ 的 refunds / statement 本期不做；积分（⑦⑪⑫）下一期再定。本期剩余只有 ⑧ 的付款方式：等定下开 B 端透传后，由 near-pay 复用 storeMethods 内部口。
