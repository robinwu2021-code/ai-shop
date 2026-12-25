# TDD · 餐饮套餐在看板与厨房票上突出本站那样

> 状态：已实现（未部署；用户 12-25「全部照建議」，第 90、94 项） · 2026-12-25 · 主清单 2.47
> 只进 v2，不进首店包（首店没开套餐）。

档位：2（两个查询的返回加字段，菜品行显示快照的 JSON 加一项；不动库表、权限、配置，不加接口）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 出品任务列表里，套餐的任务带上这一站要做的那样菜、它的口味、同一份套餐有哪几样、共几份套餐 | §2.2 |
| AC2 | 先吃后付的看板读桌台明细，那里的制作任务也带同样几项，另带这一样要做几个 | §2.3 |
| AC3 | 厨房票大字印本站要做的那样，小字印同一份的其余菜；两样同站各印一行，小字只在最后一行印一次 | §2.4 |
| AC4 | 不是套餐的任务、票一个字都不变；旧单（没存套餐菜名的）照旧 | §2.1 |
| AC5 | 制作、加菜、叫起、换桌、并桌、拆菜、退菜、催菜、等叫、重做、报损各种票都一致 | §2.4 |
| AC6 | 不论几道菜，每次查询只多查一次库 | §2.2、§2.3 |

## §1 现状

- 下单时套餐的每样菜各存一行 `fnb_order_component`（`component_kind` 以 `BUNDLE_` 开头），出品时每样各派一个任务，任务上有 `component_no`。
- 菜名没有按样存：菜品行的显示快照只有一份 `options`（口味、加料在前，套餐的菜在后），分不出哪个名字是哪样。
- 看板与票都拿菜品行的名字和整份 `options`，所以每一站看到的都是「套餐名（整份选项）」。
- 先付内用、外带读 `POST /biz/x/food/task/list`；先吃后付的桌读 `POST /biz/x/food/check/line/list`，不看任务列表。只加前一个，先吃后付的看板不会变。

## §2 方案

### 2.1 菜名在下单时存

菜品行显示快照加一项 `bundle`：`[{skuNo, name, qty}]`。`name` 与现在 `options` 里的写法相同（菜名，有规格的接规格）；`qty` 是一份套餐里有几个。只有选了套餐菜的行才写，别的行快照一个字不变。

认一样菜靠任务的 `component_no` → 组成行的 `sku_no` → 快照里的名字。同一份里两处选了同一样，名字本来就相同，合成一项。

读出来没有 `bundle`（旧单、外卖平台单）、组成行不是套餐的菜（加料）、或对不上名字时，几个字段都不带，照现在的样子显示。

### 2.2 出品任务列表 `KitchenContracts.TaskVO`

末尾加四项，不是套餐的任务不出现在返回里：

| 字段 | 类型 | 说明 |
|---|---|---|
| `componentTitle` | 字串 | 这个任务做的那样，如「紅茶 大杯」 |
| `componentOptionText` | 字串 | 整份套餐选的口味与加料（不含套餐的菜）；没有不带 |
| `bundleItems` | 字串数组 | 同一份套餐的全部菜名，含这一样；写法与 `componentTitle` 相同，可以直接比对 |
| `bundleQty` | 数量 | 这个任务对应几份套餐；重做的按重做那几份算 |

`title`、`optionText` 照旧是套餐名与整份选项，旧版 Pocket 不受影响。同一份套餐用 `foodLineNo` 认。

口味是对整份套餐选的，现在的点餐不能给套餐里某一样单独选口味，所以每一样都带，免得哪一站漏看「少辣」。

`bundleQty` ＝ 任务份数 ÷ 一份套餐里这一样有几个，不整除时进一。

### 2.3 桌台明细 `CheckLinesVO.KitchenTaskVO`

加同名四项，再加 `componentQty`：这一样共要做几个。桌台明细的任务没有份数，端上用的是菜的份数；一份套餐里有 3 个鸡翅时，用菜的份数会少。分到几桌的按这桌的份算。

### 2.4 厨房票

只改套餐任务的那一行，用现有的三个栏位，打印中心与模板不用改：

| 栏位 | 印在哪 | 内容 |
|---|---|---|
| `title` | 大字 | 本站那样 |
| `variant` | 菜名后 | 口味与加料 |
| `preparationNote` | 下一行小字 | 菜的备注，接着是同一份的其余菜 |

小字的写法（繁体店用繁体）：

| 情形 | 写法 |
|---|---|
| 本站一样 | `套餐：滷肉飯 · 燙青菜` |
| 本站一样、两份 | `套餐 2 份：滷肉飯 · 燙青菜` |
| 本站两样 | 只在最后一行下写 `同一份套餐，還有：紅茶`；两份写 `同一份套餐，共 2 份，還有：紅茶` |
| 整份都在本站 | `同一份套餐`，两份写 `同一份套餐，共 2 份`；套餐只有一样菜时写 `套餐` |

其余菜一份里不止一个的带个数，如「雞翅 ×3」。退菜、催菜、等叫、重做、报损的票只有一行，按「本站一样」写。

### 2.5 改哪些文件

| 文件 | 改什么 |
|---|---|
| `food-api` `KitchenContracts`、`CheckLinesVO` | 加字段 |
| `food-core` `policy/OrderLineDisplay` | 写、读 `bundle`；口味与套餐的菜分开 |
| `food-core` 新 `service/support/BundleParts` | 按任务的组成编号查出那样菜、其余菜、几份；看板、明细、票共用 |
| `food-core` `KitchenTaskServiceImpl`、`CheckServiceImpl`、`FoodPrintServiceImpl`、`FoodIndustryOperationsMapper` | 接上 |
| `food-core` `policy/KitchenTicketWords`、`config/FoodPrintAutoConfiguration` | 小字的写法、装配 |
| `food-web` 契约快照 | 重出 |

## §3 不在本件

- 给套餐里某一样单独选口味。
- 外卖平台单：快照里没有菜名，照旧。
- 套餐里的加料任务、外带的打包任务：照旧显示套餐名与整份选项。

## §4 需求 → 测试

| AC | 测试 |
|---|---|
| AC1、AC4、AC6 | `KitchenQueueMapperTest`（组成行只查一次、重做一个算一份、普通任务不带）；整链 `FoodPrepayCompositionNativeIT#dineInSet…` |
| AC2 | `CheckServiceTest#linesNameTheBundleDishOfEachTask`；整链 `FoodSalesQuotaPostpayNativeIT#setMenuWithALimitedDishSellsOut` |
| AC3、AC4、AC5 | `FoodPrintServiceTest`：分站、同站两样、两份、备注与整单备注、旧单、普通菜的票不变 |
| 下单存名 | `OrderLineDisplayTest` |
| 守门 | `Food*Guard*Test`、`Food*Boundary*Test`、`PocketContractShapeTest` |

## §5 验证（2026-12-25）

- 单元与守门：上表各类连同 `Food*Guard*Test`、`Food*Boundary*Test` 共 226 条，0 失败，4 条跳过是原有的。
- 整链（单库）：先付套餐 5 条、先吃后付套餐 1 条、先吃后付主流程 20 条，全过。
- 没跑：全量、三库分开；真机出纸没看过，叫起、换桌、退菜的票只有单元测试，加菜、催菜、等叫、重做、报损、并桌、拆菜走同一段代码，没有各自的测试。
- 契约快照顺带补上之前漏重出的 `unitPriceMinor`、`returnedQty`（桌台明细，早已在用）。
