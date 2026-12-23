# TDD-退款后归还补全

状态：已实现（12-23，未部署）。AC1–AC7 已合入本地 v2；AC8–AC10（§2.8 线上单售后的归还）已实现，待合入
关联：[零售-任务清单](零售-任务清单.md) §25 G26、§19.4；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md) 差距 D32；[TDD-柜台按商品退](TDD-柜台按商品退.md) §6 遗留；[TDD-会员营销通用能力-第三批](TDD-会员营销通用能力-第三批.md)
创建：2026-12-22 · 最后更新：2026-12-23

退款之后，活动名额、券、库存都要回到该回的地方，不能少还，也不能多还。§1–§2.7 逐件重核柜台单的四件事（G26）：哪些已经做好，哪些现在修，哪些只写方案；§2.8 是线上单售后的库存归还。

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
| AC8 | 线上单售后的库存从哪扣的还到哪（预售额度、主体池、门店行、合并付款里的哪张商家订单） | 部分成立：主路径落点原本是对的，但依赖门店交易库里没有的登记表，在新库上一件都还不回去；合并付款会还到别家 | `StockPortImpl#restoreOriginal`，与门店单共用一份规则，§2.8 |
| AC9 | 线上单库存还不回去时，退款照常到账，看得到、能补 | 主路径基本成立；积分单不成立（整笔退款收不了尾） | 退款单「待恢复」与恢复任务；积分单 §2.8 |
| AC10 | 同一张售后只还一次 | 原来靠登记表；分库部署时登记与库存不在一个事务里 | 归还与「已收尾」标记同一个事务，§2.8 |

**孤立项**：无。

## §1 现状

### 1.1 活动用量

| | 取消 | 整单退完 |
|---|---|---|
| 入口 | `StoreOrderServiceImpl#cancel` | `StoreOrderSettlementServiceImpl#applyRefund`、`#refundCash` 发 `STORE_ORDER_REFUNDED`（`full=true`） |
| 归还 | 取消的交易事务提交之后 `OrderBenefitPort#releaseActivities`（12-23 起） | `StoreOrderBenefitReturnConsumer` 收到事件后 `OrderBenefitPort#release` |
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

**线上单**：12-23 改成与这里同一份规则，按现在的库存设置选落点的两个参数的 `restore(来源号, 件数)` 已删除，见 §2.8。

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

### 2.8 线上单售后退货的归还（AC8–AC10，12-23）

#### 重核：哪条路走哪个归还

§7 第 1 条原来写「普通线上单的退货入库走两个参数的 `restore`」，按代码核对，只对历史积分单成立。

| 情形 | 归还走哪 | 有没有原锁单号 |
|---|---|---|
| 未发货退款（售后同意） | `BasicRefundExecutionServiceImpl#recoverSuccessful` → `RefundResourceServiceImpl#recover` → `StockPort#restoreOriginal` | 有：执行单的 `order_no` 就是合并付款单号，也就是下单时的锁定单号 |
| 退货退款（确认收到寄回，且同意重新入库） | 同上；要不要还在 `RefundPreparationServiceImpl#frozen` 建执行单时就定下，存在 `restoreStock` | 同上 |
| 已发货的仅退款 | 不归还（货没有回来） | — |
| 用了积分的单（旧收尾流程） | `AfterSaleServiceImpl#finishPointsRefund` → `restoreStockIfReturned` → 三个参数的 `restore` → `OriginalStockReturnPortImpl`；没有冻结来源、也没有原锁记录的才落到两个参数的 `restore` | 有：售后单的 `pay_group_no` |
| 用了积分的单（新收尾流程） | `PointsRefundResourceServiceImpl#recover` → `restoreOriginal` | 有 |
| 旧人工收款单 | `StoreOrderSettlementServiceImpl#restoreHistoricalManual` → 三个参数的 `restore`，一定有冻结来源 | 有 |
| 整单取消、逾期关单 | `StockPort#release`，放的是还没扣的锁 | 有。另一条路，不受影响 |

所以原锁单号一直都有，不用另外传。

#### 重核：三个问题属不属实

| 问题 | 普通线上单（主路径） | 历史积分单（两个参数的 `restore`） |
|---|---|---|
| 占预售额度的，加到现货 | 落点原本是对的（按锁行还） | 属实 |
| 卖出后才启用分店库存，还错地方 | 落点原本是对的 | 属实 |
| 写不到行，没人知道 | 会抛错并停在「待恢复」；但分库部署时会变成假成功，见下表第 2 行 | 属实 |

主路径的规则是对的，毛病在它靠旧登记表 `prd_stock_restore` 防重复。重核时另外看到四处：

| # | 问题 | 后果 |
|---|---|---|
| 1 | 门店交易库的目标结构没有 `prd_stock_restore`（随库存收口退役） | 新库上普通线上单的售后归还每次都报错：钱退了，库存一件都不回来，退款单一直是「待恢复」，买家也开不了同一单的下一笔售后 |
| 2 | 登记表的 Mapper 绑在主库的旧数据源，库存在交易库 | 两边分库时，登记先提交、库存没写成；恢复任务再来，登记显示「还过了」，退款单变成「已收尾」，库存其实没还 |
| 3 | 找原锁行时只看 SKU 与门店，不看是哪张商家订单 | 一次合并付款里两张商家订单有同一个 SKU、一张占预售一张扣现货时，会还到另一张那里 |
| 4 | 积分单：没有冻结来源、但有原锁记录的，直接报「依赖不可用」 | 现在的单下单时都有原锁记录，所以积分单退货时整笔退款收不了尾，反复重试 |

#### 改法

**规则只有一份**，在 `StockPortImpl#putBack`，门店单（`restoreSale`）、线上单（`restoreOriginal`）、本地的收货入库（`receiveReturn`）共用：

1. 用锁定单号取已实扣（`CONFIRMED`）的锁行；线上单再按商家订单号收窄。锁行上没记商家订单号的旧数据也算。
2. 同一个 SKU 的几行（正价与赠品）先合并件数。
3. 要还的等于当初扣的：每行锁还到各自那一处。
4. 只还一部分：这几行都从同一处扣的才还；来源不同就分不清该还哪一处，不猜。
5. 要还的比扣的多、没有锁行、没有恰好写到一行：记错误日志并抛 `CONFLICT`，这一次归还整个撤回（保存点）。

门店单只有一处不同：没有锁行说明没扣过，不归还，也不算失败（§2.5）。

`StockPort#restoreOriginal` 加了一个带商家订单号的重载。库存在进销存服务上时它转到原来的方法，发给服务的内容不变：服务按原单认行，多带一个号会改变服务那边判断「同一个请求」的依据。

**不再写登记表**，防重复改由调用方的一个事务保证：

| 调用方 | 归还与什么放在同一个事务 | 已经还过时 |
|---|---|---|
| 普通线上单 `RefundResourceServiceImpl` | 退款执行单的「已收尾」（`RefundExecutionStore#settleResources`） | 标记记不上，归还一起撤回。已收尾的不会再被改回「待恢复」 |
| 积分单（新流程）`PointsRefundResourceServiceImpl` | 归还义务行的「已完成」 | 同上 |
| 积分单（旧流程）`AfterSaleServiceImpl` | `ord_after_sale.stock_restored` | 先锁售后单，标记为 1 就不再还 |

退了几件的上限由交易侧守：`ord_item.refunded_qty` 在商家订单的行锁下累加，不会超过买的件数，每张售后只还自己那几件。

**还不回去时**：

- 普通线上单：退款照常到账。退款执行单停在 `resourceStatus=PENDING`，运营端售后详情的 `refundExecution.resourceStatus`、`resourceErrorCode` 看得到。`RefundRetryJob` 约每 2 分钟再试一次，把库存行补好就会自动还上，不用手工改数。错误日志写明单号、SKU、件数、原锁行。这就是现成的「待人工」，没有新建表。
- 积分单（旧流程）：退款照常完成，`stock_restored` 保持 0，记错误日志「待人工」。补的方法是现成的 `AfterSaleService#reconcileReturnedStock`，但还没有任务或页面调用它，见 §7。数据库死锁、断连不算「还不回去」，照旧整笔回滚重跑。

#### 线上单特有的情形

| 情形 | 结论 |
|---|---|
| 一次付款拆成几张商家订单 | 锁行挂在同一个锁定单号下。改后按商家订单号取自己的行 |
| 同一 SKU 几行 | 购物车按 SKU 合并；赠品是另一行订单行，锁行里合并成一行。改后先合并件数再对 |
| 分几次部分退 | 每张售后还自己那几件；上一张「待恢复」时开不了下一张（原有规则，没动） |
| 用别的方式还过一次 | 线上单走不了统一退款（§1.3），取消只发生在付款前。同一张售后由上面的标记保证只还一次 |

#### 顺带处理

- `OriginalStockRestoreService` 只剩旧人工收款单在用，仍写登记表。这类单退役时连表一起删。
- `OriginalStockReturnPortImpl` 只认有冻结来源的单，没有的直接报不可用。
- 沙箱演示单（`SandboxSkuSettlement`）核对退款时不再查登记表。

#### 模块

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-base/…/spi/product/StockPort.java` | 加带商家订单号的 `restoreOriginal`；删两个参数的 `restore`；`restoreSale` 改为必须实现 |
| 修改 | `backend/shop-core/…/product/port/StockPortImpl.java` | 归还规则合成一份 |
| 修改 | `backend/shop-core/…/product/service/OriginalStockRestoreService.java` 与实现 | 只留旧人工收款单用的那个 |
| 修改 | `backend/shop-core/…/trade/order/refund/service/RefundExecutionStore.java` | `settleResources`；已收尾的不再改回 |
| 修改 | `backend/shop-core/…/trade/order/refund/service/impl/RefundResourceServiceImpl.java`、`PointsRefundResourceServiceImpl.java` | 归还与标记同一个事务 |
| 修改 | `backend/shop-core/…/trade/service/impl/AfterSaleServiceImpl.java` | 积分单按原锁行归还；还不回去不拦退款 |
| 修改 | `backend/shop-core/…/trade/mapper/HistoricalManualReceiptMapper.java` | 删掉不再用的查询 |
| 修改 | `backend/shop-gateway/…/invbridge/port/OriginalStockReturnPortImpl.java`、`RemoteInventoryStockPort.java`、`…/payclient/impl/SandboxSkuSettlement.java` | 见上 |
| 新增 | `backend/shop-app/src/test/…/scenario/OnlineAfterSaleStockFlowTest.java`、`…/trade/OnlineReturnStockMysqlTest.java`，`backend/shop-core/src/test/…/trade/PointsRefundStockFailureTest.java` | 见 §5 |

契约没有变：端点、库表、错误码、权限码、词条、配置项都没动。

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
| AC8 | `OnlineAfterSaleStockFlowTest#unshippedRefundGivesBackOnce`、`#presaleReturnGivesBackTheQuota`、`#returnGoesBackToThePoolItCameFrom`（从下单到退款到账走真实接口，库里没有登记表） | 改前红：退款到账，归还一直是「待恢复」；改后通过 |
| AC8 | `OnlineReturnStockMysqlTest`：两张商家订单同 SKU、几行合并、分次退、来源不同只退一部分（MySQL） | 通过（用的是新加的重载，改前没有） |
| AC9 | `OnlineAfterSaleStockFlowTest#missingRowKeepsTheRefundAndStaysVisibleUntilRepaired` | 改前红；改后通过：退款到账、「待恢复」，补回库存行后自动还上 |
| AC9 | `OnlineReturnStockMysqlTest#whatCannotBeGivenBackThrowsAndLeavesNothingBehind`、`#theReturnFollowsTheCallersTransactionButItsFailureDoesNotSinkIt` | 通过 |
| AC9 | `PointsRefundStockFailureTest`：积分单还不回去时退款照常完成、之后能补一次；数据库死锁仍整笔回滚（替身） | 通过 |
| AC10 | `OnlineAfterSaleStockFlowTest`：重复恢复、两个线程同时恢复、标记没记上 | 通过：都只还一次 |

AC1–AC4 那次与基线对比：同一组 29 个测试类，先在未改动的 `70771fc1c` 上跑，改后再跑，另加新增的 `CounterOrderAfterSaleFlowTest`。`shop-app` 297 条变 304 条，`shop-core` 多 1 条。失败仍是 11 条，名单与原因逐条相同，都是存量红：`ArchitectureTest` 2、`CoreIndustryNeutralTest` 1、`MerchantP0Test` 1、`FoodPaidOrderRefundTest` 6、`StoreOrderSplitCollectionTest` 1。行业用例 `IndustryServiceOrderMysqlTest` 19 条、`StoreOrderMysqlTest` 126 条全过，MySQL 用例都真跑了，没有跳过。

AC5–AC7 这次与基线对比：同一组 45 个测试类，先在未改动的 `9e1d04ce6` 上跑，改后再跑。370 条变 371 条（三条「现状」换成四条），通过 314 变 315，跳过都是 45（都不是本文的用例）。失败都是 11 条，名单逐条相同：`ArchitectureTest` 2、行业无关守卫 `industryWordsOnlyShrink` 1、`FoodPaidOrderRefundTest` 6、`StoreOrderSplitCollectionTest` 1、`StoreOrderMysqlTest#od3MoneySummaryMatchesThePaymentRecords` 1。

AC8–AC10 这次与基线对比：名字含 AfterSale、Stock、Refund、StoreOrder、Points 的测试类，加两个架构守卫与受影响的几个类。先在未改动的 `48afd97bd` 上跑，改后再跑，共 624 条、跳过 7。失败 13 条，其中 12 条改前就红：`ArchitectureTest` 2、`FoodPaidOrderRefundTest` 6、`StoreOrderSplitCollectionTest` 1、`LineRefundDataFlowTest` 1、`PhaseOneOrderEndToEndFlowTest` 1、`RetailStatusLiteralGuardTest` 1。另一条 `StoreOrderMysqlTest#terminalRefundSucceededByQueryIsBookedOnceWhetherTheQueryOrThePushComesFirst` 改前是绿的：它断言回查只处理 1 条，而回查扫的是整个测试库里到期的行，机器慢时别的用例留下的行也会到期；同一份代码单独重跑 `StoreOrderMysqlTest`，126 条全过。另补跑 `MemberOrderEventFlowTest`、`ProductDatabaseIsolationTest` 共 8 条，红 1 条，改前就红、违规名单相同。没有新增红。

AC5–AC7 时 `StoreOrderRefundStockMysqlTest` 打开了事务注解：没有它，`restoreSale` 抛错会不会连累退款事务测不出来。

## §6 对账二 · 设计 → 实现

与 §2.6 逐行对得上。AC1–AC4 那次生产代码只改了 `StoreOrderSettlementServiceImpl` 一个文件：加一个私有方法 `restoresStock(sub)`，按行归还与整单归还都改用它。`StoreOrderGate`、`ServiceLineRefunds` 没动，行业单的判断照旧。

另外改了两份文档：`TDD-柜台按商品退.md` §6 遗留里「会多还」一条划掉，`docs/technical/README.md` 登记本文。

AC5–AC7 这次生产代码只改了 `StockPortImpl`（覆盖 `restoreSale`，加私有方法 `restoreBalance`），`StockPort` 只改注释。没有动接口、库表、错误码，没有加迁移。结算服务没改。

AC8–AC10 这次与 §2.8 的模块表对得上。没有动端点、库表、错误码，没有加迁移。文档另改了两份生成物：`docs/technical/README.md` 的登记行、`旧库调用清单.md`（`HistoricalManualReceiptMapper` 少查一张表）。

**偏差说明**

- §2.5 原来写「同一个 SKU 分两行扣的，按行号先后还」。实际做成对不上唯一一行就转人工：现有代码不会产生两行，而没有逐次登记时，分几次退就算不出前一次还了哪一行。
- AC3 的测试写的时候以为柜台单能开售后、只是钱退不成；跑出来是申请就被拒。§1.3 按实际改写，测试改成直接验证那道占位。
- `CounterOrderAfterSaleFlowTest` 用自己的内存库，并去掉 `ck_counter_sub_party`：旧迁移链建的库不许柜台单带会员号，正式交易库没有这一条。

## §7 要别的服务或用户定的

1. ~~**线上单售后退货的归还落点**~~：12-23 已重核并修好，见 §2.8。留下三件：
   - **积分单补库存没有入口**：`reconcileReturnedStock` 没有任何任务或页面调用。积分现在是关着的（`shop.features.points: false`），重新打开前要把它接进退款恢复任务。
   - **交付时才扣库存的单（库存生命周期 v2）确认收货时，库存还不回去会让收货一起失败**：本次没改这个先后。普通线上单还没启用 v2；启用前要定，是拦住收货让店里先修库存，还是先收货、库存转待恢复。
   - **旧人工收款单退役时删登记表**：`prd_stock_restore`、它的实体与 Mapper、`OriginalStockRestoreService` 一起删。
2. **离线单退款自动冲回「线下卖出」**：收银机报线下卖出时已经带了订单号（Pocket `StockDeductRequest.orderNo`），商城的 `BizOfflineSaleController.SaleReq` 没有收，进销存的线下卖出单也没有这一列。要商城与进销存一起做：把订单号传下去、记住，退款时按订单号和件数冲回。做之前由店里人工冲。
3. **会员对柜台单申请售后时的提示**：现在回的是 `10409`（冲突），与「已有一张进行中的售后」同一个码，看不出是这类单不支持。要不要在申请前就拒、换一句明白的话，由产品定；本次不改对外行为。

## §8 没有验证的

- 真实的券服务：退券失败与补做只用替身测过。
- 进销存联调：远端库存用 `StockPort` 替身，断言「没有去要回补」，没有对真实的进销存服务跑过。
- 发件箱真实等待约 72 分钟后转失败的全过程，没有跑，只测了「失败会抛出、再投一次补上」。
- 商品与交易绑到两个不同数据源的部署没有测。部署约定两者必须同名同库（`ModuleDataSources#PRODUCT`），归还的保存点也靠这一条。
- 归还时两单并发改同一行库存，没有专门测；写法是单条加数，与原来相同。
- 线上单的流程测试里，收款方（原支付凭证、分账撤回、渠道退款）用替身，没有对真实的 near-pay 跑过；流程测试用内存库，MySQL 上只测了归还这一步。
- 积分单只用替身测了收尾这一步；积分的表不在门店交易库，积分现在也是关着的。积分单新流程（`PointsRefundResourceServiceImpl`）的「归还与标记同一个事务」没有单独的测试。
- 升级时已经停在「待恢复」的旧退款，恢复任务会自动补还。旧库上如果恰好有「登记已写、库存已还、标记没记上」的行，会多还一次；这个空档只在两次提交之间，上线前可以查一遍：退款单仍是「待恢复」、而 `prd_stock_restore` 里已有它的来源号。
- 沙箱演示单（`SandboxSkuSettlement`）仓库里没有测试，这次只改了查询与调用参数，没有跑过。
