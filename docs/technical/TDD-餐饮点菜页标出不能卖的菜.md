# TDD · 餐饮点菜页标出不能卖的菜

> 状态：已实现（未部署） · 2026-12-24 · 主清单 2.17（Y12）的后端部分

档位：1（菜单接口对不能卖的菜改回现有字段的值；不加字段，不动端点、库表、权限、配置）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 读菜单时就知道哪道菜现在送单一定被拒；Pocket `cc46dfef` 不用再改 | §2.1 |
| AC2 | 与送单时同一个判断：菜单标了的，送单一定不成（80145，或加菜时 80137；别的原因先挡住的除外）；没标的，不会因为要扣库存被拒 | §2.2 |
| AC3 | 不增删字段；能卖的菜返回的内容一个字都不变 | §2.1 |
| AC4 | 不拖慢读菜单，也不影响加菜、报价、送单 | §2.3 |

## §1 现状

**送单时怎么拒**（`IndustryOrderServiceImpl#requireNothingToDeduct`）：库存归商城管时（`shop.inventory.stock-authority` 不是 `INVENTORY`，`.81` 就是这样），整单里只要有一道记库存的菜，或有配方、有组件的，就回 80145 并写出菜名。记库存而商城数量不够的，加进购物车时先被 80137 拦下。

**菜单里已经有 `reason`，但现在的值认不全**（`CatalogServiceImpl#offerView`）：

| 菜 | 现在返回 | 送单 |
|---|---|---|
| 不记库存、没配方，也没有口味可选 | `reason=STOCK_UNAVAILABLE`、`transactable=false` | **能卖** |
| 不记库存、没配方，有口味可选 | `SELECTION_QUOTE_REQUIRED` | **能卖** |
| 记库存，商城有 5 份 | `reason` 为空、`transactable=true` | 被拒 80145 |
| 记库存，商城 0 份 | `STOCK_UNAVAILABLE`、`stockStatus=KNOWN` | 被拒 80137 |
| 有配方 | `RECIPE_STOCK_UNVERIFIED` | 被拒 80145；库存归库存服务时能卖 |

Pocket（`cc46dfef`，只读看过）现在这样判断，主菜只认得出第四行，第三、五行仍要送单才知道：

| 对象 | Pocket 不给点的条件 |
|---|---|
| 主菜 | 所有规格都是 `reason=STOCK_UNAVAILABLE`、`stockStatus=KNOWN`、`available` 不大于 0 |
| 加料 | `salesOffer` 的 `onSale` 不是真，或 `restricted` 不是假 |
| 套餐可选的菜 | `bundleSkus` 里的 `onSale` 不是真，或 `restricted` 不是假 |

**只能改对外的返回，不能改菜单服务内部读到的**：菜品和餐牌会原样冻结进报价并参与校验（`DiningPriceFacts.Composition`、`CatalogPolicy#receipt`）。在里面改，店长改一下「记不记库存」，已确认的报价就会作废；有配方的菜还会过不了校验。

## §2 方案

### 2.1 返回什么

`POST /biz/x/food/catalog/get` 与 `GET /mp/x/food/catalog` 不加字段。判断为不能卖的，把值改成 Pocket 已经认得的：

| 对象 | 改成 |
|---|---|
| 主菜的规格 | `transactable=false`、`stockStatus=KNOWN`、`available=0`、`reason=STOCK_UNAVAILABLE` |
| 加料的 `salesOffer` | `restricted=true`、`transactable=false`、`reason=RESTRICTED` |
| 套餐可选的菜 | `restricted=true` |

已经下架、沽清的不改，保留原来的原因。

代价有两个：

- 这时 `available=0` 说的是「现在能卖 0 份」，不是商城实际的库存数。Pocket 点菜页不显示这个数；要看实际库存走库存接口。
- 分不出「记库存」「有配方」「真的没货」，页面上都是「暫時不能點」。店长要知道改哪里，得另加字段，见 §4 第 1 条。

### 2.2 判断放哪

放餐饮的菜单服务（`CatalogServiceImpl#markUnsellable`，规则在 `StockRefusedDishes`），两个对外的菜单接口读完菜单、过完校验之后调一次，改的是要返回的那一份。只用现成的判断：

1. 库存归库存服务管：原样返回，不查库。
2. 本店后付堂食开了「不建零售单」（`postpayDeferRetailOrder`）：堂食原样返回。它不走上面那道拒绝。
3. 记不记库存：`InvManagedPort#managedSkus`，与送单时是同一个。
4. 有没有配方：主菜看这道菜自己的 `recipeNo`；加料和套餐里的菜看餐牌的配方依赖。与 `DiningOrderAuthorityServiceImpl#plan` 同一口径。
5. 套餐外壳自己不判，只标里面不能选的菜。
6. 拿不到商品设置时（餐饮独立部署）原样返回，以送单结果为准。

不放 Pocket：它不知道库存归谁管，也看不到配方是否会扣。不放零售：餐牌与配方是餐饮的。

### 2.3 多查几次库

读一次整张菜单，不论多少道菜：

| 多查 | 次数 |
|---|---|
| 门店点餐设定 | 1 |
| 规格、商品、本店品类设置（`managedSkus` 整批查） | 3 |
| 没有单独设过、品类也没设过的菜，按平台品类定 | 每个规格 1 次；Pocket 新建的菜默认「不记库存」，不走这条 |
| 带组件的加料 | 每个加料 1 次；没有就不查 |

店员读一次一般 **多 4 次**；顾客端再加 1 次，由门店号查商家。现在读一张 80 道菜的菜单，光商品（每道 2 次）和限售（每个规格 1 次）就约 240 次。加菜、报价、送单内部也读菜单，它们不调这一步，一次都不多。

「按平台品类定」逐个规格查，是商品模块原有的写法，读价格时已经这样。要省就在那边按品类记一次，属零售，本件不改。

### 2.4 改哪些文件

| 文件 | 改什么 |
|---|---|
| `food-api` `CatalogService` | 加 `markUnsellable`，默认原样返回；`food-web` 的 `RemoteCatalogService` 用默认的，不改 |
| `food-core` `StockRefusedDishes`（新）、`CatalogServiceImpl`、`FoodAutoConfiguration` | 判断本身；接入 `InvManagedPort` 与库存归属配置 |
| `food-web` `BizCatalogController`、`MpCatalogController` | 读完菜单后调一次 |
| 流程表与接口文档 | 重出 |

不改交易库、行业库，不用执行脚本。没有 `cc46dfef` 的旧版 Pocket 不看主菜这几个值，照旧送单时才知道。

### 2.5 Pocket

不用改。还有一处认不全：一道菜有几个规格、只有部分不能卖时，Pocket 要全部规格都不能卖才挡，点到不能卖的那个仍是送单时被拒。记不记库存按商品设，各规格一样，所以只有部分规格配了配方时才会碰到。

## §3 不在本件

- 库存归库存服务管时，某道菜现在还剩几份、原料够不够做。那要批量问库存服务，是另一件事；Pocket 的 `DishReach` 现在逐个规格问。
- 能卖的菜也回 `STOCK_UNAVAILABLE`（§1 表第一行）。Pocket 靠 `stockStatus` 区分，不受影响。

## §4 已确认的（2026-12-24，用户「照方案写」）

| # | 问题 | 定为 |
|---|---|---|
| 1 | 只标「不能点」，还是连原因一起给 | 先只标。要让店长看到原因，再在返回最外层加一个清单（菜单、菜品、规格、原因）；最外层不进报价，可以加，但 Pocket 要改 |
| 2 | 顾客扫码菜单要不要一起标 | 一起标，判断相同 |

## §5 需求 → 测试

| AC | 测试 |
|---|---|
| AC1 | `CatalogServiceTest`：记库存且有数、有配方、加料、套餐可选项各一条，断言的就是 Pocket 判断用的那几个值；库存归库存服务、「不建零售单」的堂食原样返回 |
| AC2 | `FoodPlatformStockPrepayNativeIT`、`…PostpayNativeIT`、`…RecipeNativeIT` 各加一步：先读菜单看标记，再送单看是否被拒，两边要一致 |
| AC3 | `CatalogApiTest`、`CatalogTransportTest`：能卖的菜返回与改前逐字段相同 |
| AC4 | `CatalogServiceTest`：读一次菜单调一次 `managedSkus`；加菜、报价时为 0 次，先报价、再改成记库存，报价依据不变 |
| 守门 | `Food*Guard*Test`、`Food*Boundary*Test` |

§1 表里「送单」一栏，80145 与 80137 各行有[首店方案 §7](首店-库存归谁管-方案.md) 的本机实测。

## §6 实际改动与验证（2026-12-24）

与方案一致，另有一处测试环境的修正：`FoodPlatformStockRecipeNativeIT` 与先付那个类的启动配置相同，一起跑时会共用同一个宿主，用到没有配方的餐牌，等于没测到配方。已让它单独起宿主。

| 测试 | 结果 |
|---|---|
| `CatalogServiceTest` | 20 条通过；先放空壳跑过一次，5 条按预期失败 |
| `CatalogApiTest`、`CatalogTransportTest` | 各 2 条通过；`CatalogApiTest` 在控制器没接之前 2 条都失败 |
| `CartServiceTest`、`DiningPricingServiceTest`、`DiningPricingFactsServiceTest`、`DiningPriceSourcePolicyTest` | 36、6、11、6 条通过：加菜与报价不受影响 |
| 守门 `Food*Guard*Test`、`Food*Boundary*Test` | 5 个类 7 条通过 |
| 本机真库加真库存服务：`FoodPlatformStockPostpayNativeIT`、`…PrepayNativeIT`、`…RecipeNativeIT` | 5、5、2 条通过：桌上、外带的记库存菜，以及有配方的菜，菜单先标出、硬送回 80145；改成不记库存后不标，也送得成 |

没有实跑的：

- 加料与套餐可选的菜只有单元测试，没有真的送单对照。
- 顾客扫码菜单只测到会调这一步，没有真库对照。
- Pocket 没有连这个版本看过页面，判断条件是照 `cc46dfef` 的代码写的。
