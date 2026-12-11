# 审查单 · 交易库 `ord_terminal_payment` 加 4 列，`ord_payment` 记终端退款流水

状态：**待独立审查与用户批准**（设计 DDL、测试库、生成实体已在分支 `claude/p3-terminal-followups-0e4e4a` 上改好；**不在 .61 执行**，`deploy/ume/v2-166-release/30-…sql` 执行另需用户批准）
关联：[TDD-门店销售单指定终端收款](./TDD-门店销售单指定终端收款.md) · [上一张审查单（建表）](./审查单-交易库-ord_terminal_payment-2026-12-10.md) · Pocket `04-执行计划/08-P3刷卡-ai-shop任务书.md` S-6 / S-8 · 三端契约 `06-P3刷卡-三端契约.md` §3、§4.1
创建：2026-12-11

## 1 改什么

### 1.1 `ord_terminal_payment` 加 4 列（只加，不改已有列类型与约束，不加索引）

```sql
  `auth_code` varchar(16) DEFAULT NULL COMMENT '发卡行授权码（蓝新 Auth；near-pay 提供后才有）',
  `card_source` varchar(8) DEFAULT NULL COMMENT '卡资料与授权码的来源：QUERY 回查 near-pay、EVENT 取自结果推送（回查尚未返回这些字段时）',
  `paid_at` datetime(3) DEFAULT NULL COMMENT 'near-pay 确认付款成功的时间',
  `refunded_minor` bigint NOT NULL DEFAULT 0 COMMENT '已退金额累计（终端发起的撤销 / 退款，按 REFUND_SUCCEEDED 回查后入账）',
```

另两列只改注释（类型不变）：`card_masked` 由「bin6******last4」改为「**** last4，不存 BIN」（契约 §1.1 `card` 不含 BIN）；`entry_mode` 取值补 `MANUAL`（契约 §1.1）。

落点（与建表同一套，`05-n_trade.sql` 是生成物）：`retail-ddl/terminal-payment-tables.sql` → `05-n_trade.sql`、美业测试库 `V1__trade_design.sql`；
`gen-trade-design-test-overlay.py` → `schema-test-extra.sql` → `gen-mysql-test-schema.py` → `schema-mysql-test.sql`；`gen-trade-design-test-schema.py` → `schema-trade-design-mysql-test.sql`；
`gen-trade-entities.py` → `OrdTerminalPayment`；.61 增量 `deploy/ume/v2-166-release/30-trade-terminal-payment-card-refund.sql`（幂等，INSTANT 加列）。

### 1.2 `ord_payment` 新的一种行：终端退款流水（**不改表结构**）

收到并回查确认 `REFUND_SUCCEEDED` 后，每个 near-pay 退款单号写一行：

| 列 | 值 |
|---|---|
| `source` / `purpose` / `status` | `STORE_COLLECT` / `REFUND` / `CONFIRMED` |
| `amount_minor` | **负数**：`-refundMinor`（与线下冲正行同一口径：冲正记录为负） |
| `request_key` | near-pay `refundNo`；`uk_ord_payment_entity_no_source_request_key` 保证同一退款单只记一行 |
| `refund_no` | near-pay `refundNo` |
| `corrects_record_no` | 原收款行的 `record_no` |
| `pay_order_no` | 空（`uk_ord_payment_pay_order_no` 仍归原收款行） |
| `method` / `pay_channel` / `trade_no` | `CARD` / 原收款通道 / 空 |
| `note` | `VOID` 或 `REFUND`（契约 `kind`：请款前撤销 / 请款后退款） |

读口影响：门店收款挂单的 `OfflinePaymentMapper#collections` 原本取 `source=STORE_COLLECT AND status=CONFIRMED`，**加 `purpose='PAY'`**，
让「已收」只算收进来的钱（`attachCollection` 只在子单 `WAIT_PAY` 时用它判付清，退款只发生在已付子单上，行为不变）；`countCollection(payOrderNo)` 按 `pay_order_no` 计，退款行为空，不受影响。
现金口径 `SCOPE`（`source='OFFLINE'`）不受影响。

## 2 为什么需要

| 列 / 行 | 需求 |
|---|---|
| `auth_code`、`card_*` 写入 | 契约 §3.1 `PAYMENT_SUCCEEDED` 新字段、§4.1 `AttemptView.card / authCode`；收银小票要卡组织 + 末四位（任务书 S-6） |
| `card_source` | 任务书 S-6：「不信任推送内容」——以回查为准；near-pay 查单还没返回这些字段前先取推送值，**必须能区分来源**，事后可按 `card_source='EVENT'` 找出要补核的行 |
| `paid_at` | `AttemptView.paidAt`（契约 §4.1）；`settled_at` 是「本地进入终态的时间」，不等于付款时间（补偿任务晚到会差几分钟） |
| `refunded_minor` | `AttemptView.refundedMinor`（契约 §4.1）；全额退款判定（任务书 S-8） |
| 退款流水行 | 任务书 S-8「写退款流水」；日结 / 对账要看到这笔钱退出去了 |

## 3 备选

| 方案 | 结论 |
|---|---|
| 卡资料只放 near-pay，ai-shop 每次读都回查 | ❌ 小票与 `AttemptView` 在 near-pay 不可达时也要能出；回查有节流（契约 §1.3） |
| `paid_at` 复用 `settled_at` | ❌ 两件事：补偿任务晚到时差几分钟，退款后若再动终态也会被覆盖 |
| `refunded_minor` 不落列，按 `ord_payment` 退款行实时求和 | 可行但每次读尝试都要多一次聚合；列表接口逐行求和。落列 + 流水行双写，在同一交易库事务内，一致性有保障 |
| 退款流水另建表 | ❌ 多一张交易库表；`ord_payment` 本就有 `refund_no`、`corrects_record_no` 与负数冲正口径 |
| 退款流水写 `status=REVERSED` | ❌ `REVERSED` 是「原行已被冲正」的标记；冲正行本身在现有线下口径里就是 `CONFIRMED` 负数行 |

## 4 风险

| 风险 | 缓解 |
|---|---|
| 加列锁表 | MySQL 8.0.29+/9 `ADD COLUMN` 为 INSTANT；表在 .61 刚建、几乎无数据 |
| 退款负数行被别的读口当成收款 | 已逐一核对：`collections` 加 `purpose='PAY'`；`countCollection` 按 `pay_order_no`；现金口径只看 `OFFLINE`；`StoreRelinkHostFactsPortImpl` 本就把任何行都算业务事实（门店已有原收款行，结论不变）。报表侧若直接 `SUM(amount_minor)` 会得到净额，这是期望结果 |
| 授权码是否敏感 | 授权码不是持卡人数据（PCI DSS 不列为 CHD/SAD），可存；不存 BIN、PAN |
| 回退 | 删 4 列；退款行可按 `purpose='REFUND' AND source='STORE_COLLECT'` 找出 |

## 5 审查记录

| 日期 | 审查人 | 结论 |
|---|---|---|
| 2026-12-11 | 独立审查代理 | （待填） |
| 2026-12-11 | 用户 | （待批准；批准前不在 .61 执行 30 号脚本） |
