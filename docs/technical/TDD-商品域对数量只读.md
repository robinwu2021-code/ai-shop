# TDD-商品域对数量只读

状态：代码已实现（分支 `claude/retail-c9-stock-owner-58872e`，未合入、未部署）；三张表的迁移与删除只有方案，未执行
关联需求：[零售-任务清单](零售-任务清单.md) G08；出处 [泛零售-领域对象-商品域](泛零售-领域对象-商品域.md) 差距 D10、D11
创建：2026-12-23 · 最后更新：2026-12-23

门店库存的数量只由库存端口 `StockPort` 后面的实现写，商品域只读。四张 `prd_` 开头的库存表都归库存域：`prd_stock_lock` 留，另三张按 §2.5 的步骤退。库表、对外接口都不变。

## 验收标准

- AC1：Given 商家改库存或建品带初始库存 When 保存 Then 开库存与设数都经 `StockPort`，商品域代码不写数量列。
- AC2：Given 一家店还没有某 SKU 的库存 When 开库存 Then 从 0 开始；已设的门店价不变；已有的库存一个数都不动；取消过的旧行能复活。
- AC3：商品域、交易域、插件里再出现直接写数量列的代码，约束测试会红。
- AC4：Given 改 SKU 的预售额度或规格 When 整行更新 Then 语句里不带数量列。
- AC5：Given 库存以进销存服务为准 When 开门店库存 Then 照旧在门店交易库开那一行，与改之前相同。

不做：不改库表、不加迁移；不动限量与停售；不动锁库存、扣减、归还的规则；不删 `product.legacy` 的代码。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1、AC2 | 写入口归端口 | `StockPort#startStoreStock`，实现在 `StockPortImpl` |
| AC3 | 守住 | `StockQuantitySingleWriterTest` |
| AC4 | 整行更新不带数量 | 实体上三列 `updateStrategy = NEVER`，由 `gen-trade-entities.py` 生成 |
| AC5 | 两种权威都不变 | `RemoteInventoryStockPort#startStoreStock` 转给 `StockPortImpl` |
| D11 | 四张表的归属与去留 | §2.5，只写方案 |

**孤立项**：没有。

## §1 现状（以改之前的代码为准，2026-12-23 重核）

### 1.1 谁写数量

| 列 | 库存这一侧写 | 商品域直接写（本次改掉） |
|---|---|---|
| `prd_store_sku.sellable_qty`、`locked_qty` | `StockPortImpl`（锁、扣、放、还、设数）；`OriginalStockRestoreServiceImpl#post`（旧人工收款单归还）；`StockSyncServiceImpl#write`（进销存写回） | `StoreSkuWrites#startStoreStock`，由 `MerchantGoodsStoreServiceImpl#saveStoreStock`、`SkuStockSeeding#seedInitial`、`#ensureStoreRows` 调用；`MerchantGoodsStoreServiceImpl#saveStorePrice` 建价行时写 `locked_qty=0`；`StoreSkuSqlMapper#restoreCancelledPrice` 复活价行时写两列 |
| `prd_sku.sold_count` | `StockPortImpl` 与 `OriginalStockRestoreServiceImpl`，经 `SkuSqlMapper#lockPresale`、`#releasePresale` | `PlatformProductServiceImpl#setPresale`、`SpecLibraryServiceImpl#rewriteSnapshots` 整行更新时带上读到的值 |
| `prd_sales_quota.reserved_qty`、`consumed_qty` | 无 | `SaleRestrictionBook` 计数；`SaleRestrictionServiceImpl` 新建规则时写初值。不改，见 §2.4 |

- 交易域不直接写数量，都走 `StockPort`。餐饮、美业、零售、commerce 插件也没有。
- 差距 D10 举的例子不准：`saveStock`、`saveStoreStock` 设数早已走 `StockPort#setOnHand`（开了同步的店走 `OnlineQuotaPort#setOnlineQuota`）。绕过端口的是设数之前的「开库存」。
- `sold_count` 那两处平时不会盖掉新卖的件数：占用预售时会加版本号，整行更新撞上旧版本就不生效。但这靠每条写数量的 SQL 都记得加版本，不如从写法上就不带这一列。
- `backend/scripts/` 下两份迁数据的 SQL 是一次性离线脚本，不算。

### 1.2 谁读数量

| 用途 | 类 |
|---|---|
| 门店与主体可售 | `StoreStockReader`、`GoodsSkuStock`、`SkuSqlMapper#defaultBalances`、`#defaultAvailable`、`StoreSkuWrites#storeManaged` |
| 买家与商家看商品 | `GoodsServiceImpl`、`GoodsQueryPortImpl`、`MerchantShelfQueryServiceImpl`、`DishOfferQueryPortImpl`、`StoreSnapshotSqlMapper` |
| 运营与 AI | `PlatformProductServiceImpl`、`OpsGoodsListAssembler`、`OpsSkuController`、`AiGoodsServiceImpl`、`BizCrossStoreController` |
| 停用 SKU 前检查 | `SkuRetirementPreflight`、`SkuSqlMapper#retireUnencumbered` |
| 库存与同步 | `StockPortImpl#sellable`、`StockSyncServiceImpl#sellablesOf`、`InventoryProductPortImpl` |

读保留不动。

### 1.3 两种情形各走哪条路

![门店库存的数量由谁写](diagrams/stock-quantity-writers.svg)

| | 以平台库存为准（`PLATFORM`） | 以进销存服务为准（`INVENTORY`） |
|---|---|---|
| 端口实现 | `StockPortImpl` | `RemoteInventoryStockPort`（`@Primary`） |
| 锁、扣、放、还、设数 | 写门店交易库 | 写进销存服务 |
| 开门店库存 | 写门店交易库 | 也写门店交易库：商品页按店看库存、线上放多少货都认这一行 |
| 门店开了同步 | 进销存过账后由 `StockSyncServiceImpl` 写回可售 | 同左 |

### 1.4 四张表谁在用

| 表 | 所在库 | 写 | 读 |
|---|---|---|---|
| `prd_stock_lock` | 门店交易库 | `StockPortImpl`；`StockDispositionServiceImpl`（只改确认操作号）；`SaleRestrictionBook`（`QUOTA` 行） | 前面三个；`OriginalStockRestoreServiceImpl`、`SkuRetirementPreflight`、`InventoryProductPortImpl`、`SandboxSkuSettlement` |
| `prd_stock_restore` | 主库 | `OriginalStockRestoreServiceImpl` | 同左 |
| `prd_stock_sync_log` | 主库 | `StockSyncServiceImpl#write` | `StockSyncServiceImpl#done`，只用来防重 |
| `prd_store_stock_sync` | 主库 | `StockSyncServiceImpl#markAligned`、`#setEnabled`、`#ensure` | `StockSyncServiceImpl`、`StockSyncSweepJob`、`StockSyncAppService`；经服务读的还有 `OnlineQuotaPortImpl`、`StockReconcileService` |

`product.legacy` 的三个实体都还有代码在读写，**现在一个都不能直接删**。

## §2 设计

### 2.1 端口加一个方法

`StockPort#startStoreStock(entityNo, storeNo, skuNo)`：让这家店开始有这个 SKU 的库存，没有的从 0 开始，已有的不动。店号空串表示主体池。

已有的 `setOnHand` 不够用，原因有三：

- 它只改已有的行，不建。
- 改本店库存时，要先开出来，再判断这个数是「线上放多少」还是「实物多少」；前一种情况根本不调 `setOnHand`。
- 给其他已分店管的门店补行时，没有数可设。

接口上是默认方法，默认抛「不支持」，与该接口别的后加方法一致。市场由实现取部署配置，调用方不用传。

### 2.2 改接

| 原来 | 现在 |
|---|---|
| `StoreSkuWrites#startStoreStock` | 删除。`StoreSkuWrites` 只管建行与门店价 |
| `MerchantGoodsStoreServiceImpl#saveStoreStock`、`SkuStockSeeding` 两处、`StockSyncServiceImpl#insertStoreRow`、`StockPortImpl#setOnHand` 主体池缺行 | 都调 `startStoreStock` |
| `saveStorePrice` 写 `locked_qty=0` | 不写，用列默认值 0 |
| `restoreCancelledPrice` 写两列数量 | 不写。它的条件本来就要求可售为空、锁定为 0 |
| 整行更新带数量 | 三列标 `NEVER`，插入不受影响 |

对外行为不变，库里看得到的差别有两处：

- 新开的行多一条 UPDATE，`version` 从 1 开始，原来是 0。没有代码按初始版本判断。
- 整行更新的语句里不再有三个数量列。原来带的是读到的旧值，版本对得上时写回去也是同一个数，所以结果不变。

### 2.3 约束测试

`StockQuantitySingleWriterTest` 扫 `backend` 与 `backend-plugins` 的全部主代码：

1. 给三个数量列赋值的写法只准出现在 `SkuSqlMapper`、`StoreSkuSqlMapper`。
2. 这两个 Mapper 里写数量的语句，只准 `StockPortImpl`、`OriginalStockRestoreServiceImpl`、`StockSyncServiceImpl` 调。语句名从源码里认，新加的也算。
3. 实体上三列必须是 `NEVER`。

后两个类还在商品域的包里，但做的是库存的事。这一轮不挪包：并行会话正在改相邻代码，挪包只会制造冲突。

### 2.4 限量计数不是库存数量

判据是它回答哪个问题：「有没有货可给」是库存的数量，「还许不许卖」是销售规则的计数。

| 列 | 结论 | 理由 |
|---|---|---|
| `prd_sales_quota.reserved_qty`、`consumed_qty` | 销售规则的计数，**归商品域**，由 `SaleRestrictionBook` 写 | 不管库存的商品也能限量；按营业日重新计；进货、盘点不影响它；退款不还；进销存服务不知道也不需要知道 |
| `prd_sku.sold_count` | 库存的数量，**归库存域** | 现货不足时由 `StockPort#lock` 回落占用，决定这张单给不给得出货 |
| `prd_sku.presale_quota`、截单时间 | 规则，留在商品域 | 是店主定的上限，不随买卖变 |

与差距 D10 不一致：D10 把限量两列也列为「商品域不该写的数量」，应当去掉。

### 2.5 四张表的归属与去留

| 表 | 归谁 | 去留 | 与哪个概念是同一件事 |
|---|---|---|---|
| `prd_stock_lock` | 库存域 | **留** | 进销存服务的 `inv_reservation`：一张单占了多少。以进销存为准时实物占用在服务上，这张表只记线上额度与预售额度的占用 |
| `prd_stock_restore` | 库存域 | **删** | 进销存服务的 `inv_refund_restore`；在平台这一侧，「还没还过」已由退款单的状态表达 |
| `prd_stock_sync_log` | 库存域 | **并入** `prd_stock_sync_operation` 后删 | 与它记的是同一次写回 |
| `prd_store_stock_sync` | 库存域 | **暂留**，进销存服务有落点后迁走再删 | 「这家店以哪本账为准、什么时候对齐的」，是进销存的门店开账 |

`prd_sellable_rule` 留在商品域：它定的是「拿多少出来卖」，是规则。

下面的语句都没有执行，也没有写成迁移。执行前要备份并确认备份里有数据。

**`prd_stock_lock`**：不动。`QUOTA` 行是限量的占用，与库存占用同为「一张单对一个有上限的数占了多少」，按 `lock_type` 分开写。遗留：`StockPortImpl` 插入时没写 `lock_type` 与 `entity_no`，库里是空，与列注释不符。补写要同时补存量，列为单独一项：

```sql
UPDATE prd_stock_lock l
  JOIN prd_sku s ON s.sku_no = l.sku_no AND s.tenant_no = l.tenant_no
   SET l.lock_type = 'SELLABLE', l.entity_no = COALESCE(l.entity_no, s.entity_no)
 WHERE l.lock_type IS NULL AND l.restriction_no IS NULL;
```

**`prd_stock_restore`**：

1. `StoreOrderSettlementServiceImpl#restoreHistoricalManual` 在平台库存的情形下改调 `StockPort#restoreSale`，与别的门店单用同一条规则。它只在订单本次转成已退款时调一次，已退完的单不会再进来，所以不用搬旧登记。
2. 核对还有没有登记对不上的旧单，有就先人工处理。这两张表在不同的库，要各自查出来再对：

   ```sql
   -- 主库
   SELECT original_lock_id, SUM(qty) AS restored FROM prd_stock_restore WHERE deleted = 0 GROUP BY original_lock_id;
   -- 门店交易库：用上面的编号查，restored 不应大于 qty
   SELECT id, lock_no, sku_no, qty, status FROM prd_stock_lock WHERE id IN (/* 上面的编号 */);
   ```

3. 删 `OriginalStockRestoreService`、`OriginalStockRestoreServiceImpl`、`PrdStockRestore`、`StockRestoreMapper` 与 `StockPort#restoreOriginal` 里走它的那一支。
4. 新版本全部上线后，在主库执行 `DROP TABLE prd_stock_restore;`

**`prd_stock_sync_log`**：

1. 自动与手工写回都已先在 `prd_stock_sync_operation` 登记，结果 JSON 里有规则、可用数、写回前后的数。只有店主改线上额度（`InventoryWritebackService#quotaOne`）没登记，先让它也登记。
2. `StockSyncServiceImpl#write` 去掉登记与 `#done`，防重只认操作表。写回写的是目标数而不是增减量，中途失败后重做结果一样。
3. 旧明细不迁：它只用来防重，触发来源不会再重来。需要留档就随备份保存。
4. 删 `PrdStockSyncLog` 与它的 Mapper；新版本全部上线后，在主库执行 `DROP TABLE prd_stock_sync_log;`

**`prd_store_stock_sync`**：现在不能动，两个前提都不在本仓库这一轮里：

- 进销存服务要有门店开账的落点。看过它的迁移，只有 `inv_owner`、`inv_location`、`inv_business_profile` 这几张相近的表，没有「哪天对齐、谁对的、用什么方式」。
- 线上可售规则要在进销存服务那边算出来，写回才能整体退役。现在线上额度靠写回维护的那一列来拦（§5.2 第 1 条）。

前提具备后：

1. 从主库导出：

   ```sql
   SELECT store_no, entity_no, enabled, aligned_at, aligned_by, align_mode FROM prd_store_stock_sync WHERE deleted = 0;
   ```

2. 经进销存服务的接口写进它的门店开账，不直接写它的库。
3. 上面 §1.4 列的读取点改为问进销存服务。
4. 删 `PrdStoreStockSync` 与它的 Mapper，再在主库执行 `DROP TABLE prd_store_stock_sync;`

### 2.6 模块设计

| 动作 | 路径（`backend/` 下） |
|---|---|
| 修改 | `shop-base/…/spi/product/StockPort.java` |
| 修改 | `shop-core/…/product/port/StockPortImpl.java`、`mapper/StoreSkuSqlMapper.java` |
| 修改 | `shop-core/…/product/service/impl/` 下的 `StoreSkuWrites`、`MerchantGoodsStoreServiceImpl`、`SkuStockSeeding`、`StockSyncServiceImpl` |
| 修改 | `shop-gateway/…/invbridge/port/RemoteInventoryStockPort.java` |
| 修改 | `scripts/gen-trade-entities.py`，重新生成 `PrdSku`、`PrdStoreSku` |
| 修改 | `known-fully-qualified-refs.txt`：`StockSyncServiceImpl` 已清零，删行 |
| 新增 | 测试 `StartStoreStockTest`、`MerchantStockWritesTest`、`StockQuantitySingleWriterTest` |

## §5 对账二 · 设计 → 实现

### 5.1 跑过的

命令按任务约定：`mvn -o`，只跑纯单元测试与约束测试。`test-compile` 通过，全部测试代码能编译。

| AC | 测试 | 条数 | 结果 |
|---|---|---|---|
| AC1 | `MerchantStockWritesTest` | 5 | 通过 |
| AC2、AC4 | `StartStoreStockTest`（内存库） | 6 | 通过 |
| AC3、AC4 | `StockQuantitySingleWriterTest` | 3 | 通过 |
| AC5 | `RemoteInventoryStockPortTest` | 10 | 通过 |
| 回归 | `DishOfferQueryPortTest` 7、`ProductOwnershipWriteBarrierTest` 4、`SkuIdentityKeepsOtherColumnsTest` 2、`SaleRestrictionBookTest` 10、`SaleRestrictionCallSiteTest` 4、`FulfillmentStockIssueConsumerTest` 9 | 36 | 通过 |
| 约束 | `ListPriceOrderSingleSourceTest` 2、`GoodsOnSaleSingleWriterTest` 1、`InventoryIntegrationBoundaryTest` 3 | 6 | 通过 |
| 约束 | `ArchitectureTest` | 35 | 2 条不通过、1 条跳过，见下 |
| 约束 | `ProductDatabaseIsolationTest` | 1 | 不通过，见下 |

不通过的三条，点名的类本次都没有改过：

- `ArchitectureTest#implsMustLiveInDedicatedPackage`：`SaleRestrictionBook` 与 `paybridge` 的三个类不在 `port` 包。
- `ArchitectureTest#serviceMustBeInterface`：`OnlinePaymentService` 是具体类。
- `ProductDatabaseIsolationTest`：评价的四个 Mapper 用到的 `rvw_*` 表不在 `07-n_member.sql`。

没有跑：带全量 Spring 上下文的场景测试；要真 MySQL 的测试（含改了构造参数的 `StoreOrderRefundRemoteStockMysqlTest`，以及守锁与归还的 `StoreOrderRefundStockMysqlTest`）；全量套件。应用没有真正启动过，新加的两处注入（`StockSyncServiceImpl`、`RemoteInventoryStockPort` 都要名为 `stockPortImpl` 的实现）只靠编译与读代码确认。

### 5.2 看到了、没有改的

1. 以进销存服务为准时，店主设的「线上放多少」只改本地那一列，锁货走服务，拦不住线上单。已另立一项修好：[TDD-进销存为准时线上额度拦单](TDD-进销存为准时线上额度拦单.md)。预售额度在那时是用不上（少卖），不是拦不住，也已接上：[TDD-进销存为准时预售先入库再出库](TDD-进销存为准时预售先入库再出库.md)。
2. `StockPortImpl#lock` 不写 `lock_type`、`entity_no`（§2.5）。
3. `PlatformProductServiceImpl#setPresale`、`SpecLibraryServiceImpl#rewriteSnapshots` 不看更新影响了几行：同时有人买预售，版本撞上，改动就丢了，也不报错。
4. `StockSyncServiceImpl` 同时管可售规则（商品域）与写回（库存域）；桥接包直接用 `product.legacy` 的 Mapper。
5. 后三张表在主库，库存在门店交易库，登记与改库存不在一个事务里。§2.5 做完后这个问题随表一起消失。

## §6 实现记录

提交 `109b650b6f`：

```
 backend/known-fully-qualified-refs.txt                                                   |   1 -
 backend/scripts/gen-trade-entities.py                                                    |   3 +
 backend/shop-app/src/test/java/ai/neargo/shop/arch/StockQuantitySingleWriterTest.java    | 131 ++++++++++++++++++++++++
 .../src/test/java/ai/neargo/shop/invbridge/port/RemoteInventoryStockPortTest.java        |  13 ++-
 .../src/test/java/ai/neargo/shop/trade/StoreOrderRefundRemoteStockMysqlTest.java         |   4 +-
 backend/shop-base/src/main/java/ai/neargo/shop/spi/product/StockPort.java                |  12 +++
 backend/shop-core/src/main/java/ai/neargo/shop/product/mapper/StoreSkuSqlMapper.java     |  12 ++-
 backend/shop-core/src/main/java/ai/neargo/shop/product/port/StockPortImpl.java           |  23 ++++-
 .../src/main/java/ai/neargo/shop/product/service/impl/MerchantGoodsStoreServiceImpl.java |   5 +-
 backend/shop-core/src/main/java/ai/neargo/shop/product/service/impl/SkuStockSeeding.java |  14 +--
 .../src/main/java/ai/neargo/shop/product/service/impl/StockSyncServiceImpl.java          |  18 ++--
 backend/shop-core/src/main/java/ai/neargo/shop/product/service/impl/StoreSkuWrites.java  |  24 +----
 backend/shop-core/src/test/java/ai/neargo/shop/product/DishOfferQueryPortTest.java       |   6 +-
 backend/shop-core/src/test/java/ai/neargo/shop/product/port/StartStoreStockTest.java     | 140 ++++++++++++++++++++++++++
 .../src/test/java/ai/neargo/shop/product/service/impl/MerchantStockWritesTest.java       | 127 +++++++++++++++++++++++
 .../src/main/java/ai/neargo/shop/invbridge/port/RemoteInventoryStockPort.java            |  16 ++-
 backend/shop-store-mybatis/src/main/java/ai/neargo/shop/store/entity/PrdSku.java         |   3 +-
 backend/shop-store-mybatis/src/main/java/ai/neargo/shop/store/entity/PrdStoreSku.java    |   8 +-
 docs/technical/README.md                                                                 |   3 +-
 docs/technical/TDD-商品域对数量只读.md                                                   | 235 +++++++++++++++++++++++++++++++++++++++++++
 docs/technical/diagrams/stock-quantity-writers.svg                                       |  31 ++++++
 21 files changed, 767 insertions(+), 62 deletions(-)
```
