# TDD-售后退款走统一退款单

状态：第 1–3 步已实现，开关默认关，已合入 v2、未部署；§2.8 当面收的现金进班次已实现，走同一个开关，2026-12-23 已合入 v2、未部署；§2.9 没发货的零售线上单只退款按行退一部分已实现，走同一个开关，2026-12-23 已合入 v2、未部署；§2.10 给店员看的几项已实现，2026-12-24 在分支上、未合入；§2.14 被拒原因的次序已实现，2026-12-24 在分支上、未合入；§2.15 柜台重退已实现，2026-12-24 在分支上、未合入；第 4 步以后未做。§7 第 1 项已定，其余待用户定
关联：[零售-任务清单](零售-任务清单.md) G33（差距 D49）、T3.18、T8.6；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md)；[TDD-订单改造C8-统一退款](TDD-订单改造C8-统一退款.md)；[TDD-付清后按商品种类交接](TDD-付清后按商品种类交接.md) 步骤 5；[TDD-退款后归还补全](TDD-退款后归还补全.md)
创建：2026-12-23 · 最后更新：2026-12-24

售后只决定要不要退、退多少；决定之后，由同一张门店退款单去执行、重试、落帐（用户 2026-12-22 定）。

**结论**

- **线上售后现在退不成钱。** 主应用接独立支付服务之后，售后自己的那套执行缺三样东西，普通线上单一建执行就失败，行业单停在等分账回退（§1.3）。文档早写过「独立部署下不可用」，但没有写进 D49。改走统一退款单，正好把它接通。
- **D49 说的「执行记在三处」不准。** `ord_refund_execution` 已经没人读写。售后与统一退款记在同一张 `ord_refund_obligation` 上，分裂的是写法、状态、执行器、恢复任务和落帐。
- **接起来不用改表。** 退款单上本来就有 `after_sale_no` 列，只是统一退款没写它。
- **分六步**（§2.3），前三步已做完。第 3 步带开关 `shop.trade.after-sale.unified-refund`，默认关；关着时售后照旧执行，统一退款有三处小改进（§2.5）。
- **两份报表已经改成一笔退款只算一次**（§2.7），开关打开前不用再改报表；还要做现场核对和真退一笔（§5.3）。

现状部分的证据都来自读代码（基线 `02defe2648`），没有连任何库，也没有跑过真实退款。`T/` 指 `backend/shop-core/src/main/java/ai/neargo/shop/trade/`，`GW/` 指 `backend/shop-gateway/src/main/java/ai/neargo/shop/`。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 售后退款成功只有一处收尾，几条路结果一致 | 第 1 步，`AfterSaleRefundCompletion` |
| AC2 | 售后同意后生成门店退款单，由它执行和重试 | 第 2、3 步，§2.5 |
| AC3 | 售后单看得到执行到哪、为什么失败，接口结构不变 | 第 2 步，§2.5 |
| AC4 | 同一笔钱不会被售后与统一退款各退一次 | 第 2 步，可退额只算一份，§1.5 |
| AC5 | 存量没做完的售后执行有去处 | 第 4 步，§2.6 |
| AC6 | 旧路 `POST /biz/payment/refund` 关掉 | 第 5 步 |
| AC7 | 「退款成功」的路径列全，供付清后交接的步骤 5 用 | §1.4 |
| AC8 | 店员看售后时知道现在能不能退、每行退多少、现金退了没有 | §2.10 |

**孤立项**：无。

## §1 现状

### 1.1 三条路的差别

| | 售后 | 门店统一退款 | 旧路 |
|---|---|---|---|
| 入口 | 买家申请、商家同意、确认收退货、平台裁决、系统退款，见 §1.2 | `POST /biz/store-orders/refunds`；行业端口 `IndustryOrderRefundPortImpl` | `POST /biz/payment/refund`（`GW/portal/biz/pay/BizPaymentController.java:244`） |
| 管哪些单 | 有支付组的线上单、行业先付单 | 零售门店单、旧人工收款单、餐饮先付单、到店服务单（`StoreOrderGate.REFUNDABLE`） | 任何支付单 |
| 谁定退多少 | 售后单核定金额，要等于 `BasicRefundPolicy` 按行算出来的 | 锁单后按每笔收款的剩余可退分配 | 调用方填 |
| 执行记在哪 | `ord_refund_obligation` 一行，编号 `RF-` 加售后单号，进度塞在 `result_json` | 同一张表，每笔收款一行，编号 `SRX…`；刷卡另记 `ord_terminal_refund` | 商城侧不记，只在 near-pay |
| 怎么调支付 | 先等分账回退，再走 `SettlePort` 或 `OrdinaryRefundPort` | `CollectionRefundPort`、终端退款、储值退回；现金直接记 | 直接调 near-pay |
| 成功落在哪 | `RefundResultServiceImpl#complete`，再到收尾 | `StoreOrderSettlementServiceImpl#applyRefund` | near-pay 回执进 `recordCollectionRefund`；没挂门店订单的不落帐 |
| 失败回到哪 | 售后停在退款中，执行记失败或不明 | 那一笔记失败，额度放开，换请求号可再退 | 报错给调用方 |
| 负数收款行 | **不写** | 写 | 挂了门店订单的写 |
| 库存 | `RefundResourceService` 按原扣减处归还；发了货没退回的不还 | `applyRefund` 归还；行业单不还 | 同统一退款 |
| 券与活动 | 整个支付组退完时直接调退券 | 营销收 `STORE_ORDER_REFUNDED` 事件自己退 | 同统一退款 |
| 重试 | `RefundRetryJob` | `StoreTerminalPaymentReconcileJob` 里的 `reconcile` | 无 |
| 发的事件 | `AFTER_SALE_REFUNDED` | `STORE_ORDER_REFUNDED` 与 `SUB_ORDER_REFUNDED` | 同统一退款 |

发票只收 `SUB_ORDER_REFUNDED`（`InvoiceRefundAdjustConsumer`，开关默认关），所以售后退款不会带动作废或折让。

### 1.2 售后有哪些地方会开始退钱

都在 `T/service/impl/AfterSaleServiceImpl.java`。`doRefund` **只做决定**：转退款中、建执行，不落帐。

| 入口 | 行 | 什么时候 |
|---|---|---|
| 买家申请，还没备货 | 486 | 直接退 |
| 系统退款 | 545 | 拼团没成、集单撤单、截单前取消 |
| 商家同意 | 806 | 仅退款且货不在途 |
| 商家确认收到退货 | 869 | 退货退款 |
| 商家确认退款 | 932 | 货在途的，签收之后 |
| 平台裁决退款 | 1466 | 不经 `doRefund`，直接建普通执行 |
| 积分单人工重试 | 1610 | 另建一张售后单 |

换货没有退钱的路：申请就拒绝，建执行时再拒一次。线下付款单的「商家线下退款登记」在状态机里有，没有代码走到。

平台裁决那条不看积分：积分单被裁决退款时建的是普通现金执行。积分单在新门店交易库上没有启用，先记在这里。

### 1.3 线上售后为什么退不成

`SettlePort` 在本仓库只有一个实现 `StandaloneSettlePort`（`GW/payclient/port/`），下面几个方法它没有覆盖，用的是接口默认值：

| 单子 | 走到哪一步停下 | 依据 |
|---|---|---|
| 普通线上单 | 建执行时查原付款，默认返回空，执行**一建出来就是失败** `ORIGIN_PAYMENT_MISMATCH`；恢复任务不再动它，售后一直停在退款中 | `SettlePort#refundOrigin`；`RefundPreparationServiceImpl#freezeSource`；`RefundExecutionStore#claim` |
| 行业单 | 查得到原付款；等分账回退时默认返回否，每两分钟重试一次，永远 `REVERSE_UNCONFIRMED` | `SettlePort#prepareRefundReversal`；`BasicRefundExecutionServiceImpl#dispatch` |
| 行业单，假设过了上一步 | near-pay 收单 v2 的退款结果不带到账时间，落帐要求必须有，报冲突：钱退了，售后转不成已退款 | `AcquiringRefundPort#outcome`；`RefundResultServiceImpl#complete` |

已有的流程测试 `OnlineAfterSaleStockFlowTest` 把这三处都换成了替身，所以没有暴露。统一退款对线上付的钱走 `CollectionRefundPort#refundOnline`，不经过这三处，到账时间缺了就用当前时间。

**推论（要现场核对，§5.3）**：独立支付形态下，这条路没有真正退出过钱。

### 1.4 「退款成功」的路径清单

付清后交接的步骤 5 要在退款成功处调 `sync`，接在下面三处就全了：

| 收尾的地方 | 哪些路走到这里 | 份数什么时候记好 |
|---|---|---|
| **`AfterSaleRefundCompletion#complete`**（第 1 步新收成的一处） | 1 普通单一次收尾：`RefundResultServiceImpl#complete` → `finish`<br>2 普通单等权益结清：`#closePending` → `finish`（`shop.refund.closure.enabled`，默认关）<br>3 积分单一次收尾：`AfterSaleServiceImpl#finishPointsRefund`，有现金与零现金两支<br>4 积分单等权益结清：`#recoverPointsClosure`，同样两支 | 调用之前已记在 `ord_item`。第 2、4 条是先记份数、过一会儿才收尾 |
| **`StoreOrderSettlementServiceImpl#applyRefund`** | 现金、储值、刷卡、收款单、线上原路退；餐饮按菜退、到店服务按行退、行业端口；终端直接发起的退款与 near-pay 回执 | `closePlans` 之后。餐饮按菜退在定计划时就占住，失败不放 |
| **`StoreOrderSettlementServiceImpl#refundCash`** | 旧的现金整单退 | 不记份数，订单直接转已退款 |

- 按行、整单、合并付款里的一张，都是上面这些路的不同参数，没有另外的成功出口。
- `closeRefund` 会补记份数，不发事件：先退成、后补上份数的单，`sync` 也要能在这里被带到。建议步骤 5 把它一起接上。
- 退回异常收款（`recordReturn`、`recordLateOnlineReturn`）不算订单退款，不要接。

### 1.5 顺带看到的缺口

- **两条路的可退额互相看不全**：统一退款会扣掉售后在途的金额（`StoreOrderRefundMapper#afterSaleRefunds`），售后不看统一退款在途的。餐饮、到店服务的先付单两条路都能走。现在售后退不成，所以不会真的多退；**单独把售后执行修通，这里就会变成多退的口子**。
- **部分退款后，订单上的付款状态最多晚一分钟**：售后不刷新投影，等每分钟的兜底任务。全部退完的不受影响。

### 1.6 旧表与旧路

- `ord_refund_execution`：2026-12-03 起没人读写（`3c8ae13bf`）。门店交易库没有这张表，旧主库由 V415、V476 建。代码里只剩实体名和 `@TableName` 注解，那个类现在只用来在内存里传值。
- `shop.pay.order-refund-only`：默认关，仓库里没有哪个配置打开过，线上取值没核。打开后**只拦属于门店订单的收款**，报 `STORE_ORDER_REFUND_REQUIRED`；没有门店订单的支付单照旧放行。所以开关本身不能把旧路整条关掉。
- 旧路的调用方：Pocket 的支付单详情退款（`RemoteOrders.kt:347`，main@`0cd5803d`）还在直接调；ai-shop 的 `b-app` 里有封装。`checkout-h5`、`c-app`、运营端没有调用。

## §2 方案

### 2.1 目标形态

![目标形态：售后只做决定，退款执行都走一张门店退款单](diagrams/after-sale-unified-refund.svg)

售后单不存执行状态，只存自己的决定与结果。`ord_refund_execution` 不在目标形态里，`RF-` 写法最后也没有了。

### 2.2 售后怎么接上退款单

- **关联**：退款单每行写 `after_sale_no`（现有列）。请求号由「售后单号 + 第几次」算出，同一次重放还是同一张退款单。
- **看进度**：售后详情里的 `refundExecution` 结构不变，改为从退款单各笔汇总：有失败的报失败和原因，有在途的报处理中，全部退成报成功。
- **库存**：退款单带售后单号时，`applyRefund` 不自己还库存，由售后按「没发货，或退回来且允许上架」决定。照搬现在的整单归还，会把没退回来的货也加回去。
- **收尾**：同一个落帐事务里，全部退成后调 `AfterSaleRefundCompletion`。部分笔失败时售后留在退款中。
- **权限**：执行权限来自售后决定，不再要求店员另有退款权限。

### 2.3 分步

每步单独上线、单独回退。

| 步 | 做什么 | 改表或迁数据 | 现场核对 | 风险 | 怎么退 |
|---|---|---|---|---|---|
| **1** 收尾收成一处（**已实现**） | 售后四条成功路径都走 `AfterSaleRefundCompletion` | 无 | 无 | 低，行为不变 | 回退代码 |
| **2** 退款单认得售后（**已实现**） | 加「按售后退」的内部入口：写 `after_sale_no`、放行线上零售单、按 §2.2 处理库存与收尾、可退额只算一份；`refundOnline` 现在写死按行业单查支付类型，要改成按单子传。细节见 §2.5 | 无 | 无 | 中，要碰 `applyRefund` | 回退代码 |
| **3** 新决定走退款单（**已实现，开关关着**） | 加开关 `shop.trade.after-sale.unified-refund`，默认关。打开后，新的决定生成退款单；已有 `RF-` 执行的不变 | 无 | 报表已改（§2.7）；§5.3 的两条语句；测试商户真退一笔 | 高，线上售后第一次真的退钱 | 关开关。已经生成的退款单由统一退款做完，不受影响 |
| **4** 存量过渡 | 见 §2.6 | 改数据，由程序逐张做，不写迁移 | 先跑 §5.3，再逐张对 near-pay | 高，做错会重复退 | 已重新发起的不能退回；所以逐张、先核后做 |
| **5** 关旧路 | Pocket 支付单详情改走预览加统一退款；然后打开 `shop.pay.order-refund-only`；没有门店订单的支付单按 §7 第 5 项定 | 无 | 旧版 Pocket 已经没人用；near-pay 有没有还在退的 | 中，旧版 App 会退不了 | 关开关 |
| **6** 删旧执行 | 删 `BasicRefundExecution*`、`RefundPreparation*`、`RefundResult*`、`RefundFinancialOwner*`、`CanonicalRefundExecutionJournal`、`OrdRefundExecution` 及 `RF-` 的读写；`RefundRetryJob` 只留积分单；旧表随旧主库退役 | 门店交易库无；旧主库的表另行安排 | 没有未了结的 `RF-` 行 | 中 | 回退代码，历史行不删 |

先后：2 依赖 1，3 依赖 2，4 依赖 3，6 依赖 4。5 独立，随时可做。

**步骤 2 和 3 分开**，是因为 2 可以只靠测试验证，3 才第一次动真钱。

### 2.4 为什么第 1 步是它

- 它是第 2 步的接口：退款单退成后要叫售后收尾，先得有一个可以叫的地方。
- 不改表、不迁数据，结果逐项相同，回退就是回退代码。
- 立刻有用：付清后交接的步骤 5 原来要在售后里找四处接，现在一处。
- 没有选「两处落帐合成一处」当第 1 步：售后不写负数收款行，统一退款写；库存的归还规则也不同。直接合会改变结果。
- 没有选「先把售后执行修通」：§1.5 的多退口子要先堵上，而且修的是要删的代码。

第 1 步的契约：端点、库表、权限码、词条、配置都没有动。

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `T/order/aftersale/AfterSaleRefundCompletion.java` | 售后转已退款、放开占位、订单转已退款、发事件 |
| 修改 | `T/order/refund/service/impl/RefundResultServiceImpl.java` | `finish` 改调它，只留打印 |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | `settleRefundTerminal` 改调它，只留退券与小票 |
| 新增 | `AfterSaleRefundSuccessPathsTest`、`AfterSaleRefundSingleCompletionTest` | 钉住各条路的结果；守住只有一处 |

保留了一处原有差别：订单已不在能转已退款的状态时，积分单跳过、照样收尾；普通单报错、整笔回滚。

### 2.5 第 2、3 步怎么做

契约：没有动端点、库表、权限码、词条。新增一个配置键，内部端口 `CollectionRefundPort#refundOnline` 多一个参数。

**方案行。** 同意退款的那个事务里，在 `ord_refund_obligation` 写一行，`kind='AFTER_SALE'`，编号 `ASR-` 加售后单号。它冻结退哪几件、退多少、还不还库存，并记已经发起过几次。同一个事务里定好退款单 `SRX…`，提交后才去退钱。

| 方案行状态 | 含义 | 下一步 |
|---|---|---|
| `PENDING` | 等钱退成 | 落帐时看各次退款加起来够不够，够了就收尾 |
| `PROCESSING` | 钱已退，库存与券待归还 | 提交后立刻做；做不成两分钟后由对账任务再做 |
| `SUCCEEDED` | 都做完了 | 可以再开下一张部分退款 |

- **退款号** 由「售后单号 + 第几次」算出，重放还是同一个，按编号直接查，不扫表。
- **用哪几笔收款**：只用不要人在场就能退回去的，即线上付的、收款码与付款链接、储值；线上单当面收的现金，有店员在场时也退（§2.8）。柜台登记的现金与刷卡不替售后退。
- **钱不够退时不撤回商家的同意**：留一笔失败的记录，售后停在退款中，进度里看得到原因。
- **明确失败后停下**，由运营在售后单上点「恢复」，用新的退款号只退还差的部分；有在途的时候点了也不会多发。结果不明的不算失败，由每分钟的对账用原退款号再问。
- **钱退成了但记账没成**：保持处理中，由对账用原退款号补记，不标失败。原来会标失败，人再点一次就会多退；这一处改在统一退款里，店员退款也受益。
- **可退额**：两条路都从 `StoreOrderRefundServiceImpl#sources` 算，在同一把订单锁里。售后等钱期间，店员不能再按行退同一张单。
- **台币**：每次退整元，零头留到最后一次（`BasicRefundPolicy#payable`）。开关开着时，申请那一刻存的就是整元金额。
- **库存**：还不还照旧规则（`AfterSaleRestock`，从旧执行里原样提出来共用）。落帐处认出是售后退的，就不再整单归还。
- **事件**：售后来的只发 `AFTER_SALE_REFUNDED`，不发 `STORE_ORDER_REFUNDED`；`SUB_ORDER_REFUNDED` 照发，发票因此能跟着作废或折让。
- **分账回退**：由支付服务随退款做，方案一建就把售后单的 `split_reversed` 置真，运营的「待回退」列表里不会出现它。
- **线上零售单能落帐**：落帐处的条件放宽到 `StoreOrderGate#REFUND_RECORDABLE`；店员能不能发起退款仍看 `REFUNDABLE`，没有放宽。

**开关** `shop.trade.after-sale.unified-refund`，默认 `false`，改了要重启。

| 动作 | 结果 |
|---|---|
| 打开 | 之后的退款决定走退款单；已有 `RF-` 执行的照旧 |
| 再关掉 | 新的决定回到旧路；已经建了方案的仍由退款单做完 |
| 打开前申请、打开后才同意的台币部分退 | 金额带零头的也认，按能退的整元退 |
| 打开时申请、关掉后才同意的台币部分退 | 存的是整元，旧路按分核对会报金额不符，要买家重新申请 |

**开关关着时也会变的三处**，都在统一退款里：

- 记账没成的退款保持处理中，不再标失败。
- 线上付的钱按单子是行业单还是零售单去查支付单，原来一律按行业单查。
- 线上单的退款流水记得进去了，原来报「没有这张单」。

**改动清单**

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `T/order/aftersale/AfterSaleStoreRefunds.java` | 入口：建方案、发起、重试、进度；读开关 |
| 新增 | `T/order/aftersale/AfterSaleRefundSettlement.java` | 钱退够后记份数、收尾，提交后归还库存与券 |
| 新增 | `T/order/aftersale/AfterSaleRefundPlan.java`、`T/order/mapper/AfterSaleRefundMapper.java` | 方案的内容与读写 |
| 新增 | `T/order/aftersale/AfterSaleRestock.java`、`AfterSaleResourceReturn.java` | 还不还库存、怎么还，从旧执行里提出来两边共用 |
| 修改 | `T/order/refund/service/BasicRefundPolicy.java` | 台币整元；部分退过之后还能再退 |
| 修改 | `RefundPreparationServiceImpl`、`RefundResourceServiceImpl` | 改用上面提出来的两个类，行为不变 |
| 修改 | `T/service/StoreOrderRefundService.java` 与实现、`T/mapper/StoreOrderRefundMapper.java` | `planAfterSale`、`executePlanned`；写 `after_sale_no`；对账带上库存补偿；记账没成不标失败 |
| 修改 | `T/service/impl/StoreOrderSettlementServiceImpl.java`、`StoreOrderGate.java` | 落帐后给售后收尾；售后退的不还库存、不发门店退款事件 |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | 接上入口、进度、恢复；卡单任务不替它建旧执行 |
| 修改 | `CollectionRefundPort`、`GW/paybridge/StoreOrderCollectionRefunds.java` | 行业单与零售单由调用方传，不再写死按行业单查 |

### 2.6 存量过渡

按执行停在哪里分，**不靠状态名判断钱有没有出去**：

| 停在哪 | 钱 | 怎么办 |
|---|---|---|
| 没有执行行，或 `ORIGIN_PAYMENT_MISMATCH`，或还在分账回退阶段（`phase=REVERSAL`） | 代码上还没走到请求退款 | 旧行置 `ABANDONED`，重新生成退款单。由运营在售后单上点「恢复」逐张做 |
| 已到退款阶段（`phase=CASH`），没成功 | 可能已出去 | 用旧编号 `RF-…` 到 near-pay 查。成了的补落帐，明确失败的重新发起，查不清的留人工 |
| 已成功，权益或库存没了结 | 已出去 | 由旧恢复任务做完，不搬 |

不批量自动重发：停了很久的售后，商家可能已经用别的办法退给买家了。

### 2.7 报表里一笔退款只算一次

**原来为什么会算两遍。** 统一退款单替售后退成一笔，库里有两处记录：售后单 `ord_after_sale`（`refund_minor`、`refunded_at`），和一行负数收款 `ord_payment`（来源 `ONLINE`、用途 `REFUND`）。两份报表都是两边各取一次再相加：

| 报表 | 从收款记录取 | 从售后单取 |
|---|---|---|
| 经营汇总 `MoneySummaryServiceImpl` | `MoneySummaryMapper#payments` | `#onlineRefunds` |
| 经营日报 `MerchantOrderServiceImpl#addRefunds` | `MoneySummaryMapper#storeRefunds` | 直接查售后单 |

旧执行（`RF-`）不写负数收款行，所以开关关着时没有这个问题。

**改法。** 从售后单取的那一边，排除由统一退款单退的。条件只写一处：`AfterSaleRefundMapper.REFUND_IN_PAYMENTS`，即这张售后有 `kind='AFTER_SALE'` 的方案行，且金额大于 0。

- 按售后单号认，不比金额和时间。同一张单同一刻退两笔一样多的，不会被当成一笔。
- 看有没有方案，不看开关。开关开过又关掉，走过新路的售后仍然只算一次。
- 零元售后没有收款行，照旧从售后单数一笔。
- 日报拿不到收款记录的部署（`MoneySummaryMapper` 没装配）不排除，那时售后单是唯一来源。

**开关打开后，数字有三处与原来的口径不同，都是跟着收款记录走：**

- 归在钱退成的那一天，按每笔收款行的时间，不是售后收尾的时间。
- 一张售后分几笔收款退的，日报的退款笔数按收款行数，与门店退款现在的数法一样。
- 用储值付的，汇总里记在 `STORED_VALUE` 那一行，不再记成 `ONLINE`；合计不含储值，与门店单一致。

### 2.8 线上单当面收的现金，退的时候进班次

**原来怎样。** 线上单当面付款，店员确认收款，`ord_payment` 多一行 `request_key='GROUP:'` 加合并支付单号的现金，进了确认人的班次。售后退这张单时，两条路都没有退这笔现金，也就没有流水：

| 开关 | 走到哪 | 结果 |
|---|---|---|
| 开 | 统一退款单找不到能退的收款 | 失败 `PAY_REFUND_EXCEEDS`，停在退款中 |
| 关 | 旧执行找不到原支付 | 失败 `ORIGIN_PAYMENT_MISMATCH`，停在退款中 |

店员私下把钱退给顾客，系统不知道，班次的应有现金就多出这一笔。

**现在怎样**（开关开着时）。店员在售后单上点同意、确认收货或确认退款，这笔现金就由这位员工退：

- **走柜台现金退款那一段**：统一退款单拆出一笔 `CASH`，写一行负数 `ord_payment`，时间是 UTC。没有另写一套。
- **进退款人的班次**：退款人当时开着的班次；不是收款人的班次。没有开着的班次照样记，日结列在「未归班现金」，与柜台现金退款一样。
- **没有店员在场就不退**：买家未备货自动退、系统退、平台裁决、运营点「恢复」，都留一笔失败的记录，停在退款中；店员再点「确认退款」才退、才记。
- **只记一次**：同一退款号重放不再写第二行。
- **只退这张订单的份**：一笔付款可能盖几张门店订单，每张最多退自己的应付，已退的也各算各的。
- **买家时间线**：全是现金时写「现金已当面退回」，不写「原路退款」。

员工号另外传（`AfterSaleRefund#cashierNo`），因为售后时间线上商家的操作人记的是商家号，按它找不到班次。

**没有做**：旧路不修。它将来要关，而且没有退现金这一支，要修等于再写一套。已经建过 `RF-` 的售后，打开开关后也不会自己转过来，随第 4 步处理。

**改动清单**

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `T/mapper/OfflinePaymentMapper.java` | `groupCashSource`：按订单找这笔现金、可退与已退 |
| 修改 | `T/service/StoreOrderRefundService.java` 与实现 | `cashierNo`；有店员时把这笔现金算进可退的收款 |
| 修改 | `T/service/impl/StoreOrderSettlementServiceImpl.java` | 落帐核对实收时算上这笔现金 |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java`、`T/order/aftersale/AfterSaleStoreRefunds.java` | 商家决定时带上登录的员工 |
| 修改 | `T/order/aftersale/AfterSaleRefundSettlement.java`、`T/order/mapper/AfterSaleRefundMapper.java` | 时间线文案 |

### 2.9 线上单只退款，按商品行退一部分

场景 GS-29。档位 1：没有加端点、字段、库表、错误码、配置；`POST /mp/order/{orderNo}/after-sale` 原来就收 `items`（行与件数），变的是哪些单会受理。走同一个开关，关着时照旧拒绝。

**原来差在哪**（2026-12-23 读代码重核）

- 申请的入口、按行算钱、售后行落库、统一退款单退一部分，都已经有了。顾客不能自己填金额：给了就必须等于按行算出来的数。
- 卡在两道判断。一道要求单上有商家券、而且每行都记了券额；另一道是有优惠的单也要对得上这份券额。`ord_item.coupon_share_minor` 现在没有代码写，所以**带券的新单同样退不了一部分**，不只是文档说的「不带券的单」。
- 放开之前还有一处会出错：付款后只占着货、发货才出库的单（库存流程第二版），退一件会把整张单占着的货都放掉。

**按已有口径做的**

| 问题 | 做法 | 依据 |
|---|---|---|
| 一行退多少 | 行实付 `paid_share_minor` 按件数累计向下取整；优惠已摊在里面，不再分一次 | [TDD-柜台按商品退](TDD-柜台按商品退.md) §2 |
| 运费 | 没发货时，退完最后一件才连运费一起退 | [TDD-订单状态机](TDD-订单状态机.md) §2C |
| 同一行分几次退 | 可以，合计与一次退完相同；上一张的钱、库存、券没了结时不能开下一张 | 同上 §2C；§2.5 |
| 券 | 退一部分不退券；合并付款里每张单都退完才退 | [TDD-柜台按商品退](TDD-柜台按商品退.md) §2 |
| 台币零头 | 每次退整元，零头留到最后一次 | §2.5 |

**算例**（单位分，台币）：A 两件原价 2000、实付 1800，B 一件原价 1000、实付 900，优惠 300，运费 100，共付 2800。

| 次序 | 退什么 | 退多少 | 退完后订单 |
|---|---|---|---|
| 1 | A 一件 | 900 | 部分退款，仍待发货 |
| 2 | A 一件、B 一件 | 900 + 900 + 运费 100 = 1900 | 已退款，合计 2800 |

**这次放开的单**：零售、线上自助下单、还没发货、申请的是只退款。当面收的现金也可以退一部分，由点同意的店员退（§2.8）。下面几种照旧拒绝：

- 用了积分的、行业单、柜台单。柜台单由店员在柜台按商品退。
- 有实付为 0 的行（赠品）的。只退付了钱的、留下赠品该怎么办还没定，见 §7。
- 已经发货的，包括「没发货时退过一件、剩下的发了货」的。后一种在放开之前不会出现；现在会，而且剩下的货**不能再走售后**，要先定口径，见 §7。
- 付款后只占着货、库存又在本地的。本地库存放不了一部分占用。

**改动清单**

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `T/order/aftersale/AfterSaleStoreRefunds.java` | `refundsLines`（§2.12 起叫 `lineRefundBlock`）：哪些单能退一部分；定方案时写明放掉几件 |
| 修改 | `T/order/aftersale/AfterSaleRestock.java` | `releaseTargets`：每个 SKU 累计放掉几件 |
| 修改 | `T/order/refund/service/BasicRefundPolicy.java`、`AfterSaleRequestPlanner.java` | 能退一部分的单只认行实付，不再要求逐行券额 |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | 申请时问一次 `refundsLines` |

### 2.10 给店员看的：能不能退、退多少、等不等收现金

零售 §68.3 #2，Pocket 接售后时缺的几项。档位 1：加可空字段与一个错误码，没有加端点、权限码、库表、配置。

**现在能不能退。** 商家看单张（`by-order`、详情）与待办（`worklist`）时，每条售后多一个 `staffRefund`：

| 字段 | 含义 |
|---|---|
| `allowed` | 店员现在点同意、确认收货或确认退款，走不走得下去。退货退款的「同意」只是让买家寄回，也算走得下去 |
| `reason` | 走不下去的原因，走得下去时不出现 |

| `reason` | 什么时候 |
|---|---|
| `REFUND_OFF` | 开关关着，这张也不是关之前就由统一退款单退着的 |
| `REFUND_IN_PROGRESS` | 退款正在办，等结果 |
| `FORMER_REFUND_FAILED` | 旧执行（`RF-`）退失败，店员再点也不会重新退；开关开着也一样，随 §2.6 处理 |
| `WAITING_RETURN` | 等买家寄回 |
| `PLATFORM_DECIDING` | 平台裁决中 |
| `NOT_STAFF_STEP` | 协商中、线下退款登记中 |
| `EXCHANGE` | 换货不退钱 |
| `TIMES_CARD_USED` | 单里的次卡用过了 |
| `ENDED` | 已退款、已驳回、已关闭 |

- **走哪条路只判一次**：`AfterSaleServiceImpl#routeOf`。真正退的时候（同意、确认收货、确认退款、平台裁决）与这个字段问的是同一个方法；开关与「已经由统一退款单退着」在 `AfterSaleStoreRefunds#takes`。次卡用的就是放款前那一关。
- **只给提示，不多拦一道**：开关关着时点同意，服务端照旧受理、走旧执行、停在退款中，与以前一样。要不要直接拒绝见 §7。
- **不预先判收款够不够**：退了才知道，看 `refundExecution.errorCode`。
- 顾客端、旧的整列（`GET /biz/after-sale`）、同意等动作的返回里没有这个字段。

**这次退多少。** 三个字段，端上不用自己算：

| 字段 | 含义 | 取自 |
|---|---|---|
| 售后 `returnItems[].amountMinor` | 这一行这次退多少，不含运费 | 申请时存下的 `ord_after_sale_item.refund_minor` |
| 售后 `refundFreightMinor` | 这次一并退的运费；0 = 不退运费；算不出来时不出现 | 已定方案的读方案（`AfterSaleRefundPlan`）；没定的调定方案的同一段 `select`，不锁单 |
| 订单行 `items[].itemId` | 订单行号，与 `returnItems[].itemId` 是同一个 | `ord_item.id`，只在商家端给 |

- 台币只退整元，所以「各行之和 + 运费」可能比 `refundMinor`（或 `approvedMinor`）多出不到一元，零头留到最后一次退。**实际退款额以 `approvedMinor`、`refundMinor` 为准。**
- `refundFreightMinor` 与 `staffRefund` 出现在同样的几个接口；`amountMinor` 跟着 `returnItems` 走，顾客端也有。

**当面收的现金退了没有。** 要退的有一部分是当面收的现金、而这次没有店员在场时，原来报 `PAY_REFUND_EXCEEDS`，与「可退的不够」分不开。现在：

| 情形 | `refundExecution.status` | `errorCode` | `cashReturnStatus` |
|---|---|---|---|
| 等店员确认退款、退现金 | `FAILED` | `AFTERSALE_CASH_RETURN_REQUIRED`（20045，新增，三语文案齐） | `PENDING` |
| 店员已退现金，其余也退完 | `SUCCEEDED` | 无 | `RETURNED` |
| 店员已退现金，另一笔线上退款失败 | `FAILED` | 那一笔的失败码 | `RETURNED` |
| 加上现金也不够退 | `FAILED` | `PAY_REFUND_EXCEEDS` | 不出现 |
| 这次不用退现金 | 照旧 | 照旧 | 不出现 |

- `cashReturnStatus` 与旧执行的 `cashStatus` 无关，那个字段留给结清进度。
- 判断只在 `StoreOrderRefundServiceImpl#planAfterSale` 一处：自己能退回去的不够、加上当面收的现金就够，才报新码。
- 柜台登记的现金仍不替售后退（§2.5），那种报 `PAY_REFUND_EXCEEDS`。
- 改之前已经失败的那几笔，存的还是旧码；店员再点一次确认退款就按新的走。

**改动清单**

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `T/order/aftersale/StaffRefundBlock.java`、`CashReturnStatus.java` | 两个枚举 |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | `routeOf` 走哪条路只判一次；商家看的几个返回加字段 |
| 修改 | `T/order/aftersale/AfterSaleStoreRefunds.java` | `takes`、`freightMinor`；进度带现金退了没有 |
| 修改 | `T/service/impl/StoreOrderRefundServiceImpl.java`、`RefundFailMessages.java` | 等店员退现金单独一个码 |
| 修改 | `T/dto/AfterSaleVO.java`、`T/dto/OrderVO.java`、`T/service/impl/MerchantOrderServiceImpl.java` | 字段；订单行给行号 |
| 修改 | `ErrorCode.java`、三份 `messages*.properties` | `AFTERSALE_CASH_RETURN_REQUIRED` |

### 2.11 退成之后，前一次的失败不再列（D36）

2026-12-24。档位 0–1：改一条查询，没有动端点、字段、库表、错误码、配置。来源：[零售-核心链路验证](零售-核心链路验证-2026-12-23.md) §10.4。

**原因。** 与验证文档说的一致。售后每次再退都用新的退款号（§2.5），每次在 `ord_refund_obligation` 留自己的行。买家未备货时申请，系统先自动退一次；现金要等店员（§2.8），留一笔 `FAILED`。店员来退成了，成的是第二个退款号，第一笔没有人动它。退款单列表 `GET /biz/store-order/refund/list` 按退款号一行一行列，同一笔钱就出现两次，「要處理」里那条永远消不掉。售后待办（`REFUND_FAILED`）看的是方案行，没有这个问题。

**做法。** 再退的金额就是没退成的那部分，所以后一次一发起，前面失败的几笔就由它接手。列表不再列「失败、而且同一张售后后来又发起过」的那几笔（现在与柜台重退的规则在同一处，见 §2.15）。

| 情形 | 列表里 |
|---|---|
| 第一次失败，还没再退 | 列第一次，失败 |
| 第二次也失败 | 只列第二次，失败 |
| 第二次退成 | 只列第二次，已退 |
| 第一次两笔成了一笔，第二次补另一笔 | 第一次只剩成的那笔，已退；第二次已退。合计正好 |
| 不是替售后退的 | 不变 |

- **读的时候认，不改数据**：失败的行与原因留在库里，已经留下的旧行不用处理。没有改成 `SKIPPED`，因为按 near-pay 退款单号找订单（`payRefunds`）要认失败的行。
- **店员在柜台自己发起的**：这次没有做，后来在 §2.15 补上。

### 2.12 不能只退一部分时，说清是哪一种原因（D39）

2026-12-24。档位 1：加五个错误码与三语文案；没有动端点、字段、库表、权限码、配置。来源：[零售-核心链路验证](零售-核心链路验证-2026-12-23.md) §10.4。

**原因。** 与验证文档说的一致，而且不止那两种。§2.9 只有一个「能不能」的判断，不能时与「金额对不上」共用 `AFTERSALE_AMOUNT_INVALID`（20011），买家看到的是「退款金额不正确」，照着改金额也没有用。

**现在。** `POST /mp/order/{orderNo}/after-sale` 只退一部分被拒时：

| 错误码 | 什么时候 | 买家能怎么办 |
|---|---|---|
| `AFTERSALE_LINES_NOT_OPEN`（20046） | 统一退款开关关着，或不是零售的线上单 | 整单退 |
| `AFTERSALE_LINES_FREE_ITEM`（20047） | 有实付为 0 的行（赠品） | 整单退 |
| `AFTERSALE_LINES_POINTS_USED`（20048） | 用了积分 | 整单退 |
| `AFTERSALE_LINES_STOCK_RESERVED`（20049） | 占着货没出库，库存又在本地 | 整单退 |
| `AFTERSALE_LINES_REFUND_ONLY`（20050） | 能按商品退，但选的是退货退款，而货还没发 | 改选「仅退款」 |

- **判断没有变**：原来受理的还受理，原来拒的还拒，只是说清原因。几种同时成立时只报一种：先积分，再按上表从上到下。
- **判断仍只有一处**：`AfterSaleStoreRefunds#lineRefundBlock`（原 `refundsLines`），不能时给出原因。积分与退货退款两种是申请时才知道的，在 `AfterSaleServiceImpl#lineRefundBlock` 加上。
- **照旧的几种**：金额或件数对不上仍是 20011；已发货 20004；过了售后期 20012；渠道不支持部分退 20013（原来比上面几种先判，§2.14 改成后判）；上一张没了结 10409。
- **店员在柜台按商品退不受影响**，仍按 [TDD-柜台按商品退](TDD-柜台按商品退.md) 回 20011。
- 旧版的端不认得新码时，显示服务端给的文案即可。

### 2.13 收到退货逐件写能不能再卖，库存照着加回（D34）

零售核心链路验证 D34（2026-12-24）：店员收到退货选「可以再賣」，钱退了，库存没加回。档位 1：一个已有字段在更多订单上生效，写一列原来没写的 `disposition`；没有加端点、字段、权限码、迁移。

**两边现在怎么说。**

| 谁 | 送什么、认什么 |
|---|---|
| Pocket（`RemoteAfterSale#receive`） | 只送 `receiptNo` 与逐件的 `lines[{itemId, receivedQty, quality}]` |
| 接口契约（`docs/api/openapi-b.yaml` 的 `ReceiveReturnReq`、b-app） | 同上，没有 `restockApproved` |
| 后端，走库存流程第二版的单 | 认逐件的 `quality`，收货时就入库 |
| 后端，其余的单 | 收下 `lines` 但不看，只认旧字段 `restockApproved`；没送就当「不能再卖」 |

**结论：改后端，Pocket 不用改。** 契约写的就是逐件品质，一张单里也可能有的能再卖、有的不能；整单一个 `restockApproved` 说不清。

**怎么做。**

| 情形 | 处理 |
|---|---|
| 送了 `lines` | 不管哪一版都逐件认，并用同一套核对：行要在这张售后里、件数要等于申请的件数、品质只能是 `SALEABLE` 或 `UNSALEABLE`，否则 `BAD_REQUEST` |
| 没送 `lines`（或是空的），只送 `restockApproved` | 照旧：真 = 全部加回，假 = 都不加 |
| 两个都送 | 以 `lines` 为准 |
| 第二版的单没送 `lines` 或收货单号 | 照旧 `BAD_REQUEST` |

- **记在哪**：`ord_after_sale_item.disposition`，能再卖记 `RESTOCK`，不能再卖记 `LOSS`。列与这两个值早就有，交易库基线就带。售后单上的 `restock_approved` 仍写，意思是「至少有一件能再卖」。
- **加回哪几件只写一处**：`AfterSaleRestock#needs` 去掉记了 `LOSS` 的行。统一退款单、旧执行、积分单三条路都问它；积分单原来自己抄了一份，一起收回来。没记过的（旧字段、以前的售后）全部算能再卖，与以前一样。
- **怎么加回没变**：仍是退成之后经 `StockPort#restoreOriginal` 还到原来扣的地方，不直接写进销存的表。第二版的单收货时已经入库，不会再加一次。
- 已经退完的旧售后不会补加，要店员手工改库存。

**改动清单**

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | `confirmReturnInternal`：送了 `lines` 就逐件认 |
| 修改 | `T/order/refund/port/AfterSaleLineStore.java`、`impl/MybatisAfterSaleLineStore.java`、`T/order/entity/OrdAfterSaleItem.java` | 写、读每行能不能再卖 |
| 修改 | `T/api/biz/BizAfterSaleController.java` | `lines` 是空数组时按没送处理，走旧字段 |
| 修改 | `T/order/aftersale/AfterSaleRestock.java` | `needs` 去掉不能再卖的行 |
| 修改 | `T/order/aftersale/AfterSaleStoreRefunds.java`、`T/order/refund/service/impl/RefundPreparationServiceImpl.java`、`PointsRefundResourceServiceImpl.java` | 三条路传进去 |

| 要求 | 测试 |
|---|---|
| 逐件认、旧字段照旧、不合法的拒绝 | `AfterSaleReturnReceiptTest` |
| 只加回能再卖的 | `AfterSaleStoreRefundFlowTest`（统一退款单）、`AfterSaleRestockRoutesTest`（旧执行、积分单） |
| 写进去读得出来 | `AfterSaleRestockRoutesTest`（内存库跑真实 SQL） |

### 2.14 按行退的原因先于付款方式（D40）

2026-12-24。档位 1：改的是同一个请求回哪个错误码；没有动端点、字段、库表、权限码、配置，也没有新错误码。来源：[零售-核心链路验证](零售-核心链路验证-2026-12-23.md) §11.7。

**原因。** 与验证文档说的一致。`AfterSaleRequestPlanner#planOriginal` 算完方案就看付款方式能不能部分退，不能就报 20013；按行退的原因要等它返回之后，才在 `AfterSaleServiceImpl` 里报。有优惠时算方案那一步已经先报了原因，所以只有没优惠的单才错。受影响的不止赠品，下表除积分外都是。

**口径。** 能说清是哪种按行退的原因，就报它，不看付款方式：整单退、改选「仅退款」都是照着就能做的。20013 只留给按行退的原因拦不住、确实卡在付款方式上的单。

下表「不能」指付款方式不支持部分退（线下付款、0 元）。前五行有没有优惠都一样。

| 单上的情况 | 付款方式能部分退 | 不能，改之前（没优惠） | 不能，现在 |
|---|---|---|---|
| 没开放（开关关着，或不是零售的线上单） | 20046 | 20013 | 20046 |
| 有赠品 | 20047 | 20013 | 20047 |
| 用了积分 | 20048 | 20048 | 20048 |
| 占着货没出库，库存在本地 | 20049 | 20013 | 20049 |
| 货没发，却选了退货退款 | 20050 | 20013 | 20050 |
| 上面都没有 | 受理 | 受理 | 受理 |
| 没开放，但商家券逐行记了券额 | 受理 | 20013 | 20013 |
| 没开放，由外部系统带请求号申请，没用券 | 受理 | 20013 | 20013 |

- **几种同时成立**：次序不变，积分 → 没开放 → 赠品 → 占货 → 要选「仅退款」，付款方式排最后。
- **能退不能退的范围没变**：付款方式的判断条件原样保留，只是挪到原因之后。
- **顺带变的一处**：次卡已经用过的单（`TIMES_CARD_USED`）又不支持部分退时，原来回 20013，现在回次卡的原因。次卡的检查本来就在按行退的原因之前，没有动。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `T/order/refund/service/AfterSaleRequestPlanner.java` | `planOriginal` 只算方案；付款方式的判断拆成 `requirePartialChannel` |
| 修改 | `T/service/impl/AfterSaleServiceImpl.java` | 按行退的原因报完，再调 `requirePartialChannel` |
| 新增 | `AfterSaleLineReasonOrderTest` | 上表逐格断言。原因由单上的事实推出来，含第三轮没造出来的 20048、20049 |

### 2.15 柜台重退成功后，前一次的失败不再列

2026-12-24，§2.11 的余项。档位 0–1：只改退款单列表的读法，没有动端点、字段、库表、错误码、配置。口径由用户定（「按建议改」）。

**原因。** 店员在柜台退款失败，换一笔重退成功，两笔是两个退款号，之间没有记关联，前一条「退款失败」一直列着。只有退款单列表受影响；售后待办只看售后单。

**口径。** 柜台自己发起的一笔失败了，后来有一笔满足下面全部，前一笔就不再列：

1. 同一张单、同一笔被退的收款、同样金额，也是柜台自己发起的；
2. 两次都记了退哪几件的，行与件数相同（先后不论，只补零头的行不算）；
3. 后来那笔**已经退成**。

| 情形 | 前一条失败 |
|---|---|
| 后来那笔还在退，或又失败 | 照列，两条都在 |
| 金额不同，或退到另一笔收款上 | 照列 |
| 同价的别的商品，或件数不同 | 照列 |
| 后来退成的是替售后退的 | 照列 |
| 一次退两笔收款，只失败一笔，补退成了 | 只收起失败的那笔，退成的照列 |

- **两处认不出，会被收起。** 这是定口径时就知道的，不是缺陷：
  - 有一次没记退哪几件的两次同额退款。可能本来是两件事，一件没退成也看不到了。只填金额退的是这样；餐饮按菜退也是，它不把退哪几行记在退款单上。
  - 同一行买了几件，分两次各退同样件数，一败一成。
- **为什么不能放得更宽**：订单列表的退款标记只看最近一次退款。A 件退失败、再退 B 件成功后，只剩退款单列表还看得到 A 件的失败。
- **与 §2.11 在一处**：`StoreRefundListMapper#retried` 取出失败之后又退过的，`StoreRefundListServiceImpl#takenOver` 定哪些收起；列表与各笔明细用同一份结果。§2.11 的规则没变：同一张售后后来又发起过就收起，不等退成。
- **读的时候认，不改数据**：失败的行与原因都还在，查单笔进度仍看得到。
- **分页**：收起的不占一页的位置。列表本来就不返回总数。
- **比较行在 Java 里做**，不在 SQL 里读 JSON。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `T/mapper/StoreRefundListMapper.java` | 加 `retried`；原来拼在条件里的 `TAKEN_OVER` 去掉，改按编号排除 |
| 修改 | `T/service/impl/StoreRefundListServiceImpl.java` | `takenOver`：两条规则都在这里 |
| 修改 | `T/service/impl/ServiceLineRefunds.java` | `differentLines`：退哪几行的写法只有它认得 |

## §3 选型

| 问题 | 采纳 | 没采纳与理由 |
|---|---|---|
| 执行放哪 | 统一退款单 | 给 `StandaloneSettlePort` 补上三个方法，修通旧执行：两套执行器、两个恢复任务照旧，还要补可退额 |
| 怎么关联 | 用现有 `after_sale_no` 列 | 建一张售后与退款单的对应表：一张售后对一张退款单，不需要 |
| 售后看进度 | 从退款单读 | 抄一份状态到售后单：两处会不一致 |
| 切换 | 新决定走新路，旧执行走完或逐张重发 | 写迁移把 `RF-` 行改成 `SRX`：两种行的 `payload_json`、`result_json` 结构不同，改错会重复退 |
| 回调方式 | 落帐事务里直接调 | 发事件让售后自己收尾：钱退了、售后还没变的窗口会放开占位，买家能再申请一次 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| **线上售后退款在报表里算两遍**。现在线上退款只记在售后单上，报表从售后单加；走退款单后还会写负数收款行，报表两边都加 | 打开开关后，经营汇总与经营日报的退款额翻倍、净收偏少 | **已改**，见 §2.7。开关关着时数字不变，有测试 |
| 两条路各退一次 | 多退钱 | 可退额在同一把订单锁里只算一份，两种执行都扣；near-pay 另有单笔上限 |
| 没退回的货被加回库存 | 库存虚增 | 售后退的不走整单归还，有测试 |
| 台币分摊出零头 | 统一退款只收整元，售后按分算 | 按整元退，见 §2.5 与 §7 第 2 项 |
| 两种事件都发 | 会员、裂变、补贴、次卡四个消费者两种都收，可能处理两次 | 按来源只发一种，见 §7 第 4 项 |
| near-pay 对线上单的退款成功通知只应答、不落帐 | 不能当场退成的，到账最多晚约一分钟才看得到 | 靠每分钟的对账回查，这一步没有改通知 |
| 美业插件只收 `STORE_ORDER_REFUNDED` | 美业先付单走售后退款，它收不到 | 与现在一样；第 6 步合成一种事件时一起解决 |
| 柜台现金、刷卡、转账付的单走售后 | 退不了，停在退款中并写明原因 | 与现在一样，柜台单由店员在柜台退；线上单确认的转账还没有退的地方，见 §7 |
| 店员点了同意，钱却没有当场给顾客 | 班次应有现金少于实有，交班多出这一笔 | 点同意就算现金已退，见 §2.8 与 §7 |

## §5 对账三 · 测试与核对

### 5.1 第 1 步的测试

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `AfterSaleRefundSuccessPathsTest`，7 条：普通单整退、部分退、等权益结清；售后单被别人改过时整笔回滚；积分单有现金、零现金、订单已取消 | **改之前先在旧代码上跑，7 条全过**；改完再跑仍全过 |
| AC1 | `AfterSaleRefundSingleCompletionTest`：全交易域只有一个类做售后收尾 | 改之前红：找到 `AfterSaleServiceImpl`、`RefundResultServiceImpl` 两处；改完绿 |
| 相邻 | `PointsRefundStockFailureTest`、`IndustryAfterSaleServiceTest`、`RefundPreparationOutsideTransactionTest`、`RefundFinancialOwnerServiceTest`、`RefundResourceFrozenAllocationTest`、`RefundExecutionStorageTest`、`RefundObligationStorageTest`、`RefundObligationProgressTest`、`RefundClosurePolicyTest`、`RefundPoliciesTest`、`RefundLedgerTest` | 全过 |

`mvn -o -pl shop-app -am compile` 通过。积分单等权益结清那条（`recoverPointsClosure`）没有单独写测试，它与已测的一次收尾调同一个 `settleRefundTerminal`。

**没跑，留到统一完整测试**：`OnlineAfterSaleStockFlowTest`、`MemberOrderEventFlowTest`、`StoreOrderMysqlTest`、`ArchitectureTest`、`RetailStatusLiteralGuardTest`，以及其余带 Spring 上下文或真 MySQL 的场景测试。应用没有启动过，新组件的装配只由编译和「依赖与原来相同」推断。

### 5.2 第 2、3 步的测试

| AC | 测试 | 覆盖 |
|---|---|---|
| AC2 AC3 AC4 | `AfterSaleStoreRefundFlowTest`，12 条，退款表用内存库跑真实 SQL，支付、库存、订单落帐是替身 | 退成收尾；等结果时不多发；明确失败后停下、重试用新号；两笔收款只补没退成的；**记账没成不多退**（先红后绿）；现金不替退；零元；开关关；库存失败只重试库存；发了货不还库存；金额不符拒绝；等钱时不能按行退 |
| AC2 | `AfterSaleRefundBookkeepingTest`，2 条 | 店员退的还库存、发事件；售后退的两样都不做，并在收尾前先认出来源 |
| AC2 | `AfterSaleWholeDollarTest`，2 条 | 台币一件件退都是整元、合计一元不差；其他币种保留分 |
| AC2 | `AfterSaleRefundSuccessPathsTest` 新增 1 条 | 卡单任务不替走新路的售后再建旧执行 |
| 相邻 | `Refund*Test`、`AfterSale*Test`、`BasicPartialRefundPolicyTest`、`OriginalRefundEvidenceTest`、`IndustryAfterSaleServiceTest`、`PointsRefundStockFailureTest`、`DeferredCoreActionsTest`、`StoreOrderServiceImplIndustryCallerTest`、`NativeChannelAfterSaleServiceTest`、`StoreOrderBenefitReturnConsumerTest` | 全过 |
| 相邻（主应用） | `CrossDomainWriteConventionTest`、`ModuleTxManagerConventionTest`、`OrderDeliveryGateTest`、`RemoteRefundOutcomeTest` | 全过 |

**报表（§2.7）**：`AfterSaleRefundReportTest`，6 条，汇总与日报跑同一份内存库。旧执行、统一退款单、两种混在一起且金额时间都相同、钱还没退成、零元、没有收款记录。改前红 2 条（150 算成 300、450 算成 600），旧执行那条改前改后都绿；改后全绿。

**现金进班次（§2.8）**：`AfterSaleCashShiftTest`，9 条，流水、班次、统计跑内存库的真实 SQL：归退款人的班次（三种服务器时区）、没有班次、只记一次、部分退、一笔付款两张订单、转账不当现金退、收款统计。`AfterSaleStoreRefundFlowTest` 加 2 条，`AfterSaleRefundSuccessPathsTest` 加 1 条。新用例先红后绿；转账那条改前改后都绿。没有在 MySQL 上跑过，没有在应用里点过。

**按商品行退（§2.9）**：`AfterSaleLineApplyTest`，4 条，申请入口：按行实付算、开关关着照旧拒绝、退货退款不放开、上一张没了结不能开下一张。`AfterSaleStoreRefundFlowTest` 加 3 条：退一件只放掉一件的占用；同一 SKU 几行合成一个数；只放开零售线上单。`BasicPartialRefundPolicyTest` 加 1 条：有优惠的单分两次退，运费在第二次。先用空壳方法看着新用例红，再填实现；「照旧拒绝」「退货退款不放开」两条钉的是不变的行为，本来就该绿。没有在 MySQL 上跑过，没有在应用里点过。

**给店员看的几项（§2.10）**：`AfterSaleDeskReadsTest` 加 15 条（含参数化）、`AfterSaleStoreRefundFlowTest` 加 3 条并改 2 条断言、`StoreSaleFullDetailTest`、`RefundFailMessagesTest` 各加断言；`AfterSaleRefundSuccessPathsTest`、`AfterSaleCashShiftTest`、`IndustryAfterSaleServiceTest` 照旧全过。用例与实现一起写，没有先单独看它红。没有在 MySQL 上跑过，没有在应用里点过。

**前一次的失败不再列（§2.11）**：`StoreRefundListTest` 加 1 条，先红（列出 `SRX-2`、`SRX-1` 两条）后绿。只在内存库上跑过。

**不能只退一部分的原因（§2.12）**：`AfterSaleLineApplyTest` 改到 8 条，每种原因一条，另有一条钉住金额真的不对时仍是 20011；`AfterSaleStoreRefundFlowTest#lineRefundsAreOpenOnlyForRetailOnlineOrders` 逐种断言原因。先让新方法一律回 20011 看着变红，再填实现。三语键集与错误码不重复由 `BackendI18nParityTest`、`ErrorCodeUniqueTest` 守着，全过。

**原因先于付款方式（§2.14）**：`AfterSaleLineReasonOrderTest` 16 条，改之前红 8 条（都是报成 20013），改完全过。只有单元测试，没有在应用里用接口复测。

**柜台重退（§2.15）**：`StoreRefundListTest` 加 7 条，改之前红 6 条；另一条守「不算重退的照列」，改之前就过。认不出的两种各一条（`knownLimit…`）。只在内存库上跑过，统一完整测试时要在 MySQL 上验证：`StoreRefundListMapper` 的 `retried`（自连接、退哪几行的子查询），以及带排除编号的 `page`、`legs`。

除「记账没成」、现金进班次与按商品行退，§5.2 的新测试是与实现一起写的，没有逐条看着它先红。

`RetailStatusLiteralGuardTest` 是红的，报的 10 处都在这次没有动过的文件里（`TradeStates`、`TransactedOrders`、`StoreOrderProjectionSql`、`DiningPostpayCheckout`）。

**没跑，留到统一完整测试**：`FoodPaidOrderRefundTest`（改了参数，只编译过）、`StoreOrderMysqlTest`、`OnlineAfterSaleStockFlowTest`、`CounterOrderAfterSaleFlowTest`、`MemberOrderEventFlowTest`、`ArchitectureTest` 等带 Spring 上下文或真 MySQL 的测试。

**验证到哪**：`AfterSaleDecisionNotifyTest`、`AfterSaleTimeoutFlowTest` 带 Spring 上下文，用通配符选测试时顺带跑到，全过；所以开关关着时应用能装配起来。开关打开后的整条路没有在应用里跑过；新 SQL 只在内存库上跑过，没有在 MySQL 上跑过；没有真实退款。

### 5.3 第 3、4 步之前的现场核对（只读，门店交易库）

停在退款中的售后，各停在哪：

```sql
SELECT IFNULL(o.state, '没有执行') AS state, o.error_code,
       JSON_UNQUOTE(JSON_EXTRACT(o.result_json, '$.phase')) AS phase, COUNT(*) AS n, MIN(a.updated_at) AS oldest
FROM ord_after_sale a
LEFT JOIN ord_refund_obligation o ON o.tenant_no = 'MAIN' AND o.kind = 'CASH' AND o.deleted = 0
     AND o.execution_no = CONCAT('RF-', a.after_sale_no)
WHERE a.deleted = 0 AND a.status = 'REFUNDING'
GROUP BY 1, 2, 3;
```

这条路有没有真退出过钱（§1.3 的推论成立，应为 0）：

```sql
SELECT COUNT(*) FROM ord_refund_obligation
WHERE tenant_no = 'MAIN' AND kind = 'CASH' AND execution_no LIKE 'RF-%' AND state = 'SUCCEEDED' AND deleted = 0;
```

## §6 对账二 · 设计 → 实现

### 第 1 步

`git show --stat` 里的代码与测试，与 §2.4 的表逐行相符：

| 文件 | 行数 |
|---|---|
| `AfterSaleRefundCompletion.java` | +80 −0 |
| `RefundResultServiceImpl.java` | +8 −33 |
| `AfterSaleServiceImpl.java` | +12 −26 |
| `AfterSaleRefundSingleCompletionTest.java` | +40 −0 |
| `AfterSaleRefundSuccessPathsTest.java` | +264 −0 |

文档侧另有本文、`diagrams/after-sale-unified-refund.svg`、索引，和重出的 `design/旧库调用清单.md`（多了新类一行）。没有迁移。

### 第 2、3 步

`git diff --numstat` 里的代码与测试，与 §2.5 的改动清单逐行相符：

| 文件 | 行数 |
|---|---|
| `FoodPaidOrderRefundTest.java` | +5 −4 |
| `CollectionRefundPort.java` | +7 −3 |
| `StoreOrderRefundMapper.java` | +16 −1 |
| `AfterSaleRefundPlan.java` | +38 −0 |
| `AfterSaleRefundSettlement.java` | +194 −0 |
| `AfterSaleResourceReturn.java` | +88 −0 |
| `AfterSaleRestock.java` | +34 −0 |
| `AfterSaleStoreRefunds.java` | +246 −0 |
| `AfterSaleRefundMapper.java` | +86 −0 |
| `BasicRefundPolicy.java` | +24 −0 |
| `RefundPreparationServiceImpl.java` | +3 −15 |
| `RefundResourceServiceImpl.java` | +10 −42 |
| `StoreOrderRefundService.java` | +16 −0 |
| `AfterSaleServiceImpl.java` | +30 −2 |
| `StoreOrderGate.java` | +7 −0 |
| `StoreOrderRefundServiceImpl.java` | +80 −12 |
| `StoreOrderSettlementServiceImpl.java` | +21 −6 |
| `AfterSaleRefundSuccessPathsTest.java` | +23 −0 |
| `AfterSaleStoreRefundFlowTest.java` | +528 −0 |
| `AfterSaleWholeDollarTest.java` | +55 −0 |
| `AfterSaleRefundBookkeepingTest.java` | +135 −0 |
| `StoreOrderCollectionRefunds.java` | +3 −3 |

没有迁移，没有改任何配置文件（开关的默认值写在代码里）。

## §7 要用户定的

| # | 事项 | 建议 |
|---|---|---|
| 1 | 线上售后现在退不成钱，第 2、3 步要不要提前 | **已定（用户 2026-12-23）：提前做**。开关打开之前，商家同意退款后仍要到 near-pay 后台人工退 |
| 2 | 台币退款的零头 | 照统一退款：每次退整元，零头留到最后一次，全部退完一元不差。**已按此实现，待确认** |
| 3 | 退款明确失败之后 | 停下来，由商家或运营点重试；不自动再退。与统一退款一致。**已按此实现，待确认** |
| 4 | 一次退款发几种事件 | 先按来源只发一种，**已按此实现，待确认**；第 6 步合成一种「订单已退款」，带上售后单号 |
| 5 | 没有门店订单的支付单（独立收款码）怎么退 | 旧接口只留给它们，属于门店订单的一律拒绝 |
| 6 | 积分单 | 不搬。等积分归支付库的方案落地再接；新库上本来就没启用 |
| 7 | 当面收的现金，什么时候算已退给顾客（§2.8） | 店员点同意的那一刻，不另设「钱已给顾客」一步。**已按此实现，待确认** |
| 8 | 售后退现金要不要另要柜台退现金的权限 | 不另要，有售后权限 `biz:aftersale` 就行。**已按此实现，待确认** |
| 9 | 线上单确认的转账、外接刷卡机收款，售后怎么退 | 现在退不了，停在退款中；要做得另定谁来退、怎么登记 |
| 10 | 店员在哪里点售后的同意与确认退款 | Pocket（main `8779e9ef`）没有调用 `/biz/after-sale/*`，只有旧的 `b-app` 有这几个按钮。打开开关前要在 Pocket 补上，否则当面收的现金没有人能点退 |
| 11 | 已发货的单能不能按行只退款；没发货时退过一件、剩下的发了货之后，剩下的还能不能走售后 | 能。发了货的按行实付退，不还库存；运费沿用 10-14 定的：只有损坏、质量、错发、少发才退。不定这条，开关打开后退过一件的单发货后就没有售后可走 |
| 12 | 买赠的单，只退付了钱的那几件时赠品怎么办 | 赠品要一起退，不一起选就拒绝并说明。定之前带赠品的单不能退一部分，只能整单退 |
| 13 | 开关关着时，店员点同意要不要直接拒绝（§2.10） | 要。现在照旧受理，走旧执行、停在退款中，之后打开开关也不会自己转过来。这次没改，端上先按 `staffRefund` 不给点 |

## §8 完成情况

- [x] 三条路重核，成功路径列全（§1）
- [x] 目标形态、分步、过渡、选型（§2–§4）
- [x] 第 1 步实现与单元测试
- [x] 第 2、3 步实现与单元测试，开关默认关
- [x] 报表里一笔退款只算一次（§2.7）
- [x] 线上单当面收的现金，退的时候进班次（§2.8）
- [x] 没发货的零售线上单，只退款能按商品行退一部分（§2.9）
- [x] 店员看得到能不能退、退多少、现金退了没有（§2.10）
- [ ] 打开开关之前：现场核对（§5.3）、测试商户真退一笔
- [ ] §7 第 2–13 项待确认
- [ ] 第 4–6 步
