# TDD · 订单改造 C6：取消时作废收款单（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c6`，基于 C5 `071f50f55`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C6；`订单调用链与查询方案-2026-12-15.md` §4.1。

## 1. 核对

| §4.1 步骤 | 现状 |
|---|---|
| 锁单；`WAIT_PAY`、已收 = 0、没有终端收款进行中 | 已有（K2、K3） |
| 状态机 P2 | 已有（K2，看行数、写流水） |
| **没有收款单待确认；作废还开着的收款单** | **本次新增** |
| 释放库存 | 已有（`stock.release`） |
| 行业回写 | 已发 `StoreOrderCancelled`（带 `caller`，K5）。餐饮、美业的单要等 V2、V4 改建门店订单后才走这里，回写随它们做 |

## 2. 新增

- 新端口 `OpenCollectionPort.voidOpen(storeNo, storeOrderNo, operatorNo)`（shop-base `spi.pay`）。
- 实现 `StoreOrderOpenCollections`（shop-gateway）：经 near-pay「业务单收款」口列出本单的收款单（C4 起含门店订单出码与「＋收款」带订单号的），`PENDING`、`EXPIRED` 的逐张调作废（原因 `ORDER_CANCELLED`，操作员是取消的店员）。near-pay 作废前先向渠道补查。
  - 有一张已收了钱（`PAID` 或 `paidMinor > 0`），或作废后仍是 `PENDING`（付款结果未定）→ 回 false。
  - 没有独立支付服务时回 true。
- `StoreOrderServiceImpl.cancel`：`WAIT_PAY` 的单先调它（在数据库事务外），回 false 就报新错误码 `STORE_ORDER_COLLECTION_PENDING`（20034，「这张订单的收款码或付款链接还有付款在确认中，请稍后再取消」；文案 2026-12-23 改过，见 [TDD-取消未付单关支付单](TDD-取消未付单关支付单.md) §7.4），不取消；near-pay 不可达也不取消（异常原样抛出）。之后照原来的事务取消。
  - 作废了、但随后取消没成（这时被付清）：无害，收款单已作废，需要时再出一组码。
  - 已取消的单再取消不再找 near-pay。

已知限制：near-pay 列表里过了期限但尝试还没结案的单显示 `EXPIRED`，作废失败时也还是 `EXPIRED`，这里当成已结束；万一之后付成功，按 K2 记为取消后到的异常收款（`LATE`），由 K6 原路退回。

## 3. 测试

- `StoreOrderOpenCollectionsTest`（新，3 个）：待付、过期的作废，已作废的不动；作废不了、已付的拦下；没有收款单、没有支付服务不拦。
- `StoreOrderMysqlTest`（本机 MySQL，65 个全过，新 1 个）：作废不了时取消被拒、订单仍待付；能作废时取消成功；已取消再取消不再调支付服务。
- `BackendI18nParityTest`、`ErrorCodeUniqueTest` 通过；术语表按 `scripts/gen-glossary.mjs` 重新生成。
