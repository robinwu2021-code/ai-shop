# TDD · 餐饮整桌操作记录与取消结帐提醒（B4.3、B4.2）

| | |
|---|---|
| 状态 | §3 提醒已写；§2 操作记录等批准接口后再写 |
| 分支 | `claude/food-prepay-table-0adaf1` |
| 库表 | 不改，不新建 |

## 1. 现状核对（2026-12-23，基线 `8c0febd8f7`）

现有接口只有 `POST /biz/x/food/check/action/list`：只读 `fnb_operation_receipt` 里 `object_type=CHECK` 的行，
返回操作人编号，没有姓名。先付桌没有预点单，用不了它。

| 动作 | 记在哪 | 有操作人 | 有原因 | 现有接口返回 |
|---|---|---|---|---|
| 开台、换桌、并台、改座位、清台、作废 | `fnb_operation_receipt`（CHECK） | 有 | 有填就有 | 返回 |
| 移菜、移批次、冻结与解冻 | `fnb_operation_receipt`（CHECK） | 有 | 有 | 返回 |
| 先付桌换桌 | `fnb_table_operation` | `created_by` | 有 | 占用历史只返回 `operatorNo` |
| 购物车加菜、改菜、删菜 | `fnb_operation_receipt`（CHECK_CART） | 有（顾客自己加的是顾客号） | 没有 | 不返回 |
| 下单、加单 | `fnb_order_batch` 的 `operator_no`、`created_at`、`accepted_at` | 有 | 不需要 | 不返回 |
| 撤回下单 | `fnb_operation_receipt`（ORDER_BATCH） | 有 | 有 | 不返回 |
| 后付外带未收款交餐、作废 | `fnb_operation_receipt`（ORDER_BATCH） | 有 | 有 | 不返回 |
| 做菜、出菜、上菜、重做、报损、交接 | `fnb_kitchen_event` | `created_by` | 有填就有 | 不返回 |
| 申请、撤回、驳回、处理退菜 | `fnb_return_action` | 有 | 有 | 不返回 |
| 顾客入桌、驳回入桌 | `fnb_operation_receipt`（GUEST_SESSION） | 有 | 没有 | 不返回 |
| 发起结帐 | `fnb_settlement` 的 `created_by`、`created_at` | 有 | 不需要 | 不返回 |
| **取消结帐** | **行业库只有状态变成 CANCELLED** | **没有** | **没有** | 不返回 |
| **收款** | **行业库只有状态变成 SETTLED** | **没有** | 不需要 | 不返回 |

两处要零售配合。店员取消结帐走零售的 `/biz/store-orders/{storeOrderNo}/cancel`，收款也在零售做。
`STORE_ORDER_CANCELLED` 带原因、不带操作人；`STORE_ORDER_PAID` 带金额、渠道、时间，不带操作人。
零售的 `ord_status_log` 有事件、操作人、时间三栏，取消时写了操作人；收款时有没有写成收银员，要零售确认。

目前帐单退回开着时，`fnb_check.updated_by` 写的是**发起结帐的人**，不是取消的人，不能拿它当取消人。

各表时间口径不同，合并排序前必须先换算，否则会差出时区的小时数：

| 口径 | 行 |
|---|---|
| 本机时区 | CHECK、CHECK_CART、GUEST_SESSION、`fnb_return_action` 的「已处理」 |
| UTC | ORDER_BATCH、`fnb_kitchen_event`、`fnb_settlement`、`fnb_order_batch`、`fnb_return_action` 其余动作 |

## 2. 操作记录（待批准）

### 2.1 新接口

`POST /biz/x/food/table/record/list`，权限 `ORDER_VIEW`，与现有动作日志相同。旧接口不动。

请求：`{"checkNo": "…"}` 或 `{"batchNo": "…"}`（先付桌），二选一，加 `page`、`size`。

| 返回字段 | 说明 |
|---|---|
| `recordNo` | 来源加原编号，去重用 |
| `action` | 动作码；不认识的码客户端显示原文，不能丢行 |
| `occurredAt` | 时刻，已统一口径 |
| `actorKind` | `STAFF`、`CUSTOMER`、`SYSTEM` |
| `actorNo` | 员工号；顾客只给种类，不给编号 |
| `actorName` | 员工姓名；查不到为空，客户端显示员工号 |
| `reason` | 原因，没填为空 |
| `itemName`、`quantity` | 涉及的菜与数量，没有为空 |
| `amountMinor`、`currency` | 涉及的金额，没有为空 |

服务端按上表逐张读，换算时间后合并，按时间倒序分页。一桌的记录量小，在内存里合并。
员工姓名用日结会话的那一处查询，类名待它给出，本分支不另写。

### 2.2 补写缺的记录

行业库这边不加表、不补写：发起结帐从结帐单读得到。取消与收款的人在零售，请零售加一个只读接口：

> 按 `entityNo`、`storeNo` 与一批门店订单号，返回每张单的付清、取消记录：事件、操作人种类与编号、时间、原因、收款方式与金额。
> 数据取自 `ord_status_log` 与收款记录，不改交易库结构。

零售没做好之前，这两行照样显示动作，`actorNo`、`actorName` 为空，不拿发起结帐的人顶替。

## 3. 取消结帐的提醒（已写）

原来的情况：取消后会发「结帐变了」与「预点单变了」，各台手持机收到 `FOOD_TABLE` 刷新，但没有文字或语音。

现在：一桌的结帐取消后，没设过规则的门店默认播「5 桌结帐已取消，帐单重新打开」，繁体市场用繁体。

- 走现有的门店通知（`fnb_notice_delivery` 加 `FOOD_NOTICE`），事件 `DINING_SETTLEMENT_CHANGED`、动作 `CANCELLED`。
- 门店设过这条规则的照门店的；设过又停用的不播。
- 先付与外带的结帐单没有帐单可重新打开，默认不播。

**限制**：服务员通知由先来领的一台播，不是每台都播。要每位店员都看到，由 Pocket 做：
收到 `FOOD_TABLE` 刷新后，发现这桌从 `SETTLING` 变回 `OPEN`，就在桌台上提示「结帐已取消，帐单重新打开」。
后端不用改，每台连着的手持机都会收到这个刷新。

## 4. 验证

`FoodNoticeServiceTest`：取消只播一次、重投不多播；开始收款、付清、没有帐单的结帐单不播。
真机播报没有验。
