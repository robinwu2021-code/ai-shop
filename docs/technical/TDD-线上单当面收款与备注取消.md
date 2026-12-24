# TDD-线上单当面收款与备注取消

状态：已实现（§2.10 于 2026-12-24 补，未合入 v2；其余 2026-12-23 已合入 v2，未部署；上线前先执行 n_trade V18、V25）
关联需求：`docs/technical/零售-功能清单.md` RTL-F12（订单备注、人工转已付、关单）；出处是 Pocket 订单页提的七条
创建：2026-12-23 · 最后更新：2026-12-24

商家在手机上处理线上订单时补三件事：确认当面收款时记下收款方式并进班次，写店内备注，取消还没付款的单。

档位 1：动了端点、三列库表、一个错误码。

## 验收标准

- AC1：Given 一张待当面付款的线上单 When 店员选「现金」确认 Then 订单转已付，`ord_payment` 多一行现金，收款人是这位员工，时间按 UTC 存，当班收银员的班次能归集到它。
- AC2：Given 选了银行转账、刷卡机或其他 When 确认 Then 同样记一行，但不进现金班次；详情带出收款方式。
- AC3：Given 一笔付款下有几张子单 When 任一张子单上确认 Then 只记一行，金额是整笔应付；另一张再确认回 20004，不再记。
- AC4：Given 旧版 App 调旧端点 When 确认 Then 与现在完全一样：订单转已付，不写收款行，确认人仍记商家号。
- AC5：Given 商家写店内备注 When 保存 Then 返回保存后的备注，完整详情带出；顾客下单时的留言不变，顾客看不到店内备注；传空就清掉。
- AC6：Given 待付款或待当面付款的线上单 When 商家取消 Then 与顾客自己取消走同一段代码：库存、限量名额、券、活动名额、预约名额、积分都还回去，在线支付单也关掉。
- AC7：Given 这笔付款还含别的门店的订单 When 商家取消 Then 拒绝，回 20040，什么都不改。
- AC8：Given 顾客其实已经付成功、订单还没更新，或行业先付单正在当面收款 When 商家取消 Then 回 20034。
- AC9：Given 别家店的单、柜台单、已付款的单 When 商家取消 Then 依次回 10404、20004、20004。
- AC10：Given 一笔付款下有几张子单 When 商家看其中一张的完整详情 Then 带出这笔付款共几张子单、整笔应付多少；没有合并支付单的柜台单不带。
- AC11：Given 柜台单登记了现金、银行转账、店里的刷卡机或其他 When 看完整详情 Then 各笔的 `paymentMethod` 是对应的词，与线上单当面收款相同。
- AC12：Given 任何一处写操作纪录 When 落库 Then `label` 与改动前逐字相同，同时有固定代号；原因、单号这类可变内容在参数里。
- AC13：Given 商家看完整详情 When 时间线有新行 Then 每行带 `action` 与 `params`；柜台单现拼的几条也带。
- AC14：Given V25 之前写的旧行 When 看完整详情 Then `action` 为空、`params` 是空对象，`label` 照旧。
- AC15：Given 有人在别处直接造一行操作纪录 When 跑单元测试 Then 测试红。
- AC16：Given 枚举加了或改了代号 When 代号表没跟着改 Then 测试红。

不做：Pocket 第 7 条（只写做法，§2.6）；柜台单的收款动作、取消与退款；Pocket 的改动。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1、AC2 | 记方式、进班次 | `POST /biz/order/offline-pay/confirm`；`MerchantOrderServiceImpl#confirmOfflinePay`；`OfflinePaymentMapper#insertGroupOffline` |
| AC2 | 详情带出方式 | `MerchantOrderServiceImpl#full` 读 `OfflinePaymentMapper#groupOfflineMethod` |
| AC3 | 一笔钱记一次 | 合并支付单行锁 + 状态条件更新 + 唯一键 `(entity_no, source, request_key)` |
| AC4 | 旧入口不变 | 同一个方法，`method` 传空 |
| AC5 | 店内备注 | `POST /biz/order/remark/update`；`ord_store_order.store_remark`（n_trade V18） |
| AC10 | 这笔付款的张数与总额 | `MerchantOrderServiceImpl#full`，`MerchantOrderFullVO.PayGroup` |
| AC11 | 柜台单的线下收款方式 | `StoreSaleDetail#payments` |
| AC12、AC15、AC16 | 操作纪录的代号 | `OrderLogAction`、`StatusNote`、`StatusLogStore#row`；`ord_status_log.action_code`、`action_params`（n_trade V25） |
| AC13、AC14 | 详情带出代号 | `MerchantOrderFullVO.Operation`；`MerchantOrderServiceImpl#full`、`StoreSaleDetail#operations` |
| AC6–AC9 | 商家取消 | `POST /biz/order/cancel`；`MerchantOrderServiceImpl#cancel` → `OrderServiceImpl#cancelByMerchant` → 已有的 `cancelPayment` |

**孤立项**：没有。

## §1 现状（以代码为准，2026-12-23 重核）

### 1.1 与原描述不一样的地方

| 原描述 | 代码里 |
|---|---|
| 详情没有收款方式，是 `StoreSaleDetail#payments` 置空的 | 线上单不走 `StoreSaleDetail`。它在 `MerchantOrderServiceImpl#full` 里现拼一条，用的是不带方式的构造；而且确认收款从没写过收款行，没有方式可读 |
| 要新建固定路径 | `POST /biz/order/confirm-offline-pay` 已经被占：网关别名表把它转给旧端点，Pocket 现在调的就是它。新端点要换一个路径 |
| 合并支付单要防每张子单各记一笔 | 线下付款的单下单时已经拒掉跨门店，所以现在一笔线下付款通常只有一张子单。仍按整笔设计 |

### 1.2 确认收款

- 旧端点：`POST /biz/order/{subOrderNo}/confirm-offline-pay`，权限 `biz:receive`。确认人记的是商家号，不是员工号。
- 确认时锁合并支付单，写 `offline_confirmed_by`、`offline_confirmed_at`，再调 `markPaid` 转已付。`markPaid` 只给线上付款按子单分摊写收款行，线下的不写，所以这笔现金不在 `ord_payment` 里，班次和日结都看不到。
- 班次按「现金、收款人是当班收银员、实收时间在班内」归集；收款人当时没有班的，进日结的「未归班现金」。

### 1.3 备注

顾客留言存 `ord_store_order.remark`（下单时写），柜台建单的备注也存这一列，打印小票读的也是它。没有店内备注的地方。

### 1.4 取消

顾客取消（`OrderServiceImpl#cancel`）和平台代客取消（`#cancelByPlatform`）走同一段 `cancelPayment`；能不能取消由 `PaymentImpactPolicy#cancelRefusal` 一处判断。支付单状态机的取消只许买家和平台，商家没有入口。订单状态机本来就许。

限量名额不在 `cancelPayment` 里直接还：它发 `StoreOrderCancelled`，由 `SaleRestrictionOrderConsumer` 还。

## §2 设计

### 2.1 接口（商家端）

门店取当前选中的门店。契约：`docs/api/online-order.openapi.json`。

| 接口 | 入参 | 出参 | 权限 |
|---|---|---|---|
| `POST /biz/order/offline-pay/confirm` | `subOrderNo`、`method`（必填） | 订单（同旧端点） | `biz:receive` |
| `POST /biz/order/remark/update` | `subOrderNo`、`remark`（≤255，空表示清掉） | `subOrderNo`、`remark` | `biz:order:create` |
| `POST /biz/order/cancel` | `subOrderNo`、`reason`（必填，≤50） | 订单 | `biz:order:create` |
| `GET /biz/order/full` | 不变 | `payments[].paymentMethod` 有值；新增 `storeRemark`、`payGroup`（§2.8） | 不变 |

`method` 用线下记账已有的四个词：`CASH` 现金、`BANK_TRANSFER` 银行转账、`EXTERNAL_POS` 店里自己的刷卡机、`OTHER` 其他。库里存什么由 `OfflineReceiptCodes` 换，读出来再换回。

权限为什么这样定：

- 确认收款沿用 `biz:receive`：和旧端点是同一个动作，换码会让现在能点的人突然点不了。
- 取消用 `biz:order:create`：柜台取消（`/biz/store-order/cancel`）就是它，店员不用为线上单另要一个码。不用 `biz:order:view`，那是只读权限，配送员也有。
- 不新增权限码，所以主库没有迁移。

`reason` 限 50 字：它连同「商家取消：」写进订单流水，那一列只有 64 宽。顾客在订单时间线上看得到这句话。

错误码：

| 码 | 什么时候 |
|---|---|
| 10400 | 入参不合规：没带方式、方式不认识、没写原因、超长 |
| 10404 | 单不存在，或不是这家店的 |
| 20004 | 状态不对：已确认过、已付款、已取消；对柜台单调取消也回它 |
| 20016 | 服务执行单不能这样确认（原有） |
| 20034 | 正在收款或已经收到钱，不能取消（原有） |
| 20040 | 新增 `PAYMENT_COVERS_OTHER_STORES`：这笔付款还包含其他门店的订单 |
| 80011 | 确认收款时这笔付款跨了门店（原有） |

20040 新增的理由：现成的 80011 文案是「这件商品不支持所选的支付方式」，用在取消上会误导人。文案：

| 语言 | 文案 |
|---|---|
| 简 | 这笔付款还包含其他门店的订单，不能在这里取消。请顾客自己取消，或联系平台处理 |
| 繁 | 這筆付款還包含其他門市的訂單，不能在這裡取消。請顧客自行取消，或聯絡平台處理 |
| 英 | This payment also covers orders from other stores, so it can't be cancelled here. Ask the customer to cancel it, or contact the platform |

后端词条文件只有简、英、阿拉伯文三份，三份都加；繁体由 Pocket 的词条提供，用上面这句。

### 2.2 确认收款

两个入口走同一个方法 `confirmOfflinePay(商家, 门店, 子单, 操作人, 方式)`：

| | 旧入口 | 新入口 |
|---|---|---|
| 操作人 | 商家号（不变） | 员工号 |
| 方式 | 空 | 必填 |
| 写收款行 | 不写（不变） | 写一行 |

在确认的同一个事务里写这一行 `ord_payment`：

| 列 | 值 |
|---|---|
| `amount_minor` | 整笔应付；为 0 时不写行 |
| `source` / `purpose` / `status` | `OFFLINE` / `PAY` / `CONFIRMED` |
| `method` | 换成库里的词，现金是 `CASH` |
| `pay_group_no` | 合并支付单号 |
| `store_order_no`、`biz_no` | 这笔付款的第一张子单 |
| `biz_type` | `SUB_ORDER`。写 `ORDER` 会被 `OrderPaymentTimes` 当成按本地时间存 |
| `request_key` | `GROUP:` + 合并支付单号 |
| `received_at` | `OrderPaymentTimes.utc(确认时刻)` |
| `recorded_by` | 员工号 |
| `offline_request_hash` | 空。有值才算店员在「线下记账」里自己记的那种，能被更正、作废；这一行跟着订单走，不许单独改 |

一笔钱只记一次，靠三层：合并支付单行锁；只有「待当面付款」能转已付；同一合并支付单的 `request_key` 唯一。写行失败整个确认回滚，不能出现「订单已付、钱没记」。

详情 `full`：线下付款按合并支付单取这一行的方式。金额仍是本子单的应付，不是整笔。旧端点确认的单没有这一行，方式仍为空。

连带变化：

- 班次、日结的现金会包含新入口确认的现金；金额统计按付款方式会包含这几种。以前漏了。
- 「线下记账」列表、旧的 `/biz/payment/shift-cash` 不含它们，因为只认有 `offline_request_hash` 的行。
- 售后退款不变：退款来源也只认有 `offline_request_hash` 的线下行。因此这种单走售后退不出现金，也不进班次。之后已补上，在售后的统一退款开关后面，见 [TDD-售后退款走统一退款单](TDD-售后退款走统一退款单.md) §2.8。

### 2.3 店内备注

`ord_store_order` 加一列 `store_remark varchar(255)`。不复用 `remark`：那是顾客写的，会打在小票上。

- 只在商家完整详情里带出，字段 `storeRemark`；顾客端用的 `OrderVO` 不加，配送员的裁剪详情也没有。
- 线上单、柜台单都能写，任何状态都能写。
- 两人同时写，后写的为准。
- 实体上这一列标成「整行更新时不写」：别的流程读出订单再整行保存时，不会把旧备注写回去。

### 2.4 商家取消

1. 按商家、当前门店找子单，找不到回 10404。
2. 不是顾客自助下的线上单（柜台单、旧人工收款单、外部渠道单）回 20004。
3. 同一笔付款里有别的主体或别的门店的单，回 20040。
4. 待付款的单在事务外问一次支付侧：已经付成功回 20034。问不到就继续，与顾客取消一致；真有钱晚到，按现有的晚到付款自动退。
5. 调 `OrderServiceImpl#cancelByMerchant`，它只调已有的 `cancelPayment`，操作人记员工。

`cancelRefusal` 里商家与平台同一组状态：待付款、待当面付款。积分还在预占的单不许取消。支付单状态机的取消加上商家。

### 2.5 暂定，要用户定

| # | 暂定 | 理由 |
|---|---|---|
| K1 | 没开班时确认现金：照记，不归任何班次，出现在日结的「未归班现金」 | 钱已经收了，拒绝只会让人不记；柜台现金现在也是这样 |
| K2 | 确认收款用 `biz:receive` | 不改变现在谁能点。但收银员的预设角色只有 `pay:cash:receive`、没有 `biz:receive`，要让收银员也能确认，得另定 |
| K3 | 取消原因必填 | 顾客会看到自己的单被店家取消，要有个说法 |
| K4 | 问不到支付侧时照样取消 | 与顾客取消一致；晚到的钱会自动退 |

### 2.6 这次不做的

**第 7 条：已收部分款时给单独的错误码。** 现在「正在收款」与「已收了一部分」都回 20034。做法：`PaymentImpactPolicy#counterCollecting` 分成两问，已收部分款回一个新码。要先定：店员看到「已收部分款」后能做什么。现在行业先付单的部分款没有统一的退回入口，只换文案不给出口没有用。

### 2.7 计划

| # | 任务 | 文件 | 验证 |
|---|---|---|---|
| 1 | 收款行的写与读 | `OfflinePaymentMapper` | `OrderPaymentCodesGateTest`、`BusinessDayGateTest` |
| 2 | 确认收款带方式、详情带出 | `MerchantOrderService(Impl)`、`BizOrderController` | `OnlineOrderDeskTest` |
| 3 | 店内备注 | V18、`OrdSubOrder`、`OrdStoreOrder`、`MerchantOrderFullVO` | `OnlineOrderDeskTest` |
| 4 | 商家取消 | `PaymentMachine`、`PaymentImpactPolicy`、`OrderService(Impl)`、`DeferredCoreActions` | `MachineTablesTest`、`PaymentImpactPolicyCancelTest`、`OnlineOrderDeskTest` |
| 5 | 登记 | `ErrorCode`、三份词条、`BizEndpointPermTest`、OpenAPI、设计 DDL、测试建表脚本 | 约束测试与四个检查脚本 |

### 2.8 详情带出整笔付款（2026-12-23 补）

顾客一次付了几张单时，`payments` 里只有这张子单的金额，跟顾客手机上看到的付款对不上。完整详情加 `payGroup`，只加字段，原有字段不变：

| 字段 | 含义 |
|---|---|
| `payGroup.orderCount` | 这笔付款共几张子单，含当前这张 |
| `payGroup.amountMinor` | 整笔应付 `ord_pay_group.pay_amount`；退款后不减 |

- 没有合并支付单的柜台单，`payGroup` 为空。
- 只加在商家完整详情，不加进 `OrderVO`（顾客端共用），列表也不带。
- **要用户确认**：线上付款可以跨门店，甚至跨商家。这时张数与总额都含别家的，两张单时一减就知道另一家的金额。不想给看的话，改成跨商家时只给张数。

### 2.9 柜台单带出线下收款方式（2026-12-23 补，用户定）

登记方式一直存在 `ord_payment.method`，查询也读了出来，但 `StoreSaleDetail#payments` 对线下收款一律给空，银行转账在 Pocket 显示成现金。现在经 `OfflineReceiptCodes#shownMethod` 换成对外的词带出，与 §2.2 的线上单一致。

- `channel` 仍是 `OFFLINE`，`refundRoute` 仍是 `CASH`，不动库表。旧单同样有值，因为方式早就存了。
- 当面收的到店服务单读同一份明细，一起带出。
- 旧版 Pocket 见到 `channel=OFFLINE` 就显示现金，不看方式，所以不受影响；要显示对，Pocket 得改成读 `paymentMethod`。

### 2.10 操作纪录给固定代号（2026-12-24 补）

完整详情的 `operations[].label` 是写进库里的中文句子，英文、越南文界面显示不了。`event` 当不了代号：它是状态机事件，一个事件对着几句不同的话，还有几处根本没写。所以另存代号与参数，由端上翻译。

**存在哪**：交易库 V25 给 `ord_status_log` 加两列，都可空，旧行不回填。

| 列 | 内容 |
|---|---|
| `action_code` varchar(40) | 代号，取值是枚举 `OrderLogAction` |
| `action_params` text | JSON 对象，键是参数名，值一律是字符串；没有参数为空 |

**出参**：`GET /biz/order/full` 的 `operations[]` 每行多两个字段，原有字段不变。

| 字段 | 说明 |
|---|---|
| `action` | 代号。V25 之前写的旧行为空；遇到空的或不认识的代号，显示 `label` |
| `params` | 参数对象，没有就是 `{}`；没有值的参数不出现，例如顾客取消时没填原因 |

- `label` 照旧写、照旧返回，一个字没改；运营端的干预记录、代客下单当日计数还在读它。
- 代号与参数名发出后不改名、不改意思；新操作加新代号并补进下表。
- 原因、备注是人写的原话，端上原样显示，不翻译。
- 顾客端时间线与售后单自己的时间线这次不带代号。

**写入点**：只有 `StatusLogStore.row` 造行，参数类型是 `StatusNote`，只能由枚举生成，漏给代号编译不过。`StatusLogStoreTest` 扫全部主代码，别处造行或直接写这张表就红；同一个测试比对下表与枚举，对不上也红。

**参数的取值**

| 参数 | 取值 |
|---|---|
| `from`、`to`（`FULFILLMENT_METHOD_CHANGED`） | 履约方式代号，同订单的 `fulfillment` |
| `from`、`to`（`ORDER_STATUS_INTERVENED`） | 对外的订单状态，同列表里的 `status` |
| `sourceCode` | 物流回报来源 `wx`、`wx-follow`、`kuaidi100`、`yto`；认不出或没有时按「来源未标明」；`source` 是它的中文 |
| `kind` | 退款种类 `VOID`、`REFUND`、`RETURN`、`CASH`、`EXTERNAL` |
| `source`（`STORE_PAYMENT_REFUNDED`） | 收款来源，同 `ord_payment.source` |
| `count`、`days` | 整数 |

`STORE_CASH_REFUNDED`、`STORE_TERMINAL_REFUNDED`、`STORE_PAYMENT_REFUNDED` 的原文本来就是英文代码，不是给人看的句子，端上应按代号给文案。`SYSTEM_REFUND_GROUP`、`SYSTEM_REFUND_PERIOD`、`PAYMENT_CLOSED`、`ORDER_CLOSED` 的 `reason` 由拼团、集单、行业那一侧传来，是整句中文，翻译只能翻到「系统退款」「订单关闭」这一层。

#### 代号表

**下单与接单**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `ORDER_PLACED` | 已下单，待付款 | — |
| `ORDER_PLACED_BY_PLATFORM` | 代客下单：{reason} | reason |
| `ORDER_PLACED_BY_PLATFORM_NEW_BUYER` | 代客下单：{reason}（并为该手机号新建了账号） | reason |
| `ORDER_ACCEPTED_UNPAID` | 已接单，待处理（未收款） | — |
| `CHANNEL_ORDER_ACCEPTED` | 渠道已接单，待处理 | — |

**付款**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `POINTS_ACCEPTED` | 积分受理完成 | — |
| `PAYMENT_SUCCEEDED` | 支付成功 | — |
| `PAID_AWAITING_SERVICE` | 支付成功，待服务 | — |
| `PAID_USE_WITH_CODE` | 支付成功，凭码到店使用 | — |
| `PAID_AWAITING_PREPARATION` | 支付成功，待备货 | — |
| `OFFLINE_PAYMENT_CONFIRMED` | 商家确认已收到线下货款 | — |
| `COUNTER_PAID` | 门店当面收款 | — |
| `COUNTER_PAID_AWAITING_SERVICE` | 门店当面收款，待服务 | — |
| `COUNTER_PAID_AWAITING_MEAL` | 门店当面收款，待备餐 | — |
| `COUNTER_PAID_IN_FULL` | （不写文字） | — |
| `DINE_BILL_MERGED` | 已并入整桌结帐 {bills} | bills |
| `DINE_BILLS_MERGED` | 已并入整桌结帐 {firstBill} 等 {count} 张 | firstBill、count |
| `DINE_BILL_WRITTEN_OFF` | 整桌已作废，未收 | — |
| `DINE_BILL_ALL_RETURNED` | 菜已全退，没有应收 | — |
| `DINE_BILL_COMPLIMENTARY` | 整桌免单，没有应收 | — |

**取消与关单**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `ORDER_CANCELLED_BY_BUYER` | 订单已取消 | reason |
| `ORDER_CANCELLED_BY_PLATFORM` | 平台代客取消：{reason} | reason |
| `ORDER_CANCELLED_BY_MERCHANT` | 商家取消：{reason} | reason |
| `ORDER_CANCELLED_BY_STAFF` | {reason} | reason |
| `PAYMENT_TIMED_OUT` | 支付超时 | — |
| `ORDER_CLOSED_TIMED_OUT` | 支付超时，订单关闭 | — |
| `PAYMENT_CLOSED_NOT_FOUND` | 对账自查：通道确认无此单 | — |
| `ORDER_CLOSED_NOT_FOUND` | 对账自查：通道确认无此单，订单关闭 | — |
| `PAYMENT_CLOSED` | {reason} | reason |
| `ORDER_CLOSED` | {reason}，订单关闭 | reason |

**备货、配送与核销**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `PREPARATION_STARTED` | 商家开始备货 | — |
| `SHIPPED` | 商家发货：{waybillNo} | waybillNo |
| `WAYBILL_CHANGED` | 商家改快递单号：{oldWaybillNo} → {waybillNo} | oldWaybillNo、waybillNo |
| `WAYBILL_CORRECTED` | 更正运单（原 {oldWaybillNo}）{reason} | oldWaybillNo、reason |
| `DELIVERY_STARTED` | 商家开始配送 | — |
| `DELIVERED_BY_MERCHANT` | 商家标记送达 | — |
| `RIDER_PICKED_UP` | 骑手已领取 | — |
| `FULFILLMENT_METHOD_CHANGED` | 配送方式由 {from} 改为 {to}：{reason} | from、to、reason |
| `ARRIVED_AT_PICKUP` | 已到自提点，可来取货 | — |
| `PICKUP_DAMAGE_REPORTED` | 自提点上报破损：{note} | note |
| `PICKUP_DAMAGE_REPORTED_NO_NOTE` | 自提点上报破损：无说明 | — |
| `PICKUP_SHORTAGE_REPORTED` | 自提点上报短少：{note} | note |
| `PICKUP_SHORTAGE_REPORTED_NO_NOTE` | 自提点上报短少：无说明 | — |
| `PICKED_UP` | 已取货 | — |
| `VERIFIED` | 已核销 | — |
| `VERIFIED_AWAITING_BUYER` | 已核销，等待买家确认收货 | — |
| `NEIGHBOR_PICKUP_VERIFIED` | 邻里自提核销 | — |
| `STORE_PICKUP_VERIFIED` | 门店自提核销 | — |
| `SERVICE_COMPLETED` | 到店服务完成 | — |
| `INDUSTRY_LINES_DELIVERED` | 行业原行交付完成 | — |
| `FULFILLED_AFTER_REDUCTION` | 原源减量后履约责任已满足 | — |
| `FULFILLED_AFTER_LINE_REFUND` | 没做的份数已退，其余已交完 | — |
| `RECEIPT_CONFIRMED` | 确认收货 | — |
| `RECEIPT_AUTO_ON_SIGNED` | 物流签收后自动确认收货（{source}） | source、sourceCode |
| `RECEIPT_AUTO_AFTER_SIGNED` | 签收满 {days} 天自动确认收货 | days |
| `RECEIPT_AUTO_AFTER_SHIPPED` | 发货满 {days} 天自动确认收货 | days |
| `ORDER_STATUS_INTERVENED` | 人工干预（{from} → {to}）：{remark} | from、to、remark |

**售后**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `AFTER_SALE_APPLIED` | 已申请售后 | — |
| `AFTER_SALE_APPLIED_TO_PLATFORM` | 已申请售后，由平台直接处理 | — |
| `AFTER_SALE_APPLIED_UNPREPARED` | 未备货，申请后直接发起原路退款 | — |
| `REFUND_STARTED_UNPREPARED` | 未备货，买家申请原路退款 | — |
| `AFTER_SALE_WITHDRAWN` | 用户撤销申请 | — |
| `AFTER_SALE_ESCALATED` | 已申请平台介入：{appeal} | appeal |
| `AFTER_SALE_AWAITING_RETURN` | 商家已同意，待买家寄回 | — |
| `AFTER_SALE_APPROVED_LABELED` | 商家已同意，已出单待核实货物仍在店或签收后确认退款 | — |
| `AFTER_SALE_APPROVED_IN_TRANSIT` | 商家已同意，货在途——签收后由商家确认退款 | — |
| `REFUND_APPROVED` | 商家同意退款 | — |
| `AFTER_SALE_REJECTED` | 商家驳回：{remark} | remark |
| `RETURN_SHIPPED` | 买家已寄回：{waybillNo} | waybillNo |
| `RETURN_RECEIVED` | 商家已收到退货 | — |
| `RETURN_EXPIRED` | 超过寄回时限仍未寄出，本次申请已关闭 —— 可重新申请 | — |
| `REFUND_CONFIRMED` | 商家确认退款 | — |
| `REFUND_CONFIRMED_AS_EXCEPTION` | 商家核实货物后例外确认退款：{reason} | reason |
| `REMINDED_CONFIRM_REFUND` | 买家已签收，待商家确认退款 | — |
| `REMINDED_MERCHANT_OVERDUE` | 商家超时未处理，已提醒商家；买家可申请平台介入 | — |
| `REMINDED_RETURN_UNCONFIRMED` | 退货已寄回，商家超时未确认收货，已提醒商家；买家可申请平台介入 | — |
| `ARBITRATED_REFUND` | 平台裁决：支持退款。{verdict} | verdict |
| `ARBITRATED_CLOSED` | 平台裁决：维持商家决定。{verdict} | verdict |

**退款**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `SYSTEM_REFUND_GROUP_ENDED` | 付款时团已结束，自动退款 | — |
| `SYSTEM_REFUND_BEFORE_CUT_OFF` | 买家在截单前取消了订单 | — |
| `SYSTEM_REFUND_GROUP` | {reason} | reason |
| `SYSTEM_REFUND_PERIOD` | {reason} | reason |
| `REFUND_COMPENSATED_CLOSED` | 补收回退后人工关闭：{reason} | reason |
| `REFUND_COMPENSATED_RETRIED` | 补收回退后人工重试：{reason} | reason |
| `REFUND_RESTARTED` | 运营重新发起退款（原售后 {afterSaleNo}）：{reason} | afterSaleNo、reason |
| `REFUND_ARRIVED` | 原路退款已确认到账 | — |
| `REFUND_ARRIVAL_VERIFIED` | 退款到账已核验 | — |
| `CASH_REFUNDED` | 现金已当面退回 | — |
| `POINTS_REFUNDED` | 积分退款已确认 | — |
| `ZERO_CASH_REFUND_SETTLED` | 零现金退款权益已结清 | — |
| `REFUND_AND_BENEFITS_SETTLED` | 退款及权益已结清 | — |
| `ORDER_CASH_FULLY_REFUNDED` | 子单现金已全额退回 | — |
| `STORE_CASH_REFUNDED` | CASH_REFUND | — |
| `STORE_TERMINAL_REFUNDED` | TERMINAL_{kind} | kind |
| `STORE_PAYMENT_REFUNDED` | {source}_REFUND | source、kind |

**柜台单详情里现拼的几条，不落操作纪录**

| 代号 | 中文原文 | 参数 |
|---|---|---|
| `SALE_CREATED` | 建立訂單 | — |
| `SALE_PAID` | 收款成功 | — |
| `SALE_PAYMENT_EXCEPTION` | 異常收款 | — |
| `SALE_EXCEPTION_RETURNED` | 退回異常收款 | — |
| `SALE_REFUNDED` | 退款成功 | — |

## §3 存量与上线

- **V25 要先于新包执行**：操作纪录的每次读写都会带上新列，列不在，下单、付款、发货都会失败。没有改表权限的环境由有权限的人先执行。回退旧包不用删列。

- V18 只加一列可空列，不动数据。**迁移要先于新包生效**：订单实体的每次查询都会带上这一列，列不在就查不出订单。应用账号没有改表权限的环境，由有权限的人先执行。
- 旧端点确认过的单不补收款行：方式不可考。
- 回退旧包不用删列。

## §5 对账三 · 实现 → 需求

| AC | 实现 | 覆盖它的测试 |
|---|---|---|
| AC1 | `confirmOfflinePay` → `insertGroupOffline` | `OnlineOrderDeskTest`（行的内容）、`GroupOfflineReceiptSqlTest`（真 SQL，班次归集得到、别人的班没有） |
| AC2 | `OfflineReceiptCodes` 换词，`full` 读回 | 同上两类 |
| AC3 | 整笔一行 + 唯一键 | `OnlineOrderDeskTest`（多子单一行、重复确认 20004）、`GroupOfflineReceiptSqlTest`（第二行写不进去） |
| AC4 | `method` 为空不写行 | `OnlineOrderDeskTest` |
| AC5 | `updateRemark`、V18 | `OnlineOrderDeskTest`；V18 在 `TradeSchemaMysqlTest` 加了断言，**未跑** |
| AC6 | `cancelByMerchant` → `cancelPayment` | `OnlineOrderDeskTest` 只证到交给同一段代码；各项占用归还沿用顾客取消的现有场景测试，**商家这条路没有跑全量场景** |
| AC7 | 20040 | `OnlineOrderDeskTest` |
| AC8 | 支付侧已付成功 | `OnlineOrderDeskTest`；当面收款中那半由 `PaymentImpactPolicy` 判，`PaymentImpactPolicyCancelTest` |
| AC9 | 10404、20004 | `OnlineOrderDeskTest`、`PaymentImpactPolicyCancelTest` |
| AC10 | `full` 的 `payGroup` | `OnlineOrderDeskTest`（两张子单、没有合并支付单） |
| AC11 | `StoreSaleDetail#payments` 经 `OfflineReceiptCodes` 换词 | `StoreSalePaymentsTest` |
| AC12 | `OrderLogAction#note`、`StatusLogStore#row` | `StatusLogStoreTest`；原有断言文字的用例（`OrderTransitionsTest`、`CancelReasonLimitTest` 等）只改了入参类型，文字断言没改 |
| AC13 | `MerchantOrderServiceImpl#full`、`StoreSaleDetail#operations` | `OnlineOrderDeskTest`、`StoreSalePaymentsTest` |
| AC14 | `StatusLogStore#params` | `OnlineOrderDeskTest`、`StatusLogStoreTest` |
| AC15、AC16 | 扫主代码；比对代号表 | `StatusLogStoreTest` |

§2.10 没验证的：V25 只在比对闸门的临时库里从零执行过，存量库升级的断言加在 `TradeSchemaMysqlTest`、`StoreOrderMysqlTest`，**没跑**；真实 HTTP、Pocket 联调没做；`ManagedServiceCompletionFlowTest`、`PointsOrderClosureFlowTest`、`PrepareFactFlowTest`、`StateTransitionStoreTest` 只改到能编译，**没跑**。

## §6 与设计的偏差

- 收款方式的入参取值原来写在线下记账的控制器里，挪到 `OfflineReceiptCodes.METHODS`，两处入口共用一份。
- `store_remark` 在设计 DDL、目标形态、字段文档里同步加了；目标形态与字段文档是按生成器的格式手工补的：`gen-target-ddl.py` 现在跑不通（规则还要改 `rfq_request.locked_price` 的名，而设计 DDL 里它已经是 `locked_price_amount`），与本篇无关。
- §2.10：写入说明的入参由字符串换成 `StatusNote`，所以 `FulfillmentQueryPort` 的两个方法签名跟着变，拼团核销 `GroupPickupServiceImpl` 改了一处实参。
- §2.10：关单原因收成 `CloseCause`，对账关单多一个 `OrderService#closeNotFoundInChannel`，免得按中文句子去猜是哪种关单。
