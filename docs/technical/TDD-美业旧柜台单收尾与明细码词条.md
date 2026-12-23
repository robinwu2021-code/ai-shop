# TDD-美业旧柜台单收尾与明细码词条

状态：已实现，未部署
档位：1（错误信封多了 `data.reason`；旧柜台单恢复收款与店员取消；三端词条）
关联：[美业-任务清单](美业-任务清单.md) 1.2、3.13（连带 3.8） · [ADR-072](ADR/ADR-072-宿主退役旧美业交易链.md) · [TDD-美业与零售隔离](TDD-美业与零售隔离.md) · [TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)
创建：2026-12-23 · 最后更新：2026-12-23

两件事。一是退役前留下的柜台单能一直收款、退款、取消到结清，不再产生新的，并写清那几张旧表什么时候能删。二是美业拒绝一个操作时，店员看得到为什么。

**旧柜台单**：交易库里 `admission_kind = 'MANUAL_OFFLINE'` 的门店订单，都来自美业旧结账。分两代：

- **V4 单**：`pay_stage = 'NONE'`，合并支付单从 `WAIT_PAY` 起步，走门店订单通用收款。
- **更早的线下待付单**：`pay_stage = 'OFFLINE'`，合并支付单从 `WAIT_OFFLINE_PAY` 起步，只能经已删除的线下收据收款。

## §0 对账一 · 需求 → 设计

原需求是用户 12-23 定的两条口径：「新单走新路，旧单读到结清为止」；「明细码由各端查自己的词条，后端不拼文案」。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 没有任何代码再建旧柜台单，再长出来测试就红 | `LegacyBeautyTradeRetiredTest` 加一条 |
| AC2 | 未付的 V4 单能收现金、刷卡、出码、出付款链接；收齐转已付、扣库存 | `StoreOrderGate#counter`、`StoreOrderSettlementServiceImpl#settle`、`StoreOrderCollectionService`、`StatusCasMapper#casOrder` |
| AC3 | 未付的旧单店员能取消，锁着的库存放回；收过钱或正在收款时不能取消（与零售单相同） | `StoreOrderServiceImpl#cancel` |
| AC4 | 已付的旧单能退款，退完归还库存；包括这次放开后才收款的 | `StoreOrderSettlementServiceImpl#restoreStock` |
| AC5 | Pocket 订单页能对旧单登记收款、关单 | Pocket `OrderManualActions` |
| AC6 | 写清哪张表什么条件下能删，给一条只读核对 SQL | 本文 §2.2 |
| AC7 | 美业拒绝时返回体带 `data.reason` | `BeautyReasons#conflict` |
| AC8 | 三端按 `data.reason` 查自己的词条；没有词条时给通用提示，不显示英文码 | Pocket `BeautyReasonText`、`ops-web/lib/beauty-reason.ts`、`checkout-h5/src/beauty-reason.ts` |
| AC9 | 新增明细码没补词条，测试就失败 | `BeautyReasonsTest`、Pocket `BeautyReasonTextTest` |

**孤立项**：无。

## §1 现状与影响面

### 四张旧表谁在读写

| 表 | 谁写 | 谁读 | 结论 |
|---|---|---|---|
| `ord_create_intent` | 商城下单 `OrderCreationRecoveryServiceImpl`、行业下单 `IndustryOrderServiceImpl` | 上述两处；行业履约、行业交易恢复、退款准备、积分退回、售后退款、餐饮批次 | **不是旧单专用，不能删**。清单 3.8 把它算进来是误判；要停用得走零售的事务消息改造（`零售-任务清单` G13） |
| `ord_manual_service_admission` | 没有 | 订单详情的收据摘要、退款归还库存（`HistoricalManualReceiptMapper` 的三个使用处） | 旧单结清后可删，条件见 §2.2 |
| `ord_checkout_operation` | 没有 | 门店换主体前核对有没有历史交易（`StoreRelinkHostFactsPortImpl`） | 这次去掉读取，新包上线后可删 |
| `ord_checkout_confirmation` | 没有 | 同上 | 同上 |

后两张去掉读取不会漏判：旧结账成了单，就一定在 `ord_pay_group` 和 `ord_store_order` 留有同门店的行，同一次核对已经查了这两张。只点过结账、没成单的不算交易。

### 旧单现在从哪里看、能做什么

- **产生**：代码里已没有入口。线上换包之前，旧包还会继续产生。
- **查看**：订单列表、门店订单详情、商家订单详情、运营端订单，都能看。
- **退款**：V4 单走门店订单统一退款，能退。
- **收款**：ADR-072 把它停了。**未付的 V4 单收不了**。
- **取消**：店员取消只认零售单，对旧单回「找不到」；买家和平台取消 V4 单回 20004。所以未付的 V4 单既收不了也取消不了，**卡死在待付款**。这次修的就是它。

### 错误码的明细为什么一直没到端上

插件用 `BizException.of(ErrorCode.CONFLICT, "GOODS_UNPAID")` 抛出，第二个参数是文案占位。`err.conflict` 这条文案没有占位符，明细在 `GlobalExceptionHandler` 拼文案时就丢了。
所以 Pocket 已经写好的十几条说明，真连后端时一条也命中不了，店员看到的都是通用的「资料已更新」。
宿主别处早有现成的办法：`BizDetailedException` 把明细放进信封的 `data.reason`，Pocket 的 `FailureMapper` 也优先读它。

### 三端现状

- **Pocket**：约 20 个码有词条，分散在五个文件；其余码没有。
- **ops-web、H5（`checkout-h5`）**：没有任何美业页面，也没有调用美业接口，自然没有词条。

### 不受影响

零售单、餐饮单、商城单的收款、取消、退款；美业新单；库表结构；进销存服务。

## §2 方案

### 2.1 旧单收尾

**收款。** V4 单重新算「能新收钱」的单，四处拒绝去掉。收齐时：

1. 合并支付单 `WAIT_PAY` → `PAID`，与早期零售单同一段代码。
2. 门店订单 `WAIT_PAY` → `FULFILLING`，与其他已付旧单停在同一状态。不进 `COMPLETED`：旧单记着「由服务执行决定完成」，状态写入会拒绝。钱已结清，退款不受影响。
3. 库存按**合并支付单号**扣（旧结账锁库存用的就是它）。
4. 只发 `STORE_ORDER_PAID`，不发 `ORDER_PAID` 和 `SUB_ORDER_PAID`。旧单从来不经它们开票、积分，退款时也不发对应的反向事件，两边要对称。
5. 不写 `ord_manual_service_admission`，它从此只读。

**取消。** 店员取消认两代旧单，合并支付单从 `WAIT_PAY` 或 `WAIT_OFFLINE_PAY` 转已取消，库存按合并支付单号放回。
更早的线下待付单只给取消、不给收款：它的收款方式已经删除，取消后按新路重新开单。
对它登记收款、出码一律拒绝（`STORE_ORDER_STATE_INVALID`）。不能当成不认识的单号放过去，否则钱记下了、单却转不成已付。

**退款归还库存。** 有旧收款记录的按记录里冻结的占用归还（不变）；这次放开后才收款的没有记录，按原来的锁行归还，与零售单同一条路。

**守卫。** 宿主主代码不得再把受理方式写成 `MANUAL_OFFLINE`。

### 2.2 什么时候可以删表

**`ord_checkout_operation`、`ord_checkout_confirmation`**：带这次改动的包上线、并且不会再回退到旧包，就可以删，与旧单结没结清无关。

**`ord_manual_service_admission`**：下面的 SQL 五个数都是 0，并且线上已经没有会建旧单的包。删表前还要先去掉 `HistoricalManualReceiptMapper` 和它的三个使用处。

`paid_not_fully_refunded` 可能长期不为 0，因为已付的单不一定会退。用户可以接受「这些旧单以后退款时库存改由人工归还、详情里不再显示当年的收据摘要」，接受了就不看这一项。

**`ord_create_intent`**：不删。

只读核对（交易库，库名见[正式数据库清单](reference/正式数据库清单.md)；五列都是 0 才算结清）：

```sql
SELECT
  COALESCE(SUM(s.status = 'WAIT_PAY'), 0) AS unpaid,
  COALESCE(SUM(s.status IN ('WAIT_FULFILL','FULFILLING','COMPLETED')
               AND s.pay_amount > COALESCE(s.refunded_minor, 0)), 0) AS paid_not_fully_refunded,
  COALESCE(SUM(EXISTS (SELECT 1 FROM ord_refund_obligation o WHERE o.tenant_no = s.tenant_no
      AND o.store_order_no = s.store_order_no AND o.state IN ('PENDING','PROCESSING') AND o.deleted = 0)), 0) AS refund_open,
  COALESCE(SUM(EXISTS (SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no = s.tenant_no
      AND t.store_order_no = s.store_order_no AND t.deleted = 0
      AND t.status IN ('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION'))
    OR EXISTS (SELECT 1 FROM ord_payment p WHERE p.tenant_no = s.tenant_no
      AND p.store_order_no = s.store_order_no AND p.purpose = 'PAY' AND p.status = 'CONFIRMED'
      AND p.exception_reason IS NOT NULL AND p.deleted = 0
      AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no = p.tenant_no
        AND r.corrects_record_no = p.record_no AND r.purpose = 'REFUND' AND r.deleted = 0))), 0) AS collection_open,
  (SELECT COUNT(*) FROM ord_manual_service_admission a WHERE a.phase = 'STOCK_PENDING' AND a.deleted = 0) AS stock_pending
FROM ord_store_order s
WHERE s.tenant_no = 'MAIN' AND s.admission_kind = 'MANUAL_OFFLINE' AND s.deleted = 0;
```

`stock_pending` 是收了款、当年库存没扣成的旧单。扣库存的恢复任务已删，这种要人工调整库存后再算结清。

### 2.3 明细码

**契约变更**：美业接口返回 10409（及 `CHECKOUT_UNSUPPORTED_SELECTION`）时，有具体原因的，`data` 为 `{"reason": "<明细码>"}`。`code` 与 `msg` 不变，不认识 `data` 的旧端照旧。

全部明细码登记在 `beauty-api` 的 `BeautyReasons`，抛出只走 `BeautyReasons.conflict(码)`。

| 从哪里返回 | 明细码 |
|---|---|
| 预约与资源 | `HOLD_NOT_LIVE` `HOLD_NOT_EXPIRED` `ACTUAL_OUTSIDE_BOOKING` `CAPACITY_UNAVAILABLE` `RESOURCE_UNAVAILABLE` `PLAN_START_IN_PAST` `CURRENT_HOLD_EXISTS` `NEXT_BOOKING_OVERLAP` |
| 班表与人员 | `BOOKINGS_AFFECTED` `SCHEDULE_OVERLAP` `NO_SCHEDULE` `STAFF_UNAVAILABLE` `STAFF_CHANGED` |
| 工单与服务 | `TRADE_ORDER_UNPAID` `STEPS_UNFINISHED` `GOODS_UNPAID` `RESOURCE_PLAN_REQUIRED` `TASK_STARTED` `TOO_MANY_ITEMS` `ADD_ITEM_FIRST` |
| 结账与付款 | `ALREADY_PAID` `PAYMENT_IN_PROGRESS` `APPOINTMENT_PAID_CONTACT_STORE` `PRICING_QUOTE_FAILED` `PRICING_QUOTE_UNAVAILABLE` `PRICING_QUOTE_EXPIRED` `STOCK_SHORT_ITEMS` |
| 售后 | `TASK_UNFINISHED` `AFTERSALE_OPEN` `REFUND_EXCEEDS` `OWN_APPLICATION` `SV_PARTIAL_REFUND` `PAY_REFUND_EXCEEDS` `STORE_ORDER_STATE_INVALID` `AFTERSALE_AMOUNT_INVALID` |
| 账单不完整的原因（在返回体 `blockingReasons` 里，不是错误） | `UNBILLED_GOODS` `UNBOUND_TASKS` `NO_SOURCE` `SOURCE_UNPAID` `SOURCE_UNAVAILABLE` `SOURCE_INCOMPLETE` `CURRENCY_AGGREGATE_INCOMPLETE` `LOCAL_SNAPSHOT_CHANGED` |
| 到店开单没成的原因（在返回体 `failureCode` 里） | `RESOURCE_REJECTED` `ARRIVAL_REQUIRES_RESCHEDULE` `RESOURCE_RELEASE_REQUIRED` `CONFLICT` |

结账和售后还会原样带回零售的其他错误码名，数不完，所以三端都必须有通用提示。

### 2.4 三端词条

| 端 | 语言 | 收哪些 | 没有词条时 |
|---|---|---|---|
| Pocket | 繁体中文 | 全部，收成一张表；五个文件里原来的词条并进来 | 原有通用提示 |
| ops-web | 简体、英文（繁体由简体转） | 全部；请求层按 `data.reason` 换掉 `msg` | 后端按语言给的 `msg` |
| H5 | 简、繁、英、阿 | 只收顾客接口会返回的 | 「没有完成，请刷新后再试」 |

ops-web 和 H5 眼下没有美业页面，词条先备好，H5 预约页（1.21）直接用。

### 2.5 怎么守住

- **ai-shop 内**：`BeautyReasonsTest` 直接读 `BeautyReasons`，比对 ops-web 与 H5 的词条文件，缺一条就红；同时扫插件源码，绕开 `BeautyReasons` 抛明细码也红。
- **Pocket 在另一个仓库**，编译时看不到对方。做法是一份清单两边各存一份：ai-shop 的 `backend-plugins/shop-industry-beauty/beauty-reasons.txt` 由 `BeautyReasonsTest` 保证与代码一致，Pocket 存同一份作测试资源，`BeautyReasonTextTest` 保证每个码都有词条。
- **守不住的**：改了 ai-shop 却没把清单拷去 Pocket，Pocket 的测试不会红。`BeautyReasonsTest` 失败时的提示会写明要拷；漏拷时店员看到的是通用提示，不是英文码。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../trade/service/impl/StoreOrderGate.java` | 旧 V4 单重新算能收款的单；库存单号统一从这里取 |
| 修改 | `shop-core/.../trade/service/impl/StoreOrderSettlementServiceImpl.java` | 收款入账、付清、退完归还 |
| 修改 | `shop-core/.../trade/service/impl/StoreOrderServiceImpl.java` | 店员取消认旧单 |
| 修改 | `shop-core/.../trade/order/mapper/StatusCasMapper.java` | 旧单允许待付 → 履约中 |
| 修改 | `shop-gateway/.../paybridge/StoreOrderCollectionService.java` | 旧单能出码 |
| 修改 | `shop-core/.../platform/port/StoreRelinkHostFactsPortImpl.java` | 不再读两张旧结账表 |
| 新增 | `beauty-api/.../BeautyReasons.java`、`beauty-reasons.txt` | 明细码登记与抛出口 |
| 修改 | `beauty-core` 抛明细码的各处 | 改走 `BeautyReasons.conflict` |
| 新增 | `ops-web/lib/beauty-reason.ts`；修改 `ops-web/lib/api/http-client.ts` | 词条与接入 |
| 新增 | `checkout-h5/src/beauty-reason.ts` | 词条 |
| 新增/修改 | Pocket `feature/beauty` 词条表、`feature/orders/OrderManualActions.kt` | 词条；旧单收款与关单按钮 |

## §5 对账三 · 实现 → 需求（测试）

按 12-23 约定，开发中只跑不连库的单元测试；连库的照写不跑。

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | `LegacyBeautyTradeRetiredTest#hostNeverCreatesAnotherManualOfflineOrder` | 是 |
| AC2 | `HistoricalManualOrderTest#v4OrderTakesMoneyAndSettlesUnderItsPayGroup`、`#earlierOfflineOrderNeverTakesNewMoney` | 是 |
| AC2、AC4 | `StoreOrderMysqlTest#historicalUnpaidManualOrderIsCollectedAndRefundedToTheEnd` | **没跑**，连库，留到统一测试 |
| AC3 | `HistoricalManualOrderTest#clerkCancelsAnUnpaidOrderOfEitherGenerationAndReleasesItsStock`、`#partlyPaidOrderCannotBeCancelled` | 是 |
| AC3 | `StoreOrderMysqlTest#historicalUnpaidManualOrderCanBeCancelledByTheClerk` | **没跑**，同上 |
| AC4 | `HistoricalManualOrderTest#refundOfAnOrderPaidAfterRetirementReturnsWhatWasLockedUnderThePayGroup` | 是 |
| AC5 | Pocket `OrderManualActionsTest#aHistoricalBeautyManualOrderIsSettledHere`、`RemoteOrderManualTest#theDetailTellsRetailCounterOrdersApart` | 是 |
| AC6 | 无自动测试；§2.2 的 SQL 没有在任何库上执行过 | — |
| AC7 | `BeautyReasonsTest#theReasonReachesTheClientInTheEnvelopeData` | 是 |
| AC8 | `ops-web/lib/beauty-reason.test.ts`、`checkout-h5/src/beauty-reason.test.ts`、Pocket `BeautyReasonTextTest`、`BeautyWritebackExitTest` | 是 |
| AC9 | `BeautyReasonsTest`（ops-web、H5、清单、绕开登记）、Pocket `BeautyReasonTextTest#everyBackendReasonHasCopy` | 是 |

## §6 对账二 · 设计 → 实现

- 模块设计表各行都已落地。Pocket 的词条表是 `feature/beauty/BeautyReasonText.kt`，八处入口都查它。
- 设计之外多做的两处：
  - Pocket 离线补写被拒（D03）原来会把英文明细码放在括号里，改成词条，认不得的不带。
  - `LegacyBeautyTradeRetiredTest` 的类名检查在本分支起点就是红的：零售 12-23 加的 `OfflineReceipt*`、`CounterQuote*` 六个类名字与旧链重合。按类名逐个放行，规则没有放宽。
- 已知缺口：
  - 美业单独部署时，`beauty-channel` 只按错误码重建异常，`data.reason` 会丢，端上看到通用提示。现在是内嵌部署，不受影响。
  - 更早的线下待付单在 Pocket 上也会出现「轉為已付款」（订单详情里分不出两代），点了会被后端拒绝并提示不能再收款；关单可用。
  - ops-web 和 H5 没有美业页面，词条只经单元测试，没有页面可看。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-23 | 按用户 12-23 口径定稿，开始实现 |
| 2026-12-23 | 实现完成，单元测试通过；连库测试未跑，未合入 v2、未部署 |
