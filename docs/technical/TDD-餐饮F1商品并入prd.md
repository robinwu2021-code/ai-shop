# TDD-餐饮F1商品并入prd

档位：1（库表去向、宿主端口）· 依据：用户 2026-12-04 定 Q7「全部做」（[TDD-交易域旧库配置清理](TDD-交易域旧库配置清理.md) §7），F1–F5 → C5 交餐饮会话；本篇是第一步 F1。

状态：**主体已实现（2026-12-23）**。餐饮 16 张旧表已并入商品表，实体与 Mapper 已删，逐列落点见 [逐列对照](design/餐饮菜单并入商品表-逐列对照.md)；与下文方案不一致的以逐列对照为准。

- 套餐 3 张、加料 2 张也已并入商品表（2026-12-24，[§8](#8-套餐加料并入商品表)）：后付店堂食、先付店、外带都已在三个库分开的环境跑通。旧表不再使用，不要建。
- 只剩 `fnb_menu_channel_binding` 还是旧表；没有它时服务能启动，先付主流程照常。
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

套餐、加料 5 张表的去向以 [§8.2](#82-逐列对照) 为准，下表是最初的映射。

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

## §8 套餐、加料并入商品表

状态：**4 步都已做（2026-12-24）**，没有打开任何开关。三条待定用户 12-24 都定了，见 8.7。没有改正式库，也没有连正式库验证过；字段以 12-23 的正式库字段清单为准。

### 8.1 结论

- 5 张旧表（`fnb_bundle`、`fnb_bundle_group`、`fnb_bundle_choice`、`fnb_modifier`、`fnb_modifier_component`）的列在正式库都有地方放：**不加列、不建表、没有要在正式库执行的脚本**。
- 旧表不建。正式库里本来就没有，所以没有数据要搬，一次切换，不双写。
- 商品模块加 2 个新接口，餐饮改调接口。餐饮的端点、请求、响应都不变。
- 分 4 步，一步一个提交（8.6）。前 3 步合入、换包之后可以开 `combo`，后付店堂食能卖套餐；第 4 步合入后，先付店和外带也能卖套餐与收费加料。

为什么现在没有这 5 张表：用户 12-21 定了菜单、菜品并入商品表（[ADR-068](ADR/ADR-068-门店交易库按耦合簇换表与行业插件公用部分并回.md) 修订四），12-23 并完 16 张，这 5 张先付主流程用不到，只改成了「没有表也能启动」。5 个 Mapper 读写的是交易库，建在行业库代码读不到。

### 8.2 逐列对照

公共列（`id`、`tenant_no`、`entity_no`、`version`、`deleted`、`created_*`、`updated_*`）两边都有，不重复列；`tenant_no` 一律写 `MAIN`。

**套餐分组 `fnb_bundle_group` → `prd_bundle_group`**：`group_no`、`bundle_sku_no`、`name`、`min_qty`、`max_qty`、`base_sku_no`、`sort_no` 逐列同名同精度，直接用。

**套餐可选项 `fnb_bundle_choice` → `prd_bundle_choice`**：`choice_no`、`group_no`、`sku_no`、`units_per_pick`、`min_qty`、`max_qty`、`default_qty`、`price_mode`、`sort_no` 逐列同名同精度，直接用。两个唯一键（组 + SKU、选项编号）也在。

这两张新表原先没有任何代码在用。旧表的 CHECK（数量不为负、最少不大于最多）新表没有，靠餐饮已有的校验。

**套餐头 `fnb_bundle` → `prd_spec_dim`**（`scope='MCH_BUNDLE'`、`usage_type='BUNDLE'`）

| 旧列 | 落点 | 现成的列 |
|---|---|---|
| `sku_no` | `dim_no`，同时写 `code` | 有，`dim_no` 全局唯一，与旧唯一键一致 |
| `status`、`version` | 同名列 | 有 |
| `config_version` | `selection_rules.configVersion` | 有 JSON 列 |
| `published_revision_no` | `selection_rules.publishedRevisionNo` | 有 JSON 列 |

**加料头 `fnb_modifier` → `prd_spec_dim`**（`scope='MCH_MODIFIER'`、`usage_type='MODIFIER'`）

| 旧列 | 落点 | 现成的列 |
|---|---|---|
| `modifier_no` | `dim_no`，同时写 `code` | 有 |
| `name`、`status`、`version` | 同名列 | 有 |
| `kind`、`sales_sku_no`、`inventory_mode`、`published_revision_no` | `selection_rules` 里的 `kind`、`salesSkuNo`、`inventoryMode`、`publishedRevisionNo`；旧值为空就不写这个键 | 有 JSON 列 |

**组合加料明细 `fnb_modifier_component` → `prd_spec_value`**（`scope='MCH_MODIFIER'`）

| 旧列 | 落点 | 现成的列 |
|---|---|---|
| `component_no` | `value_no` | 有，全局唯一 |
| `combo_no` | `dim_no` | 有 |
| `member_no` | `code` | 有；唯一键（维度 + 取值码 + 归属 + 主体）正好保证一个组合里成员不重复 |
| `quantity` | `default_qty` | 有；新列 6 位小数、旧列 3 位，读出时还原成 3 位，响应与发布快照不变 |

`quantity > 0`、成员不能是自己：现有校验已挡（成员必须是单项加料）。

### 8.3 与原映射不同的地方

§2.1 与[旧表新表对照](零售域-旧表新表对照.md)写的是套餐头进 `prd_sku`、加料头进 `prd_sku` + `prd_spec_value`、组合明细进 `prd_bundle_choice`。逐列核对后改成上面的放法，理由：

| 原去向 | 放不下的原因 |
|---|---|
| 套餐头 → `prd_sku` | 每个市场一行，套餐头只能有一份；`status` 是能不能卖，不是草稿还是已发布；`version` 会被零售改价带着走；没有发布版本号的列 |
| 加料头 → `prd_sku` | 加料可以还没选计价 SKU，也可以两个加料用同一个 SKU |
| 加料头 → `prd_spec_value` | 能放下 `sales_sku_no`，但类型、库存方式、发布版本号只能塞进「别名」列。放 `prd_spec_dim` 用的是真正的 JSON 列，组合加料与明细也正好是上下级 |
| 组合明细 → `prd_bundle_choice` | 只有 SKU 列，没有加料编号的列；成员没有 SKU 时存不了，两个成员同 SKU 时撞唯一键 |

12-23 选项组已经是这样放的（`scope='MCH_OPTION'`，发布版本号在 `selection_rules`），已合入在用，这里照同一个办法。

另外两个「不加列」的办法看过，不建议：

- **状态、已发布版本改从行业库的 `ind_config_revision` 推**：草稿的版本号还是要有地方存。发布做成后草稿版本必须往前走，补偿靠它认出中断的发布（§8.5），头这一行省不掉。
- **库存方式放行业库的小表**：能做，但保存一次加料要多写一个库、多一处补偿，只为一个字段不值得。

**备选：真的要加列**。没有采用（Q-F1-6 已定放规格表），草稿留作记录，**不要执行**：

```sql
-- 套餐头放 prd_sku：每个市场一行，保存时要把各行一起改
ALTER TABLE prd_sku
  ADD COLUMN bundle_status VARCHAR(16) NULL COMMENT '套餐配置状态',
  ADD COLUMN bundle_version BIGINT NULL COMMENT '套餐配置乐观锁',
  ADD COLUMN bundle_revision_no VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '套餐已发布版本';
-- 加料头放 prd_spec_value
ALTER TABLE prd_spec_value
  ADD COLUMN modifier_kind VARCHAR(16) NULL COMMENT '加料类型 ADDON / COMBO',
  ADD COLUMN inventory_mode VARCHAR(16) NULL COMMENT '加料库存方式',
  ADD COLUMN published_revision_no VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '加料已发布版本';
-- 组合明细放 prd_bundle_choice：sku_no 留空，另加成员编号与唯一键
ALTER TABLE prd_bundle_choice
  ADD COLUMN member_no VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '成员加料编号',
  ADD UNIQUE KEY uk_bundle_choice_member (group_no, member_no);
```

### 8.4 接口

**商品模块新增**（接口在 `shop-base` 的 `spi.product.industry`，实现在 `shop-core` 的 `product.port.industry`，规矩与 `OptionSpecPort` 相同）：

`BundlePort`

| 方法 | 入参 → 出参 | 说明 |
|---|---|---|
| `head` | 主体、套餐 SKU、是否加锁 → `Head` 或空 | `Head` = 主体、套餐 SKU、配置版本、状态、发布版本号、乐观锁版本 |
| `heads` | 主体、多个 SKU、是否加锁 → `Head` 列表 | 查「成员是不是另一个套餐」用，按 SKU 升序 |
| `page` | 主体、页、每页 → 行 + 总数 | 按 SKU 升序 |
| `insertHead` | `Head` | 编号已被占用抛唯一键冲突 |
| `updateHead` | `Head` → 是否成功 | 按版本更新，成功加一；版本不对返回 false |
| `definition` | 主体、套餐 SKU → 分组 + 可选项 | 顺序同现在 |
| `replaceDefinition` | 主体、套餐 SKU、分组、可选项 | 整组真删重写；编号被别的主体或别的套餐占用抛唯一键冲突 |
| `usedAsMember` | 主体、SKU → 是否 | 新建套餐时查它是否已是别人的成员或基准 SKU，加锁读 |

`ModifierPort`

| 方法 | 入参 → 出参 | 说明 |
|---|---|---|
| `modifier` | 主体、加料编号、是否加锁 → `Modifier` 或空 | `Modifier` = 主体、编号、名称、类型、计价 SKU、库存方式、状态、发布版本号、乐观锁版本 |
| `page` | 主体、页、每页 → 行 + 总数 | 按编号升序 |
| `insert` / `update` | `Modifier` →（`update`）是否成功 | 同上；计价 SKU 传空就清掉 |
| `members` | 主体、多个组合编号 → 明细列表 | 按成员编号升序 |
| `replaceMembers` | 主体、组合编号、明细 | 整组真删重写 |

- **事务**：写方法和加锁的读必须在调用方已开的商品事务里，没有就报错；开着别的库的事务也不算。
  - 商品模块给行业用的七个接口都照这条：套餐、加料，以及选项、菜单、行业资料、出品站路由、限售。不加锁的读不要求。
  - 配方在行业库、引用的选项在商品库：保存配方定义、发布配方时，在行业事务里再开一笔商品事务来锁选项。以前没开，锁拿到就放，等于没锁；加了断言后会直接报错，所以一起改。
  - 商品事务比行业事务早一步提交。选项改动本来就不查配方，发布时会重新核对选项身份，所以不必把锁留到配方提交。重新发布只用已冻结的内容，不锁选项。
- **并发**：头行加锁 + 乐观锁版本，套餐、加料都用读已提交。
- **套餐防嵌套改成先写入再查**：新建套餐先写头、再查它是不是别人的成员；保存定义先写明细、再查成员是不是套餐。两边同时做时，后查的一方等对方提交后看见，或者死锁退出一方，不会都做成。原来用的是最高隔离级别，换表后不能再用：查不存在的编号会锁住一段空档，商家新建自定义规格要等套餐保存完（真 MySQL 实测会挡，读已提交不挡）。
- **防重**：接口不管，仍由餐饮命令上的请求号负责。
- **归属**：每次都核对租户和主体。套餐不能嵌套、类型不能改、状态怎么走，仍是餐饮的规则，不进商品模块。
- 整组真删的 SQL 加在已有的 `IndustryCatalogSqlMapper`。

**餐饮改了的**

| 类 | 改什么 |
|---|---|
| `BundleServiceImpl`、`BundlePublicationSource` | 改调 `BundlePort`，事务换到商品库 |
| `ModifierServiceImpl` | 改调 `ModifierPort`，事务换到商品库 |
| `ConfigRevisionServiceImpl` | 套餐、加料的取草稿、查版本、推进版本改调接口；这两类的读、写事务换到商品库 |
| `OptionGroupServiceImpl` | 校验选项引用的加料时改调 `ModifierPort` |
| `ProductPorts`、`FoodProductPortConfiguration`、`FoodAutoConfiguration` | 接上两个接口 |
| `FoodIndustryTables`、`FoodSchemaValidator`、`FoodDataScopeRegistration` | 5 张表移到「已并入商品」，不再校验列、不再登记范围 |
| `FoodMappers` 与 5 个实体 | 删掉 5 个 Mapper 和实体；守卫 `FoodProductTableGuardTest` 的剩余名单减到只剩渠道餐牌绑定 |

下单、餐牌、报价不用改：它们读的是行业库里已发布的快照。

**对零售、美业的影响**

- 现有商品读写的代码不改，只加新文件和几条 SQL。`prd_bundle_*` 没有别人在用；规格库的列表按 `PLATFORM` / `MERCHANT` 查，看不到餐饮的行；但**按编号读写的入口没核对归属**，能碰到餐饮的行，由零售修（X36，`971ddac155`），开 `combo` 之前要先合入。美业代码没有用到这几张表。
- **运营统计的「规格维度总数」会多算**：`ProductStatsServiceImpl` 数维度时没有按归属过滤，现在已经把餐饮选项组算进去了，并表后会再多算套餐和加料。要在零售侧加一个条件，交零售会话。
- 保存套餐不会挡住商家新建自定义规格：已改成先写入再查，见上面「套餐防嵌套」。

### 8.5 两个库都要写时

草稿在交易库，发布修订和操作记录在行业库。不跨库开事务，沿用选项组、餐牌现在的做法（`ConfigReceipts`），不新写机制。

| 动作 | 顺序 | 交易库明确回滚时 |
|---|---|---|
| 新建、修改、停用 | 锁头行 → 写草稿 → 行业库先提交操作记录 → 交易库提交 | 马上删掉那条记录 |
| 发布 | 锁头行 → 推进草稿版本 → 行业库先提交修订与记录 → 交易库提交 | 马上删掉修订与记录 |

**补不到的情况**。选项组、餐牌、菜品现在都这样，不是这次带来的；要补就所有配置命令一起补，另列。

| 情况 | 会怎样 |
|---|---|
| 交易库提交那一下结果不明（断线、超时），或进程在两次提交之间中断 | 不会马上补偿。交易库其实没提交时，行业库会多一条没做成的操作记录；发布的话，还多一份「已生效」的修订，餐牌和下单可能用到它 |
| 上面多出来的修订，商家没动草稿就再发布 | 认得出（修订记的草稿版本等于草稿现在的版本），标为取消 |
| 上面多出来的修订，商家**先改了草稿**再发布 | 认不出，不会取消。它留在发布历史里，新的发布生效后才不再用它 |
| 请求号的「已完成」写在平台库，比交易库先提交；之后交易库没提交成，或进程中断 | 同一请求重试直接答「成功」，数据其实没写，也走不到「重试时换掉旧记录」那一步。要用新的请求再做一次 |

### 8.6 分步

| 步 | 内容 | 测试 | 之后 |
|---|---|---|---|
| 1 | 商品模块两个接口与实现，没有人调用 | `ProductPortsTest` 加套餐、加料：写读一致、旧版本写不进、别的主体看不到也占不了编号、没有事务就报错、零售规格列表看不到；最高隔离级别会不会挡住商家新建规格（MySQL） | 已做，`b60655e943`。没有行为变化 |
| 2 | 餐饮切到接口，删 5 个 Mapper 和实体 | 先跑绿再改：`BundleServiceTest`、`ModifierServiceTest`、`BundlePublicationServiceTest`、`ConfigRevisionServiceTest`、`OptionGroupItemsTest`、`OptionGroupServiceTest`、两个守卫；分库的 `FoodCrossDomainDatabaseTest`（编辑失败、发布失败、发布中断三条改查新表）；另加两人同时改同一套餐只成一个 | 已做，`bc94d37c5c`。同一批测试改前改后都绿 |
| 3 | 三个库分开跑整链，补文档 | `FoodSalesQuotaPostpayNativeIT`（含以前没过的「套餐里含限量菜」）、`FoodNonPaymentNativeHttpIT` 里套餐、组合加料那条；`FoodPrepayWithoutAddOnTablesNativeIT` 去掉这 5 张表 | 已做，都过。**后付店堂食可以开 `combo`** |
| 4 | 先付卖套餐与收费加料 | `FoodPrepayCompositionNativeIT` 堂食、外带两条，三个库分开；另补顾客线上付款买套餐，堂食、外带各一条 | 已做，都过。只补测试，业务代码没改。开关要满足的条件见[开关清单](餐饮-上线开关清单.md) |

- 第 3 步之后开 `combo`，还要换后端包、开 `SHOP_FOOD_BUNDLE_PUBLICATION_ENABLED`，见[开关清单](餐饮-上线开关清单.md)。
- `combo` 是全 App 一个开关。只开它不会让先付店卖出套餐：后端的先付开关关着时，先付店的餐牌和**所有店的外带餐牌**都不列套餐和收费加料。所以先付开关打开之前，后付店只有堂食能卖套餐。
- 「套餐里含限量菜」以前没过只因为缺加料表，换表后没有露出别的问题。

### 8.7 用户已定（2026-12-24，都照建议）

| 编号 | 问题 | 结论 |
|---|---|---|
| Q-F1-6 | 套餐和加料的「头」放哪 | 放商品规格表，用归属标记与零售分开；不改正式库 |
| Q-F1-7 | 公共的商品模块加不加这 2 个接口 | 加。零售、美业现有代码不改 |
| Q-F1-8 | 先付店和外带要不要一起上 | 先做后付店堂食，先付店和外带随后 |
