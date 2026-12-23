# TDD-建单收成一处

状态：第 1 步已实现（2026-12-23，在分支上，没有合入、没有部署；带库的测试没跑，见 §8）；第 2 到 9 步是草稿，没有改代码；§9 有九项待用户定
档位：1（第 1 步不动任何契约；第 2、3 步改接口行为；第 6 步起加配置项）
关联：[零售-任务清单](零售-任务清单.md) G29、G30、G19、G27、T8.7；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D45、D23、D24、D42；[TDD-试算与报价统一](TDD-试算与报价统一.md) §6；[TDD-付清后按商品种类交接](TDD-付清后按商品种类交接.md)；[TDD-限量与临时停售](TDD-限量与临时停售.md)；[TDD-挂单认领按报价建单](TDD-挂单认领按报价建单.md)
创建：2026-12-23 · 基线 `56f860fa89` · 分支 `claude/retail-c10-order-create-ac2125`

建一张门店订单，现在有四套代码。它们写同一张表，做的事大半相同，先后与取舍却各写各的。这份设计定一个建单入口，把差别变成输入，再分九步换过去。

## 结论

1. **四套里共用的只有最后一下写表**（`StoreOrderWriter.insert`）。取号、门店归属锁、限量、优惠、库存、报价都各写各的。
2. **差别里要紧的三处**：
   - 限量、活动、券、库存的占用次序，四套各不相同。
   - 认重放至少有五种写法，而幂等键在库里不唯一。
   - 有的单完全没有报价：快捷支付、立牌、离线补传、旧挂单现金、不选优惠的行业门店单。G30 设计说第 1 步之后「建单的输入是一套报价」，对这些单不成立。
3. **目标是一个建单命令**：来源、买家、幂等号、每店一组（行加一套报价）、支付组、库存由谁占、限量拦还是只计数。付清后去哪也不直接填，来源只报一个事实：结账时货或服务交出去了没有。
4. **分九步。** 第 1 步只收柜台与行业门店单重复的那一层壳，行为与金额不变。第 6 步（线上）等 G30 第 5 步，第 7、8 步（按报价开单、渠道来单）等 G30 第 6 步，第 3、4 步分别等 G30 第 2、3 步。
5. **没带报价号的旧建单入口，建议分两段退**：先不收客户端算的优惠，再由服务端代补报价。路径留着，理由在 §9 的 Q1。

## 1 要求与落点

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 四套各自的入口、调用方、先后；标出「做法不同」与「有的没做」 | §2 |
| AC2 | 与 D45、G30 设计对不上的写明 | §2.5 |
| AC3 | 一个建单入口：输入是什么，哪些步骤公共，哪些走参数 | §3 |
| AC4 | 按商品种类的处理四处共用 | §3.4 |
| AC5 | 分步，每步能单独合入与回退；标出卡在 G30 的 | §4 |
| AC6 | 第 1 步一个会话做得完，行为与金额不变，有约束测试 | §5 |
| AC7 | 进行中的单、挂单、离线补传怎么过渡；现场只读查询 | §6、§7 |
| AC8 | 拿不准的列出，各给建议 | §9 |

没有落点的要求：无。挂不上要求的设计：无。

## 2 重核：现在怎么建单

2026-12-23 读 `56f860fa89` 的代码得到。路径省略前缀 `backend/shop-core/src/main/java/ai/neargo/shop/trade/`；没写包名的类都在 `service/impl/`。

![现状：四套建单，共用的只有写入点](./diagrams/order-create-current.svg)

图里每一列是一套，从上到下是它占用与写表的先后。红框是登记限量的位置，四列都不一样。

### 2.1 入口与调用方

| 套 | 入口方法 | 谁在调 |
|---|---|---|
| 柜台与行业门店单 | `StoreOrderServiceImpl#create` | `POST /biz/store-orders`（没带报价号的旧入口）；`CounterQuoteServiceImpl#createOrder`（按报价建单）；`importOffline`（离线补传）；快捷支付 `StoreOrderCollectionService#quickOrder`；立牌 `StandeeOrderService#order`；行业端口 `IndustryStoreOrderPortImpl#create`（餐饮 `DiningPostpayCheckout`、美业 `StoreSaleCheckout`） |
| 同上，挂单 | `StoreOrderServiceImpl#withHeldSale` | `PosHoldServiceImpl#order`（按报价）；`PosHoldServiceImpl#pay`（旧现金入口 `POST /biz/register/hold-payments`） |
| 线上 | `OrderServiceImpl#create`、`createFor` → `doCreate` | 顾客端 `MpTradeController`；代客下单 `PlatformOrderServiceImpl` |
| 按试算报价开单 | `IndustryOrderServiceImpl#placeOriginal`，端口是 `IndustryOrderPortImpl` 的 `place`、`placeForStore`、`placeForDiningRoom`、`placeForService` | 餐饮 `DiningOrderServiceImpl`；美业 `PricedCheckout` |
| 渠道来单 | `IndustryChannelOrderServiceImpl#prepare`、`confirm` → `IndustryChannelOrderCommitter#commit` | 餐饮接单 `CoreIndustryChannelOrderPortImpl`、`FoodChannelOrderIngestPortImpl`；开关 `shop.trade.channel.enabled` 默认关 |

另有两处不在四套里：

- **第五处建单**：`placement/port/OrderPlacementPortImpl`。它用另一个实体写同一张表，不经 `StoreOrderWriter`。只在 `shop.store.mappers.trade.enabled=true` 时装配，生产代码里没找到调用方。去留归任务 T8.7。
- **没接上的半成品**：`order/service/create/` 下的 `CreateOrderHandler` 与 `OrderPersister`。生产代码里没有任何地方构造它们，只有测试在用。

### 2.2 逐步对照

「—」表示没有这一步。

| 事 | 柜台与行业门店单 | 线上 | 按试算报价开单 | 渠道来单 |
|---|---|---|---|---|
| 认重放 | 见 §2.3 | `idempotency.execute` | 建单意图 `OrdCreateIntent` | 导入行的状态 |
| 门店能不能接单 | `requireAcceptingOrders`；离线单不查 | 落店时看门店状态 | `guards` 里判门店有效 | `eligibility` 里判 |
| 商品种类能不能卖 | `SellableKinds`，`COUNTER` 或 `OFFLINE` | `SellableKinds`，`ONLINE` | `SellableKinds`，按入口 | `SellableKinds`，`CHANNEL` |
| 每人限购 | — | 有 | 有 | — |
| 经营额度 | — | `admissionPort` | 有 | —（另占渠道应收额度） |
| 价从哪来 | 报价、请求自带或行业给定 | 建单时现算 | 试算报价，建单前再核一遍 | 平台来单上的金额 |
| 取号与归属锁 | `withReservation` 套 `withStoreLock`，包在事务外 | 切面预留号，事务内 `lockAndCheck` | 独立事务里取号、加锁 | `IndustryChannelOrderStore`，独立事务 |
| 支付组 | 不建 | 一个对多店 | 一对一 | 一对一 |
| 限量与停售 | 写单之后、锁库存之前；离线单与美业服务行只计数；餐饮不登记 | 锁库存之前；赠品不占 | 锁库存之后 | 接单前查一次，写单时只计数 |
| 活动 | 有，排在券之前 | 有，排在券之后 | — | — |
| 券 | 有 | 有 | — | — |
| 次卡占名额 | 有 | 有 | —（种类不收） | —（种类不收） |
| 占库存 | 最后一步，按订单号；菜由行业自己管 | 写单之前，按支付组号；不够可去赠品重试 | 写单之前，独立事务 | 写单之前，独立事务 |
| 报价 | 消费一张，行与分摊写在它下面 | 不写 | 消费一张 | 另记一张渠道报价 |
| 订单行上的课税别与发票品名 | 写 | 不写 | 不在本次重点，没逐列核 | 不在本次重点，没逐列核 |
| 状态日志 | 不写 | 写「已下单，待付款」 | 写 | 写 |
| `OrderCreated` 事件 | 不发 | 发 | 发 | 不发 |
| 建成时的状态 | 待付款 | 待付款 | 待付款；后付的转待履约 | 直接待履约 |
| 登记待交付 | 付清时 | 付清时 | 行业库自己记 | 写单时 |
| 写单失败后放库存 | `releaseAbandoned` | `creationRecovery` | 意图转补偿 | 意图转补偿 |

### 2.3 同一件事，做法不同

- **占用的次序**。柜台是活动、券、限量、库存；线上是限量、库存、券、活动。两边会锁同一条限量规则、同一个活动名额。次序相反时可能互相等待，数据库会回滚其中一个。这是推断，没有复现。
- **认重放有五种写法**：
  - 柜台与离线按 `client_order_no` 找回原单；同一幂等键换了单号，回冲突。
  - 按报价建单看报价是不是已消费。
  - 行业门店单带优惠时，按来源单号查已消费的报价。
  - 挂单看挂单行是不是「已建单」；单号被别的单占了，回冲突。
  - 线上、按报价开单、渠道来单各用各的记录。
- **幂等键不唯一**。`operation_no` 在库里只有普通索引。两个请求同时到、键相同而单号不同，柜台那次查询拦不住。
- **美业 H5 先付后做，付清后的状态不同**。门店配了计价的走按报价开单，付清是「履约中」（`StoreOrderGate#servicePrepay`）；没配的走门店单，付清就是「已完成」。
- **限量拦不拦**。四套的取舍有道理（货拿走了就只计数），但判断写在各自的方法里。
- **壳写了两遍**。`create` 与 `withHeldSale` 各写了一次「查门店能不能接单 → 备行与金额 → 预留号 → 归属锁 → 事务 → 写单 → 没成就放库存」。第 1 步收这一处。
- **订单行转成算优惠用的购物车，写了三遍**：`CounterQuoteServiceImpl#create`、`IndustryBenefitOrderServiceImpl#evaluate`、`StoreOrderServiceImpl#insert`。
- **报价翻成建单命令，写了两遍**：`CounterQuoteServiceImpl#createOrder`、`IndustryBenefitOrderServiceImpl#place`。

### 2.4 有的做，有的没做

| 没做的 | 哪一套 | 看法 |
|---|---|---|
| 每人限购、经营额度 | 柜台与行业门店单 | 散客认不出人，限购只能对会员判。要不要判见 Q4 |
| 停售与限量 | 餐饮门店单 | 有意为之：点单时判过，不重复计 |
| 写报价 | 线上 | G30 第 5 步补 |
| 状态日志 | 柜台与行业门店单 | 订单从付款那一条开始有记录，看不到「何时建的」。见 Q5 |
| `OrderCreated` 事件 | 柜台与行业门店单、渠道 | 合并前先核谁在听，再定发不发。见 Q5 |
| 课税别与发票品名 | 线上 | 开票要用。G30 第 6 步连同税一起补 |
| 放限量 | 柜台写单失败时 | 限量与订单在同一个数据源时随事务回滚；分库时会漏。见 §6 |

### 2.5 与现有文档不一致的

| 文档 | 写的 | 代码 |
|---|---|---|
| D45 的标题 | 「建单代码是两套」 | 正文写到了四套。另有第五处 `OrderPlacementPortImpl`，默认不装配、没人调 |
| D45 | 「柜台付清直接完成」 | 对，美业 H5 先付后做的单也是这样，而那时服务还没做。见 Q9 |
| D45 | 「先把按商品种类处理从线上抽出来」 | 已经做了：`SellableKinds` 与 `OrderLineDelivery` 不在线上那套里，柜台、线上、渠道都在用。剩下的见 §3.4 |
| G30 设计 §6 | 第 1 步后「建单的输入是一套报价」 | 只对带报价来的单成立。快捷支付、立牌、离线补传、旧挂单现金、不选优惠的行业门店单、旧入口都没有报价；旧入口带活动时由服务端事后补一张 |
| 本任务的背景说明 | `CreateOrderHandler` 挂在建单路径上 | 生产代码里没人构造它 |

## 3 收成一处之后

![收成一处之后：公共步骤一条线，差别是输入](./diagrams/order-create-target.svg)

上半部分是各来源，它们只做翻译：把自己的请求变成建单命令。中间绿色的步骤只写一遍，次序固定。下面黄色的在付清之后，不归建单管。

### 3.1 建单命令

| 字段 | 内容 | 为什么是输入 |
|---|---|---|
| 来源 | 谁发起（零售、餐饮、美业、渠道）、来源自己的单号、操作人 | 报表与售后按它分；渠道靠来源单号认重放 |
| 买家 | 会员、顾客账号、匿名，三选一 | 券、活动、次卡都认买家 |
| 幂等号 | 一个 | 同一次点击只建一次。见 Q2 |
| 每店一组 | 门店、行、**一套报价** | 钱只从报价来，建单不算价 |
| 支付组 | 不建；或建一个，下面挂几张门店订单 | 一笔钱付几张单，或要走线上支付，才需要 |
| 库存由谁占 | 建单时占；行业已占；货已拿走不占 | 菜在加菜时已经占了，离线单的货已经交出去 |
| 限量 | 拦；只计数；不登记 | 同上：货没交出去才拦得住 |
| 结账时交出去了没有 | 是；否 | 付清后去哪由它和履约方式算出来，见下 |
| 事务里的附带动作 | 一个回调 | 挂单要在同一个事务里锁挂单行、标成已建单 |

**付清后去哪不直接填，报事实。** 来源只说「结账时交出去了没有」。交出去了，付清就完成；没有，再按履约方式定：配送待发货，到店服务待核销。让调用方直接填状态，就会出现「填了完成，其实还没发货」的单。

只看履约方式不够。同样是到店服务，线上付清后是待核销，美业做完再结账的付清就完成。现在靠 `StoreOrderIndustryPolicy` 按「行业加履约方式」查表来分，分不出美业的两种单：做完再结账，和 H5 先付后做。后一种付清时也直接完成了，见 Q9。

渠道来单建成就是待履约：钱由平台收，等于建单时已付清，走同一条规则。

**没有报价的来源，由服务端补一套。** 快捷支付只有一行手输金额，离线单当时已经算完，行业给定的价也是现成的。这些都能写成一张「标价等于成交价」的报价。这样建单只有一种输入，对账也只看一处。

### 3.2 公共步骤与次序

1. **认重放**：同一个幂等号，回原单；号被别的内容用了，回冲突。
2. **校验**：门店能不能接单、商品种类能不能卖、买家够不够资格。离线单跳过第一项。
3. **取号**：支付组零个或一个，门店订单每店一个。
4. **门店归属锁**：多店时按固定次序加。
5. **开交易事务**，依次做：
   1. 附带动作（挂单锁自己的行）。
   2. 占限量，按货号排序。
   3. 占活动，再占券。
   4. 占库存。
   5. 写支付组、订单、行。
   6. 次卡占名额。它要回读订单行，只能在写单之后。
   7. 消费报价，写状态日志，发事件。
6. **事务没提交成**：按订单号放掉库存，再把原来的错误抛出去。

次序的理由：

- **占用先于写单**。占不到就不必写。订单号在第 3 步已经有了，占用记录引用得到。
- **库存排在占用的最后**。它可能在另一个库或另一个服务里，不随事务回滚。越晚占，要自己放的情形越少。
- **所有来源同一次序**，就不会互相等待。

线上「库存不够就去掉赠品」留在占库存这一步里：先占要买的，再占赠品，赠品占不到就不送。报价要跟着改，所以这一条等 G30 第 5 步定下赠品怎么进报价再写细。

### 3.3 放在哪

- 新类 `StoreOrderPlacement`（订单域内部，不对外开端口），入参是上面的命令。
- `StoreOrderServiceImpl`、`OrderServiceImpl`、`IndustryOrderServiceImpl`、`IndustryChannelOrderCommitter` 各留翻译与自己独有的事，不再直接调 `StoreOrderWriter`。
- 对外的 `StoreOrderService#create`、`IndustryStoreOrderPort`、`IndustryOrderPort` 签名不变，调用方不用改。
- 不用 `CreateOrderHandler`。它按当时线上的形状写，没有报价，也没有多来源。

### 3.4 按商品种类处理

G19 已经把大头抽出来了：

| 事 | 收在哪 | 谁在用 |
|---|---|---|
| 这种商品在这个入口能不能卖 | `delivery/SellableKinds` | 四套都用 |
| 付清后交给谁、记不记待交付 | `delivery/OrderLineDelivery#sync` | 柜台、线上、渠道；按报价开单由行业库记 |

还没共用的有三件，随第 5 到 8 步进公共步骤：

- 次卡的资格判断与占名额：柜台与线上各写一遍。
- 核销码：线上、渠道、后付单各自生成。
- 称重与组合（D24）：四套都没有落点。先补订单行，再进建单，不在本设计里。

## 4 分步

| 步 | 做什么 | 主要改哪 | 开关 | 等谁 |
|---|---|---|---|---|
| **1**（已实现） | 柜台与行业门店单重复的那层壳收成一个方法，加约束测试 | `StoreOrderServiceImpl#create`、`withHeldSale` | 不要 | 无 |
| 2 | 门店销售单认重放只留一种 | `StoreOrderServiceImpl`、`IndustryBenefitOrderServiceImpl#placed`、`PosHoldServiceImpl#order` | 不要 | Q2 |
| 3 | 每张门店销售单都有报价，没带的服务端代补；旧入口不再收客户端算的优惠 | `StoreOrderServiceImpl#insert`、`PosSaleQuote`、`BizStoreOrderController` | 用现有的 `shop.retail.counter.client-discount` | **G30 第 2 步**（同改 `PosSaleQuote`）；Q1、Q3 |
| 4 | 占用收成一组，按 §3.2 的次序；购物车拼装与「报价翻成命令」各留一处 | `StoreOrderServiceImpl#insert`、`CounterQuoteServiceImpl`、`IndustryBenefitOrderServiceImpl` | 不要 | **G30 第 3 步**（活动与券换端口） |
| 5 | 从 `StoreOrderServiceImpl` 抽出 `StoreOrderPlacement`，只服务门店销售单 | 新类 | 不要 | 3、4 |
| 6 | 线上换过去：支付组、多店、赠品、运费 | `OrderServiceImpl#doCreate` | **要**：`shop.trade.online-placement`，`LEGACY` 或 `UNIFIED` | 5；**G30 第 5 步** |
| 7 | 按试算报价开单换过去 | `IndustryOrderServiceImpl#persist` | 按行业的开关 | 5；**G30 第 6 步**；D42 的去向 |
| 8 | 渠道来单换过去 | `IndustryChannelOrderCommitter#commit` | 现有的 `shop.trade.channel.enabled` | 5；**G30 第 6 步**；G20 |
| 9 | 删旧路 | `CreateOrderHandler`、`OrderPersister`、`hold-payments`、线上旧 `doCreate`、`OrderPlacementPortImpl`（随 T8.7） | 去掉第 6、7 步的开关 | 6 到 8；§7 的核对 |

每步都不动库表。第 2 步若要在库里保证幂等键唯一，得加唯一索引，那时另出迁移方案。

怎么验证、怎么回退：

| 步 | 验证 | 回退 |
|---|---|---|
| 1 | 改前取的值逐张比对 | 还原提交 |
| 2 | 同键同号、同键异号、异键同号三种，各入口结果一致 | 还原提交；存量单不受影响 |
| 3 | 每种来源各一张：头、行、分摊对得上，订单金额不变 | 还原提交；多出来的报价没人读，不必清 |
| 4 | 每一步之后抛错，逐个核占用都放掉了；金额不变 | 还原提交 |
| 5 | 第 1 步的取样原样通过 | 还原提交 |
| 6 | 线上单逐种取样；先在测试环境两边都跑 | 开关拨回 `LEGACY` |
| 7、8 | 端口契约不变，行业侧用例原样通过；意图恢复逐个状态过一遍 | 开关拨回 |
| 9 | 约束测试：`StoreOrderWriter.insert` 只剩一个调用方 | 还原提交 |

## 5 第 1 步（已实现）

### 5.1 改什么

只动 `StoreOrderServiceImpl` 的 `create` 与 `withHeldSale` 两个方法：重复的那层壳收进一个私有方法 `placeSale`。

| 谁 | 剩下什么 |
|---|---|
| `placeSale` | 查门店能不能接单（离线单跳过）→ 核被替代的原单 → 备行与金额 → 预留号 → 归属锁 → 事务 → 写单；没成就放库存 |
| `create` | 认重放、键被占用回冲突、并发撞单号读回赢家 |
| `withHeldSale` | 把挂单的附带动作交给 `placeSale`，在同一个事务里跑 |

有一处合并后多做了一步，但走不到：`withHeldSale` 原来不看「被替代的原单」，现在会核。挂单带替代单号的请求，上游 `CounterQuoteServiceImpl#createOrder` 已经拒掉，旧现金入口不传这一项。

### 5.2 不改什么

- 购物车拼装与「报价翻成命令」要动 `CounterQuoteServiceImpl`，那个类正由 G30 第 2 步改，留到第 4 步。
- 行业策略 `policy(cmd)` 一张单会算三次。它是纯函数，没有副作用，不为它改动别的段落。
- 挂单与普通单认重放的差别是行为，归第 2 步。

### 5.3 约束测试

`shop-app` 的 `arch/StoreOrderPlacementGateTest`，两条：

- `StoreOrderServiceImpl` 里查门店、备行、预留号、归属锁、写单，各只出现一次，前几样都在 `placeSale` 里。
- 直接调 `StoreOrderWriter.insert` 的生产类就是现在这四个。多一个就红；收掉一套，从名单里删一个。

## 6 风险

| 风险 | 说明 | 怎么办 |
|---|---|---|
| 进行中的未付单 | 建单之后只按订单行与支付组处理，不看是哪套代码建的 | 第 1 到 5 步不影响。第 6 步要核库存锁的键：线上按支付组号锁，换成按订单号后，换包前的单仍要按旧键放 |
| 已认领的挂单 | 挂单行只记订单号，不记由谁建 | 不影响。旧现金入口退役前，按 §7 的 C4 核有没有在用 |
| 离线补传 | 最早可补 30 天前的单，机台上可能还是旧版本 | 离线入口的请求格式不变；第 3 步起由服务端补报价，机台不用升级 |
| 限量在分库时漏放 | 柜台写单失败只放库存。限量若与订单不在同一个数据源，这次扣的数回不来（推断） | 约定是同一数据源。第 4 步起失败时也按订单号放一次；放两次不会多放 |
| 占用次序不同 | 柜台与线上同时抢同一件限量又用同一活动，可能互相等待（推断） | 第 4 步先把柜台改成目标次序，第 6 步线上跟上 |
| 第 6 步回退 | 开关拨回后，已按新路建的单要能照旧付清、取消 | 新路写的列与旧路一致，多出的只有报价；库存锁的键随单记住 |
| 第 7、8 步的意图恢复 | 两套都先提交意图再占库存，中断后靠恢复任务收尾 | 换之前先定 D42：预留与补偿归公共能力，还是留在建单里 |

## 7 要到现场只读核对的

以下只写了，没有执行。C1 到 C5 在交易库执行。

```sql
-- C1 还没付的门店销售单：换包时会碰到多少，最老的是哪天的
SELECT caller, order_kind, COUNT(*) AS cnt, MIN(created_at) AS oldest
FROM ord_store_order
WHERE tenant_no = 'MAIN' AND deleted = 0 AND admission_kind = 'STORE_SALE' AND status = 'WAIT_PAY'
GROUP BY caller, order_kind;

-- C2 近 30 天没有报价的门店销售单各来自哪：第 3 步要替谁补
SELECT caller, order_kind, pay_scene, COUNT(*) AS cnt
FROM ord_store_order
WHERE tenant_no = 'MAIN' AND deleted = 0 AND admission_kind = 'STORE_SALE'
  AND quote_no IS NULL AND created_at >= NOW() - INTERVAL 30 DAY
GROUP BY caller, order_kind, pay_scene;

-- C3 同一幂等键建出两张单的：有结果就说明第 2 步要在库里挡
SELECT entity_no, store_no, operation_no, COUNT(*) AS cnt
FROM ord_store_order
WHERE tenant_no = 'MAIN' AND deleted = 0 AND admission_kind = 'STORE_SALE' AND operation_no IS NOT NULL
GROUP BY entity_no, store_no, operation_no
HAVING COUNT(*) > 1;

-- C4 旧挂单现金入口最近还有没有人用：只有它会把挂单标成 PAID
SELECT status, COUNT(*) AS cnt, MAX(updated_at) AS latest
FROM ord_pos_hold
WHERE tenant_no = 'MAIN'
GROUP BY status;

-- C5 旧建单入口带着活动来的单：服务端事后补的报价，来源类型是 SUB_ORDER
SELECT DATE(created_at) AS day, COUNT(*) AS cnt
FROM ord_price_quote
WHERE tenant_no = 'MAIN' AND deleted = 0 AND source_type = 'SUB_ORDER' AND engine_spec_version = 'POS_SALE_FACTS'
  AND created_at >= NOW() - INTERVAL 30 DAY
GROUP BY DATE(created_at);

-- C6 交易与商品是不是同一个库：用两边各自的数据源账号各执行一次，三列都相同才算
SELECT @@hostname AS host, @@port AS port, DATABASE() AS db;
```

旧入口不带活动时，库里看不出单是从哪个地址来的。要看网关访问日志里 `POST /biz/store-orders` 的次数与客户端版本。

## 8 验收与测试

| AC | 测试 | 结果 |
|---|---|---|
| AC1 到 AC5、AC7、AC8 | 文档，不测 | — |
| AC6 金额、写入、占用次序不变 | `StoreSalePlacementTest`：九种单，值取自收口之前的代码 | 15 条通过；改前改后各跑一次 |
| AC6 建不成与重放 | 同上：停业、提交失败、挂单标不上、重送、并发撞单号、被替代的原单 | 含在上面 15 条里 |
| AC6 金额（十一种单） | `StoreOrderOneQuoteTest` | 27 条通过 |
| AC6 约束 | `StoreOrderPlacementGateTest` | 2 条通过；故意多写一处归属锁、多一个写单的类，两条都会红 |

九种单：柜台无优惠、柜台带活动与券、挂单按报价认领、旧挂单现金、离线补传、快捷支付、餐饮不选优惠、餐饮带活动与券、美业服务带随单商品。每种比对订单、每一行、以及锁住门店归属之后的占用次序。

`ArchitectureTest` 35 条里有两条红，涉及的五个类这次都没动：`implsMustLiveInDedicatedPackage`（`StoreOrderCollectionRefunds` 等四个类不在 `port` 包）、`serviceMustBeInterface`（`OnlinePaymentService`）。

没跑的：

- 要真 MySQL 的 `StoreOrderMysqlTest` 等，只保证能编译。
- 起全量 Spring 的场景测试，以及行业插件自己的测试。
- 唯一键撞单号是替身抛出来的，不是真的两个请求同时到。

## 9 待用户定

都不影响第 1 步。

| 编号 | 问题 | 建议 | 理由 | 卡哪步 |
|---|---|---|---|---|
| Q1 | 没带报价号的旧建单入口留不留 | 路径留，能力收两次：先把 `client-discount` 设成 `DENY`，再由服务端代补报价 | Pocket 的普通零售单已经走报价；行业单、快捷支付还在用它。直接删会断这两种 | 3 |
| Q2 | 门店销售单认重放按哪个号 | 按客户端单号认；幂等键只用来发现「同键不同单」 | 库里只有客户端单号是唯一的；断网重送时单号不变 | 2 |
| Q3 | 离线单与快捷支付要不要也写报价 | 要，写成「标价等于成交价」 | 建单只剩一种输入；报表与售后不用分两种单写 | 3 |
| Q4 | 柜台要不要判每人限购 | 只对报了会员的判；散客不判 | 线上判、柜台不判，同一个人换个入口就能多买。散客认不出人，判了也没用 | 4 |
| Q5 | 柜台建单要不要写状态日志、发 `OrderCreated` | 日志写；事件先核谁在听再定 | 日志只多一行，能看到何时、谁建的；事件一发，听的人会对柜台单也动作 | 5 |
| Q6 | 占用的统一次序 | 限量 → 活动 → 券 → 库存 | 库存可能在别的库，越晚占越少要自己放 | 4 |
| Q7 | 旧挂单现金入口何时删 | C4 查到连续 30 天没有新的 `PAID` 就删 | Pocket 主干已经不调它，只剩旧版本机台 | 9 |
| Q8 | 第五处建单 `OrderPlacementPortImpl` 去留 | 删，让它的用途走新入口 | 没人调，又绕过唯一写入点；留着以后会长成第五套 | 9，随 T8.7 |
| Q9 | 美业 H5 先付后做的单，付清就标成已完成，要不要改成待服务 | 改，但不在前五步里做，先单独立任务 | 订单说「已完成」而顾客还没来；配了计价的门店已经是「履约中」，两种该一样。改了会动到美业的预约与退款流程，要和美业一起定 | 5 之后 |

## 10 哪些核对过，哪些是推断

- **读代码核对过**：§2.1 的入口与调用方、§2.2 除注明「没逐列核」之外的各格、§2.3 除锁等待之外的各条、§2.5。Pocket 主干没有调用 `hold-payments`，也搜过源码。
- **推断，没有复现**：占用次序不同会互相等待；分库时漏放限量；并发同键不同号会建出两张单。
- **没有核的**：现场的开关取值、两个数据源是不是同一个库、旧入口的真实调用量。§7 的查询一条都没执行。

## 11 偏差

第 1 步与 §5 一致，没有偏差。对外的方法签名、接口、库表、配置都没动。
