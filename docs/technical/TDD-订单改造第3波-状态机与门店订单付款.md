# TDD · 订单改造第 3 波（前半）：K1 状态机补边、K2 门店订单付款经状态机、K5 事件给行业（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-wave3`，基于 `v2` `c1d19e092`）。依据：Pocket 仓 `docs/订单状态机-2026-12-15.md` §1、§9、§10；`订单调用链与查询方案-2026-12-15.md` §2.2、§2.3、§3.1；`订单开发任务-2026-12-15.md` K1、K2、K5。
> 本波**不含** K3（单店不再建合并支付单）、C1（near-pay），见 §6。

## 1. K1 状态机补边（`OrderMachine`，类名留到 D7 再改）

新事件：`PLACE`、`CHANNEL_IMPORTED`、`PAID`、`PAY_TIMEOUT`、`GROUP_CANCELLED`、`GROUP_CLOSED`、`POINTS_READY`、`READY`、`REJECT`、`PLATFORM_CANCEL`、`MERCHANT_CANCEL`。

| 边 | 从 | 事件 | 谁 | 条件 | 到 |
|---|---|---|---|---|---|
| S1 | （新建） | PLACE | BUYER、MERCHANT、SYSTEM | | WAIT_PAY |
| S2 | （新建） | CHANNEL_IMPORTED | CHANNEL、SYSTEM | | WAIT_FULFILL |
| P1 | WAIT_PAY | PAID | SYSTEM | 已收 ≥ 应付 | 结帐即交付 → COMPLETED；服务类 → FULFILLING；其余 → WAIT_FULFILL |
| P1b | WAIT_PAY | ACCEPT_UNPAID | BUYER | 行业已校验来源与库存（后付点菜单接单，2026-12-17 补） | WAIT_FULFILL；没收钱，钱由结账单收 |
| P2 | WAIT_PAY | CANCEL | SYSTEM、MERCHANT、BUYER | 没有进行中的收款 | CANCELLED |
| P3 | WAIT_PAY | PAY_TIMEOUT | SYSTEM | 已过 `pay_deadline_at` | CANCELLED |
| P4 | WAIT_PAY | GROUP_CANCELLED／GROUP_CLOSED | SYSTEM | | CANCELLED |
| P5 | WAIT_PAY | POINTS_READY | SYSTEM | | 不变 |
| O3b | WAIT_FULFILL | READY | MERCHANT | 有权限、没有进行中的售后 | 不变（写 `ready_at`） |
| O12 | WAIT_FULFILL | REJECT、MERCHANT_CANCEL | MERCHANT | 有权限、还没备货 | CANCELLED |
| O12 | WAIT_FULFILL | PLATFORM_CANCEL | CHANNEL、SYSTEM | | CANCELLED |

`OrderContext` 加 4 个字段：`paidInFull`、`deliveredAtCheckout`、`collectionPending`、`deadlinePassed`；保留原 10 参构造（新字段取 false）。
`StoreOrderGuards`：按钮可用性的纯函数（§1.2：能否收款、取消、退款、拒单、补打），短名状态也认。

**行为变化**：`CANCEL` 原来只许 SYSTEM，现在 MERCHANT、BUYER 也可以，但多了「没有进行中的收款」条件（`collectionPending=true` → `CONFLICT`）。

## 2. K2 门店销售单付款经状态机

`StoreOrderSettlementServiceImpl`（类名暂不改为 `StoreOrderPaymentService`：接口和调用方不动，改名放 K7）：

| 地方 | 原来 | 现在 |
|---|---|---|
| `settle` 付清（状态机 D2） | 直接 `UPDATE … WAIT_PAY→COMPLETED`，不看行数 | `TradeStatusWriter.order(PAID)`，P1；转不过去抛 `STORE_ORDER_STATE_INVALID`；`completed_at` 在转成 COMPLETED 后补写 |
| `refundCash` 退完（D6） | 直接写 REFUNDED | 先按 `status=COMPLETED AND refunded_minor=0` 写退款金额（行数不为 1 → CONFLICT），再经 O10 `FULLY_REFUNDED` |
| `recordTerminalRefund` 退完（D6） | 直接写 REFUNDED | 经 O10；转不过去只告警不抛（抛了 near-pay 会无限重推，与原来对投影更新的处理一致） |
| `StoreOrderServiceImpl.cancel`（D3） | 直接写子单 CANCELLED，不看行数 | 经 P2（MERCHANT，`collectionPending=false`；收过钱、终端收款进行中的单前面已拦下） |

状态写入走 `StatusCasMapper.casOrder`，其条件从 `admission_kind='LEGACY_FUNDED'` 放宽为 `IN ('LEGACY_FUNDED','STORE_SALE')`。每次经状态机都会在 `ord_status_log` 留一行（原来直接写库时没有）。

**收款异常**（`ord_payment.exception_reason`，列已在设计表里）：

| 情况 | 标记 | 订单 |
|---|---|---|
| 付款到达时订单已取消 | `LATE` | 不变；自动原路退是 K6 |
| 付款到达时订单已付清 | `DUPLICATE` | 不变 |
| 这一笔让已收超过应付 | `AMOUNT_MISMATCH` | 照常付清 |
| 同一 `pay_order_no` 两路同时到 | 唯一键 `uk_ord_payment_pay_order_no` 撞键，后到的返回 false，不重复入帐 | |

每次挂收款、退完后刷新门店订单投影（第 2 波的 `StoreOrderProjection.storeOrder`）。

**顺带修正**：补开票资料的防重查询用了不存在的列 `ord_invoice_data_fill.store_order_no`（表里是 `sub_order_no`），在 MySQL 上会直接报 SQL 错；H2 测试没覆盖到。

## 3. K5 事件（`OrderEvents`，聚合类型 `STORE_ORDER`，`aggregateId`＝门店订单号）

| 事件 | 载荷 | 何时发 |
|---|---|---|
| `STORE_ORDER_PAID` | `storeOrderNo`、`payGroupNo`、`caller`、`entityNo`、`storeNo`、`payAmount`、`payChannel` | 零售付清（`settle`）；经合并支付单付款成功（`OrderServiceImpl`，每张门店订单一条） |
| `STORE_ORDER_CANCELLED` | 同上去掉金额，加 `event`、`reason` | 零售取消（P2） |
| `STORE_ORDER_REFUNDED` | `refundNo`、`refundMinor`、`refundedMinorTotal`、`full` | 现金退款、终端退款（每个退款单号一次） |

旧事件 `ORDER_PAID`、`SUB_ORDER_PAID`、`SUB_ORDER_REFUNDED` 照发，旧消费方不动；停发放 K7。

订阅方：
- 餐饮 `DiningPaidEventConsumer` 同时订 `SUB_ORDER_PAID` 和 `STORE_ORDER_PAID`，后者只认 `caller=FOOD`；同一张单两条都到时 `recoverPaid` 按租约去重。
- 美业目前没有任何事件消费者；它要改的工单结算状态要等 V4 把门店订单号写进 `bty_trade_binding` 才有，订阅随 V4 一起做。
- 分开部署（餐饮独立服务）仍收不到核心的发件箱事件、靠轮询兜底；要经 MQ 转发，放到 C2 一起做。

## 4. 测试

| 测试 | 覆盖 |
|---|---|
| `StoreOrderMachineK1Test`（7）、`MachineTablesTest` | §1 每条边、守卫、`toOneOf` 的三个目标 |
| `StoreOrderPaymentK2Test`（H2，2） | P1 经状态机、写流水、`pay_state=PAID`、`completed_at`；同一笔不重复入帐；DUPLICATE；取消后 LATE |
| `StoreOrderMysqlTest`（本机 MySQL 9.7，62） | 全部通过。基线 `v2` 在同一环境失败 5 个（caller 期望还是 POS、补开票资料的列名错），本波一并修正；付清后的事件组多了 `STORE_ORDER_PAID` |
| `DiningPaidEventConsumerTest`（4） | 新事件只认餐饮的单 |

## 5. 上线

不改表结构，不需要数据库脚本。与第 2 波的包同时或之后上线均可（依赖第 2 波的投影列和 `ord_payment.exception_reason`）。

## 6. 还没做（本波后半）

- **K3 单店不再建合并支付单**：零售、餐饮、美业、平台单、单店线上都只写 `ord_store_order`；终端收款去掉 `STORE_SALE` 限制；自动关单按 `pay_deadline_at`（P3）。现有约 98 个文件读 `ord_pay_group`，零售接口的 `orderNo` 现在就是合并支付单号，要改成门店订单号并兼容旧号查询。
- **C1 near-pay**：`biz_type` 认 `STORE_ORDER`／`PAY_GROUP`、采用时写 `pay_entry`、终端放行 `STORE_ORDER`、新事件目的地 `STORE_ORDER`。
