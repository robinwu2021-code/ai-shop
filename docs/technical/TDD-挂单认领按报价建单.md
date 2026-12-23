# TDD-挂单认领按报价建单

状态：已实现，在分支 `claude/retail-c6-hold-quote-1c1088`，未合入、未部署；带库的用例待统一完整测试时跑；Pocket 未改
档位：1（试算接口的请求与返回加字段；不加端点、权限码、错误码、配置，不加迁移）
关联：[零售-任务清单](零售-任务清单.md) G27；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D33、对象 GO-O02；[TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md)；[TDD-云端挂单表进模块迁移](TDD-云端挂单表进模块迁移.md)
创建：2026-12-23 · 基线 v2@876ada0d6 · 分支 `claude/retail-c6-hold-quote-1c1088`

店员挂的单，收银员认领之后只能收现金，也带不上会员、活动、券。这份设计让认领后的挂单直接拿去试算：行由服务端从挂单取，会员、活动、券、整单优惠照普通柜台单加；确认报价建出的就是一张普通门店订单，收款方式不受限制。

## §0 对账一 · 需求 → 设计

任务只有一句话，这里写成验收条件。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 认领后的挂单能带会员、活动、券、整单优惠试算；行取自挂单，端上不重送 | `POST /biz/store-order/quote/create` 加 `hold`；`CounterQuoteServiceImpl#create` 向 `PosHoldService#claimed` 取行 |
| AC2 | 价格按报价重算，用门店现价；挂单时的单价随行带回，收银看得出变化 | 报价行加 `heldUnitPriceMinor`，报价加 `holdNo` |
| AC3 | 确认报价建出普通门店订单，挂单在同一个事务里标成已建单并记下订单号；之后任何收款方式都能用 | `CounterQuoteServiceImpl#createOrder` → `PosHoldService#order` → 现有 `StoreOrderService#withHeldSale` |
| AC4 | 没建成单时挂单不丢：建单回滚后仍是已认领，可以放回，或等租约到期回到待取 | 标记与建单同一事务；放回、租约沿用现有规则 |
| AC5 | 一张挂单只能建出一张单：并发确认、重新试算后再确认、旧现金入口与新路径同时来，都只成一张；同一次确认重发回原单 | `PosHoldService#order` 先锁挂单行再判状态 |
| AC6 | 不是本人认领、令牌不对、租约已到、别的门店的，试算和确认都拒绝 | `PosHoldServiceImpl#checkLease`（已有） |
| AC7 | 旧现金收款入口、普通试算与建单、行业结账的行为不变 | 旧入口不动；新字段都可空 |

**孤立项**
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。

## §1 现状与影响面

### 1.1 重核：挂单现在怎么走

2026-12-23 按 v2@876ada0d6 读代码核对。

| 动作 | 接口 | 服务 | 做什么 |
|---|---|---|---|
| 挂 | `POST /biz/register/holds` | `PosHoldService#park` | 行只收 SKU、件数、单价；单价必须等于门店现价，同一 SKU 不能出现两行。不占库存。15 分钟后失效 |
| 列 | `GET /biz/register/holds` | `#list` | 本店没失效的：待取的、租约已到的、自己认领的 |
| 认领 | `POST /biz/register/hold-claims` | `#claim` | 收银机自己生成令牌，服务端存摘要；租约 3 分钟，不晚于失效时间。返回整张挂单，**行也在里面** |
| 放回 | `POST /biz/register/hold-releases` | `#release` | 凭令牌，租约内才行 |
| 收现金 | `POST /biz/register/hold-payments` | `#pay` | 一次做完建单和记现金 |

没有单独的作废接口：不要了就放回，等它失效。

挂单上记了什么（`ord_pos_hold`）：行快照、币别与金额、挂单人（`created_by`）、认领人、令牌摘要、租约、失效时间、收款后的门店订单号与收款记录号。**没有会员，也没有班次**；班次归属看收款记录，不看挂单。

**并发认领**：认领是一条带条件的更新（待取，或已认领但租约到了），影响 0 行就回 10409；收款先用 `FOR UPDATE` 锁住挂单行，再判状态、认领人、令牌、租约，最后带同样的条件更新成已收款。

### 1.2 重核：普通柜台单现在怎么走

`POST /biz/store-order/quote/create` 试算 → `POST /biz/store-order/quote/confirm` 建单 → 现金、刷卡、扫码、付款链接、分次付款都按门店订单号收。

试算收：行（SKU 或手输金额，可改价）、会员号、活动（自动、点名、不用）、券（至多一张，要带会员）、整单人工优惠。

### 1.3 重核：D33 属不属实

属实，但要说准：

1. **卡在 `PosHoldServiceImpl#pay` 一个方法里。** 它自己拼建单命令，优惠传空、会员传空，单价用挂单时的；建单同一事务里固定记一笔 `CASH`，还要求订单金额等于挂单金额。所以带不了优惠，也没有「建了单、再选收款方式」的中间状态。
2. **会员、活动、券不是挂单缺字段。** 它们该在收银台加，报价已经能带，缺的是报价和挂单的联系。所以不用给挂单表加列。
3. **认领接口已经把行还给收银机。** 端上现在就能拿这些行走普通试算和建单，但服务端不知道这张单来自挂单：租约一到它又回到待取，另一位收银员能再卖一遍。这是服务端要补的缺口。
4. **旧入口还有一个没写进差距表的限制**：挂单后门店改了价，`#pay` 仍按旧单价建单，被建单主干当成改价，收银员没有改价权限就收不了。

### 1.4 重核：Pocket 怎么用（`main@f56aa9f6`，只读）

Pocket 有两种挂单，互不相干：

| | 云端挂单 `CloudCounter.kt` | 本机挂单 `HeldStore`（C04 取单） |
|---|---|---|
| 存哪 | 服务端 `ord_pos_hold` | 本机内存，重启即丢 |
| 取回之后 | 在同一个弹层里按「確認已收現金」，**直接调 `/biz/register/hold-payments`** | 合回购物车，会员与优惠一起带回，之后走普通试算与结账 |
| 受不受 D33 影响 | 受 | 不受 |

所以端上不是「本来就取回后走普通结账」。旧入口有真实调用方，不能删。

挂单这一侧 Pocket 也拦了：`CartStore.canPark()` 不让带会员、优惠、改价、手输金额、称重商品的购物车挂到云端。店员只挂货，优惠由收银员加，与本设计一致。

### 1.5 可直接复用的

- `StoreOrderService#withHeldSale`：先取号、取门店锁，再开交易事务，把「建单」交给回调，由挂单这边先锁挂单行再决定建不建。旧入口就用它。它与 `#create` 走同一个 `plan` 和 `insert`，报价、券、活动、库存都在 `insert` 里处理，所以**按报价建的单也能直接用它**，不用改 `StoreOrderServiceImpl`。
- `CounterQuoteService`：算价、存报价、核对报价。
- `PosHoldServiceImpl#checkLease`：认领人、令牌、租约一起判。

### 1.6 影响面

- 会被改到的：柜台试算与确认（多一条挂单分支）；`GET /biz/store-order/quote/get` 的返回多两个字段。
- 明确不受影响的：挂、列、认领、放回、旧现金收款；不带 `hold` 的试算与建单；餐饮、美业结账（共用的报价行多一个空字段）；付清后的交接、取消与取消预览、退款。

## §2 方案

### 2.1 流程

1. 收银员认领挂单（现有接口），拿着自己生成的令牌。
2. 试算：`POST /biz/store-order/quote/create` 带 `hold: {holdNo, token}`，不带 `lines`；会员、活动、券、整单优惠照旧。服务端核对认领，用挂单的行、门店现价算，返回报价。
3. 确认：`POST /biz/store-order/quote/confirm`，请求与普通单完全一样。报价里记着来自哪张挂单、哪一次认领，服务端据此再核一次认领，建单并把挂单标成已建单。
4. 收款：用返回的门店订单号，走任何一种现有的收款。

### 2.2 契约变更

**端点**：不加、不改地址。两个端点的权限码不变（`biz:order:create`）；认领要 `pay:cash:receive`，令牌只有认领的人有，所以试算不另要这个权限。

**`POST /biz/store-order/quote/create` 请求**

| 字段 | 变化 | 说明 |
|---|---|---|
| `hold` | 新增，可空 | `holdNo`、`token`，与认领接口的请求体同形 |
| `lines` | 必填改成「与 `hold` 二选一」 | 两个都给或都不给回 10400。带挂单时不收另外的行：要加货就在另一张单上卖，或放回后由店员重挂 |

**报价返回（试算、读报价）**

| 字段 | 说明 |
|---|---|
| `holdNo` | 这张报价来自哪张挂单；普通报价为空 |
| `lines[].heldUnitPriceMinor` | 挂单时的单价；与 `listPriceMinor` 不同就是挂单之后门店改过价。普通报价为空 |

**会回的错误**（都是已有的码）

| 码 | 什么时候 | 收银机怎么办 |
|---|---|---|
| 10404 | 挂单号不是本店的 | 刷新挂单列表 |
| 10409 | 试算或确认时：不是本人认领、令牌不对、租约到了、挂单已经建过别的单、币别不符 | 用同一个令牌再认领一次：成功就接着确认（报价还没过期）或重新试算；还是 10409 就是被别人拿走或已经卖了，刷新列表 |
| 20002 | 试算之后门店又改了价 | 重新试算 |
| 10400 | 来自挂单的报价确认时带了 `replacesStoreOrderNo` | 程序错误。另开新单不再带挂单 |

其余与普通报价相同。

**库表**：没有迁移。`ord_pos_hold.status` 多一个取值 `ORDERED`（已建单），列宽够；挂单号和令牌摘要记在报价的 `result_snapshot` 里，不加列。列注释仍只写三个取值，真源是 `PosHoldStatus`；为一句注释单独加迁移不值得，等这张表下次有迁移时一起补。

**权限码、错误码、i18n、配置项**：无。

### 2.3 挂单状态

| 从 | 到 | 什么时候 |
|---|---|---|
| `OPEN` 待取 | `CLAIMED` 已认领 | 认领 |
| `CLAIMED` | `OPEN` | 放回；租约到了读出时按待取算 |
| `CLAIMED` | `ORDERED` 已建单（新） | 按报价建了门店订单，记下订单号。收没收钱看那张订单 |
| `CLAIMED` | `PAID` 已收款 | 旧现金入口：建单和收现金一次做完 |

不复用 `PAID`：建单时还没收钱，叫已收款是错的。

`ORDERED` 是终态。订单之后被取消，挂单不回到待取：货和收银员都在眼前，直接重新开一张普通单更快；挂单本来也只有 15 分钟有效。

### 2.4 一致性

- **标记和建单同一个事务。** `withHeldSale` 的回调里先 `FOR UPDATE` 锁挂单行，核对认领，再建单（占券、扣活动、报价标已用、锁库存都在这里），最后把挂单标成已建单。任何一步失败全部回滚，挂单仍是已认领，报价仍可用。
- **没建成单怎么回去**：收银员放回；或什么都不做，3 分钟租约到了自己回到待取。试算不改挂单，所以试算完没确认也一样。
- **两张单**：并发的两次确认在挂单行上排队，后到的看到已建单。`clientOrderNo` 相同就是同一次收银的重发，回原单（与普通建单同一口径）；不同就回 10409。旧现金入口也锁同一行，两条路只有一条能成。
- **放回后别人再认领**：报价里记的是当时那次认领的令牌摘要，对不上，旧报价用不了。
- **租约只有 3 分钟**：加会员、扫券可能超时。超时后同一个收银员用同一个令牌可以再认领，令牌没变，原来的报价照样能确认。不为此改租约长度。

### 2.5 价格听谁的

听报价的：门店现价重算，不用挂单时的单价。挂单价随行带回，端上能标出「挂单时 25，现在 26」。试算之后又改价，确认时回 20002，与普通单一样。

挂单的行不能在试算时改单价；要让利用整单优惠，权限照旧。

### 2.6 旧现金入口怎么处置

`POST /biz/register/hold-payments` **原样保留，标为旧路**，不改行为，也不做成新路径的别名：

- Pocket 现行版本在调它，它没有别的办法收云端挂单的钱，删了就断；
- 它「一次做完建单和记现金」，新路径是两步，请求和返回都不同，做成别名要在服务端替端上决定不用活动，会多出一条自动试算的路；
- 两条路共用同一个建单入口和同一套认领核对，没有重复的算价。

删除条件：在用的 Pocket 版本都改走新路径。

### 2.7 Pocket 以后要改什么（这次不改）

要改，只涉及 `CloudCounter.kt` 和 `CounterQuotes.kt`：

1. 认领成功后不再显示「確認已收現金」，把行放进购物车并标上挂单号与令牌，行锁住不能增删改，进普通结账页。
2. 试算时带 `hold`、不带 `lines`；确认照旧。
3. 用 `heldUnitPriceMinor` 与 `listPriceMinor` 比，不同就提示价格变了。
4. **建单后换收款方式，要在同一张订单上收，不能再建一张。** 现在的 `CounterQuotes` 每次收款尝试会换新的 `clientOrderNo` 重新建单，挂单的第二次会回 10409。做法是建单后按「收已建好的门店订单」（`existingOrder`）继续。
5. 离开结账页时放回挂单；确认回 10409 时先用同一个令牌再认领一次。
6. 在第 1–5 条做完之前，**不要**把认领到的行直接合进购物车按普通单卖：服务端不知道它来自挂单，会被卖两遍。

H5、运营端没有挂单，不用改。

### 2.8 模块设计

| 动作 | 路径（`backend/shop-core/src/main/java/ai/neargo/shop/trade/` 下） | 说明 |
|---|---|---|
| 修改 | `service/PosHoldStatus.java` | 加 `ORDERED` |
| 修改 | `mapper/PosHoldMapper.java` | 加 `ordered`：带认领条件标成已建单 |
| 修改 | `service/PosHoldService.java`、`service/impl/PosHoldServiceImpl.java` | 加 `claimed`（核对认领、取行）和 `order`（锁挂单、建单、标记）；`pay` 注明是旧路 |
| 修改 | `service/CounterQuoteService.java` | `QuoteCmd` 加 `hold`；`QuoteView` 加 `holdNo`；`LineView` 加 `heldUnitPriceMinor` |
| 修改 | `service/impl/CounterQuoteServiceImpl.java` | 行从挂单取；确认时有挂单就交给 `PosHoldService#order` |
| 修改 | `service/impl/StoreOrderBenefitPricing.java` | 报价正文 `Body` 加 `hold` |
| 修改 | `api/biz/BizStoreOrderQuoteController.java` | 请求体加 `hold` |
| 修改 | `docs/api/counter-quote.openapi.json` | 契约 |

`StoreOrderServiceImpl` 不改。

### 2.9 关键接口

```java
/** 报价要的：认领到的行，与这次认领的凭据摘要（记进报价，确认时再核） */
Claimed claimed(Counter counter, String holdNo, String token, String currency);

/** 按报价建单并把挂单标成已建单；cmd 是柜台报价翻出来的建单命令 */
StoreSaleView order(StoreOrderService.Scope scope, Claim claim, StoreOrderService.CreateCmd cmd);
```

## §5 对账三 · 实现 → 需求

单元测试（不连库）在 `PosHoldOrderTest`、`CounterQuoteServiceTest`、`BizStoreOrderQuoteBodyTest`；带库的在 `StoreOrderMysqlTest`。

| AC | 单元测试（2026-12-23 跑过，全绿） | 带库测试（**没有在实现上跑过**） |
|---|---|---|
| AC1 | `CounterQuoteServiceTest#holdQuoteTakesTheHeldLinesAndOrdersThroughTheHold`、`BizStoreOrderQuoteBodyTest#takesExactlyOneOfLinesAndHold` | `claimedHoldIsQuotedWithMemberActivityAndCouponThenPaidByCard` |
| AC2 | 同上第一条（2400 挂、按 2500 算） | `aHoldIsRepricedAndTheQuoteShowsWhatItWasParkedAt`（跑过，绿） |
| AC3 | `PosHoldOrderTest#theClaimedHoldBecomesAnOrderWithoutTakingMoney` | `claimedHoldIsQuotedWithMemberActivityAndCouponThenPaidByCard`（刷卡付清） |
| AC4 | `PosHoldOrderTest#whenTheHoldCannotBeMarkedOrTheClientNoIsTakenTheWholeSaleFails` | `aHoldWhoseOrderFailsStaysClaimedAndCanGoBack` |
| AC5 | `PosHoldOrderTest#aHoldAlreadyOrderedReturnsThatOrderOnlyToTheSameSale`、`#theOldCashEntryRefusesAHoldThatWasOrdered` | `concurrentConfirmsOfOneHoldMakeOneOrder`、`oldCashEntryAndTheQuoteCannotBothSellTheHold` |
| AC6 | `PosHoldOrderTest#aLostClaimOrASoldHoldMakesNoOrder`、`#onlyTheCurrentClaimReadsTheLines` | `onlyTheCurrentClaimCanQuoteOrOrderAHold` |
| AC7 | `PosHoldTest`、`CounterQuoteServiceTest` 原有各条、`#quoteStoredBeforeHoldsExistedStillReads`、`IndustryBenefitOrderServiceTest` | `StoreOrderMysqlTest` 原有各条、`PosHoldSchemaMysqlTest` |

**带库测试的状态。** 先让确认接口忽略挂单跑过一次：六条里五条按预期变红（挂单能卖两遍、租约过期拦不住、挂单没标成已建单），改价那条绿。恢复实现后整套重跑被中断，之后用户定下「开发期只做基本单元测试，全部完成后统一完整测试」，没有再跑。**并发只成一张单、建单回滚后挂单仍在，这两件只有带库测试能证明，合入后统一测试时必须看这六条。**

**基线。** `StoreOrderMysqlTest` 在基线上整类起不来（储值合入后测试装配缺 `StoredValueReturnPort`），本分支在装配里补了替身；只补这一处、主代码未动时，它和两个退库测试类共 144 条全绿。

**改动后与基线对比**：中断前跑完 186 条，含 `ArchitectureTest`、`BizEndpointPermTest`、`BizAnyOfPermConventionTest`、`CoreIndustryNeutralTest`、`BackendI18nParityTest`，5 条红都是基线原有的，没有新增。

## §6 对账二 · 设计 → 实现

与 §2.8 逐行一致，另有：

| 差异 | 说明 |
|---|---|
| `api/biz/BizHoldController.java` | 只加一句注释，标明收现金是旧路 |
| `docs/technical/TDD-零售柜台服务端算价.md` | 「挂单结帐不走报价」已不成立，改准 |
| `StoreOrderMysqlTest` 的装配 | 补挂单表、挂单服务和 `StoredValueReturnPort` 替身 |
| `docs/technical/README.md`、`reference/` 三份 | 生成物 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-23 | 主会话派下任务 G27；重核完成，开始实现 |
| 2026-12-23 | 已实现；三个 URL 闸门与生成文档闸门通过；带库用例留给统一完整测试 |
