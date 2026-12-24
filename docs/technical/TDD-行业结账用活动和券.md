# TDD-行业结账用活动和券（会员营销 功能-09 后端）

状态：后端已写，测试未跑（按安排最后统一跑）· 端上页面未做
档位：1（跨模块端口、内部接口、两个行业端点的入参）· 不改库表、不加迁移
关联需求：[会员营销-任务清单](会员营销-任务清单.md) 功能-09
关联设计：[TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md)（报价与优惠模型的主人）· [TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md) · [美业-节点清单与流程](美业-节点清单与流程.md)
创建：2026-12-22 · 基线 cbb35e44c · 分支 `claude/mkt-f-industry-benefit-a9c3c1`

## 结论

1. 行业不另写算价。零售柜台「活动 → 券 → 整单优惠」那段算法抽成一处，柜台报价与行业结账都用它。
2. 行业建单时只说「哪个会员、怎么选活动、用哪张券」，金额由零售算。建单、占活动名额、占券、报价标成已用在零售同一个建单流程里完成。
3. 付清确认、取消放回、整单退完退回，不加新代码：行业单带上与柜台单相同的报价记录后，零售已有的三条路就认得它。
4. 不带活动和券的调用方走原来的路径，行为不变。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 行业建单能带会员、活动、券 | `IndustryStoreOrderPort.Benefit`、`CreateCommand.benefit`（§2.1） |
| AC2 | 金额由服务端算并核对 | `IndustryBenefitOrderService`；`expectedTotalMinor` 对不上回 `PRICE_CHANGED`（§2.2） |
| AC3 | 建单时占名额、占券；抢不到就不建单 | 沿用 `StoreOrderServiceImpl.insert` 的 `apply` / `markUsed` / 报价标已用 |
| AC4 | 付清确认、取消放回、整单退完退回 | 沿用 `StoreOrderSettlementServiceImpl`、`StoreOrderServiceImpl.cancel`、`StoreOrderBenefitReturnConsumer` |
| AC5 | 改单后重算 | 餐饮、美业都是「取消旧单 → 改 → 重新结」，见 §2.3、§2.4 |
| AC6 | 旧调用方行为不变 | `benefit` 为空走原路径；新字段为空时不写进快照与摘要 |
| AC7 | 餐饮、美业调用方接上 | `POST /biz/x/food/checks/checkout`、送审请求的 `source.benefit`（§2.3、§2.4） |

孤立项：无。

## §1 现状与影响面

- `IndustryStoreOrderPort.create` 只收一个整单优惠总额，没有活动号和券号，所以不占名额、不核券，退款也退不回。
- 零售柜台单靠两行 `ord_price_quote` 工作：`COUNTER`（试算，建单后记门店单号，取消时据此退券）和 `SUB_ORDER`（活动分摊，付清与取消时据此确认或放回）。行业单一行都没有。
- 餐饮后付结帐冻结一张结帐单，再用结帐单号建门店单；美业一次送审建一张门店单。两边都用自己的单号作 `clientOrderNo`，重放回原单。

影响面：`shop-base` 端口与内部接口、`shop-core` 交易域、`shop-app` 内部端点、餐饮（api / core / web / channel / server）、美业（api / core）。

## §2 方案

### §2.1 契约变更

| 位置 | 变化 |
|---|---|
| `IndustryStoreOrderPort.CreateCommand` | 末尾加可空 `benefit`；10 参、12 参构造保留 |
| `IndustryStoreOrderPort.Benefit` | `activityMode`（`AUTO` / `EXPLICIT` / `NONE`）、`activityNos`、`couponNo`、`expectedTotalMinor`，都可空。不给 `activityMode` 时：有 `activityNos` 就按点名，没有就不用活动 |
| `IndustryStoreOrderPort.quote` | 新增只读试算，回每项优惠与应收；不落库、不占用 |
| `POST /internal/trade/store-orders/quote` | 新增内部接口，对应上一行 |
| `POST /internal/trade/store-orders`、`/quote` | 业务拒绝时多带响应头 `X-Internal-Error-Code`，状态码不变 |
| `POST /biz/x/food/checks/checkout` | 请求体加可空 `memberNo`、`activityMode`、`activityNos`、`couponNo`；返回加可空 `discounts` |
| 美业送审（`SubmitServicesReq.source`） | 加可空 `benefit`（`activityMode`、`activityNos`、`couponNo`）；会员沿用 `counterCustomer` |
| 美业送审返回 `storeOrder` | 加可空 `discountMinor`（整单优惠合计） |

端点未新增路径参数；没有新权限码、配置项、i18n 词条，拒绝沿用零售现有错误码（三语文案已有）：

| 错误码 | 什么时候 |
|---|---|
| `ACTIVITY_CHOICE_UNAVAILABLE` | 点名的活动用不上、名额刚被抢完 |
| `COUPON_NOT_APPLICABLE` | 券不可用、已被另一张未取消的单占用、平台出资的券 |
| `PRICE_CHANGED` | 冻结之后优惠变了，算出来的应收与冻结的不一样 |
| `STORE_ORDER_TOTAL_INVALID` | 整单优惠比活动和券之后的金额还多 |
| `BAD_REQUEST` | 带券但没有会员 |

### §2.2 零售侧

**优惠怎么叠加**：与零售柜台相同，依次是活动 → 券 → 手工整单优惠。
单品活动一行至多一个；整单活动至多一个，只在没被单品活动减过的行上算；券一张，按活动之后的金额算；`discountMinor` 最后扣，超过剩余就拒绝。活动优惠记在它减的那几行上，券和手工优惠按各行剩余金额比例摊，写进 `ord_item.paid_share_minor`，退款照旧按它退。

**费用行不打折**（用户 2026-12-23，清单 X20；2026-12-24 已写）：行业送来的没有货号的行就是费用（`IndustryStoreOrderPort.Line`，餐饮的服务费）。
它不进券的基数，店员改价按不含它的金额算、也不能减到它头上；券和整单优惠都不摊给它，`paid_share_minor` 是原价，退菜因此不会多退。

- 行业自己算好的 `discountMinor` 可能含整桌的零头：先减在菜上，菜减光了才减到费用，不因此拒绝。
- 判断只有一处：`StoreOrderIndustryPolicy#fee`。试算与建单用同一个摊法（`LineShares#allocate` 带费用行的那个），会员营销靠 `OrderBenefitPort.Line.fee` 认它。
- 对外契约、库表没有变。零售柜台手输金额的行是商品，照旧参加；美业不收没有货号的行，不受影响。
- 测试：`OrderBenefitPortTest#theFeeTakesNoPartInTheCoupon`、`IndustryBenefitOrderServiceTest`（两条）、`IndustryBenefitOrderScenarioTest#theFeeLineIsPaidInFull`、`FoodMenuPricePostpayNativeIT#aManualDiscountLeavesTheTableFeeWholeWhenADishIsReturned`。

> `TDD-三行业优惠规则-组合与多券.md` 是未实现的提案，里面「活动与券互斥」的口径与零售现行不同。本次按零售现行。

**模块**

| 类 | 做什么 |
|---|---|
| `StoreOrderBenefitPricing` | 从 `CounterQuoteServiceImpl` 抽出的算法：选活动、算券、摊行、组报价行。柜台与行业共用 |
| `BenefitCart` | 订单行 ↔ 活动购物车。行金额除不尽件数时（餐饮退菜后常见）拆成两段再求值，保证求值的商品额等于订单的商品额。零售行都除得尽，不拆 |
| `IndustryBenefitOrderService` | 行业带优惠建单与试算 |
| `StoreOrderServiceImpl` | 只放宽三处：行业单带报价时允许留活动记录；活动和券认订单买家（会员或 H5 顾客）；活动记录的行业取订单的 `caller` |

**建单步骤**

1. 按 `clientOrderNo` 找已用掉的报价，找到就回那张门店单。重放不能重新试算：券已被自己占着，再算会误报不可用。
2. 试算，核对 `expectedTotalMinor`。
3. 存一行 `COUNTER` 报价，交给 `StoreOrderService.create`。占名额、占券、报价标已用、写订单都在它那个事务里，任一步失败整单回滚。
4. 第 2、3 步被拒时，取门店锁再找一次第 1 步的单：同一单号的另一次请求可能刚建成。找到就回它，没有才报错。

### §2.3 餐饮（桌台单）

| 时点 | 做什么 |
|---|---|
| 点菜、加菜 | 不算优惠。加菜各批仍按原价受理 |
| 点结帐 | 汇总这桌已受理批次（扣退菜）→ 调 `quote` 试算 → 应收、选中的活动号、券号固定进结帐单快照。自动选出的活动在这里变成点名 |
| 建门店单 | 按快照里的活动号和券号建单，并带冻结的应收核对。**占用发生在这一步** |
| 加菜、退菜、改价 | 结帐中不能改桌。要改先取消那张门店单：名额和券放回，桌台退回用餐中；改完再结，按新的菜重算。**例外**：这张单占的是活动最后一份名额（或最后一笔预算）时，活动已自动结束，取消后名额退回但活动不恢复，重新结账用不了它，点名会回 `ACTIVITY_CHOICE_UNAVAILABLE`（2026-12-23 用户确认，见 [营销域详细设计](TDD-营销域-详细设计.md) A7） |
| 分单收款 | 几个人分着付的是同一张门店单的钱，优惠只算一次、只占一次 |
| 结帐后退菜 | 走退款，按行实付退；整单退完才退名额和券 |

- 批次自带的差额（批次优惠、退菜）仍是原来的整单优惠，排在活动和券之后。
- 建单被明确拒绝（§2.1 表里的错误码与 `CHECKOUT_QUOTE_STALE`）时，结帐单置取消，桌台退回用餐中，店员换个选择重新结，需换幂等键。结果不明的（超时、连不上）照旧留给轮询补建。
- 活动用不上时（`ACTIVITY_CHOICE_UNAVAILABLE`），返回的 `data.unavailableActivityNos` 列出是哪几个，店员去掉它们再结，新的应收在返回的
  `dueMinor`、`discounts` 里，收款前就看得到。常见的一种：活动因名额用完而结束，取消原单会退回名额，但活动不恢复，改单重结时就用不上。
  只是几个活动不能一起用时不带这一栏。零售给的原因与差多少（`reason`、`shortMinor`、`shortQty`、`unusable`，见
  [收银读端补字段](TDD-收银读端补字段与小修.md) §2.11）原样一起返回，不改名；`unusable` 也列「不能一起用」的，所以要去掉哪几个仍看
  `unavailableActivityNos`。餐饮独立部署时，商城侧只有错误码，原因和这一栏都没有。
- 这桌已在收款中、这次又带了不同的会员或优惠：回 `CONFLICT`。不带优惠再点结帐，照旧回正在收的那张。
- `fnb_settlement_item.due_minor` 仍是各批优惠前的应收，结帐单的 `due_minor` 是优惠后的整桌应收。
- 断网补传（`checkoutPaid`）不带优惠。

### §2.4 美业

| 时点 | 做什么 |
|---|---|
| 开单、加项目 | 不算优惠 |
| 送审 | 一次送审一张门店单，单里可以有多个项目、多个技师。优惠按整单算，再摊到行。选择记进 `frozen_command`，重放用同一份。**占用发生在建门店单时** |
| 加项、撤项 | 沿用现有流程：先取消未付的门店单（名额和券放回），改完重新送审，重算 |
| 被拒 | 送审行记 `REJECTED` 与错误码，任务保持未结，可以换个选择再送审 |
| 只退一个项目 | 按这一行的实付退，券和名额不退；整单退完才退 |

- 带券必须是会员（`counterCustomer.kind = USER`）。
- 门店启用了试算单（`PricedCheckout`）时，带 `benefit` 回 `CHECKOUT_UNSUPPORTED_SELECTION`：那条路的价由试算引擎定，它还不算活动和券。

### §2.5 不做

- 储值付款、端上页面。
- 餐饮先付堂食、美业试算单、美业 H5 预约线上付：入参没接。前两条走试算引擎，引擎不收活动和券；H5 预约那条端口已支持（买家 `buyerUserNo`），缺的是行业侧入参。
- 给端上用的「结账前先看优惠」接口：端口已有 `quote`，对外端点等对接批次定。

## §3 部署顺序

核心先发，餐饮独立服务后发。反过来时，不带优惠的结帐不受影响，带优惠的在试算这一步被拒，桌台退回用餐中。

## §5 测试映射（已写，未跑）

| 场景 | 测试 |
|---|---|
| 叠加顺序、点名用不上、重放回原单、抢单后回赢家、应收核对 | `IndustryBenefitOrderServiceTest` |
| 除不尽的行拆段与还原 | `BenefitCartTest` |
| 占用、并发抢最后一个名额、取消放回、整单退回、改单重算 | `IndustryBenefitOrderScenarioTest` |
| 旧调用方不受影响、端口透传 | `IndustryStoreOrderPortImplTest` |
| 餐饮：试算冻结、被拒退回用餐中、改单重算、旧快照不变 | `DiningPostpayCheckoutTest`（后半段新增用例） |
| 餐饮远程：错误码还原 | `CoreIndustryStoreOrderPortImplTest` |
| 美业：选择透传、被拒后再送审、旧请求摘要不变 | `StoreSaleBenefitIT`、`SubmitServicesBenefitTest` |

## §6 偏差

- 占用、并发、退回类用例放在 H2 场景测试里（活动、券、门店单都是真实服务），没有放进真实 MySQL 那一组：那一组的活动服务是替身，验不出名额。
- 餐饮嵌入形态的 `shop-app` 测试目录还依赖渠道模块，本次只编译了默认形态的 `shop-app` 和插件各模块。
