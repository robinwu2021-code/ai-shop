# TDD-美业随单买商品

状态：已实现，未部署
档位：1（新增一个端点、行业库加一列、零售加一个取价口子）
关联：[美业-任务清单](美业-任务清单.md) 2.22 · [美业-功能清单](美业-功能清单.md) M01 · [美业-场景清单](美业-场景清单.md) S17 · [美业-节点清单与流程](美业-节点清单与流程.md) F13 · [TDD-美业与零售隔离](TDD-美业与零售隔离.md)
创建：2026-12-23 · 最后更新：2026-12-23

顾客做完护理顺带买一瓶精华：店员在服务单上加商品，和服务一起结一张单，库存从零售扣掉。

## §0 对账一 · 需求 → 设计

原需求是「护肤品等实物选购、库存校验、交付和售后关联」，这里写成验收条件。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 服务单上能加商品、改数量、撤掉；没出账、出过账没付都可以 | `WorkOrderItemService#updateGoods`，`bty_work_order.goods` |
| AC2 | 商品和服务结成同一张零售门店订单，价格按门店现价 | `StoreSaleCheckout#createCommand`，`StoreGoodsQuotePort` |
| AC3 | 结账时锁库存，付清扣掉，取消放回；不够就不出单，并说清是库存不足；临时停售、超过今日限量的同样不出单（[TDD-限量与临时停售](TDD-限量与临时停售.md) AC6a） | `StoreOrderIndustryPolicy#coreStock`，`StoreOrderServiceImpl#lockStock` |
| AC4 | 出过账没付又加商品：旧单取消，下次结账是连商品一起的一张 | `WorkOrderItemServiceImpl#updateGoods` 先调 `reverseWorkOrder` |
| AC5 | 付过之后又加商品：另出一张只有商品的单；服务都做完了也可以 | `ServiceSubmissionServiceImpl`、`StoreSaleCheckout#bindLocked` |
| AC6 | 付清就算交付；关单不等交付，但还有没付的商品时不能关 | `ServiceTaskWorkflowServiceImpl#closeWorkOrder` |
| AC7 | 退商品不影响服务，退服务不影响商品；退商品时归还库存，退服务不动库存 | `StoreOrderSettlementServiceImpl`，`StoreSaleCheckout#voidRefundedLines`（不用改） |
| AC8 | 整单撤掉时，没付的商品单一起取消；付过的商品单留着 | `WorkOrderItemServiceImpl#cancel` |
| AC9 | 账单和待办不误报：有没出账的商品，账单不算完整；只有商品的已付单不列为「收了款没用上」 | `WorkOrderBillServiceImpl`，`selectPaidUnused` |
| AC10 | Pocket B02 能选商品、改数量、撤掉；退款页看得出哪些是商品 | Pocket `feature/beauty`、`feature/orders`；`RefundableLine.goodsType` |

**孤立项**：无。

## §1 现状与影响面

- 一次送审建一张零售门店订单（`IndustryStoreOrderPort`），每行是同一服务的几份，任务经 `bty_trade_binding` 绑到行。
- 零售对行业单一律不锁库存、退完不归还（`StoreOrderIndustryPolicy#industry`）。实物行放进去就会超卖。
- 美业取价走 `ServiceProductFactsPort`，只认服务商品；实物取不到价。
- 门店订单按行退已经有了（[只退一项](TDD-美业只退一项作废对应任务.md)）：美业按订单行标识找任务，商品行对不上任何任务。
- Pocket B02 的「加商品」回「不支援」。
- 不受影响：餐饮（策略表的开关关着）、零售自己的单、预约线上付（不带商品）、记履约。

## §2 方案

### 定下来的规则

1. **同一张单。** 顾客付一次、开一张发票、优惠一起算。商品行不建任务绑定，也不建仲裁行。
2. **商品只在工单上记「要什么、几件」**，不存名称、价格、库存。名称和价格端上从商品资料取，成交价由零售订单定。
3. **状态不落库，由送审推出。** 每行有自己的行标识，也就是订单行的 `source_batch_no`：

   | 状态 | 条件 |
   |---|---|
   | `UNBILLED` 未出账 | 没有有效的送审带着它；被拒、取消后自动回到这里 |
   | `UNPAID` 待付款 | 有效的送审带着它，还没付清 |
   | `PAID` 已付 | 那张单已付清。部分退款仍是它，退了几件看零售订单 |
   | `REFUNDED` 已退 | 那张单全额退款 |

4. **改数量是「设定成几件」**，不是「加几件」，重按不会多加。只改没付的那一行；付过的不动，再要就另起一行。改之前先取消工单上没付的单，与加项一致；零售正在收款时回 `PAYMENT_IN_PROGRESS`，什么都不改。
5. **送审自动带上所有未出账的商品**，请求不加字段。允许一项服务都不选，两样都没有才拒绝。
6. **只有商品的单不看服务范围**：服务都做完（`FINISHED`）也能出。带服务的照旧要求工单还在进行。
7. **库存归零售**：建单锁、付清扣、取消放回，与柜台收银同一套。不够时零售回 `STOCK_SHORT_ITEMS`，送审记 `REJECTED`，商品仍是未出账，店员减量或撤掉再结。加商品时不查库存，Pocket 选商品时显示现有数量。
   **停售与限量同理**：商品行停售或卖满，零售回 `GOODS_SALE_PAUSED`、`GOODS_SALE_LIMIT_SHORT`，整张不建，送审记 `REJECTED`；撤掉或减量后服务照常结，不会卡住。服务行只计数、不拦，因为可能已经做完。
   加商品时先看一眼停售：正停售的当场回 20038，什么都不改，单上没付的那张照样能收。限量不在这时判，因为没付的那张可能正占着；取消后占用随取消事件还回，事件没送到之前立刻重结可能误报超限，再按一次即可。
8. **付清即交付**，当面拿走，不另记交付。
9. **关单**：有 `UNBILLED` 或 `UNPAID` 的商品时回 10409 `GOODS_UNPAID`。
10. **只买商品、没有服务单的**，用现有的零售收银，美业不开空工单。
11. **退款在零售按行退。** 商品退了归还库存，任务不动；服务退了作废任务，商品不动；整单退两边都退。
12. **启用了零售试算的门店**不支持带商品：试算来源只有服务任务。送审回 `CHECKOUT_UNSUPPORTED_SELECTION`。目前没有门店启用。

### 契约变更

- 端点：新增 `POST /biz/x/beauty/work-order-goods/update`，体 `{workOrderNo, expectedRevision, skuNo, quantity}`，`quantity` 0–99，0 是撤掉；带 `Idempotency-Key`；要预约管理权限；返回工单详情。
- `GET /biz/x/beauty/work-order` 及返回工单详情的写接口：多 `goods[] {skuNo, quantity, state}`。
- `POST /biz/x/beauty/work-order/service-submissions`：`tasks` 可以为空。
- `GET /biz/x/beauty/work-order/bill`：`blockingReasons` 多一个 `UNBILLED_GOODS`。
- `POST /biz/x/beauty/work-order/closures`：多一个 10409 明细 `GOODS_UNPAID`。
- `POST /biz/store-orders/refunds/preview`：`lines[]` 多 `goodsType`（下单时抄下的商品种类），通用字段。
- 库表：美业迁移 V6，`bty_work_order` 加可空列 `goods json`。旧数据为空，等于没有商品。
- `POST /biz/x/beauty/work-order-goods/update`：停售的商品回 20038。
- 送审的 `blockingReasons` 多 `GOODS_SALE_PAUSED`、`GOODS_SALE_LIMIT_SHORT`，登记在 `BeautyReasons.RETAIL`；ops-web 与 Pocket 补词条。H5 不用：顾客线上付的单里没有商品。
- 权限码、配置：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base/.../spi/product/StoreGoodsQuotePort.java` | 门店在售实物的现价。与建单比价同源 |
| 新增 | `shop-core/.../product/port/StoreGoodsQuotePortImpl.java` | 走 `GoodsQueryPort#bookingSnapshot` |
| 修改 | `shop-base/.../spi/product/GoodsTypes.java` | `physical(type)`：普通、生鲜 |
| 修改 | `shop-core/.../order/StoreOrderIndustryPolicy.java` | 加 `retailGoods` 开关与 `coreStock(caller, 行)`；锁与归还都问它 |
| 修改 | `StoreOrderServiceImpl`、`StoreOrderGate`、`StoreOrderSettlementServiceImpl` | 改按行判断 |
| 修改 | `StoreOrderRefundService.RefundableLine`、`ServiceLineRefunds` | 带出 `goodsType` |
| 新增 | `beauty-core/.../db/industry/beauty/V6__work_order_goods.sql` | 加列 |
| 新增 | `beauty-core/.../service/impl/WorkOrderGoods.java` | 解析、推状态 |
| 新增 | `beauty-api/.../UpdateWorkOrderGoodsReq`、`WorkOrderGoodsVO` | 契约；改数量放进现有的 `WorkOrderItemService`，和加项撤项共用取消旧单、重放判断 |
| 修改 | `StoreSaleCheckout`、`ServiceSubmissionServiceImpl`、`WorkOrderBillServiceImpl`、`WorkOrderItemServiceImpl`、`ServiceTaskWorkflowServiceImpl`、`WorkOrderQuery`、`BeautyMappers` | 见规则 |
| 修改 | Pocket `RemoteBeauty`、`ServiceOrderScreens`、`BeautyControllers`、`BeautyGlue`、`MixedRefund` 等 | B02 与退款页 |

美业独立部署时没有远程的门店订单客户端（现状如此），所以取价口子也不做远程版，两者以后一起补。

### 关键接口

```java
public interface StoreGoodsQuotePort {
    /** 本店在售实物的现价；没有、下架、不是本店的回 NOT_FOUND，不是实物回 GOODS_KIND_NOT_SELLABLE；停售只告知、不拒 */
    Quote get(String entityNo, String storeNo, String skuNo);
    record Quote(String skuNo, String goodsNo, String title, long priceMinor, boolean salePaused) {}
}
```

`goods` 列：`[{"lineRef":"BTGL…","skuNo":"…","quantity":2}]`。

## §5 对账三 · 实现 → 需求（测试）

没写类名的在 `WorkOrderGoodsIT`（连本机 MySQL，零售端口用替身），**只编译、没有跑**；带 ◌ 的也没跑。Pocket 的写明 Pocket。

| AC | 测试 |
|---|---|
| AC1 | `changingUnpaidGoodsCancelsTheOrderFirst`；`WorkOrderGoodsTest`；`BeautyNoIdPathTest`；Pocket `goodsAreSetByQuantity`、`productQuantityChangesAndDropsPendingCharge` |
| AC2 | `goodsAreBilledTogetherWithServices`；`StoreGoodsQuotePortImplTest` |
| AC3 | `outOfStockLeavesTheGoodsOnTheWorkOrder`、`pausedOrSoldUpGoodsAreRefusedWithoutBlockingTheServices`；宿主 ◌ `IndustryServiceOrderMysqlTest#goodsSoldWithServicesLockDeductAndRestoreStock`、`StoreOrderServiceImplIndustryCallerTest`；Pocket `goodsRefusalsTellTheCashierWhatToDo` |
| AC4 | `changingUnpaidGoodsCancelsTheOrderFirst` |
| AC5 | `goodsAddedAfterServiceAreBilledAloneAndMustBePaidBeforeClosing`、`nothingToBillIsRefused`；Pocket `goodsAddedAfterServiceAreChargedAlone`、`billedGoodsReuseTheirStoreOrder` |
| AC6 | `goodsAddedAfterServiceAreBilledAloneAndMustBePaidBeforeClosing` |
| AC7 | `refundingGoodsAndServicesDoNotAffectEachOther`；宿主 ◌ `IndustryServiceOrderMysqlTest#goodsSoldWithServicesLockDeductAndRestoreStock` |
| AC8 | `cancellingTheWholeVisitCancelsTheGoodsOrderToo` |
| AC9 | `goodsAddedAfterServiceAreBilledAloneAndMustBePaidBeforeClosing`、`WorkOrderBillServiceImplTest`；「收了款没用上」不列只有商品的单，没有单独的测试 |
| AC10 | Pocket `goodsAreSetByQuantity`、`MixedRefundTest#goodsSoldWithAServiceAreMarked`、`TradeCatalogMappingTest#onlyCountableGoodsOnSaleGoOnAServiceOrder` |

结果（2026-12-23，本机，只编译并跑改到的单元测试）：

- 宿主：全量编译通过；`StoreOrderServiceImplIndustryCallerTest` 8 条、`StoreGoodsQuotePortImplTest` 1 条过。`CoreIndustryNeutralTest` 2 条里 `industryWordsOnlyShrink` 没过，报的 7 个文件里没有本次新加的行业字样。
- 美业：全量编译通过；单元、装配、架构共 11 个类全过。
- Pocket：`feature:beauty` 全部、`feature:orders` 改到的、`app` 的商品映射都过；接口清单校验通过。
- **没有跑**：`WorkOrderGoodsIT`、`BeautySchemaMigrationIT`、宿主 `IndustryServiceOrderMysqlTest` 与 `StoreScopedDailyRoutesFlowTest`，留给统一的完整测试。
- **没有验证**：没连真后端，没在真机或模拟器上看过界面，V6 没有执行。

## §6 对账二 · 设计 → 实现

| 处 | 设计 | 实现 |
|---|---|---|
| 改数量的服务 | 单独一个 `WorkOrderGoodsService` | 放进 `WorkOrderItemService` |
| 件数上限 | 没提 | 一样 99 件；一张工单最多 50 行，超过回 `TOO_MANY_ITEMS` |
| 加商品时的检查 | 不查库存 | 照旧不查库存；下架、不是实物的当场拒绝 |
| 收银员的商品清单 | 从商品资料取 | 那个接口不给类型，服务会混进来；Pocket 按看板上的服务项目排掉，漏网的由后端拒绝 |
| 商品业绩 | 没提 | 工单不记谁卖的，Pocket 连后端时这部分不算给任何技师 |

## §7 确认与完成

设计里没有要用户拍板的，都照现有约定定，理由写在 §2。

## §9 遗留

- 启用零售试算的门店，单里不能带商品。目前没有门店启用。
- 美业独立部署时没有远程取价口子，和门店订单客户端一起补。现在是嵌入部署，不受影响。
- 门店启用零售试算后，按来源建单那条路对每一行都拦停售与限量，服务也在内；启用前要改成与这里一样按行分。
- 被拒时只说「有商品」停售或超限，不说是哪一件：送审只存一个码。
- 顾客在 H5 预约、付款时不能带商品。
- 谁推荐的商品没有记，做提成（F14）时再定。

## §10 上线

1. 先在 .61 执行 [V6](../../deploy/ume/beauty-goods-industry/README.md)（排在 V5 之后），新包启动时会核对这一列。
2. 再换后端包，最后发 Pocket。先发 Pocket 的话，只有加商品会报错。

回退：换回旧包即可。已经带了商品的单，旧包不显示也不拦关单；没付的先结掉或撤掉再换。
