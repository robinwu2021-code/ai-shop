# TDD-进销存为准时线上额度拦单

状态：已实现（分支 `claude/retail-c9-stock-owner-58872e`，未合入、未部署）；预售不在本次范围，待定
关联需求：[零售-任务清单](零售-任务清单.md) G08 的后续（用户 2026-12-23 定立项修）；规则出处 [TDD-商品纳入进销存开关](design/TDD-商品纳入进销存开关.md) §4、§8
创建：2026-12-23 · 最后更新：2026-12-23

门店可以定「线上放多少货」：全部、保留线下几件、按比例、封顶、手动给个数。库存以进销存服务为准时，这个数只用来显示，下单不看它。改成线上单锁货时先占这个数，不够就拒；柜台单不受它限制。

## 验收标准

都以 `stock-authority=INVENTORY`、写回开关打开、门店开了库存同步为前提。

- AC1：Given 线上放 4 件、实物 10 件 When 线上单买 5 件 Then 拒绝，不向进销存服务占货。
- AC2：Given 线上放 4 件 When 一单买 3 件、下一单买 2 件 Then 第二单拒绝；第一单付清后剩 1 件。
- AC3：Given 占了额度的单没付款就取消 Then 额度还回去，重复取消只还一次。
- AC4：Given 线上放 4 件、实物 10 件 When 柜台卖 9 件 Then 照卖，不占线上额度。
- AC5：Given 额度够、进销存服务上货不够 When 下单 Then 占的额度一起退回；去掉赠品重试能成。
- AC6：Given 门店没开同步、商品不归进销存管、或写回没打开 When 线上下单 Then 不受限，与现在相同。
- AC7：加购时能买几件，按「线上还剩」与「服务可用」里小的算。

不做：预售（§2.5）；不改库表、不加对外接口与权限码；不改以平台库存为准时的行为；不改进销存服务。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1、AC2、AC5 | `StockPort#lockOnline`，`RemoteInventoryStockPort` 实现；占用在 `StockSyncServiceImpl#holdOnline` |
| AC2、AC3 | `RemoteInventoryStockPort#confirm`、`#release` 同时调门店交易库那一侧 |
| AC4 | 柜台单仍调 `StockPort#lock` |
| AC6 | `OnlineQuotaPortImpl#limits` |
| AC7 | `StockPort#sellableOnline`，购物车改调它 |

**孤立项**：没有。

## §1 现状

- 规则存在 `prd_sellable_rule`。进销存每次过账后，写回按规则算出线上可卖，写进门店交易库的 `prd_store_sku`。买家看到的就是这个数。
- 锁货只有 `RemoteInventoryStockPort#lock` 一条路，直接向服务预留，服务只看实物。线上放 4 件、实物 10 件，线上能卖出 10 件。
- 手动给的数更明显：写回对它只压不抬，卖掉几件也不会减，一直显示 4 件。
- 以平台库存为准时没有这个问题：显示和锁货用的是同一列。
- 影响面：`stock-authority=INVENTORY` 才会遇到。.81 现场 12-05 的发布记录写的是 `PLATFORM`；这次没有连现场核对。切换之前要先合入本项。

## §2 设计

### 2.1 只拦线上单

规则的本意是给到店顾客留货。如果柜台单也受限，「保留线下 5 件」就会变成柜台也卖不了这 5 件。所以要分开两种锁货：

| 谁 | 调哪个 | 看什么 |
|---|---|---|
| 线上下单（`OrderStockAllocator`） | `lockOnline` | 线上额度，再看服务上的实物 |
| 柜台、挂单、行业单（`StoreOrderServiceImpl`） | `lock` | 只看服务上的实物 |
| 购物车 | `sellableOnline` | 两者取小 |

`lockOnline`、`sellableOnline` 是默认方法，默认等同于原来的两个，以平台库存为准时行为不变。

### 2.2 占用记在哪

用门店交易库已有的 `prd_store_sku.locked_qty` 与 `prd_stock_lock`（`lock_type='SELLABLE'`），不加表。

| 时刻 | 线上额度 | 进销存服务 |
|---|---|---|
| 下单 | 锁定量加，记一行 `LOCKED` | 预留 |
| 取消、超时关单 | 锁定量减，行转 `RELEASED` | 释放 |
| 付清 | 可售与锁定量一起减，行转 `CONFIRMED` | 转分配或出库 |
| 付清后退款 | 不还 | 按原单归还 |

- 写回算的是「可售 = 目标 + 当下锁定量」，占用期间写回不会把锁定量算丢。
- 付清后退款不还额度，与限量一致：额度是「还许不许卖」，不是有没有货。全部、留货、比例、封顶这四种由写回按服务的可用数重算，只有手动给的数不会自己涨回来。
- 判断与占用在同一条 UPDATE 里，两张单抢最后一件只有一张成功。

### 2.3 事务

`lockOnline` 用保存点。服务上预留失败，占的额度退回到保存点，外层下单事务仍能提交，去掉赠品会用同一个单号再来一次。下单事务本身没提交成时，原有的补偿会调 `release`，两边一起放。

### 2.4 什么时候不拦

写回不维护的数是旧的，拿它拦单会误拒。下面几种不拦：写回开关没开；门店没开同步；商品不归进销存管；主体级库存而主体不止一家店；没给门店又有多家店。

开了同步的门店，如果进销存的事件一直没拉到，线上可卖会停在旧数，线上单按旧数拦。这时买家看到的也是这个数，两者一致。

### 2.5 预售为什么不在这次做

以进销存服务为准时，现货不够服务就拒单，不会用到预售额度。结果是**预售商品卖不出去，不会超卖**。

要接上，得让一张单里有几行不在服务上占货。而付款确认、发货、原单核对、退款归还都按「整张单的清单与服务上的预留一致」来核，少一行就会判为不一致。这是另一个量级的改动，还要先定一件事：预售的货到了，是先入库再出库，还是直接发走不进库存。

### 2.6 模块设计

| 动作 | 路径（`backend/` 下） |
|---|---|
| 修改 | `shop-base/…/spi/product/StockPort.java`、`OnlineQuotaPort.java` |
| 修改 | `shop-core/…/product/service/StockSyncService.java` 与实现、`product/policy/StockLockStates.java` |
| 修改 | `shop-core/…/trade/order/service/create/OrderStockAllocator.java`、`OrderPersister.java`，`trade/service/impl/CartServiceImpl.java` |
| 修改 | `shop-gateway/…/invbridge/port/RemoteInventoryStockPort.java`、`OnlineQuotaPortImpl.java` |
| 新增 | 测试 `OnlineLimitRemoteStockTest` |

## §5 对账二 · 设计 → 实现

| AC | 测试（`OnlineLimitRemoteStockTest`，门店交易库用内存库加真事务，进销存服务是替身） | 结果 |
|---|---|---|
| AC1 | `onlineOrderCannotExceedTheLimit` | 通过 |
| AC2 | `soldQuantityUsesUpTheLimit` | 通过 |
| AC3 | `cancellingGivesTheLimitBackOnce` | 通过 |
| AC4 | `counterOrdersIgnoreTheLimit` | 通过 |
| AC5 | `shortageAtTheServiceRollsTheHoldBack`、`partialShortageHoldsNothing` | 通过 |
| AC6 | `stockThatIsNotSyncedIsNotLimited`、`entityPoolIsLimitedOnlyForASingleStore` | 通过 |
| AC7 | `sellableOnlineIsTheSmallerOne` | 通过 |
| 平台库存为准时不变 | `platformStockKeepsAllOrNothingThroughTheOnlineEntry` | 通过 |

`StockPortImpl` 也要自己实现 `lockOnline` 并标保存点：用接口的默认方法会在类里直接调 `lock`，不经事务代理，赠品不够时半途占的数退不回来。最后一条用例守的就是它，修之前是红的。

一起跑的 20 个单元与约束测试类：18 个通过，共 87 条。`ArchitectureTest` 有两条、`ProductDatabaseIsolationTest` 有一条不通过，点名的类两次改动都没碰，明细见 [TDD-商品域对数量只读](TDD-商品域对数量只读.md) §5.1。

没有跑：

- 全量 Spring 的测试。其中 `InventoryRemoteStockAuthorityAssemblyTest` 验证以进销存为准时应用起得来，新加的注入只有它能证明；`OrderCreateStockFallbackFlowTest`、`CartStockGuardFlowTest` 走的是改过的下单与加购入口。
- 真 MySQL 的测试、两张单真正并发抢最后一件。
- 连真的进销存服务。

已知的边界：美业 H5 预约建的单走门店订单，不受线上额度限制，与改之前一样。
