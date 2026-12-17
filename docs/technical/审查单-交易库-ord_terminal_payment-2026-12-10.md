# 审查单 · 交易库新增 `ord_terminal_payment`

状态：**独立审查「修改后可批准」，已按意见修改；待用户批准**（批准前不进设计 DDL、不建测试库表、不在 .61 执行）
关联：[TDD-门店销售单指定终端收款](./TDD-门店销售单指定终端收款.md) · [方案 §2.4](./方案-P3刷卡-ai-shop侧对接-2026-12-10.md)
创建：2026-12-10 · 最后更新：2026-12-10（并入独立审查意见，见 §6）

## 1 加什么

交易库 `n_trade` 新表一张，不改任何已有表。

```sql
CREATE TABLE `ord_terminal_payment` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `attempt_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '终端收款尝试号（TPA 开头）；即发给 near-pay 的 outOrderNo',
  `entity_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '商家主体编号',
  `store_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '门店编号',
  `order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售主单号',
  `sub_order_no` varchar(32) COLLATE utf8mb4_bin NOT NULL COMMENT '销售子单号；即发给 near-pay 的 bizNo',
  `terminal_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT 'near-pay 终端号（宽度同 acq_pay_order.terminal_no）',
  `pay_order_no` varchar(100) COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'near-pay 支付单号（宽度同 acq_pay_order.pay_order_no）；CREATING 时为空',
  `amount_minor` bigint NOT NULL COMMENT '本次应收（最小货币单位）',
  `currency` char(3) NOT NULL COMMENT '币别',
  `product_code` varchar(32) DEFAULT NULL COMMENT '指定产品码，空 = 由 near-pay 按终端路由',
  `status` varchar(12) NOT NULL COMMENT '状态：CREATING 建单中、PENDING 待刷卡、UNKNOWN 结果待查、CLOSING 撤回中（等 near-pay 确认关单）、EXCEPTION 已付但核对不过（待人工）、SUCCEEDED 已入账、FAILED 建单被明确拒绝、EXPIRED near-pay 确认过期未付、CANCELLED near-pay 确认已关单',
  `active_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS
      (CASE WHEN `status` IN ('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION') THEN `sub_order_no` END) STORED
      COMMENT '未决或待人工时 = 子单号，终态为空；配合唯一键保证一张子单同时只有一笔占用',
  `idem_key` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求的 Idempotency-Key',
  `request_sha256` char(64) COLLATE utf8mb4_bin NOT NULL COMMENT '发起请求体摘要，判定同 key 不同请求',
  `expire_at` datetime(3) NOT NULL COMMENT 'near-pay 支付单过期时间',
  `paid_minor` bigint DEFAULT NULL COMMENT '回查确认的实收',
  `pay_channel` varchar(32) DEFAULT NULL COMMENT '支付通道',
  `channel_trade_no` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '渠道交易号快照',
  `card_brand` varchar(16) DEFAULT NULL COMMENT '卡组织（near-pay 提供后才有）',
  `card_masked` varchar(24) DEFAULT NULL COMMENT 'bin6******last4（near-pay 提供后才有）；不存完整卡号',
  `entry_mode` varchar(16) DEFAULT NULL COMMENT '进卡方式：SWIPE、CHIP、CONTACTLESS',
  `fail_code` varchar(48) DEFAULT NULL COMMENT '失败或异常原因码',
  `last_event_id` varchar(96) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '最后应用的结果事件号',
  `operator_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '发起员工编号',
  `settled_at` datetime(3) DEFAULT NULL COMMENT '进入终态的时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间，每次修改自动更新',
  `updated_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_otp_attempt` (`tenant_no`, `attempt_no`),
  UNIQUE KEY `uk_otp_idem` (`tenant_no`, `store_no`, `idem_key`),
  UNIQUE KEY `uk_otp_active` (`tenant_no`, `active_key`),
  UNIQUE KEY `uk_otp_pay_order` (`tenant_no`, `pay_order_no`),
  KEY `idx_otp_sub_order` (`tenant_no`, `sub_order_no`),
  KEY `idx_otp_reconcile` (`status`, `created_at`),
  KEY `idx_otp_store_status` (`tenant_no`, `store_no`, `status`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='门店销售单的指定终端收款尝试（一次尝试对应一张 near-pay 支付单）';
```

### 1.1 落点（`05-n_trade.sql` 是生成物，不手改）

| 产物 | 动作 |
|---|---|
| `docs/technical/design/schema/retail-ddl/terminal-payment-tables.sql` | 新建，放上面的 DDL（仿 `print-fact-tables.sql`） |
| `scripts/gen-retail-ddl.py` | 把新文件登记进 `TRADE_ADDED_SOURCES`，重跑生成 `05-n_trade.sql` 与 `schema-trade-design-mysql-test.sql` |
| `backend/scripts/gen-trade-entities.py` | `GROUPS` 里把 `ord_terminal_payment` 并入 `PaymentMappers` 的正则（否则报 `no group`，pre-push 红） |
| H2 `schema-test*.sql` | 加同表（H2 已支持同类生成列，见 schema-test.sql 既有写法），重跑 `gen-mysql-test-schema.py` 生成 `schema-mysql-test.sql`（默认 `SHOP_TEST_DB=mysql` 读它；pre-push 有闸） |
| `deploy/ume/v2-166-release/29-trade-terminal-payment.sql` | .61 增量：`CREATE TABLE IF NOT EXISTS`，可重复执行；**执行另需用户批准** |
| `check-ddl-vs-flyway.py` | n_trade 无迁移序列，只有一条已登记的「无迁移序列」，新表不新增差异；无需改 allowlist |

## 2 为什么需要

门店销售单要「发起指定终端收款」并在结果回来时找回原子单。需要持久化的、现有表都没有的事实：

1. 尝试号 ↔ 子单 ↔ 终端 ↔ near-pay 支付单的关联（推送里只有 outOrderNo=尝试号，靠它找回子单与门店）；
2. 发起幂等（Idempotency-Key + 请求摘要）；
3. 「一张子单同时只有一笔占用」的并发约束（两台 P3 抢同一单；未确认关单或待人工的不放行）；
4. 未决/异常状态，供补偿任务与运营查询（推送丢失、已付但核对不过）。

## 3 为什么不放行业库

门店销售单（`admission_kind=STORE_SALE`）是零售/基础能力，主单子单、`ord_payment` 都在交易库；入账要在**同一交易库事务**里锁子单、写 `ord_payment`、更新尝试状态。放行业库就跨库，无法原子地「尝试置 SUCCEEDED + 挂收款」。不属于任何单一行业。

## 4 备选方案

| 方案 | 结论 |
|---|---|
| 扩 `ord_payment`，用 `status=PENDING/UNKNOWN` 行表示未决 | ❌（读口 `collections`、`sumRecorded*` 已过滤 `CONFIRMED`，`paidMinor` 与日流水本身不受影响；问题在别处）：① `countCollection(payOrderNo)` 不看状态，PENDING 行会让 `attachCollection` 误判「已挂单」而跳过入账；② `uk_ord_payment_pay_order_no` 全局唯一，有 PENDING 行时插不进 CONFIRMED 行，只能改成就地更新，改变现有入账写法；③ `StoreRelinkHostFactsPortImpl` 把所有 `ord_payment` 行算作门店业务事实，未决尝试会挡门店换绑。另需补 terminal、幂等、未决唯一约束等 6+ 列。 |
| 复用遗留表 `ord_store_collection` | ❌ manifest 已标「并入 ord_payment」，是退役表；语义是「已到账」。 |
| 不建表，状态只放 near-pay（按 outOrderNo 查） | ❌ ai-shop 无法保证发起幂等与「同单只一笔占用」，推送回来也无法不经远程调用找到门店/子单；near-pay 不可达时连读都做不了。 |
| 新表 `ord_terminal_payment` | ✅ 只加不改，已有读写口零影响；可整表删除回退。 |

## 5 状态规则与风险

**释放 `active_key` 的条件**（审查漏洞 a–d 的改法，同步写进 TDD）：

| 情形 | 状态 |
|---|---|
| 调 near-pay 建单前 | CREATING（补偿任务扫 >60s 的 CREATING：用同一 attemptNo 重建或回查，进程崩溃不永久占住子单） |
| 建单超时 / 网络错误 | **UNKNOWN**（不置 FAILED；回查后定） |
| near-pay 明确业务拒绝 | FAILED（释放） |
| 撤回 | CLOSING；near-pay 确认已关单才 CANCELLED（释放）。G-4 未就绪时停在 CLOSING，到期后由补偿任务回查确认未付且已过期才 EXPIRED |
| 过期 | 只有回查确认 near-pay 单已关闭/过期且未付才 EXPIRED（释放） |
| 已付但核对不过 | EXCEPTION，**不释放**：子单可能仍 WAIT_PAY，需人工处置（退款或人工确认）后才能再次发起 |

| 风险 | 缓解 |
|---|---|
| `ord_payment.pay_order_no` 只有 varchar(64)，near-pay `acq_pay_order.pay_order_no` 为 100 | 现网支付单号实长远小于 64，入账照旧；作为已知差异记入方案，是否加宽另立审查（不在本单） |
| `uk_otp_pay_order` 对 NULL 不唯一 | 预期：CREATING 行 pay_order_no 为空可多行（attemptNo 各不同） |
| 门店换绑是否要算未决尝试 | 一期不算（`StoreRelinkHostFactsPortImpl` 不改）；未决尝试有过期上限。若用户要求可后加 |
| 表随时间增长 | 每笔刷卡一行，量级同订单；按 `created_at` 归档，与 `ord_payment` 同策略 |
| 存卡资料 | 只有 `card_brand`、`card_masked`（bin6+last4）、`entry_mode`，与 near-pay `CardFacts` 一致；无 PAN/DPAN/磁道/CVC |
| 回退 | 功能关闭后 `DROP TABLE`，无外键、无其他表引用 |

## 6 审查记录

| 日期 | 审查人 | 结论 |
|---|---|---|
| 2026-12-10 | 独立审查代理（未参与设计） | **修改后可批准**。必改：补 `deleted/created_by/updated_by` 并走 `gen-retail-ddl.py` 生成；`terminal_no`→64、`pay_order_no`→100、`product_code`→32；`operator_no`→varchar(64) bin、`request_sha256` 补 bin；状态漏洞 a（本地撤回/过期释放占用）、b（EXCEPTION 可再发起）、c（CREATING 无人扫）、d（超时不能置 FAILED）；更正「不扩 ord_payment」的理由与测试库建表路径。**已全部并入本版**；建议补 `card_brand` 已加。 |
| 2026-12-10 | 用户 | **批准**（「批准新表，繼續做」）。.61 执行 `deploy/ume/v2-166-release/29-trade-terminal-payment.sql` 另行批准 |
