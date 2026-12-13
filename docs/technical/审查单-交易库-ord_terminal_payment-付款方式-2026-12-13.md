# 审查单 · 交易库 `ord_terminal_payment` 加 `payment_method`，`product_code` 改记收款方式

状态：**待独立审查；待用户批准**（设计 DDL、测试库、生成实体已在分支 `claude/wallet-qr` 上改好；**不在 .61 执行**，`deploy/ume/v2-166-release/34-trade-terminal-payment-method.sql` 执行另需用户批准）
关联：三端契约 `06-P3刷卡-三端契约.md` §7（定稿 v1，Pocket 提交 43a80d09）· [TDD-门店销售单指定终端收款](./TDD-门店销售单指定终端收款.md) · [上一张审查单（加 4 列）](./审查单-交易库-ord_terminal_payment-加列-2026-12-11.md)
创建：2026-12-13

## 1 改什么

### 1.1 加 1 列（只加，不改已有列类型与约束，不加索引）

```sql
  `payment_method` varchar(16) DEFAULT NULL COMMENT '实际付款方式，付款成功后才有：CARD P3 刷卡、APPLE_PAY、GOOGLE_PAY、CARD_WEB 顾客在 H5 页输卡号（near-pay 按成功的产品码映射）',
```

放在 `pay_channel` 之后。取值由 near-pay 在查单与 `PAYMENT_SUCCEEDED` 事件里给出（契约 §7.3：`APPLEPAY_WEB`→`APPLE_PAY`、`GOOGLEPAY_WEB`→`GOOGLE_PAY`、`CARD_ONETIME`→`CARD_WEB`、`POS_CARD`→`CARD`）；ai-shop 原样存，不自己推。

### 1.2 `product_code` 只改注释（类型、可空、默认值不变）

由「指定产品码，空 = 由 near-pay 按终端路由」改为「建尝试时的收款方式：空 = CARD（P3 刷卡，由 near-pay 按终端路由），WALLET_QR = 钱包扫码（near-pay H5 收银台）」。
契约 §7.2 定：`method` 落这一列，CARD 写空、WALLET_QR 写 `WALLET_QR`。这一列自 P3 S-5 起一直写空，.61 上现有行都是刷卡，含义不变。

落点（与前两张审查单同一套，`05-n_trade.sql` 是生成物，基础 DDL 不在本机，按前例手工同步同一段）：
`retail-ddl/terminal-payment-tables.sql` → `05-n_trade.sql`、美业测试库 `beauty-core/.../db/n_trade/V1__trade_design.sql`；
`gen-trade-design-test-overlay.py` → `schema-test-extra.sql` → `gen-mysql-test-schema.py` → `schema-mysql-test.sql`；`gen-trade-design-test-schema.py` → `schema-trade-design-mysql-test.sql`；
`gen-trade-entities.py` → `OrdTerminalPayment`；.61 增量 `deploy/ume/v2-166-release/34-trade-terminal-payment-method.sql`（幂等，INSTANT 加列，改注释另起一条）。

## 2 为什么需要

| 列 | 需求 |
|---|---|
| `payment_method` | 契约 §7.2 `AttemptView.paymentMethod`；Pocket 订单、结果页、收据显示「收款成功 · Apple Pay」，**交班报表按它分组统计**（§7.6）；钱包与 `CARD_WEB` 退款时 Pocket 要排除感应退款按钮（§7.5） |
| `product_code` 记 `method` | 契约 §7.2 `AttemptView.method`；建单时带给 near-pay；请求摘要沿用原 productCode 那一段，已落库尝试的同 key 重放不受影响 |

## 3 备选

| 方案 | 结论 |
|---|---|
| `payment_method` 不落列，读时由 `pay_channel` + `entry_mode` 推 | ❌ 推导规则绑在 near-pay 的渠道码上，渠道码一变就错；报表要按它分组，每次都推不划算；near-pay 已明确给出映射后的值 |
| `payment_method` 塞进 `entry_mode` | ❌ `entry_mode` 是进卡方式（CHIP / CONTACTLESS / SWIPE / MANUAL），钱包和网页卡号没有进卡方式；混用后刷卡单的进卡方式要另找地方 |
| `method` 另加一列 | ❌ `product_code` 本来就是「建单时指定的产品」，钱包扫码正是指定产品；空置的列不用，多一列只多一处要对齐 |
| 宽度 | `varchar(16)`：现有最长取值 `GOOGLE_PAY`（10）；`product_code` 维持 32 |

## 4 风险

| 风险 | 缓解 |
|---|---|
| 加列锁表 | 显式 `ALGORITHM=INSTANT`（不能即时加列会报错，不会静默重建）；改注释另起一条 `MODIFY`（只改元数据）。本机测试 MySQL 9 临时库：以改前结构建表、插一行，连跑两遍，第一遍加列，第二遍跳过，行数据不变 |
| 旧包与新列并存 | 旧包不读也不写 `payment_method`；`product_code` 旧包一直写空。所以先执行脚本再换包、或换包后再执行都不坏旧包；但钱包新包写入要这一列，**须先于钱包新包** |
| 历史行 | 既有行 `payment_method` 为空，且都是 P3 刷卡（`product_code` 空）。不回填数据；`AttemptView` 对「已入账、`product_code` 空、`payment_method` 空」的行回 `CARD`（它们只可能是 P3 刷卡），其余空值照实回 null |
| 回退 | `DROP COLUMN payment_method`（新包已撤下后）；注释不必回退 |

## 5 审查记录

| 日期 | 审查人 | 结论 |
|---|---|---|
| 2026-12-13 | 独立审查代理（未参与设计） | （待审） |
| 2026-12-13 | 用户 | （待批准；批准前不在 .61 执行 34 号脚本） |
