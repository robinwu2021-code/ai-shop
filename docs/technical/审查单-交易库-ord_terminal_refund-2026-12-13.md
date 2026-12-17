# 审查单 · 交易库新增 `ord_terminal_refund`（门店销售单的终端退款尝试）

状态：**独立审查「改两处后可批准」，已按意见修改；待用户批准**（设计 DDL、测试库、生成实体已在分支 `claude/pos-unified-auth` 上改好；**不在 .61 执行**，`deploy/ume/v2-166-release/32-trade-terminal-refund.sql` 执行另需用户批准）
关联：[TDD-POS统一登录与角色权限](./TDD-POS统一登录与角色权限.md) S-7 · [建 ord_terminal_payment 的审查单](./审查单-交易库-ord_terminal_payment-2026-12-10.md) · Pocket 三端契约 `06-P3刷卡-三端契约.md` §6.1、§6.11
创建：2026-12-13

## 1 改什么

只加一张表，不改任何已有表、不加已有表的索引。表结构见 `docs/technical/design/schema/retail-ddl/terminal-payment-tables.sql`（与 `ord_terminal_payment` 同一源文件，生成进 `05-n_trade.sql` 时紧接其后）。

| 列 | 用途 |
|---|---|
| `refund_attempt_no` | 尝试号（`TRA` 开头，`BizKey.TERMINAL_REFUND_ATTEMPT`）；即发给 near-pay 的 `outRefundNo`，near-pay 按「调用方 + outRefundNo」幂等 |
| `entity_no` / `store_no` / `order_no` / `sub_order_no` | 归属；门店取 BizContext，入参不收 |
| `payment_attempt_no` / `pay_order_no` | 原终端收款尝试（`ord_terminal_payment`）与 near-pay 原支付单号；只能退本单在终端上收成功的那笔 |
| `refund_no` | near-pay 退款单号，也是终端刷卡信封 AAD 的 `requestNo`；预建成功前为空。`REFUND_SUCCEEDED` 按它跟上状态 |
| `kind_requested` / `kind` / `need_card` | 申请的方式（AUTO/VOID/REFUND）与 near-pay 判定后的方式、是否要刷原卡 |
| `amount_minor` / `currency` / `reason` | 金额、币别、店员填写的原因（≤128） |
| `status` | PREPARING 预建中、UNKNOWN 预建结果待查、PREPARED 待终端执行、PROCESSING 执行中、SUCCEEDED 已退、FAILED 预建被拒或执行失败、EXPIRED 过期未执行 |
| `operator_no` / `approver_no` / `grant_no` | 申请人员工号（`mch_account_no`）；凭店长授权单时的店长员工号与核销的授权单号（`mch_manager_grant.grant_no`，平台库，不建外键） |
| `idem_key` / `request_sha256` | 发起请求的 Idempotency-Key 与请求体摘要（同 key 不同请求回 CONFLICT） |
| `expire_at` | near-pay 预建单的执行时限（默认 30 分钟） |
| `fail_code` / `settled_at` | 失败原因码；进入终态的时间 |
| 通用列 | `id`、`tenant_no`、`deleted`、`version`、`created_*`、`updated_*`（同 `ord_terminal_payment`） |

索引：
- `uk_otr_attempt (tenant_no, refund_attempt_no)`：按尝试号读写。
- `uk_otr_idem (tenant_no, store_no, idem_key)`：幂等，同 `uk_otp_idem`。
- `uk_otr_refund (tenant_no, refund_no)`：`REFUND_SUCCEEDED` 按退款单号更新；预建前为 NULL，MySQL 唯一键允许多个 NULL。
- `idx_otr_order (tenant_no, order_no)`：订单下的退款尝试。「同一原收款尝试未了结的申请」这条查询带上 `order_no` 走它，再按 `payment_attempt_no`、`status` 过滤（每单行数很少）。
- `idx_otr_reconcile (status, created_at)`：补偿任务扫描，同 `idx_otp_reconcile`。

落点（与 `ord_terminal_payment` 同一套）：`retail-ddl/terminal-payment-tables.sql` → `05-n_trade.sql`（`gen-retail-ddl.py` 需要 ai-shop-slim，本机没有，按生成规则原样手工接在 `ord_terminal_payment` 之后）；
`gen-trade-design-test-overlay.py` → `schema-test-extra.sql` → `gen-mysql-test-schema.py` → `schema-mysql-test.sql`；`gen-trade-design-test-schema.py` → `schema-trade-design-mysql-test.sql`；
`gen-trade-entities.py` → `OrdTerminalRefund` + `PaymentMappers.TerminalRefundMapper`；.61 增量 `32-trade-terminal-refund.sql`（幂等）。三个 `--check` 都通过。

## 2 为什么需要

契约 §6.1：店员在 Pocket 申请退款，ai-shop 核权限（`mch:pay:refund`，或一次性店长授权单）后向 near-pay 预建退款单，应答 `refundAttemptNo`；之后要能按它查结果（`GET …/terminal-refunds/{refundAttemptNo}?refresh`）。

- 「先落库再调 near-pay」：进程在预建前后崩溃时，用同一尝试号重发，near-pay 按 `outRefundNo` 幂等，不会预建出两张——这要求尝试号先落库。
- 记下审批人与核销的授权单号，事后能查「谁批的这笔退款」。
- 本地可退额要扣掉未了结的申请，挡住同一笔的并发重复申请（near-pay 也会核，但先挡住可以少一次被拒）。
- 钱退出去仍以 `REFUND_SUCCEEDED` 为准，经既有路径写 `ord_payment` 退款流水、累加 `ord_terminal_payment.refunded_minor`；本表不记钱，只记过程。

## 3 备选

| 方案 | 结论 |
|---|---|
| 不建表，只转发 near-pay 预建、应答直接回 Pocket | ❌ 崩溃后无法用同一号重发；GET 无从按 `refundAttemptNo` 查；审批人只在 near-pay 一侧 |
| 记在 `ord_terminal_payment` 上加列 | ❌ 一笔收款可以多次部分退款，一对多 |
| 记在 `ord_payment` | ❌ 那张表记钱（确认后的流水），预建中、被拒、过期的申请不是钱 |
| 放平台库 | ❌ 归属订单，与 `ord_terminal_payment` 同库同事务（锁原收款行核可退额） |

## 4 风险与回退

- 只加表：回退为 `DROP TABLE ord_terminal_refund`（仅当无业务数据时）。
- 应用侧先部署、表后建：`StoreTerminalRefundServiceImpl` 只在退款端点与补偿任务里用到；表不在时只有这两处报错；Spring 启动不依赖表存在，终端收款等其他路径不受影响。**仍应先执行脚本再部署**。
- 补偿任务：过了执行时限按 near-pay `/refunds/query` 回查，查不到时置 EXPIRED；之后若到 `REFUND_SUCCEEDED`，仍改成 SUCCEEDED（钱的记录走推送，不受影响）。

- **授权单先核销、后落库**：核销在平台库，落库在交易库，不能同一事务。两种情况会白白用掉一张授权单——拿到原收款行锁后再核可退额时才超额（锁外已先核过一次，只有并发时才会走到）；同一 key 并发首发时第二个请求核销失败回 70103，而不是按重放返回。授权单 5 分钟、重签即可，接受。
- **入账与跟上状态分两步**：`REFUND_SUCCEEDED` 先由既有路径入账，再把本表置 SUCCEEDED；两步之间崩溃，这笔会被多算成「未了结」（可退额偏保守，不会多退），推送重发（DUPLICATE）时补回。
- **预建结果长期不明**：超过 30 分钟不再重发，按 outRefundNo 向 near-pay 查一次定论——查到就补上退款单号跟上，查不到置 FAILED（`PREPARE_ABANDONED`）释放可退额。

## 5 独立审查

2026-12-13，独立审查结论「改两处后可批准」。已核对无问题：宽度（`pay_order_no` 100、`refund_no` 64 同 near-pay、`operator_no` / `approver_no` / `grant_no` 32 同 `mch_account_no` 与 `mch_manager_grant`）、排序规则、`uk_otr_refund` 的 NULL、READ_COMMITTED 下锁原收款行的串行化、32 号脚本可重复执行且复核列数正确、过期后成功推送仍改 SUCCEEDED、重放与冲突。

| # | 意见 | 处理 |
|---|---|---|
| 1 中 | 可退额查询不带 `order_no`，用不上索引，持锁全表扫 | 查询补上 `order_no`，走 `idx_otr_order`；表结构不变 |
| 2 中 | near-pay 回任何错误码都置 FAILED，可它可能已预建成功 | 适配器只把契约列明的码（70085 / 70086 / 70092 / 70087 / CONFLICT / BAD_REQUEST）当拒绝，其余按结果不明（UNKNOWN、重发） |
| 3 低 | UNKNOWN 无上限 | 超 30 分钟按 outRefundNo 查一次定论（见 §4） |
| 4 低 | 授权单先核销后落库 | 接受，写进 §4 |
| 5 存疑 | 重放一笔 FAILED 回 200 + `status=FAILED`（首发时回的是错误码） | 与终端收款重放同一口径；告知 Pocket |
| 6 存疑 | 契约 §6.1 写字符串码 | §6.12 已定整数码；70006 对应无权限，告知协调会话 |
| 7 提示 | 入账与跟上状态不在同一事务 | 接受，写进 §4 |

## 6 用户批准

（待填）
