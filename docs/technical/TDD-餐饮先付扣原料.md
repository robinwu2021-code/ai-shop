# TDD-餐饮先付扣原料

状态：代码完成（2026-12-22），未部署
上游：[TDD-餐饮先付后吃-整体开发](TDD-餐饮先付后吃-整体开发.md) 工作包 C 第 1 项（用户 2026-12-22 定：先付单开工要按配方扣原料）

不动库表、端点、权限码、i18n；不改进销存服务，不改收退款与零售订单的流程。

## §0 对账 · 需求 → 落点

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 有配方的菜只扣原料，没配方的只扣成品，不重复扣 | `DiningOrderAuthorityServiceImpl#demandPlan` |
| AC2 | 付款前原料不够就拒单，不产生待付款的单 | `IndustryOrderServiceImpl#reserve` |
| AC3 | 付清后占用不再到期 | `IndustryDemandPlans#allocatePaid` |
| AC4 | 没付就撤单或超时，原料全部放回 | `RemoteInventoryStockPort#release` → `IndustryDemandPlans#withdraw` |
| AC5 | 开工按配方出库；上菜不再扣第二次 | `ProductionConsumptionServiceImpl`、`FulfillmentStockIssueConsumer` |
| AC6 | 没开工就退菜，原料放回；开了工的走原来的退回或报损 | `IndustryOrderRefundPortImpl`（原有） |
| AC7 | 顾客线上付完能进厨房 | `IndustryCheckoutServiceImpl#allocated` |

## §1 原来的情况

1. `demandPlan` 只给先吃后付算计划，先付返回空。零售就按菜品 SKU 的件数预留，付清后转为已分配。
2. 开工时没有计划，走 `prepareLegacy`，落成 `BLOCKED / FINISHED_SKU_STOCK_PLAN`，原料不出库。
3. 如果只在开工处补扣原料，成品与原料会各扣一次。

## §2 做法

先付单改用先吃后付那一套需求计划（生命周期取 2：付款后分配），其余只补断点：

- **算计划。** 单里只要有一道配方菜就整单用计划：配方菜占原料、开工出库；没配方的菜占成品、上菜出库。整单都没配方时仍返回空，沿用原来的成品预留。
- **占用时长 24 小时。** 进销存的计划到期后不能再占，付款与到期前后脚到时会变成钱收了、料没留。所以不靠到期，由付清或关单明确收尾。
- **付清。** 沿用 `INV_MIRROR_ALLOCATE` 发件箱命令；消费时先按单号找冻结的计划，有就分配计划，没有就照旧按单号分配。
- **关单。** 关单事务里落 `INV_MIRROR_RELEASE`，提交后撤回计划，失败由发件箱重投。没有计划的单仍走原来的同步释放。
- **上菜核对。** 先付单付清后来源状态是 `BOUND`（没有「接单」这一步），出库核对按付款方式认状态。

升级前已下的先付单没有计划，继续按成品走完，不补扣。

## §3 进销存服务的缺口（没有改，宿主已绕开）

1. `/system/reservations/{ref}/allocate-paid` 与 `/release` 只管整件预留，不认需求计划。
2. 计划到期只在有人再碰到同一张单时才释放，没有定时清理。关单命令一直投不出去时，原料会一直占着；要靠发件箱告警发现。

## §4 验证

单元：`DiningOrderAuthorityTest`、`IndustryCheckoutServiceTest`、`RemoteInventoryStockPortTest`、`FulfillmentStockIssueConsumerTest`。
整链（真零售、真库存服务、本机 MySQL）：`FoodPrepayFlowNativeIT`，含原料不足拒单、撤单放回、两道菜各扣一次并上菜完成、退一道菜。
没有在 .81 或 166 验证。
