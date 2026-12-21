# TDD · 订单改造 C7：线上收款统一与晚到付款自动退（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-c7`，基于 Q）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C7；`订单调用链与查询方案-2026-12-15.md` §3.6；状态机 §10 第 4 条（G4）。

## 做了什么

- **新服务 `OnlinePaymentService`**（`trade.payment`）：线上单建 near-pay 支付单、关单都走它。
  - 商城下单（`OrderServiceImpl.openPayOrder`）和餐饮先付（`IndustryCheckoutServiceImpl.openPayOrder`）已改成调它。
  - 美业顾客自助在 V4 接。
- **开关 `shop.order.online-pay.unified`**：
  - 默认 `false`，业务类型照旧（商城 `MALL_ORDER`、餐饮 `FOOD_CHECK`）。
  - `true` 时一律用 `PAY_GROUP`，调用方单号是合并支付单号；near-pay 把事件发到 `STORE_ORDER` 目的地。
  - **打开前**，near-pay 要先配好 `near-pay.results.destinations.STORE_ORDER.*`，否则投递记 BLOCKED。这条已在待审批的运维配置里。
- **关单**：先按当前口径关；查不到支付单（切换前建的单），再按旧口径关一次。在事务提交后执行，和原来一样。
- **结果推送**：`OrderPaymentResultServiceImpl` 收到 `PAY_GROUP` 时，和商城单走同一条路（按合并支付单号找订单，回查后 `markPaid`）。原来 `PAY_GROUP` 只送达、不入帐。
- **晚到付款（G4）**：
  - 订单已取消或已关，又收到付款成功：
    - 回查确认是这张支付单、金额一致后，`recordLateOnline` 在第一张门店订单上记一行线上收款。这一行的异常是 `LATE`，`note` 记业务类型。单店没有合并支付单时，按门店订单号找。
    - 不转订单状态。
    - 唯一键保证同一支付单只记一次。
  - 回查不符回 409，让 near-pay 稍后再推。
  - `LateCollectionReturnJob`（K6 的任务）同时处理线上晚到：按记下的业务类型调 `PaymentPort.requestRefund`，用系统操作员、退全额，外部退款号与 K6 同一算法。
    - 退成功：记一行退回（`note=RETURN`、`source=ONLINE`）抵掉。
    - 处理中：下一轮再查。
    - 失败：转人工。
  - 原来的做法是「送达即可，留给人工」。

## 没做

- **商城付款发起**（`SettlePort.initPayment` → near-pay 普通付款）仍按商城口径，开关只影响建支付单和关单的业务类型。
  - 打开开关后，near-pay 的普通付款要能按 `PAY_GROUP` 找到这张支付单。这一点要在 T 阶段联调确认。
  - 开关默认关，所以现网行为不变。
- **餐饮先付的结果入帐**（`FOOD_CHECK` 现在仍被 ai-shop 拒）在 V3 做。
- **美业顾客自助**在 V4 做。

## 测试

- `OnlinePaymentServiceTest`（3 个）：
  - 开关决定业务类型；
  - 建单取第一家门店，门店解析不出来时不建；
  - 关单查不到支付单时按旧口径再关一次；
  - 开关关时只用旧口径。
- `OrderPaymentResultServiceTest`（16 个）：
  - 新增：`PAY_GROUP` 走商城路径；
  - 新增：关单后到账记晚到，重放回 IGNORED，回查不符回 409；
  - 原来的「`PAY_GROUP` 只送达」测试改为只测「＋收款」。
- `StoreOrderMysqlTest`（本机 MySQL，70 个）新增 1 个：
  - 晚到只记一次；
  - 任务在「处理中」时不记，成功后记一行退回；
  - 重跑不再找 near-pay；
  - 订单仍是已取消、已退为 0。
- `ConsumerOrderFlowTest`、`GroupOrderFlowTest`、`MultiStoreOrderScopeTest` 以及 `Industry*` 测试都通过。
