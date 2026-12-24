# TDD · 餐饮点菜页标出不能卖的菜

> 状态：待确认，还没写代码 · 2026-12-24 · 主清单 2.17（Y12）的后端部分

档位：1（菜单接口的返回多一个字段；不动端点、库表、权限、配置）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 读菜单时就知道哪道菜现在送单一定被拒，以及为什么 | §2.1 |
| AC2 | 与送单时同一个判断：菜单标了的，送单一定不成（80145，或加菜时 80137；别的原因先挡住的除外）；没标的，不会因为要扣库存被拒 | §2.2 |
| AC3 | 已有字段的名字、取值、含义都不变 | §2.1 |
| AC4 | 不拖慢读菜单，也不影响加菜、报价、送单 | §2.3 |

## §1 现状

**送单时怎么拒**（`IndustryOrderServiceImpl#requireNothingToDeduct`）：库存归商城管时（`shop.inventory.stock-authority` 不是 `INVENTORY`，`.81` 就是这样），整单里只要有一道记库存的菜，或有配方、有组件的，就回 80145 并写出菜名。记库存而商城数量不够的，加进购物车时先被 80137 拦下。

**菜单里已经有 `reason`，但不能用**（`CatalogServiceImpl#offerView`）：

| 菜 | 现在返回 | 送单 |
|---|---|---|
| 不记库存、没配方，也没有口味可选 | `reason=STOCK_UNAVAILABLE`、`transactable=false` | **能卖** |
| 不记库存、没配方，有口味可选 | `SELECTION_QUOTE_REQUIRED` | **能卖** |
| 记库存，商城有 5 份 | `reason` 为空、`transactable=true` | 被拒 80145 |
| 记库存，商城 0 份 | `STOCK_UNAVAILABLE`、`stockStatus=KNOWN` | 被拒 80137 |
| 有配方 | `RECIPE_STOCK_UNVERIFIED` | 被拒 80145；库存归库存服务时能卖 |

Pocket（`cc46dfef`）只认得出第四行。第三、五行仍要送单才知道。

**不能在菜品里加字段**：菜品和餐牌两段会原样冻结进报价并参与校验（`DiningPriceFacts.Composition`）。加在里面，已存的报价重算校验值时可能对不上，店长改一下「记不记库存」也会让已确认的报价作废。菜单最外层不进报价，可以加。

## §2 方案

### 2.1 接口

`POST /biz/x/food/catalog/get` 与 `GET /mp/x/food/catalog` 的返回最外层多一个 `saleBlocks`：

```json
"saleBlocks": [
  {"menuNo": "M1", "menuItemNo": "I7", "skuNo": "S12", "reason": "STOCK_TRACKED"},
  {"menuNo": "M1", "menuItemNo": null, "skuNo": "S30", "reason": "RECIPE"}
]
```

| 字段 | 含义 |
|---|---|
| `saleBlocks` | 现在不能卖的规格。空数组：没有；空值：没判断（独立部署、拿不到商品设置时），照旧以送单结果为准 |
| `menuItemNo` | 哪道菜；空值表示它是加料或套餐里可选的菜 |
| `reason` | `STOCK_TRACKED` 记库存；`RECIPE` 有配方或组件；`BUNDLE_CHOICES` 套餐里某一组剩下能选的不够最少份数 |

两个都占的，回 `RECIPE`。店长要改两处，先改哪处都行，改完再读会显示剩下的那个。沽清、限量、下架不放进来，沿用现有字段。只回代码，不回文案，文案由 Pocket 写。

### 2.2 判断放哪

放餐饮的菜单服务（`CatalogServiceImpl`），两个对外的菜单接口读完菜单后调一次。只用现成的判断：

1. 库存归库存服务管：直接回空数组，不查库。
2. 本店后付堂食开了「不建零售单」（`postpayDeferRetailOrder`）：堂食回空数组。它不走上面那道拒绝。
3. 记不记库存：`InvManagedPort#managedSkus`，与送单时是同一个。
4. 有没有配方：主菜看这道菜自己的 `recipeNo`；加料和套餐里的菜看餐牌的配方依赖。与 `DiningOrderAuthorityServiceImpl#plan` 同一口径。
5. 套餐外壳自己不判，只看里面能选的够不够。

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
| `food-api` `CatalogVO`、新增 `CatalogSaleBlockVO` | 加字段；保留原来的 6 参数构造，其余调用处不动 |
| `food-api` `CatalogService` 与 `food-web` `RemoteCatalogService` | 加「补上不能卖的菜」一个方法；远程实现回空值 |
| `food-core` `CatalogServiceImpl`、`FoodAutoConfiguration` | 判断本身；接入 `InvManagedPort` 与库存归属配置 |
| `food-web` `BizCatalogController`、`MpCatalogController` | 读完菜单后调一次 |
| 流程表与接口文档 | 重出 |

不改交易库、行业库，不用执行脚本。旧版 Pocket 不认识这个字段，照旧能用。

### 2.5 Pocket 怎么接（另一个会话做）

按 `menuNo + menuItemNo + skuNo` 找。一道菜所有规格都在里面就整道不给点，只有部分在就只挡那几个规格；加料、套餐可选项按 `menuNo + skuNo` 挡。`saleBlocks` 不是空值时，用它替掉现在的 `noStock` 判断。送单被拒的提示要留着，读完菜单之后设置还可能变。

## §3 不在本件

- 库存归库存服务管时，某道菜现在还剩几份、原料够不够做。那要批量问库存服务，是另一件事；Pocket 的 `DishReach` 现在逐个规格问。
- 把 `reason`、`transactable` 改对。它们有校验，也冻结在报价里，改了影响面大。

## §4 要确认的

| # | 问题 | 建议 |
|---|---|---|
| 1 | 放在返回最外层，还是每个规格里 | 最外层，原因见 §1 末段 |
| 2 | 顾客扫码菜单要不要一起给 | 一起给。判断相同，只是多调一次；H5 恢复时直接用。顾客会看到「记库存 / 有配方」这个代码，介意就对顾客只回一个 `UNAVAILABLE` |

## §5 需求 → 测试

| AC | 测试 |
|---|---|
| AC1 | `CatalogServiceTest`：记库存、有配方、两个都占、加料、套餐可选项、套餐凑不够，各一条；库存归库存服务、「不建零售单」的堂食回空数组 |
| AC2 | `FoodPlatformStockPrepayNativeIT`、`…PostpayNativeIT`、`…RecipeNativeIT` 各加一步：先读菜单看标记，再送单看是否被拒，两边要一致 |
| AC3 | `CatalogApiTest`、`CatalogTransportTest`：原有字段不变；没有新字段的旧返回仍能读 |
| AC4 | `CatalogServiceTest`：数一次读菜单调了几次 `managedSkus`；加菜、报价时为 0 次 |
| 守门 | `Food*Guard*Test`、`Food*Boundary*Test` |

写本方案时只读了代码，没有跑过；§1 表里「送单」一栏，80145 与 80137 各行有[首店方案 §7](首店-库存归谁管-方案.md) 的本机实测。
