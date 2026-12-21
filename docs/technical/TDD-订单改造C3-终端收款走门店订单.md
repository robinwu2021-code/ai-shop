# TDD · 订单改造 C3：终端收款走门店订单（2026-12-15）

> **2026-12-15 起不再可配**：终端收款固定 `STORE_ORDER`，配置项与换类型重试都已删除，§1、§2 的切换与回退步骤作废。见 [TDD-刷卡链路统一门店订单号](TDD-刷卡链路统一门店订单号-2026-12-15.md)。

> 状态：**已实现，已合入 main**（分支 `claude/order-c3`，基于 C2 `a6dcabcef`）。依据：Pocket 仓 `docs/订单开发任务-2026-12-15.md` C3；`订单调用链与查询方案-2026-12-15.md` §3.1、§3.3。
> 前提：near-pay C1（`c6fb9d23a`）认得 `STORE_ORDER`，「只收商城单」的终端也放行它（`TerminalOrderCheck.SHOP_BIZ_TYPES`）；ai-shop C2 接收 `STORE_ORDER` 目的地的结果。

## 1. 改了什么

`AcquiringStoreTerminalPaymentPort`（指定终端收款在 near-pay 建单）：

| | 原来 | 现在 |
|---|---|---|
| 建单 `bizType` | 写死 `MALL_ORDER`（一期借用） | 配置 `shop.pay.terminal.biz-type`（环境变量 `SHOP_PAY_TERMINAL_BIZ_TYPE`），`STORE_ORDER` 或 `MALL_ORDER`；**缺省 `MALL_ORDER`，与之前逐字相同**；配别的值启动失败 |
| `bizNo` | 门店订单号（K3 起；之前是合并支付单号） | 不变 |
| 查单、关单 | 按 `MALL_ORDER` | 先按配置的类型；near-pay 回 `PAY_ORDER_NOT_FOUND` 再按另一种查一次（near-pay 查单、关单要类型对上，切换前后建的尝试都要能查到、关掉）。查到了或别的错误不再试 |
| 调用方凭据 | `MALL` | 不变：`MALL_ORDER`、`STORE_ORDER` 在 near-pay 同属 `MALL` 调用方 |

不需要改的（已核对）：
- **付款方式**：`method` 缺省就是 `CARD`，请求里不带（near-pay 只认空、`CARD`、`WALLET_QR`）。推到终端的是「待收单」，店员在终端选刷卡或扫顾客码（§3.3），near-pay 采用时定 `pay_entry`（C1）。
- **操作员**：`BizStoreOrderTerminalPaymentController` 一直把登录员工的员工号（`mch_account_no`）带给 near-pay；near-pay 拦截模式下终端登录的员工要与之相同（`STAFF_MISMATCH`）。Pocket 侧随 A2 核对。
- **终端退款**：near-pay 预建退款只按支付单号和调用方（`MALL`）找原单，不看业务类型，`STORE_ORDER` 单照常能退。
- **结果接收**：终端尝试（`TPA…`）的成功、关单、退款事件不论 `MALL_ORDER` 还是 `STORE_ORDER` 都交终端收款服务（C2）。

## 2. 切换步骤

1. near-pay 部署到含 C1 的版本，配好 `STORE_ORDER` 目的地（MQ 或 HTTP）。
2. ai-shop 部署到含 C2、C3 的版本（缺省仍是 `MALL_ORDER`，行为不变）。
3. ai-shop 设 `SHOP_PAY_TERMINAL_BIZ_TYPE=STORE_ORDER` 重启。之前建的、还没收完的尝试照查照关。
4. 回退：去掉这个环境变量重启。用 `STORE_ORDER` 建的尝试也照查照关。

顺序反了（near-pay 没升级就切）：建单会被 near-pay 拒（不认得 `STORE_ORDER`），收款失败但不落错帐；改回缺省即可。

## 3. 范围

只改「门店零售单（`admission_kind=STORE_SALE`）在指定终端收款」这一条。餐饮、美业结帐改建门店订单是 V2、V4，建了之后走同一个收款口，不用再改这里。

## 4. 测试

`AcquiringStoreTerminalPaymentPortTest`（17 个，加 4 个、改 1 个）：
- 配 `STORE_ORDER` 时建单带 `STORE_ORDER`，`bizNo` 是门店订单号；
- 切换前用 `MALL_ORDER` 建的尝试，按 `STORE_ORDER` 查不到时回退查到、关掉；
- 查得到就不再试另一种；
- 配了别的类型启动失败；
- 原「关单查不到算没有」改成两种都查不到才算。

全量见 Pocket 任务文档 §12.4。
