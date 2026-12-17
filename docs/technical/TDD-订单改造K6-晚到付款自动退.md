# TDD · 订单改造 K6：晚到的付款自动退（2026-12-15）

> 状态：**门店订单部分已实现，已合入 main**（分支 `claude/order-k6`，基于 C8）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` K6；状态机 §10 第 4 条。

## 门店订单（本次）

1. 门店订单取消（含逾期取消）之后，才付成功的收款码 / 付款链接收款，挂上时照旧记一行收款，标异常 `exception_reason=LATE`（K2 已有）。
2. 新任务 `store-order-late-collection-return`（每 5 分钟，`shop.job.enabled=true` 时启用）扫这些收款里还没退回的，逐笔经 C8 的 `CollectionRefundPort` 向 near-pay 原路退全额。
   - 外部退款号 `LTR` + 支付单号摘要，重发幂等。
   - near-pay 回已退：记一行退回（`purpose=REFUND`、`note=RETURN`，指回原收款）。
   - 回处理中：下轮再问。
   - 回失败：告警，转人工。
3. 退款事件先到也一样：`recordCollectionRefund` 发现原收款是 `LATE`，就记成退回，不算订单的退款。订单状态、已退、退款事件都不动；同一个 near-pay 退款单号只记一次。

终端刷卡的晚到收款要刷卡退，不在这里自动退，仍走现有的「退回异常收款」（P3 B5，运营端有列表）。

## 合并支付单（未做，随 C7）

合并支付单的线上收款目前在 ai-shop 只有商城单这条路：关单后到账的回 IGNORED，留给人工。要等 C7 把合并支付单的线上收款统一到 `OnlinePaymentService`，K4 建出多店合并支付单之后，才能在同一处记 `LATE` 并原路退。验收里「合并支付单」那一半放到 C7 一起做。

## 测试

`StoreOrderMysqlTest` 新 1 个（68 个全过）：
- 取消后到账记 `LATE`；
- near-pay 处理中时先不记；
- 成功后记一行退回；
- 重跑不再找 near-pay，外部退款号不变；
- 订单仍是已取消、已退 0。
