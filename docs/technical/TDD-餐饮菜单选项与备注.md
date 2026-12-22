# TDD-餐饮菜单选项与备注

状态：已实现（代码与自动化测试；没连数据库走过整条流程）
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 的 T06
创建：2026-12-22 · 最后更新：2026-12-22

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 点餐端画得出口味、加料：名称、加价、必选、上限 | 已有，见 §1 |
| AC2 | 点餐端画得出套餐可选菜：名称、规格、价格 | `catalog` 的套餐依赖加 `bundleSkus` |
| AC3 | 每道菜可写备注，超长被拒 | `cart/replace-line` 的 `line.note`，最多 100 字 |
| AC4 | 整单可写备注，超长被拒 | `batch/place` 的 `note`，最多 200 字 |
| AC5 | 厨房单看得到选了什么、菜的备注、整单备注 | `FoodPrintServiceImpl`，用现成的 `variant`、`preparationNote` |
| AC6 | 帐单行看得到选了什么与备注 | `check/line/list` 加字段；预结单、结帐单填 `variant` |

**孤立项**：无。

## §1 现状与影响面

清单原来写「菜单只有口味组编号」，核对代码后不对。菜单的 `menus[].dependencies` 已经带了：

- 口味组：名称、最少与最多、选项列表（`optionGroup.data`）。
- 口味值的名称：同一条里的 `specValues[].label`。
- 加料的名称与加价：`modifier.name`、`modifier.salesOffer.priceMinor`。
- 套餐分组与可选菜：`bundle.data`，但可选菜只有 `skuNo`，没有名称、规格、价格。

真正缺的是套餐可选菜的显示信息、备注，以及厨房单上的选项（现在只印菜名）。

**可直接复用**：打印约定里已有的 `variant`、`preparationNote`；下单时冻结的整份菜单。
**不受影响**：报价、金额、库存、零售订单。不带备注的请求，摘要与原来一样，旧的幂等键照常重放。

## §2 方案

### 契约变更

- **菜单**：套餐依赖加 `bundleSkus[]`，每项 `skuNo`、`goodsNo`、`title`、`spec`、`priceMinor`、`currency`、`onSale`、`restricted`；含按差价计的基准菜。不带库存数，免得别桌点单就让已确认的报价失效。
- **购物车行**：`OrderLineInput` 加可空 `note`。
- **下单**：店员与顾客的 `batch/place` 加可空 `note`。同一个幂等键换了备注算冲突。
- **帐单行**：`CheckLineVO` 加 `options[]`、`note`、`orderNote`。
- **校验**：备注去掉首尾空白，空白当没填；超长或含换行等控制字符回 `BAD_REQUEST`。
- **库表、错误码、权限、词条**：不变。

### 存在哪里

| 内容 | 位置 |
|---|---|
| 菜的备注 | 购物车行 `selection`、菜品行 `display_snapshot`（都是现成的 JSON） |
| 整单备注 | 批次 `frozen_request` 的 `note`，绑定时抄到每一行的 `display_snapshot` |
| 选项名称 | 绑定时按下单冻结的菜单算好，写进 `display_snapshot` 的 `options` |

名称在下单时就定下来，之后改菜单不影响已下的单。旧单没有这些内容，照原样显示。

### 厨房单怎么印

- 选项印在菜名后面，用顿号隔开；份数不是 1 的写 `加珍珠 ×2`。
- 菜的备注印在菜的下一行。
- 整单备注只印在每张单的第一道菜下面，前面写「整单：」。退菜单、催菜单、换台单不印整单备注。
- 预结单、结帐单按批次与商品合并；同一商品选项不同时不印选项，避免印错。

## §5 对账三 · AC → 测试

| AC | 测试 |
|---|---|
| AC1 | `CatalogServiceTest`（原有） |
| AC2 | `CatalogServiceTest#bundleKeepsPublicChoiceConstraintsAndBasePriceButRequiresActualComponentQuote` |
| AC3 | `CartInputPolicyTest#noteIsTrimmedBoundedAndAbsentFromOldPayloads` |
| AC4 | `StaffOrderTransportTest#orderNoteIsBoundedAndAbsentWhenBlank`、`DiningOrderServiceTest#orderNoteIsFrozenOnTheLineAndPartOfTheReplayedRequest` |
| AC5 | `FoodPrintServiceTest#kitchenTicketShowsOptionsAndNotes`、`OrderLineDisplayTest` |
| AC6 | `CheckServiceTest#listsCurrentLinesWithNamesAndKitchenStatus`、`FoodPrintServiceTest#preBillNeedsACollectingCheckoutAndIsFrozenOnce` |

2026-12-22 跑过：food-api 52、food-core 926（跳过 72）、food-channel 42、food-web 298，都没有失败；food-server 70 条里 8 条失败，改动前就有。
`PocketContractShapeTest` 的基准已更新，只多了字段，没有删改。

**没有验证的**：真打印机上的样子；一道带口味和加料的菜连数据库从点菜到出单；外卖平台来的单没有选项名称，厨房单照旧只印菜名。
