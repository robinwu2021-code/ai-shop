# TDD-餐饮自带库存账退役

档位：2（删端点、删 SPI、删表的引用）· 依据：用户 2026-12-04 经「商品訂單域」定：餐饮自带库存账整套退役，改走独立库存服务；配方与生产扣料等 ume 在库存服务补上（C 组 #16），之前回「本形态不可用」；同步改用库存服务的事件流（cf6d2a4c0）。

状态：**实施中（12-04）**：第 0、1、3、4 步完成（第 4 步只涉及第 1 步的 13 张表）；第 2 步待 S-3 定。

关联：[剩余任务清单 §1 第 9 项](餐饮-剩余任务清单-2026-12-03.md)（退役表去向，本篇即其中库存部分）· [F1 TDD](TDD-餐饮F1商品并入prd.md) Q-F1-4（配方同样等 #16）· db-split-manifest：这 15 张表处置均为「退役：餐饮自带的第二套库存账；改走库存库」

## 起因

餐饮插件有一套自己的库存账：物料、余额、预占、命令、流水、生产扣料、退菜库存处置，外加把余额推给库存系统的同步与对账。宿主与独立库存服务已经是库存真源，这套账是第二本账，按设计退役。

现状（来自商品訂單域核对）：各环境这 15 张表都是 0 行，81 没有这批表，`shop.food.local-stock.enabled` 默认关。**没有数据要搬**，默认形态本来就不走这套账。

## 验收标准

- AC1：15 个 Mapper、对应实体、使用它们的服务与端口全部删除；`FoodSchemaValidator` 不再要求这 15 张表。
- AC2：`shop.food.local-stock.*` 配置不再有代码读取；库存归属只剩 `LEGACY_INVENTORY`（独立库存服务）一条路，`FOOD_LOCAL` 分支从餐饮插件、宿主 shop-core、网关、SPI 中删除。
- AC3：生产扣料仍走宿主 `InventoryProductionPort`（库存服务远程实现进 v2 前，没有实现的形态返回 `ENTITLEMENT_FEATURE_UNAVAILABLE`）；出品开始时的自动扣料失败只记日志，不影响出品（`AfterCommit` 在事务外执行、捕获并记录）。
- AC4：pocket 不受影响（核对：pocket 代码没有调用任何餐饮库存端点）；手持「已制作的退菜」走 `returns/{r}/kitchen`，不经过这套账。
- AC5：每步编译通过，food-core 在 MySQL 与 H2 上全量通过、food-web 全量通过，失败数不高于基线；每步单独提交到本地 v2。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1、AC2 | §1 清单、§2.3 步骤、守卫 `FoodLocalStockRetiredGuardTest` |
| AC3 | §2.1 |
| AC4 | §1 末段 |
| AC5 | §2.3 每步 |

## §1 现状与影响面

| 块 | 旧 Mapper | 餐饮代码 | 对外入口 | 宿主 / 其它 |
|---|---|---|---|---|
| 物料与余额 | `StockItem`、`StockBalance`、`StockCommand`、`StockMovement` | `FoodLocalStockPortImpl` 316、`FoodStockManagementServiceImpl` 248、`FoodLocalMaterialCatalog`、`FoodMaterialSourceConfiguration`（选本地还是宿主物料目录） | `BizFoodStockController`（`stock-items`、`stock-balances`、`stock-movements` 11 个） | SPI `spi.food.FoodLocalStockPort`、`FoodLocalStockInternalApi`、`FoodStockFingerprint` |
| 预占 | `StockReservation`、`StockReservationItem` | 同上 | `BizFoodStockReservationController`（1 个） | shop-core `FoodLocalDemandPlanAdapter`、`IndustryStockOwnerPolicy/Router`、`IndustryChannelStockPreparation`、`IndustryOrderServiceImpl`、`IndustryFulfillmentServiceImpl`、`IndustryChannelOrderServiceImpl` 的 `FOOD_LOCAL` 分支 |
| 同步与对账 | `StockSyncConfig/Mapping/Delivery/ItemState/Difference/Reconciliation` | `FoodStockSync{Service,DispatchService,Publisher,Worker}`、`FoodStockReconciliationServiceImpl` | `BizFoodStockSyncController`（`stock-sync/*` 9 个） | 库存服务 `StockProjection*`（接收餐饮投影）；网关 `reportbridge` |
| 报表 | （读上面四张） | `FoodStockReportFactsPortAdapter` | `InternalFoodStockReportController` | 网关 `FoodReportConfiguration` |
| 生产扣料 | `ProductionConsumption`、`ProductionConsumptionLine` | `ProductionConsumptionServiceImpl` 1 342、`ProductionSourceQuery`、`FoodProductionInventoryRouter` | `BizProductionConsumptionController`（6 个）、`KitchenTaskServiceImpl` 出品开始时事务外调用 | shop-core `FoodProductionStockServiceImpl`、`FoodProductionStockPortImpl`、`FoodStockBridgeJournal`；SPI `spi.food.FoodProductionStockPort` |
| 退菜库存处置 | `ReturnStockDisposition` | `FoodReturnStockServiceImpl` 210 | `BizFoodReturnStockController`（`stock-dispositions`） | — |

配置：`FoodStockAutoConfiguration`（整块以 `shop.food.local-stock.enabled=true` 为条件，默认不装配）、`FoodStockClientConfiguration` 与各 `Remote*`（独立部署客户端）、`Internal*` 控制器。测试：food-core 4 个场景测试；shop-app `food-embedded-test` 4 个原生 IT（`FoodLocalStockLifecycleNativeIT`、`FoodStockManagementHttpNativeIT`、`FoodChannelLocalStockNativeIT`、`FoodNonPaymentNativeHttpIT` 的本地库存段）。

pocket：代码里没有调用 `stock-items`、`stock-balances`、`stock-sync`、`stock-reservations`、`stock-dispositions`、`production-*`（只在原型与页面清单 CSV 里出现零售 `/biz/inventory/*`）。

## §2 方案

### 2.1 退役后的行为

| 能力 | 退役后 | 何时恢复 |
|---|---|---|
| 物料目录 | 一律走宿主 `MaterialCatalogQueryPort`（现在默认就是这条：`LazyMaterialCatalogQueryPortImpl`） | — |
| 菜品成品预占（下单） | 一律走 `InventoryReservationPort`（网关 `invbridge` → 独立库存服务），归属 `LEGACY_INVENTORY` | — |
| 物料、余额、流水维护 | 删端点；门店在库存服务的控制台维护 | — |
| 同步到库存系统 | 删：库存服务就是真源；渠道库存回写改订阅库存服务事件流（cf6d2a4c0 的远程模式） | — |
| 生产扣料（出品开始扣原料） | 不变：本来就走宿主 `InventoryProductionPort`（开关为 false 时归属一律 `LEGACY_INVENTORY`）；没有库存实现的形态，路由返回 `ENTITLEMENT_FEATURE_UNAVAILABLE`，出品开始的自动扣料失败只记日志 | 第 2 步去掉本地流水，等 ume 的 `ServiceProductionPort` 进 v2 |
| 退菜回补（已制作退菜的 RESALE/LOSS 库存处置） | 删 `stock-dispositions` 端点（原本只在开关为 true 时存在）；已制作退菜的冲回由生产扣料的 `reverse` 带处置 | 随第 2 步 |
| 配方 | 留在 F1 第 8 步（迁 `inv_recipe*`），同样等 #16 | #16 |

核对后发现，物料、余额、预占、同步、退菜库存处置的端点与服务**只在 `shop.food.local-stock.enabled=true` 时装配**，各环境默认关，现在就是 404；所以直接删除，不需要「返回不可用」的过渡实现。生产扣料常开，保留端点，第 2 步再换掉本地流水。

### 2.2 依赖的库存服务端口（转 ume）

| # | 端口 | 用途 | 现状 |
|---|---|---|---|
| ① | 订单预占：预占、受理、已付分配、出库、取消（`InventoryReservationApi`/`InventoryStockApi`） | 菜品成品（瓶装饮料等计库存的菜）下单占用与出库 | **已有**，网关 `invbridge` 已接 |
| ② | 生产出库：按出品事件号幂等扣原料（行：物料、数量、单位、配方版本摘要），查询，冲回（带处置 RESALE 可回售 / LOSS 报损、原因、操作人） | 出品开始扣料；退菜回补 | ume 已做（12-04，分支 `claude/inv-business-day` `6c60ce583`，未进 v2）：`POST /api/inventory/v1/production/{consume,query,reverse}`，商城远程实现 `ServiceProductionPort` |
| ③ | 配方：按 SKU 与时点取生效配方（版本、行、选配增减），配方维护与发布 | 生产扣料算用量；F1 第 8 步 | ume E 组在做（摘要与 `definitionHash` 对齐） |
| ④ | 物料目录查询：物料、单位、是否计库存、可用量 | 菜单校验、菜品可售、扣料行校验 | ume 已做（同分支）：`POST /materials/batch`（≤256）、`/materials/by-sku`（带可用量），远程实现 `ServiceMaterialCatalogPort`；S-1 不成立 |
| ⑤ | 库存变动事件流：余额变化、售罄 | 渠道库存回写、菜品估清联动 | 已有（cf6d2a4c0 远程模式，默认关） |
| ⑥ | 报表事实：按门店、营业日的出入库与余额 | 餐饮报表里的库存段 | 按 S-2：ume D 组在做远程版 `InventoryReportFactsPortAdapter` |

### 2.3 步骤（每步单独提交）

| # | 内容 | 验证 |
|---|---|---|
| 0 ✅ | 本 TDD；守卫 `FoodLocalStockRetiredGuardTest`（15 个 Mapper 名单棘轮，只减不增），先按现状绿 | 守卫 |
| 1 ✅ d781bb2ae + 389e871b5 | **删 `shop.food.local-stock.enabled` 开关后面的整块**（这些端点与服务只在开关为 true 时装配，各环境默认关，现在就是 404，删除不改变任何环境的行为）：同步与对账、物料、余额、预占、退菜库存处置、报表适配，共 13 个 Mapper 与实体；`FoodStockAutoConfiguration`、`FoodLocalStockSchemaContract`、`Biz/Internal/Remote` 对应类、food-api 的契约与服务接口；`FoodMaterialSourceConfiguration` 只留宿主物料目录；`DiningOrderAuthorityServiceImpl` 去掉 `localStock` 分支（等于开关为 false）；维护任务去掉退菜处置与同步补做；shop-app 删 5 个只测本地库存的原生 IT、`FoodNonPaymentNativeHttpIT` 去掉本地库存分支 | 编译；food-core MySQL+H2、food-api/web/server/channel |
| 2 ⏸ 待 S-3 | 生产扣料：常开（不受开关控制），出品开始时事务外调用，走 `FoodProductionInventoryRouter` → 宿主 `InventoryProductionPort`（库存服务远程实现 `ServiceProductionPort` 进 v2 后即是它）。删本地流水 `fnb_production_consumption`/`_line`，按出品事件号直接调库存服务的 consume/query/reverse；列表类端点改向库存服务查询或下线 | 等 ume 分支合入 v2 后另行确认 |
| 3 ✅ 728f5d2b7（宿主，交易域对齐）+ fefb8b5be（餐饮） | 宿主与 SPI：删 `spi.food.FoodLocalStockPort`/`InternalApi`/`FoodStockFingerprint`/`FoodProductionStockPort`；shop-core 的 `FOOD_LOCAL` 分支（`IndustryStockOwnerPolicy` 只剩 `LEGACY_INVENTORY`、`FoodLocalDemandPlanAdapter`、`FoodProductionStockServiceImpl`、`FoodStockBridgeJournal` 等）；shop-app 4 个原生 IT | 先锁：归属一律 `LEGACY_INVENTORY`；shop-app 相关测试 |
| 4 ✅ 07f24a003（餐饮）+ a8955f86b（宿主） | 收尾：`FoodSchemaValidator` 去掉第 1 步的 13 张表（出品扣料 2 张随第 2 步）；`05-Mapper/mappers.tsv` 删 13 行（手改：整份重生成会带进别的会话的大量变化，留给清单维护方）；剩余任务清单 §1 第 9 项。**宿主余项 ✅ a8955f86b（交易域对齐）**：网关 `FoodReportConfiguration` 不再读 `shop.food.local-stock.enabled`，`ReportSourceCollectionServiceImpl` 库存段只取库存服务 owner 端口，SPI `spi.food.FoodStockReportFactsPort` 已删；后端代码已无处读 `shop.food.local-stock.*`（AC2） | food-core MySQL+H2、food-api/web/server/channel |

第 4 步碰 shop-core 的交易文件，其中 `IndustryOrderServiceImpl` 现在有别的会话未提交的改动：提交前 `git diff HEAD` 只认自己的行，必要时先问那个会话。

## §3 不在本步

- 库存服务侧（ume）实现 §2.2 ②③④⑥。
- 删除私有迁移里建这 15 张表的脚本（随 C5 整体退役）。
- 生产扣料恢复后的重写（另起 TDD）。

## §4 风险

- 删掉的都是开关为 true 才装配的部分；核对结果是没有环境开着（默认关、81 没有表），所以没有行为回退。
- 宿主 `FOOD_LOCAL` 归属已写进订单、履约意图的「冻结归属」字段；删分支前确认各环境没有 `FOOD_LOCAL` 归属的在途单（表 0 行即无）。`IndustryStockOwnerPolicy.frozenOwner` 遇到 `FOOD_LOCAL` 改为拒绝（`CONFLICT`），不静默改成 `LEGACY`。

## §7 待确认

| 编号 | 问题 | 推荐 | 谁定 |
|---|---|---|---|
| S-1 | 独立库存服务形态下物料目录查询（§2.2 ④）有没有批量查询 | **已有**（ume 12-04） | ume |
| S-2 | 餐饮报表里的库存段退役后取哪里（§2.2 ⑥） | **已定**：库存服务提供远程报表事实（ume D 组）；餐饮不再提供 | 报表 / ume |
| S-3 | `fnb_production_consumption`/`_line` 删不删。读代码后发现它**不是第二本账**（没有余额、不记出入库），而是调用库存服务的**本地调用日志**：冻结请求快照（库存服务按原请求摘要幂等，重试必须发同一份，配方改了也不能重算）、`SUBMITTED/UNKNOWN/BLOCKED` 状态与维护任务的补做、出品待扣/已扣列表与成本证据。ume 的 `ServiceProductionPort` 用的是现有 SPI `InventoryProductionPort`（契约未变），合入后这张表照常工作。删掉它等于丢掉网络失败后的补做和重试一致性，要换成别的持久化。 | **保留**，改归类为「调用日志（随库存服务）」，守卫名单清零时把这 2 个移出退役名单；第 2 步改为：端到端验一次（ume 已合入 v2：0e109e7aa）。带处置（RESALE/LOSS）的冲回：ume d9cb8d9f0 起服务端按 LOSS 记 SCRAP 报损、不回补（回执仍为 `REVERSED`），餐饮路由已放开处置、LOSS 要求原因码与操作人，本地把「LOSS + REVERSED」记为 `DISPOSED`。内嵌形态 `InventoryProductionPortImpl` 未实现处置（LOSS 会照常回补），餐饮只走服务形态 | 用户（经商品訂單域） |
