# TDD-餐饮分账收款（T14）

状态：已确认
关联需求：[餐饮系统-功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 T14（H8、H9、H10、F19、S-7、S-13）；
前一步：[TDD-餐饮点餐 M9](TDD-餐饮点餐M9-零售侧权益调整关单分帐.md) 步骤 6（分账方案与份额）
创建：2026-12-22 · 最后更新：2026-12-22

档位：1（三个已有收款入口加字段，分账建立加一种方式；不动库表、权限码、i18n、配置）

## 验收标准

- AC1: Given 一张 1000 的单分三份 When 扫码、现金、刷卡各收一份 Then 每笔记到自己那一份，三笔合计等于应收，最后一份收完订单照现有路径付清
- AC2: Given 某一份已收或正在收 When 再收同一份（换请求键） Then 拒绝；两台收银机同时收同一份只成一次
- AC3: Given 某一份的收款请求 When 用同一请求键重送 Then 回原结果，不多记；同键换了份额回冲突
- AC4: Given 任一份收过或正在收 When 取消或改分账 Then 拒绝
- AC5: Given 有生效的分账 When 任何方式收款 Then 已收加进行中不超过订单应收；没有分账时行为不变（出码、刷卡须等于整单剩余，现金照旧）
- AC6: Given 按菜分 When 建立 Then 每份 = 所点的菜 + 服务费与整单折扣按菜的金额比例摊，合计正好等于应收，零头归属固定
- AC7: Given 分账收款中的一笔现金 When 作废或更正 Then 那一份跟着变回未收或部分收
- AC8: Given 三种方式各收一份 When 看交班现金、收款流水、退款来源、退款 Then 每笔只算一次

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `splitShareNo`：扫码 `CollectionAttempts#begin`、刷卡 `StoreTerminalPaymentService#create`、现金 `OfflineRecordService#record`；入帐统一到 `StoreOrderSplitService#applyPayment`，写 `ord_payment.split_share_no` |
| AC2 | 订单行锁 + 锁内核份额剩余；进行中的由 `ord_terminal_payment.active_key` 唯一键（一单一笔）兜底 |
| AC3 | 扫码按收款单号、刷卡按 `Idempotency-Key`、现金按 `Idempotency-Key`；份额号并入各自的请求摘要 |
| AC4 | `StoreOrderSplitServiceImpl#cancel` / `#create` 在订单锁内看份额已收与占用中的收款 |
| AC5 | `StoreOrderSplitService#requireWithinDue` |
| AC6 | `SplitDivision#byLine`（复用 `LineShares` 最大余数法） |
| AC7 | `StoreOrderSplitService#ledgerChanged`：份额已收由收款流水重算 |
| AC8 | 份额只是流水上的一个标记，不另记钱；统计口径不改，补测试 |

**孤立项**：无。

## §1 现状与影响面

真实链路（改之前）：

| 环节 | 现状 |
|---|---|
| 出码 / 付款链接 | `StoreOrderCollectionService#attempt` 已按 `splitShareNo` 算这一份的钱，但 `CollectionAttemptsImpl#begin` 在锁内又要求等于整单剩余，所以带份额一定被拒 |
| 指定终端刷卡 | `StoreTerminalPaymentServiceImpl#reserve` 要求等于整单剩余，没有份额入参 |
| 现金、外部刷卡机 | `OfflineRecordServiceImpl#record` 能分次收，但不认份额，份额表不更新（之后再按份收会多收） |
| 入帐 | 扫码、刷卡都经 `attachCollection`，按金额猜份额：两份金额相同就可能记错人 |
| 收款码付了之后 | 收款尝试行要等对帐任务（60 秒后）才收尾，期间仍占着订单，下一份收不了 |
| 取消分账 | 只看已收，不看正在收 |
| 按人均分 | 按 1 分取整；台币只能收整元，334 这种份额三种方式都收不了 |
| 付清判定 | `settle`：现金 + 收款合计 ≥ 应收。不改 |
| 退款 | `refundSources` 逐笔列原收款、按 `corrects_record_no` 累计已退。不改，天然按份 |

- 可复用：`LineShares#allocate`（最大余数法）、`CashStepPolicy`（币别步长）、已有列 `ord_payment.split_share_no`、`ord_split_share.line_refs / record_no / paid_minor`、`ord_terminal_payment.request_sha256`。
- 会改到的在跑功能：上表三个收款入口、入帐、现金作废与更正、取消分账。没有生效分账时都走原分支。
- 不受影响：付清判定、退款、交班与日结 SQL、餐饮结帐（`DiningCheckoutServiceImpl`、`DiningPostpayCheckout` 不动）、开票、库存。

## §2 方案

### 契约变更

沿用原路径，只加可空字段；旧客户端不传就是原行为。

| 接口 | 变化 |
|---|---|
| `POST /biz/store-orders/split-plans/create` | `mode` 加 `BY_LINE`；加 `shares:[{lines:[{lineNo,quantity}]}]`、`proratedLineNos:[…]`。`lineNo` 同门店订单详情 `lines[].lineNo` |
| `split-plans/create、get、cancel` 应答 | 每份加 `lines`（按菜分时）、`collectingAttemptNo`（正在收这一份的收款尝试号，没有为空） |
| `POST /biz/store-orders/collections` | `splitShareNo` 早就有，现在真能用。这一份已收成、用同一 `requestKey` 重送：回原收款，`status=SUCCEEDED`，`token`、`checkoutUrl` 为空 |
| `POST /biz/store-orders/{storeOrderNo}/terminal-payments` | 加 `splitShareNo` |
| `POST /biz/payment/offline-records` | 加 `splitShareNo`（须同时带 `orderNo`）；`CASH`、`EXTERNAL_POS` 等都可 |

- 库表 / 迁移、权限码、i18n、配置：无。
- 拒绝码（都已有）：金额不等于这一份 `STORE_ORDER_AMOUNT_EXCEEDS_DUE`；这一份已收齐、不在生效方案里 `STORE_ORDER_STATE_INVALID`；
  正在收 `STORE_ORDER_COLLECTION_IN_PROGRESS` / `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`；同键不同份 `CONFLICT`。

### 不改表怎么记「正在收的是哪一份」

`ord_terminal_payment` 没有份额列。份额号是收款请求的一部分，所以并进已有的「请求体摘要」`request_sha256`；要知道一笔尝试收的是哪一份时，
用生效方案的每个份额号（至多 20 个）重算摘要比对。算法只在 `CollectionShares` 一处。没有份额的请求，摘要与原来逐字相同。
到帐后写进本来就有的 `ord_payment.split_share_no`，此后以它为准。

### 规则

1. **锁**：三种收款、入帐、建立与取消分账都先锁门店订单行，锁内读份额。
2. **按份收**：金额必须等于这一份还没收的（空 = 就按这个数）。
3. **一次一笔**：一张单同时只有一笔进行中（现有唯一键）。同一份换码照旧「新码替旧码」；**换另一份时，前一份还在收就拒绝**，不悄悄作废别人的码 —— 店员先撤回，或等它收完。
4. **不带份额号、但有生效分账**：沿用旧客户端的行为（出码、刷卡收整单剩余；现金可收任意数），另加一条：现金不得让合计超过应收。入帐时先找金额正好的一份，找不到按序号往下填。
5. **份额已收 = 从流水重算**：认了份额号的记到那一份，其余按序号填。现金作废、更正后重算，不做增减。
   方案建立前收的那部分不能在分账期间作废（作废了各份合计就不等于应收），先取消分账再改。
6. **收款码到帐即收尾**：有生效分账时，入帐的同一事务里把那笔收款尝试置 `SUCCEEDED`，下一份马上能收。
7. **取整**：台币步长 100（整元），其余 1。按人均分余数给前几份；按菜分用最大余数法，余数相同给序号小的；不足一个步长的零头归第一份。

### 按菜分

`shop-core` 不认识服务费：调用方在 `proratedLineNos` 里列出要摊的行（餐饮结帐单里的「其他费用」行）。其余每一行必须刚好分完，漏了或多了都拒，不会悄悄摊给别人。
一行分给几个人时，先按数量把这行的钱分开；再以各份的菜钱为权重，摊剩余应付（已含服务费、已扣折扣）。权重取行实付 `paid_share_minor`（行上的活动优惠归点它的人；整单折扣本来就按金额比例摊）。

### 模块设计

| 动作 | 路径（`backend/`） | 说明 |
|---|---|---|
| 新增 | `shop-core/…/service/impl/CollectionShares.java` | 份额号与请求摘要 |
| 新增 | `shop-core/…/service/impl/SplitDivision.java` | 三种分法的金额计算 |
| 修改 | `shop-core/…/service/StoreOrderSplitService.java`、`impl/StoreOrderSplitServiceImpl.java` | 按菜分、份额核对、流水重算、取消守卫 |
| 修改 | `shop-core/…/service/CollectionAttempts.java`、`impl/CollectionAttemptsImpl.java` | 出码认份额、重送、撤回前核对目标 |
| 修改 | `shop-core/…/service/StoreTerminalPaymentService.java`、`impl/StoreTerminalPaymentServiceImpl.java`、`api/biz/BizStoreOrderTerminalPaymentController.java` | 刷卡认份额 |
| 修改 | `shop-core/…/service/OfflineRecordService.java`、`impl/OfflineRecordServiceImpl.java`、`api/biz/BizOfflineRecordController.java` | 现金认份额 |
| 修改 | `shop-core/…/service/StoreOrderSettlementService.java`、`impl/StoreOrderSettlementServiceImpl.java`、`mapper/OfflinePaymentMapper.java` | 入帐记份额、作废更正重算 |
| 修改 | `shop-gateway/…/paybridge/StoreOrderCollectionService.java`、`portal/biz/pay/BizStoreOrderSplitController.java` | 出码重送、按菜分入参 |
| 新增 | `shop-app/src/test/…/trade/StoreOrderSplitCollectionTest.java`；`shop-core/src/test/…/SplitDivisionTest.java` | 验收 |
| 修改 | `shop-app/src/test/…/trade/StoreOrderSplitFlowTest.java`、`paybridge/StoreOrderCollectionServiceTest.java` | 台币整元取整、出码带份额 |

## §3 审查单

本次不需要给 `n_trade_full` 加列，没有待批的 DDL。

**可选、未做：几个人同时各扫各的码（同一张单多笔并行收款）**。现在一次一笔，逐份收。业务要了再送审：

| 项 | 内容 |
|---|---|
| 库 / 表 | `n_trade_full.ord_terminal_payment` |
| 列 | 加 `split_share_no varchar(32) NULL`；生成列 `active_key` 由「订单号」改为「订单号 + 份额号（空则只有订单号）」，唯一键随之重建 |
| 理由 | 唯一键按订单占用，天然只容一笔进行中；份额号现在只在摘要里，进不了唯一键 |
| 写 / 读 | 写：出码、刷卡发起。读：占用判断、分账视图、对账 |
| 旧数据 | 新列为空，`active_key` 与现在相同，不回填 |
| 回退 | 先确认没有同单多笔进行中，再把 `active_key` 改回、删列 |
| 外部依赖 | near-pay 建新码前会作废同单别的待付码，要先改成按份额；「整单剩余」类收款还须与任一份互斥，改由订单锁内核对 |

## §5 对账三 · 实现 → 需求（测试）

测试类：`StoreOrderSplitCollectionTest`（下称 C，Spring 上下文 + 真库表，支付服务与终端为替身）、`SplitDivisionTest`（D）、
`StoreOrderCollectionServiceTest`（S）、`BizStoreOrderSplitControllerTest` / `BizStoreOrderTerminalPaymentControllerTest` / `BizOfflineRecordFlowTest`（请求体）。

| AC | 测试 |
|---|---|
| AC1 | C`threeSharesPaidByCodeCashAndCard` |
| AC2 | C`aPaidShareCannotBeCollectedAgain`、`concurrentTillsCollectAShareOnce`、`anotherShareDoesNotRetireThisSharesCode`、`aLatePaymentOfTheReplacedCodeIsNotTakenForTheNewOne` |
| AC3 | C`replaysReturnTheOriginalResult`；S`replayOfACollectedShareReturnsTheOriginalPayment` |
| AC4 | C`aPlanInUseCannotBeCancelled` |
| AC5 | C`cashCannotExceedTheOrderOnceSplit`、`withoutASplitTheWholeRemainderIsStillRequired` |
| AC6 | D 全部；C`byLineCoversDishesServiceChargeAndDiscount` |
| AC7 | C`voidingACashShareReopensIt`、`moneyTakenBeforeTheSplitIsFixed` |
| AC8 | C`threeSharesPaidByCodeCashAndCard`（交班现金、退款来源、退款预览） |

## §6 完工记录

2026-12-22，本机测试 MySQL（`SHOP_TEST_DB=mysql`、`-Dcheckout.test.native=true`），支付服务与终端为替身，没有真实扣款：

- 收款、分账、结账、退款相关 110 多个测试类共 803 例。红的 10 例改动前就红，逐名相同（备货打印、角色码、日期范围、核销码回收、H2 专用打印端到端等）。
- `StoreOrderMysqlTest` 要另配模板库，配好后 116 例全过，改动前后一致。
- `ArchitectureTest` 有 3 条红，在改动前的提交上跑，违规内容逐行相同，都不涉及本次的类。
- 本次新增的测试全过。

与 §2 的偏差：无。

已知限制：
- 已被换掉的旧码晚到帐、而那一份已收齐时，钱照记进订单，多出的部分按序号填到别的份；超过整单应收的照现有规则标异常收款。
- 分账期间一次只能有一笔进行中的扫码或刷卡（见 §3）。
- 权重取订单行实付，前端要把服务费行列进 `proratedLineNos`；后端不猜哪一行是服务费，漏列直接拒。
