# TDD-售后退款走统一退款单

状态：草稿。第 1 步已实现，未合并、未部署；第 2 步以后未做，§7 有六项待用户定
关联：[零售-任务清单](零售-任务清单.md) G33（差距 D49）、T3.18、T8.6；[泛零售-领域对象-订单域](泛零售-领域对象-订单域.md)；[TDD-订单改造C8-统一退款](TDD-订单改造C8-统一退款.md)；[TDD-付清后按商品种类交接](TDD-付清后按商品种类交接.md) 步骤 5；[TDD-退款后归还补全](TDD-退款后归还补全.md)
创建：2026-12-23 · 最后更新：2026-12-23

售后只决定要不要退、退多少；决定之后，由同一张门店退款单去执行、重试、落帐（用户 2026-12-22 定）。

**结论**

- **线上售后现在退不成钱。** 主应用接独立支付服务之后，售后自己的那套执行缺三样东西，普通线上单一建执行就失败，行业单停在等分账回退（§1.3）。文档早写过「独立部署下不可用」，但没有写进 D49。改走统一退款单，正好把它接通。
- **D49 说的「执行记在三处」不准。** `ord_refund_execution` 已经没人读写。售后与统一退款记在同一张 `ord_refund_obligation` 上，分裂的是写法、状态、执行器、恢复任务和落帐。
- **接起来不用改表。** 退款单上本来就有 `after_sale_no` 列，只是统一退款没写它。
- **分六步**（§2.3）。第 1 步把售后「退款成功」的收尾收成一处，不改行为，已做完。

证据都来自读代码（基线 `02defe2648`），没有连任何库，也没有跑过真实退款。`T/` 指 `backend/shop-core/src/main/java/ai/neargo/shop/trade/`，`GW/` 指 `backend/shop-gateway/src/main/java/ai/neargo/shop/`。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 售后退款成功只有一处收尾，几条路结果一致 | 第 1 步，`AfterSaleRefundCompletion` |
| AC2 | 售后同意后生成门店退款单，由它执行和重试 | 第 2、3 步 |
| AC3 | 售后单看得到执行到哪、为什么失败，接口结构不变 | 第 2 步，§2.2 |
| AC4 | 同一笔钱不会被售后与统一退款各退一次 | 第 2 步，可退额只算一份，§1.5 |
| AC5 | 存量没做完的售后执行有去处 | 第 4 步，§2.5 |
| AC6 | 旧路 `POST /biz/payment/refund` 关掉 | 第 5 步 |
| AC7 | 「退款成功」的路径列全，供付清后交接的步骤 5 用 | §1.4 |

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

**推论（要现场核对，§5.2）**：独立支付形态下，这条路没有真正退出过钱。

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
| **2** 退款单认得售后 | 加「按售后退」的内部入口：写 `after_sale_no`、放行线上零售单、按 §2.2 处理库存与收尾、可退额只算一份；`refundOnline` 现在写死按行业单查支付类型，要改成按单子传。**还没有人调** | 无 | 无 | 中，要碰 `applyRefund` | 回退代码 |
| **3** 新决定走退款单 | 加开关 `shop.trade.after-sale.unified-refund`，默认关。打开后，新的决定生成退款单；已有 `RF-` 执行的不变 | 无 | §5.2 的两条语句；测试商户真退一笔 | 高，线上售后第一次真的退钱 | 关开关。已经生成的退款单由统一退款做完，不受影响 |
| **4** 存量过渡 | 见 §2.5 | 改数据，由程序逐张做，不写迁移 | 先跑 §5.2，再逐张对 near-pay | 高，做错会重复退 | 已重新发起的不能退回；所以逐张、先核后做 |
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

### 2.5 存量过渡

按执行停在哪里分，**不靠状态名判断钱有没有出去**：

| 停在哪 | 钱 | 怎么办 |
|---|---|---|
| 没有执行行，或 `ORIGIN_PAYMENT_MISMATCH`，或还在分账回退阶段（`phase=REVERSAL`） | 代码上还没走到请求退款 | 旧行置 `ABANDONED`，重新生成退款单。由运营在售后单上点「恢复」逐张做 |
| 已到退款阶段（`phase=CASH`），没成功 | 可能已出去 | 用旧编号 `RF-…` 到 near-pay 查。成了的补落帐，明确失败的重新发起，查不清的留人工 |
| 已成功，权益或库存没了结 | 已出去 | 由旧恢复任务做完，不搬 |

不批量自动重发：停了很久的售后，商家可能已经用别的办法退给买家了。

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
| 两条路各退一次 | 多退钱 | 第 2 步在同一把订单锁里算可退额，两种执行都扣；near-pay 另有单笔上限 |
| 没退回的货被加回库存 | 库存虚增 | 带售后单号的退款不走整单归还，单独写测试 |
| 台币分摊出零头 | 统一退款只收整元，售后按分算 | 第 2 步用统一退款的取整算法算售后金额，见 §7 第 2 项 |
| 两种事件都发 | 会员、裂变、补贴、次卡四个消费者两种都收，可能处理两次 | 第 2 步带售后单号的不发 `STORE_ORDER_REFUNDED`，见 §7 第 4 项 |
| near-pay 对线上单的退款成功通知只应答、不落帐 | 到账要等定时回查 | 第 2 步按退款号落帐，回查兜底 |

## §5 对账三 · 测试与核对

### 5.1 第 1 步的测试

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `AfterSaleRefundSuccessPathsTest`，7 条：普通单整退、部分退、等权益结清；售后单被别人改过时整笔回滚；积分单有现金、零现金、订单已取消 | **改之前先在旧代码上跑，7 条全过**；改完再跑仍全过 |
| AC1 | `AfterSaleRefundSingleCompletionTest`：全交易域只有一个类做售后收尾 | 改之前红：找到 `AfterSaleServiceImpl`、`RefundResultServiceImpl` 两处；改完绿 |
| 相邻 | `PointsRefundStockFailureTest`、`IndustryAfterSaleServiceTest`、`RefundPreparationOutsideTransactionTest`、`RefundFinancialOwnerServiceTest`、`RefundResourceFrozenAllocationTest`、`RefundExecutionStorageTest`、`RefundObligationStorageTest`、`RefundObligationProgressTest`、`RefundClosurePolicyTest`、`RefundPoliciesTest`、`RefundLedgerTest` | 全过 |

`mvn -o -pl shop-app -am compile` 通过。积分单等权益结清那条（`recoverPointsClosure`）没有单独写测试，它与已测的一次收尾调同一个 `settleRefundTerminal`。

**没跑，留到统一完整测试**：`OnlineAfterSaleStockFlowTest`、`MemberOrderEventFlowTest`、`StoreOrderMysqlTest`、`ArchitectureTest`、`RetailStatusLiteralGuardTest`，以及其余带 Spring 上下文或真 MySQL 的场景测试。应用没有启动过，新组件的装配只由编译和「依赖与原来相同」推断。

### 5.2 第 3、4 步之前的现场核对（只读，门店交易库）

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

## §6 对账二 · 设计 → 实现（第 1 步）

`git show --stat` 里的代码与测试，与 §2.4 的表逐行相符：

| 文件 | 行数 |
|---|---|
| `AfterSaleRefundCompletion.java` | +80 −0 |
| `RefundResultServiceImpl.java` | +8 −33 |
| `AfterSaleServiceImpl.java` | +12 −26 |
| `AfterSaleRefundSingleCompletionTest.java` | +40 −0 |
| `AfterSaleRefundSuccessPathsTest.java` | +264 −0 |

文档侧另有本文、`diagrams/after-sale-unified-refund.svg`、索引，和重出的 `design/旧库调用清单.md`（多了新类一行）。没有迁移。

## §7 要用户定的

| # | 事项 | 建议 |
|---|---|---|
| 1 | 线上售后现在退不成钱，第 2、3 步要不要提前 | 提前。在那之前，商家同意退款后要到 near-pay 后台人工退 |
| 2 | 台币退款的零头 | 照统一退款：每次退整元，零头留到最后一次，全部退完一元不差 |
| 3 | 退款明确失败之后 | 停下来，由商家或运营点重试；不自动再退。与统一退款一致 |
| 4 | 一次退款发几种事件 | 第 2 步先按来源只发一种；第 6 步合成一种「订单已退款」，带上售后单号 |
| 5 | 没有门店订单的支付单（独立收款码）怎么退 | 旧接口只留给它们，属于门店订单的一律拒绝 |
| 6 | 积分单 | 不搬。等积分归支付库的方案落地再接；新库上本来就没启用 |

## §8 完成情况

- [x] 三条路重核，成功路径列全（§1）
- [x] 目标形态、分步、过渡、选型（§2–§4）
- [x] 第 1 步实现与单元测试
- [ ] §7 六项待定
- [ ] 第 2–6 步
