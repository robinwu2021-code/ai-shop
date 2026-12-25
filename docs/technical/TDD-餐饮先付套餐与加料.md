# TDD-餐饮先付单卖套餐与收费加料

状态：已写完、测试通过（2026-12-24），开关默认关着；开之前要满足什么见[上线开关清单](餐饮-上线开关清单.md)
关联需求：餐饮任务清单 3.2
创建：2026-12-23

档位：1（加一个部署开关；不动端点、库表、权限码）

范围：先付的堂食与外带。先付单用优惠不做。

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 先付单能点套餐与收费加料 | 餐牌 `CatalogServiceImpl`、下单 `DiningOrderServiceImpl#saleableUnits` |
| AC2 | 收款后，套餐里每道菜各到自己的工位 | 已有，`KitchenTaskServiceImpl` |
| AC3 | 开工时才扣原料，套餐里每道菜扣自己的 | 用料清单 `DiningOrderAuthorityServiceImpl#plan` |
| AC4 | 部分退菜，退的钱与点的套数对得上 | 已有，`PaidBatchRefunds` |
| AC5 | 默认不开放；关着时与现在完全一样 | 开关 `shop.food.prepay-composition-enabled` |

## §1 对着代码核实

**现在拒在哪几处**

| 处 | 做法 | 归谁 |
|---|---|---|
| 餐牌 | 先付店与外带的餐牌不出套餐，选项组去掉加料；必选项全是加料的菜整道不出 | 餐饮 |
| 下单 | `saleableUnits`：先付单里有主菜以外的组成就拒 | 餐饮 |
| 用料清单 | 先付单只有带配方的主菜才给清单；零售对套餐一定要清单 | 餐饮 |
| 零售建单 | `IndustryOrderCompositionFacts.require`：先付只收主菜。餐饮下单前也先调它一次 | **零售** |

**已经带得过的**
- 报价：主菜、加料、套餐可选菜各一行，各有价。
- 零售建单：每个组成一条 `ord_item`，含在套餐价里的那道是 0 元。
- 送厨：套餐主行不派制作任务，里面每道菜各派一个，按各自的工位；加料同样有自己的任务。
- 开工扣料：每个任务按自己那一份清单扣，与后付同一段代码。
- 退菜：按「几套」退，这一行的组成按比例一起退。**不能只退套餐里的一道菜或一份加料**，先付、后付都是这样。

**仍然不收**：可选菜的份数不是整数的套餐（例如半份）。零售规定先付单的数量必须是整数，这一条不要求放开。

## §2 方案

### 开关
`shop.food.prepay-composition-enabled`（环境变量 `SHOP_FOOD_PREPAY_COMPOSITION_ENABLED`），默认 `false`，整个部署一个值。
- 关着：餐牌不出、下单拒绝，与现在一样。
- 开着：先付店、外带的餐牌与后付店一样完整，下单放行。
- 套餐另受 `SHOP_FOOD_BUNDLE_PUBLICATION_ENABLED` 管：它不开就发布不了套餐，只有加料能卖。
- 用料清单不看开关：开关关掉以后，已经下的单照样要做菜、扣料。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-core/…/CatalogServiceImpl` | 开着时不再去掉套餐与加料 |
| 修改 | `food-core/…/DiningOrderServiceImpl` | `saleableUnits` 看开关 |
| 修改 | `food-core/…/DiningOrderAuthorityServiceImpl` | 有套餐或加料的先付单也给清单 |
| 修改 | `food-core/…/FoodAutoConfiguration` | 读开关 |
| 新增 | `shop-app/…/FoodPrepayCompositionNativeIT` | 真零售、真库存的整链 |

### 要零售改的一处（已合入）
`backend/shop-base/…/spi/trade/IndustryOrderCompositionFacts.java#require`：
- 现在：`mode != POSTPAY && kind != MAIN` 就拒。改成先付也收 `ADDON` 与 `BUNDLE_*`。
- 其余规则留着：先付数量必须是整数、每行恰好一个主菜、组成必须挂在主菜下。
- 同类的测试 `IndustryOrderCompositionFactsTest` 现在断言先付拒绝加料，要一起改。
- 这是各行业共用的规则。放开后，别的行业的先付单也不会再被它挡，改之前要确认它们自己有没有另外挡。
- **先后**：零售先合入，餐饮再开开关。反过来，顾客看得到套餐却下不了单。

### 不做
- 先付单用优惠。
- 只退套餐里的一道菜。

## §5 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC5 | `CatalogServiceTest#prepaidStoreAndTakeawayShowAddonsOnceTheSwitchIsOn`、`#bundleKeepsPublicChoiceConstraintsAndBasePriceButRequiresActualComponentQuote`；关着的两条旧测试没改 | 通过 |
| AC1、AC5 | `DiningOrderServiceTest#prepaidOrderWithAnAddonIsStoppedHereUntilTheSwitchIsOn` | 通过 |
| AC3 | `DiningOrderAuthorityTest#prepaidBundleWithoutAnyRecipeStillCarriesOneBranchPerChosenDish` | 通过 |
| AC1–AC4 | `FoodPrepayCompositionNativeIT`（MySQL、真零售、真库存、三个库分开） | 2026-12-24 四条都通过 |

**四条各测了什么**（支付渠道是假的，其余都是真的）：
- 店员点堂食、当面收：两套 32 元付清，三道菜各到自己的工位，开工一份扣一份，退一套退 16 元。
- 店员点外带、当面收：两套付清，全部开工，原料各扣一次。
- 顾客扫桌码、线上付：付清才进厨房；退一套退 16 元，剩下一套做完上桌，订单走到完成。
- 顾客自己下外带、线上付：付清后三道菜各到自己的工位。

**外带线上付比堂食多等一步**：要等库存确认占料，餐饮才受理。顾客点餐页付款后会再问一次结果（`:finalize`），那时就受理；没人问的，由每 2 分钟一次的 `food-transaction-recovery` 补上。单点一道菜也是这样，不是套餐带来的。

没验的：真的支付渠道；真机操作；人工折扣与套餐一起用。

## §6 设计 → 实现

与 §2 模块设计一致。另外改了：
- `PrepayCatalog`：只改说明。
- `FoodComplexDishNativeScenario`：把「建套餐与组合加料」拆出来，给先付整链共用。
- [上线开关清单](餐饮-上线开关清单.md)：登记开关。
