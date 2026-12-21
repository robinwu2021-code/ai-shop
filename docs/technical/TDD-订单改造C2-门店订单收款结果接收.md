# TDD · 订单改造 C2：门店订单收款结果接收（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c2`，基于 K3 `9dba7b1f3`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C2；`订单调用链与查询方案-2026-12-15.md` §3.1 第 10 步、§3.2 第 7 步。
> 前提：near-pay C1（`c6fb9d23a`，已合入 near-pay main）把门店订单、合并支付单的成功 / 关单 / 退款，以及「＋收款」的关单 / 退款发到新目的地 `STORE_ORDER`，载荷同 MALL（v3）。

## 1. 订阅

`PaymentResultMqConsumer`：

| | 原来 | 现在 |
|---|---|---|
| 默认路由键 | `MALL.*` 三个 ＋ `MERCHANT_COLLECTION.PAYMENT_SUCCEEDED` | 再加 `STORE_ORDER.PAYMENT_SUCCEEDED`、`STORE_ORDER.PAYMENT_CLOSED`、`STORE_ORDER.REFUND_SUCCEEDED` |
| 收单 v2 下自动补齐 | 配了 `MALL.*` 就补 `MALL.PAYMENT_CLOSED`、`MALL.REFUND_SUCCEEDED` | 配了 `MALL.*` 或 `STORE_ORDER.*` 就把两组都补齐（near-pay 都是 mandatory 发送，漏订会被退回、一直重推） |
| 分流 | `MERCHANT_COLLECTION.*` → 收款回执；`MALL.*` → `OrderPaymentResultService` | `STORE_ORDER.*` 也交 `OrderPaymentResultService` |
| 没开收单 v2 却订了 | `MALL.*` 启动失败 | `STORE_ORDER.*` 同样启动失败 |

**部署影响**：.81 现配置（`MALL.*` 三个 ＋ `MERCHANT_COLLECTION`）换包后队列多绑 3 个键。键上没消息时无影响；near-pay 那边要等 166 的 `near-pay.outbox.destinations` 加上 `STORE_ORDER` 才会发。

## 2. 按业务类型分流（`OrderPaymentResultServiceImpl`）

接受的 `bizType`：`MALL_ORDER`（原有）、`STORE_ORDER`、`PAY_GROUP`、`BIZ_COLLECT`；其余仍回 400。

| 事件 | 条件 | 处理 |
|---|---|---|
| 付款成功 | `outOrderNo` 以 `TPA` 开头，`bizType` 为 `MALL_ORDER` 或 `STORE_ORDER` | 交终端收款（原有逻辑：回查 → `settle` → `attachCollection` → P1）。C3 把终端建单改成 `STORE_ORDER` 后不用再改这里 |
| 付款成功 | `bizType=STORE_ORDER`，不是终端尝试（出码、付款链接） | **新**：按支付单号经商家收银台只读口 `GET …/biz/stores/{s}/payment-orders/{payOrderNo}` 回查（操作员记 `SYSTEM-RECON`）；回查的业务类型、`bizNo`、实收都与推送一致 → `attachCollection`（同一支付单只入一次）→ 付清则 P1。挂上回 APPLIED；已挂过或没有对应门店订单回 IGNORED |
| 付款成功 | 回查没有、或金额 / 单号不符 | 409，near-pay 稍后再推 |
| 付款成功 | 回查不可达 | 503，重推 |
| 付款成功 | `PAY_GROUP` | IGNORED（合并支付单的线上收款随 C7 接） |
| 关单 / 退款 | 终端尝试（`MALL_ORDER` 或 `STORE_ORDER`） | 原有逻辑 |
| 关单 / 退款 | 其他（出码收款单过期、「＋收款」关单 / 退款） | IGNORED：关单不改订单（调用链 §3.2「只让 Pocket 刷新」，推给 Pocket 随 C4）；收款的退款入账随 C8 |

HTTP 推送口与 MQ 同一个 `receive`，near-pay 若把 `STORE_ORDER` 配成 HTTP 推送，指到商城单同一个地址即可。

## 3. 对帐补漏：`StoreOrderCollectionReconcileJob`

- 名称 `store-order-collection-recon`，每 2 分钟（第 30 秒）一次；`shop.job.enabled=true` 才装。
- 扫最近 24 小时（`shop.job.store-order-collection-recon.lookback-hours`）建的、还在 `WAIT_PAY` 的门店零售单，最多 200 张（`…limit`）。
- 每张向 near-pay 取「业务单收款」（`GET …/order-receipts?bizNo=门店订单号`），已收成功、本地 `ord_payment` 还没有的支付单，逐笔按支付单号回查，`bizNo` 对得上才 `attachCollection`。
- near-pay 不可达只记这一张失败，其余照扫；任务结果报失败，下一轮再试。
- 终端收款不在这里：已有 `StoreTerminalPaymentReconcileJob`。

**限制**：near-pay 的「业务单收款」口目前只列 `BIZ_COLLECT`（今天 Pocket「＋收款」带订单号的收款单就是这种）。C4 改由 ai-shop 建 `bizType=STORE_ORDER` 的收款单后，要么 near-pay 那个口一起列出 `STORE_ORDER`，要么改按 ai-shop 记下的收款单号回查；在 C4 里定。

## 4. 测试

| 测试 | 内容 |
|---|---|
| `OrderPaymentResultServiceTest`（加 4 个） | 门店订单收款回查一致才挂单、重复回 IGNORED；回查没有 / 金额不符 / 单号不符 409、不可达 503；`STORE_ORDER` 的终端尝试成功 / 关单 / 退款照原路；`PAY_GROUP`、`BIZ_COLLECT` 关单退款只送达 |
| `PaymentResultMqConsumerTest`（加 2 个、改 2 个） | 默认绑定与 v2 补齐含 `STORE_ORDER.*`；三种 `STORE_ORDER` 键都交订单接收口；没开 v2 订 `STORE_ORDER.*` 启动失败 |
| `StoreOrderCollectionReconcileJobTest`（新，4 个） | 只补本地没有的、回查后才挂；别的单的钱不挂；一张查不到不影响其余；没有独立支付服务时跳过 |
| 全量 | 见 Pocket 任务文档 §12.4 |

## 5. 上线

不改表。换包后队列自动多绑 `STORE_ORDER.*`；166 near-pay 侧按 C1 的说明配 `near-pay.outbox.destinations` 加 `STORE_ORDER`、`near-pay.results.destinations.STORE_ORDER.*`（MQ：交换机 `nearpay.results`，路由键 `STORE_ORDER.<eventType>`）。**ai-shop 先换包、near-pay 后开目的地**，顺序反了 near-pay 那边会一直重推。
