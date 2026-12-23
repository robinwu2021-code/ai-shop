# TDD-餐饮送厨被拒与不记库存

状态：餐饮侧已实现；建零售单时「不记库存」等零售改（§3）
关联需求：共享笔记「餐饮设定走查/结论」（真后端从零开店，点不到菜的原因）；餐饮任务清单
创建：2026-12-23

档位：1（新错误码与文案；不动端点、库表、权限）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 设了「不记库存」的菜，送厨、受理、交接都不查也不占成品库存；有配方的仍扣原料；限量、沽清照常 | §2.1 |
| AC2 | 明确被拒的送单，当场作废批次、解锁购物车，同桌改完能再送；只有结果不明的留给恢复任务 | §2.2 |
| AC3 | 拒绝时说清哪道菜、什么原因、怎么办，不露内部物料号 | §2.3 |

## §1 对着代码核实

| 现象 | 原因 |
|---|---|
| 不记库存的菜库存 0 被拦 | 用料清单不看这个设置，每道没配方的菜都按成品占 |
| 被拒后购物车一直锁着 | 零售占库存之前先写了建单意图，餐饮去查时「有记录」，就不敢作废 |
| 等恢复任务也解不开 | 库存不够时库存服务整笔回滚，没留下占用；零售的恢复去「放回」它，每次都是查无此单（零售缺陷，见 §3） |
| 10403「没有操作权限」 | 菜没有库存资料，或门店没有库位，用料清单直接回没有权限 |
| 10409「资源冲突」 | 菜没分配出品站 |

## §2 方案

### 2.1 不记库存
- 判据只用商品域的 `InvManagedPort`，不另写一份。独立部署、没有这个端口时一律当作记库存。
- 不建零售单的批次：没配方又不记库存的菜不进用料清单；整单都不记时没有清单，也不占。开工时这种菜记「不扣料」。
- 建零售单的批次：**要零售先改**（§3）。零售核对清单必须包含每一道菜，少一道就拒；没有清单时它自己按件数全部占。
  所以给零售的清单先不变，零售改好后去掉一个判断即可。

### 2.2 明确被拒
零售已经回话，而且这个批次只送过这一次，才可能当场作废。再问一次零售：

| 零售回的 | 怎么做 |
|---|---|
| 没有这张单 | 作废 |
| 只有意图、没有订单 | 先请零售取消，好让它放回库存；取消成了就作废。取消不了的，只有被拒原因说明「没占到」才作废 |
| 已经有订单，或问不到 | 当作结果不明，留给恢复任务 |

「没占到」的原因：库存不够、没有权限、查无此项，以及下面 80132、80133。占库存是整单成或整单不成。

作废后批次是 `FAILED`，限量放回，购物车退回可以改。

购物车退回时版本加一：零售按「车号＋版本」只认一次送单，版本不动的话，补了货、菜没改，再送仍会被拒。
撤单、超时没付也一样，都换了版本。端上拿送单时的版本仍能归档这辆车（Pocket 被拒后就这么做），前提是中间没人改过车。

按「没占到」作废、零售又取消不了时，有一处小风险：10403、10404 也可能出在占库存之后。
那时占用会留到到期，不会立刻放回。先付的店员单、顾客堂食单才会遇到，等零售补上取消入口（§3）就没有了。

### 2.3 说清原因

| 码 | 键 | 什么时候 |
|---|---|---|
| 80130 | `err.food.dish_stock_short` | 库存不够，参数是菜名 |
| 80131 | `err.food.dish_station_missing` | 没分配出品站，参数是菜名，加料写成「菜名（加料名）」 |
| 80132 | `err.food.dish_stock_unready` | 菜还没有库存资料，参数是菜名 |
| 80133 | `err.food.store_stock_unready` | 门店还没有启用库存 |
| 80134 | `err.food.order_not_placed` | 已经作废，但零售或库存只回了笼统的原因 |

- 原料不够时，列出用到这种原料的菜，不写原料编号。
- 找菜名失败不影响作废，退回 80134。
- 结果不明的仍回原来的码：端上要按「可能已送」处理，不能叫人重送。

## §3 零售要改的（交接）
见共享笔记「零售-餐饮不记库存与被拒后释放.md」。

## §5 验证

| AC | 测试 |
|---|---|
| AC1 不建零售单 | 整链 `FoodUnbilledFinishedStockNativeIT#untrackedDishIsSoldAndServedWithoutAnyStock`；`DiningOrderAuthorityTest#untrackedDishIsLeftOutOfTheOwnPlanOnly`、`#untrackedDishWithARecipeStillTakesItsMaterials`；`DiningOrderServiceTest#unbilledBatchOfUntrackedDishesNeverAsksTheInventory`（限量仍占）；`ProductionConsumptionTest#untrackedDishOfAnUnbilledBatchNeedsNoMaterials` |
| AC1 建零售单 | 没有测试，等零售改完 |
| AC2 | 整链 `#refusalWithARetailOrderAlsoGivesTheCartBack`、`#theLastBottlesGoToOneTableOnly`（被拒后补货，同一辆车送成）；`DiningOrderServiceTest#everyClearRefusalReopensTheCartEvenWhenRetailKeptItsIntent`、`#ambiguousRefusalIsVoidedOnlyAfterRetailCancelsItsIntent`；`CartServiceTest#refusedPlacementReopensUnderANewVersionThatTheSenderCanStillArchive` |
| AC3 | 上面两条整链核对菜名；`DiningOrderAuthorityTest#stockProblemsNameTheDish`；`DiningOrderServiceTest#dishWithoutAStationIsNamedAndLeavesTheCartOpen`；`BackendI18nParityTest` |
