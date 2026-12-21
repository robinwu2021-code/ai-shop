# TDD · 订单改造 C4：门店订单出码与付款链接（2026-12-15）

> 状态：**已实现，已合入 main**。ai-shop 分支 `claude/order-c4`（基于 `v2` `79c87b2ac`），near-pay 分支 `claude/order-c4` `ba4ccd55d`（基于 `main` `c6fb9d23a`）。
> 依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C4；`订单调用链与查询方案-2026-12-15.md` §3.2、§3.4。前提：near-pay C1（`STORE_ORDER` 收款单、事件目的地），ai-shop C2（接收结果、对帐补漏）。

## 1. 新接口（ai-shop）

`POST /biz/store-orders/collections`，权限 `mch:pay:collect`，门店取请求头 `X-Store-No`。

| 字段 | 必填 | 说明 |
|---|---|---|
| `storeOrderNo` | 是 | 门店订单号 `OS…`，只认这个号（28 号文档 AS1） |
| `presentAs` | 是 | `QR` 显示收款码 / `LINK` 付款链接 |
| `requestKey` | 是 | 8–64 位 `[A-Za-z0-9_.:-]`。同一个键重放回同一张收款单；同单「换一组码」用新的键 |
| `amountMinor` | 否 | 空 = 应付减已收；给了必须相等 |
| `expireMinutes` | 否 | 空 = 15，1–1440 |

应答与「＋收款」`/biz/payment/collection` 同形：`payOrderNo`、`token`、`expireAt`、`checkoutUrl`、`amountMinor`、`currency`、`subject`、`storeName`。

ai-shop 校验（`StoreOrderCollectionService`），不过就不调 near-pay：

| 条件 | 错误码 |
|---|---|
| 本商户本店没有这张门店零售单 | `NOT_FOUND` |
| 不是 `WAIT_PAY`，或应付减已收 ≤ 0 | `STORE_ORDER_STATE_INVALID` |
| 给了金额但不等于应付减已收 | `STORE_ORDER_AMOUNT_EXCEEDS_DUE` |
| 有终端收款在进行中 | `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS` |
| TWD 应收不是整数元、`presentAs` 不是 QR / LINK | `BAD_REQUEST` |

收款单号：`SOC` ＋ SHA-256(门店｜门店订单号｜请求键) 前 29 位十六进制，共 32 位。同一请求重放算出同一个号，不用在 ai-shop 记表。

调 near-pay：`POST /internal/pay/v1/biz/stores/{s}/collections`，`bizType=STORE_ORDER`、`bizNo`＝门店订单号、`outOrderNo`＝上面的号、`presentAs`。「＋收款」原请求体不变（新字段为空不序列化）。

## 2. near-pay

| | 原来 | 现在 |
|---|---|---|
| 收款单号 | 每次随机 `BZC…`，不幂等 | 调用方给 `outOrderNo` 时用它，按 (app BIZ、门店、单号) 幂等（核心建单原有的唯一键和请求摘要）：同内容重放回原单，作废旧令牌、换发新令牌（明文令牌不存，拿不回原来的）；内容不同 `PAY_ORDER_CONFLICT`；原单已付、已关、已作废或过期 `PAY_CHECKOUT_EXPIRED`。不给照旧 |
| 换一组码 | 旧码一直有效，同一张订单可能两组码都能付 | `STORE_ORDER` / `PAY_GROUP` 带 `outOrderNo` 时，先把同门店同单别的待付收款单作废（`close_intent=VOID`，发 `PAYMENT_CLOSED`）。补查时发现某张已经收了钱、或结果不明作废不了 → `PAY_ORDER_STATE`，调用方刷新应付后再出码。已付清的旧码不影响 |
| 作废 | 关单、作废会话两个事务 | 同一个收单库事务（新 `AcqBizCollectionVoids`）；向渠道补查仍在事务外 |
| 补发、作废、付款链接列表、业务单收款 | 只认 `BIZ_COLLECT` | 认 app `BIZ` 的 `BIZ_COLLECT`、`STORE_ORDER`、`PAY_GROUP`。终端收款的 `STORE_ORDER` 单是 app `MALL`，不算 |

## 3. ai-shop 其余改动

- C2 对帐任务 `store-order-collection-recon`：near-pay「业务单收款」口现在也列出 `STORE_ORDER` 收款单，回查时两种业务类型都认（`StoreOrderCollectionLookup.paidAsAnyOf`）。C2 TDD 里「C4 要定」的那条到此解决。
- 结果接收不用改：`STORE_ORDER` 收款成功由 C2 回查后挂单；关单事件只送达。

## 4. 上线顺序与兼容

- ai-shop 先上：near-pay 没升级时，新接口照样能出码，但 near-pay 忽略 `outOrderNo`（每次新建、不作废旧码）；没有 C1 时 `bizType` 也被忽略、建成 `BIZ_COLLECT`，结果走「＋收款」那条路，C2 对帐任务照样能补入。
- near-pay 先上：旧调用方不带 `outOrderNo`，行为不变。
- Pocket（A2）改调新接口后才用得上。

## 5. 测试

| 仓库 | 测试 | 内容 |
|---|---|---|
| near-pay | `AcqBizStoreOrderCollectTest`（新，6 个） | 重放回同一张单、换发令牌且只留一个有效会话；已付的重放 `PAY_CHECKOUT_EXPIRED`；换一组码作废旧码（会话一起作废），别的单、终端单、已付旧码不动；补查发现已付 `PAY_ORDER_STATE`；业务单收款列出门店订单收款单、不含终端单，补发、作废可用；单号格式不对 400 |
| near-pay | 全量 | 通过（pay-domain 889 个，比 C1 多 6 个；代码形状白名单 `AcqBizLinkService` 242 → 240） |
| ai-shop | `StoreOrderCollectionServiceTest`（新，4 个） | 收应付余额、同一请求键同一单号；金额不等拒绝；已付、无应收、终端收款进行中拒绝；找不到、TWD 非整数元、给法不对拒绝 |
| ai-shop | `RemoteBizPaymentAppServiceTest`（加 1 个） | 门店订单收款带 `STORE_ORDER`、单号；「＋收款」请求体不含新字段 |
| ai-shop | `StoreOrderCollectionReconcileJobTest` | 改为两种业务类型都认 |
| ai-shop | 全量 | 见 Pocket 任务文档 §12.4 |
