# TDD-零售行业端口放开（美业与零售隔离 · 任务 C）

状态：已实现（分支 `claude/iso-retail-ports-1ad555`，未合并；near-pay 与美业真实来源的联调在任务 E）
关联需求：[TDD-美业与零售隔离](./TDD-美业与零售隔离.md) 任务 C、AC6
创建：2026-12-22 · 最后更新：2026-12-23
档位：1（`shop-base` 的 spi 端口新增 default 方法；不动库表、权限码、i18n、配置项）

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| C1 | 任何已登记来源的行业能试算 | `PricingPreparationServiceImpl#prepare`、`PricingConfigEvidenceServiceImpl` |
| C2 | 能人工改价、免单 | `PricingManualPlanCompiler`（行业码取配置，不写死） |
| C3 | 能按来源建单，且能表达「到店服务完成」 | `IndustryOrderServiceImpl#placeForService(…, STORE_VERIFY, …)` |
| C4 | 能未付改单 | `IndustryOrderAmendmentServiceImpl`、`IndustryAmendmentSourcePort#sourceSystem` |
| C5 | 能记履约 | `IndustryFulfillmentServiceImpl#fulfill`（新增 kind `STORE_VERIFY`） |
| C6 | 没登记的来源明确拒绝，行业差异只登记在一处 | `IndustrySourceDeclaration`、`IndustrySourceRegistry` |
| C7 | 市场与币种取门店所属市场，没有配置就拒绝 | `PricingMarketPolicy` |
| C8 | 餐饮行为不变 | 餐饮声明 `IndustrySourceDeclaration.FOOD`；既有用例全过 |

**孤立项**：无。

## §1 现状与影响面

### 写死的判断

| 位置（改前） | 写死的值 | 挡住了什么 |
|---|---|---|
| `IndustryOrderServiceImpl` `validate` / `validateStaff` | `FOOD` + `CART` | 其余行业建单、撤单 |
| 同上 `INDUSTRIES` | `FOOD/BEAUTY/RETAIL` | 表外行业的 `caller` 记成空，被算成零售单 |
| 同上 `placeForService`、`placeOriginal` | 履约只收堂食、外送；先付只收堂食 | 到店服务单 |
| 同上 `guards` | 商品类型只收 `NORMAL/FRESH` | 服务类商品 |
| 同上 `guards` | 币种只收 `CNY` | 台湾等市场的所有行业单 |
| 同上 `guards` | 先付单不许有让价 | 「先改价再付」 |
| `IndustryOrderAmendmentServiceImpl` `authorize` | `FOOD` + `CART` | 其余行业未付改单 |
| 同上 `provider(evidence)` | 全局只能有一个证据来源 | 第二个行业一登记，两个行业都改不了单 |
| `IndustryFulfillmentServiceImpl` `authorize` | `FOOD` + `CART/CHANNEL_ORDER` | 其余行业记履约 |
| 同上 `fulfill`、`query` | 必须有需求计划和库存回执 | 不占库存的服务 |
| `PricingPreparationServiceImpl`、`PricingRuntimeConfigServiceImpl` | 行业码集合；行业码 = 来源系统 | 美业（来源 `BEAUTY`，行业码 `BEAUTY_SERVICE`）试算 |
| `PricingConfigEvidenceServiceImpl` | 行业 `FOOD`、来源 `FOOD/CART` | 其余行业的定价配置取不到能力证据 |
| 同上 | 市场 `CN`、币种 `CNY` | 台湾门店的所有试算 |
| `PricingManualPlanCompiler`、`PricingFundingSourcePolicy` | `FOOD` + `CART/CHECK` | 其余行业改价、资金来源 |
| `PricingPublicationPolicy`、`PricingConfigRequests` | 行业码集合 | 新行业建定价模板 |
| `PricingQuoteCommands.Industry` | 行业枚举 | 新行业存试算单 |
| `IndustryCheckoutServiceImpl` | `FOOD_CHECK`；必须有库存回执才算就绪 | 服务单付款后永远不就绪 |
| `IndustryReportFactsPortAdapter` | `FOOD` | 只认餐饮单（日报的单号本来就由行业给） |

- 可复用：`PricingSourceServiceImpl` 已按来源系统精确找唯一端口；状态机对 `STORE_VERIFY` 已支持「付款 → 履约中 → 核销完成」，不新造状态值。
- 不受影响：`CheckoutQuoteGuard`、`Checkout*`、`CounterOrder*`、`ManualServiceAdmission*`、`ServiceExecution*`、`OrderServiceImpl`、`StoreOrder*`（任务 B）；`backend-plugins/`。

## §2 方案

### 契约变更

- `PricingSourceFactsPort#declaration()`：新增 default 方法，返回 `IndustrySourceDeclaration`，默认 `null`（未声明 = 拒绝）。
- `IndustryAmendmentSourcePort#sourceSystem()`：新增 default 方法，默认餐饮（现有实现只有餐饮）。
- `IndustryFulfillmentPort.Fulfill.kind` 新增取值 `STORE_VERIFY`；此时 `planHash` 必须为空。
- `IndustryOrderPort#placeForService` 的 `fulfillment` 新增取值 `STORE_VERIFY`，只收先付。
- 运营端「建定价模板」的 `industryCode`：由三个枚举值改为「格式校验 + 已知行业码」；不在已知范围仍是 `BAD_REQUEST`。
- 端点、库表、权限码、i18n、配置项：无。

### 来源声明

```java
public record IndustrySourceDeclaration(
        String sourceSystem,          // 来源系统，也是订单的 caller，≤16 字符
        String industryCode,          // 定价模板与配置用的行业码
        List<String> pricingTypes,    // 可试算、改价的来源类型；第一个是主类型，定价能力按它查
        Set<String> orderTypes,       // 可建单的来源类型
        Set<String> amendmentTypes,   // 可未付改单的来源类型
        Set<String> fulfillmentTypes, // 可记履约的来源类型
        Set<String> fulfillments,     // 建单允许的履约方式
        boolean prepaidConcession) {} // 先付单可否带人工让价
```

`IndustrySourceRegistry`（shop-core，`trade/policy`）是唯一的准入处：收集所有端口的声明，按用途回答「这个来源收不收」。
餐饮插件本次不改，它的声明放在 `IndustrySourceDeclaration.FOOD`；餐饮插件自己声明之后删掉这个常量。

### 各接口准入

| 接口 | 准入 | 不符合 |
|---|---|---|
| 试算、改价 | 来源类型在 `pricingTypes`；来源币种 = 门店市场币种；门店有该行业码的已发布配置 | `PRICING_OWNER_UNSUPPORTED` |
| 建单、撤单 | 来源类型在 `orderTypes`；来源系统在 `StoreOrderValues.Caller`；履约方式在 `fulfillments` | `PRICING_OWNER_UNSUPPORTED` |
| 未付改单 | 来源类型在 `amendmentTypes`；后付、已接单、有需求计划；该来源系统有唯一证据端口 | 来源 `BAD_REQUEST`，其余沿用 |
| 记履约 | 来源类型在 `fulfillmentTypes` | `BAD_REQUEST` |

### 到店服务单（`STORE_VERIFY`）

- 只收先付。每行商品类型必须是 `SERVICE`，商品的履约方式要含 `STORE_VERIFY`；其余履约方式照旧只收 `NORMAL/FRESH`，两类不混单。
- 不占库存：不预留、不确认、不查回执（与 `StoreOrderIndustryPolicy`「服务的库存归行业自己的生命周期」一致）。
- 员工可代下，含没有账号的散客。请求指纹单独一种（`INDUSTRY_STORE_VERIFY_PLACEMENT_V1`），原有三种不变。
- 记履约：付清后 `fulfill(kind=STORE_VERIFY)`，按行累计；全部做完触发现有的 `VERIFIED`，单子到已完成。
  已退数量不再要求履约。逐行进度的 `plan_hash` 列非空，写来源哈希。不调库存，所以记命令与推进度在同一个事务里，
  失败整笔回滚，不会留下 `PREPARED/UNKNOWN`。
- 商户对这种履约要求买家确认时，建单就拒绝：确认与自动收货都认库存回执，服务单没有。
- 后付服务单拒绝：是否开放后付由用户定，且要改库存出库消费者（`shop-gateway`，不在本任务范围）。

### 先付单要不要收款通道（2026-12-23，交接清单 X25，用户已批准）

门店「没有支付方式，也没有已生效的收款通道」时：

| 谁下的单 | 原来 | 现在 |
|---|---|---|
| 店员代下 | 拒，`PRICING_OWNER_UNSUPPORTED`（40190） | **收**。店员当面收，现金不需要通道 |
| 顾客自己下 | 拒，40190，看不出原因 | 仍拒，改回 `STORE_ONLINE_PAY_NOT_OPEN`（20042）「这家店还没开通线上收款，请到柜台点餐」 |

- 有通道的店、后付单都不变；收款额度只对顾客自己下的单检查（见下一条）。
- **支付服务连不上时**（2026-12-25，任务清单第 87 项，用户已批准）：建单前要向支付服务问收款能力，连不上整张单就建不了。
  店员代下的不再问，照常建单、收现金；顾客自己下的照旧要问，照旧被挡。美业的店员代客下单走同一段，一起变。
  少掉的只有额度检查，而 near-pay 不回额度，这道检查本来就不会拦。收钱时防重复收款的各道检查都不变。
- 新增一个错误码和三种语言的文案。不动端点、库表、权限、配置。
- 不复用 `PAY_CHANNEL_UNAVAILABLE`（70045）：那句是说给商家的「请联系平台开通后再提交」，顾客看了没法做。
- 内部接口的状态码照旧回 503。行业独立部署时顾客看到的仍是「服务暂不可用」，要带上这个码得改行业那边的客户端；宿主内嵌的部署不受影响。
- 各行业共用：美业也能由店员代下先付单、当面收现金。餐饮的送单失败处理按「零售有没有留下订单」判断，不认具体的码，不用改。

### 市场与币种

`PricingMarketPolicy`：取主体所属市场，要求已启用；没有市场、未启用、小数位不是 2，都拒绝。
试算准备时比对来源币种与市场币种，不允许把一个市场的价格标成另一个市场的币种。建单只比对试算单与来源的币种一致。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base/.../spi/trade/IndustrySourceDeclaration.java` | 声明与餐饮过渡声明 |
| 修改 | `shop-base/.../spi/trade/{PricingSourceFactsPort,IndustryAmendmentSourcePort,IndustryFulfillmentPort}.java` | default 方法、取值说明 |
| 修改 | `shop-base/.../common/pricing/PricingSeedValidator.java` | 公开种子行业码 |
| 新增 | `shop-core/.../trade/policy/{IndustrySourceRegistry,PricingMarketPolicy}.java` | 准入处、市场口径 |
| 删除 | `shop-core/.../trade/policy/FoodPricingSources.java` | 并入声明 |
| 修改 | `shop-core/.../trade/policy/Pricing{ManualPlanCompiler,FundingSourcePolicy,PublicationPolicy}.java` | 去掉行业写死 |
| 修改 | `shop-core/.../trade/service/impl/Industry{Order,OrderAmendment,Fulfillment,Checkout}ServiceImpl.java` | 准入、服务单 |
| 修改 | `shop-core/.../trade/service/impl/Pricing{Preparation,RuntimeConfig,ConfigEvidence,Checkout}ServiceImpl.java`、`PriceQuoteServiceImpl.java` | 准入、市场、行业码 |
| 修改 | `shop-core/.../trade/dto/{PricingConfigRequests,PricingQuoteCommands}.java` | 行业码改字符串 |
| 修改 | `shop-core/.../trade/port/IndustryReportFactsPortAdapter.java` | 去掉行业过滤 |
| 修改 | `docs/api/pricing-config.openapi.json` | `industryCode` 约束 |
| 修改 | `shop-app/src/test/resources/core-industry-neutral-baseline.txt` | 收缩 |

## §5 对账三 · 实现 → 需求（测试）

测试来源：`BEAUTY/WORK_ORDER`，行业码故意用另一个名字 `DEMO_SERVICE`，币种 `TWD`。

| AC | 测试方法 | 结果 |
|---|---|---|
| C1 | `PricingPreparationServiceTest#registeredIndustryIsPreparedWithItsDeclaredIndustryCodeAndLocalCurrency`、`PricingConfigEvidenceServiceTest#registeredIndustryInItsOwnMarketGetsEvidenceForItsDeclaredSource`、`PricingCheckoutServiceTest#registeredIndustryIsQuotedUnderItsOwnIndustryCode` | 过 |
| C2 | `PricingManualPlanCompilerTest#everyPreparedSourceCompilesUnderItsOwnIndustryCode`、`PricingManualAuthorityTest#registeredIndustryGetsTheSameApprovalAndReducedQuote` | 过 |
| C3 | `IndustryOrderServiceTest#registeredIndustryPlacesPrepaidStoreServiceWithoutTouchingStock`、`#storeServiceRejectsPhysicalGoodsAndARelabelledCurrency`、`#prepaidConcessionIsRejectedUnlessTheSourceDeclaresIt`、`#storeServiceIsRejectedWhereTheMerchantRequiresBuyerConfirmation`、`IndustryCheckoutServiceTest#paidStoreServiceIsReadyWithoutAnyStockReceipt` | 过 |
| C4 | `IndustryOrderAmendmentServiceTest#eachIndustryAmendsWithItsOwnEvidenceWhileBothAreRegistered` | 过 |
| C5 | `IndustryFulfillmentServiceTest#registeredIndustryRecordsStoreServiceInStagesWithoutStock`、`#refundedServiceQuantityIsNoLongerOwed`、`#repeatingTheSameCumulativeAfterARefundCompletesTheOrder`、`#aFailedServiceRecordLeavesNothingPendingBehind` | 过 |
| C6 | `IndustrySourceRegistryTest`（全部），以及各服务的 `undeclared…`、`placementAdmitsOnlyWhatTheSourceDeclared` | 过 |
| C7 | `PricingMarketPolicyTest`、`PricingPreparationServiceTest#sourcePriceInAnotherMarketsCurrencyIsRejected` | 过 |
| C8 | `IndustrySourceRegistryTest#foodKeepsExactlyTheScopeThatUsedToBeHardCoded`；餐饮插件全量、`shop-core` 全量与改动前对比 | 无新增失败 |

真实输出（改动前 → 改动后，失败名单逐条相同）：

```
shop-core       1161 run / 0F 0E 103 skipped  →  1195 run / 0F 0E 103 skipped
shop-app 相关    367 run / 17F 6E 3 skipped    →   367 run / 17F 6E 3 skipped
餐饮 5 模块      1350 run / 9F 78 skipped      →  1350 run / 9F 78 skipped
```

没有跑：定价落库用例（`PricingQuotePersistenceTest`、`PricingConfigServiceTest` 等，只认一次性 MariaDB，本机没有，改动前同样跳过）；
`scripts/tests/test-pricing-config-contract.py`（本机没有 `jsonschema`）；真实库上的并发与崩溃恢复。

- X25：`IndustryOrderServiceTest#prepayWithoutAnyChannelIsTakenByStaffAndRefusedToCustomers`；`IndustryServiceOrderMysqlTest` 整类改用没有任何支付方式的店，建单到收现金都在真库上跑。

## §6 对账二 · 设计 → 实现

实际改动（不含测试源码），与 §2 模块设计一致；设计外多出一处：`PricingConfigEvidencePortImpl` 只改了一句注释。

```
M	backend/shop-app/src/test/resources/core-industry-neutral-baseline.txt
M	backend/shop-base/src/main/java/ai/neargo/shop/common/pricing/PricingSeedValidator.java
M	backend/shop-base/src/main/java/ai/neargo/shop/spi/trade/IndustryAmendmentSourcePort.java
M	backend/shop-base/src/main/java/ai/neargo/shop/spi/trade/IndustryFulfillmentPort.java
A	backend/shop-base/src/main/java/ai/neargo/shop/spi/trade/IndustrySourceDeclaration.java
M	backend/shop-base/src/main/java/ai/neargo/shop/spi/trade/PricingSourceFactsPort.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/dto/PricingConfigRequests.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/dto/PricingQuoteCommands.java
D	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/FoodPricingSources.java
A	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/IndustrySourceRegistry.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/PricingFundingSourcePolicy.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/PricingManualPlanCompiler.java
A	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/PricingMarketPolicy.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/policy/PricingPublicationPolicy.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/port/IndustryReportFactsPortAdapter.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/port/PricingConfigEvidencePortImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/IndustryCheckoutServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/IndustryFulfillmentServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/IndustryOrderAmendmentServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/IndustryOrderServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PriceQuoteServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PricingCheckoutServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PricingConfigEvidenceServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PricingPreparationServiceImpl.java
M	backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PricingRuntimeConfigServiceImpl.java
M	docs/api/pricing-config.openapi.json
M	docs/technical/README.md
A	docs/technical/TDD-零售行业端口放开.md
```

独立审查（只读子代理）的意见与处理：履约记录可能永久停在 `UNKNOWN`，已改为单事务；买家确认走不通，改为建单时拒绝；
退款后收尾的用法写进端口注释；柜台收款、恢复任务、库存撤销、支付业务类型四条不在本任务文件内或会动到餐饮，见 §7。

## §7 遗留

1. 柜台收款闸门 `StoreOrderGate.COUNTER` 只认餐饮先付单，员工代下的美业服务单目前只能线上付；放开时 `OrderServiceImpl.counterCollecting` 要一起改（任务 B 的文件）。
2. `StoreOrderSettlementServiceImpl` 当面收款写死 `withServiceClass(false)`，服务单应为 `true`（任务 B 的文件）。
3. 后付服务单、施工耗料预留：是否要做由用户定；后付还要改 `FulfillmentStockIssueConsumer`。
4. 口径：税务按现有门店税设置，没有按市场区分；near-pay 对 `TWD` 只收整数元，而试算按两位小数，折扣可能算出不能收的零头。
5. 台湾门店现在能取到定价能力证据，但餐饮价格事实仍写死 `CNY`（`DiningPricingFactsServiceImpl`），台湾餐饮门店试算照旧被拒，只是拒绝点后移。
6. 员工代下的先付单在落库前中断：自动恢复任务要求买家等于操作员，收不了尾（先付堂食同样）。行业方用原身份调 `query` 可释放，再用新的来源版本重下。
7. 释放中断的服务单仍会调库存服务撤销；没开库存能力的商户会一直重试。恢复时分不清服务单与「需求计划还没冻结的餐饮单」，要先在意图上记履约方式。
8. 支付业务类型仍是 `FOOD_CHECK`（`IndustryCheckoutServiceImpl`、`OnlinePaymentService`），美业线上付款会归到餐饮名下。
9. 餐饮改单证据远程 Bean 的 `@ConditionalOnMissingBean(IndustryAmendmentSourcePort.class)`：第二个行业登记后，餐饮独立部署的远程实现不会注册（`backend-plugins/`）。
