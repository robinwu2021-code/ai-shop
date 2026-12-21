# TDD · 订单改造 C8：门店订单统一退款（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c8`，基于 C9）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C8；`订单调用链与查询方案-2026-12-15.md` §4.2–4.4。

## 1. 接口

```
POST /biz/store-orders/refunds      { storeOrderNo, amountMinor?, reason?, requestKey }
POST /biz/store-orders/refunds/get  { storeOrderNo, refundNo? }
→ { refundNo, storeOrderNo, amountMinor, currency, replayed,
    legs: [{ kind, payOrderNo, amountMinor, outcome, refundNo, failCode }] }
```

- 退款要当前门店的 `mch:pay:refund`；查进度给有退款或收款权限的人。凭店长授权单退刷卡的，仍走旧入口 `/biz/store-orders/{no}/terminal-refunds`。
- `amountMinor` 不传 = 退剩余可退全额；TWD 只收整数元。
- `requestKey`：8–64 位。同一个键重放回同一结果（`replayed=true`）；同键但金额或原因不同报 `CONFLICT`。
- `lines`（按商品退）不在这里做：按商品退走售后。
- 两条路由已在 `ShopStoreMemberRoutes` 登记。顺带补登 C4 漏掉的 `POST /biz/store-orders/collections`：商家登录合并后，没登记的经营接口会回 70006。`BizEndpointPermTest` 里也补了这三条。

## 2. 怎么退

1. **定计划**：锁门店订单的事务里定。订单须已付（待发货、履约中、已完成）。列出本单收进来的每一笔：现金等端上补录的线下收款，加上挂在订单上的收款（终端刷卡、出码、付款链接）。每笔可退 = 实收 − 已退 − 别的退款在途。按付款倒序逐笔分摊，直到退满。计划写进退款义务表 `ord_refund_obligation`：
   - 退款号 `SRX` + 29 位摘要，由门店、订单、请求键算出；
   - 每笔一行，`kind` 是 CASH / CARD / COLLECT，`source_no` 是被退的收款行号。
   - 不用加表。
2. **逐笔执行**（事务外）：
   - **CASH**：经结算服务记一行负数流水（`source=OFFLINE`、`purpose=REFUND`、`corrects_record_no` 指向原收款），回 `CASH_TO_RETURN`，提示店员退现金。
   - **CARD**：交给 `StoreTerminalRefundService.create`（`kind=AUTO`，near-pay 判当天全额撤销还是退款），回 `TERMINAL_REQUIRED`，到终端执行。结果照旧走 `REFUND_SUCCEEDED` 落帐。
   - **COLLECT**：经新端口 `CollectionRefundPort` 调 near-pay 商家退款口原路退（外部退款号 = 这一笔的键，重发幂等），回 `PROCESSING`。
     - near-pay 当场回成功的，立即落帐。
     - 否则等 `STORE_ORDER.REFUND_SUCCEEDED` 事件：`OrderPaymentResultServiceImpl` 对非终端单号改调 `recordCollectionRefund`，以前是直接忽略。
     - 或者在 `/refunds/get` 时回查。
   - 某一笔失败，就标 `FAILED` 带错误码，其余照常执行。
3. **落帐**（`StoreOrderSettlementService.recordOrderRefund`，终端退款也改走同一段 `applyRefund`）：
   - 按本单全部退款行重算已退；
   - 退完经 O10 转已退款，并**归还库存**（按本单 SKU 行调 `StockPort.restore("SRF"+单号)`，只在本次转成已退款时调一次，失败只告警）；
   - 发 `SubOrderRefunded`、`StoreOrderRefunded`；
   - 同一 source + 键只记一次。
   - 旧的整单现金退款入口（`/biz/payment/offline-records/{r}/refund`）退完后也归还库存。

## 3. 已知限制

- 旧现金退款入口仍是整单整笔，没有改调新服务。它与新服务共用落帐和归还库存；Pocket 改用新入口后（A4）旧入口可删。
- 原路退依赖 near-pay 对 `STORE_ORDER` 发退款事件（状态机 §10 第 3 条的开关）；事件没开时靠查进度时回查。
- 只付了部分、尚未付清的单不能退（先取消，或付清后退）。

## 4. 测试

- `StoreOrderMysqlTest`（本机 MySQL，67 个全过，新 2 个）：
  - 现金先退 400、同键重放不多退、同键不同金额冲突、超额拒绝，再退剩余 → 已退款，并按 SKU 归还库存；查最近一次；已退完不能再退。
  - 现金 400 + 扫码 600：退 800 时倒序先扫码 600（处理中），再现金 200；超额拒绝；near-pay 事件落帐；查进度回查成功不重复记；最后退剩余 → 已退款。未付的单不能退。
- `BizOfflineRecordFlowTest` 28/28、`OrderPaymentResultServiceTest` 14/14。
- `PocketRoutesAdmissionTest`、`StoreScopedDailyRoutesFlowTest` 通过。
- `BizEndpointPermTest` 只剩基线里原有的打印接口两项。

## 5. 订单领域第 3 期补充（2026-12-16）

**接口**

- 新增 `POST /biz/store-orders/refunds/preview { storeOrderNo, amountMinor? }` → `{ storeOrderNo, currency, refundableMinor, legs[{ kind, route, paymentMethod, payOrderNo, amountMinor }] }`。只读，不占额度；未付、已取消回 0；超过可退报 `PAY_REFUND_EXCEEDS`。
- `legs` 每笔多了 `route`（CASH / TERMINAL / ORIGINAL）、`paymentMethod`、`nextStep`（RETURN_CASH / GO_TERMINAL / WAIT / MANUAL_CONFIRM / NONE）、`failMessage`（按请求语言）。
- 支付单详情的退款行多了 `pendingReason`、`failCode`。
- 订单列表的退款状态多了 `TO_CONFIRM`（渠道查不出结果，等人工确认）。

**修掉的问题**（都先有失败的测试）

- 原路退超时，以前会卡住，后面几笔也不退；现在按处理中占着额度，继续退后面的，之后用同一个退款号回查。
- 退款成功事件到了，义务行没跟着关，订单一直显示退款中。
- near-pay 还在处理的终端退款，以前到时间会被当成过期。

**开关**：`shop.pay.order-refund-only`（默认关）。打开后，属于门店订单的收款不能再走 `/biz/payment/refund`，报 `STORE_ORDER_REFUND_REQUIRED`。商家端 App 的「收款流水」已改：先用支付单号查预览（`/biz/store-orders/refunds/preview` 也收 `payOrderNo`），属于门店订单的走订单退款，没有订单的照旧。等新版 ai-shop、商家端 App 和 Pocket 都铺开后再打开。

**已知限制**

- 统一退款要操作人自己有 `mch:pay:refund`；凭店长授权退刷卡的仍走终端退款入口。
- 预览没有扣掉直接在终端发起、还没完成的退款；这种情况由建终端退款那一步拒绝。

**测试**：`StoreOrderMysqlTest.everyWayOfPayingIsRefundedFromTheOrderInPartThenInFull` —— 现金、刷卡、扫码、钱包码、收款码、链接各先退 400 再退完，核对订单已退、付款流水、发票各调整一次。渠道与发票用的是假实现。
