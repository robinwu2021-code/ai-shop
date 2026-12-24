# TDD-餐饮F1商品并入prd

档位：1（库表去向、宿主端口）· 依据：用户 2026-12-04 定 Q7「全部做」（[TDD-交易域旧库配置清理](TDD-交易域旧库配置清理.md) §7），F1–F5 → C5 交餐饮会话；本篇是第一步 F1。

状态：**主体已实现（2026-12-23）**。餐饮 16 张旧表已并入商品表，实体与 Mapper 已删，逐列落点见 [逐列对照](design/餐饮菜单并入商品表-逐列对照.md)；与下文方案不一致的以逐列对照为准。

- 没做：套餐 3 张、加料 2 张还在旧表。没有这 5 张表和 `fnb_menu_channel_binding` 时，服务能启动，先付主流程照常。
- 这 5 张**有意没有建表脚本**，原因与待定的做法见 [§8](#8-套餐加料-5-张表为什么没建2026-12-24-核对)。
- `prd_stock_lock.claim_qty`（称重菜的限量占用）：用户 12-23 批准结构，实体与建表真源已同步；执行另批，见 [审查单](../../deploy/ume/food-tables/06-审查单.md)。
- 配方表不归本篇，餐牌已不再读它。

前序：[交易开发清单 README](交易开发清单/README.md) §3.5 F1、§4.1、§4.2 分层规则 · [实体设计 §2.4](餐饮-领域实体与交易库行业库设计.md)「菜品与菜单走宿主商品领域，餐饮只留门店菜单视图」· [API 到表对齐矩阵 §5 F-2](餐饮-API到表对齐矩阵与修复方案.md) · 去向真源 `design/schema/db-split-manifest.csv`

## 起因

餐饮的菜品、选配、套餐、菜单、估清、工位路由、配方还写在 25 个 `fnb_*` 旧表 Mapper 上（交易句柄 22、主库 3）。C5 要退掉餐饮私有迁移和 `FoodSchemaValidator`，前提是这些 Mapper 清零。设计表都已经在 `n_trade_full`（`prd_*`）和 `n_inventory`（`inv_recipe*`）里。

## 验收标准

- AC1：25 个 F1 Mapper 和对应的旧实体都删除；`mappers.tsv` 里餐饮 F1 行清零。
- AC2：餐饮插件不直接读写 `prd_*`/`inv_*`，一律经 `spi.product`/`spi.inventory` 端口（README §4.2「行业插件不得读写任何 `ord_*`/`prd_*` 表」），有守卫。
- AC3：`/biz/x/food`、`/mp/x/food`、`/internal/food` 在 F1 范围内的端点路径、请求与响应形状不变（先写形状锁定测试，迁前绿、迁后绿）。
- AC4：每一步都编译通过，food-core 在 MySQL 和 H2 上跑全量，失败数不高于基线；每步单独提交到本地 v2。
- AC5：数据不迁移（Q5）：`n_trade_v2` 的 `fnb_*` 商品类表在 .61 是 0 行，一次切换，不双写。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | §2.1 映射表、§2.4 步骤 |
| AC2 | §2.2 宿主端口；守卫 `FoodProductTableGuardTest` |
| AC3 | §2.4 每步「先锁形状」 |
| AC4、AC5 | §2.4、§3 |

## §1 现状与影响面

| 簇 | 旧 Mapper | 餐饮服务（行数） | 对外入口 |
|---|---|---|---|
| 选配 | `OptionGroupMapper`、`OptionGroupItemMapper`、`DishOptionGroupMapper`、`ModifierMapper`、`ModifierComponentMapper` | `OptionGroupServiceImpl` 382、`ModifierServiceImpl` 296 | `BizOptionGroupController`、`BizModifierController` 及 Internal |
| 菜品 | `DishMapper` | `DishServiceImpl` 352 | `BizDishController`、Internal |
| 套餐 | `BundleMapper`、`BundleGroupMapper`、`BundleChoiceMapper` | `BundleServiceImpl` 275 | `BizBundleController`、Internal |
| 工位路由 | `SkuStationMapper` | `StationServiceImpl` 244 | `BizStationController`、Internal |
| 菜单 | `MenuMapper`、`MenuStoreMapper`、`MenuContextMapper`、`MenuCategoryMapper`、`MenuItemMapper`、`MenuItemSkuMapper`、`MenuItemOptionGroupMapper`、`MenuScheduleMapper`、`MenuExceptionMapper` | `MenuServiceImpl` 589、`CatalogServiceImpl` 797、`MenuWithdrawalSourceServiceImpl` 222、`DineMenuSnapshotSource` 90 | `BizMenuController`、`BizCatalogController`、`MpCatalogController`、Internal |
| 估清 | `SalesRestrictionMapper`、`SalesQuotaClaimMapper` | `SalesRestrictionServiceImpl` 272、`SalesQuotaClaimServiceImpl` 245 | `BizSalesRestrictionController`、Internal |
| 配方 | `RecipeMapper`、`RecipeLineMapper`、`RecipeAdjustmentMapper`（主库） | `RecipeServiceImpl` 578 | `BizRecipeController`、Internal |
| 渠道菜单 | `MenuChannelBindingMapper` | `MenuChannelBindingServiceImpl` 189 | `BizMenuChannelBindingController`、Internal |
| 发布 | （读上面各簇） | `ConfigRevisionServiceImpl` 1044、`*PublicationSource` 4 个、`MenuCompositionSource` 362 | `BizConfigRevisionController`、Internal |

合计约 6 000 行餐饮服务代码；测试引用约 90 处。

## §2 方案

### 2.1 映射（来自 db-split-manifest 与实体设计 §2.4）

| 旧表 | 设计表 | 要点 |
|---|---|---|
| `fnb_dish` | `prd_goods`（`industry_code=FNB`，`industry_ext` 放菜品类型 SINGLE/BUNDLE/ADDON、建议制作秒数、别名、过敏标签、称重允差）+ `prd_goods_revision` | 规格 SKU 本来就在宿主 `prd_sku` |
| `fnb_option_group` / `_item` | `prd_spec_dim`（用途 = 选配，不生成 SKU）/ `prd_spec_value` | — |
| `fnb_dish_option_group` | `prd_spec_usage`（使用方 = 商品） | — |
| `fnb_modifier` | `prd_sku` + `prd_spec_value`（加料本身是可售 SKU） | — |
| `fnb_modifier_component`、`fnb_bundle_choice` | `prd_bundle_choice` | — |
| `fnb_bundle` | `prd_sku`（组合商品，带配置版本） | — |
| `fnb_bundle_group` | `prd_bundle_group` | — |
| `fnb_sku_station` | `prd_fulfillment_requirement`（`station_no`、`task_role`） | — |
| `fnb_menu`、`fnb_menu_store`、`fnb_menu_context` | `prd_store_catalog`（先按单店；适用场景放 `order_sources`/`fulfillments`；阶段 DRAFT/PUBLISHED/PREVIOUS） | — |
| `fnb_menu_category` | `prd_store_category` | 与商户货架分类共表 |
| `fnb_menu_item`、`fnb_menu_item_option_group` | `prd_catalog_item` | — |
| `fnb_menu_item_sku` | `prd_catalog_item_sku`（目录内价格） | 目录价是第二个定价来源，见 Q-F1-3 |
| `fnb_menu_schedule`、`fnb_menu_exception` | `prd_catalog_schedule`（按类型区分周时段与日期例外） | — |
| `fnb_sales_restriction` | `prd_sales_quota` | — |
| `fnb_sales_quota_claim` | `prd_stock_lock` | — |
| `fnb_recipe` / `_line` / `_adjustment` | `n_inventory` 的 `inv_recipe` / `_line` / `_adjustment` | 跨库，归库存域，见 Q-F1-4 |
| `fnb_menu_channel_binding` | `chn_resource_mapping`（实体设计）/ `cim_resource_mapping`（manifest） | **设计 DDL 里两张都没有**，见 Q-F1-5 |

### 2.2 宿主端口（AC2）

宿主商品域现在只有查询端口（`GoodsQueryPort`、`StoreSalesCatalogPort`、`DishOfferQueryPort` 等），没有供行业插件写商品、目录的端口。建议新增 `spi.product.industry` 一组写端口，在商品模块用生成的实体和 Mapper 实现，嵌入与独立部署两种形态（Internal API）都提供：

| 端口 | 能力 |
|---|---|
| `IndustryGoodsPort` | 行业商品建档、改档、上下架（`industry_code` + `industry_ext`），SKU 增改，加料 SKU |
| `OptionSpecPort` | 选配维度、选项值、商品挂选配（`prd_spec_*`，用途 = 选配） |
| `BundlePort` | 套餐分组与可选项（`prd_bundle_*`） |
| `FulfillmentRequirementPort` | SKU 的出品工位与任务角色 |
| `StoreCatalogPort` | 门店目录草稿、发布、撤回、上一版；分类、条目、条目 SKU 价、时段与例外 |
| `SalesQuotaPort` | 限量与估清设定、下单占用与释放（`prd_sales_quota` + `prd_stock_lock`） |

餐饮服务改为调用这些端口，只保留餐饮语义（菜品类型、发布前校验、出品路由、菜单视图组装）。对外 VO 不变，编号字段改由宿主签发（`dishNo` = `goods_no`，`skuNo` 不变）。

### 2.3 发布流程

餐饮现在的「配置发布」（`ConfigRevisionServiceImpl` + `ind_config_revision`）把各簇草稿冻结成一版。设计上，目录的草稿/已发布/上一版由 `prd_store_catalog.stage` 承担，冻结原文在 `frozen_content`、摘要在 `snapshot_hash`。F1 里发布改为：行业修订记录仍留在 `ind_config_revision`（行业库，设计保留），目录内容的冻结交给 `StoreCatalogPort.publish`。

### 2.4 步骤（每步单独提交；每步先锁形状、再换实现、再删旧 Mapper）

| # | 内容 | 依赖 |
|---|---|---|
| 0 ✅ | 守卫 `FoodProductTableGuardTest`：餐饮主代码（food-core、food-web）不得出现 `prd_`/`inv_` 表名与生成的 `ai.neargo.shop.store.*`（启动自检两处只读除外）；F1 旧表 Mapper 名单棘轮，只减不增。形状锁定测试随各簇在换实现前补（第 2–9 步各自的第一个提交） | — |
| 1 | 宿主端口骨架 + 商品模块实现（选配、商品、SKU） | Q-F1-1、Q-F1-2 |
| 2 | 选配簇：option group / item / dish option group / modifier / modifier component | 1 |
| 3 | 菜品簇：dish | 1、2 |
| 4 | 套餐簇：bundle / group / choice | 3 |
| 5 | 工位路由：sku station → `prd_fulfillment_requirement` | 3 |
| 6 | 菜单簇 9 个 Mapper + 发布流程（§2.3） | 3、4、Q-F1-3 |
| 7 | 估清簇：restriction / claim | 6 |
| 8 | 配方簇 → `inv_recipe*` | Q-F1-4 |
| 9 | 渠道菜单绑定 | Q-F1-5 |
| 10 | 收尾：删旧实体与 Mapper，`FoodSchemaValidator` 去掉这 25 张；更新 `mappers.tsv` | 2–9 |

第 0 步不依赖任何决定，先做。

## §3 不在本步

- F2–F5（帐单、后付、订单行明细、只读快照）。
- .61 DDL；`n_trade_v2` 数据迁移（Q5 已定不迁移）。
- 买家侧 C 端菜单展示改宿主统一组装（随 C 端入口迁移）。

## §4 风险

- 发布流程是餐饮最复杂的一块（1 044 行），换存储时最容易改坏「已发布版本不可变、结账对账用冻结原文」。所以第 6 步前必须有发布与结账对账的回归测试。
- 宿主商品写端口是新契约，商品订单域同时在改商品模块；新端口只加新文件，不改现有服务签名，提交前按共享工作区规则核对 diff。
- 测试库：food-core 的 MySQL/H2 测试库要能建 `prd_*` 设计表（宿主已有 `schema-product-test.sql`），配方要 `inv_recipe*`。

## §7 待确认

| 编号 | 问题 | 推荐 | 谁定 |
|---|---|---|---|
| Q-F1-1 | 餐饮写商品经宿主端口（§2.2），还是插件直接用生成的 Mapper 写 `prd_*` | 经端口：README §4.2 与实体设计 §2.4 都已这样定，直接写会被分层守卫拦 | 已有规则，确认即可 |
| Q-F1-2 | 宿主端口由谁实现 | 餐饮会话实现（只加新文件），商品订单域评审接口 | 商品订单域 |
| Q-F1-3 | 菜单内价格（`prd_catalog_item_sku`）是第二个定价来源（D1），报价取哪个 | 目录价优先于 SKU 价，由宿主报价统一取；与商品订单域待定的 D1 同一件事 | 商品订单域 + 用户 |
| Q-F1-4 | 配方去 `n_inventory`，餐饮经什么端口写 | 库存域提供 `RecipePort`；没有之前第 8 步不做 | 库存域 |
| Q-F1-5 | 渠道菜单绑定的设计表不存在（`chn_`/`cim_resource_mapping` 都不在 DDL） | 渠道域补表后再搬；之前留在原表 | 渠道 / R6 |

## §8 套餐、加料 5 张表为什么没建（2026-12-24 核对）

缺的正好是 5 张：`fnb_bundle`、`fnb_bundle_group`、`fnb_bundle_choice`、`fnb_modifier`、`fnb_modifier_component`。
建表语句只在餐饮私有迁移 V1（`fnb_modifier.inventory_mode` 在 V32），`deploy/ume/food-tables/` 里没有，正式库也没有。

**不是漏写，是等着并表**：

- 用户 12-21 已定（[ADR-068](ADR/ADR-068-门店交易库按耦合簇换表与行业插件公用部分并回.md) 修订四）：菜单、菜品属于商品，留交易库，并入 `prd_*`，餐饮经商品接口读写，旧 `fnb_*` 表删掉。套餐、加料在 §2.1 的映射里，是这次并表没做完的部分。
- 12-23 并完 16 张，这 5 张先付主流程用不到，只改成「没有表也能启动」（`FoodIndustryTables.OPTIONAL`）。

**现在把它们建在行业库没有用**：5 个 Mapper 都是 `TradeTableMapper`，编辑事务也开在交易库，`FoodTradeTables.all()` 按交易库校验。只在行业库建表，代码读不到，照样报缺表。

三种做法，**待用户定**：

| 做法 | 要改什么 | 代价 |
|---|---|---|
| A 照 12-21 的决定并入商品表 | 套餐分组、可选项进正式库已有的 `prd_bundle_group`、`prd_bundle_choice`；商品模块加套餐、加料的写接口，餐饮改调接口 | 要改公共的商品模块。套餐的状态与已发布版本号、加料的名称、类型、库存方式没有现成的列，落点要先设计；真要加列就得走交易库审查 |
| B 改放行业库 | 5 个 Mapper、事务、启动校验改到行业库，再写建表脚本 | 只动餐饮与行业库，但推翻 12-21 对这 5 张的决定，套餐定义以后零售用不了 |
| C 照旧结构建在交易库 | 代码不动，只加脚本 | 要走交易库审查；建的是准备删掉的旧表，以后还要搬一次 |

以上看代码与文档得出，三种都没有动手做，也没有跑过。
