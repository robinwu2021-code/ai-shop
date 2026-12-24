# TDD-收款事实与异常收款统一

状态：§3.3 第 1–3 步已实现，未合并、未部署；第 0 步与第 4 步以后未做。方案甲用户 2026-12-22 已定，§6 其余八项待定，其中第 4 项先按暂定值 3 次实现
关联：零售任务清单 G31、G32（对账 D47、D48），T8.6、T8.7、T7.3；[v2 评审优化方案](v2评审优化方案-2026-12-10.md) 待决策第 2 项
创建：2026-12-22 · 最后更新：2026-12-23

两件事一起定：收到的钱只在一处记、只用一套状态（G31）；收到了但订单用不上的钱，不管从哪来，都落成同一种记录，在一处看、一处退（G32）。第一、二章的「现状」写的是动手之前，第 1–3 步做完后的样子见 §3.7。

**结论**

- **G31**：收款早已只存 `ord_payment` 一张表，没有第二处存储。剩下的是名字和取值没收干净：三个实体还挂着旧表名，状态靠 SQL 里的字面量来回翻译。不用搬数据。
- **G32**：不建新表。异常的钱都记在 `ord_payment` 上，加一列「不属于订单的金额」；要退时写一条现有的退款义务 `ord_refund_obligation`。线上单独那张 `ord_payment_resolution` 并进来后删掉。
- **先修一处会卡住钱的缺口**：关单后到账的钱自动退失败一次后，就再也退不成，也没有页面能看到（§2.3 第 1 条）。第 1 步已堵上。

**怎么读证据**：表里带代码位置的是读代码核实过的；写明「推断」的没有核实。代码以本分支 `9e1d04ce6` 为准，near-pay 以它的 `origin/main@4ee86e580` 为准。没有连任何库。

路径缩写：

| 缩写 | 目录 |
|---|---|
| `T/` | `backend/shop-core/src/main/java/ai/neargo/shop/trade/` |
| `GW/` | `backend/shop-gateway/src/main/java/ai/neargo/shop/` |
| `APP/` | `backend/shop-app/src/` |
| `NP/` | near-pay 仓库 `backend/pay/pay-domain/src/main/java/ai/neargo/shop/pay/acq/` |

---

## 第一章 收款事实只记一处（G31）

### 1.1 现状：表与实体

| 表 | 谁写 | 谁读 | 哪个迁移建 | 在目标 DDL 里吗 |
|---|---|---|---|---|
| `ord_payment` | 见 §1.2 | 见 §1.2 | 交易库 V1（`db/n_trade/V1__trade_baseline.sql:1343`），V2 加 `pay_entry`，V4 加 `idx_payment_corrects` | 在，`ddl-target/05-n_trade.sql:1550` |
| `ord_offline_record` | 没有 | 没有 | 旧主库 V637，V641 加 `biz_no`，V695 加索引 | 不在 |
| `ord_offline_record_event` | 没有 | 没有 | 旧主库 V637 | 不在 |
| `ord_store_collection` | 没有 | 没有 | 旧主库 V695 | 不在 |

线索只提了两个旧表名，实际是三个，多一张 `ord_offline_record_event`。

三个旧表名还留在这些地方：

| 位置 | 是什么 |
|---|---|
| `T/entity/OrdOfflineRecord.java:23`、`OrdOfflineRecordEvent.java:19`、`OrdStoreCollection.java:15` | `@TableName` 挂旧表名。三个类没有自己的 Mapper，只在服务与 `OfflinePaymentMapper` 之间传值 |
| `backend/known-legacy-table-names.txt:320,321,354` | 旧表名登记 |
| `backend/known-bridge-persistence-refs.txt:38` | 发票桥接引用 `OrdOfflineRecord` |
| `APP/test/resources/schema-test.sql:11989,12019,12672`、`schema-mysql-test.sql:13514,13544,14197` | 测试建表 |
| `APP/test/java/…/commercebridge/StoreEntityClaimCoordinatorMysqlTest.java`、`StoreEntityClaimLocalLauncher.java` | 测试直接写旧表 |

已有一条约束测试 `LegacyTradeStorageSwitchTest`（`APP/test/java/ai/neargo/shop/arch/`，27–29 行）禁止用 SQL 读写旧表。它不查 `@TableName`，所以残留没被拦住。

### 1.2 现状：谁写、谁读 `ord_payment`

**写**

| 位置 | 写什么 |
|---|---|
| `T/mapper/OfflinePaymentMapper.java:139` `insert` | 店员记的现金、转账、外部刷卡机 |
| 同上 `:152` `update` | 更正、作废、整笔退现金后改原行 |
| 同上 `:162` `insertReversal` | 整笔退现金的负数行，用途记成 `PAY` |
| 同上 `:223` `insertTerminalRefund` | 终端退款、退回的负数行 |
| 同上 `:297` `insertPayGroupShare` | 线上付款按门店订单分摊 |
| 同上 `:312` `insertLateOnline` | 线上关单后到账 |
| 同上 `:362` `insertOrderRefund` | 统一退款与异常退回的负数行 |
| 同上 `:373` `insertCollection` | 收款码、付款链接、终端刷卡 |
| 同上 `:70`、`:378`、`:396` | 退回失败留痕、分帐份额号、异常标记 |
| `T/mapper/CashShiftMapper.java:193` | 交班时写班次号，只动这一列 |
| `T/payment/port/PaymentPortImpl.java`（`record`、`reverse`） | 第二个写入口。挂在 `shop.store.mappers.trade.enabled` 下（48 行），默认不装配，主代码没有调用方 |

**读**（写入类自己的查询不再列）

| 位置 | 用途 | 会不会受 §2 影响 |
|---|---|---|
| `T/mapper/MoneySummaryMapper.java:35,60` | 收款汇总、退款逐笔 | 会 |
| `T/mapper/OpsStoreOrderMapper.java:17,29,50` | 运营订单的付款方式、按支付单找订单、收款明细 | 会 |
| `T/mapper/StoreOrderRefundMapper.java:80,171` | 退款计划连收款行 | 会 |
| `T/service/impl/StoreOrderServiceImpl.java:358` | 收过钱的快捷单不自动取消 | 会 |
| `T/service/impl/OrderPageQueryServiceImpl.java:246,257` | 按付款方式、支付单号搜订单 | 不会 |
| `T/mapper/CashShiftMapper.java:185` | 班次现金合计 | 不会，只看现金 |
| `T/mapper/PosActivitySaleMapper.java:132`、`T/order/mapper/StoreRefundReceiptMapper.java:19` | 退款流水、退款小票 | 要排除退回行时复核 |
| `backend/shop-core/…/platform/port/StoreRelinkHostFactsPortImpl.java:38` | 门店有没有交易历史 | 不会 |

### 1.3 现状：两套取值

| 含义 | 表里存的 | 对外（线下记账接口、发票桥接） | 在哪翻译 |
|---|---|---|---|
| 已收 | `CONFIRMED` | `RECORDED` | `OfflinePaymentMapper` 读 81–90 行、写 139–152 行，都是 SQL `CASE` 字面量 |
| 作废 | `CANCELLED` | `VOIDED` | 同上 |
| 已退 | `REVERSED` | `REFUNDED` | 同上 |
| 转账 | `TRANSFER` | `BANK_TRANSFER` | 同上 |
| 外部刷卡机 | `CARD` | `EXTERNAL_POS` | 同上 |

取值没有唯一出处：`OrdOfflineRecord` 有一套常量；`T/service/CashShiftCodes.java` 的 `Payment` 有一套，注释写明「那张表还没有自己的常量类，等它有了常量再改成引用」；`PaymentPortImpl:50-51` 有私有常量；其余都是 SQL 字面量。

还有三处含义混用：

- **列注释写了六个状态**，`PENDING`、`FAILED`、`UNKNOWN` 三个没有找到写入点。等待付款与结果不明已由收款尝试表 `ord_terminal_payment` 承担（`CollectionAttemptStatus`）。
- **退现金有两种记法**：整笔退（`StoreOrderSettlementServiceImpl.refundCash`，187 行）把原行改成 `REVERSED`，再写负数行、用途 `PAY`；统一退款（`recordOrderRefund`）原行不动，写负数行、用途 `REFUND`。前一种还会查发票，后一种不查。
- **`note` 一列两用**：退款行记 `VOID`、`REFUND`、`RETURN`、`CASH`；线上关单后到账的行记 near-pay 业务类型（`OfflinePaymentMapper` 300–302 行注释）。

### 1.4 与 T8.6、T8.7 的关系

| 任务 | 说的是 | 与 G31 |
|---|---|---|
| T8.7（评审 C12、C13） | 同一张表有两个实体，九张表都这样；没人调的建单路径定去留 | 不是同一件事。G31 是旧表名。两者在收款表上相遇：`store.entity.OrdPayment` 与三个传值类并存。G31 先把传值类脱掉表名，T8.7 只需认定 `store.entity.OrdPayment` 是唯一实体。`PaymentPortImpl` 与 `OrderPlacementPortImpl` 挂同一个开关，去留归 T8.7 |
| T8.6（评审 C11） | 可收、可退、退现金的规则各收成一处 | 退现金两种记法归它收。本篇只给出收口后的状态图。§2 的「不属于订单的金额」会替它消掉可退额里的一处重复计算 |

G31 不必等这两项。

### 1.5 目标

![收款记录的状态：ord_payment 只记已经发生的钱](diagrams/收款统一-收款记录状态.svg)

- **唯一落点是 `ord_payment`**，在门店交易库。它只记已经发生的钱，等付款、失败、结果不明留在收款尝试表。支付库和账务结算库不记门店订单的收款。
- **状态只有两个还会写**：`CONFIRMED` 已收、`CANCELLED` 已作废。`REVERSED` 只剩历史行，T8.6 收口后不再写入，读的地方继续认。
- **退钱一律另写一行负数**，用途 `REFUND`，用 `corrects_record_no` 指回原行。
- **取值只在一个类里定义**：新建 `T/payment/OrderPaymentCodes.java`，分 `Status`、`Source`、`Purpose`、`RefundKind`、`AbnormalReason` 五组。注解里的 SQL 用常量拼接，写法照 `CollectionAttemptStatus.ACTIVE_SQL`。
- **对外取值不变**：线下记账接口仍回 `RECORDED`、`VOIDED`、`REFUNDED`。翻译从 SQL 挪到一个 Java 类，出库入库各调一次。
- **不拆 `note`**。加一列只为换个地方放同样的值，却要改十几处读取；收进 `RefundKind` 常量就够。业务类型那一种用法随 §2 移走。

### 1.6 备选与取舍

| 方案 | 做法 | 取舍 |
|---|---|---|
| **甲（推荐）** | 只脱旧表名、立常量、挪翻译，存储不动 | 不动数据，随时能退。对外状态与表里状态仍是两套词，但翻译只有一处 |
| 乙 | 对外也改用 `CONFIRMED` 等表内取值 | 只剩一套词。要改 Pocket、发票桥接，已装的旧版 Pocket 会不认；换来的只是词面一致 |
| 丙 | 三个传值类直接换成 `store.entity.OrdPayment` | 类最少。但要先等 T8.7 定实体，且该类由脚本生成、不能手改，放不下操作留痕这类传值字段 |

---

## 第二章 异常收款一处看、一处退（G32）

「异常收款」指：支付服务确认钱已收到，单号也指向我们的订单，但订单用不上全部或一部分。

### 2.1 现状：五处，不是两处

| # | 记在哪 | 什么情况 | 谁写 | 谁能看 | 怎么退 |
|---|---|---|---|---|---|
| 1 | `ord_payment.exception_reason` = `DUPLICATE`、`AMOUNT_MISMATCH` | 付清后又到一笔；多收 | `StoreOrderSettlementServiceImpl.attachCollection`（266、272 行） | 商户 `/biz/store-orders/abnormal-payments`；运营 `/ops/abnormal-payments` | 店里或运营点退回，`AbnormalPaymentServiceImpl.confirm`，退款号 `ABR…` |
| 2 | 同一列 = `LATE` | 取消或关单后到账，收款码与线上都有 | 同上；线上走 `recordLateOnline`（411 行） | **没有列表** | `GW/paybridge/LateCollectionReturnJob.java` 每 5 分钟自动退，退款号 `LTR…` |
| 3 | `ord_terminal_payment.status` = `EXCEPTION` | 终端刷卡已付，但核对不过、付清后又到、取消后到、原单已另开新单 | `StoreTerminalPaymentServiceImpl.settle`（381 行）、`markException`（469 行） | 店里看订单详情；运营 `/ops/terminal-payments` 只读 | 店里在原终端退，`StoreTerminalRefundServiceImpl.returnException` |
| 4 | `ord_payment_resolution` | 线上补单或轮询时发现关单后到账、已付后又一笔、回执核对不过 | `PaymentLifecycleServiceImpl.requireConfirmed`（113、117、122 行）、`OrderServiceImpl:2674` | 运营 `/ops/order-payment-resolutions`；买家订单详情只看到「要人工处理」 | 运营退，`PaymentResolutionOpsServiceImpl.refund`，退款号 `PR…`。只有关单后到账能退 |
| 5 | near-pay `acq_exception` | 付款没被支付单采纳：支付单关了才付成、同一支付单付了两次、金额或币种不符 | `NP/core/PaymentAdoption.java:48-60` | 运营端支付中心 `/payment-exceptions` | near-pay 退回或忽略；后两种只能忽略（`NP/core/RefundCommands.java:133-143`） |

第 3 处的原因共十种，写在 `T/service/StoreTerminalPaymentService.java:88`。其中取消后到、付清后又到两种，钱已经挂进 `ord_payment`，同时标了 `LATE` 或 `DUPLICATE`，所以在第 1、2 处与第 3 处各有一份；其余几种只在尝试表上，`ord_payment` 里没有。

各表的建表来源：

| 表 | 迁移 | 在目标 DDL 里吗 |
|---|---|---|
| `ord_payment`、`ord_terminal_payment`、`ord_terminal_refund`、`ord_refund_obligation` | 交易库模块迁移 | 在 |
| `ord_payment_resolution` | 只有旧主库 V412、V646；交易库模块迁移里没有 | 不在 |

`ord_payment_resolution` 的 Mapper 已改走交易库。只靠模块迁移建出来的交易库没有这张表，补单时记异常会报错。`docs/technical/design/数据库设计/04-全库表清单.tsv:1015` 登记现场 `n_trade_full` 有它，说明是手工补的（推断）。

### 2.2 线索复核

| 线索 | 结论 |
|---|---|
| 柜台的异常收款由 `AbnormalPaymentService` 列 `ord_terminal_payment` 的 `EXCEPTION` | **不准**。它列的是 `ord_payment` 上的重复与多收，并且特意排除终端单（`OfflinePaymentMapper:30-34`） |
| 线上记在 `ord_payment_resolution` | **只对一半**。推送来的关单后到账记在 `ord_payment`，补单和轮询发现的才记这张表 |
| 只有两处 | **不准**，见上表 |
| 运营端只有支付侧那种有页面 | **不准**。`ord_payment_resolution` 在本仓库有页面（`ops-web/app/payment-center/order-payment-resolutions.tsx`）；重复付款与终端异常在 near-pay 运营端有页面（`ops-web/lib/duplicate-payment/http.ts`）；反而 `/ops/payments/exceptions` 三个接口没有页面，已登记为孤儿（`ops-web/known-orphan-endpoints.txt:87-89`） |

### 2.3 这样分开造成的问题

1. **关单后到账的钱会永远退不出去。** 自动退每次都用同一个退款号（`LateCollectionReturnJob:81-83`）。同仓库 `AbnormalPaymentServiceImpl` 的注释写明「失败是终局，拿原号再发只会一直回这笔失败的」。所以退失败一次后，每 5 分钟都是白试，只留一行日志「待人工」，而第 1 处的列表又不含 `LATE`，人看不到。
2. **线上同一笔可能记两份、退两次。** 补单路发现关单后到账会记第 4 处；同一张支付单的推送到达时又记第 2 处。两边退款号不同，互相不查。支付侧按可退额会挡住第二次（推断，没有实测）。
3. **已付后又到一笔线上款，推送路直接丢掉。** `GW/paybridge/impl/OrderPaymentResultServiceImpl.java:205-211` 只看订单是已付就回「重复」，不比对支付单号，也不留记录；只有餐饮当面收齐那种例外。同一订单会不会有两张支付单都付成，没有核实。
4. **线上核对不过、已付后又一笔只能看不能退**（`PaymentResolutionOpsServiceImpl.eligible`）。
5. **核对不过、原单已另开新单的刷卡款不在收款记录里**，收款汇总（`MoneySummaryMapper`）少这笔钱。
6. **「多收了多少」每次现算**。`RETURN_DUE`（`OfflinePaymentMapper:22`）按收款先后累加，在三条查询里展开；其他查询各自写 `NOT IN ('DUPLICATE','LATE')` 或 `exception_reason IS NULL`。

### 2.4 与支付侧怎么分

边界是**支付单有没有采纳这笔付款**：

- 没采纳（第 5 处）：near-pay 只登记异常，不推成功结果。订单侧看不到这笔钱，由支付侧处置。
- 采纳了，订单用不上（第 1–4 处）：支付侧看来是一笔正常收款，只有业务侧知道订单已关或已付清，由交易库处置。

near-pay 的代码里这两条路互斥（`PaymentAdoption` 的 `unadopted` 与 `adopted`），所以两边不会记同一笔。这也合用户定的口径：账务结算库只管收款，业务结算留业务库。**支付侧的异常不进交易库的收款与退款记录**，交易侧的异常也不写进支付库。

nearpay 发来的多收通知另存一张表 `ord_payment_exception_notice`，只供订单上显示，不参与任何金额计算，处理仍在支付侧（用户 2026-12-23 同意，[TDD-多收付款通知接收](TDD-多收付款通知接收.md)）。

### 2.5 方案取舍

| 方案 | 做法 | 好处 | 代价 |
|---|---|---|---|
| **甲（推荐）** | 异常都记在 `ord_payment`，加一列 `exception_amount`；处置用现有 `ord_refund_obligation`；`ord_payment_resolution` 并入后删除 | 不建表。钱只记一次，汇总自然对得上。状态、重试、换退款号、失败原因这套机制已在订单退款上用着 | 核对不过的刷卡款要补进 `ord_payment`，所有「订单实收」的查询要先改成扣掉异常金额 |
| 乙 | 新建异常收款表，或把 `ord_payment_resolution` 改造成统一处置表 | 一张表看全，查询最简单 | 同一笔钱在 `ord_payment` 和处置表各有一份，要一直对齐；重试机制再写一遍 |
| 丙 | 不动存储，只做一个合并查询接口 | 最快，没有迁移 | 五套状态、四种退款号、两次退的风险都还在，§2.3 只解决「看不到」 |

用户 2026-12-22 定用甲。理由有三条。业务上，异常收款就是一笔收款加一次退回，两样都已有表，不是第三种东西。美业刚做的异常待办也是[从现有状态查出来、不另建表](TDD-美业收退款异常待办.md)。旧表对照表里本来就定了 `ord_payment_resolution` 并入 `ord_payment`（`零售域-旧表新表对照.md:187`）。

### 2.6 目标形态

![异常收款：四个来源落成同一种记录，走已有的三条退款能力](diagrams/收款统一-异常收款落点.svg)

**一笔异常收款** = `ord_payment` 上 `exception_reason` 不为空的一行，业务键是支付单号。

| 列 | 说明 |
|---|---|
| `exception_reason`（已有，加一个取值） | `LATE` 关单后到账；`DUPLICATE` 付清后又到；`AMOUNT_MISMATCH` 多收；`UNVERIFIED` 核对不过（新增） |
| `exception_amount`（新增，`bigint NOT NULL DEFAULT 0`） | 不属于订单的金额，分。多收只算超出部分，其余为整笔。标异常时算好写入，以后不变 |

约定：`0 ≤ exception_amount ≤ 收款金额`；两列要么都有，要么都没有。**订单实收 = 收款金额 − `exception_amount`**，只有这一个写法，做成一个 SQL 常量。

原来各处的原因对过来：

| 原来 | 记成 |
|---|---|
| 尝试表 `LATE_PAYMENT`；`ord_payment_resolution` 的 `LATE_PAYMENT` | `LATE` |
| 尝试表 `OVERPAID`、`DUPLICATE_AFTER_REORDER`；`ord_payment_resolution` 的 `DUPLICATE_PAYMENT` | `DUPLICATE` |
| 尝试表 `STORE_`、`CURRENCY_`、`BIZ_NO_`、`AMOUNT_`、`PAY_ORDER_`、`TERMINAL_MISMATCH`，`ATTACH_REJECTED`；`ord_payment_resolution` 的 `RECEIPT_MISMATCH` | `UNVERIFIED` |

这里有两处同名不同义，实现时别按字面对：尝试表的 `OVERPAID` 是付清后又到，不是多收；尝试表的 `AMOUNT_MISMATCH` 是实收与发起金额不同，而收款表的 `AMOUNT_MISMATCH` 是多收。细的原因码留在尝试表 `fail_code`，线上的写进收款行 `note`。

**处置** = `ord_refund_obligation` 的一行：

| 列 | 填什么 |
|---|---|
| `execution_no` | 前缀 `ARX`，与订单退款的 `SRX`、售后的 `RF-` 分开。现有查询都带前缀条件，不会混进订单的退款进度 |
| `kind` | 沿用 `CARD`（原终端）、`COLLECT`（原路，含线上） |
| `source_no` | 收款记录号 |
| `amount_minor` | 等于 `exception_amount` |
| `payload_json` | 支付单号，格式同 `SRX` |
| `authority_proof`、`error_code`、`attempt_count`、`next_attempt_at` | 同 `SRX` |

![异常收款的处置状态：由收款记录与退回义务推出来，不另存](diagrams/收款统一-异常处置状态.svg)

规则：

1. **标异常与写收款行同一个事务。** `LATE` 同时写退回义务，由现有的到期回查（`StoreOrderRefundServiceImpl.reconcile`）执行，`LateCollectionReturnJob` 停用。
2. **失败后再退要换退款号**，一次失败一条新义务。自动退失败满 3 次就停，留在列表里等人。
3. **首次退款号沿用旧算法**：`LATE` 用 `LTR…`，重复与多收用 `ABR…`（次数接着 `offline_history` 里已有的失败次数算）。换版那一刻在途的退款，重发时还是同一个号，不会退两次。
4. **退成**：写负数收款行（`note=RETURN`），义务完结，刷卡的尝试改 `RETURNED`，三件同一事务。订单的已退金额与状态不变，这与现在一样。
5. **核对不过的先查重**。写之前按支付单号查 `ord_payment`，已在别的订单正常入账的，只标尝试，不再写行，否则会把正常的钱退掉。
6. **线上核对不过只认回执本身不对**（金额、币种、下单人、订单号）。调用方传的渠道或交易号对不上只记日志，那不是钱的问题。
7. **已付后又到一笔线上款**：推送到达时比对支付单号，与已入账的不同就回查，确认后记 `DUPLICATE`。
8. **不退**：运营可以标，要写原因，义务记 `ABANDONED`。取值在列注释里已有，代码还没用。
9. **刷卡的退回只能在原终端做**，near-pay 不接受终端单走普通退款（`OfflinePaymentMapper` 338 行注释）。运营看得到，不能代退。

**谁能看、谁能退**

| 谁 | 看 | 退 | 权限码 |
|---|---|---|---|
| 店里 | 本店的。线上合并付款涉及几家店时不给看，只留运营处理，避免看到别家的金额 | 重复、多收、核对不过 | `mch:pay:refund`；刷卡沿用店长授权 |
| 运营 | 数据域内的；合并付款要能看到全部门店才给看，沿用现有规则（`PaymentResolutionOpsServiceImpl.visibleParents`） | 除刷卡外都能，另有「不退」 | 看 `pay:order:view`，退与不退 `pay:order:compensate` |
| 买家 | 订单详情现有的 `paymentResolution` 字段，形状不变 | 不能 | — |

不走审批：这是把多收的钱还给顾客，现在两个退回入口也都不走。用户若要审批，走独立的审核与工单服务，业务库不建审批表。

---

## 第三章 改动清单

### 3.1 接口

| 现在 | 目标 | 说明 |
|---|---|---|
| `GET /biz/store-orders/abnormal-payments` | `GET /biz/store-order/abnormal-payment/list` | 目标名已在[改名对照](零售-接口改名对照.tsv) 426 行定了。返回加 `status`、`failReason`、`refundBy`（`STORE`、`TERMINAL`、`OPS`） |
| `POST /biz/store-orders/abnormal-payments/return` | `POST /biz/store-order/abnormal-payment/return` | 同上 427 行 |
| `POST /biz/store-order/terminal-payment/return` | 不变 | 刷卡在原终端退，Pocket 在用。服务端内部改成也写退回义务 |
| `GET /ops/abnormal-payments` | `GET /ops/abnormal-payment/list` | 含四个来源。筛选用 `status`、`source`、`reason` |
| `POST /ops/abnormal-payments/return` | `POST /ops/abnormal-payment/return` | 线上的也走它 |
| 无 | `POST /ops/abnormal-payment/abandon` | 请求体 `payOrderNo`、`reason`。动词 `abandon` 要先登记进 `scripts/url_naming.py` 的 `VERBS` |
| `GET /ops/terminal-payments` | 删 | 并入 `list`。它不按数据域过滤，见 §3.4 |
| `GET /ops/order-payment-resolutions`、`POST …/{payNo}/{paymentNo}/refund` | 删 | 并入上面 |
| `/ops/payments/exceptions` 三个 | 删 | 下游已下线的孤儿，随旧支付转发一起删 |

旧路径先保留为别名，等各端都换完再删。`limit` 与返回里已有的字段不动。

### 3.2 迁移（只写要做什么，不在本篇建文件）

都在交易库 `backend/shop-core/src/main/resources/db/n_trade/`，编号实现时再取。`n_trade_full` 改结构要先列审查单、独立审查、用户批准（[正式数据库清单](reference/正式数据库清单.md)）。

| 顺序 | 做什么 | 回退 |
|---|---|---|
| M1 | `ord_payment` 加 `exception_amount`；改 `exception_reason`、`status` 两列注释；加索引 `(tenant_no, exception_reason, id)`。回填：`LATE`、`DUPLICATE` 填整笔，`AMOUNT_MISMATCH` 按 `RETURN_DUE` 同一算法填 | 旧代码不认识新列，留着无害 |
| M2 | `ord_refund_obligation.kind`、`execution_no` 注释补 `ARX` | 只是注释 |
| M3 | 没进收款记录的异常刷卡款补写 `ord_payment` 行，原因按 §2.6 对照表；已退回的一并补负数行 | 按记录号删掉补写的行 |
| M4 | `ord_payment_resolution` 里没有对应收款行的，补写 `ord_payment` | 同上；原表还在 |
| M5 | 删 `ord_payment_resolution`，要等 §3.3 第 9 步稳定后 | 先备份；备份确认有数据行再删 |

M1 新列直接用 `_amount` 后缀。原有的 `amount_minor` 改名归 T7.3，不在这里做。目标 DDL 的 `rules.json` 要加上新列，由库表那条线改。

三张旧表不在交易库里，交易库不用删。旧主库已作废、只当只读来源，也不写删表迁移。

### 3.3 步骤

每步可以单独合入。先等 `retail-c4-cancel-pay` 与 `retail-c4-stock-restore` 合入再开工，它们同在结算服务一带。

| 步 | 内容 | 任务 | 风险 | 回退 |
|---|---|---|---|---|
| 0 | 在现场跑 §4 的核对，按结果定 M3、M4 要不要写 | G31、G32 | 无，只读 | — |
| 1（已实现，`c0e8c0c43`） | **先堵缺口**：自动退失败后换退款号重试，满 3 次停（**暂定值**，§6 第 4 项）；失败次数照 `ABR…` 的写法记在 `offline_history`；停下来的 `LATE`（含线上）进现有两个列表 | G32 | 低。换号前必须确认上一笔是明确失败，处理中的不能换 | 退代码 |
| 2（已实现，`d25110c5c`） | 建 `OrderPaymentCodes`，字面量全部换成常量；`CashShiftCodes.Payment` 改成引用它 | G31 | 低，SQL 文本不变 | 退代码 |
| 3（已实现，`cad4acec5`） | 三个传值类去掉 `@TableName` 与 `BaseEntity`，改名为 `OfflineReceipt`、`OfflineReceiptEvent`、`StoreCollection`；翻译挪到 Java；测试夹具删旧表；两份登记表删行（`known-legacy-table-names.txt` 三行、`known-bridge-persistence-refs.txt` 一行） | G31 | 中。线下记账列表的查询条件现在作用在翻译后的列上（`OfflineRecordServiceImpl:177,246`），要一起改成原列与原值 | 退代码 |
| 4 | 退现金收成一条，`REVERSED` 不再写入 | T8.6 | 中。整笔退会查发票，收口时要留住 | 退代码；历史行两种都认 |
| 5 | M1；标异常时写 `exception_amount`；所有「订单实收」改用同一个 SQL 常量，`RETURN_DUE` 删掉 | G32 | **高**，影响付清判断、可退额、汇总。改前改后对同一批数据各算一次，必须一致 | 退代码，列留着 |
| 6 | M2；退回改写退回义务；`LateCollectionReturnJob` 停用 | G32 | **高**，动的是退款。退款号按 §2.6 第 3 条接上 | 先停任务，确认没有处理中的退回义务，再退代码 |
| 7 | M3；所有异常刷卡款都入收款记录 | G32 | 中。必须在第 5 步之后，否则会被算成订单实收，没付的单会被判成付清 | 退代码并删补写的行 |
| 8 | M4；线上改写 `ord_payment`；补推送路「已付后又一笔」；买家字段改从 `ord_payment` 推；旧表停写 | G32 | 中。旧表里 `REFUNDING` 的先在旧路退完，不搬 | 退代码，旧表还在 |
| 9 | 新接口、权限码、运营页面、Pocket 列表；旧路径转别名 | G32 | 低 | 端上切回旧路径 |
| 10 | M5；删 `ord_payment_resolution` 的实体、Mapper、两个服务与控制器，及孤儿接口 | G32 | 低，前提是第 8 步稳定 | 从备份恢复 |

第 1–3 步互不依赖。第 5 → 6 → 7 → 8 必须按顺序。

### 3.4 权限

- **不新增权限码**，用 `pay:order:compensate` 与 `mch:pay:refund`。
- 线上那张现在用 `pay:order:manage` 退。换码前要核角色：只有 `manage` 没有 `compensate` 的角色会失去这个按钮。V686（`APP/main/resources/db/migration/V686__pay_ops_action_points.sql:96-97`）只把 `compensate` 给了超级管理员，后来有没有再授给别的角色没核。
- `GET /ops/terminal-payments` 的查询不按数据域过滤，并入后改为按数据域。运营里只管部分商户的人，看到的会变少。
- 换路径要同步网关权限表，不改业务注解以外的代码。

### 3.5 约束测试

| 测试 | 守什么 |
|---|---|
| 扩 `LegacyTradeStorageSwitchTest`（已建） | 旧表名也不许出现在 `@TableName`；第 10 步后把 `ord_payment_resolution` 加进去 |
| 新 `OrderPaymentWriteGateTest`，写法照 `StoreOrderWriteGateTest` | 只有 `OfflinePaymentMapper` 与班次盖章能写 `ord_payment`；`PaymentPortImpl` 在 T8.7 定去留前列为例外 |
| 新 `OrderPaymentCodesGateTest`（已建） | 注解 SQL 与服务里不出现 `ord_payment` 状态、来源、用途、异常原因的字面量；SQL 里不出现线下记账的对外取值 |
| 同上 | 「订单实收」只有一个写法：除那个常量外，不许再有 `exception_reason` 参与金额计算 |

业务测试至少要有：

- 关单后到账，第一次退失败、第二次换号退成；失败满 3 次后停下，并出现在列表里。
- 退款结果推送先到、接口应答后到，只写一行负数。
- 换版时在途的 `LTR…`、`ABR…` 重发，退款号不变。
- 核对不过的刷卡款入账后，订单仍是待付，可退额不变，汇总多出这一笔。
- 同一支付单补单路与推送路都到，只有一行。
- 合并付款涉及两家店时，单店账号看不到。

### 3.6 对端影响

| 端 | 要不要改 | 改什么 |
|---|---|---|
| Pocket | 不改也能用，建议补 | 刷卡异常走 `/biz/store-order/terminal-payment/return`（`android/core/n5pos/…/ShopTerminalPayments.kt:26`），不变。线下记账的状态词不变。收款码重复、多收现在没有页面，建议补「异常收款」列表 |
| 买家 H5 | 不改 | `c-app/src/pages/order/index.vue`、`pay/index.vue`、`orders/index.vue` 用 `paymentResolution` 挡重复支付，字段与取值不变。行为有一处变化：推送路发现的关单后到账，以前买家看不到，以后也会显示「要人工处理」 |
| `checkout-h5` | 不改 | 没有用到这些字段 |
| 本仓库运营端 | 删一块 | 支付中心异常页底部的订单异常表（`exceptions-tab.tsx` 引 `order-payment-resolutions.tsx`）。页面有变动，要重跑界面清单 |
| near-pay 运营端 | 改 | 「重复付款」页改名「异常收款」，合进终端与线上，加「退回失败」筛选与「不退」；换新路径。支付侧「支付异常」页不动 |

### 3.7 第 1–3 步实现后的样子

**第 1 步**

- 换号只认 near-pay 明确回「失败」。处理中、结果不明、调用抛异常都不记失败，下一轮拿原号再问，所以不会换号后退两次。
- 第一次的退款号与以前相同（`LTR…`，不带次数），换版时在途的退款接得上；第 n 次失败后才换新号。
- near-pay 判失败的退款，渠道后来确认已退时会改回成功（near-pay `a4b5fc52`）。所以换号前先把失败过的号逐个再问一遍，都仍是失败才发新号；有一笔已退成就记那一笔。问不到、或回处理中，都不发新号。自动退与人工退前缀不同，按失败记录里的操作员分辨那次用的是哪个号（`AbnormalReturns`）。
- 同一个成功由 `REFUND_SUCCEEDED` 推送先到时，也按退款单号记一次，收款码与线上付款都认。已由另一个号退回过的，不记第二行，在原付款行的 `offline_history` 留一条 `RETURN_LATE_SUCCEEDED` 并打错误日志，等人核对。
- 停下来的晚到款进现有两个异常收款列表，由人点退回。接口形状不变，**`reason` 多一个取值 `LATE`**，near-pay 运营端与 Pocket 要认它。
- 线上合并付款涉及几家店时，提前按 §2.6「谁能看」落地：单店不给看；运营看得到全部门店才给看。
- **还留一个缺口**：支付服务一直抛异常、不回「失败」时，晚到款不计次、不进列表，只有日志。异常分不清钱退没退，不能当失败换号；第 6 步改用退款义务后，义务本身看得到，这个缺口才补上。

**第 2 步**

- `OrderPaymentCodes` 比 §1.5 多一组 `Sql`：同样的取值带好引号，给注解 SQL 拼接用。
- 现金的 `method` 取值不在五组里，仍在 `CashShiftCodes.Payment.CASH`。

**第 3 步**

- 翻译在 `T/payment/OfflineReceiptCodes.java`。`OfflineReceipt` 的 `method`、`status` 是对外取值，SQL 只碰 `storedMethod`、`storedStatus`，换算在这两对方法里，调用方不用记得去调。
- 列表与汇总的条件写在 `ord_payment` 的原列与原值上。原来只有「只看现金」一种走原列，现在各种组合都走同一条查询，`listRaw` 删掉。
- `offline_history` 的 JSON 字段一个没动，旧留痕照样读得出。
- 测试建表里的三张旧表由旧主库迁移链生成，不加删表迁移就没法从生成结果里去掉，所以在 `schema-test-extra.sql` 末尾删表。测试库里已没有这三张表，`schema-test.sql` 里仍能搜到。
- 按旧主库迁移统计的表血缘、数据域登记（`scripts/lib/schema-lineage.mjs`、`data-scope-coverage.test.ts`）没动，那里说的是迁移，不是代码。

---

## 第四章 存量数据核对（只读，本篇没有执行）

在 `n_trade_full` 上跑，只用只读账号。旧三张表的核对在旧主库跑，那里只读。

**A 旧表有没有交易库里没有的钱**

```sql
-- 先看表在哪个库
SELECT table_schema, table_name FROM information_schema.tables
WHERE table_name IN ('ord_offline_record','ord_offline_record_event','ord_store_collection','ord_payment_resolution','ord_payment');

-- 旧主库：各状态、最早最晚、金额
SELECT status, currency, COUNT(*) AS cnt, SUM(amount_minor) AS total, MIN(created_at) AS first_at, MAX(created_at) AS last_at
FROM ord_offline_record WHERE deleted=0 GROUP BY status, currency;
SELECT currency, COUNT(*) AS cnt, SUM(paid_minor) AS total, MIN(created_at) AS first_at, MAX(created_at) AS last_at
FROM ord_store_collection WHERE deleted=0 GROUP BY currency;
```

同一实例上能看到两个库时，把 `<旧主库>` 换成实际库名再比：

```sql
SELECT o.record_no, o.status, o.amount_minor, o.created_at
FROM `<旧主库>`.ord_offline_record o
LEFT JOIN n_trade_full.ord_payment p ON p.tenant_no=o.tenant_no AND p.record_no=o.record_no
WHERE o.deleted=0 AND p.id IS NULL;

SELECT c.pay_order_no, c.sub_order_no, c.paid_minor, c.created_at
FROM `<旧主库>`.ord_store_collection c
LEFT JOIN n_trade_full.ord_payment p ON p.tenant_no=c.tenant_no AND p.pay_order_no=c.pay_order_no
WHERE c.deleted=0 AND p.id IS NULL;
```

| 结果 | 怎么办 |
|---|---|
| 旧表不存在或为空 | 按 §3.3 第 3 步直接做 |
| 有数据，最晚时间早于切换 | 不迁移，按用户 2026-12-03「旧库交易数据不迁移」。把条数与金额记进交接 |
| 有切换之后的数据 | 停下。说明还有代码在写旧表，与 §1.1 矛盾，先查是哪个版本的包 |

**B `ord_payment` 的取值**

```sql
SELECT source, purpose, status, note, exception_reason, COUNT(*) AS cnt, SUM(amount_minor) AS total
FROM ord_payment WHERE deleted=0
GROUP BY source, purpose, status, note, exception_reason ORDER BY 1,2,3;

-- 冲正了却没有负数行，或负数行指不到原行
SELECT p.record_no, p.store_order_no, p.amount_minor FROM ord_payment p
WHERE p.deleted=0 AND p.status='REVERSED'
  AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no=p.tenant_no AND r.corrects_record_no=p.record_no AND r.amount_minor<0);
SELECT r.record_no, r.store_order_no, r.amount_minor FROM ord_payment r
LEFT JOIN ord_payment p ON p.tenant_no=r.tenant_no AND p.record_no=r.corrects_record_no
WHERE r.deleted=0 AND r.amount_minor<0 AND p.id IS NULL;
```

| 结果 | 怎么办 |
|---|---|
| 状态只有 `CONFIRMED`、`CANCELLED`、`REVERSED` | 常量照 §1.5 定 |
| 出现 `PENDING`、`FAILED`、`UNKNOWN` | 查写入来源。是外部脚本写的就列出来给用户定，不要直接改 |
| `REVERSED` 没有负数行 | 可能来自 `PaymentPortImpl`，或班次现金会算错。逐笔核，交 T8.6 |

**C 异常收款各有多少**

```sql
-- 收款记录上的：待退回与已退回
SELECT p.source, p.exception_reason, IF(r.id IS NULL,'未退','已退') AS done, COUNT(*) AS cnt, SUM(p.amount_minor) AS total, MIN(p.created_at) AS first_at
FROM ord_payment p
LEFT JOIN ord_payment r ON r.tenant_no=p.tenant_no AND r.corrects_record_no=p.record_no AND r.purpose='REFUND' AND r.note='RETURN' AND r.deleted=0
WHERE p.deleted=0 AND p.purpose='PAY' AND p.exception_reason IS NOT NULL
GROUP BY 1,2,3;

-- 关单后到账、超过一小时还没退：就是 §2.3 第 1 条卡住的
SELECT p.pay_order_no, p.store_order_no, p.source, p.amount_minor, p.currency, p.created_at FROM ord_payment p
WHERE p.deleted=0 AND p.purpose='PAY' AND p.exception_reason='LATE' AND p.created_at < NOW() - INTERVAL 1 HOUR
  AND NOT EXISTS (SELECT 1 FROM ord_payment r WHERE r.tenant_no=p.tenant_no AND r.corrects_record_no=p.record_no AND r.purpose='REFUND' AND r.deleted=0);

-- 刷卡的：有没有进收款记录
SELECT t.status, t.fail_code, IF(p.id IS NULL,'不在收款记录','在') AS in_ledger, COUNT(*) AS cnt, SUM(t.paid_minor) AS total
FROM ord_terminal_payment t
LEFT JOIN ord_payment p ON p.tenant_no=t.tenant_no AND p.pay_order_no=t.pay_order_no AND p.purpose='PAY' AND p.deleted=0
WHERE t.deleted=0 AND t.status IN ('EXCEPTION','RETURNED') GROUP BY 1,2,3;

-- 线上那张
SELECT reason, status, COUNT(*) AS cnt, SUM(amount_minor) AS total FROM ord_payment_resolution WHERE deleted=0 GROUP BY 1,2;

-- 同一笔两边都记
SELECT x.pay_no, x.payment_no, x.reason, x.status, x.refund_no, p.record_no, p.exception_reason, r.request_key AS returned_no
FROM ord_payment_resolution x
JOIN ord_payment p ON p.tenant_no=x.tenant_no AND p.pay_order_no=x.origin_out_trade_no AND p.purpose='PAY' AND p.deleted=0
LEFT JOIN ord_payment r ON r.tenant_no=p.tenant_no AND r.corrects_record_no=p.record_no AND r.purpose='REFUND' AND r.deleted=0
WHERE x.deleted=0;
```

| 结果 | 怎么办 |
|---|---|
| 有卡住的关单后到账 | 先到 near-pay 查这笔退款的真实状态。确认失败才换号重退，由第 1 步的代码做；急的由运营在支付侧退 |
| 刷卡的「不在收款记录」有数据 | 写 M3 |
| 刷卡的都在或没有 | M3 不写，代码照改 |
| `ord_payment_resolution` 不存在 | 现场补单记异常会报错。第 8 步提前，不要再补建这张表 |
| 有 `MANUAL_REQUIRED` | 写 M4 |
| 有 `REFUNDING` | 在旧路退完再做第 8 步 |
| 两边都记，且两边都退了 | 拿两个退款号到 near-pay 核有没有真退两次。真退了两次的列单给用户，不自动追 |
| 两边都记，只有一边退了 | 以 `ord_payment` 为准，M4 跳过这笔 |

条数为零不改变方案，只影响 M3、M4 要不要写。

---

## 第五章 没核到的

- 没有连库，现场有没有这些数据、旧表在哪个库都不知道。
- 同一张线上订单会不会有两张支付单都付成，没有核实。规则 7 按会发生来设计。
- 两边都退时，near-pay 会不会拒掉第二笔，是按它有可退额控制推断的，没有实测。
- 没有逐个核运营角色现在有没有 `pay:order:compensate`。
- `PENDING`、`FAILED`、`UNKNOWN` 三个状态没找到写入点，但外部脚本写不写没法从代码看出来。

---

## 第六章 需要用户定的

| # | 事项 | 建议 | 不这样会怎样 |
|---|---|---|---|
| 1 | 异常收款放哪（**已定，2026-12-22**） | 方案甲：记在 `ord_payment`，用退款义务处置，不建表 | 选乙要长期对两份账；选丙退两次的风险还在 |
| 2 | 运营处理异常收款的页面放哪边 | near-pay 运营端，照 12-17「本仓库运营端不再做支付类页面」，本仓库那块删掉 | 两边各一半，就是现在的样子 |
| 3 | 运营退回用哪个权限码 | 统一 `pay:order:compensate` | 用 `pay:order:manage` 则能退钱的人更多 |
| 4 | 自动退失败几次转人工（**先按 3 次实现，暂定值**，改 `OfflinePaymentMapper.LATE_AUTO_RETURN_LIMIT` 一处） | 3 次 | 次数越多顾客等得越久 |
| 5 | 线上的重复款、核对不过的款能不能退 | 能，由运营退 | 保持只能看，钱要去支付侧另找办法退 |
| 6 | 要不要「不退」 | 要，只给运营，必须写原因 | 已经当面还给顾客的，会一直挂在待办里 |
| 7 | 刷卡异常运营能不能代退 | 不能，只能看，由店里在原终端退 | 能代退要先改 near-pay |
| 8 | 店里能不能退「核对不过」的刷卡款 | 能，现在就能，保持 | 改成只许运营退，但运营又操作不了原终端 |
| 9 | 旧主库三张旧表里若有数据 | 不迁移，沿用 12-03 的决定 | 迁移要逐笔判断重复 |

第 1 项已定，第 5 步以后的方向不再变。其余八项还没定：第 4 项影响第 1、6 步的重试次数，第 5、6 项影响第 8、9 步，第 2、3、7、8 项影响第 9 步，第 9 项只在旧表有数据时才用得上。
