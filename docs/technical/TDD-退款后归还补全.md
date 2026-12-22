# TDD-退款后归还补全

状态：已实现（12-22，未部署）。AC1–AC4 已合入；AC5–AC7（§2.5 本地归还的三个边角）已实现，12-22 已合入本地 v2
关联：[零售-任务清单](零售-任务清单.md) §25 G26、§19.4；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D32；[TDD-柜台按商品退](TDD-柜台按商品退.md) §6 遗留；[TDD-会员营销通用能力-第三批](TDD-会员营销通用能力-第三批.md)
创建：2026-12-22 · 最后更新：2026-12-22

柜台单退完之后，活动名额、券、库存都要回到该回的地方，不能少还，也不能多还。这份文档逐件重核 G26 列的四件事：哪些已经做好，哪些现在修，哪些只写方案。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 重核结论 | 落点 |
|---|---|---|---|
| AC1 | 整单退完归还活动用量，与取消一致 | 已由会员营销第三批做好 | `StoreOrderBenefitReturnConsumer`，不改 |
| AC2 | 退券失败能补做 | 已由会员营销第三批做好；缺一条「失败后重投能补上」的测试 | `StoreOrderBenefitReturnConsumerTest` 补测 |
| AC3 | 走过售后退货入库、又用统一退款退完，不多还库存 | 不成立：零售门店单开不了售后单 | 补流程测试守住；不加扣减代码 |
| AC4 | 离线补传的单退完，不去还没扣过的库存 | 成立 | `StoreOrderSettlementServiceImpl` 修 |
| AC5 | 占预售额度的单退完，回到预售额度 | 成立，根子在 `product` 包 | `StockPortImpl#restoreSale` 按原锁单归还，§2.5 |
| AC6 | 卖出后才启用分店库存，退完还到原来扣的那一处 | 成立，根子在 `product` 包 | 同上，§2.5 |
| AC7 | 归还没写到任何一行时要能发现 | 成立，根子在 `product` 包 | 同上，§2.5 |

**孤立项**：无。

## §1 现状

### 1.1 活动用量

| | 取消 | 整单退完 |
|---|---|---|
| 入口 | `StoreOrderServiceImpl#cancel` | `StoreOrderSettlementServiceImpl#applyRefund`、`#refundCash` 发 `STORE_ORDER_REFUNDED`（`full=true`） |
| 归还 | 取消事务里 `PosActivityPort#cancel` | `StoreOrderBenefitReturnConsumer` 收到事件后 `PosActivityPort#cancel` |
| 条件 | 这张单用了活动 | 全额退完、订单已是已退款、平台开关 `refund.return-coupon` 开着 |
| 部分退 | — | 不还 |

两条链最后都到 `ActivityPricingServiceImpl#release`，同一单重复调用只还一次。

有两处不同，是有意的，不改：

- 取消不看开关，退完看。开关的意思是「退款时退不退优惠」，取消没有成交，不受它管（会员营销第三批 AC8）。
- 取消把报价分摊行标成 `CANCELLED`，退完仍是 `COMMITTED`。成交过的优惠要留在活动报表里，报表另按退款扣减。

### 1.2 退券

- 事件与退款在同一个事务里写进发件箱，退款提交了事件就在。
- 消费失败会抛出，由发件箱按退避重投，最多 10 次、约 72 分钟；仍失败转 `FAILED`，记错误日志等人处理（`OutboxDispatcher`）。
- 券与名额两样退回都幂等，重投不会多退。

这就是仓库里「提交后动作失败怎么补」的公共做法，不需要新建表。取消那条链的退券仍在提交后直接调，失败时再取消一次会补上（`cancel` 里的注释），不在本任务内。

### 1.3 售后与统一退款各记什么

| 链 | 退了几件记在哪 | 库存还了没有记在哪 |
|---|---|---|
| 统一退款带行 | `ord_item.refunded_qty`；`ord_refund_obligation.result_json` 标 `APPLIED` | 同左：标了 `APPLIED` 的件数就是还过的 |
| 统一退款按金额 | 不记件数 | 退完时一次还清，来源号 `SRF` + 门店订单号 |
| 售后（普通） | `ord_item.refunded_qty`、`ord_after_sale_item` | 退款执行单的「要还库存」与「资源已收尾」；**不写** `ord_after_sale.stock_restored` |
| 售后（积分） | 同上 | `ord_after_sale.stock_restored` |
| 售后（付款时不扣、交付时扣的单） | 同上 | 收货时进库存服务的退货收货单 |

整单归还只减第一种，所以从字面看，售后还过的会再还一次。但一张单不可能两条链都走到库存归还，因为两条链收的单不一样：

| 单 | 能开售后 | 能走统一退款 | 退完由结算归还库存 |
|---|---|---|---|
| 零售门店单（`STORE_SALE`） | 不能 | 能 | 是 |
| 旧人工收款单（`MANUAL_OFFLINE`） | 不能 | 能 | 按原单归还 |
| 行业先付单（`LEGACY_FUNDED`，行业调用方） | 能 | 餐饮、到店服务的能 | 否（`StoreOrderGate#restoresCoreStock`） |
| 其余顾客自助单（`LEGACY_FUNDED`） | 能 | 不能 | — |

- 售后每次开单或重开都要先占住订单上的位子，占位的语句只认 `LEGACY_FUNDED`（`AfterSaleSlotMapper#occupy`）。零售门店单占不到，申请直接被拒，一行售后都不会写。
- 统一退款收哪些单由 `StoreOrderGate.REFUNDABLE` 定。
- 两条链都收的只有行业先付单，而它的库存本来就不由结算归还。

[TDD-柜台按商品退](TDD-柜台按商品退.md) §6 记的「会多还」是只看件数推出来的，没有看这道占位，按这里更正。

### 1.4 §19.4 的四个边角

下表是改之前的情况，四个都已修（§2.4、§2.5）。

| 边角 | 现状 |
|---|---|
| 离线补传的单 | 建单时明确不锁库存（货已拿走，收银机另向库存服务报「线下卖出」）。退款仍按卖出件数归还。库存在进销存服务上：服务找不到原单占用，报错，商城记一条「待人工」。库存在本地：凭空加出这几件 |
| 占预售额度的单 | 建单时现货不够，扣的是 `prd_sku.sold_count`，锁行标 `presale=1`；付清什么都不减。退完 `StockPortImpl#restore` 加到现货可售上，预售额度没有退回 |
| 卖出后启用分店库存 | 建单时从主体库存池扣，锁行门店号为空；退完按「现在有没有分店库存」选落点，加到分店那一行。池子少一件、分店多一件；分店没有这一行时哪里都没加 |
| 归还不看影响行数 | `StockPortImpl#restore` 丢掉 `restoreStock`、`restorePool` 的返回值。库存行被删或没设过时写 0 行，不报错、没日志 |

后三个是同一个根子：本地归还没有看这张单当初从哪里扣的。扣的地方记在 `prd_stock_lock`（门店号、是否预售、件数），归还没有读它。库存在进销存服务上时没有这三个问题：服务按原单占用回补，对不上就报错。

## §2 方案

### 2.1 契约变更

无。不动端点、库表、权限码、词条、配置项。

### 2.2 活动用量与退券：只补测试

`StoreOrderBenefitReturnConsumerTest` 加一条：退券第一次失败时异常要抛出去（发件箱据此重投），同一事件再来一次两样都退掉。

### 2.3 售后与统一退款：补一条流程测试，不加扣减代码

测试用会员买的零售门店单申请退货退款，断言被拒、一张售后单都没建；另用同样的数据、受理方式换成顾客自助下单作对照，断言能申请。以后有人放开零售门店单走售后，第一条会先红。

**不加扣减代码的理由**：没有任何一条路能产生要减的数据，写了只能靠伪造数据行来测。真放开的那天，该减的是两样：退款执行单里「要还库存」且「资源已收尾」的件数，加上 `stock_restored=1` 的售后行（§1.3 第一张表）。

### 2.4 离线补传的单：结算不归还

谁扣的谁还。这张单没有扣过核心库存，结算就不替它还，整单归还与按行归还都跳过。判断用结算服务里已有的 `offline(sub)`（`pay_scene`），与旁边「不打小票」同一个条件；两处归还共用一个 `restoresStock(sub)`。

- 件数照记：按行退仍把退了几件记到行上，只是不碰库存。
- 离线单里只有零售的会走到这里。餐饮整桌的离线单是把结帐建好的单标成离线，行业单本来就不归还。
- 货真的回到店里时，要在「线下卖出」那笔账上冲回：整笔退可以撤销那张线下卖出单（`POST /biz/store/{storeNo}/offline-sale/{docNo}/revoke`）；只退几件的，在库存服务上做一笔入库。
- **没做到的**：退款自动冲回「线下卖出」，见 §7。

### 2.5 另外三个边角：按原锁单归还

三个一起改，生产代码只动 `StockPortImpl`（库存在本地的实现）。接口早已把原锁单号传到，只是本地实现没有用；现在覆盖 `restoreSale(来源号, 原锁单号, 件数)`：

- 读 `prd_stock_lock` 里这张单已确认（`CONFIRMED`）的行，逐个 SKU 归还：
  - `presale=1`：退预售额度（`SkuSqlMapper#releasePresale`）；
  - 有门店号：加回那家店的库存行（`restoreStock`）；
  - 没有门店号：加回主体库存池（`restorePool`）。
- 没有恰好写到一行就抛错，并记一条错误日志，写明单号、SKU、门店、件数。结算服务接住，不回滚退款，记「待人工」。
- 这张单没有已确认的锁行（早期没锁过库存的单、锁已放掉的单）：不归还，记日志。没扣过就不还，与 2.4 同一条理由。
- 建单时同一个 SKU 合并成一行锁，所以每个 SKU 应当恰好对上一行；对不上，或要还的比扣的多，按抛错处理，不猜。

**抛错不能连累退款**：结算服务在退款事务里调归还，再接住异常。归还如果只是加入外层事务，抛错会把外层标成只能回滚，接住也没用，退款照样提交不了。所以 `restoreSale` 用保存点（`NESTED`，与 `lock` 相同）：一次归还里还了一半的一起撤回，外层退款照常提交。人工处理时按整笔归还来补，不用猜哪几件已经还了。

**不会重复还**，由调用方保证：

| 路径 | 归还什么 | 来源号 |
|---|---|---|
| 按行退（`closePlans` → `restoreLines`） | 本次刚从待办转成 `APPLIED` 的那几件；转过的不会再返回 | `SRF` + 退款执行号 |
| 按金额部分退 | 不归还 | — |
| 退完（`applyRefund`、旧现金整笔退 `refundCash` → `restoreStock`） | 只在本次转成已退款时，还「卖出减去已按行退」的件数 | `SRF` + 门店订单号 |

退完之后才补记上的按行退（`restoreLines=false`）不再还。归还失败的那几件同样算还过，后面不会自动补，由人工处理。

**不用现成的 `OriginalStockRestoreService`**：它按原锁行归还，规则正好对，但要写 `prd_stock_restore` 逐次登记。这张表在门店交易库的目标结构里没有，已定随库存收口退役；用了它，新库上的柜台退款会一件都还不回去。

**没动的**：两个参数的 `restore(来源号, 件数)` 仍按现在的库存设置选落点，走它的是没有冻结来源的线上单售后退货，不在本任务内，见 §7。

### 2.6 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-core/…/trade/service/impl/StoreOrderSettlementServiceImpl.java` | 离线补传的单不归还库存 |
| 修改 | `backend/shop-core/src/test/…/trade/service/impl/StoreOrderBenefitReturnConsumerTest.java` | 失败后重投能补上 |
| 新增 | `backend/shop-app/src/test/…/scenario/CounterOrderAfterSaleFlowTest.java` | 零售门店单开不了售后单；顾客自助单对照 |
| 修改 | `backend/shop-core/…/product/port/StockPortImpl.java` | 覆盖 `restoreSale`，按原锁单归还（§2.5） |
| 修改 | `backend/shop-base/…/spi/product/StockPort.java` | 只改 `restoreSale` 的注释 |
| 修改 | `backend/shop-app/src/test/…/trade/StoreOrderRefundStockMysqlTest.java` | 离线补传；三个边角；没扣过的单 |
| 修改 | `backend/shop-app/src/test/…/trade/StoreOrderRefundRemoteStockMysqlTest.java` | 离线补传不向进销存要回补 |

### 2.7 计划

1. 未改动的代码上跑相关测试，留基线。
2. 写测试；离线补传两条先红。
3. 改结算服务，转绿。
4. 与基线逐条对比，回填 §5、§6。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `StoreOrderBenefitReturnConsumerTest`（会员营销第三批已有的几条） | 通过 |
| AC2 | `StoreOrderBenefitReturnConsumerTest#failureIsRedeliveredAndMadeUp`（新） | 通过；没改代码就是绿的，说明补做本来就有 |
| AC3 | `CounterOrderAfterSaleFlowTest#counterOrderCannotOpenAnAfterSale`、`#selfServiceOrderCan`（新） | 通过；同上 |
| AC4 | `StoreOrderRefundStockMysqlTest#offlineImportedOrderNeverTookStockSoRefundsGiveNoneBack`（库存在本地，新） | 改前红：退 1 件后库存从 10 变成 11；改后通过 |
| AC4 | `StoreOrderRefundRemoteStockMysqlTest#offlineImportedOrderAsksTheServiceForNothing`（库存在进销存，新） | 改前红：仍去要回补；改后通过 |
| AC5 | `StoreOrderRefundStockMysqlTest#presaleQuotaComesBackAsPresaleQuota` | 改前红：按行退 1 件后现货 1 变 2；改后通过，现货不变，预售已售 3→2→0 |
| AC6 | `StoreOrderRefundStockMysqlTest#stockSoldFromThePoolComesBackToThePoolAfterStoreStockIsOn` | 改前红：池子停在 8；改后通过，池子 8→9→10，分店一直是 5 |
| AC7 | `StoreOrderRefundStockMysqlTest#restoringToAMissingStockRowWarnsAndKeepsTheRefund` | 改前红：没有告警，另一件单独还了；改后通过：退款成功，记「待人工」，另一件一起撤回 |
| AC7 | `StoreOrderRefundStockMysqlTest#orderThatNeverTookStockGivesNoneBack`（补的边界：没有锁行的单） | 改前红：凭空多出 2 件；改后通过：不归还，只记日志 |

AC1–AC4 那次与基线对比：同一组 29 个测试类，先在未改动的 `70771fc1c` 上跑，改后再跑，另加新增的 `CounterOrderAfterSaleFlowTest`。`shop-app` 297 条变 304 条，`shop-core` 多 1 条。失败仍是 11 条，名单与原因逐条相同，都是存量红：`ArchitectureTest` 2、`CoreIndustryNeutralTest` 1、`MerchantP0Test` 1、`FoodPaidOrderRefundTest` 6、`StoreOrderSplitCollectionTest` 1。行业用例 `IndustryServiceOrderMysqlTest` 19 条、`StoreOrderMysqlTest` 126 条全过，MySQL 用例都真跑了，没有跳过。

AC5–AC7 这次与基线对比：同一组 45 个测试类，先在未改动的 `9e1d04ce6` 上跑，改后再跑。370 条变 371 条（三条「现状」换成四条），通过 314 变 315，跳过都是 45（都不是本文的用例）。失败都是 11 条，名单逐条相同：`ArchitectureTest` 2、行业无关守卫 `industryWordsOnlyShrink` 1、`FoodPaidOrderRefundTest` 6、`StoreOrderSplitCollectionTest` 1、`StoreOrderMysqlTest#od3MoneySummaryMatchesThePaymentRecords` 1。

`StoreOrderRefundStockMysqlTest` 这次打开了事务注解：没有它，`restoreSale` 抛错会不会连累退款事务测不出来。

## §6 对账二 · 设计 → 实现

与 §2.6 逐行对得上。AC1–AC4 那次生产代码只改了 `StoreOrderSettlementServiceImpl` 一个文件：加一个私有方法 `restoresStock(sub)`，按行归还与整单归还都改用它。`StoreOrderGate`、`ServiceLineRefunds` 没动，行业单的判断照旧。

另外改了两份文档：`TDD-柜台按商品退.md` §6 遗留里「会多还」一条划掉，`docs/technical/README.md` 登记本文。

AC5–AC7 这次生产代码只改了 `StockPortImpl`（覆盖 `restoreSale`，加私有方法 `restoreBalance`），`StockPort` 只改注释。没有动接口、库表、错误码，没有加迁移。结算服务没改。

**偏差说明**

- §2.5 原来写「同一个 SKU 分两行扣的，按行号先后还」。实际做成对不上唯一一行就转人工：现有代码不会产生两行，而没有逐次登记时，分几次退就算不出前一次还了哪一行。
- AC3 的测试写的时候以为柜台单能开售后、只是钱退不成；跑出来是申请就被拒。§1.3 按实际改写，测试改成直接验证那道占位。
- `CounterOrderAfterSaleFlowTest` 用自己的内存库，并去掉 `ck_counter_sub_party`：旧迁移链建的库不许柜台单带会员号，正式交易库没有这一条。

## §7 要别的服务或用户定的

1. **线上单售后退货的归还落点**：没有冻结来源的普通线上单，退货入库走两个参数的 `restore`，仍有 §1.4 后三个同样的问题（占预售的加到现货、换过库存设置的还错地方、写不到行不报）。本次只修柜台与门店单，要不要一起改由商品域定。
2. **离线单退款自动冲回「线下卖出」**：收银机报线下卖出时已经带了订单号（Pocket `StockDeductRequest.orderNo`），商城的 `BizOfflineSaleController.SaleReq` 没有收，进销存的线下卖出单也没有这一列。要商城与进销存一起做：把订单号传下去、记住，退款时按订单号和件数冲回。做之前由店里人工冲。
3. **会员对柜台单申请售后时的提示**：现在回的是 `10409`（冲突），与「已有一张进行中的售后」同一个码，看不出是这类单不支持。要不要在申请前就拒、换一句明白的话，由产品定；本次不改对外行为。

## §8 没有验证的

- 真实的券服务：退券失败与补做只用替身测过。
- 进销存联调：远端库存用 `StockPort` 替身，断言「没有去要回补」，没有对真实的进销存服务跑过。
- 发件箱真实等待约 72 分钟后转失败的全过程，没有跑，只测了「失败会抛出、再投一次补上」。
- 商品与交易绑到两个不同数据源的部署没有测。部署约定两者必须同名同库（`ModuleDataSources#PRODUCT`），归还的保存点也靠这一条。
- 归还时两单并发改同一行库存，没有专门测；写法是单条加数，与原来相同。
