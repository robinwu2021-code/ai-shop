# TDD-试算与报价统一

状态：第 1 步已实现（2026-12-23 已合入 v2，没有上线；带库的测试没跑，见 §6.1）；第 2 步已实现（2026-12-23 已合入 v2，没有上线；带库的测试没跑，见 §6.3）；第 3 步已实现（2026-12-23 已合入 v2，没有上线；带库的测试没跑，见 §6.4）；第 4 步已实现（2026-12-23 已合入 v2，没有上线；带库的测试没跑，见 §6.5）；第 6 步里开票把折扣归到课税别这一处提前做了（2026-12-23 已合入 v2，没有上线；带库的测试没跑，见 §6.6）；第 5 到 7 步的其余部分是草稿，没有改代码。§9 的口径 2026-12-23 都已定（Q10 已实现，见 §6.7）；只剩点数抵扣怎么开票要问会计师
档位：1（第 1–3 步不动端点与库表；第 5 步给线上下单加两个可空字段；第 7 步动库表，开工前另出迁移方案）
关联：[零售-任务清单](零售-任务清单.md) G30、G17、G29、T2.2、T3.19；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D45、D46，对象 GO-O03 到 GO-O08；[TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md)；[TDD-行业结账用活动和券](TDD-行业结账用活动和券.md)；[TDD-挂单认领按报价建单](TDD-挂单认领按报价建单.md)
创建：2026-12-23 · 基线 v2@f537b4f129 · 分支 `claude/retail-c8-quote-design-ab6ff0`

同一车商品，线上、柜台、行业现在会算出不同的钱。这份设计定一条先后、一套报价、一个算价入口，三边都换过去。

## 结论

1. **不是三套，是四段代码。** 行业有两条：行业门店单（与柜台共用一段算法，能用活动和券）和行业试算（只算费用和税，带券就拒）。真正的分歧在会员营销那一侧：线上与柜台各有一套活动算法。
2. **先后定为十步**：标价 → 改价 → 单品优惠 → 整单活动 → 券 → 整单人工优惠 → 费用 → 配送费 → 取整 → 税。第 2 到 4 步由会员营销一次算完，零售不自己算。积分、储值是付款方式，不在报价里。台湾门店的费用与税按当地规定：标价含税，费用一起计税，税按整张单算到元（§3.5）。
3. **一张门店订单只有一套报价**，头、行、分摊都写。柜台与行业门店单以前每张写两套，第 1 步起只有一套。线上建单时也落一套，预览不落。
4. **计价定义以 `ord_pricing_definition` 为准**，`ord_pricing_template` 那一组并进去。先改它的唯一键，现在的键存不下同一定义的第二版。
5. **分七步。** 第 1 步只把柜台与行业门店单的两套报价合成一套，金额一分不变，不加开关、不加迁移，改三个类。**第 1 步合入后 G29 就能开工**；把线上建单并进去要等第 5 步。

## 1 要求与落点

任务给的是一段说明，这里写成验收条件。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 说清三套各自的入口、调用方、落表、先后，以及同一车会算出不同结果的情形 | §2 |
| AC2 | 一条先后，每步有输入、输出、进位规则，币种差别写明 | §3 |
| AC3 | 哪几步归会员营销；与取价（G17）的边界 | §3.3、§3.4 |
| AC4 | 一套报价：头、行、分摊各记什么；线上落不落；计价定义与模板定一个 | §4 |
| AC5 | 一个算价入口，线上、柜台、行业怎么接；对外入参出参的变化逐条列出 | §5 |
| AC6 | 分步，每步能单独合入与回退；第一步一个会话做得完；标出 G29 的开工点 | §6 |
| AC7 | 存量与进行中的单怎么过渡；现场只读查询 | §7、§8 |
| AC8 | 拿不准的口径列出，各给建议 | §9 |

没有落点的要求：无。挂不上要求的设计：无。

## 2 重核：现在怎么算

2026-12-23 读 v2@f537b4f129 的代码得到。路径省略前缀 `backend/shop-core/src/main/java/ai/neargo/shop/`。

![现状：四段算价代码](./diagrams/quote-unify-current.svg)

红框是写两套报价的地方。行价都从取价或行业来，而限时特价已经混在取价里（§2.4 第 2 条），所以图上看着最独立的「标价」其实也带着营销口径。

### 2.1 入口、调用方、落表

| | 线上下单 | 柜台报价 | 行业门店单 | 行业试算 |
|---|---|---|---|---|
| 接口 | `POST /mp/order/preview`、`/mp/order/points-quote`，建单在同一个控制器 `trade/api/mp/MpTradeController.java` | `POST /biz/store-order/quote/create`、`GET …/quote/get`、`POST …/quote/confirm`（`trade/api/biz/BizStoreOrderQuoteController.java`） | 端口 `IndustryStoreOrderPort#quote`、`#create`；独立部署走 `/internal/trade/store-orders` | 端口 `PricingCheckoutPort`：`quoteStaff`、`quoteCustomer`、`get…`、`revalidate…`、`configured` |
| 服务 | `trade/service/impl/OrderServiceImpl.java`：`preview`、`quotePoints`、`createFor` → `checkoutPricing` → `doCreate` | `trade/service/impl/CounterQuoteServiceImpl.java`：`create`、`get`、`createOrder` | `trade/service/impl/IndustryBenefitOrderServiceImpl.java`：`quote`、`create` | `trade/service/impl/PricingCheckoutServiceImpl.java`；准备在 `PricingPreparationServiceImpl` |
| 谁在调 | `c-app` 的下单确认页；客服代客下单走 `createFor` | Pocket `feature/sale/…/CounterQuote.kt`；挂单认领后也走它 | 餐饮后付整桌结帐 `DiningPostpayCheckout`；美业送审与 H5 预约 `StoreSaleCheckout` | 餐饮先付购物车 `DiningPricingServiceImpl`、`DiningCheckoutServiceImpl`；美业 `PricedCheckout`（门店配了计价才走） |
| 入参 | 商品行、收货与履约、券号、每店选的活动 | 商品行（可改价、可手输金额）、会员号、活动方式、一张券、整单人工优惠；或一张挂单 | 行（金额由行业给）、买家、活动与券、整单优惠、冻结的应收 | 来源单据号与版本；行由零售回头向行业读 |
| 出参 | 每店应付、优惠、可选的活动与券、最省组合 | 报价号、有效期、确认摘要、行、优惠明细、没用上的活动、合计 | 商品额、应收、优惠明细 | 报价号、有效期、摘要、行（净额、税、应收、费用）、合计 |
| 有效期 | 没有。提交时重算，不与顾客看到的数核对 | 300 秒（`shop.retail.counter.quote-ttl-seconds`） | `quote` 不落；`create` 当场用掉 | 至多 120 秒 |
| 落报价表 | 不落 | 头一张；建单时再写一套 | 同柜台 | 头加行，分摊是空的 |

没有找到运营端调用试算的地方；给运营端的接口只有计价模板（`/ops/pricing-templates/…`）与税设置。`checkout-h5` 是付款页，源码里没有试算调用。

### 2.2 各自的先后

| 步 | 线上 | 柜台 | 行业门店单 | 行业试算 |
|---|---|---|---|---|
| 标价 | `GoodsQueryPort#snapshot`，已含限时特价 | 同左 | 行业给行金额；美业再与门店预约价核对 | 行业给基价 |
| 改价 | 无；团购单换成团价（`repriced`） | 行单价，要 `biz:order:reprice` | 无 | 无 |
| 单品活动 | 特价已在标价里；买赠加赠品行（`giftQtyOf`） | 特价、买赠，一行至多一个 | 同柜台 | 无 |
| 整单活动 | 每店一个：满减、组合、平台活动里减得最多的 | 至多一个，只算没被单品活动减过的行 | 同柜台；默认不自动带 | 无 |
| 券 | 活动后的金额；平台券、商家券都收 | 活动后的金额；只收商家出资的 | 同柜台 | 带券就拒 |
| 整单人工优惠 | 无 | 比例或定额，在券之后 | 行业的整单优惠，在券之后 | 另走审批（`PricingManualAdjustmentServiceImpl`） |
| 费用 | 无 | 无 | 行业自己拼成行 | 服务、包装、最低消费等，按折前商品额 |
| 配送费 | 只有快递；免邮门槛按优惠前的商品额 | 无 | 无 | 无 |
| 税 | 不算 | 不算，报价事实里写着 `taxCalculated=false` | 不算 | 含税拆出、未税加上 |
| 取整 | 无 | 无 | 无 | 无 |
| 积分 | 建单后先落全额，再冻结抵扣 | 无 | 无 | 带积分就拒 |
| 储值 | 付款方式 | 付款方式 | 付款方式 | 带储值就拒 |

引擎里还有一条现成的先后，`shop-base` 的 `common/pricing/FixedPricingFormula#stage`：活动 → 现金券与抵扣券 → 折扣券 → 人工 → 储值 → 积分 → 免单 → 现金取整。生产代码只喂给它空的步骤，或人工优惠一步；取整那一步没有调用方。

**会员价与等级折扣，服务端四段都没有。** 会员等级只用来判断活动对不对他开放。Pocket 自己按写死的倍率算（T2.2）。

### 2.3 写了两套报价

> 这一节是第 1 步之前的样子。第 1 步起不再写右边那张；以前建的单不迁，两套都留着，读的地方新旧都认（§6.1）。

`StoreOrderServiceImpl#insert` 在建单事务里先把那张报价标成已用（`CONSUMED`），接着只要命令带了 `activityFactsVersion` 就调 `PosSaleQuote#record`，再插一张新的头、行、分摊，并把订单的 `quote_no` 指向新的这张。按报价建单的命令一律带这个值（`StoreOrderBenefitPricing.FACTS_VERSION`），不管用没用活动。

于是一张柜台单或行业门店单有两张报价：

| | 确认用的那张 | 建单时补的那张 |
|---|---|---|
| `source_type` | `COUNTER` | `SUB_ORDER` |
| `engine_spec_version` | `COUNTER_QUOTE_V1` | `POS_SALE_FACTS` |
| 行、分摊 | 没有，行在 `result_snapshot` 里 | 有；分摊只记活动，券与人工优惠不记 |
| 订单怎么找到它 | `retained_ref` 是订单号 | 订单的 `quote_no` |
| 谁在读 | 取消时判断有没有用券（`CounterQuoteCoupons`）、行业判断单号建过没有（`IndustryBenefitOrderServiceImpl#placed`） | 付清时记会员身份（`StoreOrderSettlementServiceImpl`）、活动效果（`PosActivityEffectServiceImpl`） |

**订单上的 `quote_no` 指的不是收银员确认过的那张。** 要从订单查「当时确认的是什么」，得反过来用 `retained_ref` 找。

### 2.4 同一车会算出不同结果的情形

都是读代码得到的，没有跑过。行业门店单与柜台走同一段算法，除了表里注明的，还有一处不同：行金额由行业给。餐饮的行金额是点单时定的；美业送的是预约价（`bookingSnapshot`），特价也在里面，与柜台是同一个问题。

**第 2 到 5 条在第 4 步已经消失**（§6.5），表里留着原来的样子，好对照。没有报价的单例外，见 §6.5「还没换过来的」。

| # | 情形 | 线上 | 柜台 |
|---|---|---|---|
| 1 | 买 2 送 1，件数填 3 | 付 3 件，收 4 件：赠品另加一行 | 付 2 件，收 3 件：赠品算在件数里（`posEvaluate` 的 `GIFT` 分支） |
| 2（已消失） | 限时特价 | 记在订单行上，扣名额与预算 | 按特价卖，但**不记活动、不扣名额**：价格在取价时已换掉，活动那一步减 0 |
| 3（已消失） | 多规格商品的特价 | 不套用 | 取价不套用，活动那一步仍会减 |
| 4（已消失） | 特价按「全部商品」或「按分类」设 | 不认，只认点名的商品 | 认 |
| 5（已消失） | 特价限会员 | 按下单的顾客判 | **按登录的收银员判**：取价读的是当前登录号 |
| 6 | 既有特价又有满减 | 特价后再取一个店铺活动 | 单品活动减过的行不再参加满减 |
| 7 | 满减门槛 | 按整店商品额 | 按参加范围内、没被单品活动减过的行 |
| 8 | 活动预算只剩 5 元，应减 8 元 | 减 5 元 | 这个活动用不上 |
| 9 | 平台活动、平台券 | 参加 | 平台活动不参加；平台券整笔拒绝 |
| 10 | 券算下来减 0 元 | 当没用券 | 整笔拒绝 |
| 11 | 行实付（按商品退款的依据） | 全部优惠按行金额平摊 | 先扣这一行自己的活动，再摊其余的 |
| 12 | 店里有进行中的活动、没人选 | 自动用 | 柜台自动用；行业门店单不用 |
| 13 | 门店标未税价 | 不加税 | 不加税；行业试算会加 |
| 14 | 服务费、包装费、最低消费 | 无 | 无；行业试算有 |
| 15 | 台币打 95 折，NT$99 | 折扣向下取到分 | NT$94.05。单建得成，**收款时被拒**：现金、刷卡、扫码都要求台币整元 |
| 16 | 客服替顾客下单 | 券按顾客判，活动按登录的客服判（`CampaignPortRouter#candidates`） | 都按会员判 |

第 2、5、15 条是缺陷，不只是口径不同。第 2、15 条已用单元测试复现，用例在 `CounterQuoteServiceTest`：`aFlashPriceShowsUpAsAnActivity`（当时优惠明细是空的）第 4 步已打开；`taiwanDiscountsLandOnWholeDollars`（当时应收 9405 分）第 2 步已打开，现在应收 9500 分。第 5 条第 4 步起按顾客判，用例在 `LimitedPriceAtTheCounterTest`。第 15 条的整元检查散在 `StoreOrderCollectionService`、`StoreTerminalPaymentServiceImpl`、`AcquiringPaymentInitiationPort` 等处，都写死 `TWD` 与 100；报价这一头没有检查；第 2 步起报价给出的应收就是整元，那几处检查没有动。

### 2.5 与现有文档不一致的地方

| 文档 | 原来写的 | 代码 |
|---|---|---|
| 订单域 D46、任务清单 D46 | 三套试算 | 四段；行业门店单与柜台共用算法 |
| 订单域 D46、GO-O08 | 柜台带活动的旧建单另写一次报价 | 每张按报价建的单都写两套，行业门店单也是 |
| 订单域 GO-O08 | 行业试算三张表都写 | 头与行会写，分摊传的是空清单；人工改价那条才有分摊 |
| 功能清单 GR-O13 | 线上预览三端无入口 | `c-app` 的下单确认页在调。`c-app` 不在 12-17 定的三端里，所以「三端无入口」按那个口径成立，但代码有人用 |
| 订单域 GO-O04 | 柜台报价读不读门店计价配置未核 | 不读 |
| 订单域 GO-O03 | 计价定义与模板什么关系未核 | [零售域-旧表新表对照](零售域-旧表新表对照.md) 已定模板并入定义，标「第二批」，没做 |
| [TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md) §2.4 | 活动与券的先后「与商城同一口径」 | 先后相同，活动本身的算法不同（§2.4 第 1、3 到 8 条） |

## 3 一条先后

![统一后的先后](./diagrams/quote-unify-order.svg)

先后只有一条，渠道的差别做成参数。这样做防住的是：以后加一种优惠时，在线上加了、柜台忘了。

### 3.1 每一步

「步长」是一个币种实际收得到的最小金额，用现成的 `CashStepPolicy#step`：台币库里两位小数、步长 100（一元）；没登记的币种步长 1。算价手里只有币种时问 `CashSteps#of`，它从市场配置（`MarketPort`）取小数位再问 `CashStepPolicy`。`CashStepGuardTest` 守着：算价的类里不许自己判币种、不许自己写 100。

| 步 | 谁算 | 输入 | 输出 | 进位 |
|---|---|---|---|---|
| 0 标价 | 商品，取价端口 | 门店、SKU | 每行标价 | 不进位。标价本身带零头的照算，由第 8 步兜底 |
| 1 改价 | 零售 | 标价、店员填的单价 | 每行成交单价 = 标价 ± 改价 | 单价须在步长上，否则拒（**没做**：现在照收，零头由第 8 步兜底） |
| 2 单品优惠 | 会员营销 | 行、顾客、门店、时刻 | 每行至多一项：特价、买赠、会员价、团价 | 每件减额落到步长 |
| 3 整单活动 | 会员营销 | 第 2 步没减过的行 | 每店至多一项：满减、组合 | 减额落到步长 |
| 4 券 | 会员营销 | 第 3 步后的金额 | 至多一张券的减额 | 减额落到步长 |
| 5 整单人工优惠 | 零售 | 第 4 步后的金额 | 比例或定额的减额；超限额要审批 | 减额落到步长 |
| 6 费用 | 零售，门店费用规则 | 第 1 步后的商品额（折前） | 每项费用一行 | 四舍五入到步长 |
| 7 配送费 | 履约，`FreightPort` | 重量、地址、第 1 步后的商品额 | 一行 | 落到步长 |
| 8 取整 | 零售 | 前面的合计 | 差额记成一条「取整」 | 向下取到步长 |
| 9 税 | 零售按平台税设置，`PricingTaxCalculationPort` | 取整后的商品净额、费用、配送费，按课税别 | 含税价：从应收里拆出税，应收不变；未税价：加上税 | 四舍五入到步长。台湾按整张单算一次（§3.5），其他地区照现在按发票行算 |

第 8 步正常是 0。它兜两种情形：标价本身带零头，或称重商品单价乘重量出零头。留着它，是为了让应收不论怎么来都收得到。它只往下取，不会让顾客多付。取整排在税前面，因为税要从实际收的钱里算，发票总额也是这个数。

**减额一律向下取到步长**（用户 2026-12-23 定）：单品优惠、整单活动、券、整单人工优惠都是。例子：NT$99 打 95 折，该减 4.95 元，减 4 元，付 95 元。人工按比例的优惠以前是把应付四舍五入，第 2 步起先算减额、再向下取。**有角分的币种没有跟着改**，人工按比例仍是应付四舍五入到分：那一步要求它们的金额一分不变。费用与税不是优惠，不走这一条，见 §3.5。

**摊到行**：一项减额按参加它的行金额摊，用 `LineShares` 的最大余数法，单位是步长不是分。各行之和等于这一项的减额；标价没有零头的单，按商品退款时台币不会退出零头。券原来的摊法（`CouponCalculation#allocate`，逐行四舍五入、差额补给最大的一行）是跨商家摊平台券用的，柜台不走它，线上换过来时（第 5 步）再换掉。

**余数给谁**：

1. 每行先按比例算，向下取到步长。
2. 剩下的按小数部分从大到小补，每行补一个步长；一样大的给前面的行。
3. 任何一行不超过它自己的金额。补一个步长会超过的，跳过，给下一行。
4. 行金额本身带零头（标价 NT$30.50）、整步长摊不完时，剩下那一点按同样的次序补到还有余地的行。合计一分不差，只有这种单的某一行会带零头。

### 3.2 渠道的差别是参数

| 参数 | 线上 | 柜台 | 行业 |
|---|---|---|---|
| 活动怎么选 | 自动，可换可不用 | 自动，可点名可不用 | 不自动，点名才用 |
| 收不收平台出资 | 收；线下付款的单不收 | 不收 | 不收 |
| 改价、整单人工优惠 | 不收 | 收 | 收整单优惠 |
| 行金额谁给 | 取价 | 取价；手输金额行由店员给 | 按行业策略表（`StoreOrderIndustryPolicy`） |
| 费用 | 无 | 按门店费用规则，没配就没有 | 同左 |
| 配送费 | 有 | 无 | 无 |
| 件数含不含赠品 | 不含 | 含（货已经在柜台上） | 含 |

最后一项把 §2.4 第 1 条讲清楚：两边都是「付 2 件、拿 3 件」，差在顾客报的是付钱的件数，还是手里的件数。规则用同一条，件数含义由参数说明。

### 3.3 归会员营销的三步

第 2、3、4 步合成一次调用（§5.2）。零售给行、顾客、门店、选择；会员营销回每一项减了多少、减在哪几行、谁出资、用的哪一版规则。零售不判门槛、不判受众、不排活动之间的先后。

- 「单品先、整单至多一个、取减得最多」这段编排是营销规则，第 3 步已从 `StoreOrderBenefitPricing` 搬到 `OrderBenefitPortImpl`。
- 线上的「最省组合」（`offersOf`）也是营销的：同一次调用加一个「把可选的都列出来」的开关。
- 占用与放回：建单时占，取消成了（交易事务提交之后）放，整单退完时退。零售付清即完成，不等营销回报。
- 顾客身份由零售显式传进去。`OrderBenefitPort` 的实现不读当前登录号。§2.4 第 5 条第 4 步已经消失：那个登录号是取价读的，报价不再用取价给的特价；第 16 条是线上单，等第 5 步。

**满减的三条规则**（用户 2026-12-23 定，线上、柜台、行业一样）：

1. 特价、买赠减过的行，不再参加满减。
2. 满减的门槛只算参加的货，减过的行不算在内。
3. 活动剩下的预算不够减满，就当这个活动用不上，不减一部分。

例子：活动是满 100 元减 10 元。一件特价货卖 100 元，另一件原价货 40 元。能算进门槛的只有 40 元，不减。线上现在按 140 元算，会减 10 元，第 5 步切换后变成不减。柜台现在就是这三条，不变。

**单品优惠的两条规则**（同一天定）：

1. 会员价与等级折扣放在第 2 步，与特价、买赠、团价比，每行只用减得最多的一项，不叠加。
2. 店员改过价的行不再参加单品优惠，会员价也不用；整单活动与券照算，这一行按改后的价算进门槛。

例子：标价 100 元，特价 90 元，会员价 85 元，顾客付 85 元。店员把这一行改成 95 元，就按 95 元卖。

第 2 条已实现（§6.7，柜台与行业门店单这条路）；第 1 条还没有，会员价还没接进报价（T2.2）。

### 3.4 与取价（G17）的边界

**取价只回答标价，报价从标价开始。** G17 定「目录内售价 → 门店价 → SKU 默认价」，四个端口共用一个实现；限时特价不在里面。

`product/port/GoodsQueryPortImpl#snapshots` 取完门店价后会用特价盖掉它。这个端口有二十多处在用，购物车、门店页、内容页都拿它显示特价，不能直接拿掉。做法：

1. 返回里已经有 `price`（成交价）与 `priceDiscountMinor`（特价减了多少），标价 = 两者相加。第 4 步给它一个明确的名字：`SkuSnapshot#listPrice()`。
2. 报价只读标价；特价由会员营销在第 2 步给（第 4 步已做，§6.5）。
3. 显示用的地方不动，照旧读成交价。

G17 与本设计互不阻塞：G17 只动取哪个价，第 4 步才动谁来减特价。

### 3.5 台湾门店的费用与税

用户 2026-12-23 定：费用和税按台湾地区的政策执行。下面是法规怎么写、报价照着怎么算。法规读的是全国法规资料库的现行条文，营业税法版本为民国 114 年 5 月 28 日修正。

| 规定 | 依据 | 报价怎么做 |
|---|---|---|
| 应税商品与劳务的定价要含营业税 | [营业税法](https://law.moj.gov.tw/LawClass/LawAll.aspx?pcode=G0340080)第 32 条第 2 项；不改正有罚锾，第 48-1 条 | 台湾门店只用含税价，应收里不再加税。税设置选「未税」的，保存时拒绝 |
| 价额之外收的一切费用都算销售额 | 营业税法第 16 条第 1 项 | 服务费、包装费、最低消费补差、配送费都是含税价，与商品一起计税、一起开进发票 |
| 税额不满一元的，四舍五入 | 营业税法第 14 条第 1 项 | 税只有整元，没有角分 |
| 买受人是营业人，税额与销售额分开写；不是营业人，按定价开 | 营业税法第 32 条第 3 项；[统一发票使用办法](https://law.moj.gov.tw/LawClass/LawAll.aspx?pcode=G0340082)第 9 条 | 应收与买受人是谁无关。税额每张单都算出来存着，打统编时才印到发票上 |
| 卖给非营业人的，申报时用当期发票总额倒推一次税 | [营业税法施行细则](https://law.moj.gov.tw/LawClass/LawAll.aspx?pcode=G0340081)第 32-1 条 | 报表与申报不能把各单税额相加，要用总额重算 |
| 小规模营业人由税局查定销售额，按 1% 计税，可免用统一发票 | 营业税法第 13、23、32 条 | 税率设 0：不拆税，应收不变。这 1% 不向顾客另收 |

**算法**（一般税额，税率 5%）：

1. 应收 = 商品净额 + 费用 + 配送费，第 8 步已取整到元。
2. 按课税别分成应税、零税率、免税三个合计，三个都是整元。
3. 销售额 = 应税合计 ÷ 1.05，四舍五入到元；税额 = 应税合计 − 销售额。整张单只算这一次。
4. 税额再用最大余数法摊回各行，只给统计与部分退款用。

| 例子 | 应税合计 | 销售额 | 税额 |
|---|---|---|---|
| 三件各 NT$50 | 150 | 143 | 7 |
| 餐点 NT$1,000，服务费一成 NT$100 | 1,100 | 1,048 | 52 |
| NT$99 打 95 折，付 NT$95 | 95 | 90 | 5 |

**代码差在哪**：

| 处 | 现在 | 要改成 |
|---|---|---|
| 试算 `TaxEngine#reprice` | 每个发票行各算一次，四舍五入到分。三件各 NT$50 得 7.14 元 | 台湾按整张算到元，得 7 元。另起一个算法名，旧报价仍按旧名解释 |
| 开票 `TwEguiRegime#amounts` | 已经按整张算到元，与上面的算法一致 | 不改。两处共用一个函数，免得以后再分开 |
| 税设置 `TaxSettingDefinition` | 税率 0 到 100% 随便填，可以选未税 | 台湾门店只收含税，税率只收 5% 或 0 |
| 门店单开票 `SubOrderInvoiceSourcePortImpl` | 明细里有商品、运费、折扣、点数、称重，**没有费用** | 费用进应收的同一步，发票明细要加费用行；不加则明细合计与实付对不上，开不出票 |
| 开票对金额的要求 | `TwEguiRegime#dollars` 遇到带角分的明细行就拒 | 第 8 步取整后，行金额用最大余数法摊成整元，各行之和等于应收 |

哪些门店算台湾：看门店主体登记的市场，是 `TW` 就走这一套。`PricingMarketPolicy#require` 已经按主体取市场，不用加字段，也不按币种猜。平台默认税设置只有一份、不分市场，保存时挡不住，要在算税时按市场再查一次。

**服务费按折前的商品额算**（用户 2026-12-23 定）：折前指第 1 步改价之后、各种优惠之前。优惠不减少服务费。例子：餐点 NT$1,000 打 95 折减 50 元，服务费一成仍是 100 元，应收 1,050 元，其中税 50 元。税法没有规定这一条；消保方面只搜了一次，没查到明文。最低消费也按折前的额比，与现在的 `PricingFeeEngine` 一致，不用改。

**法规没有规定、还没定死的**：

- 费用本身的零头怎么取。收款要整元，维持四舍五入到元。
- 点数抵扣开票时扣不扣销售额（Q11）。查到的函释讲的是发卡机构，不能套到店家自己的点数。现在的代码按负数行扣，要请会计师确认。

特种饮食业（夜总会、有陪侍的店等，第 12 条，15% 与 25%）不在本设计里，碰到这类商家另议。

## 4 一套报价

### 4.1 原则

- **一张门店订单一套报价。** 线上一次提交拆成几张门店订单，就有几套；跨店的平台券按店摊好后各记各的。
- **头给合计，行给每行结果，分摊给每一笔加减。** 三层对得上：分摊按行求和等于行，行求和等于头。
- **正文不再放快照。** 行与分摊写全之后，`result_snapshot` 里的行与优惠是第二份事实，去掉。没用上的活动、来自哪张挂单不属于行，留在输入快照。
- **收款的事不进报价。** 递交多少现金、找零多少属于收款记录。

### 4.2 头

| 组 | 记什么 | 现有列 |
|---|---|---|
| 身份 | 报价号；商家、门店；顾客、会员；来源系统、来源类型、来源号、来源版本；下单渠道；行业 | 都有。会员号现在在快照里，要一列 |
| 结果 | 币种；商品额（标价合计）、改价、单品优惠与整单活动、券、人工优惠、取整、费用（含配送费）、净额、税、应收 | 都有。取整用 `waiver_…` 这一列要改注释：它现在写「抹零/免单」，免单归人工优惠 |
| 依据 | 门店计价配置版本、模板版本、引擎版本；输入摘要、结果摘要 | 都有 |
| 生命周期 | 状态、有效期、被谁取代、建成了哪张订单 | 都有 |
| 来自挂单 | 挂单号与认领摘要 | 现在在快照里；留在输入快照 |

按这个形状，下面这些列没有位置：`cash_due`、`cash_tender`、`cash_change`、`stored_planned`、`other_planned`、`remaining_due`（收款）；`merchant_receivable`、`customer_payable`、`external_receipt_ref`（渠道来单的事实，归渠道单）；`points_discount`（积分是付款方式）；`caller`（与行业同义）；`confirmation_no`、`confirmed_at`、`confirmed_by`（确认即建单，订单上已有时间与操作人）。

`consideration_offset`（用卡项权益抵掉的对价）留着：顾客没有付这部分钱，但它不是优惠，开票与业绩要用。

### 4.3 行

一行对一条来源行；同一行里几件价格不同的（买赠、拆段），按件数区间拆成几条。

| 记什么 | 说明 |
|---|---|
| 行号、来源行号、父行号 | 建单后订单行带着报价行号。套餐子项指向父行 |
| 商品、SKU、品名、件数区间、件数 | 手输金额行与费用行没有商品 |
| 种类 | 商品、赠品、费用、配送费、手输金额 |
| 标价、成交单价 | 分开记：改过价看得出来 |
| 各步的金额 | 与头同名，逐项对应 |
| 课税别、净额、税、应收 | 应收就是订单行的实付，按商品退款直接用它 |

### 4.4 分摊

**每一笔加减一条**，落到行。

| 记什么 | 说明 |
|---|---|
| 种类 | 改价、单品优惠、整单活动、券、人工优惠、费用、配送费、取整、税 |
| 先后 | 第几步、同一步里第几个 |
| 凭什么 | 活动号、券号、费用规则号、改价单号，加规则版本 |
| 谁出钱 | 平台、商家；平台补贴按它结算 |
| 基数与金额 | 基数是这一步的输入 |
| 占用状态 | 活动与券：已占、已核销、已放回 |

柜台的活动、券、人工优惠都进分摊（第 1 步补上了后两种）。行业试算的费用现在另记 `ord_pricing_fee_application`，按旧表新表对照并进来。

### 4.5 线上要不要落报价

**要改：建单时落，预览不落。**

| 做法 | 结论 | 理由 |
|---|---|---|
| 维持不落 | 不采用 | 查一张线上单为什么是这个价，只能从订单行反推；按商品退款的依据与柜台不同 |
| 预览就落 | 不采用 | 顾客每换一张券就多一套，绝大多数不会成单 |
| **建单时落，直接是已用状态** | 采用 | 一张单一套。与订单同一个事务，不会有孤儿 |

另加一道核对：预览返回金额摘要，提交时可以带回来，对不上就回 `PRICE_CHANGED`，页面重新预览。现在顾客看到 100 元、提交时活动刚结束，会不声不响地按 120 元建单。字段可空，旧页面不带就不核。

### 4.6 计价定义与计价模板定一个

**以 `ord_pricing_definition` 为准。**

逻辑上，模板、门店配置、费用规则、改价限额、运费规则是同一种东西：某个范围内生效、有版本、报价要记下用的是哪一版的规则。分成五组「头表加版本表」，发布、回滚、记版本就要写五遍。

| | 现状 |
|---|---|
| `ord_pricing_definition` | 门店交易库基线里有；实体与 Mapper 都有，没有人用 |
| `ord_pricing_template`、`…_revision`，`ord_store_pricing_config`、`…_revision`，`ord_pricing_fee_rule`、`…_revision`，`ord_manual_price_policy`，`ful_freight_template` | 代码在用。门店交易库基线与目标形态里都没有，对照表标「先留原表」，也就是还在主库 |

动手前要改的：

1. **唯一键存不下第二版。** 注释写「每行一版，同一定义的各版共用 `template_no`」，键却是 `(tenant_no, template_no)` 与 `(tenant_no, industry_code, template_code)`。改成都带上 `version_no`。对齐文档的 R2e 已经记了前一个。
2. **「生效的只有一版」要有保证。** 发布在一个事务里把旧版停用、新版生效，按定义号锁行。
3. **一个现有的锁不起作用。** `PriceQuoteServiceImpl#persist` 在交易库的事务里对 `ord_store_pricing_config` 用 `FOR UPDATE`，而这张表的 Mapper 没有打门店交易库的标记，走主库连接。这是从扫描规则推断的，没有跑过；并进来之后自然消失。

删表与迁数据的方案见 §6 第 7 步，只写不执行。

## 5 端口与调用方

### 5.1 一个算价入口

零售内部一个服务，三边都调它。名字暂定 `OrderPricingService`，放在 `trade/service`。

```java
/** 从标价算到应收。只读：不占活动、不占券、不锁库存、不落表 */
Priced price(PricingRequest request);

record PricingRequest(
        Scope scope,            // 商家、门店、操作人
        Origin origin,          // 渠道、行业、来源号与版本
        Buyer buyer,            // 顾客号、会员号；显式传，不读登录号
        String currency,
        List<Line> lines,       // 来源行号、商品、件数、改价；行业或手输的行金额
        Benefits benefits,      // 活动方式、点名的活动、券
        Manual manual,          // 整单人工优惠
        Delivery delivery,      // 地址、履约方式；没有就不算配送费
        Policy policy) {}       // §3.2 那张表，由渠道决定，不由端上传

record Priced(Totals totals, List<PricedLine> lines, List<Share> shares,
        List<Unavailable> unavailable, String digest) {}
```

落报价是另一个动作：`QuoteStore#save(Priced, 有效期)`、`#consume(报价号, 订单号)`。分开的原因：预览只算不落，线上建单一落就是已用，柜台先落后用。

### 5.2 会员营销的端口

```java
/** 单品优惠 → 整单活动 → 券 */
interface OrderBenefitPort {
    Result evaluate(Cart cart, Choice choice);                                  // 只读
    List<Occupied> occupy(String storeOrderNo, Cart cart, List<Pick> picks);    // 建单事务里
    void releaseActivities(String storeOrderNo);                                // 三个放回都幂等
    void releaseCoupon(String storeOrderNo);
    default void release(String storeOrderNo) { … }                             // 整单退完：两样都放
}
```

上面是第 3 步做成的样子，与最初的草稿有三处不同，原因在 §6.4。字段见接口注释。

它替换四处：`CampaignPort` 里给下单用的几个方法（`autoDiscount`、`candidates`、`giftRules`、`commit`、`commitItemBenefits`）、`PosActivityPort`、`CouponPort` 的 `allocate`、`markUsed`、`release`，以及取价里的 `flashOffers`。第 3 步换掉的是柜台与行业门店单用的 `PosActivityPort` 和 `CouponPort` 那三个；线上用的等第 5 步。第 4 步起报价不再用取价里 `flashOffers` 给的特价；它自己还留着，购物车、门店页与线上下单都靠它显示和算价。商品页显示活动标签的方法留在 `CampaignPort`。

### 5.3 各边怎么接

| 调用方 | 对外接口 | 里面换成什么 |
|---|---|---|
| 柜台 | 三个 `/biz/store-order/quote/*` 不变 | `CounterQuoteServiceImpl#create` 拼请求 → `price` → `save` |
| 行业门店单 | `IndustryStoreOrderPort` 不变 | 同上；`quote` 只算，`create` 算完落并当场用掉 |
| 行业试算 | `PricingCheckoutPort` 不变 | 来源事实、配置照旧准备，算的那段换成 `price`；活动与券从「拒」改成「算」 |
| 线上 | `/mp/order/preview` 与建单加可空字段 | 按门店分组后每组一次 `price` |
| 人工改价审批 | 不变 | 批准后把减额作为第 5 步传进 `price` |

### 5.4 对外入参出参的变化

| 接口 | 变化 | 哪一步 |
|---|---|---|
| `POST /mp/order/preview` 返回 | 加 `priceDigest`，可空 | 第 5 步 |
| 线上建单请求 | 加 `priceDigest`，可空；带了才核对 | 第 5 步 |
| `POST /biz/store-order/quote/create` 返回 | `discounts[].kind` 的取值不变；门店配了费用规则时 `totals` 加 `feeMinor`、`taxMinor`，可空 | 第 6 步 |
| `PricingCheckoutPort` | 签名不变。`Selection` 带活动或券时不再一律拒绝 | 第 6 步 |
| 其余 | 不变 | |

出参结构不变，**数值会变**：第 2 步起台币的优惠落到整元，第 4 步起柜台与美业报价的行单价是标价，特价出现在优惠明细里，商品额与优惠额都变大。

## 6 分步

| 步 | 做什么 | 改哪些类 | 开关 | 迁移 | 前置 |
|---|---|---|---|---|---|
| **1**（已实现） | 柜台与行业门店单一张单一套报价 | `StoreOrderServiceImpl#insert`、`PosSaleQuote`、`PosActivitySaleMapper`、新增 `PriceQuoteAllocationCodes` | 不要 | 无 | 无 |
| **2**（已实现） | 进位与分摊统一到步长；应收取整到步长。只含柜台与行业门店单 | 新增 `CashSteps`；`StoreOrderBenefitPricing`、`CounterQuoteServiceImpl#manual`、`IndustryBenefitOrderServiceImpl#manual`、`ActivityPricingServiceImpl#posEvaluate`、`UnifiedOrderActivityPricingServiceImpl`、`LineShares`（加步长参数）、`PosSaleQuote`、`StoreOrderServiceImpl`（摊到行的三处）。`CouponCalculation` 没有改，见 §6.3 | 不要 | 无 | 1 |
| **3**（已实现） | 会员营销出 `OrderBenefitPort`，先接柜台口径；柜台与行业门店单换过去 | 新增 `OrderBenefitPort`、`OrderBenefitPortImpl`、`ProportionalShares`；`BenefitCart` 搬到会员营销；`StoreOrderBenefitPricing` 只剩拼装；`StoreOrderServiceImpl` 的占用与取消、`PosSaleQuote`、`CounterQuoteCoupons`、`StoreOrderBenefitReturnConsumer`；`ActivityPricingServiceImpl` 试算时带出规则版本 | 不要 | 无 | 2 |
| **4**（已实现） | 报价从标价开始，特价归第 2 步；柜台特价开始记活动、扣名额 | `CounterQuoteServiceImpl`、`IndustryBenefitOrderServiceImpl`、`StoreOrderBenefitPricing`、`StoreOrderServiceImpl`（比价与占用各一处）、`OrderBenefitPortImpl`、`BenefitCart`、`ActivityPricingServiceImpl`、`SkuSnapshot#listPrice` | 不要 | 无 | 3、G17 |
| 5 | 线上换到同一个入口；建单落报价；加金额摘要 | `OrderServiceImpl` 的 `discountsOf`、`offersOf`、`giftQtyOf`、`repriced`、`withFreight`、`doCreate` | **要**：`shop.trade.online-pricing` = `LEGACY`、`COMPARE`、`UNIFIED` | 无 | 4 |
| 6 | 行业试算、人工改价审批接进来；柜台按门店配置算费用；台湾门店的税按 §3.5 | `PricingCheckoutServiceImpl#calculate`、`PricingManualPlanCompiler`、`PriceQuoteServiceImpl`；`TaxEngine`、`TaxSettingDefinition` 的调用方、`SubOrderInvoiceSourcePortImpl` | **要**：按门店，配了计价才算费用与税（现有的 `configured`） | 无 | 4；§8 的 S8 |
| 7 | 计价定义并表；报价表去掉没位置的列 | `PricingTemplateServiceImpl`、`PricingRuntimeConfigServiceImpl`、费用规则、运费模板、改价限额 | 读写切换期要 | **有**，另出方案 | 6；§8 核对完 |

**G29（四套建单收成一处）的开工点**

- **第 1 步合入后可以开工**：先出设计，再收柜台与行业门店单。它们已经走同一个 `StoreOrderService#create`，第 1 步后「建单的输入是一套报价」成立。注：只对带报价来的单成立，快捷支付、立牌、离线补传、旧挂单现金、不选优惠的行业门店单没有报价（[TDD-建单收成一处](TDD-建单收成一处.md) 的重核）。
- **把线上 `doCreate` 并进去，要等第 5 步。** 在那之前，线上的赠品行、运费、分摊都在建单里算，硬并等于把算价再抄一遍。
- 按试算报价开单的 `IndustryOrderServiceImpl` 与渠道来单，等第 6 步。

第 5 与第 6 步互不依赖，先后可换。

### 6.1 第 1 步：一张单一套报价（已实现）

**做成的样子**

1. `StoreOrderServiceImpl#insert` 只多传一个参数：这张单是按哪张报价建的。
2. `PosSaleQuote#record`：带报价号的，行与分摊写在收银员确认的那张下面，不插新头；没带报价号、却带活动事实的旧建单，照旧自己插一张头。订单的 `quote_no` 因此指向确认的那张。
3. 确认的那张补写 `facts_snapshot`（会员号）。**这一句漏不得**：付清时用 `JSON_SET` 往里加会员身份，原值为空时结果还是空，活动效果会少算，而且不报错。它是 `record` 里单独的一条更新，要求恰好改到一行；没有并进「标成已用」那条，免得 `insert` 与映射器各写一遍快照的形状。
4. 读的一侧按订单自己的 `quote_no` 认，引擎收 `POS_SALE_FACTS` 与 `COUNTER_QUOTE_V1` 两个值。付清时记会员身份（`recordCanonicalMembership`）也必须带订单的 `quote_no`：只按 `retained_ref` 认，以前建的单会命中两张，付款会被「恰好一行」的检查挡下。
5. 分摊补上券与人工优惠。步序是活动、券、人工优惠；券的 `benefit_ref` 与 `application_ref` 都是券号，状态与活动一起走（已预占 → 已核销或已取消）；人工优惠没有可占用的东西，状态与引用为空。取值在 `PriceQuoteAllocationCodes`。
6. 报价行上券与人工优惠分成两列。以前券那一列恒为 0，两项合在人工优惠里。每行的券额按「活动之后减掉的那部分」摊出来，余数归人工优惠：订单行只存实付，分不出这两项。

**没改**：金额、对外接口、库表、旧建单接口、线上、行业试算。以前建的单不迁不改。

**读订单 `quote_no` 的地方**（逐个读过代码）

| 哪里 | 读什么 | 换成确认的那张后 |
|---|---|---|
| `PaymentPortImpl`、`OrderPlacementPortImpl` | 币种 | 够用，两张相同 |
| `PosActivitySaleMapper`：付清、取消、活动效果 | 会员号、会员身份、活动分摊 | 够用，新旧都认，有测试 |
| 小票、订单详情、按商品退款 | 不读报价；退款按订单行的实付 | 不受影响 |
| 开票 `SubOrderInvoiceSourcePortImpl` | 按行业来源绑定的报价号找 | 不受影响 |
| `CounterQuoteCoupons`、`IndustryBenefitOrderServiceImpl#placed`、`CounterQuoteServiceImpl` | 按 `COUNTER` 与 `retained_ref`、`source_no` 找 | 不受影响 |

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 金额一分不变：11 种单（无优惠、整单活动、单品加整单活动、券、人工优惠、会员、改价与手输金额、全都有、挂单认领、餐饮、美业），改前的数取自 `v2@4a874fabbd` | `StoreOrderOneQuoteTest` | 过 |
| 只有一张头、订单指向它、行数相等、各行之和等于头 | 同上 | 过 |
| 付清记会员身份、活动效果算得到；两套报价的旧单照样付清、同数；取消放回活动与券；旧建单仍自己写一套 | 同上 | 过 |
| 同样的 SQL 在 MySQL 上 | `StoreOrderMysqlTest`、`PosSaleCanonicalMysqlTest` | **没跑**，留到统一测试 |

`StoreOrderOneQuoteTest` 用内存库、真的试算与报价 SQL；活动、券、商品、会员是替身。

**回退**：还原提交即可，建单不会报错。两处代价都在换包后建的单上：旧代码读不到它们的活动分摊，活动效果会少算；在回退期间付清的，会员身份与「已核销」没有记上，重新上线后要另补。

### 6.2 第 2 到 7 步怎么验证与回退

| 步 | 验证 | 回退 |
|---|---|---|
| 2 | 一组固定的车（§2.4 每条至少一车）记下改前改后的数；台币每项优惠、每行分摊都能被 100 整除 | 还原提交。报价 5 分钟过期，已建的单不受影响 |
| 3 | 同一组车，换端口前后逐分相同（Q10「改过价的行不再参加单品优惠」定在第 3 步合入之后，没有随第 3 步实现；已另外实现，见 §6.7） | 还原提交；旧端口留到第 5 步后再删 |
| 4 | 柜台卖一件特价：明细里有活动号，名额减 1；取消后加回来 | 还原提交 |
| 5 | 先开 `COMPARE`：按旧的算、新的也算一遍，只记差异。差异都解释得了再切 `UNIFIED` | 开关拨回 `LEGACY` |
| 6 | 行业试算原有用例：台币算税的几条按 §3.5 改预期，其余不改，全过；加活动与券的用例；§3.5 的例子，报价的税额与发票的税额相等；带服务费的单开得出票 | 门店停用计价配置即退回原样 |
| 7 | 随迁移方案定 | 随迁移方案定 |

**第 1 步做完后，后面几步要跟着改的**

| 步 | 跟着改什么 |
|---|---|
| 2（已做） | `PosSaleQuote#record` 里把券摊到行的那一次 `LineShares.allocate` 也要传步长；打开 `taiwanDiscountsLandOnWholeDollars` |
| 3（已做） | `OrderBenefitPort` 直接给出每行的券额，`PosSaleQuote#record` 不再从实付倒推；券的取整从 `StoreOrderBenefitPricing#coupon` 搬进营销（§6.3） |
| 4（已做） | 特价成为一条活动分摊；打开 `aFlashPriceShowsUpAsAnActivity` |
| 5 | 线上报价用新的引擎值时，加进 `PosActivitySaleMapper.SALE_ENGINES`，否则付清与活动效果读不到 |
| 7 | 会员号从 `facts_snapshot` 换成列时，`recordFacts` 与 `JSON_SET` 那条一起改。行现在到建单才写；去掉 `result_snapshot` 里的行，要先改成试算时就写行 |

**第 2 步做完后，后面几步要跟着改的**

| 步 | 跟着改什么 |
|---|---|
| 5 | 线上换过来时，`ActivityPricingServiceImpl` 的 `candidates`、`UnifiedOrderActivityPricingServiceImpl` 的线上分支、`CouponUseServiceImpl#quote`、`OrderServiceImpl` 里摊到行的那一次都要按步长 |
| 6 | 费用与税按 §3.5 取到元；行业试算换到同一个入口后，`PricingManualPlanCompiler` 的减额也按步长。开票摊折扣已提前做（§6.6），费用行进发票仍在这一步 |
| 7 | 「取整」现在并在人工优惠里（§6.3）；报价头有了取整那一列后分出来 |

**第 7 步的数据方案（只写不执行）**：主库各版本表按「一版一行」写进 `ord_pricing_definition`，`definition_kind` 区分，范围取自原表的商家与门店，`content` 放原来的正文；报价上记的版本号保持原值，历史报价才对得上。写入前先改唯一键。代码先双写、按定义号核对两边、再切读，最后删旧表。旧表有没有数据要先看 §8 的 S5：没有就直接切，不迁。

### 6.3 第 2 步：进位与分摊统一到步长（已实现）

**做成的样子**

1. 步长只在 `CashStepPolicy` 登记，`CashSteps#of(币种)` 是算价唯一问它的地方，小数位取自市场配置。会员营销的 `posEvaluate` 手里本来就有市场，直接问 `CashStepPolicy`。
2. 活动在会员营销那一侧取：建单扣量时要拿同一个数比对，两边必须是同一段算法。特价、买赠逐件取，满减、折扣、组合取合计。端口签名没有变。新模型的整单活动（`UnifiedOrderActivityPricingServiceImpl`）同样处理。
3. **券在零售这一侧取**，没有改 `CouponCalculation`。算券的 `CouponUseServiceImpl#quote` 线上与柜台共用，端口不带币种与渠道，在里面取会连线上的价一起改。取完不足一元的券当用不上，回 `COUPON_NOT_APPLICABLE`。
4. 整单人工优惠与行业自己的整单优惠逐项取。店员填减 1.77 元，减 1 元。
5. 应收再取一次整（第 8 步）。去掉的零头记成一项优惠，名字叫「取整」，种类仍是人工优惠：`discounts[].kind` 的取值不变（§5.4）。只有标价或改过的单价带零头时才出现。
6. 摊到行按 §3.1 的规则。试算、订单行实付、报价的活动与券分摊用同一个方法、同一个步长，三层对得上。

**没改**：线上下单、行业试算、费用与税、`CouponCalculation`、对外接口、库表。存量未付单不迁不改。

**现在还会算出台币零头的地方**（读代码得到）

| 哪里 | 为什么 | 哪一步 |
|---|---|---|
| 线上下单：活动、折扣券、平台活动、摊到行 | 与柜台不是同一段算法 | 第 5 步 |
| 行业试算：税、按比例的费用、人工改价 | 都算到分 | 第 6 步 |
| 餐饮后付没选优惠：按批次应收直接建单 | 应收由行业给，不经过这段试算 | 第 6 步 |
| 旧建单接口（端上带优惠金额）、离线补传 | 金额由端上给，合计照收。行上整元摊不完的零头落在一行 | 随旧接口下线 |
| ~~门店单开票把折扣摊到课税别（`SubOrderInvoiceSourcePortImpl`）~~ | 原来摊到分，`TwEguiRegime#dollars` 遇到带角分的明细会拒 | 已修（2026-12-23，§6.6） |

旧建单接口还有一处变化：端上带来的台币活动金额若有零头，现在与服务端重算的数不等，会被拒。

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 有角分的币种一分不变：11 种单。先把用例的币种换成人民币，在没改的代码上跑通，再改 | `StoreOrderOneQuoteTest`、`CounterQuoteServiceTest` | 过 |
| 台币同样 11 种单：每项优惠、应收、每行实付都是整元，报价三层对得上 | `StoreOrderOneQuoteTest` | 过 |
| 台币 95 折、满减、券、叠加、不足一元的券、标价带零头 | `CounterQuoteServiceTest` | 过 |
| 台币按行退，三行分三次退完等于实付 | `StoreOrderOneQuoteTest` | 过 |
| 活动逐类取整；试算与建单扣量是同一个数；线上不变 | `PosActivityCashStepTest` | 过 |
| 分摊：随机一千组，合计相等、不超行金额、落在步长上 | `LineSharesTest` | 过 |
| 步长只在一处定义 | `CashStepsTest`、`CashStepGuardTest` | 过 |
| 同样的单在 MySQL 上 | `StoreOrderMysqlTest`、`PosSaleCanonicalMysqlTest` | **没跑**，只确认能编译 |

`CashStepGuardTest` 里原来列着收款与退款侧八处自己写死的 `TWD` 与 100，12-23 已全部改问 `CashSteps`，基线清空，多一处就红。每处改之前先用测试钉住台币与人民币的结果（`CollectionCashStepTest`、`AfterSaleWholeDollarTest`、`StoreOrderCollectionServiceTest`、`AcquiringStoreTerminalPaymentPortTest`、`AcquiringPaymentInitiationPortTest`），改前改后都过，金额没有变。

**回退**：还原提交。报价 5 分钟过期，已建的单不受影响。

### 6.4 第 3 步：优惠只从会员营销一个端口取（已实现）

**做成的样子**

1. 端口 `OrderBenefitPort` 与 `CouponPort` 放在一起，实现 `OrderBenefitPortImpl` 在会员营销。零售给顾客、门店、币种、行与收银员的选择；回来每一项减了多少、每行减多少、谁出资、按哪一版规则。
2. 搬过去的：单品先、整单至多一个且取减得最多、没用上的列出来；点名的用不上就报错；券只收商家出资的、按活动之后的金额算、向下取到步长；活动与券摊到行；占用的先后与「一行至多一个活动」的检查。`BenefitCart`（除不尽件数的行拆段）一起搬走，零售只给行金额。
3. 留在零售的：整单人工优惠、应收取整、行实付、拼报价。
4. 一个活动、一张券各减多少没有动，实现里仍问 `PosActivityPort` 与 `CouponPort`。
5. 时机：建单事务里占；取消时活动与券都在交易事务提交之后放；整单退完两样一起退。只有取消时放活动名额这一处改了时机（见下面「取消时放名额的时机」），其余照旧。
6. 分摊的算法移到公共包 `ProportionalShares`，会员营销与零售用同一份；`LineShares` 转调它，原来的调用方不用改。

**与原来的设计不一样的地方**

| 原来写的 | 做成的 | 原因 |
|---|---|---|
| `occupy(订单号, List<Applied>)`，没有返回 | 另要行与顾客；返回使用记录号、规则版本、每行减额 | 占名额时要锁着活动重算一遍，金额差一分就拒；使用记录号要写进报价的分摊 |
| 一个 `release` | 活动与券可以分开放 | 取消时先各看这一单用没用：没用活动的单、没用券的单不多一次跨库调用 |
| 零售给币种与步长 | 只给币种 | 步长由币种决定，实现问 `CashSteps`。两个一起传，就可能传得对不上 |
| 营销回「用的哪一版规则」 | 活动有，券为空 | 柜台试算原来不带版本，这次加上，与占用时记的是同一个数。券的规则在发券时已经定在那一张上，券号就说明了 |
| 顾客显式传入后 §2.4 第 5 条消失 | 没有消失 | 柜台算活动与券本来就按传进来的会员判。按收银员判的是取价里的特价（`GoodsQueryPortImpl`），第 4 步处理 |

**金额**：订单合计、每项优惠、行实付、占用次序都没有变，四个比对测试里原有的期望值一个没改。

只有一处记录会不同：**券与整单人工优惠同时用的单，报价行上两者各占多少，每行最多差一个步长**（台币一元），两项的合计不变，行实付也不变。以前券额从实付倒推，现在由会员营销先摊好。现有代码没有地方读这个拆分：付清与取消只改分摊的状态，活动效果只读活动那一种。已用的十一种单里拆分都没有变。

两边各自补余数，偶尔（随机测算约万分之八）券会比那一行减掉的总数多一个步长，人工优惠就成了负数。`PosSaleQuote#within` 把多出来的挪到还有余地的行。例子：6、6、2 元三行，券 3 元、人工优惠 1 元，第三行实付 2 元，券却分到 1 元。

**旧方法谁还在用**

| 方法 | 还在用的 | 什么时候删 |
|---|---|---|
| `PosActivityPort` 全部 | 只剩 `OrderBenefitPortImpl` | 第 5 步 |
| `CouponPort#allocate`、`#markUsed`、`#release` | `OrderBenefitPortImpl`；线上的 `OrderServiceImpl`；线上单退款后的 `AfterSaleResourceReturn`、`AfterSaleServiceImpl`、`RefundObligationServiceImpl`；选最省券的 `CouponBestAppServiceImpl` 用 `allocate` | 第 5 步 |
| `CampaignPort` 的五个下单方法 | 线上的 `OrderServiceImpl` | 第 5 步 |

`OrderBenefitPortGuardTest` 守着：交易域直接调这些方法的地方列在名单里（四个类），只减不增。

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 换端口前后逐分相同：11 种单，两种币 | `StoreOrderOneQuoteTest`（62 条，其中 10 条是新加的券与人工优惠拆分，值取自换之前的代码；2 条是取消时放回的时机） | 过 |
| 占用次序、写下的订单与行 | `StoreSalePlacementTest` | 过 |
| 柜台试算、行业门店单 | `CounterQuoteServiceTest`（特价那条仍停用）、`IndustryBenefitOrderServiceTest` | 过 |
| 端口自己：先后、取舍、报错、顾客、占用、放回；随机车占用时每行减额与试算相同 | `OrderBenefitPortTest` | 过 |
| 券加人工优惠没有负数 | `PosSaleQuoteTest` | 过 |
| 试算与占用说的是同一版规则 | `PosActivityQuoteTest` | 过 |
| 整个应用装配起来、同样的单在 MySQL 上 | `IndustryBenefitOrderScenarioTest`、`RetailItemBenefitFlowTest`、`MemberMarketingWithoutLegacyTablesTest`、`StoreOrderMysqlTest`、`PosSaleCanonicalMysqlTest` | **没跑**，只确认能编译 |

**取消时放名额的时机**（2026-12-23 用户定）：原来活动名额在交易事务里放。会员营销是另一个库，放回自己提交；后面若有一步失败、取消没成，单还能付，名额已经放掉了（单元测试里复现过：放库存失败，交易回滚，名额已放）。现在挪到交易事务提交之后，与券一起放。

- 取消没成：活动名额与券都不放，分摊仍是已预占。
- 取消成了、放回失败：接口报错，单已是已取消。再取消一次会补上；以前已取消的单再取消只补券，不补名额。没有自动重试，与券原来的做法一样。
- 用例：`StoreOrderOneQuoteTest` 的 `aCancelThatRollsBackGivesNothingBack`、`cancellingAgainMakesUpForAReleaseThatFailed`。

**回退**：还原提交。没有库表与接口的变化，报价与已建的单不受影响。

### 6.5 第 4 步：报价从标价开始，特价是单品优惠（已实现）

**做成的样子**

1. **标价**：`SkuSnapshot#listPrice()`，等于成交价加特价减掉的。它是算出来的，不是新的一列：成交价、特价活动号、特价减额三个值与以前一样，其余二十多个调用方不用动。取价顺序仍只在 `SkuListPrices#pick`。
2. **柜台**：行单价从标价开始。端上不送单价、送特价后的价、送标价，都算没改过价；别的价才是改价，要 `biz:order:reprice`。返回的 `listPriceMinor` 与 `unitPriceMinor` 都是标价。
3. **美业**：送来的行金额等于现价 × 件数时，换成标价再算，建单也用标价。应收不变，所以美业带来的「应收核对」照样对得上。**餐饮**的行金额是点单时定的，不换。
4. **特价由会员营销给**：每件减「标价 − 特价」，向下取到步长；带活动号、名称、出资方、规则版本与每行减额。
5. **一行至多一项单品优惠**：几个特价取减得最多的；特价碰上买赠，逐行取减得多的，一样多给特价；买赠之间照旧，先到先得。
6. **特价是价签上的价**：按标价卖的行，活动选「不用」、只点名别的活动、行业单没选活动，都照样有特价。以前特价在取价里，怎么选都有，这里保持一样。店员点了名的先给，剩下的行才轮到没点名的特价。手输的行、餐饮的行没有这一条，照旧只在自动带出或点名时算；店员改过价的行一概不给（§6.7）。
7. **占用**：与别的活动一样，在建单事务里占，一单占一份、预算按减额占；取消成了之后放回，整单退完也放回。报价里多存一项「每个单品活动减在哪几行」，占用时按同样的行重算，否则两个单品活动会互相算进对方的行，金额对不上被拒。它存在报价正文里，不对外，不动库表。
8. **线上与柜台认的是同一个特价**：「是不是限时特价」只有一处判断（`ActivityPricingServiceImpl#limitedPrice`），取价与柜台都问它。成团价不是；集单价是，线上一直按它卖，柜台原来也是经取价按它卖的。只认点了名的商品，多规格商品不给。

**受众按这一单的顾客判**，不看登录的店员。散客与没登录的线上顾客同一个判法：

| 特价限给谁 | 散客 |
|---|---|
| 没有限制 | 给 |
| 会员等级、来源、标签、人群 | 不给：不知道是谁，就证明不了够得上 |
| 非会员 | 给：没有报会员就是非会员。店员可以提醒会员报号，但拦不住会员不报号来拿新客价，线上不登录看价也一样 |

**建单时怎么比价**：带报价的单比标价，标价变了回 `PRICE_CHANGED`。特价来去不算改价：报价之后特价才开始，按报价卖；特价结束了、名额被别人占走了，占用时回 `ACTIVITY_CHOICE_UNAVAILABLE`，重新试算就是标价。没带报价的单仍比成交价。

**应收会变的情形**（没有特价的商品一律不变。例子：A 标价 25 元、特价 20 元）

| # | 情形 | 以前 | 现在 | 为什么 |
|---|---|---|---|---|
| 1 | 台币，特价带零头：标价 90、特价 88.75，买 1 件 | 88 元（88.75 去掉零头） | 89 元 | 减额向下取到元：该减 1.25，减 1 |
| 2 | 预算只剩 10 元，买 3 件 A | 60 元 | 75 元 | 该减 15 元，预算不够就用不上。与别的活动同一口径（§9 Q4） |
| 3 | 特价限会员，顾客是会员、店员不是 | 25 元 | 20 元 | 按顾客判 |
| 4 | 特价限会员，店员是会员、顾客是散客 | 20 元 | 25 元 | 同上 |
| 5 | 特价加「买 2 送 1」，买 3 件 A | 40 元（特价后再送 1 件） | 50 元（只送 1 件，减 25；特价只减 15） | 一行只有一项单品优惠 |
| 6 | 特价加「满 50 减 10」，2 件 A 加 15 元的别的货 | 45 元 | 55 元 | 特价减过的行不参加满减，剩下 15 元不够门槛 |
| 7 | 多规格商品设了特价，标价 90、特价 30，自动带出活动 | 30 元 | 90 元 | 与线上一样不给，免得大小规格一个价 |
| 8 | 特价按全部商品或按分类设，自动带出 | 20 元 | 25 元 | 与线上一样只认点名的。现在建不出这种活动，只可能是以前的数据 |
| 9 | 特价是另一家门店的门店级活动 | 20 元 | 25 元 | 取价不看活动是哪家店的，活动那一步看 |
| 10 | 店长把 A 手动改回 25 元，活动选「不用」 | 25 元 | 20 元 | 填的就是标价，等于没改价。Q10 实现后仍是这样：端上只送单价，25 元是店长填的还是标价本身，服务端分不出（§6.7） |
| 11 | 餐饮的行，自动带出，商品有集单价 20 元 | 25 元 | 20 元 | 集单价也是特价，两边同一个判断。店员改过价的行原来也在这一条里，Q10 实现后按改后的价卖（§6.7） |

应收不变、明细会变的：有特价的行单价从 20 变 25，商品额、优惠额都变大，多一条活动。券与整单人工优惠仍按特价后的金额算。

名额现在真的扣，会比以前早用完。用完之后按标价卖，与以前一样。

**还没换过来的**

| 哪里 | 现在怎样 | 等哪一步 |
|---|---|---|
| 没有报价的单：旧建单接口、离线补传、美业没选优惠也不核应收的、美业 H5 预付 | 照旧按特价卖，不记活动、不扣名额 | G29 |
| 按预约取价的美业门店，打开了 `shop.beauty.booking.canonical-marketing` 又有特价活动 | 取价直接被拒，报不了价。这一步没有动它 | 另定 |
| 柜台挂单 | 挂单时仍要送当时的成交价。认领后试算若特价还在，不提示「价变了」 | 不用改 |

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 特价来去，标价不动；成交价、活动号、减额与以前一样；普通取价与预约取价都是 | `SkuListPricesTest` | 过 |
| 每件减额取到元；受众按顾客、散客；名额与预算用完；多规格、全部商品、按分类；成团价与集单价；同一情形线上给不给 | `LimitedPriceAtTheCounterTest` | 过 |
| 不论活动怎么选都有特价；改过价的行没有；特价之间、特价与买赠怎么取；占用与试算每行相同 | `OrderBenefitPortTest` | 过 |
| 特价出现在明细里；与满减一起；用不上时按标价；建单带标价与行；标价变了才算改价；挂单不误报 | `CounterQuoteServiceTest` | 过 |
| 美业换成标价、应收不变；餐饮不换 | `IndustryBenefitOrderServiceTest` | 过 |
| 真的写表：分摊有特价那一条，名额减一、取消加回；最后一份被占走时不建单；11 种没有特价的单一分不变 | `StoreOrderOneQuoteTest` | 过 |
| 整个应用装配起来、真的扣会员营销库、同样的单在 MySQL 上 | `RetailItemBenefitFlowTest`、`IndustryBenefitOrderScenarioTest`、`StoreOrderMysqlTest` 等 | **没跑**，只确认能编译 |

`PosActivityCashStepTest` 里那条特价用例原来没有点名商品，补上了点名，期望值没动。

**回退**：还原提交。没有库表与接口的变化。换包时手里没用掉的特价报价，标价那一栏存的是旧值，会回 `PRICE_CHANGED`，重新试算即可；没有特价的报价照样能用。已建的单不受影响，取消、退款照常放回名额。

### 6.6 开票把折扣归到课税别：按行实付，落到步长（提前做的第 6 步一处，已实现）

用户 2026-12-23 定了两条：不等第 6 步，先修这一处；折扣减在哪一行，就归哪一行的课税别（Q13）。

**原来的现象**（单元测试复现）：应税 90 元、免税 25 元，优惠 10 元。来源按金额比例给出两行折扣 −7.83 与 −2.17，`TwEguiRegime#amounts` 对散客和打统编的都回 `INVOICE_SOURCE_NOT_READY`。

**做成的样子**，只改 `SubOrderInvoiceSourcePortImpl` 归折扣的这一段：

1. **按行实付归**：每个课税别减掉的 = 商品金额 − 行实付，按行加起来。上面的例子若是应税那件特价 80，折扣就是一行 −10 应税，发票应税 80、免税 25。
2. **落到步长**：线上单的行实付摊到分，按课税别加起来会带角分。用 `ProportionalShares#toStep` 收到步长上，合计不变，每个课税别动不到一元。步长仍问 `CashSteps`。
3. **什么时候退回按金额比例**：各行减掉的合计不等于优惠加点数，某个课税别的实付比金额还多，或单上有称重差价。没有行实付的旧单（库里是 0）就落在这里。按比例分时也按步长：10 元分成 8 与 2。
4. **优惠与点数都有**：两笔各出各的行，合计各自不变，每个课税别剩下的正好是行实付之和。行实付只记了一共减多少，没有分开记优惠与点数，所以这两笔在课税别之间怎么分是按比例推的，不影响任何一个课税别的合计与税额。
5. **净额不为负**：第二笔按第一笔分完剩下的分。例（按比例时）：应税 5、零税率 20、免税 50，优惠 20、点数 50。都按原金额分，应税先扣 2 再扣 4，成了 −1；按剩下的分，扣 2 再扣 3，正好扣完。减得比剩下的还多，在来源这里就回 `INVOICE_SOURCE_NOT_READY`。
6. **总额本身带零头**（台币旧单）：零头不舍不补，留在一行上，合计仍等于原额。发票总额必须等于实付，舍掉或补齐都会让两者对不上。这种单照旧由开票规则拒。
7. 运费不分，一直是一行应税。称重差价现在没有代码写它，恒为 0。

**开票明细会变的**（元）

| 单 | 以前 | 现在 |
|---|---|---|
| 应税 90 特价 80，免税 25 | −7.83 应税、−2.17 免税，拒 | −10 应税 |
| 应税 1,000 特价 800，免税 1,000 | 各 −100，应税合计 900，税 43 | −200 应税，应税合计 800，税 38 |
| 旧单没有行实付：应税 90、免税 25，优惠 10 | −7.83、−2.17，拒 | −8、−2 |

**没变的**：只有一种课税别的单（整笔一行）；没有优惠与点数的单；没有行实付、币种又有角分的单。有行实付的单不分币种都按行归：减在哪一行与币种无关。

**没有改、但要知道的**

- 商品行自己带角分的（标价 30.50 元，靠「取整」那一项优惠凑成整元），一种课税别也开不出：拒的是商品行，不是折扣行。归第 6 步的「行金额摊成整元」（§3.5）。
- 退款不走这一段。开票后退款是作废或按退款总额开折让（`InvoiceServiceImpl#allowance`），税额由 `TwEguiRegime#allowanceTax` 按原发票应税占比算到整元，不看退的是哪一行；退款额带角分时一样拒。开票前退过款的单本来就不开。
- 换包时还没开票的开票申请：申请记了来源明细的指纹，明细变了的单（上表第二行那种）开票时回 `CONFLICT`，要重新提交申请。

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 减在哪一行归哪一行；优惠与点数都有；行实付带角分收到整元；行实付用不上时退回按比例；随机三千张单（两种币），每个课税别剩下的正好是行实付之和 | `SubOrderInvoiceSourcePortImplTest` | 过 |
| 按比例时：整元、合计等于实付、没有负数（随机三千张台币单），以前开得出的明细不变；人民币摊到分、单一课税别整笔一行，先在没改的代码上跑通 | `SubOrderInvoiceSourcePortImplTest` | 过 |
| 已摊好的份额收到步长 | `LineSharesTest` | 过 |
| 开票规则拒 −7.83 与 −2.17，收整元 | `TwRulesTest` | 过 |
| 这一处的分摊必须带步长 | `CashStepGuardTest` | 过 |
| 同样的单在 MySQL 上 | `StoreOrderMysqlTest`（一条预期跟着改了，数是手算的） | **没跑**，只确认能编译 |
| 真的上传到开票平台 | 无 | **没有验证** |

**回退**：还原提交。没有库表与接口的变化，已开的发票不受影响。

### 6.7 Q10：店员改过价的行不参加单品优惠（已实现）

**原来的现象**（单元测试复现）：标价 100 元、特价 90 元，店员改成 95 元，自动带出时又减 5 元，收 90 元，还占掉一个特价名额。

**做成的样子**

1. `OrderBenefitPort.Line` 加 `repriced`：店员改过这一行的价。柜台试算判「有没有改价」的那一处顺手给出，判法没变（§6.5 第 2 条：不送单价、送成交价、送标价都不算改价）。
2. 只改 `OrderBenefitPortImpl` 求单品活动的入口：改过价的行不给单品活动看，特价、买赠都一样，自动带出与点名也一样。整单活动与券仍看整车，这一行按改后的价算进门槛与分摊。
3. 占用没有改：它按试算记下的「每个单品活动减在哪几行」重算，改过价的行不在里面，也就不占名额与预算。
4. 点名的单品活动只够得上改过价的行时，与别的用不上一样回 `ACTIVITY_CHOICE_UNAVAILABLE`。
5. 成团价只在团里算，柜台本来就不给，不受影响。

**买赠遇到改过价的行**：买赠按行算，同一行里既有「买」也有「赠」，不跨行凑件数。改价定的是整行的成交价，所以这一行不凑「买」、也不当「赠」；同一件货没改价的另一行照自己的件数算。

**应收会变的情形**（都要店员改过价；没有改价行的单一律不变）

| # | 情形 | 以前 | 现在 |
|---|---|---|---|
| 1 | 标价 100、特价 90，改成 95，自动带出或点名特价 | 90 元；点名同 | 自动带出 95 元；点名回 40035 |
| 2 | 同上，另有「满 90 减 10」，自动带出 | 90 元（特价减过，不参加满减） | 85 元（按 95 元进门槛，减 10） |
| 3 | 同一件货两行，一行改成 95、一行没改，自动带出特价与「满 90 减 10」 | 180 元（两行都是 90） | 175 元（95 减 10，另一行 90） |
| 4 | 「买 2 送 1」，3 件标价 25 元的货改成 20 元 | 40 元 | 60 元 |
| 5 | 改得比特价还低，例如改成 88 元 | 88 元 | 88 元（不变） |

第 2、3 条说明：改过价的行现在能参加整单活动，应收可能比以前低。

**餐饮与美业不受影响**

- 餐饮的行金额由桌单给，不是店员在这里改的价，不标 `repriced`，自动带出时照旧有单品优惠。端口上也没有「菜改过价」这个事实；餐饮以后要在桌单里改单个菜的价，要另加字段。
- 美业按门店现价卖，行上不能改价，对不上现价就回 `PRICE_CHANGED`。换回标价再算（§6.5 第 3 条）照旧。

**没有换过来的**：没有报价的旧建单接口，活动金额由端上算好带来，仍照端上的收。

**验证**

| 验什么 | 用例 | 跑了没有 |
|---|---|---|
| 特价、买赠都不给改过价的行；点名时报错；同货没改价的行照给；占用与试算每行相同 | `OrderBenefitPortTest` | 过 |
| 整单活动按改后的价算门槛与分摊，券的基数也是；行业定价的行不受影响 | `OrderBenefitPortTest` | 过 |
| 上表第 1 到 3 条 | `CounterQuoteServiceTest` | 过 |
| 建单后订单与分摊没有特价，名额没少 | `StoreOrderOneQuoteTest` | 过 |
| 上表第 4 条 | 规则有用例，数是手算的 | — |
| 同样的单在 MySQL 上 | `StoreOrderMysqlTest`、`RetailItemBenefitFlowTest` | **没跑**，只确认能编译 |

已有用例的期望值一个没改。`OrderBenefitPortTest` 里原来用「不是标价」代表改过价的那一行，改成标上 `repriced`，期望值不变。

**回退**：还原提交。没有库表与接口的变化。

## 7 风险与过渡

| 风险 | 影响 | 怎么办 |
|---|---|---|
| 换包时手里还有没用掉的报价 | 第 2、4 步后，活动重算的数或标价与报价里的不等，建单被拒 | 报价 5 分钟过期；拒了 Pocket 会重新试算，收银员看到新金额 |
| 已认领的挂单 | 同上。挂单不受影响：建单失败会回到已认领 | 不用处理。挂单 15 分钟失效 |
| 未付的门店订单 | 不受影响：应收在建单时已定 | 台币带零头的存量未付单收不了款，用 S4 第二句找出来，取消重开 |
| 餐饮已冻结的结帐单 | 冻结里带着应收，重算不等就回 `PRICE_CHANGED`，桌台退回用餐中 | 避开营业高峰换包；店员重新点结帐 |
| 历史订单的行实付 | 线上旧单按平摊、新单按各行实际优惠 | 不回填。退款读订单行上存的数，各按各的 |
| 柜台特价开始扣名额（第 4 步） | 以前没扣，名额会比商家预期用得快 | 上线前告诉商家；存量不补扣 |
| 台湾门店一张单里既有应税又有免税或零税率商品，还卖了特价（第 4 步） | 以前特价不是优惠，开得出发票。现在有了优惠额，摊到两种课税别时会带角分，开票被拒（§6.3 表里那一条，满减与券早就这样）。例：应税 90 元特价 80，加免税 25 元，优惠 10 元摊成 7.83 与 2.17 | 用户 2026-12-23 定提前修，已修（§6.6）：10 元全归应税，发票应税 80、免税 25 |
| 线上切换后优惠额变化（第 5 步） | 顾客看到的价不同 | 先 `COMPARE` 一段时间，差异按 §2.4 逐条归因 |
| 台湾门店现有的税设置是「未税」或税率不是 5%（第 6 步） | 换包后算税被拒，报不了价 | 换包前用 S8 找出来，请商家改成含税 5% 再换 |
| 分摊行变多 | 每单多几行 | 一单的行数乘以优惠项数，量不大；`idx_ord_price_quote_benefit` 已有 |
| 与 G17、G29、G33 改同一批文件 | 冲突 | 第 1 步只改了 `StoreOrderServiceImpl#insert` 里的一行；G17 不碰它，G33 碰的是退款 |

## 8 要到现场只读核对的

只写不执行。列名按现行结构；目标形态里金额列是 `_amount` 结尾。

**S1 每种报价各有多少**（门店交易库）：看哪几条路真的在用。

```sql
SELECT source_type, engine_spec_version, industry_code, status,
       COUNT(*) AS n, MIN(created_at) AS first_at, MAX(created_at) AS last_at
FROM ord_price_quote WHERE deleted = 0
GROUP BY source_type, engine_spec_version, industry_code, status;
```

**S2 有两套报价的单**（门店交易库）：证实 §2.3，顺便核对两套的应收是否一致。

```sql
SELECT COUNT(*) AS orders,
       SUM(c.receivable_minor <> s.receivable_minor) AS receivable_differs,
       SUM(c.activity_discount_minor <> s.activity_discount_minor) AS activity_differs
FROM ord_price_quote c
JOIN ord_store_order o ON o.tenant_no = c.tenant_no AND o.store_order_no = c.retained_ref AND o.deleted = 0
JOIN ord_price_quote s ON s.tenant_no = o.tenant_no AND s.quote_no = o.quote_no AND s.deleted = 0
WHERE c.source_type = 'COUNTER' AND c.status = 'CONSUMED' AND c.deleted = 0
  AND s.quote_no <> c.quote_no;
```

**S3 此刻没用掉的报价与挂单**（门店交易库）：换包前跑。报价的有效期存 UTC，挂单的按库的当前时间写，所以两句用的时间函数不同。

```sql
SELECT 'QUOTE' AS kind, source_type AS k, COUNT(*) AS n FROM ord_price_quote
WHERE status = 'ACTIVE' AND expires_at > UTC_TIMESTAMP(3) AND deleted = 0 GROUP BY source_type
UNION ALL
SELECT 'HOLD', status, COUNT(*) FROM ord_pos_hold
WHERE status IN ('OPEN', 'CLAIMED') AND expires_at > NOW(3) GROUP BY status;
```

**S4 台币带零头的单**（门店交易库）：§2.4 第 15 条在现场有没有发生。

```sql
SELECT caller, admission_kind, status, COUNT(*) AS n, MIN(created_at) AS first_at, MAX(created_at) AS last_at
FROM ord_store_order
WHERE currency = 'TWD' AND pay_amount % 100 <> 0 AND deleted = 0
GROUP BY caller, admission_kind, status;
```

第一句只看有没有、是哪一类。要取消重开，用第二句列出单号（列名已对过门店交易库基线）：

```sql
SELECT entity_no, store_no, store_order_no, client_order_no, caller, admission_kind,
       goods_amount, discount_amount, pay_amount, created_at
FROM ord_store_order
WHERE currency = 'TWD' AND pay_amount % 100 <> 0 AND status = 'WAIT_PAY' AND deleted = 0
ORDER BY entity_no, store_no, created_at;
```

**S5 计价那一组表在哪个库、有没有数据**（主库与门店交易库各跑一次；先跑第一句，表在才跑第二句）

```sql
SELECT table_schema, table_name, table_rows FROM information_schema.tables
WHERE table_name LIKE 'ord\_pricing\_%' OR table_name LIKE 'ord\_store\_pricing\_%'
   OR table_name IN ('ord_manual_price_policy', 'ord_manual_price_adjustment', 'ful_freight_template');

SELECT industry_code, status, COUNT(*) AS stores FROM ord_store_pricing_config
WHERE deleted = 0 GROUP BY industry_code, status;
```

`table_rows` 是估计值，只用来判断有没有；要准数再对那张表 `COUNT(*)`。

**S6 正在进行的活动是哪几类**（会员营销库）：第 4、5 步会改变哪些活动的结果。

```sql
SELECT owner, benefit_type, trigger_type, COUNT(*) AS n, COUNT(DISTINCT entity_no) AS entities
FROM pmt_activity
WHERE status = 'RUNNING' AND deleted = 0
GROUP BY owner, benefit_type, trigger_type;
```

**S7 线上行实付与新口径差多少**（门店交易库）：估算第 5 步对退款的影响面，只看用了单品活动的行。

```sql
SELECT i.activity_benefit_type, COUNT(DISTINCT i.store_order_no) AS orders, COUNT(*) AS lines_n
FROM ord_item i
JOIN ord_store_order o ON o.tenant_no = i.tenant_no AND o.store_order_no = i.store_order_no AND o.deleted = 0
WHERE o.pay_group_no IS NOT NULL AND i.activity_no IS NOT NULL AND i.deleted = 0
GROUP BY i.activity_benefit_type;
```

**S8 税设置现在填的是什么**（主库）：第 6 步前看台湾门店有没有选「未税」、税率是不是 5%。

```sql
SELECT setting_key, setting_value, updated_at FROM sys_setting
WHERE setting_key = 'pricing.tax.default' OR setting_key LIKE 'pricing.tax.merchant.%';
```

## 9 口径（用户 2026-12-23 都已定，共十三项）

| # | 要定什么 | 建议 | 理由 | 卡住 |
|---|---|---|---|---|
| Q1 | 台币优惠的零头往哪边取 | **已定（2026-12-23）：减额一律向下取到元** | 原建议是四舍五入，用户没有采纳。费用与税不在这一条里，见 §3.5 | 不再卡 |
| Q2 | 特价、买赠减过的行，还参不参加满减 | **已定（2026-12-23）：不参加** | 同一件货不重复让利。线上会比现在少减一些，见 §3.3 | 不再卡 |
| Q3 | 满减门槛按哪些货算 | **已定（2026-12-23）：只算参加的货，不含减过的行** | 与 Q2 一致：不参加的货也不该帮着凑门槛 | 不再卡 |
| Q4 | 活动预算不够减满时 | **已定（2026-12-23）：当用不上** | 减一部分会让页面上写的「满 50 减 8」变成减 5。线上现在减剩下的 | 不再卡 |
| Q5 | 线上建单要不要核对顾客看到的价 | **已定（2026-12-23）：要，对不上让页面重新预览** | 不声不响按另一个价建单，是投诉的来源 | 不再卡 |
| Q6 | 服务费按折前还是折后算 | **已定（2026-12-23）：按折前算** | 餐饮现在就是这样算的，见 §3.5 | 不再卡 |
| Q7 | 柜台的费用与税怎么算 | **已定（2026-12-23）：按台湾规定，见 §3.5** | 收不收服务费由商家配，没配就没有；收了就含税、计税、开进发票。标价含税，应收不变，只是多记一个税额 | 不再卡 |
| Q8 | 柜台的整单人工优惠要不要限额与审批 | **已定（2026-12-23）：要，用餐饮那一套（T3.19）** | 现在有改价权限就能减到 0 元 | 不再卡 |
| Q9 | 会员价与等级折扣放哪一步 | **已定（2026-12-23）：第 2 步，与特价二选一取减得多的** | 会员价是「这件货对他卖多少」，与特价是同一类；叠加会超出商家预期 | 不再卡 |
| Q10 | 店员改过价的行还参不参加单品优惠 | **已定（2026-12-23）：不参加；整单活动与券照算**；已实现（§6.7） | 改价就是店员定的成交价，不在它上面再让利 | 不再卡 |
| Q11 | 积分算优惠还是付款 | **已定（2026-12-23）：付款，排在应收之后** | 积分归支付库；线上现在就是先定应收、再抵扣。积分抵扣开票时扣不扣销售额，没查到适用店家的规定，要另问会计师 | 不再卡 |
| Q12 | 平台活动、平台券柜台收不收 | **已定（2026-12-23）：先不收** | 收了要有平台补给商家的结算，柜台没有这条 | 不再卡 |
| Q13 | 开票时折扣按什么归到课税别（§6.6） | **已定（2026-12-23）：按各行实付归**，没有行实付的旧单仍按比例；已实现 | 原来按金额比例摊（2026-11-24 用户定的，说的是整单优惠）。特价、买赠只减某一行，按比例摊会让应税合计与税额偏离实际成交：应税 1,000 特价 800 加免税 1,000，税该是 38，开成 43 | 不再卡 |

口径不再卡任何一步，各步只看 §6 的前置。点数抵扣开票时扣不扣销售额，要在第 6 步动发票明细之前问清会计师。

## 10 哪些核对过、哪些是推断

**读代码核对过**：§2 的入口、先后、落表；两套报价；§2.4 的十六条；§2.5；谁在读订单的 `quote_no`；计价那组表不在门店交易库基线里；`ord_pricing_definition` 没有使用者、唯一键与注释矛盾。

**查过法规原文**：§3.5 表里各条的条号与内容，2026-12-23 在全国法规资料库读的。没有请会计师看过。

**推断，没有验证**：

- 计价那组表在现场的主库里是否存在、有没有数据（S5）。
- `PriceQuoteServiceImpl#persist` 的锁落在另一个库上，从 Mapper 扫描规则推出。
- §6.3「现在还会算出台币零头的地方」是读代码得到的，没有逐条跑。
- §2.4 只有第 2 到 5、15 条跑过，其余的金额例子是按代码手算的。
- §6.5「应收会变的情形」里「以前」那一列是按改动前的代码手算的；「现在」那一列，规则都有用例，例子的数是手算的。
- 第 5 步要改的方法是按现在的结构列的，`OrderServiceImpl` 有 4900 多行，开工时要再看一遍。

**没有看**：旧离线补传单按端上金额建单，不经过试算，本设计不改它；渠道来单的金额由外部平台定，也不改。
