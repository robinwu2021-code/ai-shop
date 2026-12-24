# TDD Pocket 只读数据补充

状态：已实现（§2.1–2.6 2026-12-23 已合入 v2；§2.7、§2.8 与 §7 2026-12-24 已合入 v2；都未部署；Pocket 只接了 §2.1–2.6；带真库的测试没跑）
档位：2（§7.2 新增一个查询端点 `GET /biz/store-order/refund/list`、两个错误码；其余是返回里加可空字段、一个待办取数条件，§2.7 收紧备货与发货；不加权限码、库表、配置）。收款与退款的补齐（2026-12-24）单列在 §7
关联：[零售-任务清单](零售-任务清单.md) §57.2、§57.3、§57.7、§58.3 #5、§60；[TDD-售后退款走统一退款单](TDD-售后退款走统一退款单.md) §2.8、§2.9；[TDD-试算与报价统一](TDD-试算与报价统一.md) §6.10；[TDD-班次钱箱日结上服务端](TDD-班次钱箱日结上服务端.md) §2.4
创建：2026-12-23 · 基线 v2@6434190d2c

## 0 要求与落点

Pocket 接完线上售后、会员价、班次之后，有几项数据后端没给，端上只能不显示或写「没有」。这份只补返回，不改金额与状态的算法。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 商家看订单时，每行知道已退几件、已退多少钱；列表知道整单退了几件 | `OrderVO.ItemVO.refundedQty`、`refundedMinor`；列表 `Row.refundedItemCount` |
| AC2 | 从订单进售后，同意之前看得到会一并退回的券；只退一部分时不误报 | `GET /biz/after-sale/by-order` 的 `impact`；`impactOf` |
| AC3 | 退款失败、停在退款中的售后进待办，正常在途的不进 | `GET /biz/after-sale/worklist` |
| AC4 | 端上查得到统一退款开关 | `GET /biz/context` 的 `switches.unifiedRefund` |
| AC5 | 查会员时给出权益等级名与折扣 | `MemberVO.gradeCode`、`gradeName`、`payableRateBp` |
| AC6 | 一个班按付款方式收了、退了多少，几笔，优惠多少 | `ShiftView.moneyByMethod`、`discountMinor` |
| AC7 | 按日汇总有退款笔数与优惠合计 | `money-summary` 的 `refundedCount`、`discountMinor` |
| AC8 | 订单详情有付款状态 | `MerchantOrderFullVO.payState` |
| AC9 | 挂单清单有挂单人、时间、短号 | `PosHoldService.Ticket` |
| AC10 | 线上单退过一部分后，备货、发货、取货只算没退的件；都退完了不能再发 | `OrdItem#remainingQty`、`TradeStatusWriter#requireGoodsLeft`，§2.7 |
| AC11 | 配送待办有收货人、电话、地址，看得到的人不比订单详情多 | `CourierTaskService.Task`、`StoreTask` 的 `receiver`，§2.8 |

没有落点的要求：离线快照带等级折扣（已定先不带，§2.4）；待办改轻量行（只评估，§2.2）。

## 1 约束

- 除 §2.7 外只加字段，旧字段不改名、不改含义。旧版 Pocket、b-app 不认得新字段时忽略即可。
- `OrderVO` 与顾客端共用，新字段只在商家端填，没填就不出现在 JSON 里。
- 不加迁移：要用的列都已存在。

## 2 做法

### 2.1 已退件数（AC1）

库里 `ord_item.refunded_qty`、`refunded_minor` 早就有，退款到账时累加。商家端拼行只有 `MerchantOrderServiceImpl#toVO` 一处，在那里填，没退过是 0。
按金额退、没有选商品的退款不改件数，只看得到金额。列表的行没有逐行明细，给 `refundedItemCount`，是各行已退件数之和。

### 2.2 售后（AC2、AC3）

**券的提示。** 退券的条件是整单退完，且同一次合并付款的其他单也退完。`impactOf` 原来只看后一半，按商品只退一部分时也会提示退券，而实际不会退。补上前一半：
这张售后选了商品行时，逐行看「买的 − 已退的 − 这次退的」，还有剩就不提示。换货不退钱，不提示。

**从订单进。** `by-order` 在钱还没退之前（待处理、待寄回、退货中、待收货、退款中）带 `impact`。

**待办。** 原来只列待处理、退货中、待收货。加上「退款中而且退款已失败」的，失败的判断与售后详情的退款进度同一口径，SQL 只写一处。角标数字与经营台待办一起跟着变。只退积分的单不在内：它的失败记在主库的另一张表上。
正常在途的不列：它会自己走完，店员没有事可做。

**待办每行带整张订单偏重，这次不改。** Pocket 只用到配送方式、收件人姓名、买家昵称三项，但 b-app 用同一个返回。要改就加一个可选参数让端上选轻量行；页大小有限，现在没有慢的证据。

### 2.3 统一退款开关（AC4）

放进 `/biz/context` 的 `switches`：Pocket 登录与切店都读它，里面已有同类的布尔开关。值取自 `AfterSaleStoreRefunds`，与真正分路的是同一个变量。

### 2.4 会员等级（AC5）

`level` 是经营分层（新客、熟客），不是权益等级。查会员的列表与详情都由 `MemberQueries#vo` 拼，在那里加三个字段：没定级都不出现；定了级但不打折只有编码与名字。名字与折扣取当前生效的规则，与报价同源。只有正式会员给折扣，和报价一致。

**离线快照不带等级折扣（2026-12-23 用户定：先不带）。** 现状：会员快照每行只有经营分层，端上离线按标价收。当时比较的两个选法：

| 选法 | 好处 | 代价 |
|---|---|---|
| 每个会员带 `gradeCode`，折扣规则另给一份 | 改一次折扣只变一份；重新定级会自动更新 `updated_at`，增量快照拿得到 | 端上要自己实现「会员价、特价、买赠取减得最多的一项」与步长进位 |
| 不带，离线照标价收 | 不会多出第二套算法 | 同一位会员离线与连线付的钱不同 |

理由：离线算价等于在端上再写一遍报价，与「只有服务端算」冲突。

### 2.5 班次与按日汇总（AC6、AC7）

**班次**加在 `get` 与 `current` 上；`list` 不带，免得一天多个班逐班多查两次。

- 归班规则沿用现金那条：实收时间在当班时间内，且写了本班班次号，或没写而收款人是当班的人。
- 刷卡、扫码的收款行没有写收款人，按支付单号连收款尝试表，取发起收款的员工。两边记的都是员工号。
- 顾客自己在线上付的钱没有收款人，不属于任何班。
- 付款方式的写法、哪些行算收、哪些算退，与按日汇总共用一段 SQL。现金那一行与班次原有的现金合计相等；用现金充储值的例外，按日汇总一样单列 `SV_RECHARGE`。
- 优惠合计：成交订单的 `discount_amount`，算在收到最后一笔钱的那个班，跨班分次付的单不会算两次。全额优惠、没有收款的单不属于任何班。
- 订单数与优惠要查 `ord_store_order`，这张表登记了数据范围，「本人」对的是买家号；商户会话的范围正是「本人」，所以这一句要解除数据范围，否则谁看都是 0（D31，2026-12-24 修）。主体与门店由收款行限定。收款、刷卡、班次几张表没有登记，不受影响。

**按日汇总**：`money[]` 与 `totals[]` 加 `refundedCount`，`sold[]` 与 `totals[]` 加 `discountMinor`。退款笔数数的是退出去的收款记录：一次退款拆到两笔原收款，算两笔。退回的异常收款不算。储值付款照旧不进 `totals`。

### 2.6 付款状态与挂单（AC8、AC9）

`payState` 与订单列表是同一列。挂单表已有建单人与建单时间：`parkedBy` 是员工号，`parkedByName` 是显示名，`parkedAt` 是带时区的 ISO 时间字串（如 `2026-12-23T03:20:11Z`），不是毫秒时间戳，`shortNo` 是挂单号末四位，只用来认单，不保证唯一。

### 2.7 备货、发货、取货按没退的件数（零售 §68.3 #2，不只是只读）

线上单能退一部分之后（[TDD-售后退款走统一退款单](TDD-售后退款走统一退款单.md) §2.9），剩下的件要照常发，退掉的不能再备、再发。
「还要交几件」只写一处：`OrdItem#remainingQty`，买的减去已退的。

| 地方 | 现在 |
|---|---|
| 快递发货 `ShipHandler` | 只绑定还有剩的行，`shipped_qty` 记剩余件数；退完的行不绑定，重放同一单号时也不算漏发。端上传行号时只传还有剩的行，多传少传都报 `CONFLICT` |
| 更正运单 | 发出去之后才退的行仍跟着这次发货，发了几件不改 |
| 拣货单、配送交接单 | 只列还有剩的行与件数；小票照原单 |
| 自提台、团长核销、分拣汇总 | 没交的单只列还有剩的；交完以后再看，是当时的件数 |
| 配送员看的订单件数 `itemQty` | 减去已退的 |
| 备货、发货、开始配送、核销、送达 | 零售单各行都退完了就不许再走，报 `ORDER_STATE_ILLEGAL`，在 `TradeStatusWriter#requireGoodsLeft` 一处 |

- 整单退完时订单通常已经是「已退款」，状态机本来就不让发；最后那道拦的是件数退完、收尾还没做完的空档。
- 行业单（餐饮、美业）由自己的履约记录收尾，不在这里拦。
- 到货登记不拦：它按批做，一张单报错会连累同一批。
- 库存不用改：退款时已放掉退了的占用，发货出库出的是剩下的占用。
- 订单行上的 `qty` 仍是买的件数，端上要显示「还要备几件」时用 `qty − refundedQty`。

### 2.8 配送待办带收货地址与电话（零售 §68.3 #2）

两个列表与指派的返回，每条任务多一个可空的 `receiver`：`name`、`phone`、`address`、`salutation`，与订单详情的 `receiver` 同一个结构。

| 接口 | 权限（没动） |
|---|---|
| `GET /biz/order/delivery-tasks`（店员自己的） | `biz:delivery:self` |
| `GET /biz/order/store-delivery-task/list`（全店的）、`POST /biz/order/delivery-task/assign` | `biz:ship` |

- **谁看得到**：这个人在当前门店有「看订单」`biz:order:view` 才给，也就是在订单详情里本来就看得到的人。没有的不给，字段不出现。
- **打不打码**：与订单详情同一处判断（`MerchantOrderServiceImpl#receiverFor`），自送给完整电话。
- **只有「本人配送任务」权限的店员仍看不到地址**：他现在也打不开订单详情，给他就是放宽。要不要给，见 [TDD-自送配送任务指派](TDD-自送配送任务指派.md) §2.7 的待定项。
- 收件人按订单号一次查完，不逐条查。

## 5 验证

开发期只跑改到的单元测试类；带真库的、Spring 场景测试留到统一完整测试。

| AC | 测试 |
|---|---|
| AC1 | `StoreSaleFullDetailTest`、`OrderListPaymentMethodsTest` |
| AC2 | `AfterSaleDeskReadsTest` |
| AC3 | `AfterSaleDeskReadsTest`、`AfterSaleStoreRefundFlowTest`（失败条件直接跑 SQL） |
| AC4 | `BizContextUnifiedRefundTest` |
| AC5 | `MemberGradeOnMemberTest` |
| AC6 | `CashShiftMoneyTest` |
| AC7 | `MoneySummaryDayBoundaryTest` |
| AC8 | `StoreSaleFullDetailTest` |
| AC9 | `PosHoldOrderTest` |
| AC10 | `ShipHandlerTest`、`VerifyBlockedByOpenAfterSaleTest`、`OrderPrintFactRecorderTest`、`GenericIndustryFulfillmentGuardTest`、`CourierOrderViewTest` |
| AC11 | `CourierTaskTest`、`OnlineOrderDeskTest` |

## 6 对账

| 产物 | 位置 |
|---|---|
| 接口文档 | openapi 等生成物随本分支重出 |
| 代码 | §2 各处 |
| 测试 | §5 |

## 7 收款与退款补齐（2026-12-24）

状态：已实现（未合并、未部署；没跑的测试见 §7.6）。来源：[零售-任务清单](零售-任务清单.md) §68.3 #1、#3。

| AC | 要求 | 落点 |
|---|---|---|
| AC10 | 记付款时，加上已收的超过应收就拒绝，说清还差多少；两台机器同时收也不多收；同一把幂等键重送仍只记一笔 | `POST /biz/payment/offline-records` 与它的更正，错误码 `20044` |
| AC11 | 店员查得到本店的退款单：新的在前，可按状态、日期筛，能翻页，每笔有金额、方式、失败原因、经手人、订单号与支付单号 | `GET /biz/store-order/refund/list` |
| AC12 | 支付退款列表带订单号与支付单号 | `GET /biz/payment/refund` 的 `storeOrderNo`、`payOrderNo` |
| AC13 | 门店成员调得到退款进度的新地址 | `GET /biz/store-orders/refund`（查证后本来就通，补一条用例守住） |
| AC14 | 一张门店订单收过的每一笔都看得到：方式、金额、状态、时间、收款人、能不能作废 | `GET /biz/order/full` 的 `receipts` |
| AC15 | 交班当场拿得到整张交班单；另给本班卖掉几单、刷卡里外接刷卡机占多少 | `ShiftView` 的 `moneyByMethod`、`discountMinor`、`orderCount`、`externalCard` |

### 7.1 拒绝超额（AC10）

**规则。** 店里自己记的付款（现金、转账、外接刷卡机、其他）挂在门店订单上时，记完之后已收合计不能超过应收。超过就回 `20044 STORE_ORDER_PAYMENT_OVER_DUE`，整笔回滚，不留记录。
更正也走同一条。已经付清的单仍然先回 `20024`，端上现有的提示不变。没有挂订单的收款没有应收，不限。

**只拦店员自己记的。** 收款码、付款链接、收款终端到账时钱已经收了，拒绝只会让账上少一笔，所以照旧记下来并记异常。

**找零不受影响。** 请求里的 `amountMinor` 一直是「这笔单收了多少」，不是「顾客给了多少」；Pocket 送的是应收额，找零在本机算。顾客给 1000 付 800，送的就是 800。

**并发。** 不加新机制。写流水之前已经锁了订单行，锁内插入再加总，后到的那台看得到先到的那笔：刚好付清了回 `20024`，还没付清但会超回 `20044`。

**还差多少。** 错误返回没有 `data`，差额写在提示语里（如「TWD 400」）。端上要数字时重读订单，用 `totalMinor − paidMinor`。

### 7.2 门店退款单列表（AC11–AC13）

**为什么加一个端点。** 现有两个都补不成列表：

| 现有的 | 为什么不行 |
|---|---|
| `GET /biz/store-orders/refund` | 必须给订单号，回一次退款的进度，还会顺便向渠道回查。改成回列表会破坏已接的端 |
| `GET /biz/payment/refund` | 数据在 near-pay，只有渠道退款、最近 50 笔；没有现金、转账、储值，也不能筛 |

所以加 `GET /biz/store-order/refund/list`。查询参数：

| 参数 | 说明 |
|---|---|
| `state` | 可给多个；不传 = 全部。取值见下 |
| `from`、`to` | 发起日期，门店当地的日子，含当天；不传 = 今天；最多跨 93 天，与收款列表相同 |
| `cursor`、`size` | 游标翻页，`size` 默认 20、最多 50；返回 `items`、`nextCursor`，不给总数 |

**一行是一次退款**，按发起时间倒序。一次退款可能退到几笔收款，逐笔放在 `legs`：

| 字段 | 说明 |
|---|---|
| `refundNo`、`origin` | 退款单号；从哪来，决定去哪查进度：`ORDER` 用 `GET /biz/store-orders/refund`，`TERMINAL` 用 `GET /biz/store-order/terminal-refund`，`RECORD` 已退完、没有进度 |
| `storeOrderNo`、`afterSaleNo` | 订单号，没挂订单的收款退回时为空；替售后退的才有售后单号 |
| `amountMinor`、`currency` | 各笔合计，失败的也算在内 |
| `state` | `TO_CONFIRM` 待确认、`TERMINAL_REQUIRED` 待到收款终端操作、`PROCESSING` 处理中、`FAILED` 失败、`SUCCEEDED` 已退。有几笔时取排在前面的那个；词与订单列表的 `refundState` 相同 |
| `operatorNo`、`operatorName` | 经手人的员工号与店里的显示名 |
| `requestedAt`、`finishedAt` | 毫秒；还没结束时 `finishedAt` 为空 |
| `legs[]` | `kind`、`paymentMethod`（与退款进度同一口径，外接刷卡机是 `EXTERNAL_POS`）、`payOrderNo`、`amountMinor`、`state`、`failCode`、`failMessage` |

当面退的（现金、转账）退完就是 `SUCCEEDED`，不像退款进度那样一直回 `CASH_TO_RETURN`。

**数据来源。** 一家店退出去的钱记在三处，拼成一份，同一笔只出现一次：统一退款单（含售后走统一退款的）；直接在收款终端发起的；只有退款流水的（线下收款整笔退、在支付那边退的）。

不列的：异常收款的退回（有自己的待办）；不用再付钱的按行退；线上售后走旧执行的（钱只记在售后单上）；没挂门店订单的渠道退款（只在 near-pay，仍看 `GET /biz/payment/refund`）。

**只读本库**，不向渠道回查，整页拉不会触发一串渠道请求。

**权限**与退款进度相同：能退任何一种，或能收款。在控制器里判。

**索引。** 退款单表没有按时间的索引，要从门店的订单找过去；数据多了会慢。建议以后加 `ord_refund_obligation(created_at)`，属改表结构，这次不做。

**`GET /biz/payment/refund` 的两个字段。** near-pay 只给支付单的数字 id。商城按退款单号从自己的流水、终端退款、退款单里查回 `storeOrderNo` 与 `payOrderNo`；没挂门店订单的两个都为空，要补得 near-pay 自己给。

**`GET /biz/store-orders/refund` 的登记。** 查证：`ShopStoreMemberRoutes` 从 2026-12-22 的 `38a572420b` 起就有它，写成 `/biz/store-orders/(?:refund|split-plan)`，按整串搜不到，所以清单写成了「没登记」。不用改，也没有动权限数据。

### 7.3 整单的全部收款（AC14）

不开新端点，`GET /biz/order/full` 加一个可空的 `receipts`。原有的 `payments` 不变：它只列算数的收款，端上拿它算已收与退款路径，往里加作废的、异常的会算错。

`receipts` 按收款时间排。不是在门店收款的单（顾客线上付的商城单）为空，仍看 `payments`；门店单还没收过钱时是空数组。

| 字段 | 说明 |
|---|---|
| `recordNo` | 收款记录号，作废、更正时用。核对不过、没记进订单的刷卡为空 |
| `source` | `OFFLINE` 店员记的；`STORE_COLLECT` 收款码、付款链接、收款终端、储值；`ONLINE` 顾客线上付 |
| `paymentMethod`、`payChannel`、`payEntry`、`payOrderNo` | 方式、渠道、入口、支付单号。店员记的外接刷卡机是 `EXTERNAL_POS`，收款终端刷卡是 `CARD` |
| `amountMinor`、`currency` | 这一笔收了多少 |
| `status` | `RECEIVED` 已收、`PARTIAL_REFUNDED` 退了一部分、`REFUNDED` 已退完、`VOIDED` 已作废、`ABNORMAL` 异常收款待退回、`RETURNED` 异常收款已退回 |
| `exceptionReason` | 异常收款的原因。多收（`AMOUNT_MISMATCH`）只有超出的部分不算这张单的，所以状态仍按已收算 |
| `refundedMinor`、`returnedMinor` | 从这一笔退掉多少；当异常收款退回多少 |
| `at`、`operatorNo`、`operatorName` | 收款时间（毫秒）、收款人；顾客自己付的没有收款人 |
| `voidable`、`version` | 现在能不能作废，作废与更正时原样带回的版本号 |

`voidable` 与作废接口同一个条件：店员记的、还没作废或退掉、订单没付清、没过更正期限。期限的判断两处调同一个方法。它只看单据，不看当前这个人有没有作废的权限；订单付清后要还钱走退款。

### 7.4 班次（AC15）

`GET` 单个班、当前班，以及**交班**的返回都带下面四个字段（交班原来不带前两个）。已交的班再交一次，返回也一样。开班与按日清单照旧不带。

| 字段 | 说明 |
|---|---|
| `moneyByMethod`、`discountMinor` | 同 §2.5 |
| `orderCount` | 这个班卖掉几单。与 `discountMinor` 是同一批订单：成交的单，算在收到最后一笔钱的那个班，几个班加起来不重复 |
| `externalCard` | `moneyByMethod` 里 `CARD` 的一部分：用店里自己的外接刷卡机收、店员记下的。形状与 `moneyByMethod` 的一项相同，`method` 是 `EXTERNAL_POS`，没有时各数是 0 |

`CARD` 那一项的含义不变，仍是全部刷卡，已接的端不会算错。减去 `externalCard` 就是经收款平台收的卡：收款终端刷的，加上顾客在付款链接里刷的。全额优惠、没收过钱的单不属于任何班，不计入 `orderCount`。

分得出是因为外接刷卡机的钱是店员记的（`source=OFFLINE`），不用加列。按日汇总没有改。

### 7.6 验证

| AC | 测试 |
|---|---|
| AC10 | `OfflineOverpaymentTest` |
| AC11 | `StoreRefundListTest`（直接跑 SQL）、`BizStoreRefundReadsTest`（参数、权限、准入） |
| AC12 | `StoreRefundListTest`、`BizStoreRefundReadsTest` |
| AC13 | `BizStoreRefundReadsTest` |
| AC14 | `StoreOrderReceiptsTest`（直接跑 SQL） |
| AC15 | `CashShiftCloseViewTest`、`CashShiftMoneyTest`（直接跑 SQL；店主与员工两种会话各跑一遍，带数据范围） |

带真库或整个 Spring 的留到统一完整测试：`StoreOrderMysqlTest`、`StoreOrderSplitCollectionTest`、`BizOfflineRecordFlowTest`（前两个的预期已按新规则改）。
