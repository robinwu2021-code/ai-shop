# TDD-T0 报价接主干开单（T0-a：报价引擎的报价能被 T1 开单、T2 收款）

状态：**实现中（12-09）**
关联：[交易开发清单 §3.1 T0](交易开发清单/README.md) · [TDD-主干挂接端口](TDD-主干挂接端口.md) §2.6（T1）、§2.7（T2）·
[TDD-结账报价收口](TDD-结账报价收口.md)（R2c，结账操作改存 `ord_price_quote`，与本文件不重叠）·
[餐饮-剩余任务清单](餐饮-剩余任务清单-2026-12-03.md) §5（餐饮基本点餐流程卡在这里）
创建：2026-12-09 · 最后更新：2026-12-09

档位：1 · 依据：上列 · 产出：本文件

## 背景与业务决定

- 12-08 用户：先打通餐饮基本点餐流程（开台 → 送单 → 出品 → 结帐），库存暂不处理；结帐用交易域的 T6/T1/T2 端口。
- 12-09 用户：T0 报价由本会话（餐饮）先做。
- T1 `OrderPlacementPort.place` 只认交易库 `ord_price_quote` 里 `ACTIVE` 的报价，生产代码里没有任何报价能被它接受，所以三业都还不能走 T1。

本期（T0-a）只做「报价引擎（`PricingCheckoutPort` → `PriceQuoteService`）写出的报价，T1 能直接开单」。T0 的其余部分（`QuotePort` 改名收敛、`CheckoutServiceImpl` 拆分、计价定义 R2e、权益分摊 R2d）不在本期，见 §3。

## 验收标准

- AC1: Given 交易句柄指向设计结构的交易库（`n_trade_full`） When 员工或顾客经 `PricingCheckoutPort` 报价 Then 报价头与行写入成功，状态存 `ACTIVE`
- AC2: Given 一张报价 When 被 `retain`（下单或资金来源占用） Then 存 `CONSUMED` + `retained_ref`；被取代存 `SUPERSEDED`；对外 `QuoteVO.status` 取值不变（`READY`/`EXPIRED`/`SUPERSEDED`）
- AC3: Given 报价结果 When 调用方读 `PricingCheckoutPort.QuoteVO` Then 每行带 `quoteLineNo`，可直接作 T1 的 `quoteLineRef`
- AC4: Given 调用方拿到的 `confirmationDigest`（`PRICING_CONFIRMATION_V1` 摘要） When 用它调 T1 `place` Then 校验通过；摘要不符、报价过期、已用过都报 `CONFLICT`
- AC5: Given 引擎报价 → T1 后付开单挂到店单 → T2 `open/record/settle` When 在设计结构交易库上跑 Then 子订单到待履约、支付单已付（端到端场景测试）
- AC6: Given 主库旧结构（未拆库的本机与单库部署） When 升级 Then 迁移把状态约束换成设计取值、存量 `READY` 改为 `ACTIVE`/`CONSUMED`，旧流程测试照常通过

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | §2.2 设计 DDL 补 `facts_hash`、`request_hash`；§2.3 存储状态 |
| AC2 | §2.3 |
| AC3 | §2.1 `LineVO.quoteLineNo` |
| AC4 | §2.4 确认摘要单一实现 |
| AC5 | §2.5 场景测试 |
| AC6 | §2.2 主库迁移 |

**孤立项**：无。

## §1 现状与影响面

- 报价引擎 `PricingCheckoutServiceImpl` → `PriceQuoteServiceImpl.save` 经交易句柄（`TradeTableMapper`）写 `ord_price_quote(_line/_allocation)`。
  - 写 `facts_hash`、`request_hash` 两列：主库旧表（V558）有，**设计 DDL 没有** → 拆库部署（`n_trade_full`）上报价必然失败（列不存在）。
  - 状态存 `READY`，`retain` 只写 `retained_ref`、不改状态；设计取值是 `ACTIVE/CONSUMED/SUPERSEDED/EXPIRED`，T1 只收 `ACTIVE`。
  - 对外 `QuoteVO.LineVO` 不带报价行号；T1 的行要带 `quoteLineRef`（= `quote_line_no`）。
  - 给调用方的 `confirmationDigest` = `hash(PRICING_CONFIRMATION_V1, quoteNo, economicsHash, expiresAt)`；T1 拿它直接比 `economics_hash`，永远不等。
- 别的读报价状态的地方：`PricingFundingSourceServiceImpl`（要求 `READY` 且 `retained_ref` 是本资金来源）。其余手写 SQL（`PricingFeeRuleMapper`、`IndustryOrderAmendmentMapper`、`PosActivitySaleMapper`）不按状态过滤，`PosActivitySaleMapper` 本来就写 `CONSUMED`（设计取值）。
- **会被改到的已有功能**：所有经引擎报价的流程（零售结账、柜台、餐饮购物车报价、美业 BM04）—— 只改存储取值与对外多一个字段，流程不变。
- **明确不受影响**：R2c 的结账操作表（`ord_checkout_*`）；T1/T2/T6 的端口签名。

## §2 方案

### 契约变更

- 端点、权限码、i18n、配置项：无。
- 对外 JSON：`PricingCheckoutPort.LineVO` 加 `quoteLineNo`（只增不改；餐饮 `/biz|/mp …/quotes` 响应随之多一个字段）。
- 库表：
  1. 设计 DDL `05-n_trade.sql` 的 `ord_price_quote` 加 `facts_hash char(64)`、`request_hash char(64)`（引擎复核报价要用；按业务逻辑该有）。改在生成器 `scripts/gen-retail-ddl.py` 的 `ADD_COLUMNS`，产物同步（加列插在 `version` 前）。`10-trade-full-create.sql` 是 11-29 已执行的建库记录，不改；**.61 `n_trade_full` 执行 `ALTER` 前须用户批准**，见 `deploy/ume/t0-price-quote-hash/README.md`。
  2. 主库迁移 `V746__price_quote_design_status.sql`：状态约束换成设计取值，存量改值。

### 2.1 `quoteLineNo`

`PricingCheckoutServiceImpl.view` 从 `result_snapshot` 组行时，按 `(sourceLineNo, componentRef, quantityStart)` 对回 `ord_price_quote_line.quote_line_no` 填入。`PriceQuoteService.QuoteVO` 增加行号表（`get` 时一并读出），不再二次查库。

### 2.2 DDL 与迁移

设计库（.61 待批）：

```sql
ALTER TABLE ord_price_quote
  ADD COLUMN facts_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '计价输入事实摘要' AFTER economics_hash,
  ADD COLUMN request_hash char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '报价请求（来源 + 意图）摘要' AFTER facts_hash;
```

主库 V746：删 `ord_price_quote_chk_1`（V558 第一条无名 CHECK 在 MySQL 上的名字，本机 10 个库核对一致；做法同 V712 的 `sv_statement_chk_2`），
`UPDATE … SET status='CONSUMED' WHERE status='READY' AND retained_ref IS NOT NULL`，其余 `READY` → `ACTIVE`，再加 `ck_ord_price_quote_status CHECK (status IN ('ACTIVE','CONSUMED','SUPERSEDED','EXPIRED'))`。
H2 生成器 `gen-test-schema.py` 登记这条名字到 H2 无名约束的映射；`schema-test.sql` 只取本表这一段（整份重生成会带出与本次无关的既有漂移），`schema-mysql-test.sql` 重生成。

### 2.3 存储状态（`PriceQuoteServiceImpl`）

| 动作 | 存 | `QuoteVO.status` |
|---|---|---|
| `save` | `ACTIVE` | `READY`（过期则 `EXPIRED`） |
| `retain` | `CONSUMED` + `retained_ref` | `READY`（与原来「已留用仍是 READY」一致） |
| `supersede` | `SUPERSEDED` | `SUPERSEDED` |

存储值与对外值的换算只在 `PriceQuoteServiceImpl` 一处；`PricingFundingSourceServiceImpl` 改读 `QuoteVO` 语义（`CONSUMED` 且 `retained_ref` 是本资金来源）。

### 2.4 确认摘要单一实现

把 `PRICING_CONFIRMATION_V1` 摘要抽成 `trade.policy.QuoteConfirmationDigest.of(quoteNo, economicsHash, expiresAt)`；引擎与 T1 `activeQuote` 都用它。T1 不再拿调用方摘要比 `economics_hash`。

### 2.5 测试（设计结构交易库，`shop.test.trade-db=separate`，本机 MySQL）

- 新 `QuoteToPlacementTest`：引擎报价（`PriceQuoteService.save`，夹具同现有持久化测试）落设计库 → 读到 `quoteLineNo` 与确认摘要 → T1 `POSTPAY` + `checkNo` 开单 → T2 `open(offline)`/`record`/`settle` → 子订单待履约、报价 `CONSUMED`。
- T1 已有用例改用 `QuoteConfirmationDigest` 生成摘要。
- 旧结构回归：`PricingCheckoutServiceTest`、餐饮 `DiningPricingServiceTest`、`StoreOrderMysqlTest`。

### 计划

① 写失败测试（AC1、AC4、AC5）→ ② DDL + 测试建表脚本 + V746 → ③ 存储状态与 `quoteLineNo` → ④ 摘要单一实现 → ⑤ 回归 → ⑥ 通知餐饮侧接 T6/T1/T2（下一份 TDD）。

## §3 不在本期

- `spi.trade.QuotePort` 改名与端口收敛（T5）；`CheckoutServiceImpl` 拆分（R2c-2/4）；计价定义入交易库（R2e）；权益分摊（R2d）。
- 门店计价配置仍读主库 `ord_store_pricing_config/_revision`（拆库部署上这两张在主库，能用）。
- 远程形态（插件独立部署经内部 HTTP 调 T1/T2）。

## §4 风险

- 主库约束名：MySQL 自动命名为 `ord_price_quote_chk_1`；若某环境的主库是 MariaDB 年代建的、名字不同，V746 会在 `DROP CHECK` 失败（启动即报错，不会半途改数据）。发版前在目标库 `SELECT constraint_name FROM information_schema.check_constraints WHERE constraint_name LIKE 'ord_price_quote%'` 核一次。
- 已上线环境若存在 `READY` 且已过期的报价，改成 `ACTIVE` 后仍按 `expires_at` 判过期，行为不变。

## §5 对账三 · 实现 → 需求

（实现后补）

## §6 对账二 · 设计 → 实现

- 12-09：写本文件。

## §7 待确认

| 编号 | 问题 | 推荐 | 谁定 |
|---|---|---|---|
| T0a-Q1 | .61 `n_trade_full` 执行 §2.2 的 `ALTER` | 批准；不执行则拆库部署上报价一直失败 | 用户 |
