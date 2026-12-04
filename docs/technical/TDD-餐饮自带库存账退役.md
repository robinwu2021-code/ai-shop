# TDD-餐饮自带库存账退役

档位：2（删端点、删 SPI、删表的引用）· 依据：用户 2026-12-04 经「商品訂單域」定：餐饮自带库存账整套退役，改走独立库存服务；配方与生产扣料等 ume 在库存服务补上（C 组 #16），之前回「本形态不可用」；同步改用库存服务的事件流（cf6d2a4c0）。

状态：**§2 方案（12-04）**，按 §2.3 分步实施。

关联：[剩余任务清单 §1 第 9 项](餐饮-剩余任务清单-2026-12-03.md)（退役表去向，本篇即其中库存部分）· [F1 TDD](TDD-餐饮F1商品并入prd.md) Q-F1-4（配方同样等 #16）· db-split-manifest：这 15 张表处置均为「退役：餐饮自带的第二套库存账；改走库存库」

## 起因

餐饮插件有一套自己的库存账：物料、余额、预占、命令、流水、生产扣料、退菜库存处置，外加把余额推给库存系统的同步与对账。宿主与独立库存服务已经是库存真源，这套账是第二本账，按设计退役。

现状（来自商品訂單域核对）：各环境这 15 张表都是 0 行，81 没有这批表，`shop.food.local-stock.enabled` 默认关。**没有数据要搬**，默认形态本来就不走这套账。

## 验收标准

- AC1：15 个 Mapper、对应实体、使用它们的服务与端口全部删除；`FoodSchemaValidator` 不再要求这 15 张表。
- AC2：`shop.food.local-stock.*` 配置不再有代码读取；库存归属只剩 `LEGACY_INVENTORY`（独立库存服务）一条路，`FOOD_LOCAL` 分支从餐饮插件、宿主 shop-core、网关、SPI 中删除。
- AC3：出品扣料、退菜回补、配方：在库存服务提供 §2.2 的端口之前，相关端点返回 `ENTITLEMENT_FEATURE_UNAVAILABLE`（本形态不可用）；出品开始时的自动扣料失败只记日志，不影响出品（现状：`AfterCommit` 在事务外执行、捕获并记录）。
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
| 生产扣料（出品开始扣原料） | 端点返回 `ENTITLEMENT_FEATURE_UNAVAILABLE`；出品开始的自动扣料不再调用 | ume C 组 #16 提供 §2.2 ②③ 后，按库存服务端口重写，不再自建流水 |
| 退菜回补（已制作退菜的 RESALE/LOSS 库存处置） | 端点返回 `ENTITLEMENT_FEATURE_UNAVAILABLE` | #16 提供 §2.2 ② 的冲回后 |
| 配方 | 留在 F1 第 8 步（迁 `inv_recipe*`），同样等 #16 | #16 |

生产扣料与退菜回补的端点**先保留路径、改为返回不可用**，不删：恢复时形状可能变，到时按库存服务端口另起 TDD。

### 2.2 依赖的库存服务端口（转 ume）

| # | 端口 | 用途 | 现状 |
|---|---|---|---|
| ① | 订单预占：预占、受理、已付分配、出库、取消（`InventoryReservationApi`/`InventoryStockApi`） | 菜品成品（瓶装饮料等计库存的菜）下单占用与出库 | **已有**，网关 `invbridge` 已接 |
| ② | 生产出库：按出品事件号幂等扣原料（行：物料、数量、单位、配方版本摘要），查询，冲回（带处置 RESALE 可回售 / LOSS 报损、原因、操作人） | 出品开始扣料；退菜回补 | **缺**，即 C 组 #16。语义可参照宿主 `spi.inventory.InventoryProductionPort`（`consume`/`query`/`reverse`） |
| ③ | 配方：按 SKU 与时点取生效配方（版本、行、选配增减），配方维护与发布 | 生产扣料算用量；F1 第 8 步 | **缺**，#16（`inv_recipe`/`_line`/`_adjustment` 已在 `08-n_inventory.sql`） |
| ④ | 物料目录查询：物料、单位、是否计库存、可用量 | 菜单校验、菜品可售、扣料行校验 | 嵌入形态有宿主 `MaterialCatalogQueryPort`；**独立库存服务形态要确认**有对应查询（`InventoryHostApi.itemState` 只按单个物料） |
| ⑤ | 库存变动事件流：余额变化、售罄 | 渠道库存回写、菜品估清联动 | 已有（cf6d2a4c0 远程模式，默认关） |
| ⑥ | 报表事实：按门店、营业日的出入库与余额 | 餐饮报表里的库存段 | **要确认**：退役后报表的库存数据由报表域直接向库存服务取，还是库存服务提供报表事实接口 |

### 2.3 步骤（每步单独提交）

| # | 内容 | 验证 |
|---|---|---|
| 0 ✅ | 本 TDD；守卫 `FoodLocalStockRetiredGuardTest`（15 个 Mapper 名单棘轮，只减不增），先按现状绿 | 守卫 |
| 1 | 删同步与对账、报表适配：6 个同步 Mapper、`FoodStockSync*`、对账服务、`BizFoodStockSyncController` 与内部/远程对应、`FoodStockReportFactsPortAdapter` 与网关报表桥里的引用 | 编译；food-core MySQL+H2、food-web |
| 2 | 生产扣料与退菜回补改不可用：`ProductionConsumptionServiceImpl`、`FoodReturnStockServiceImpl` 换成返回不可用的实现；删 2+1 个 Mapper、`ProductionSourceQuery`、`FoodProductionInventoryRouter`；`KitchenTaskServiceImpl` 不再在出品开始时调用 | 先写失败用例：端点返回 `ENTITLEMENT_FEATURE_UNAVAILABLE`、出品开始不受影响 |
| 3 | 删物料、余额、预占：`FoodLocalStockPortImpl`、`FoodStockManagementServiceImpl`、`FoodLocalMaterialCatalog`、`FoodStockAutoConfiguration`、`BizFoodStockController`、`BizFoodStockReservationController` 及内部/远程；`FoodMaterialSourceConfiguration` 只留宿主物料目录；删 6 个 Mapper | 同上 |
| 4 | 宿主与 SPI：删 `spi.food.FoodLocalStockPort`/`InternalApi`/`FoodStockFingerprint`/`FoodProductionStockPort`；shop-core 的 `FOOD_LOCAL` 分支（`IndustryStockOwnerPolicy` 只剩 `LEGACY_INVENTORY`、`FoodLocalDemandPlanAdapter`、`FoodProductionStockServiceImpl`、`FoodStockBridgeJournal` 等）；shop-app 4 个原生 IT | 先锁：归属一律 `LEGACY_INVENTORY`；shop-app 相关测试 |
| 5 | 收尾：`FoodSchemaValidator` 去掉 15 张表；更新 `mappers.tsv`、剩余任务清单 §1 第 9 项 | 全量 |

第 4 步碰 shop-core 的交易文件，其中 `IndustryOrderServiceImpl` 现在有别的会话未提交的改动：提交前 `git diff HEAD` 只认自己的行，必要时先问那个会话。

## §3 不在本步

- 库存服务侧（ume）实现 §2.2 ②③④⑥。
- 删除私有迁移里建这 15 张表的脚本（随 C5 整体退役）。
- 生产扣料恢复后的重写（另起 TDD）。

## §4 风险

- 生产扣料改不可用后，开了 `local-stock` 的环境会失去扣料。核对结果是没有环境开着（默认关、81 没有表），所以没有行为回退。
- 宿主 `FOOD_LOCAL` 归属已写进订单、履约意图的「冻结归属」字段；删分支前确认各环境没有 `FOOD_LOCAL` 归属的在途单（表 0 行即无）。`IndustryStockOwnerPolicy.frozenOwner` 遇到 `FOOD_LOCAL` 改为拒绝（`CONFLICT`），不静默改成 `LEGACY`。

## §7 待确认

| 编号 | 问题 | 推荐 | 谁定 |
|---|---|---|---|
| S-1 | 独立库存服务形态下物料目录查询（§2.2 ④）有没有批量查询 | 需要按 SKU/物料批量查单位与可用量；没有就补 | ume |
| S-2 | 餐饮报表里的库存段退役后取哪里（§2.2 ⑥） | 报表域直接向库存服务取；餐饮不再提供库存报表事实 | 报表 / ume |
