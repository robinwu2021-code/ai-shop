# TDD · 订单改造 C9：「＋收款」带幂等键（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c9`，基于 C6）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C9；`订单调用链与查询方案-2026-12-15.md` §3.7。

## 改动

- `POST /biz/payment/collection` 请求体加可选 `requestKey`（8–64 位 `[A-Za-z0-9_.:-]`，不合格 400）。
- 带了键：收款单号 ＝ `BZK` ＋ SHA-256(门店｜键) 前 29 位十六进制，作为 `outOrderNo` 送 near-pay。near-pay C4 起按它幂等：同一请求重放回同一张收款单（换发令牌，旧码失效）；同键不同金额 `PAY_ORDER_CONFLICT`；原单已付、已关 `PAY_CHECKOUT_EXPIRED`。
- 不带键：请求体与之前逐字相同，每次新建。
- 「＋收款」不带 `bizType`（仍是 `BIZ_COLLECT`），不会触发门店订单的「换一组码」作废。门店固定码不变。
- near-pay 不用改（C4 已支持任意收款单带 `outOrderNo`）。

## 测试

`RemoteBizPaymentAppServiceTest` 加 1 个：同键两次送同一个收款单号、不带业务类型、不同门店不同号。Pocket 侧随 A7 带上键。
