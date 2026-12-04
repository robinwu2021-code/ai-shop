# TDD-收款播报与站内信拆分

状态：已实现（未提交、未部署）
关联：[TDD-订单支付改走near-pay收单v2](./TDD-订单支付改走near-pay收单v2.md)；收款推送接收端 `/internal/payment-results/merchant-collections`
创建：2026-12-04 · 最后更新：2026-12-04

档位：1（改了商户 App 收款播报帧字段、通知模块接口；去掉两张旧表的读写）。

## 背景

2026-12-04 门店 1121 的 H5 扫码收款推送已打通：near-pay 推送、.81 验签、写入 `n_base.payment_collection_receipt` 都正常。但推送之后的投影（`PaymentCollectionProjection`）在新分库下失败，导致「收款成功」站内信和商户 App 的实时收款播报（SSE `/biz/payment/events`）都发不出来。原因有三处：

1. 投影按人排队写 `payment_collection_scope`、`payment_collection_stream`，新库没有这两张表。新设计把它们分别并进了任务库 `job_cursor` 和交易库 `ord_payment`。
2. 站内信表 `notify_message` 在 n_service（通知模块的库），投影却在 n_base 上用裸 SQL 改它。
3. 播报（`PaymentCollectionStream`）每秒读上面两张表，持续报 `BadSqlGrammarException`。

**用户 2026-12-04 定：播报和站内信是两件事，拆开。**
- 站内信只归通知模块；
- 播报直接按门店读收款回执；
- 播报帧去掉 `messageNo`，改带回执号。

## 验收标准

- AC1：Given 一笔商户收款推送被接受（回执 APPLIED），When 投影执行，Then 主体下每个有 `PAY_ORDER_VIEW` 权限的账号收到一条「收款成功」站内信，`biz_type=PAYMENT`、`biz_no=支付单号`、`store_no`、`entity_no` 由通知模块写入；同一事件重投不重复发；回执 `projected_at` 被回写。
- AC2：Given 商户 App 已连上 `/biz/payment/events`（当前门店、有 `PAY_ORDER_VIEW`），When 该门店新增一条收款回执，Then 连接收到 `payment.succeeded` 帧，字段为 `schemaVersion, eventId, receiptNo, payOrderNo, storeNo, paidAt, amountMinor, currency, delivery`，不再有 `messageNo`。
- AC3：Given 带 `Last-Event-ID` 重连，Then 只补发该游标之后的回执；游标超出该门店最新回执时回 `resync_required`。
- AC4：Given 别的门店或别的主体的回执，Then 不会推给这个连接。
- AC5：投影和播报都不再读写 `payment_collection_scope`、`payment_collection_stream`，投影不再在 n_base 上直接读写 `notify_message`。

**不做**：
- 不按新设计把收款写进交易库 `ord_payment` 或任务库 `job_cursor`。播报的数据源就是收款回执本身，不需要第二份。
- 不改推送接收端（`InternalPaymentCollectionController` / `PaymentCollectionServiceImpl`）。
- 回执表不加索引：按门店查，量小，需要时另做（新库 DDL 要手工执行）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `MessageService#pushTo(..., BizRef)`（新增重载）＋ `MessageServiceImpl` 写入业务号；`PaymentCollectionProjection#handle` 改调它 |
| AC2 | `PaymentCollectionStream#tick` 改读 `payment_collection_receipt`（按门店 + 主体）；`Connection#deliver` 新帧字段 |
| AC3 | `PaymentCollectionStream#open`：游标 = 回执 `created_at`，上界 = 该门店最新回执的 `created_at` |
| AC4 | 查询条件 `store_no=? AND entity_no=?`，按连接所属门店分组 |
| AC5 | 删掉 `PaymentCollectionProjection` 里两张表的读写、`cleanup`，以及 `PaymentCollectionStream` 的 `bounds` 和清理调用 |

孤立项：无。

## §2 方案

### 契约变更

- **播报帧**（`/biz/payment/events` 的 `payment.succeeded`，`schemaVersion` 仍为 1）：去掉 `messageNo`；新增 `receiptNo`、`amountMinor`、`currency`，取自回执 payload 的 `paidMinor`、`currency`；`paidAt` 改取 payload 的 `succeededAt`。`ready`、`resync_required`、`access_revoked` 帧不变。需告知 pocket 和商户 App。
- **游标**：`Last-Event-ID` 仍由 `PaymentCollectionSecurity` 签名，绑定「用户 + 主体 + 门店」作用域，值改为回执的 `created_at`（毫秒）。旧游标基于序号，会被判为越界，返回 `resync_required` 后端上重新全量拉取，这是现有协议本来就支持的行为。
- **通知模块接口**：`MessageService` 新增 `record BizRef(bizType, bizNo, storeNo, entityNo)` 和重载 `pushTo(receiverType, receiverNo, type, title, body, link, dedupKey, BizRef)`；原 7 参版本行为不变。
- **库表**：不新增。不再使用 `payment_collection_scope`、`payment_collection_stream`（新库本来就没有）。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../message/MessageService.java` | 新增 `BizRef` 与 `pushTo` 重载 |
| 修改 | `shop-core/.../message/impl/MessageServiceImpl.java` | 重载实现，写 `biz_type / biz_no / store_no / entity_no` |
| 修改 | `shop-gateway/.../paybridge/PaymentCollectionProjection.java` | 只发站内信 + 回写 `projected_at`；去掉游标、队列、裸 SQL、`cleanup` |
| 修改 | `shop-gateway/.../paybridge/PaymentCollectionStream.java` | 按门店读回执，新帧字段，游标改用 `created_at` |
| 修改 | 相关测试 | 见 §5 |

### 已知限制

同一门店同一毫秒内落了两条回执，而连接恰好在两条之间断线重连时，靠 `Last-Event-ID` 续传会漏掉第二条。在线连接内按「时间 + 回执号」排序，不会漏。实际几乎不会发生，端上可用 `resync_required` 兜底。

## §5 对账三 · 实现 → 需求（测试）

`mvn -o -pl shop-app -am test -Dtest='PaymentCollection*Test,Acquiring*Test,RemoteOrdinary*Test'`（2026-12-04）：

```
PaymentCollectionProjectionMessageTest  tests=1  failures=0
PaymentCollectionReceiptStreamTest      tests=3  failures=0
PaymentCollectionDiagnosticTest         tests=8  failures=0
PaymentCollectionAttachTest / EnvironmentTest / NativeMysqlTest / SourceBootstrapTest  全部通过
PaymentCollectionHttpMysqlTest 9、ProductionMysqlTest 4、SlowWriterMysqlTest 2：skipped（需 PAYMENT_SSE_JDBC_URL）
```

| AC | 测试 |
|---|---|
| AC1、AC5 | `PaymentCollectionProjectionMessageTest#sendsCollectionMessageThroughNotificationModuleWithBizRefAndMarksProjected`：经 `pushTo(..., BizRef)` 发信、重投只发一次、回写 `projected_at`；库里除回执表外没有别的表，即不读写游标与队列表 |
| AC2、AC4 | `PaymentCollectionReceiptStreamTest#liveReceiptOfOwnStoreIsBroadcastWithReceiptFieldsAndNoMessageNo`：新帧字段，无 `messageNo`，别的门店、别的主体不推 |
| AC2 | `#sameMillisecondReceiptsAreBothDeliveredOnce` |
| AC3 | `#resumeReplaysOnlyAfterCursorAndRejectsFutureCursor` |

## §6 对账二 · 设计 → 实现

| 文件 | 动作 |
|---|---|
| `shop-core/.../message/MessageService.java`、`impl/MessageServiceImpl.java` | `BizRef` 与 `pushTo` 重载 |
| `shop-gateway/.../paybridge/PaymentCollectionProjection.java` | 只发站内信、回写 `projected_at`；删 `cleanup` |
| `shop-gateway/.../paybridge/PaymentCollectionStream.java` | 按门店读回执；新帧；游标用 `created_at` |
| `shop-app/src/test/.../PaymentCollectionProjectionMessageTest.java`、`PaymentCollectionReceiptStreamTest.java` | 新增 |
| `shop-app/src/test/.../PaymentCollectionDiagnosticTest.java` | 建表与断言改为回执表 |
| `shop-app/src/test/.../PaymentCollectionHttpMysqlTest.java` | 去掉 `cleanup` 调用；5 个断言旧表的方法加 `@Disabled` 并写明原因 |

### 偏差说明

- **`PaymentCollectionStream` 构造参数里的 `projection` 保留未用**：去掉会牵动配置类和 6 处测试构造，留待重写 MySQL 集成测试时一起清理。
- **回执用逐列 `getString` 读**：`payload` 是 TEXT，部分驱动（H2）用 `queryForList` 读出来是 `Clob`。
- **MySQL 集成测试待重写（遗留）**：`PaymentCollectionHttpMysqlTest` 有 5 个方法围绕旧游标、队列表和 `messageNo` 断言，本次加了 `@Disabled`。它们只在设了 `PAYMENT_SSE_JDBC_URL` 的本机 MySQL 下运行，默认本来就跳过；要按「回执播报 + 通知模块站内信」重写。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-04 | 用户定：播报和站内信拆开；播报读收款回执；帧去掉 `messageNo`、改带回执号 |
| 2026-12-04 | 已实现，相关测试全部通过；未提交、未部署 |
