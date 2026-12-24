# TDD-餐饮散客桌边下单与下单币别

状态：已实现（代码与单元测试；还没验证的见 §5）
上线前提（2026-12-22 补）：正式交易库的 `ck_counter_intent_party` 会拒绝没有会员号的单，要先执行 [审查单](审查单-交易库-餐饮散客建单约束-2026-12-22.md) 里的 53 号脚本。
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 的 T02、T03
创建：2026-12-22 · 最后更新：2026-12-22

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 散客桌不填会员号，店员也能送单、加菜 | `DiningOrderServiceImpl#staffPlace` |
| AC2 | 同一请求重试，不重复下单，也不多建代客方 | `DiningIdentityService#createStaffParty` 按请求号去重 |
| AC3 | 外带、先付、顾客自己的购物车，仍要带人；会员号与代客方同时给仍拒绝 | `DiningOrderServiceImpl#staffPlace` |
| AC4 | 台币门店能点菜、送单、结账 | 报价、菜单、试算、行业下单四处改用实际币别 |
| AC5 | 人民币门店的结果不变 | 同上；旧快照与哈希不变 |
| AC6 | 一张单里不混币别；菜单改价不能换成别的币别 | `DiningPricingFactsServiceImpl`、`DiningPriceFactsPolicy`、`MenuPricePolicy` |

**孤立项**：无。清单 T03 原来还写了「断网收现金补传也认台币」，并点名 `OfflineReceiptPort:48`。
查证后这条不成立：餐饮没有调用 `OfflineReceiptPort`，它只服务到店服务单；餐饮的断网账单走
`OfflineTableBillPortImpl`，本来就按账单自己的币别核对，不用改。

## §1 现状与影响面

- **散客下单**：`batch/place` 原来要求会员号与代客方二选一，而代客方不能挂在桌单购物车上，散客桌因此送不了单。
- **币别**：商品价格按部署市场（`shop.merchant.default-market`，正式环境是 TW）取，却一律标成 `CNY`；菜单校验、试算、行业下单又都只认 `CNY`。
- **可直接复用**：代客方 `createStaffParty`；市场主数据 `MarketPort`。
- **会被改到的**：员工送单、餐饮菜单读取与发布校验、餐饮报价、行业下单。
- **不受影响**：零售下单、到店服务单（`CheckoutServiceImpl`、`PaymentOperationPort`、`OfflineReceiptPort` 仍只认人民币）、优惠券与储值。

## §2 方案

### 契约变更

- **端点**：`POST /biz/x/food/batch/place` 的 `buyerNo`、`partyNo` 可以都不填，只限后付、堂食、桌单购物车。旧用法不变。
- **返回**：菜单、报价、订单里的 `currency` 在台湾部署上是 `TWD`。
- **库表、权限码、词条、配置项**：不变。币别沿用已有的 `shop.merchant.default-market`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-core/.../DiningOrderServiceImpl.java` | 两者都空时，用桌单建一个代客方，只记在批次上，不写回购物车，所以已确认的报价仍有效 |
| 修改 | `food-core/.../DiningOrderAuthorityServiceImpl.java` | 桌单购物车接受同一张桌单的代客方 |
| 修改 | `food-core/.../FoodAutoConfiguration.java` | 装配上两项；提供本部署市场的币别 |
| 修改 | `shop-core/.../DishOfferQueryPortImpl.java` | 报价标部署市场的币别；市场主数据里没有就报错，不冒充人民币 |
| 修改 | `shop-core/.../IndustryOrderServiceImpl.java` | 订单币别必须等于主体所在市场的币别 |
| 修改 | `shop-core/.../PricingConfigEvidenceServiceImpl.java` | 主体市场必须等于部署市场，不再限定 CN |
| 修改 | `shop-base/.../DishOfferFacts.java` | 只核对币别格式 |
| 修改 | `food-api/.../policy/` 的 `CatalogPolicy`、`DiningPriceFactsPolicy`、`DiningPriceSourcePolicy`、`MenuPricePolicy`、`MenuCompositionDefinitions`、`MenuPublicationDocuments` | 以商品原价的币别为准；菜单改价币别不同就拒绝 |
| 修改 | `food-core/.../DiningPricingFactsServiceImpl.java` | 全单只能有一种币别 |
| 修改 | `food-core/.../CatalogCurrencySession.java`、`CatalogCurrencyServiceImpl.java`、`MenuCompositionSource.java`、`MenuServiceImpl.java` | 没开「按门店市场取价」时，菜单改价用部署市场的币别 |
| 修改 | `food-web/.../RemoteMenuService.java` | 远端调用只核对结构，币别由服务端判断 |

### 要知道的两点

- 代客方有效 24 小时。同一张桌每一轮送单各有一个，不影响结账：账单按桌单汇总。
- 有「每人限购」的商品，不带会员号时仍会被拒，因为没有人可以计数。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1、AC2 | `DiningOrderServiceTest#walkInTableIsPlacedForAServerMadePartyRecordedOnlyOnTheBatchAndReplayMakesNoSecondOne`；`DiningOrderAuthorityTest#sessionlessTableCartAcceptsOnlyAPartyOfTheSameCheckPlacedByStaff` | 通过 |
| AC3 | `DiningOrderServiceTest#takeawayPrepayAndSessionCartsStillNeedACustomerAndMakeNoParty` | 通过 |
| AC4 | `DishOfferQueryPortTest#taiwanDeploymentLabelsItsOwnPriceRowInTaiwanDollarsAndNeverFallsBackToCny`；`CatalogServiceTest#taiwanDollarOriginalPriceIsReadableAndSellable`；`DiningPricingFactsServiceTest#taiwanDollarOffersPriceTheWholeCartInTaiwanDollars`；`PricingConfigEvidenceServiceTest#taiwanStoreIsAcceptedOnlyOnATaiwanDeploymentWithItsOwnCurrency`；`IndustryOrderServiceTest#frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote` 的两组台币参数 | 通过 |
| AC5 | 上述测试类里原有的人民币用例；`PublicationCurrencyCompatibilityTest` 核对旧快照逐字节不变 | 通过 |
| AC6 | `MenuCurrencyPolicyTest#overrideInAnotherCurrencyThanTheOriginalPriceIsRejectedEvenWhenUnmatched`；`DiningPricingFactsServiceTest` 的改标币别反例 | 通过 |

```
shop-core  Tests run: 233, Failures: 0, Errors: 0, Skipped: 79
food-core  Tests run: 313, Failures: 0, Errors: 0, Skipped: 7
food-api   Tests run: 28,  Failures: 0, Errors: 0, Skipped: 0
```

跳过的用例这一轮没有跑。**还没有验证的**：台币门店从下单到付清的整条链，只逐段测过，没有连起来跑。

## §6 对账二 · 设计 → 实现

改到的文件与 §2 一致，另有对应的测试文件。
