# TDD-零售柜台服务端算价（T2.1）

状态：已实现（做法丙第一步，后端）· 2026-12-22 用户定「按做法丙开工」。Pocket 未改；整单退款退券未接（§6）
档位：1（宿主：新端点、对外 JSON、配置项；按建议做法不加表、不加迁移）
关联需求：[零售任务清单](零售-任务清单.md) T2.1、T1.5、T2.2、§14 第 1 项 · [零售节点清单与流程](零售-节点清单与流程.md) R22、R24、R27、X02
关联设计：[TDD-美业与零售隔离](TDD-美业与零售隔离.md) §2.1（任务 E）· [TDD-零售行业端口放开](TDD-零售行业端口放开.md)（任务 C）· [TDD-餐饮点餐 M9](TDD-餐饮点餐M9-零售侧权益调整关单分帐.md) 步骤 2、3
创建：2026-12-22 · 基线 v2@50c265cf8 · 分支 `claude/retail-b2-pricing-014560`

## 结论

1. **试算端口（`PricingCheckoutPort`）现在只算四样：行业给的行价、费用、税、人工改价。** 活动、券、会员价、积分、储值它都不算；选择里一带券就整笔拒绝。餐饮、美业现在拿到的也是这四样。
2. **让它带券是跨仓库的事**，餐饮 M9 在 12-21 核对过并搁置（步骤 2、3）：券在试算引擎里的主人是支付服务，要它先对这个来源报「支持」并出报价证据；定价配置的能力证据现在反过来**要求**券主回「不支持」才放行。
3. 所以 12-22 定的「复用试算端口，零售补一个来源」照字面做，柜台得到的是：服务端核行价、算税、人工改价走审批。**券照样能反复用，活动照样不算**，T2.1 的两个目的都达不到。
4. **对 Pocket 的契约不受影响**：先试算拿报价号，再带报价号建单。这部分可以先定下来（§2.2、§4）。待定的只是服务端背后由谁算（§2.1 三种做法）。
5. 建议做法丙：契约按 12-22 定的走；服务端第一步由零售的柜台报价服务调活动、券各自的主人来算（都在本仓库，现成可用），报价存进试算端口用的同一张表；等试算端口能带活动和券了，再把计算换成调端口，Pocket 不用改。

## §0 对账一 · 需求 → 设计

验收标准按任务说明写成；落点按建议做法丙的第一步。

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 柜台调试算，服务端按门店现价、活动、券、人工改价算出应收，返回报价号 | 新端点 `POST /biz/store-order/quote/create`；`CounterQuoteService`（`shop-core` 交易域）；存 `ord_price_quote`（正文在 `result_snapshot`） |
| AC2 | 带报价号建单，订单金额按报价落，不看端传的优惠金额 | 新端点 `POST /biz/store-order/quote/confirm`；`CounterQuoteService.createOrder` 把报价翻成建单命令交给现有 `StoreOrderService.create` |
| AC3 | 报价过期、不是本店的、不是这张单的、商品行不一致，建单被拒 | §2.3 核对规则 |
| AC4 | 同一张券不能被两张未取消的单同时占用；单取消后券放回 | 经 `CouponPort.markUsed` / `release`（背后是 `CouponUseService.use` / `giveBack`），挂在建单与取消上（§2.5） |
| AC5 | 活动在柜台由服务端求值；建单时扣配额与预算，取消退回 | `PosActivityPort` 拆出只读求值；建单沿用现有 `apply`、取消沿用 `cancel`（§2.6） |
| AC6 | 旧写法（端传优惠金额）在 Pocket 改完前行为不变，有开关可以关 | 旧端点 `POST /biz/store-orders` 不动；配置项 `shop.retail.counter.client-discount`（§2.7） |
| AC7 | 餐饮、美业现有试算与建单不受影响；零售代码不出现行业判断 | 不改 `Pricing*`、`IndustryOrder*`；新代码只认零售柜台（§2.8） |

**孤立项**
- 没落点的 AC：无（用户已定做法丙）。
- 挂不上 AC 的设计：会员等级折扣怎么进报价（T2.2），列在 §3 待定，不在本期落点里。

## §1 现状与影响面

### 1.1 柜台建单现在怎么收优惠

入口 `POST /biz/store-orders` → `StoreOrderServiceImpl.create`。优惠放在请求体的 `adjustments[]`，两种：

| 种类 | 服务端做什么 | 位置 |
|---|---|---|
| `DISCOUNT`（整单优惠，只有金额） | 原样相加，从商品合计里减掉。不问是什么优惠、凭什么给 | `StoreOrderServiceImpl.plan`（490–493 行） |
| `ACTIVITY`（带活动号与金额，须同时带 `activityFactsVersion`） | 服务端按 `pmt_activity` 重算该活动的优惠额，与端传的金额不相等就拒；相等则扣配额与预算、写 `pmt_apply`，并把这一单的报价写进 `ord_price_quote*` | `StoreOrderServiceImpl.insert`（571–620 行）→ `ActivityPricingServiceImpl.apply`（82–163 行） |

- SKU 行的单价：与门店现价不同，且操作人没有 `biz:order:reprice`，拒。
- 券：建单不收券号。`CouponUseService`（`ent_instance` 的订单券）只被商城下单链调用，柜台没有接。
- 取消：`StoreOrderServiceImpl.cancel` 退活动占用（`posActivities.cancel`），不碰券。

Pocket 现在只送一条 `DISCOUNT`，不送活动号（节点清单 R22、R27）。所以服务端虽然有按活动重算的能力，柜台的优惠实际上全是端算的；券在本机比对、不核销（R24）。

**任务清单里「服务端只核门店价、改价权限与活动」的说法要更正一处**：带活动号时服务端是重算比对的，不只是核活动存在。任务清单本会话不改，这里记下。

### 1.2 试算端口现在算什么

`PricingCheckoutPort.quoteStaff(scope, actor, source, selection, key)`：

1. `baseline(selection)`：选择里有券、储值户或积分 → `PRICING_OWNER_UNSUPPORTED`（40190）。
2. 准备（`PricingPreparationServiceImpl.prepare`）：来源须已登记；向来源的主人读两遍价格快照；取门店这个行业唯一一份启用的定价配置、税设置、商品定价策略；币种须等于门店所在市场的币种。
3. 计算（`PricingCheckoutServiceImpl.calculate`）：引擎入参里活动、券、审批三个清单都是空的；结果行里活动、券、人工、积分各项优惠写死为 0。
4. 人工改价走另一个端口 `PricingManualAdjustmentPort`（提出 → 审批 → 重新出报价）。

类上的注释就是「No-benefit baseline only」。现有测试 `PricingCheckoutServiceTest#ownerSelectionFailsExplicitlyBeforeAnyQuoteIsSaved` 守着第 1 条。

引擎本身（`shop-base` 的 `common.pricing`）能处理活动与券，但要的输入是「主人出具的报价证据」（`PricingFormula.Step` / `Quote`：资产、种类、公式、基数、逐行分摊、出资方）。应用层只给人工改价拼了这份证据（`PricingManualPlanCompiler`），活动和券没有人拼。

### 1.3 缺口

| # | 缺口 | 依据 | 能不能在本任务里补 |
|---|---|---|---|
| G1 | 试算带券即拒；券、积分的报价证据没有人出 | `PricingCheckoutServiceImpl.baseline`；M9 步骤 2「卡住，比估的大，跨仓库」 | 不能。券在引擎里的主人是支付服务（`EntitlementCapabilityPort`、`EntitlementUsePort` 的实现在 `pay-domain`） |
| G2 | 定价配置的能力证据**要求**券主、储值主对这个来源回 `SOURCE_UNSUPPORTED`，回别的整笔试算拒绝；而且「支持」这个状态的结构只允许来源 `CORE`、币种 `CNY` | `PricingConfigEvidenceServiceImpl.unsupported`；`PricingFundingCapabilities.Snapshot` 构造里的校验 | 不能。台湾门店（台币，主场景）在现有结构下表达不了「支持用券」 |
| G3 | 活动不进试算：没有把 `pmt_activity` 转成引擎步骤的代码 | `PricingCheckoutServiceImpl.calculate` 传的是 `List.of()` | 活动的主人在本仓库，理论上能补；但要改 `Pricing*` 共用文件，量与人工改价那份证据拼装（约 150 行加规则码）相当，餐饮、美业会一起受影响 |
| G4 | 每家门店要先有一份启用的零售定价配置，否则试算直接拒 | `PricingRuntimeConfigServiceImpl.head`：恰好一份 `ACTIVE` 才放行 | 代码不用改，但现有零售门店都没有这份配置，要逐店开通；没开通的店只能走旧写法 |
| G5 | 试算的行必须有货号和 SKU 号，且每个 SKU 都要查得到商品定价策略 | `PricingUnit` 构造；`PricingPreparationServiceImpl.catalog` | 柜台的手输金额行、快捷支付没有货号，进不了试算 |
| G6 | 来源必须是服务端存着、带版本号的单据，试算时端口回头向来源的主人读 | `PricingSourceFactsPort.staff(scope, source)` | 柜台购物车在 Pocket 本机。要么加一张柜台草稿表（迁移 V9，带建表语句，166 一类环境要 root 先执行），要么让 Pocket 每次把整车传上来由零售暂存 |
| G7 | 按试算建单走的是 `IndustryOrderPort`（行业订单那条链），不是柜台用的 `StoreOrderService.create` | `IndustryOrderServiceImpl.placeForService` | 能在 `StoreOrderService` 上另接，但那条链的收款、退款正由任务 E1 在改 |
| G8 | 试算按两位小数算税，台币收单只收整数元，打折可能算出收不了的零头 | TDD-美业与零售隔离 §4「台币零头」，口径待用户定 | 不能，等口径 |

G1、G2 是绕不过去的：不动支付服务，试算端口就带不了券。G3–G7 能做但都落在任务 C 刚改完、任务 E 正在改的文件上。

`TDD-美业与零售隔离` §1.1 表里写「试算、会员价、券、改价、免单 → `PricingCheckoutPort`」，其中会员价和券与代码不符；12-22 选「复用试算端口」时依据的应该就是这一行。

### 1.4 本仓库里现成可用的

| 能力 | 现成的 | 说明 |
|---|---|---|
| 活动求值 | `ActivityPricingServiceImpl.apply` | 已经能按 `pmt_activity` 算柜台活动（满减、组合、特价、买赠），含受众、档期、配额、预算。现在求值与扣量写在一个方法里，要拆出只读的求值 |
| 活动扣量与退回 | `PosActivityPort.apply` / `cancel` | 建单、取消已在用 |
| 券报价 | `CouponUseService.quote` | 订单券（`ent_instance`，`ORDER_COUPON`）：门槛、折扣、封顶、分摊 |
| 券占用、用掉、放开、退回 | `CouponUseService.use` / `giveBack` / `recoverPending` | 占用时锁券行；随交易事务提交算用掉、回滚放开；进程死在中间由恢复任务按「订单在不在」收尾 |
| 报价存储 | `ord_price_quote`、`_line`、`_allocation` | 有来源、有效期、状态（`ACTIVE` / `CONSUMED` / `SUPERSEDED` / `EXPIRED`）、`retained_ref`（用它建的订单号）、活动与券各自的优惠列。柜台带活动建单现在就往这里写（`PosSaleQuote`） |
| 确认摘要 | `QuoteConfirmationDigest` | 报价号 + 金额摘要 + 到期时间 |

到店核销券（`STORE_CODE`，`/biz/coupon-redeem`）与订单券是两种券：前者不参与算价、核销不可撤销（`CouponRedeemService` 的两条硬规则）。T1.5 止血接的是前者；进报价的是后者。

### 1.5 与进行中任务的交叉

| 任务 | 它在改 | 本设计怎么避开 |
|---|---|---|
| 隔离任务 E1 | 行业先付单的当面收款、退款；`PricingCheckoutPort.configured` | 做法丙第一步不改 `Pricing*`、`IndustryOrder*`、收款、退款文件 |
| 隔离任务 E2 | 美业登记 `PricingSourceFactsPort` | 不碰美业插件 |
| 第二批会话六（旧活动接口下线） | 活动的接口与运营端 | 本设计要在 `ActivityPricingServiceImpl` 拆一个只读求值方法，与它同文件，合并时要对一下 |
| 第二批会话二（URL 命名规则） | 命名规则与改名对照清单 | 新端点按现行四条规则起名（§2.2），规则若再变跟着改 |
| 第二批会话四（班次，迁移 V8） | 门店交易库 V8 | 做法丙不加迁移；做法甲若加柜台草稿表用 V9 |

- 明确不受影响：商城下单链（`OrderServiceImpl`）、挂单（`ord_pos_hold`）、离线补传（`/biz/store-orders/offline-import`，成交价当时已定）、快捷支付（只有金额，没有优惠可算）、行业结帐建门店订单（`IndustryStoreOrderPort`）。

## §2 方案

### 2.1 三种做法

| | 甲：照字面走试算端口 | 乙：零售自己算，不提试算端口 | 丙：契约先定，计算分两步（建议） |
|---|---|---|---|
| Pocket 的调用 | 先试算、带报价号建单 | 同左 | 同左 |
| 服务端谁算 | `PricingCheckoutPort`，零售登记来源 `RETAIL` | 零售柜台报价服务，调活动、券的主人 | 第一步同乙；第二步换成调试算端口 |
| 要先补的 | G1–G8 全部；其中 G1、G2 要支付服务仓库配合 | 无 | 第一步无；第二步等 G1–G8 |
| 报价存哪 | `ord_price_quote*` | `ord_price_quote*` | `ord_price_quote*`，两步同一张表 |
| 券能不能防重复用 | 补完 G1、G2 之后能 | 能 | 第一步就能 |
| 全平台算价几处 | 一处 | 两处（引擎、零售柜台），长期并存 | 过渡期两处，第二步后一处 |
| 餐饮、美业受不受影响 | 受：共用文件大改，它们顺带得到活动与券 | 不受 | 第一步不受 |
| 量 | 大，跨仓库，排不进这一批 | 本仓库，一个会话 | 第一步同乙 |

建议丙，理由：券能反复用是现在的营业漏洞，做法甲在支付服务配合之前堵不上；丙的第一步不依赖任何别的仓库，Pocket 只接一次。代价是过渡期有两处在算，靠「对外契约相同、报价同表」保证第二步能换。

做法丙的第一步里，「算价只有一处」指的是柜台这条链上只有报价服务在算：建单不再算，只按报价落。

### 2.2 对外契约（三种做法相同）

新增三个端点，旧端点不动：

| 端点 | 用途 | 权限 |
|---|---|---|
| `POST /biz/store-order/quote/create` | 试算，返回报价 | 与建单相同 |
| `GET /biz/store-order/quote/get?quoteNo=` | 读一张报价（Pocket 重新打开结帐页时用） | 与建单相同 |
| `POST /biz/store-order/quote/confirm` | 带报价号建单 | 与建单相同 |

三个端点都在 `/biz/store-order/quote` 这一个前缀下，按 URL 命名规范（`java.md` §4.1）起名：按编号读一张用 `get`；确认报价并建单用业务动词 `confirm`。建单没有叫 `/biz/store-order/create`，因为那是旧端点 `POST /biz/store-orders` 改名后的目标地址（零售接口改名对照 D11），两个不同的接口不能撞在一个地址上。

建单要 `Idempotency-Key` 请求头。试算不收：重发得到一张新报价并取代上一张，没有别的副作用。门店、主体、操作人从登录态取，请求体不收。三个端点的权限码都是 `biz:order:create`。

**试算入参**

| 字段 | 必填 | 说明 |
|---|---|---|
| `clientOrderNo` | 是 | 这张单的端上单号。报价与建单用同一个，服务端据此判「是不是这张单」 |
| `currency` | 是 | 须等于门店所在市场的币种 |
| `lines[]` | 是 | 与现在建单的行同形：`kind`（`SKU` / `CUSTOM`）、`skuNo`、`quantity`、`unitPriceMinor`、`name`、`taxType`、`storeItemNo` |
| `lines[].unitPriceMinor` | SKU 行可不填 | 不填按门店现价；填了且不等于门店现价算人工改价，要 `biz:order:reprice`。手输金额行必填 |
| `member.memberNo` | 否 | 会员号。活动的受众判断、券的归属都用它 |
| `activity.mode` | 否 | `AUTO`（默认，服务端挑能用的）、`EXPLICIT`（只用 `activityNos` 里的）、`NONE`（不用活动） |
| `activity.activityNos[]` | `EXPLICIT` 时必填 | 店员选的活动 |
| `couponNos[]` | 否 | 订单券的券号，本期至多一张；带券必须带会员号 |
| `manual` | 否 | 整单人工优惠：`kind`（`AMOUNT` / `PERCENT`）、`amountMinor` 或 `payableRateBp`、`reason`。要 `biz:order:reprice` |

**报价内容**

| 字段 | 说明 |
|---|---|
| `quoteNo`、`status`、`expiresAt`、`confirmationDigest` | 报价号；`READY` 可用 / `EXPIRED` 过期 / `SUPERSEDED` 被同一单的新报价取代 / `CONSUMED` 已建单；到期时间（UTC，ISO-8601）；确认摘要（建单要带回来） |
| `currency`、`clientOrderNo`、`memberNo` | 原样返回 |
| `storeOrderNo` | 已建单时是那张门店订单的号，否则为空 |
| `lines[]` | 每行：`lineNo`、`kind`、`skuNo`、`name`、`quantity`、`listPriceMinor`（门店现价，手输金额行为空）、`unitPriceMinor`（成交单价）、`amountMinor`（行金额）、`discountMinor`（分到这行的优惠）、`payableMinor`（这行应收）、`taxType`、`storeItemNo` |
| `discounts[]` | 每项优惠一条：`kind`（`ACTIVITY` / `MEMBER_PRICE` / `COUPON` / `MANUAL`；会员价见 [TDD-试算与报价统一](TDD-试算与报价统一.md) §6.10）、`refNo`（活动号、等级编码或券号，人工优惠为空）、`name`、`amountMinor` |
| `unavailable[]` | 只在 `AUTO` 时有：能用但这一单没用上的活动（`kind=ACTIVITY`、`refNo`、`reason=EXCLUSIVE`，即与已生效的活动不同用）。店员点名的活动（`EXPLICIT`）或券用不上时整笔报错（40035 / 40002），不出一张没有它的报价 |
| `totals` | `goodsMinor`、`discountMinor`、`receivableMinor` |

有效期 5 分钟：柜台是点「结帐」时试算、紧接着建单，购物车一改就重新试算。同一个 `clientOrderNo` 再试算，上一张报价标成 `SUPERSEDED`。

**建单入参**

| 字段 | 必填 | 说明 |
|---|---|---|
| `quoteNo`、`confirmationDigest` | 是 | 试算返回的 |
| `clientOrderNo` | 是 | 须与报价的相同 |
| `lines[]` | 是 | 每行 `kind`、`skuNo`、`quantity`、`unitPriceMinor`（报价返回的成交单价）。须与试算时的行一致（§2.3），只用来核对，金额、品名、课税别都以报价为准 |
| `invoice`、`replacesStoreOrderNo`、`remark` | 否 | 与现在建单相同 |

不收 `adjustments`、`activityFactsVersion`、`member`、`orderKind`：优惠、会员都以报价为准；快捷支付没有优惠，继续走旧端点。返回与现在建单相同的订单视图。

### 2.3 建单时服务端核什么

按顺序，任何一条不过都不建单：

| # | 核什么 | 不过回什么 |
|---|---|---|
| 1 | 报价存在，属于本主体、本门店 | `NOT_FOUND`（10404）。别的店的报价号一律当不存在 |
| 2 | 报价的 `clientOrderNo` 等于请求的 | `CONFLICT`（10409） |
| 3 | 报价状态 `ACTIVE`、没到期、确认摘要相符 | `CHECKOUT_QUOTE_STALE`（20015） |
| 4 | 请求的行与报价的行一致：行数、顺序、种类、SKU 号、件数、成交单价 | `CHECKOUT_QUOTE_STALE`（20015） |
| 5 | SKU 行的门店现价与报价时相同，商品仍在本店可售 | `PRICE_CHANGED`（20002） |
| 6 | 库存够（沿用现有锁库存） | `STOCK_SHORT_ITEMS`（20005） |
| 7 | 活动仍可用，按报价金额扣配额与预算 | `ACTIVITY_CHOICE_UNAVAILABLE`（40035） |
| 8 | 券仍可用，占用成功 | `COUPON_NOT_APPLICABLE`（40002） |

同一个 `clientOrderNo` 已经建过单：返回原单（与现在相同）。报价已被用于建单（`CONSUMED`）：返回它建的那张单。

实现里第 1–5 条在建单事务之前核；进了事务的顺序是活动扣量（7）→ 占券（8）→ 把报价标成 `CONSUMED`（条件是仍 `ACTIVE` 且没到期，否则 20015）→ 锁库存（6）。占券之后别的步骤失败，占用在事务回滚后由券的主人放开。

第 3、4、5、7、8 条失败后，Pocket 的处理都是重新试算，让店员看到新的金额再确认；服务端不替店员换活动、换券。

### 2.4 算价顺序与各项来源

1. 行金额：SKU 行取门店现价（与现在建单同一个查询 `GoodsQueryPort.snapshot`），或店员改的价；手输金额行取传入的单价。
2. 活动：对行金额求值。单品类的活动（特价、买赠）先算，再算至多一个整单类活动（满减、组合），与现在建单里的执行顺序相同。
3. 券：对活动后的金额算门槛与折扣（与商城下单链「活动先于券，券门槛按活动后金额」同一口径）。
4. 整单人工优惠：最后算。按比例的以券后金额为基数。
5. 合计不能小于 0。行应收用现有的 `LineShares.allocate` 分摊。

试算只算、不占：不扣活动配额、不占券、不锁库存。报价里记下每项优惠的金额与分摊，建单按它落。

税不在这一步算。柜台订单现在就不在建单时算税（课税别记在行上，开票时算），这一点不变。这也是与试算端口的一处差别，第二步要对齐（§2.8）。

### 2.5 券：占用与释放

| 时点 | 做什么 |
|---|---|
| 试算 | 只读：这张券是不是这位会员的、现在能不能用、能减多少。不占 |
| 建单 | 交易事务里经 `CouponPort.markUsed(会员的 userNo, 券号, 门店订单号, 分摊)`，背后是 `CouponUseService.use`：锁券行、核可用次数、记一笔占用。事务提交后占用转成「已用掉」，回滚则放开 |
| 取消未付订单 | 取消的交易事务提交之后调 `CouponPort.release(门店订单号)`（背后 `giveBack`）。放在事务之后：先退券而取消没成，会变成单还能付、券已回到顾客手里。退回幂等，这一步没做成再取消一次会补上。只有用过券的单才调（按柜台报价的 `coupon_discount_minor` 判） |
| 快捷支付自动取消 | 同取消（走同一个 `cancel`） |
| 整单退款 | **未接**。退款文件归任务 E1，等它合入后再接（§6） |
| 进程死在建单中间 | `recoverPending` 按「订单在不在」收尾。`ActivityOrderFactsPortImpl.placed` 原来只按合并支付单号查，门店订单没有合并支付单号，会被当成订单不在而把券放开；已改成也认门店订单号 |

只收商家自己出资的券：平台出资的券要平台补差，柜台单没有这条结算，试算时回 40002。

**同一张券不能被两张未取消的单同时占用**：占用时锁券行并核剩余次数，一次性券被第一张单占掉后，第二张单在第 8 条被拒。两张报价可以同时带同一张券（试算不占），先建单的赢，后建单的重新试算。

柜台订单建单即待付款，券在建单时就算用掉，不等付清。理由：顾客已经在柜台，付不成就取消，取消即退券；等付清才用掉的话，待付期间同一张券还能被第二张单带上。

### 2.6 活动

- `PosActivityPort` 加只读方法 `evaluate`：入参与 `apply` 相同但不带期望金额，返回活动名、优惠额、逐行权重、是不是整单类；不加锁、不扣量、不写 `pmt_apply`。用不上返回空。
- `ActivityPricingServiceImpl.apply` 的求值段落抽成 `posEvaluate`，`apply` 与 `evaluate` 都调它。算法只留一份。
- `PosActivityPort.running(主体, 门店)` 列本店进行中的活动号。`AUTO` 模式逐个 `evaluate`：单品类的按活动号顺序取，同一行只用一个；整单类只在没被单品活动减过的行上算，取减得最多的一个。没用上的列进 `unavailable`。
- 建单沿用 `apply`，期望金额取报价里记的；取消沿用 `cancel`。
- 新模型的整单活动（`draftSnapshot` 非空的那一支）：`UnifiedOrderActivityPricingService` 加只读的 `quotePos`，判据与 `commitPos` 相同（进行中、本店参与、币种、时段、门槛、受众、额度），只是不读订单、不占额度。与 `commitPos` 一样要有会员才能用，也不能与单品活动同用。

`CampaignPortRouter` 注释里说的「柜台求值是没有活动」指的是旧美业柜台结帐那条链（`CampaignPort.counterCandidates`），不是零售柜台的 `PosActivityPort`。两者同名不同物，本设计只动后者。

### 2.7 旧写法怎么并存、什么时候关

- 用端点区分新旧，不在一个端点里加版本字段：旧写法 = `POST /biz/store-orders`，新写法 = `POST /biz/store-order/quote/confirm`。旧端点的代码不改。
- 配置项 `shop.retail.counter.client-discount`，默认 `ALLOW`（行为与现在完全相同）。改成 `DENY` 后，旧端点收到非空的 `adjustments` 回 `BAD_REQUEST`（10400），`data.reason` 为 `QUOTE_REQUIRED`；不带优惠的单照收。
- 不受开关影响的：离线补传、挂单结帐、快捷支付、行业结帐。它们的金额当时已定或由行业给。
- 关的条件：线上在用的 Pocket 版本都已改调新端点。旧端点带优惠的请求量从访问日志看（请求体里有非空 `adjustments`）；本次没有另加计数日志。旧端点本身随接口改造（T6.3）下线，不在本任务删。

### 2.8 与餐饮、美业现有调用的差别

| | 餐饮、美业 | 零售柜台（做法丙第一步） |
|---|---|---|
| 入口 | 行业插件调 `PricingCheckoutPort`，再调 `IndustryOrderPort` 或 `IndustryStoreOrderPort` | Pocket 直接调零售的 HTTP 接口 |
| 行从哪来 | 行业自己的单据（购物车、预点单、工单），零售回头向行业读 | 请求体带上来，零售按门店现价核 |
| 要不要门店定价配置 | 要 | 不要 |
| 算什么 | 行价、费用、税、人工改价（审批制） | 行价、活动、券、人工改价（权限制） |
| 人工改价 | `PricingManualAdjustmentPort`：提出、审批、重出报价 | 沿用现在的权限 `biz:order:reprice`，不走审批 |
| 税 | 试算时算 | 不在试算时算（现状） |
| 报价存哪 | `ord_price_quote*`，`industry_code` 是行业 | 同一张头表，`industry_code='RETAIL'`、`source_type='COUNTER'`、`source_no` 记 `clientOrderNo`、`engine_spec_version='COUNTER_QUOTE_V1'` |

零售不为此引入行业判断：新代码只服务零售柜台，不读 `caller`，不出现 `FOOD`、`BEAUTY`；不改 `StoreOrderIndustryPolicy`、`IndustrySourceRegistry`。行业要用活动和券，等第二步由试算端口统一提供，不从柜台报价服务借。

第二步（换成调试算端口）要对齐的差别就是上表的后五行，外加 §1.3 的 G1–G8。

### 2.9 库表与配置

- 库表：不加表、不加列、**没有迁移**。V9 不占用。
- 柜台报价只写 `ord_price_quote` 头表一行：来源、有效期、状态、`retained_ref`、商品额与活动 / 券 / 人工三项优惠、应收；行、优惠明细、没用上的活动放在 `result_snapshot`（JSON），看报价与建单都读它。试算时不写 `_line`、`_allocation`，建单时才写。
- 建单时把行与每笔优惠写在柜台报价下面，订单的 `quote_no` 指向它：一张单一套报价（2026-12-23 起，[TDD-试算与报价统一](TDD-试算与报价统一.md) §6.1）。在那之前建的单有两张：柜台报价之外，另有一张 `source_type='SUB_ORDER'`、`engine_spec_version='POS_SALE_FACTS'` 的，订单指向后者；不迁，读的地方两种都认。
- 配置项：`shop.retail.counter.client-discount`（`ALLOW` / `DENY`，默认 `ALLOW`）；`shop.retail.counter.quote-ttl-seconds`（默认 300）。
- 权限码：不加。三个新端点登记到门店订单建单的同一个功能点。
- i18n：不加错误码。

### 2.10 实施步骤（做法丙第一步；已做完 1–6，第 4 步的整单退款退券除外）

| 步 | 内容 | 文件 |
|---|---|---|
| 1 | 活动只读求值：`PosActivityPort.evaluate`，`apply` 复用它 | `shop-base` `spi/marketing/PosActivityPort`；`shop-core` `ActivityPricingService(Impl)`、`PosActivityPortImpl` |
| 2 | 柜台报价服务：算、存、读、取代旧报价 | `shop-core` `trade/service/CounterQuoteService(Impl)`；读写报价用现成的 `PriceQuoteMapper` 与 `PriceQuoteStatus` |
| 3 | 按报价建单：核对、落金额、活动扣量、占券、报价标 `CONSUMED` | `CounterQuoteServiceImpl.createOrder`；`StoreOrderService.CreateCmd` 加 `quoted`；`StoreOrderServiceImpl.insert` |
| 4 | 取消退券；`recoverPending` 认门店订单 | `StoreOrderServiceImpl.cancel`、`ActivityOrderFactsPortImpl.placed`；整单退款那一处等任务 E1 合入后再接 |
| 5 | 三个端点、权限登记、路径映射 | 新控制器 `BizStoreOrderQuoteController`、`BizEndpointPermTest`、`ShopStoreMemberRoutes` |
| 6 | 旧端点的开关 | `BizStoreOrderController.create` 入口 |
| 7 | 重出接口清单、端点到表、零售调用链 | 生成物 |

第 4 步里退款退券与任务 E1 同文件，没有做。

## §3 待用户定（第 1 项已定；其余按建议做了，留给用户复核）

| # | 事项 | 选项 | 建议 |
|---|---|---|---|
| 1 | 服务端背后谁算 | 甲（等试算端口补齐）/ 乙 / 丙 | **已定：丙**（2026-12-22） |
| 2 | 若定甲：试算端口带活动与券（G1–G3）谁做、什么时候做 | 要支付服务仓库配合，与餐饮 M9 步骤 2、3 是同一件事 | 单独立项，不放在零售任务清单里 |
| 3 | 会员等级折扣进不进报价（T2.2） | 现在 Pocket 按写死的倍率在本机打折。新写法下它若把打折后的单价传上来，会被当成人工改价、要改价权限 | 进报价：服务端按会员等级算，报价里单列一项。后端现在有没有按等级求折扣的现成方法没有核，要先核 |
| 4 | 柜台用的券是哪一种 | 订单券（进算价、可退回）/ 到店核销券（不进算价、不可撤销） | 订单券进报价；到店核销券继续走 `/biz/coupon-redeem`，两种不混用 |
| 5 | 券在建单时用掉还是付清时用掉 | §2.5 | 建单时 |
| 6 | 台币零头 | 与美业同一个待定项 | 柜台第一步不算税、活动与券的金额都是整数元，暂不触发；按比例的人工优惠四舍五入到元 |

## §4 给 Pocket 的对接说明（后端已实现，Pocket 未改）

**调用顺序**

1. 店员点「结帐」→ `POST /biz/store-order/quote/create`，带整车、会员号、选的活动与券、人工优惠。活动不送就是自动带出本店进行中的；`activity.mode=EXPLICIT` 只用点名的，`NONE` 不用。
2. 用返回的 `lines[]`、`discounts[]`、`totals` 显示应收。Pocket 不再自己算优惠，显示的金额以报价为准。
3. 购物车、会员、活动、券、人工优惠任何一样变了 → 回到第 1 步，`clientOrderNo` 不变。旧报价自动作废。
4. 店员确认 → `POST /biz/store-order/quote/confirm`（带 `Idempotency-Key`），带 `quoteNo`、`confirmationDigest`、同一个 `clientOrderNo`、同样的 `lines[]`（每行 `kind`、`skuNo`、`quantity`、报价返回的 `unitPriceMinor`）。
5. 之后的收款、取消、退款与现在完全相同，用返回的门店订单号。

**字段**：见 §2.2 三张表。金额都是最小货币单位的整数。

**错误码与处理**

| 码 | 什么时候 | Pocket 怎么办 |
|---|---|---|
| 20015 `CHECKOUT_QUOTE_STALE` | 报价过期、已被取代、摘要不符、行与报价不一致 | 重新试算，显示新金额让店员确认 |
| 20002 `PRICE_CHANGED` | 试算后门店价变了或商品下架 | 刷新商品，重新试算 |
| 40035 `ACTIVITY_CHOICE_UNAVAILABLE` | 活动结束、配额或预算用完、不适用这车货或这位会员；`data` 说明是哪一种（[TDD-收银读端补字段与小修](./TDD-收银读端补字段与小修.md) §2.11） | 试算时：去掉这个活动再试算。建单时：重新试算 |
| 40002 `COUPON_NOT_APPLICABLE` | 券不是这位会员的、已用、过期、不到门槛、已被另一张单占用 | 提示店员券不能用，去掉券再试算 |
| 20005 `STOCK_SHORT_ITEMS` | 库存不够（参数是缺货货号） | 与现在相同 |
| 70006 `BIZ_ROLE_FORBIDDEN` | 改价或人工优惠没有 `biz:order:reprice`（与旧端点同一个码） | 提示没有改价权限 |
| 10409 `CONFLICT` | 报价不是这个 `clientOrderNo` 的；或同一个幂等键用在了别的单上 | 当作程序错误上报，不重试 |
| 10400 | 带了券却没带会员号；或请求体不合形状 | 当作程序错误上报 |
| 20025 `STORE_ORDER_TOTAL_INVALID` | 人工优惠比活动、券之后的金额还大 | 提示优惠金额过大 |
| 10404 | 报价号不存在或不是本店的 | 重新试算 |
| 10400，`data.reason=QUOTE_REQUIRED` | 开关关掉后，旧端点还带着 `adjustments` | 升级到新写法 |

**并存期**：旧写法（`POST /biz/store-orders` 带 `adjustments`）在开关关掉之前照常可用。快捷支付、离线补传一直走原来的端点，不走报价。挂单 12-23 起可以走报价：试算时带认领到的挂单，不带行，见 [TDD-挂单认领按报价建单](TDD-挂单认领按报价建单.md)；旧的挂单收现金端点还在。

**重试**：试算可以随便重发，每次得到一张新报价，上一张作废，用最后一张建单。建单请求超时不明时，用同一个 `quoteNo`、`clientOrderNo` 重发，服务端返回已建的那张单。

**报价状态**：`GET /biz/store-order/quote/get?quoteNo=` 返回的 `status` 只有 `READY` 才能拿去建单；`CONSUMED` 时 `storeOrderNo` 是已建的单。

**不在这次范围**：券的选择界面要的「这位会员有哪些可用券」清单接口（后端有 `CouponUseService.usable`，没有对柜台开端点，接的时候再加）；会员等级折扣（§3 第 3 项）；积分、储值抵扣（T3.5、R25）。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 状态 |
|---|---|---|
| AC1 | `CounterQuoteServiceTest#quotesStorePriceActivityCouponAndManualInOrder`、`#autoModeTakesTheBestOrderOfferAndListsTheOnesItLeftOut`、`#chosenActivityOrCouponThatDoesNotApplyFailsTheQuoteInsteadOfPricingWithoutIt`、`#repriceAndManualDiscountNeedThePermission` | 过 |
| AC2、AC5 | `StoreOrderMysqlTest#quotedOrderLandsTheQuotedAmountsCommitsTheActivityAndConsumesTheQuote`（真实交易库：订单的商品额、优惠、应付 = 报价的合计；各行实付分摊 = 报价各行应收；活动按报价金额扣量并留分摊；报价标 `CONSUMED`；重送回原单）；`PosActivityQuoteTest#evaluateGivesTheAmountApplyAcceptsWithoutTakingBudgetOrWritingUse`（只读求值的金额就是 `apply` 接受的金额，且不扣预算、不写使用记录）；`CounterQuoteServiceTest#quotedOrderCarriesTheServerSideDiscountsAndCouponToTheOrderTrunk` | 过 |
| AC3 | `CounterQuoteServiceTest#foreignStoreQuoteIsNotFound`、`#otherClientOrderNoIsConflict`、`#expiredSupersededOrTamperedQuoteIsStale`、`#changedLinesAreStale`、`#changedStorePriceIsRejected`、`#consumedQuoteReturnsTheOrderItMade`；`StoreOrderMysqlTest#supersededOrExpiredQuoteMakesNoOrder`（被取代、过期的报价建不出单，也不锁库存） | 过 |
| AC4 | `StoreOrderMysqlTest#couponHeldByAnOpenOrderRefusesTheSecondOrderUntilTheFirstIsCancelled`（第二张单 40002、整单回滚、报价仍可用；第一张取消后券退回，第二张才建得成）。券的主人一侧「同一张券第二次用被拒」由现有 `MerchantCouponTemplateFlowTest` 覆盖 | 过（见下「没验证的」第 1 条） |
| AC6 | `BizStoreOrderClientDiscountSwitchTest#clientDiscountIsAcceptedByDefault`、`#clientDiscountRefusedOnlyWhenSwitchedOff`；现有 `StoreOrderMysqlTest` 原 118 条、`StoreOrderServiceImplIndustryCallerTest` 全过 | 过 |
| AC7 | 现有 `PricingCheckoutServiceTest`、`PricingPreparationServiceTest`、`IndustryOrderServiceTest`、`StoreOrderSplitFlowTest`、`UnifiedOrderActivityPricingServiceTest` 全过；`ArchitectureTest` 仍是原来那 2 条红 | 过 |

**2026-12-22 实跑结果（合入本地 v2@da40bdc4e 之后重跑）**（`~/work/tools/mvn-neargo -o -q -pl shop-app -am test -Dtest=…`，带库的类连本机 MySQL）：

| 测试类 | 结果 |
|---|---|
| `CounterQuoteServiceTest` | 11 条，0 失败 |
| `BizStoreOrderClientDiscountSwitchTest` | 2 条，0 失败 |
| `PosActivityQuoteTest` | 2 条，0 失败 |
| `UnifiedOrderActivityPricingServiceTest` | 3 条，0 失败 |
| `StoreOrderMysqlTest`（真实 MySQL） | 121 条（其中 3 条是本任务加的），0 失败，0 跳过 |
| `StoreOrderServiceImplIndustryCallerTest` | 6 条，0 失败 |
| `PricingCheckoutServiceTest` / `PricingPreparationServiceTest` / `IndustryOrderServiceTest` | 11 / 13 / 46 条，0 失败 |
| `StoreOrderSplitFlowTest`、`MerchantCouponTemplateFlowTest`、`BizResourceIndexTest`（全应用上下文） | 3 / 15 / 5 条，0 失败 |
| `BizEndpointPermTest` | 13 条，0 失败 |
| `PosSaleCanonicalMysqlTest` | 1 条，跳过：它要 127.0.0.1:3308 上的一次性库（系统属性 `pos.sale.mysql.url`），本机没有。留痕报价多记的 `coupon_discount_minor` 由 `StoreOrderMysqlTest` 的券用例在真实库里断言过 |
| `ArchitectureTest` | 35 条，2 失败：`implsMustLiveInDedicatedPackage`（`paybridge` 三个类）、`serviceMustBeInterface`（`OnlinePaymentService`），都是存量 |
| `NoIdPathAliasFilterTest` | 15 条，1 失败：`POST /mp/x/food/return/cancel`，v2 上餐饮的存量红 |
| `PocketRoutesAdmissionTest` | 1 条，1 失败：报 5 条 Pocket 路由没进门店准入表（`/biz/realtime/stream`、`/biz/staff/contact`、`/biz/staff/login`、`/biz/staff/next-employee-code`、`/biz/store-orders/offline-import`）。本分支在准入表上相对 v2 只多了三条新端点，路由清单与 v2 相同，是 v2 带来的红，不是本任务的 |
| `CoreIndustryNeutralTest` | 2 条，1 失败（`industryWordsOnlyShrink`）。报的 7 个文件（`StoreOrderValues`、`StoreOrderGate`、`OnlinePaymentService`、`V1__trade_baseline.sql` 等）本分支一个都没改，是存量红 |

脚本闸门：`check-url-naming.py --check`、`check-no-id-paths.py --check`、`gen-retail-url-rename.py --check`、`check-generated-docs.mjs --check`、`gen-api-catalog.py --check`、`gen-api-db-map.py --check`、`gen-retail-chain.py --check`、`check-controller-cohesion.mjs --check` 通过。`check-app-backend-orphan.py --check` 红：报 21 条「后端做了没入口」的新增，其中 18 条是 v2 上已有的（班次、日结、小票、实时），3 条是本任务的三个新端点；都没有做分期登记（`docs/api/backend-ui-delivery-*.json`），等 Pocket 接入或统一登记。

**先红后绿的实情**：活动只读求值的测试先写（接口还没有，编译不过）再实现。`CounterQuoteServiceTest` 与实现是同一批写成的，没有单独留下红的那一步；三条带库测试、开关测试是实现之后补的。

**没验证的**
1. 没有一条测试把真实的券服务和真实的建单串在一起。`StoreOrderMysqlTest` 里券用的是按约定行事的替身（一张券同一时刻只能被一张单占着），真实的占用与提交后结算由 `MerchantCouponTemplateFlowTest` 单独覆盖。两边的事务衔接（建单事务回滚后占用放开）是按 `CouponUseServiceImpl` 的代码推的。
2. 没有在跑起来的应用里调过三个端点（没起服务、没连 Pocket）。请求体校验、权限码、网关放行只有静态登记与 `BizEndpointPermTest`、`BizResourceIndexTest` 两条测试。
3. 新模型整单活动的只读求值 `quotePos` 没有专门的测试，只跑了它所在类现有的 3 条。
4. 并发：两台收银机同时拿两张带同一张券的报价建单，靠券主人锁券行；没有并发测试。

## §6 实现记录

**2026-12-22（设计）**：`d79fb1af1` 只出本文，停在设计。原因是试算端口带券要跨仓库（§1.3 的 G1、G2），做法丙等于把「复用试算端口」推到第二步，要用户先点头。

**2026-12-22（实现）**：用户定「按做法丙开工」。

| 提交 | 内容 |
|---|---|
| `b58d87860` | 活动只读求值：`PosActivityPort.evaluate` / `running`，`apply` 复用同一段算法；新模型活动的 `quotePos` |
| `87e835caa` | `CounterQuoteService(Impl)`、`BizStoreOrderQuoteController`（三个端点）、`CreateCmd.quoted`、`StoreOrderServiceImpl` 建单占券与标报价、取消退券、`PosSaleQuote` 记券额、`ActivityOrderFactsPortImpl.placed` 认门店订单号、旧端点开关 |
| `ac6be7a7c` 与随后的文档提交 | 带库测试 3 条、开关测试、端点权限与网关登记、点名的活动或券用不上改为整笔报错、全限定类名改 import；本文与生成物 |

**2026-12-22（合入 v2）**：把本地 v2（da40bdc4e）合进分支，合并提交 `31f6255b4`。
- 冲突 `ActivityPricingServiceImpl`：保留柜台只读求值（`posEvaluate`、`evaluate`、`running`），跟随 v2 删掉旧柜台活动探测（`currentCounterReads` 等）与 `counterJson` → `snapshotJson` 的改名。生成物冲突取 v2 一边后重出。
- 任务 E1 删了 `CouponPort.quoteOrdinary`，柜台试算的券求值改走 `CouponPort.allocate`（与商城下单同一个只读求值）。区别：`allocate` 对不归本地券服务管的旧券会走支付服务那条路由，`quoteOrdinary` 不会；柜台发的券都在本地，这条没有验证。
- 端点按 URL 命名规范改名（`607bd30f2`）：读报价 `GET /biz/store-order/quote` → `/quote/get`；建单 `POST /biz/store-order/create` → `POST /biz/store-order/quote/confirm`（原名是旧建单端点改名后的目标地址，零售接口改名对照 D11）。
- 退款链（按行退 `refundLines`、`stock.restoreSale`）与本任务没有交叉：门店订单退款不走商城那两处退券（它们按合并支付单号退），按报价建的单整单退款后券不退回，仍只是遗留。

**与设计稿不同的地方**
- 试算端点不收 `Idempotency-Key`（§2.2）。
- 端点名：读报价是 `/quote/get`，建单是 `/quote/confirm`（设计稿是 `/quote` 与 `/biz/store-order/create`）。
- 柜台报价只写头表，正文放 `result_snapshot`，不写行表与分摊表；建单另留的那份事实报价不变（§2.9）。
- 对外状态多了 `SUPERSEDED`。
- 三个新端点放在单独的 `BizStoreOrderQuoteController`，用 `@perm.canBiz('biz:order:create')`，没有并进 `BizStoreOrderController`：后者的方法用 `@apiActionGuard.check()`，那种写法要在规则表和库里各登记一条资源，等于加数据迁移。
- 只收商家出资的券。
- 取消退券放在取消的交易事务提交之后，不在事务里（§2.5）。
- 没有另加旧端点的计数日志（§2.7）。

**没做的**
- 整单退款退券：退款文件归任务 E1（进行中），没有碰。按报价建的单整单退款后券不会回到顾客手里，E1 合入后要补。
- `ord_item.coupon_share_minor` 没有写：券的分摊并在行的优惠分摊里，头上分开记。部分退款按行退的金额不受影响（按实付分摊退）。
- 会员等级折扣（§3 第 3 项）、柜台可用券清单接口、积分与储值抵扣。
- Pocket 没有改；旧写法照常可用，开关默认 `ALLOW`。

**会和别的会话撞的共用文件**：`StoreOrderServiceImpl`、`StoreOrderService`、`StoreOrderMysqlTest`、`ActivityPricingService(Impl)`、`UnifiedOrderActivityPricingService(Impl)`、`PosActivityPort`、`PosSaleQuote`、`PosActivitySaleMapper`、`BizEndpointPermTest`、`ShopStoreMemberRoutes`，以及重出的生成物（合入 v2 后要再重出一遍）。

读过并据以下结论的代码：`PricingCheckoutServiceImpl`、`PricingPreparationServiceImpl`、`PricingSourceServiceImpl`、`PricingRuntimeConfigServiceImpl`、`PricingConfigEvidenceServiceImpl`、`PricingFundingCapabilityServiceImpl`、`PricingFundingCapabilities`、`IndustrySourceRegistry`、`IndustrySourceDeclaration`、`PricingEngine`、`PricingRuleFacts`、`PricingRuleCandidate`、`StoreOrderServiceImpl`（建单与取消）、`BizStoreOrderController`、`ActivityPricingServiceImpl.apply`、`UnifiedOrderActivityPricingServiceImpl.commitPos`、`CampaignPortRouter`、`CouponPortRouter`、`CouponUseServiceImpl`、`BizCouponController`、`PosSaleQuote`、交易库 `V1__trade_baseline.sql` 的 `ord_price_quote`。

仍没有核的：Pocket 现在怎么算会员等级折扣与活动（只按节点清单的描述）；后端有没有按会员等级求折扣的方法；线上门店有没有零售定价配置（G4 是按代码推的）。
