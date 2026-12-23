# TDD-餐饮配置接口补缺

状态：已实现（代码与自动化测试；没连 MySQL、没部署）
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md)，商家端餐饮配置页要用的后端缺口
创建：2026-12-23 · 最后更新：2026-12-23

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 口味组能改名称与最少、最多可选数量，改后要重新发布 | `OptionGroupServiceImpl#updateOptionGroup` |
| AC2 | 口味组、加料、配方能停用，停用后不能再被新的草稿引用 | 三个 `setStatus*`；引用校验见 §2 |
| AC3 | 已发布的版本、已下的单不受停用影响 | 只改草稿行，不动 `fnb_config_revision` |
| AC4 | 停用的餐牌能重新启用成草稿，再发布才对顾客生效 | `MenuServiceImpl#setStatusMenu`、`ConfigRevisionServiceImpl#notSuperseded` |
| AC5 | 按店分页查每个 SKU 的分单，可只列没分工位的，不逐个 SKU 查库 | `StationServiceImpl#listSkuRoutes` |
| AC6 | 桌台列表标出有没有生效的桌码，不给桌码内容，一次批量查 | `TableServiceImpl#listTables` |

**孤立项**：套餐停用没做。套餐按 SKU 唯一，停用后同一 SKU 再也建不了套餐，又没有重新启用；餐牌也不直接引用套餐配置。

## §1 现状与影响面

- 停用状态沿用已有的 `DISABLED`，没有新取值。
- 餐牌停用（menu disable）的现有做法是不查引用、直接停用。口味组、加料、配方照此处理，返回里不列出引用它的菜或餐牌。
- 旧路径 `GET /biz/x/food/stores/{storeNo}/tables` 给 Pocket 用，返回的字段不变。
- 不动表结构，没有迁移，没有新权限码。

## §2 方案

### 接口

都是 POST，路径不含编号。门店取登录时选中的当前门店（请求头 `X-Store-No`），body 里带 `storeNo` 会被拒，只有桌台列表照旧可带。
写接口必须有请求头 `Idempotency-Key`：同键同内容返回第一次的结果，同键不同内容回冲突。

| 路径 | 请求 | 返回 | 权限码 |
|---|---|---|---|
| `/biz/x/food/option-group/update` | `configNo, version, name, minQty, maxQty` | `configNo, version` | 商品 |
| `/biz/x/food/option-group/status/update` | `configNo, version, status, reason` | `configNo, version` | 商品 |
| `/biz/x/food/modifier/status/update` | 同上 | `configNo, version` | 商品 |
| `/biz/x/food/recipe/status/update` | 同上 | `recipe{…}`，与配方详情一致 | 商品 |
| `/biz/x/food/menu/status/update` | 同上 | `menu{…}`，与餐牌列表的一条一致 | 商品 |
| `/biz/x/food/sku-route/list` | `page, size, unassignedOnly`，都可省 | 分页，见下 | 商品 |
| `/biz/x/food/table/list` | 不变 | 每条多 `hasTableCode` | 不变 |

- `status` 只接受一个值：口味组、加料、配方是 `DISABLED`；餐牌是 `DRAFT`。餐牌停用仍走原来的接口。
- `reason` 必填，最多 255 字，写进操作日志。
- `version` 用列表或详情里的版本号，不符回冲突。

`sku-route/list` 的一条：

```json
{"skuNo": "S1", "goodsNo": "G1", "goodsTitle": "牛肉面", "spec": "大份", "dishKind": "SINGLE", "version": 1,
 "routes": [{"stationNo": "FSTA1", "stationName": "热厨", "taskRole": "MAKE", "stationEnabled": true}]}
```

### 规则

**口味组更新**
- 最少大于最多，或已有条目的默认数量之和、最小数量之和大于新的最多，回参数错误。
- 停用的组不能改。改后回到草稿，已发布的版本照旧生效，直到再次发布。

**停用**
- 停用是单向的：口味组、加料、配方没有重新启用。
- 停用后不能再编辑，也不能被新的草稿引用：加料不能进口味组和组合加料，配方不能进餐牌编排，回参数错误。
- 发布餐牌时：菜品默认带的停用口味组跳过；餐牌自己点名的停用口味组、引用的停用配方，回参数错误。
- 已发布的口味组里冻结的加料不受影响。

**餐牌重新启用**
- 只有停用的能启用，其余状态回冲突。
- 启用时把当时最大的发布序号记进草稿的 `frozen_content.revisionFloor`。取生效版本与查时段冲突时，序号不大于它的一律不认，
  包括停用前排好、还没到点的版本。只改状态的话，旧版本会立刻重新对顾客生效。
- 旧数据没有这一项，行为不变。

**分单列表**
- 范围是当前门店的菜品（有餐饮档案的商品），按商品、SKU 编号排。同一 SKU 在多个市场各有一行，只出一次。
- `version` 含已撤下的分单行，可以直接用来提交分单。
- 只分到停用工位的 SKU 算已分，`stationEnabled` 为假，由页面提示。
- 商品、SKU、分单每 256 件商品查一次；工位只查当页用到的，一次查完。
- 分单按 `goods_no IN (…)` 查，走 `idx_prd_fulfillment_requirement_goods_no_definition_v`。

**桌码标记**
- 生效的判据与客人扫码一致：没吊销、没到期。
- 当页桌号一次查完，走 `uk_fnb_table_token_active`。

**待补证照的店也能先设定（2026-12-23 补）**：主体是 `PENDING_LICENSE` 的店在顾客看的门店目录里查不到，原来所有餐饮接口都回 10404。
设定类接口改走 `FoodBizStoreScope#settings`：以登录身份里能进的门店为准（主体被封的登录时就没有），目录查得到时照样核对归属。
范围：桌区、桌台（列表、详情、新增、修改、启停、归档）、桌码换发与作废、出品站与菜品分站、菜品、口味组、加料、套餐、配方、餐牌、渠道餐牌绑定、发布、停售限量、经营策略、营业日历、厨显设备、通知规则、挂在整店上的服务费绑定（查看与保存；挂在某一桌上的仍算营业动作）。
不放行：开台、清台、换桌、购物车、报价、送单、结帐、退菜、厨房操作、点餐目录、日结与报表。口径与商品课税别一致（用户 2026-12-03 确认待补证照的主体能管自己的商品）。
测试：`FoodPolicyApiTest#aStoreStillWaitingForItsLicenceCanBeSetUp`、`TableConfigurationApiTest#tablesCanBeSetUpBeforeTheLicenceButNotOperated`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `food-api/…/dto/UpdateOptionGroupReq`、`SetConfigStatusReq` | 请求体 |
| 新增 | `food-core/…/policy/ConfigStatusPolicy` | 启停请求的公共校验 |
| 修改 | `food-core/…/impl/` 口味组、加料、配方、餐牌、发布、工位、桌台 | 实现 |
| 修改 | `food-core/…/policy/MenuDrafts`、`MenuPublicationSource`、`RecipePublicationSource` | 发布与引用校验 |
| 修改 | `food-web`、`food-server` 对应控制器与 `Remote*Service` | 两种部署形态 |
| 修改 | `shop-base` 的 `StationRoutePort`，`shop-core` 的实现与 Mapper | 餐饮专用端口加一个只读方法 `routesOfGoods` |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | `OptionGroupItemsTest`、`OptionGroupApiTest`、`RemoteOptionGroupServiceTest` | 通过 |
| AC2、AC3 | `OptionGroupItemsTest`、`ModifierServiceTest`、`RecipeServiceTest`、`MenuCompositionServiceTest`、`MenuPublicationSourceTest`、`CatalogPublicationServiceTest` | 通过 |
| AC4 | `CatalogPublicationServiceTest#reenabledMenuStaysHiddenUntilPublishedAgainEvenPastOldSchedules`、`MenuApiTest`、`RemoteMenuServiceTest` | 通过 |
| AC5 | `StationServiceTest#listsSkuRoutesOfTheStoreInBatchesAndCanKeepOnlyUnassignedOnes`、`StationChannelBindingApiTest`、`RemoteStationServiceTest` | 通过 |
| AC6 | `DiningSessionTest#tableListTellsWhichTablesHaveALiveCode`、`TableConfigurationApiTest`、`PocketContractShapeTest` | 通过 |

没做：索引只按表定义核对，没在 MySQL 上看执行计划。消融验证按 `CLAUDE.md` 的约定不做。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-23 | 已实现；URL 命名检查对新路径没有报出问题 |
