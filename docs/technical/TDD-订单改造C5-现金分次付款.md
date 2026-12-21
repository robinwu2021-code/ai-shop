# TDD · 订单改造 C5：现金与分次付款（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c5`，基于 C4 `b552c9be3`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C5；`订单调用链与查询方案-2026-12-15.md` §3.5。

## 1. 核对结果：主体已在 K2 完成

| 任务要求 | 现状 |
|---|---|
| `OfflineRecordServiceImpl.record` 改走 K2 的挂单 | 已是：现金写一行 `ord_payment`（`OFFLINE`／`CASH`），同一事务里 `StoreOrderSettlementService.afterOfflineRecorded` 锁订单，再走和收款码、付款链接、终端收款同一个 `settle`（P1） |
| 分次付款 | 已支持：`settle` 按「现金合计 ＋ 收款合计」与应付比较，不足就等下一笔 |
| 现金加刷卡混合付清 | 已支持：终端收款金额必须等于应付减已收（已收含现金） |

## 2. 本次改动：终端收款进行中不收现金

原来终端收款进行中仍可记现金。终端收的是建单时的「应付减已收」，现金一记，终端再付成功就多收。

现在 `afterOfflineRecorded` 在锁住订单后先查终端收款（`StoreTerminalPaymentService.hasActive`），有进行中的就回 `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`，这笔现金随事务回滚、不落库。终端建单也锁同一张订单，两者互斥。终端收款结束（成功、关闭、撤回）后再记现金。

不改的：
- **多付的现金照旧接受**，记入已收（`overpaymentIsAcceptedAndRecordedAsPaidMinor`，原有决定）。
- 现金更正、作废不查终端：作废只会让应付变多，终端少收的部分订单仍待付。
- 已出码（C4）还没付的收款单不拦：顾客再付会成为多收，按 K2 记为异常（`AMOUNT_MISMATCH`）。出码后先收现金的情况由 Pocket（A2）在收现金前作废收款码；ai-shop 侧随 C6 再定。

## 3. 测试（本机 MySQL，`StoreOrderMysqlTest` 64 个全过，新 2 个）

- 分次付现金，累计到应付才付清；
- 先收现金、再刷卡收余额付清；终端收款进行中记现金被拒、不落库。

`BizOfflineRecordFlowTest` 28 个全过。全量见 Pocket 任务文档 §12.4。
