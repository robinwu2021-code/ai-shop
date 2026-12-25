# P3 刷卡一期后续 · ai-shop 交接（2026-12-11）

依据：Pocket `p3-nfc` 工作树 `docs/台湾进件收款发票/04-执行计划/08-P3刷卡-ai-shop任务书.md`、`06-P3刷卡-三端契约.md`。
设计与测试对账：[TDD-门店销售单指定终端收款](TDD-门店销售单指定终端收款.md) §2.1、§5、§6。
交易库加列：[审查单-交易库-ord_terminal_payment-加列-2026-12-11](审查单-交易库-ord_terminal_payment-加列-2026-12-11.md)。

## 1. 分支与提交

分支 `claude/p3-terminal-followups-0e4e4a`，基于本地 `v2` `1b2ae2210`。**本地 `v2` 有 3 个提交未推送**（`e87fc7229`、`f6f26395d`、`1b2ae2210`），本分支依赖它们。本分支全部未推送、未合进 `v2`、未部署。

| 任务 | 提交 | 测试（本机 MySQL，`SHOP_TEST_DB=mysql`） |
|---|---|---|
| S-3 补偿任务单独开关、走既有索引 | `a9adf3e9b` | StoreOrderMysqlTest 36/36，ReconcileJobTest 2/2 |
| S-4 撤回不再卡 CLOSING | `f96479f2f` | StoreOrderMysqlTest 39，端口 10，OrderPaymentResultServiceTest 7 |
| S-5 去掉 productCode | `2ac9cd978` | StoreOrderMysqlTest 39，StoreScopedDailyRoutesFlowTest 30 |
| S-6 卡资料、授权码、付款时间落库；AttemptView 新字段 | `a4e21cdf9` | StoreOrderMysqlTest 40，OrderPaymentResultServiceTest 8，端口 11，ReconcileJob 2，PaymentCollectionAttachTest 2；四个 schema 生成器 `--check` 绿 |
| S-8 接收 PAYMENT_CLOSED / REFUND_SUCCEEDED | `320b06979` | StoreOrderMysqlTest 42，OrderPaymentResultServiceTest 10，端口 11，ReconcileJob 2，Attach 2，PaymentResultMqConsumerTest 6 |
| S-7 端点 / 权限 / 开票链 / 双终端测试 | `67973cc78` | StoreOrderMysqlTest 44，ControllerTest 5；BizEndpointPermTest 10/12（两红为基线已有的 `/biz/print/*`，与本任务无关） |
| S-9 文档 | 本提交 | — |

既有红（未动）：`ArchitectureTest` marketing→promotion；`MapperSmokeTest` 打印日志 / topic 两个 mapper；`BizEndpointPermTest` `/biz/print/monitor/alerts*` 未登记、`/biz/print/{action-logs,changes,incidents,operations}` 过期条目。

## 2. 契约面变化（给 Pocket / NearPay）

- `POST /biz/store-orders/{orderNo}/terminal-payments` 请求体不再收 `productCode`（多送被忽略）。
- 单个尝试的响应多 4 个字段：`card{brand,last4,entryMode}`、`authCode`、`paidAt`、`refundedMinor`。没有卡资料时 `card` 为 null；`last4` 只有末四码，不给 BIN。
- 错误码以实现为准，业务错误一律 HTTP 200 + 信封 `code`：10404 / 20024 / 20030 / 20031 / 20032 / 20033 / 10409 / 70045 / 10400（列表与含义见 TDD §2「请求 / 响应」）。
- 撤回：near-pay 拒绝关单时回原状态并报错（不再停在 CLOSING）；near-pay 不可达时仍是 CLOSING，补偿任务收尾。
- 结果入口 `/internal/payment-results/orders`（HTTP 与 MQ 同一处理）新收契约 §3.2 两个事件：`PAYMENT_CLOSED|<payOrderNo>|1`、`REFUND_SUCCEEDED|<refundNo>|1`。回 200 = 已处理 / 重复 / 不相干；409 = 回查还没跟上，请重推；400 = 载荷不合契约。
- 交易域新事件 `SUB_ORDER_REFUNDED`（每笔退款一个，`full=true` 表示退完）。

## 3. 需要 NearPay 配合（ai-shop 已按契约写好、用替身测过）

1. **回查要带卡资料**：`/internal/pay/v2/payments` 查询返回 `authCode`、`card{brand,last4,entryMode}`、`paidAt`、`refundedMinor`、`orderStatus`（含 `PARTIALLY_REFUNDED` / `REFUNDED`）。没有这些时，卡资料只能靠推送补（标 `card_source=EVENT`），**退款事件则一直 409**（ai-shop 以回查确认退款）。
2. **推新事件**：`PAYMENT_CLOSED`、`REFUND_SUCCEEDED`（字段见契约 §3.2）。**必须等 .81 换上含 S-8 的包、并加好 MQ 绑定（4.3）再开**：旧包把它们当成功事件校验，回 400；没绑定则 MQ 退回；两种情况 near-pay 都会一直重推。
3. NearPay 工作树 `~/work/ai/nearpay/.claude/worktrees/p3-card-phase1-f741c4` 在 12-11 时还没有这两项。

## 4. 待用户批准（批准前未执行）

### 4.1 交易库加 4 列（审查单）

独立审查结论「修改后可批准」，已按意见改完。待用户批准后：.61 `n_trade_full` 跑 `deploy/ume/v2-166-release/30-trade-terminal-payment-card-refund.sql`（`ALGORITHM=INSTANT` 加列 + 单独一句改注释，可重复执行；本机临时库 29→30→30 验过）。**.81 换含 S-6 的包之前必须先跑**，否则新包读写新列报错。

### 4.2 S-1 推送

- 本地 `v2` 的 3 个提交 `e87fc7229`、`f6f26395d`、`1b2ae2210` → `origin/v2`。按项目约定 `v2` 由商品订单域会话统一推送；需用户批准后通知该会话带上。
- 本分支 7 个提交合进本地 `v2`：同样等用户决定。
- `release/p3-terminal-81-20261211`（`12dbfea42`，.81 在跑的包的底，工作树 `../ai-shop-p3rel`）：建议**不推**，它是 cherry-pick 拼出来的发布底，已在部署记录里写明重建方法；用户若要留档可推。

### 4.3 S-2 结果推送链路（2026-12-11 只读核查）

| 位置 | 现状 |
|---|---|
| 166 NearPay `cloud.properties` | `near-pay.results.destinations.MALL.transports=MQ,HTTP`；`MALL.http-url=http://127.0.0.1:18082/internal/payment-results/orders` |
| 166 nginx `/etc/nginx/conf.d/ai-shop-v1-to-v2.conf` | `listen 127.0.0.1:18082` → `proxy_pass http://192.168.3.81:18190` |
| .81 `conf/payment-sse.private.properties` | `shop.payment-collections.mq.routing-keys=MALL.PAYMENT_SUCCEEDED,MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`（12-05 加 MALL，备份 `.before-mallmq-20261205T061243Z`）；`shop.pay.acquiring.mode=v2` 在 `run.sh` |

结论：`PAYMENT_SUCCEEDED` 的 HTTP 与 MQ 两路都已通到 .81，**不需要改**。新事件缺 MQ 绑定：NearPay 路由键是 `<destination>.<eventType>`（`ResultMessages.routingKey`），发布带 `mandatory=true`（`ResultMqPublisher`），**没有队列绑定的路由键会被 broker 退回、按失败重试**；MALL 又是 `MQ,HTTP` 两路都成功才算送达。所以新事件一开，若 .81 没绑 `MALL.PAYMENT_CLOSED` / `MALL.REFUND_SUCCEEDED`，HTTP 送到了也会被判失败、一直重推。

改法（只有一条可行，原「只补 HTTP 地址」不需要——HTTP 已通）：
- .81 的 `shop.payment-collections.mq.routing-keys` 追加 `MALL.PAYMENT_CLOSED,MALL.REFUND_SUCCEEDED`（重复投递由 ai-shop 按事件号 / 退款号幂等吸收）。做法：备份 `payment-sse.private.properties`（`.before-p3events-<时间>`）→ 改这一行 → 随换包一起重启（消费者启动时声明绑定）→ 记录前后该行（无敏感值）。
- **时机**：与 .81 换含 S-8 的包同一次重启，且在 NearPay 开推新事件之前。若不加绑定，备选是 166 NearPay 把 MALL 的 `transports` 改成只走 `HTTP`——不建议，会把成功事件也降成单路。

### 4.4 部署顺序（全部待批）

1. .61 跑脚本 30（4.1）。
2. .81 换含本分支的包（基于 .81 在跑的底 cherry-pick，`v2` HEAD 仍不能直接上，见部署记录 `e7fe64797` 一条）；同次重启带上 4.3-B。
3. 换包后 .81 会**开始跑补偿任务**（`reconcile.enabled` 默认 true，不再看 `shop.job.enabled`），每 30 秒扫一次未决尝试、回查 166 NearPay。如不想开，启动参数加 `--shop.store-terminal-payment.reconcile.enabled=false`。
4. NearPay 回查字段与新事件上线（第 3 节）。

## 4a. 剩余开发（Pocket `10-P3刷卡-剩余开发与上线计划.md` §2，2026-12-11）

| 项 | 提交 | 内容 | 测试 |
|---|---|---|---|
| R-S1 · T-10 退款后发票处理 | `87bec2abc` | 回查确认的退款 → `SUB_ORDER_REFUNDED` → `InvoiceRefundAdjustConsumer`：退完且本期无折让作废，跨期 / 已折让 / 部分退款开折让，无票 NONE；按退款号幂等（原因「刷卡退款 <refundNo>」），不加表；业务拒绝待人工，其余交 outbox 重试；订单详情 `refunds[]` 显示 VOIDED / ALLOWANCE / NONE / PENDING。开关 `shop.invoice.refund-adjust.enabled` **默认关**。设计见详细设计 §9 | InvoiceServiceMysqlTest 88/88、InvoiceRefundAdjustConsumerTest 3/3、StoreOrderMysqlTest 47/47、StoreScopedDailyRoutesFlowTest 30/30 |
| R-S2 · 上线手册 | 本节同提交 | [P3-terminal-上线手册](P3-terminal-上线手册.md)：.61 脚本 30 执行 / 备份 / 回退；.81 以 `release/p3-terminal-81-20261211` 为底 cherry-pick 的换包（已演练：代码提交干净，只有文档冲突；`test-compile` 通过）、路由键加 `MALL.PAYMENT_CLOSED` / `MALL.REFUND_SUCCEEDED`、补偿开关（默认开）与发票开关（默认关）、回退（旧包对新事件回 400 进死信，不误入账；回退时请 NearPay 关新事件、broker 解绑）；S-2 链路核对命令 | 文档 |

仍待用户在本会话逐项批准（均未执行）：.61 执行脚本 30；.81 换包并加两条路由键；推送 v2 / release。

## 5. 后续（不在本次范围）

- **退款后的发票作废 / 折让**：退款已记账并发 `SUB_ORDER_REFUNDED`，但发票侧没有消费它；部分退款要开折让、全额退款要作废，另开任务。
- `ord_payment.purpose` 注释还没写 `REFUND`（审查意见里列为可延后，避免为注释再动一次交易库）。
- `BizEndpointPermTest` 的 `/biz/print/*` 两红归打印中心会话。
- 本机端到端（Pocket → ai-shop → NearPay → P3）仍待 NearPay 第 3 节落地后实测；本次未发起任何扣款。

## 5a. C1 联调发现的遗留（2026-12-11）

- **已修并上 .81**：`OrderPrintFactServiceImpl` 的 MANDATORY 没点名交易句柄，交易库单独成源时门店单付清全部回滚（`a1d493957` / release `9f14db05a`）。
- **同类隐患，未改**：`BusinessPrintFactServiceImpl` 的 3 个 `@Transactional(propagation=MANDATORY)` 也没点名句柄，写的同是交易库 `biz_print_fact`；调用方（退款结果、售后、`BusinessPrintReceiptConsumer`、充值 / 业务打印端口）事务不一，要逐个核对再改。`ModuleTxManagerConventionTest` 里它仍单独豁免，改完删掉豁免。
- **打印事实投不出去（未改）**：`print-fact-ready` 对订单打印事实一律 `HANDLER_FAILED IllegalArgumentException`。原因是 `biz_print_fact.snapshot` 在设计库（.81 `n_trade_full`）是 MySQL `JSON` 列，写入时按紧凑文本算的 `snapshot_hash`，读回的是 MySQL 重新格式化后的文本，`OrderPrintFactServiceImpl.snapshot()` 构造 `FrozenJson` 时哈希不符抛 `snapshot hash mismatch`。不影响收款入账；outbox 退避重试 10 次后转 FAILED，不刷屏。修法二选一：读回时用 `PrintJsonCodec` 重新规范化再校验（改代码），或把列改 `LONGTEXT`（交易库 DDL，须审查）。本机 `schema-mysql-test.sql` / `schema-test.sql` 用 `TEXT`，所以测试没暴露；`schema-trade-design-mysql-test.sql` 是 `JSON`，补一条在它上面读回事实的测试即可复现。
- 门店单收银小票事实被记成 `BLOCKED print.sourceLineIncomplete`（`lines` 为空、`goodsQuantity` 0），店名记成主体号、时区 `Asia/Shanghai`：打印源数据对门店销售单还不完整，归打印中心。
- **已修（2026-12-25，未部署）**：`NearPayClients.credentials()` 在 Boot 4 下绑不进环境变量（见上线手册 §3.3a）。

## 6. 安全说明

核查 .81 配置时，一次 `grep` 的过滤没盖住 `dedicated-sandbox-credential` 这一键，它的值出现在本会话的工具输出里（未写入任何文件、提交或消息）。该值是 SANDBOX 专用调用凭证；是否轮换由用户决定。
