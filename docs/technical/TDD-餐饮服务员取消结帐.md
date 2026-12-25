# TDD · 餐饮服务员取消还没收钱的结帐

状态：已实现（代码与自动化测试；Pocket 还没接，见 §2.6）。档位 1（加一个端点，零售不改）。

依据：用户 2026-12-24 定「服务员可以取消结帐，限未收款」。服务员不加 `biz:order:create`。

## 0. 要做到什么

| AC | 内容 |
|---|---|
| AC1 | 服务员能取消一分钱没收过的后付结帐，整桌与外带都行；取消后这桌回到用餐中，能加菜、能再结 |
| AC2 | 收过钱的拒绝，退掉了也算收过；仍由收银员或店长先退款再取消 |
| AC3 | 付款码或付款链接还开着、没人付的：码作废，结帐取消，旧码之后付不了。刷卡处理中、付款结果不明的拒绝，结帐单和桌台不动 |
| AC4 | 取消记操作的服务员和原因；重复提交结果一样，不会取消第二张结帐单 |
| AC5 | 中途断掉，由现有的事件或恢复任务收尾，桌台不会一直停在结帐中 |
| AC6 | 收银员、店长现在的取消方式不变 |

## 1. 现状（读代码核对）

| 场景 | 现在怎么取消 | 权限 | 服务员能不能 |
|---|---|---|---|
| 先付（堂食、外带，没付） | `POST /biz/x/food/batch/cancel` | `biz:verify` | **已经能**。零售关单时在锁内查：有进行中的收款或收过钱就不关，餐饮回冲突 |
| 后付整桌 | 零售 `POST /biz/store-order/cancel` | `biz:order:create` | 不能 |
| 后付外带 | 同上 | 同上 | 不能 |

零售已有给行业用的 `IndustryStoreOrderPort#cancel`，不查店员的权限码，餐饮独立部署时的远程实现也有。
收过钱、刷卡处理中、付款结果不明，它都会拒绝。付款码、付款链接还开着，或储值付款等顾客确认时，
它会先把那笔作废，作废成功才取消订单。作废前支付服务会先向渠道查一次，付了的不会被取消。

餐饮看不到有没有进行中的收款：`IndustryStoreOrderPort.View` 只有已收、已退的金额。就算能先查，查完到取消之间也可能刚好出码，
所以这个判断放在零售的订单锁内。

## 2. 方案

### 2.1 三种场景

| 场景 | 做法 |
|---|---|
| 先付 | 不改，沿用 `batch/cancel` |
| 后付整桌 | 新端点；零售取消后结帐单转 `CANCELLED`，帐单从结帐中回到用餐中 |
| 后付外带 | 同一个新端点；没有桌要退回，这批回到没结帐，可以再结。**不停厨房、不作废菜**，作废仍走 `batch/unpaid-pickup/cancel`（`biz:aftersale`） |

### 2.2 端点（餐饮）

`POST /biz/x/food/settlement/cancel`，不用 `Idempotency-Key`（见 §6）。

- 权限：与发起结帐相同，有 `biz:order:create`，或同时有 `biz:verify` 和 `mch:pay:collect`。不加新权限码，V8 不改。
- 入参：`settlementNo`（≤32）、`version`、`reason`（必填，≤64，零售的上限）。
- 返回：`DiningSettlementVO`，与发起结帐同一个。

| 结帐单 | 处理 |
|---|---|
| 别的店、先付的、查不到 | 查不到 |
| `FROZEN`（订单还没建好） | 冲突，稍后再试；恢复任务会先把它建好或撤掉 |
| `COLLECTING` | 核对版本，再走 2.3 |
| `CANCELLED` | 原样返回 |
| `SETTLED` | 冲突 |

### 2.3 步骤

1. 餐饮读结帐单、核对版本，不改状态。
2. 收过钱（退掉的也算）就拒绝；没有的，事务外调零售的取消（2.4）。被拒就原样回给店员，结帐单和桌台都不动。
3. 调现有的 `DiningPostpayCheckout#recover`：结帐单转 `CANCELLED` 并发事件，再把帐单退回用餐中，各是各的事务。

第 2 步之后断掉，零售的 `STORE_ORDER_CANCELLED` 事件或恢复轮询会走同一段 `recover`。店员重试时零售对已取消的单原样返回，再补第 3 步。
不加表、不加字段；谁取消的由零售记在订单上，餐饮的整桌记录从 X19 的只读接口取。

### 2.4 零售这边：直接用现有的取消（2026-12-24 定）

调现有的 `IndustryStoreOrderPort#cancel`，零售不改代码。

| 这张单的收款 | 零售怎么做 |
|---|---|
| 付款码、付款链接还开着，或储值付款等顾客确认 | 先作废那笔收款，再取消订单。作废前支付服务会先向渠道查一次，付了的作废不掉，也就取消不了 |
| 刷卡处理中 | 拒绝，`STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS` |
| 付款结果不明 | 拒绝，`STORE_ORDER_COLLECTION_PENDING` |
| 收着钱（没退完） | 拒绝，`STORE_ORDER_STATE_INVALID` |

**收过又全退的由餐饮拦**：调零售之前先看订单视图，已收或已退只要有一个大于 0 就拒绝。
看完到取消之间如果刚好收进一笔，零售在订单锁内还会再查，不会把收着钱的单取消掉。

一处看不到：现金登记后又作废的，零售按没收过算，视图里没有，服务员能取消。

### 2.5 没有选的做法

零售另加一个「有收款就拒绝、不作废」的取消。那样服务员出过码、顾客说要加菜时，要等码过期或请收银员取消，还要零售多一个方法，没有选。

### 2.6 手机（Pocket，另外排）

服务员点「取消结帐」时改调新端点；收银员可以继续用原来的，也可以一起换。

### 2.7 改哪些文件

| 模块 | 文件 |
|---|---|
| 餐饮 api | `DiningCheckoutService` 加 `staffCancel`；内部接口加一个命令 |
| 餐饮 core | `DiningCheckoutServiceImpl`、`DiningPostpayCheckout` |
| 餐饮 web、server | `BizSettlementController`、`RemoteDiningCheckoutService`、结帐的内部端点 |
| 网关、文档 | 路由清单、`TDD-餐饮角色权限与待授权入桌.md` 里「由收银台取消」那一句 |

## 5. 测试（2026-12-24）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | 整链 `FoodStaffCancelCheckoutNativeIT#aWaiterCancelsAfterShowingACodeAndTheOldCodeIsDead`：服务员结整桌、取消、加菜、再结、收清；`#aTakeawayCheckoutIsCancelledWithoutStoppingTheKitchen`：后付外带取消后再结，厨房的菜不变 | 通过 |
| AC2 | 整链 `#unclearOrCollectedCheckoutsStay`：收过一笔的被拒；单元 `DiningPostpayCheckoutTest#staffCannotCancelOnceMoneyWasTaken`：收过又全退的被拒 | 通过 |
| AC3 | 上面第一条：码作废、取消的单不能再出码；`#unclearOrCollectedCheckoutsStay`：付款结果不明的被拒，桌台不变。刷卡处理中的拒绝在零售，这里没有单独走 | 通过 |
| AC4 | 第一条里重送一次，结果一样；订单上记了原因，支付服务收到的操作人是这位服务员 | 通过 |
| AC5 | 单元 `DiningPostpayCheckoutTest#staffCancelFinishesWhatWasInterrupted`。整链没有中途断掉的用例 | 通过 |
| AC6 | 收银员的方式没有改代码；服务员直接调零售的取消仍被拒，在第一条里 | 通过 |

整链照正式库结构、三个库分开跑，支付服务是假的，没有真实扣款、真实扫码。

## 6. 已定的三点（2026-12-24）

1. 用零售现有的取消，开着的码作废后取消（2.4）。
2. 收过又全退的，服务员不能取消，由收银员或店长做。
3. 不进首店包，只进 v2。

**偏差**：端点原写要 `Idempotency-Key`，实现时去掉了。入参已经是结帐单号，已取消的原样返回，重复提交不会取消第二张。
