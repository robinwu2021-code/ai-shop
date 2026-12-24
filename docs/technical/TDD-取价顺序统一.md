# TDD-取价顺序统一

状态：已实现，2026-12-23 已合入 v2，未部署；§7 第 5 条（柜台收银认目录内售价）已定，其余几条暂定要用户定
关联需求：`docs/technical/零售-任务清单.md` G17；出处 `泛零售-领域对象-商品域.md` 差距 D21、对象 GO-P18 的不变式 4
创建：2026-12-23 · 最后更新：2026-12-23

「某店某 SKU 标多少钱」有三层价、四个取价的端口，各自判先后。本篇把先后定成一条：**目录内售价 → 门店价 → SKU 默认价**，只写在 `SkuListPrices#pick` 一处，四个端口和宿主里其他读方都调它。

![某店某 SKU 标多少钱：取价顺序只在 SkuListPrices 一处](diagrams/list-price-order.svg)

## 验收标准

- AC1：Given 一个 SKU 三层都填了价 When 取价 Then 得目录内售价；When 去掉目录内售价 Then 得门店价；When 再去掉门店价 Then 得默认价。
- AC2：Given 同一家店、同一市场、没有限时特价的 SKU When 从四个端口分别取 Then 金额相同。
- AC3：Given 目录停用、还没生效、过了有效期、条目停售、已被新版本取代、限定了下单来源或履约方式、不是常规目录 When 取价 Then 不认这份目录里的价，往下一层看。
- AC4：Given 某一层填了 0 When 取价 Then 算有价，卖 0 元；Given 三层都没填 Then 是「没标价」，不是 0 元。
- AC5：取价顺序只有一处。别处再写一遍先后、再读门店价列或目录内售价表，由约束测试 `ListPriceOrderSingleSourceTest` 拦下。
- AC6：Given 目录内售价还没有人写（现在的情况） When 上线本篇 Then 所有调用方取到的价与原来一样。

不做：活动、券、税、费的先后（G30）；限量、停售、库存；库表、迁移、端点、权限码；插件代码；`DishOfferQueryPort` 改名（只在 §3 写清怎么并）；目录内售价怎么填。

## §0 对账一 · 需求 → 设计

| AC | 要求（一句话） | 落点 |
|---|---|---|
| AC1、AC4 | 一条顺序 | `SkuListPrices#pick` |
| AC2 | 四个端口共用 | `GoodsQueryPortImpl`、`CatalogPriceSourcePortImpl`、`DishOfferQueryPortImpl`；`ServiceProductFactsPortImpl` 经 `bookingSnapshot` |
| AC3 | 哪份目录算数 | `CatalogPriceSqlMapper#effective`、`SkuListPrices` 判日期 |
| AC5 | 守住 | `ListPriceOrderSingleSourceTest` |
| AC6 | 现在不改价 | §1 的核对 |

**孤立项**：没有。

## §1 现状与影响面

以下都是读代码得出的，没有查线上数据。

### 三层价

| 层 | 列 | 谁写 |
|---|---|---|
| 目录内售价 | `prd_catalog_item_sku.price` | 本篇写成时没有人写。12-23 起餐饮餐牌会写这张表（`StoreMenuPortImpl`），但取价读不到，原因两条、各自单独就够：菜单价的条目只挂在草稿行的版本号下，已发布行用发布修订号、下面没有条目，联不上；已发布的餐牌限定了来源与履约方式，取价只认两列都空的目录（任务清单 §47.4，读代码，没跑；没有测试守着） |
| 门店价 | `prd_store_sku.price` | 商家改门店价 |
| 默认价 | `prd_sku.price` | 建商品、改商品 |

所以目录内售价这一层现在恒为空，把它加进来不改变任何人取到的价（AC6）。如果有人直接往库里写过这张表，就不成立；上线前用 §5 的 SQL 核对。

### 四个端口原来各自的顺序

| 端口 | 原来怎么取 | 都没有时 | 谁在调 |
|---|---|---|---|
| `GoodsQueryPort#storePrices` | 只有门店价 | 不出现 | 宿主 `ChainDispatchServiceImpl`（数单独定过价的 SKU）；原来还有 `DishOfferQueryPortImpl` |
| `CatalogPriceSourcePort#capture` | 门店价 → 默认价 | 报 `UNAVAILABLE` | 餐饮 `MenuCatalogPriceServiceImpl`；远程实现 `CoreCatalogPriceSourcePortImpl`；`shop-retail-commerce` 的 `RetailCatalogSourcePortImpl`。同一端口的归属、市场查询还有餐饮、`shop-commerce-integration` 和宿主在用，与价无关 |
| `ServiceProductFactsPort` | 经 `bookingSnapshot`：门店价 → 默认价，再叠预约可用的限时特价 | 给 0 | 美业 `StorePrices`、`ServiceDefinitionServiceImpl`；远程实现 `RemoteServiceProductFactsPort`；宿主 `ServiceCatalogFactsPortImpl` |
| `DishOfferQueryPort` | 经 `snapshot`：门店价 → 默认价，再叠限时特价 | 报 `UNAVAILABLE` | 餐饮 `CatalogServiceImpl`、`DiningPricingFactsServiceImpl`、`FoodAutoConfiguration` 两处；远程实现 `CoreDishOfferQueryPortImpl` |

门店价先于默认价，四个口本来就一致；不一致的是没有一个口看目录内售价，以及这条先后写了很多遍。除了端口，宿主里还有四处自己判：`GoodsServiceImpl`（买家列表、详情、询价）、`BizRegisterController`（收银列表）、`SkuCodeLookupPortImpl`（按码找商品）、`StoreSnapshotSqlMapper`（离线快照，写在 SQL 的 `COALESCE` 里）。只改端口会让收银列表与下单价对不上，所以一并改接。

### 同一个 SKU，四个口还会在哪些情况下不同

都不是先后造成的，本篇不改，列在这里免得以后被当成新问题：

| 情况 | 各口的结果 |
|---|---|
| 市场 | `CatalogPriceSourcePort` 用主体自己的市场；其余三个用部署的默认市场。主体不在默认市场时，会取到不同市场的价 |
| 有限时特价 | `ServiceProductFactsPort` 与 `DishOfferQueryPort` 已叠，另两个没叠。归 G30 |
| 都没标价 | 见上表最右两列：不出现、`UNAVAILABLE`、0 |
| 商品归属另一家店 | 快照按归属店取价；`storePrices` 按传入的店；`CatalogPriceSourcePort`、`ServiceProductFactsPort` 拒绝；`DishOfferQueryPort` 不返回 |
| 已下架 | `storePrices` 照给；其余拒绝或不返回 |

另外发现：单规格商品同时有门店价和限时特价时，收银列表与按码查显示门店价，下单按特价收。这是活动口径，归 G30。

- 可直接复用：`StoreSkuMapper`、`StoreCatalogStages`、`GoodsQueryPort#snapshot`、`#bookingSnapshot`。
- 明确不受影响的：餐饮拿到标价后自己叠菜单价（`MenuPricePolicy`、`MenuCatalogPricePolicy`），仍在标价之后；美业工单的价格比对两边都走 `bookingSnapshot`，仍然同源。

## §2 方案

### 契约变更

- 端点、库表、权限码、i18n、配置：无。四个端口的方法签名不变。
- 取值：`CatalogPriceSourceFacts` 的 `sourceKind` 多一个 `CATALOG_PRICE`，三个取值收进枚举 `SkuPriceSource`。它由 `shop-base` 里的校验把关，插件带的旧 `shop-base` 会拒收这个新值。现在不会发出它；**在有人写目录内售价之前，插件要先随新 `shop-base` 出包**。

### 顺序

`SkuListPrices#pick(目录内售价, 门店价, 默认价)` 取第一个不为空的，并带上取自哪一层。

| 入口 | 给谁 |
|---|---|
| `of` | 一批 SKU，每个按自己那家店取，三层都看。快照、买家侧 |
| `setByStore` | 只要门店自己定过价的，默认价不算。`GoodsQueryPort#storePrices` |
| `catalogPrices` | 已经自己取到门店价和默认价、只差目录这一层的读方；取到后仍交给 `pick` |

### 哪一层算「没有」

| 情况 | 怎么算 | 定没定 |
|---|---|---|
| 价为空，或没有这一行 | 没有，看下一层 | 定 |
| 价为 0 | 有价，卖 0 元 | 暂定 |
| 门店价行的 `on_sale` 为 0，或 SKU 停用 | 不影响标价。它说的是能不能卖，由在售判断管 | 暂定 |
| 门店价在另一个市场、另一个主体、另一家店 | 没有 | 定 |
| 目录停用（`status` 不是 `ENABLED`，空按启用） | 没有 | 定 |
| 目录没发布，或 `effective_at` 还没到 | 没有 | 定 |
| 同一份目录有更新的、已生效的版本 | 旧版不算，新版没标价就看下一层 | 定 |
| 今天不在 `valid_from` 到 `valid_to` 之间 | 没有。两头都含当天，按目录自己的时区；没写时区按服务器时区 | 定 |
| 目录条目停售 | 没有 | 定 |
| 目录限定了下单来源或履约方式 | 没有。取价的端口不知道这一单从哪来、怎么交，认了会把外卖价卖给柜台 | 暂定 |
| 目录是时段、季节、活动类（`catalog_type` 不是 `STANDARD`，空按常规） | 没有 | 暂定 |
| 几份常规目录都标了价 | `priority` 大的先；再同按目录号，保证每次一样 | 暂定 |

三层都没有就是「没标价」。各端口对它的既有回答不变（§1 的表）。

### 代价

每次取价多一条目录联表查询，按门店号与 SKU 号限定。`DishOfferQueryPort` 还要区分 0 元与没标价，再取一次标价。目录内售价启用后如果量大，再考虑缓存。

离线快照按 `changed_at` 增量下发，这一列不含目录改价的时间。现在没有影响；启用目录内售价时要一起补。

## §3 `DishOfferQueryPort` 怎么并

它不只在宿主里，会动餐饮插件，本篇不改名。它给的是「标价 + 能卖几份 + 在不在售」，除了名字，与餐饮没有关系。

**目标**：改名 `SkuOfferQueryPort`，返回的 `Offer` 字段不变。不并进 `CatalogPriceSourcePort`：后者带来源凭证与版本，给渠道目录发布用，不含库存；硬并会让点单每次多背一套凭证。取价先后已经共用，剩下的只是名字。

| 步 | 改哪里 | 文件 |
|---|---|---|
| 1 | 契约改名，旧名留一版 | `shop-base`：`DishOfferQueryPort`、`DishOfferFacts`、`DishOfferInternalApi`。`DishOfferFacts.MinorDeserializer` 还被 `CatalogPriceSourcePort`、餐饮 6 个 DTO 和 `shop-commerce-integration` 的 `ChannelCatalogDetails` 用着，单独搬成金额反序列化类，这些一起换 |
| 2 | 宿主实现与内部端点 | `DishOfferQueryPortImpl`、`InternalDishOfferEndpoint`。路径 `/internal/product/dish-offers/batch` 是外部契约，不改 |
| 3 | 餐饮插件换用新名 | `FoodOfferClientConfiguration`、`CoreDishOfferQueryPortImpl`、`FoodAutoConfiguration`、`CatalogServiceImpl`、`DiningPricingFactsServiceImpl` |
| 4 | 测试 | `DishOfferQueryPortTest`、`InternalDishOfferApiTest`、`CoreDishOfferQueryPortTest`、`CatalogServiceTest`、`DiningPricingFactsServiceTest`，以及餐饮其他引用旧名的场景测试 |
| 5 | 餐饮出包后删旧名 | `shop-base` |

宿主、餐饮、`shop-commerce-integration` 要一起出包，或按上面留一版旧名。

## §4 测试

| 测试 | 覆盖 |
|---|---|
| `SkuListPricesTest`（新） | AC1–AC4：三层先后、四个口同价、没有价、目录何时算数、版本与优先级、不串店不串主体不串市场 |
| `ListPriceOrderSingleSourceTest`（新） | AC5：扫 `backend` 与 `backend-plugins` 全部主代码 |
| `DishOfferQueryPortTest`、`CatalogPriceSourcePortTest`、`RegisterProductTest`（改） | AC6：原有断言不动，夹具加目录表；`RegisterProductTest` 加目录价 |

没有验证的：目录联表 SQL 只在 H2 的 MySQL 模式下跑过，没在真 MySQL 上跑；插件没有重新编译和跑测试；场景测试按开发期规则没跑。

## §5 上线

不带 DDL，无顺序要求。上线前在门店交易库只读核对，应为 0：

```sql
SELECT COUNT(*) FROM prd_catalog_item_sku WHERE price IS NOT NULL AND deleted = 0;
```

不为 0 时，这些 SKU 在常规目录里的价会先于门店价生效。先确认是不是有意填的，再上线。

12-23 起这条查询会有误报：餐牌填过价后它会大于 0，而那些价取价读不到（原因见 §1）。查到行时先看是不是餐牌写的。

## §6 实际改动

| 文件 | 改了什么 |
|---|---|
| `shop-base` `SkuPriceSource`（新） | 价取自哪一层 |
| `shop-core` `SkuListPrices`（新） | 顺序的唯一一处 |
| `shop-core` `CatalogPriceSqlMapper`（新）、`StoreCatalogKinds`（新） | 读生效目录里的价；目录类型与启停常量 |
| `GoodsQueryPortImpl` | `storePrices`、`snapshot`、`bookingSnapshot` 改调 `SkuListPrices` |
| `CatalogPriceSourcePortImpl`、`CatalogPriceSourceFacts` | 仍自己读门店价行（要核归属与版本），取价交给 `pick`；校验认 `CATALOG_PRICE` |
| `DishOfferQueryPortImpl` | 有没有标价改问 `SkuListPrices` |
| `ServiceProductFactsPortImpl` | 没改，经 `bookingSnapshot` 走同一处 |
| `GoodsServiceImpl`、`BizRegisterController`、`SkuCodeLookupPortImpl`、`GoodsSnapshotSources`、`StoreSnapshotSqlMapper` | 删掉自己判的先后 |

## §7 待定

各条都按右栏实现，用户定了不一样的再改 `SkuListPrices` 或它的 SQL，多数不用动别处；2、5、6、7 例外。

| # | 要定什么 | 现在怎么做 |
|---|---|---|
| 1 | 0 元算不算有价 | 算 |
| 2 | 时段、季节、活动目录，和限定下单来源或履约方式的目录，它们的价要不要认 | 不认。要认，就得让端口带上来源、履约方式和时刻，签名要变 |
| 3 | 常规目录挂了时段（`prd_catalog_schedule`）时，时段外算不算 | 没看时段，算 |
| 4 | 几份目录同时标价听谁的 | `priority` 大的 |
| 5 | **柜台收银认不认目录内售价**。12-22 定过「零售收银不读目录」，与本篇的顺序相冲 | **已定（2026-12-23，用户）：认。** 收银列表、按码查、下单快照、离线快照都认，与四个端口一致，即现在的实现，代码不用改。12-22 那句「零售收银不读目录」就取价而言作废；收银卖什么仍取在售清单，这一条没有改。现在这层是空的，实际收的钱没有变 |
| 6 | 都没标价时，快照与 `ServiceProductFactsPort` 给 0 元，要不要改成拒绝 | 不改。改了会影响美业与下单 |
| 7 | 市场口径：要不要都用主体自己的市场 | 不改。只有一个市场的部署没有差别 |
| 8 | 连锁配货数「单独定过价的 SKU」时，目录内售价算不算 | 算 |
