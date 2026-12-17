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

### 2026-12-17 · Pocket O08 收款方式

1. 门店订单回执沿用现有 JSON，保存 NearPay 已确认的 paymentMethod 和 payChannel。既有商户收款回执直接读取相同字段，库表、支付流程和权限不变。
2. GET /biz/payment/events 的 payment.succeeded 在 schemaVersion 1 增加可选字符串 methodLabel。按已确认的工具代码映射展示名，只有渠道能唯一确定工具时才按渠道补充。禁止把扫码入口、发卡行或未知代码当工具。
3. 通知显示 methodLabel。按真机反馈，TW/TWD 的 speech.text 沿用「收到新台幣{amount}元。」，不含方式。未知方式省略字段。实时和回放用相同映射，回放仍不播。
4. 验收覆盖回执去重、信用卡、钱包、未知值和旧模板。P3 在扫码列表验证「收款成功 NT$1  信用卡」、语音「收到新台幣一元。」和订单自动刷新。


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

---

## 2026-12-05 增量 · 播报文案由服务端配置并随帧推送

档位：1（新增配置项 `shop.payment-collections.speech.*`；`payment.succeeded` 帧新增 `speech` 字段）。用户 2026-12-05 定：「语音文案是在服务端配置，播报的时候推送到 pocket」；暂时只支持台湾繁体中文，以后再加地区和语言。

### §0 验收与落点

| AC | 内容 | 落点 |
|---|---|---|
| S1 | Given 回执的市场与币种在配置里有一项（默认 TW/TWD），When 推 `payment.succeeded`，Then 帧带 `speech={text,locale,voice}`；默认 `text`=「收到新台幣{中文数字}元。」（100 分 → 一元，1250 分 → 十二點五元），`locale`=`zh-TW`，`voice`=`zh-TW-HsiaoChenNeural` | `PaymentCollectionSpeech`（新）、`PaymentCollectionStream.Connection#deliver` |
| S2 | Given 配置里没有该市场与币种，Then 帧不带 `speech`，其余字段不变 | 同上 |
| S3 | Given 部署改了配置的模板或音色，Then 帧里的文案跟着变，不用改 App | `PaymentCollectionProperties.Speech` |
| S4 | Pocket 只播帧里的 `speech`：没有 `speech` 不播；收款码页轮询不再触发播报（同一笔由 SSE 播一次）；本地 `payment-voice.json` 删除 | Pocket `PaymentEventsFeed`、`NearPayVoice`、`DeduplicatingNearPaySpeech`、`NearPayAndroidSpeech` |

### §1 契约

**帧**（`schemaVersion` 仍为 1，只加字段，旧客户端忽略）：

```json
{"schemaVersion":1,"eventId":"…","receiptNo":"PCR…","payOrderNo":"PO…","storeNo":"ST…","paidAt":0,
 "amountMinor":100,"currency":"TWD","delivery":"live",
 "speech":{"text":"收到新台幣一元。","locale":"zh-TW","voice":"zh-TW-HsiaoChenNeural"}}
```

**配置**（代码内默认即下面这一项；要改或加地区时在部署配置里整组覆盖 `entries`，properties 文件里中文用 `\uXXXX`）：

```properties
shop.payment-collections.speech.entries[0].market=TW
shop.payment-collections.speech.entries[0].currency=TWD
shop.payment-collections.speech.entries[0].currency-scale=2
shop.payment-collections.speech.entries[0].locale=zh-TW
shop.payment-collections.speech.entries[0].voice=zh-TW-HsiaoChenNeural
shop.payment-collections.speech.entries[0].template=收到新台幣{amount}元。
shop.payment-collections.speech.entries[0].amount-style=ZH_HANT_WORDS
```

`amount-style` 目前只有 `ZH_HANT_WORDS`（繁体中文数字，「萬」「點」）；模板必须含 `{amount}`。匹配键是回执 payload 的 `market` + `currency`。

### §2 计划

| 端 | 文件 | 改动 |
|---|---|---|
| ai-shop | `shop-gateway/.../paybridge/PaymentCollectionProperties.java` | 新增 `Speech`、`SpeechEntry`（默认 TW 一项，校验模板含 `{amount}`） |
| ai-shop | `shop-gateway/.../paybridge/PaymentCollectionSpeech.java`（新） | 按市场 + 币种取配置项，套模板，中文数字读法 |
| ai-shop | `shop-gateway/.../paybridge/PaymentCollectionStream.java` | 帧加 `speech`（有配置项时） |
| ai-shop | `shop-app/src/test/.../PaymentCollectionSpeechTest.java`（新）、`PaymentCollectionReceiptStreamTest.java` | S1–S3 |
| Pocket | `NearPaySpeech.kt`（`NearPayReceipt.speech`；去重只放行带文案的回执）、`PaymentEventsFeed.kt`、`NearPayVoice.kt`、`NearPayAndroidSpeech.kt`；删 `resources/payment-voice.json` | S4 |

### §5 验证入口

S1、S2、S3 → `PaymentCollectionSpeechTest`；S1 帧字段 → `PaymentCollectionReceiptStreamTest#liveReceiptOfOwnStoreIsBroadcastWithReceiptFieldsAndNoMessageNo`；S4 → Pocket `PaymentEventsFeedTest`（`liveFreshEventIsSpokenOnceAndReplayOnlyRefreshes`、`frameWithoutServerSpeechCarriesNoAnnouncement`）、`PaymentsTest#storeQrPollIsNotAnnouncedWithoutServerCopyAndSseFrameIsAnnouncedOnce`、`NearPayVoiceTest`。

结果（2026-12-05）：ai-shop `PaymentCollectionSpeechTest` tests=4、`PaymentCollectionReceiptStreamTest` tests=3，失败 0；Pocket `NearPayVoiceTest` 2、`PaymentEventsFeedTest` 6、`PaymentsTest` 9、`StoreOrdersTest` 6，失败 0；`:app:compileDebugKotlin` 通过。

### §6 实现对账

| §2 计划 | 实际 |
|---|---|
| `PaymentCollectionProperties` | 新增 `Speech`、`SpeechEntry`、`AmountStyle`，默认 TW 一项，`template` 校验含 `{amount}` |
| `PaymentCollectionSpeech`（新） | `forPayment(market, currency, paidMinor)`，中文数字读法从 Pocket 原 `NearPayVoice` 移植 |
| `PaymentCollectionStream` | 帧改用有序 Map 组装，配置命中时加 `speech` |
| 测试 | `PaymentCollectionSpeechTest`（新）；`PaymentCollectionReceiptStreamTest` 回执 payload 补 `market`，断言 `speech` |
| Pocket | 提交 `54d5acf7`：上表所列文件 + `PaymentsTest` |

**偏差说明**
- Pocket 不改 `RemotePayments.kt`：收款码页轮询照旧把回执交给播报层，由去重层丢弃没有文案的回执，效果相同、改动更小。
- 未部署：.81 需换上含本提交的包后，帧里才有 `speech`；在此之前新版 Pocket 收到的帧没有 `speech`，不会播报。


### 2026-12-17 · O08 实现与验收

| 需求 | 实现 | 验证 |
|---|---|---|
| 订单到账保留付款工具 | StoreCollectionReceiptsImpl 写入已确认的 paymentMethod、payChannel | StoreCollectionReceiptsTest 同一支付回执写入两次仍只投递一次 |
| 通知带付款工具，语音只播金额 | PaymentCollectionStream 添加 methodLabel，PaymentCollectionSpeech 继续使用原播报模板 | PaymentCollectionReceiptStreamTest、PaymentCollectionSpeechTest 验证信用卡、钱包、未知值及自定义模板 |
| P3 联调 | 81 的 ai-shop-v2-beauty 从 p3qa-1217-1541 切至 p3qa-method-1217-7535f853，保留旧包供回滚。无库表、代理或 Pocket 变更 | 58 项测试通过。readiness、health 均为 UP |

2026-12-17 16:14，Oscar Retail QA 1121，P3 2.2.24-qa-p3。固定码信用卡沙箱订单 #0221，支付单 PO261217001201，NT$1。通知在刷卡终端页显示「收款成功 NT$1」和「信用卡」。首版台湾语音为「信用卡收款，一元。」。现场确认听到后要求恢复原金额文案。16:14:49.897 收到实时帧，16:14:54.950 开播，16:14:57.935 播完。未真实扣款或开票。

「全部」显示 #0221，合计从 NT$7 到 NT$8。跨页返回后第一次选择「掃碼」仍显示 #0201，手动下拉后看到 #0221。该轮未验证停留在扫码页时的自动刷新。刷卡终端未绑定该店，不涉及刷卡交易。

**最终发布**  2026-12-17 16:18，81 切至 p3qa-method-1217-11977ac2。通知保留 methodLabel，语音模板和语音实现与首次发布前一致。58 项测试通过，健康检查通过。最终包 SHA-256 为 `11977ac2ca40ba69b99f1ec025b068f2637ca1c7d7b8189a82ad47b257e1230b`。回退至功能发布前使用原版本 p3qa-1217-1541。

**最终验收**  同店同机固定码信用卡沙箱订单 #0241，支付单 PO261217001202，NT$1。16:19:54.539 收到实时帧，通知「收款成功 NT$1」右侧显示「信用卡」。台湾语音命中缓存，16:19:54.622 至 16:19:57.191 完整播放一次，核听缓存为「收到新台幣一元」。全程停留在「掃碼」，订单自动置顶，合计从 NT$8 变为 NT$9，未真实扣款、未开票。
