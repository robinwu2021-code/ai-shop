# 多销售渠道与 Uber Eats 首接

状态为后端试点已实现，本地测试通过，待平台联调。关联 [统一销售渠道 PRD](../requirements/PRD-统一销售渠道接入.md) L2–L4、[ADR-042](ADR/ADR-042-统一销售渠道接入与行业来源隔离.md)。用户本轮指定多家渠道共存，首家实施 Uber Eats。仅本地实现与测试，未授权接管生产门店。

## §0 需求对账

| PRD | 能力 | 落点 |
|---|---|---|
| AC01、02、15 | 多渠道同时装配，授权隔离，核实门店 | CommerceGatewayRegistry、ChannelProductProfilePort、Uber 授权适配 |
| AC03–05 | 餐牌按版本发布，原身份可还原 | ChannelCatalogGateway、ChannelResourceIdentityGateway |
| AC07 | 应用级验签后归店，原连接收据与重放 | ChannelInboundGateway、ChannelInboundServiceImpl |
| AC08、09、11 | 查原单、接拒、未知结果核对，取消与拒单分离 | ChannelOrderGateway、原餐饮准备与提交 |

不扩大到其它厂商真实协议、自动接单、结算或生产部署。沿用已有 B 端 API 和原权限。按台湾 TWD、FOOD 即时配送试点。参考 [Uber 官方授权](https://developer.uber.com/docs/eats/guides/authentication)、[回调](https://developer.uber.com/docs/eats/guides/webhooks)、[菜单](https://developer.uber.com/docs/eats/guides/menu-integration)、[订单](https://developer.uber.com/docs/eats/guides/order-integration)。

## §1 现状与影响面

现有模块按 profile 注册网关，Mock 已可装配。现有回调 URL 的 endpointNo 直接定位单连接，不能处理同一应用覆盖多店。接单决定与资金准入已分离。复用原记录、授权和恢复，不在商品、门店、主订单加入单个平台字段。默认关闭真实网关，未装配时不改变旧回调行为。

## §2 实施计划

Java 21，Spring Boot，Jackson 3。目录均相对 backend-plugins/shop-commerce-integration。每项先跑目标测试看到缺失行为，再最小实施与复测，最后 commerce-embedded 多模块验证。共享工作区保留原修改，不整目录暂存。

- [x] A　commerce-channel/channel/uber 包内 UberHttp、UberAuthorization。OAuth 一次授权、凭据引用、列店开通及身份复核。UberAuthorizationTest 使用受控传输验证换码、越店及拒绝授权，网络异常无成功回执。
- [x] B　同包 UberCatalog。把完整菜单投影为 Uber V2，校验门店、币种、规格和时间约束，受控发布与回读。UberCatalogTest 覆盖合法商品、空目录、数量限制及远端未知。
- [x] C　同包 UberOrders。查单还原原始金额和菜单证据，拒绝未知或缺失信息，发接拒和取消动作，未知仅按原单查询。UberOrdersTest 覆盖金额、串店、超时、平台拒单与取消。
- [x] D　commerce-api 的 ChannelInboundGateway 与 commerce-core 的 ChannelInboundServiceImpl 增加可选应用路由。commerce-channel 注册 UberEatsGateway、UberWebhook、UberEatsAutoConfiguration。用真实签名与两家测试渠道验证应用隔离、签名、环境、店铺匹配、幂等、回归和禁用。沿用 POST /callback/commerce/{providerCode}/{endpointNo}，保留连接级模式，应用级 endpointNo 由服务端配置。
- [x] E　联装、文档、回归与独立复核。执行 JDK 21 mvn -f backend/pom.xml -Pcommerce-embedded -pl ai.neargo.shop:commerce-channel,ai.neargo.shop:commerce-core,ai.neargo.shop:commerce-web -am test 并核对报告。

渠道内共用 UberApi.request(String method, String path, String scope, Object body) 和 Response(int status, JsonNode body)。每个 profile 只注册一个 CommerceGateway，内部委托授权、目录、订单和事件处理。配置前缀 shop.commerce.uber-eats，enabled 默认为 false。无新表或权限。原始回调先按应用验签，校验环境后以 profile 和外部门店确定唯一有效连接，锁内再次确认。歧义不派单。新单与取消共享原订单键，重复事件只留收据。

## §3 选型

沿用 ADR-042 的可插拔渠道。单独复制 UME 通用订单表字段会让下一家渠道再次改行业代码。独立网关按能力装配可通过现有查询和决策接口复用。

## §4 风险

授权失效、店铺管理权变化、菜单版本不明、金额或支付依据缺失、写入结果未知均不得伪造成功。上线前还需确认应用白名单、11.5 分钟响应时限、单店管理权、实际备注传递、菜单及资金证据。禁止在测试中切换真实门店。


### 开通与验证顺序

首期使用嵌入式 shop-app 的 api profile，Maven 选择 `commerce-embedded,food-embedded,food-commerce-embedded`。宿主提供 SecretVault、PLATFORM 主密钥、原渠道表及餐饮来源。下面只列沙箱增量配置，示例中的域名和应用密钥需要替换。不要把密钥提交到仓库。

```yaml
shop:
  secret:
    env: SANDBOX
  job:
    enabled: true
  food:
    enabled: true
    commerce:
      binding:
        enabled: true
  commerce:
    enabled: true
    deployment: embedded
    callbacks:
      enabled: true
    installed:
      bootstrap:
        enabled: true
    uber-eats:
      enabled: true
      environment: SANDBOX
      client-id: ${UBER_CLIENT_ID}
      client-secret: ${UBER_CLIENT_SECRET}
      callback-uri: https://shop.example.org/callback/commerce/UBER/authorization
      endpoint-no: eats_tw
```

1. 在 Uber 后台配置上面的 OAuth 回调和应用级 Webhook `POST /callback/commerce/UBER/eats_tw`。入口需原样传递请求体、`X-Uber-Signature` 和 `X-Environment`。首次登记开关会处理所有已装配且声明了注册信息的非 Mock 协议，登记完成可关闭。确认平台 Job 中 `commerce-recovery` 已启用并实际运行。回调 ACK 只确认事件和收据已提交。
2. 启动后新协议处于 PLANNED，运营通过 `PUT /ops/x/commerce/product-profiles/UBER_EATS_TW_SANDBOX` 按当前版本核准到 VERIFIED。重启不覆盖已暂停状态。沙箱和正式环境分用应用、密钥、回调、profile 和门店身份命名空间。
3. B 端通过 `POST /biz/x/commerce/accounts` 创建账号，`profileNo=UBER_EATS_TW_SANDBOX`。本期一店一账号，`externalAccountRef` 与 `externalStoreRef` 同为小写标准 Uber 门店 UUID。经 `POST /biz/x/commerce/accounts/{accountNo}:authorize` 发起授权，`returnTargetCode=B_APP`，沿用版本号、门店权限和写请求幂等键。授权链接过期且未换码可释放。凭据到期需重新授权。
4. 通过 `POST /biz/x/commerce/stores/{storeNo}/connections` 建立 FOOD、INSTANT 连接，核验并激活。接单模式选 MANUAL。接单须当前应用确为订单管理方。应用不会主动抢占原管理方。已关联的门店收到有效撤权事件时暂停连接，历史收据保留。
5. 选定餐牌后按 `remoteScopeKey=STORE` 预览并发布完整目录。仅支持可无损转换的 v3 餐饮目录、TWD、台北时区、按件和受支持的加料。空目录、跨日时段、称重、套餐和无法表示的选项约束拒绝发布。营业同步只控制接单暂停和恢复。未实现 SKU 沽清、库存分配。
6. **接单前置条件**　部署侧须提供一个受信 `UberOrderPaymentEvidence` Spring Bean。它按授权、门店、订单及原 `payment.charges` 摘要查证原交易，返回 PaymentState、真实付款引用和六项 Totals。无来源时不开放 ORDER，单笔凭据暂缺返回 null，回调进入 WAITING_OWNER。原单明确金额、税、费用和逐行选项须核对通过。禁止用订单号替代付款号，禁止推算顾客已付。参见 [Uber V2 订单及费用定义](https://developer.uber.com/docs/eats/references/api/v2/get-eats-order-orderid)。本仓库未接入商家的外部凭据源。
7. 人工接拒沿用 `POST /biz/x/commerce/orders/{channelOrderNo}:accept` 和 `:reject`。写前回读订单，缺管理方字段时查门店。GET 短暂失败最多额外读一次，POST 未知只核对原结果。平台取消通知走原订单修订流程。已接订单主动取消提供独立 ChannelOrderCancellationGateway，调用方须持久化原审批及接单操作号。本轮未新增商家主动取消入口、自动退款或厨房停制指令。
8. 回退时先停用该渠道接单、核对在途订单及未知动作，按原授权流程解除绑定，确认平台管理方交接后再关闭 Uber 配置。仅关闭本地配置无法解除远端绑定。保留其余渠道和历史记录。

### 新增第二家渠道

为新渠道定义唯一的 profileNo、providerCode、协议版本、市场和身份命名空间。用一个 CommerceGateway 聚合实际支持的目录、订单、营业状态和回调能力，按 profile 独立注册授权及身份核验器。多店共用回调的渠道实现 ChannelInboundGateway.Application，连接级 URL 保持兼容。实现 ChannelProductProfilePort 的登记与校验，显式配置启用条件，加入 AutoConfiguration.imports。测试至少覆盖与已有渠道同启、越店、撤权、重复事件、凭据隔离和写入结果未知。新渠道专属字段留在适配器内。

## §5 验收

下表只覆盖本次增量。AC06 的库存、AC10 的完整履约、AC12–14 的其他行业及结算报表沿用原项目范围。AC11 仅验证平台取消和拒单边界。

| AC | 已运行测试方法 |
|---|---|
| 01 | UberAuthorizationTest.authorizesOnlyListedStoreAndRechecksOwnershipBeforeRevoke、ApplicationChannelTest.definiteAuthorizationDenialReleasesTheAccount |
| 02 | UberAuthorizationTest.reauthorizationReadsExistingBindingWithoutReactivationAndPendingManagerCannotAccept、ApplicationChannelTest.routesTwoStoresAndChecksGrantsAgainBeforeDispatch |
| 03 | UberCatalogTest.publishesScopedPricesChoicesAndFiniteHoursWithAllHistoricalResourceReceipts |
| 04 | UberCatalogTest.unknownWriteRequiresExactRemoteMenuReadAndNeverReplaysPut、UberAvailabilityTest.uncertainPauseUsesReadOnlyRecoveryAndNeverConfusesPhysicalClosure |
| 05 | UberCatalogTest.recoversOriginalOfferSkuAndOptionParentsFromExternalData |
| 07 | UberWebhookTest.rejectsMutatedBytesInvalidSignatureAmbiguousStoreAndEnvironment、ApplicationChannelTest.sharedEndpointResolvesOneActiveConnectionAndPreservesReceipts |
| 08 | UberOrdersTest.preservesOriginalAmountsSelectionsAndNotes、ApplicationChannelTest.incompleteOriginalEvidenceWaitsWithoutCreatingAnOrder |
| 09 | UberOrdersTest.unknownAcceptReadsOriginalOperationWithoutResending、UberOrdersTest.missingManagerRequiresPositiveStoreReadbackBeforePosting |
| 11 | UberOrdersTest.cancelsOnlyOurAlreadyAcceptedOrder、UberOrdersTest.cancellationDoesNotProveDenialOrAuthorizeAnotherWrite |
| 15 | UberEatsWiringTest.distinctChannelsShareRegistryWithSeparateRoutesAndCredentials、ApplicationChannelTest.installedProtocolStartsPlannedAndCannotReactivateAPausedProfile |

JDK 21，在仓库根目录复测。先打包本地测试进程，再让跨进程测试实际运行。

```bash
mvn -o -f backend/pom.xml -Pcommerce-embedded,food-embedded,food-commerce-embedded -pl ai.neargo.shop:commerce-server,ai.neargo.shop:food-commerce -am -Dsurefire.failIfNoSpecifiedTests=false '-Dtest=Uber*Test,ApplicationChannelTest' package
export COMMERCE_MOCK_TEST_JAR="$PWD/backend-plugins/shop-commerce-integration/commerce-server/target/commerce-server-0.1.0-SNAPSHOT.jar"
mvn -o -f backend/pom.xml -Pcommerce-embedded,food-embedded,food-commerce-embedded -pl ai.neargo.shop:commerce-server,ai.neargo.shop:food-commerce -am -Dsurefire.failIfNoSpecifiedTests=false test -fae
node scripts/gen-commerce-integration-design.mjs --check
```

2026-12-28 第二条 Maven 命令覆盖 16 个构建模块，按各模块汇总共 1193 项，失败、错误、跳过均为 0。含 Uber 47 项，应用级多渠道场景 6 项，Mock 跨进程重启 1 项。以下摘自该次输出，按 commerce-core、commerce-channel、food-commerce 顺序列出。

```text
[INFO] Tests run: 217, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 103, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 79, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
Checked 31 candidate tables, 70 planned APIs, 15 ports, 4 artifacts
```

本地使用可控 HTTP 响应、H2 和本地 Mock 进程。未触达真实 Uber 沙箱或正式门店，未验证生产数据库、实际网络回调、客户端交互、订单付款来源和出餐。正式投产前必须用授权测试店走通以上流程并演练撤权和在途订单处置。

## §6 实现对账

共享工作区里的渠道模块原本未纳入 Git 跟踪。以下统计为首轮补丁，按修改前副本和新增文件核对。合并 Pocket 配套改动后的提交范围见[商家多渠道管理与接单 §6](TDD-商家多渠道管理与接单.md)。临时目录内对照工作前副本执行 `git diff --stat` 得到 `39 files changed, 3589 insertions(+), 32 deletions(-)`，含 22 个新增文件和 17 个修改文件。补丁正向应用后逐文件核对内容，并验证反向检查。

| §2 | 实际落点 |
|---|---|
| A | commerce-api 的 ChannelAuthorizationGateway，commerce-core 的 ChannelAuthorizationServiceImpl，commerce-channel 的 UberApi、UberHttp、UberAuthorization 和 UberAuthorizationTest |
| B | UberCatalog、UberMenu、UberMenuIdentity、UberAvailability 及对应目录和营业测试 |
| C | ChannelOrderGateway、ChannelOrderCancellationGateway、ChannelOrderServiceImpl、ChannelOrderDecisionService、ChannelOrderImportService、UberOrders、UberOrderReader、UberOrderPaymentEvidence、UberOrdersTest |
| D | ChannelInboundGateway、ChannelInboundServiceImpl、ProviderServiceImpl、CommerceCoreAutoConfiguration、CommerceAvailabilityAutoConfiguration、UberEatsGateway、UberWebhook、UberEatsAutoConfiguration、AutoConfiguration.imports、ApplicationChannelTest、UberEatsWiringTest、UberWebhookTest |
| E | 统一销售渠道 PRD、本设计、commerce-integration-design.json 及其生成的 API、数据库和代码清单 |

复核增加了未消费授权的释放、撤权只读核对、已暂停连接的同一撤权通知去重、派单前二次核权、手动接单约束与缺失管理权时的查询。保持原 API、表、权限码和界面不变。
