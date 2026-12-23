# TDD-进销存为准时预售先入库再出库

状态：已实现（分支 `claude/retail-c9-stock-owner-58872e`，未合入、未部署）
关联需求：[零售-任务清单](零售-任务清单.md) G08 的后续；接着 [TDD-进销存为准时线上额度拦单](TDD-进销存为准时线上额度拦单.md) §2.5
创建：2026-12-23 · 最后更新：2026-12-23

库存以进销存服务为准时，预售商品卖不出去：下单要先在服务上占货，而预售的货还没到。用户 2026-12-23 定：**预售的货到了先入库，再从库存出库**。照此改成下单只占预售额度，入库后替订单占货，发货时出库。

## 验收标准

都以 `stock-authority=INVENTORY`、写回开关打开、门店开了库存同步为前提。

- AC1：Given 没有现货、预售额度 5 件 When 线上买 3 件 Then 能下单，占 3 件预售额度，不向服务占货；没付款取消就还回去。
- AC2：Given 现货够 When 下单 Then 走现货，不动预售额度。
- AC3：Given 几张已付款的预售单在等货 When 货入库 Then 先下单的先占，前一单占不到，后面的不越过。
- AC4：Given 订单里有预售的货没入库 When 发货、配送、核销或点送达 Then 拦下，提示先办入库。
- AC5：Given 货已入库、还没替订单占上 When 别人线上买 Then 能买的件数要减去欠预售单的。
- AC6：Given 预售单退款 When 货没入库 Then 退预售额度；When 货已占好 Then 放掉服务上的占用，变回现货，不再退额度。
- AC7：Given 发货后退货 When 收货 Then 现货与预售各按自己当初的占用收回。

不做：不改库表、不加对外接口与权限码、不改进销存服务；以平台库存为准时行为不变；柜台单不走预售。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1、AC2 | `RemoteInventoryStockPort#lockOnline`，占用在 `PresaleStockServiceImpl#hold` |
| AC3 | `PresaleArrivals#fill`，由 `InventoryWritebackService` 在过账事件与每晚重算时触发 |
| AC4 | `TradeStatusWriter#order`，判据 `StockPort#awaitingArrival` |
| AC5 | `RemoteInventoryStockPort#inStockOnline` |
| AC6 | `releaseAllocated`、`releaseAllocatedTo` |
| AC7 | `receiveReturn`、`restoreOriginal` |

**孤立项**：没有。

## §1 现状

- 服务预留时没货一律拒，没有「欠货」这种占用。
- 以平台库存为准时，`StockPortImpl#lock` 现货不够会退到预售额度；`RemoteInventoryStockPort#lock` 没有这一步。
- 上一篇 §2.5 说付款、发货、原单核对都要整张单与预留一致。查代码后更正：**那个核对只有柜台单结算在用**，线上单不经过它。线上单的库存动作都在 `StockPort` 里，所以本仓库内就能接上。

## §2 设计

### 2.1 一件预售走过的状态

记在已有的 `prd_stock_lock`，`presale=1`：

| 状态 | 含义 | 预售额度 | 进销存服务 |
|---|---|---|---|
| `LOCKED` | 下单，没付款 | 占着 | 没有 |
| `ALLOCATED` | 已付款，等货入库 | 占着 | 没有 |
| `CONFIRMED` | 货已入库，替它占好了 | 占着 | 已分配，发货时出库 |
| `RELEASED` | 取消或退款 | 已还 | 没有 |

### 2.2 下单

- 同一张门店订单里的同一件，整件走现货或整件走预售，不拆开。
- 先看现货，不够才用预售额度。先吃额度的话，采购会按虚高的数备货。
- 只有商品所属门店能用预售额度，与平台库存同一判据，收在 `PresaleQuotaReader`。
- 写回没开、门店没开同步、商品不归进销存管时，不接预售单：货入了库也没人通知，订单会一直等。

### 2.3 入库后占货

- 另起一个占用单号（由门店订单号与 SKU 算出，重试是同一笔），挂同一个门店订单号。下单那一笔的行不能再改；而服务的出库与整单释放按门店订单号找行，两笔会一起处理。
- 在算线上可卖之前先占，剩下的才放出去卖。
- 服务不可用时停下、不确认事件，下一轮重来。

### 2.4 发货

货离开门店的几步都经过 `TradeStatusWriter#order`，只在这一处拦，错误码 `PRESALE_NOT_ARRIVED`（20041）。

### 2.5 退款与退货

- 部分退款给的是累计件数。等货的行退掉几件就另记一行 `RELEASED`，已退多少由此算出，重复调用不多退。
- 退货时服务一次只认一个原占用单号，所以分开收。最后一份沿用原收货单号，按它查到「完成」时前面的也完成了。

### 2.6 已知边界

- 柜台不看欠预售单的件数。货入库到占上之间最多差一个拉取周期（默认每分钟），这期间柜台可能先卖掉。那张预售单会继续等下一批货。
- 替订单占货分「占」和「确认」两步。占成功后服务一直不可用、超过占用时限，那一笔会过期，再占会被拒，日志记 `[presale]` 错误，要人工处理。占货没回音时又恰好部分退款，也会这样。
- 送到自提点（`ARRIVED_AT_PICKUP`）不拦，交给顾客时（核销）才拦。
- 商家看不到哪些订单在等货，只在发货时得到提示。列表要不要显示另定。

### 2.7 模块设计

| 动作 | 路径（`backend/` 下） |
|---|---|
| 新增 | `shop-core/…/product/service/PresaleStockService.java` 与实现、`PresaleQuotaReader.java` |
| 新增 | `shop-gateway/…/invbridge/port/PresaleArrivals.java` |
| 修改 | `shop-gateway/…/invbridge/port/RemoteInventoryStockPort.java`、`OnlineQuotaPortImpl.java`，`InventoryWritebackService.java` |
| 修改 | `shop-core/…/trade/order/transition/TradeStatusWriter.java`、`product/port/StockPortImpl.java`（只把预售读法换成共用的） |
| 修改 | `shop-base/…/StockPort.java`、`OnlineQuotaPort.java`、`ErrorCode.java`，三份 `messages*.properties` |

## §5 对账二 · 设计 → 实现

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `presaleTakesTheQuotaAndReservesNothing`、`presaleNeedsAStoreThatHearsAboutArrivals` | 通过 |
| AC2 | `stockGoesFirst` | 通过 |
| AC3 | `arrivedGoodsGoToTheEarliestOrder`；`InventoryFeedPullJobTest` 守「先占货再算线上可卖」 | 通过 |
| AC4 | `VerifyBlockedByOpenAfterSaleTest#goodsNotYetArrivedCannotLeaveTheStore` | 通过 |
| AC5 | `owedGoodsAreNotSoldAgain` | 通过 |
| AC6 | `refundReturnsWhatWasTaken` | 通过 |
| AC7 | `returnsFollowTheOriginalReservation` | 通过 |

没写类名的都在 `OnlineLimitRemoteStockTest`：门店交易库用内存库加真事务，**进销存服务是替身**。服务端「按门店订单号出库、释放会一起处理两笔占用」只是读代码确认的，没有连真服务跑过。

一起跑的 25 个单元与约束测试类，23 个通过，共 118 条。不通过的 3 条与上一篇 §5 相同，点名的类这次也没碰。

没有跑：全量 Spring（先看 `InventoryRemoteStockAuthorityAssemblyTest`，新加的几个注入只有它能证明起得来）、真 MySQL、并发、连真的进销存服务。上线前要在测试环境走一遍：下预售单、付款、入库、发货、退货。
