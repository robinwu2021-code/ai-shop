# TDD-美业只退一项作废对应任务

状态：已实现，已合入本地 v2 与 Pocket main，未部署
关联：[美业-任务清单](美业-任务清单.md) 1.34、[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q22
创建：2026-12-22 · 最后更新：2026-12-22

一张门店订单里有两项服务，只退其中一项：退掉的那一项不能再开工，它的时段放出来，剩下的做完工单就能收尾。

## §0 对账一 · 需求 → 设计

原需求只有任务清单的一句话，这里写成验收条件。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 按项退成一项，还没开工的那一项作废，时段立即放出，另一项照常开工、完工 | `StoreSaleCheckout#voidRefundedLines` |
| AC2 | 另一项已经做完时，退掉没做的那项，工单随即服务完成 | 同上，走 `ServiceCompletion#finishIfSettled` |
| AC3 | 各项一次次退完，工单作废、预约取消，与全额退款结果相同 | 同上，走 `voidWorkOrder` |
| AC4 | 退款通知还没到，退掉的那一项也开不了工 | 开工前向零售查一次（`ServiceTaskWorkflowServiceImpl#refreshSales`） |
| AC5 | 预约线上付、到店前退掉一项，到店开单后那一项直接作废 | `StoreSaleCheckout#bindAppointmentOrder` 绑完后处理一次 |
| AC6 | 只按金额退（补偿、打折）、退已开工的，任务都不动 | 没有已退份数就不处理；只作废没开工的 |
| AC7 | 重复通知不多作废 | 已作废的份数从已退份数里减掉 |
| AC8 | 按门店现价建的美业单也能按行退 | 零售 `StoreOrderGate#lineRefundable` |
| AC9 | Pocket 退款页选了项目，就按项送 | Pocket `RefundController`、`RemoteOrders` |

**孤立项**：无。

## §1 现状与影响面

- 零售按行退（`ServiceLineRefunds`）已经上线，但只放开了走试算的先付单。美业现在默认按门店现价建单（`admission_kind=STORE_SALE`），带 `lines` 会回 `BAD_REQUEST`。
- 退款通知 `STORE_ORDER_REFUNDED` 不带行。零售已有按单查每行已退份数的端口 `IndustryOrderRefundPort#items`，餐饮在用。
- Pocket 退款页能勾项目和件数，送出去时只剩金额。
- 不受影响：餐饮（履约方式不是到店服务，走它自己的「按菜退」）、零售自己的单、全额退款、记履约。

## §2 方案

### 选择

- **不给事件加行**。钱退成与份数记到行上可能不在同一刻，通知也可能丢；查询拿到的是当时的真实份数，重复处理没有副作用。
- **零售门店现价单复用到店服务单那一段**（钱退成了才记份数），不走餐饮的「先占份数」：美业没有先停做再退款的审批。

### 契约变更

- `POST /biz/store-orders/refunds`、`/preview`：美业按门店现价建的到店单也接受 `lines`，预览也返回 `lines`。字段不变。
- 端点、库表、权限码、词条、配置：无。

### 规则

1. 退掉的份数按订单行算。门店现价单的一行是同一服务的几份，行标识是绑定行的 `source_line_ref`（即订单行 `source_batch_no`）；试算单一项任务一行，用 `source_component_ref`。
2. 一行退了 n 份，减去这一行已作废的份数，剩下的从排在最后的未开工任务开始作废。同一服务有两份、退一份时，保留先做的那份。
3. 已开工的不动。做过之后要退钱归售后（任务 2.20）。
4. 作废之后的收尾与全额退款共用一段：全部作废就作废工单并取消预约；否则放掉作废项的时段，其余都了结了就收尾。这一段是 `settleVoided`，到店撤单也用它。
5. 处理时机：收到部分退款通知、开工前、某项完工后、到店绑定后，以及恢复任务复查试算单时。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../StoreOrderGate.java` | 新增 `lineRefundable`：到店服务的行业单，两种准入都算 |
| 修改 | `shop-core/.../StoreOrderRefundServiceImpl.java`、`StoreOrderSettlementServiceImpl.java` | 按行退的几处判断改用它 |
| 修改 | `shop-core/.../IndustryOrderRefundPortImpl.java` | `items` 点名读出 `source_batch_no`，这一列默认不随实体读出 |
| 修改 | `beauty-core/.../StoreSaleCheckout.java` | `voidRefundedLines`；收尾段与全额退款共用 |
| 修改 | `beauty-core/.../PricedCheckout.java` | `componentRef` 放开到包内 |
| 修改 | `beauty-core/.../ServiceTaskWorkflowServiceImpl.java` | 开工前已付的单也查一次 |
| 修改 | `beauty-core/.../BeautySourceConfiguration.java` | 注入退款端口 |
| 修改 | `BeautyArchitectureTest`、TDD-美业与零售隔离 §1.1 | 白名单加 `IndustryOrderRefundPort`，只用 `items` |
| 修改 | Pocket `feature/orders` 的 `MixedRefund`、`RemoteOrders`、`Orders`、`OrderActions` | 选了项目就带 `lines` |

## §5 对账三 · 实现 → 需求（测试）

测试类：美业 `StoreSaleCheckoutIT`、`PricedCheckoutIT`；零售 `IndustryServiceOrderMysqlTest`；Pocket `MixedRefundTest`。都连本机 MySQL 或假服务，没有连 .61。

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `refundingOneLineVoidsOnlyItsTask` | ✅ 改前失败 |
| AC2 | `refundingTheLastOpenLineFinishesTheWorkOrder`；试算单 `partialRefundAfterTheRestIsDoneClosesTheOrder` | ✅ 改前失败 |
| AC3 | `refundingPiecesOfAMergedLineVoidsTheLastTaskFirst` | ✅ 改前失败 |
| AC4 | `refundedTaskCannotStartEvenWithoutTheNotice` | ✅ 改前失败 |
| AC5 | `lineRefundedBeforeArrivalIsVoidedOnArrival` | ✅ 改前失败 |
| AC6 | `amountOnlyOrStartedLineRefundLeavesTasksAlone` | ✅ 守住不变 |
| AC7 | `refundingOneLineVoidsOnlyItsTask` 里同一通知发两次 | ✅ |
| AC8 | `storePricedServiceOrderIsRefundedByLineToo` | ✅ 改前失败 |
| AC9 | `pickedServicesAreRefundedByLine`、`linesThatDoNotMatchTheOrderFallBackToAmount` | ✅ |
| 任务 1.36 | `recoveryVoidsTheLineWhoseNoticeCameBeforeItsQuantity`、`recoveryFinishesTheWorkOrderWhenTheRefundNoticeIsLost` | ✅ 改前失败 |

改了两条旧用例：`refundedLineDoesNotBlockTheOthers`、`finishingARefundedTaskStillClosesTheOrder` 原来是先退掉再开工，现在开不了工，改成做着的时候被退掉。

## §6 对账二 · 设计 → 实现

**与设计一致**：不改事件，不改表、权限码、词条、配置；接口字段不变。

**实现时多出来的**

- 零售 `items` 一直读不到行标识：`OrdItem.sourceBatchNo` 默认不随实体读出，返回总是空。美业靠它把行对回任务，餐饮「已结帐的桌按菜退」也拿它核对行。改成点名读。餐饮会话同一天独立修了同一处，合并时保留了它那份写法。
- 商家订单详情的行补上按行号排序（`MerchantOrderServiceImpl#toVO`）：Pocket 按位置把详情的行和可退行对上，两边顺序要一样，否则同名的两行可能退错。

**已知限制**

- 预约线上付、到店前退掉一项：到店开单才作废，在那之前那一项的时段还占着。
- 退款结果抢在零售记份数之前到、或者通知丢了：恢复任务每 5 分钟复查一次还没开工的项目，退掉的作废、时段放出（`StoreSaleCheckout#recheckPaid`，12-22 补）。在这几分钟里那一项开不了工，但时段还占着。工单开出超过 3 天的不再复查，等开工、完工时查。
- 零售暂时查不到时，已付的照常开工，不拦。
- 做着的时候被退掉的那一项不动，归任务 2.20。

**没有验证的**：没在 .61、.81 或真机上跑过。
