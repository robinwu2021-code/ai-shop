# TDD · 订单改名 D1a：表名、列名与取值（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-d1a-rename`，基于 `v2` `5843dc7a9`）
>
> 依据：Pocket 仓库
> - `docs/订单单店多店兼容方案-2026-12-15.md` §7（改名方案，已定）
> - `docs/订单开发任务-2026-12-15.md` D1、§12（P2 决定、P4 核对结果）

## 1. 范围

用户 2026-12-15 定的切法：**D1a 只改数据库和 SQL**，Java 类名、字段名以后按模块分批改（D1b）。

| 改 | 不改 |
|---|---|
| 表名、列名、索引名、`biz_type` 等取值 | Java 类名（`OrdSubOrder`、`OrdOrder`）、字段名（`subOrderNo`、`orderNo`） |
| 实体上的 `@TableName`、`@TableField` 映射 | 接口 JSON（字段名跟 Java 走，D1a 不变；D1b 改名时再同时输出新旧两个名字） |
| 所有手写 SQL（注解、字符串、XML） | 其他业务域里同名的列（`stl_*`、`pts_*`、`mkt_*`、`pmt_*`、`prn_*`、`rvw_*`、`ful_*`、`mch_*` 等的 `sub_order_no`、`order_no`） |
| 设计 DDL、生成的实体（`shop-store-mybatis`）、测试库结构 | 已经执行过的 Flyway 迁移、`deploy/ume` 里已执行的脚本 |

## 2. 改名清单

和交易库 `n_trade_full` 实际有的表一一对应（`10-trade-full-create.sql`，加上 29、30、32 号脚本建的终端收款表、退款表，以及 `biz_print_fact`）。

### 2.1 表

| 现在 | 改为 |
|---|---|
| `ord_sub_order` | `ord_store_order` |
| `ord_order` | `ord_pay_group` |

### 2.2 列

规则：`sub_order_no` → `store_order_no`；指向主单的 `order_no` → `pay_group_no`。

| 表（新名） | 列改名 |
|---|---|
| `ord_pay_group` | `order_no` → `pay_group_no`、`replaces_order_no` → `replaces_pay_group_no` |
| `ord_store_order` | `sub_order_no` → `store_order_no`、`order_no` → `pay_group_no` |
| `ord_item` | `sub_order_no` → `store_order_no`、`order_no` → `pay_group_no` |
| `ord_payment` | 同上 |
| `ord_price_quote_allocation` | 同上 |
| `ord_terminal_payment` | 同上 |
| `ord_terminal_refund` | 同上 |
| `ord_fulfillment` | 同上 |
| `ord_fulfillment_unit` | 同上 |
| `biz_print_fact` | 同上 |
| `ord_after_sale` | 同上，另加 `replacement_sub_order_no` → `replacement_store_order_no` |
| `ord_after_sale_item` | `sub_order_no` → `store_order_no` |
| `ord_refund_obligation` | `sub_order_no` → `store_order_no` |
| `ord_appointment_item` | `sub_order_no` → `store_order_no` |
| `chn_order` | `core_sub_order_no` → `core_store_order_no`、`core_order_ref` → `core_pay_group_no` |

索引、唯一键名随列改，例如：
- `uk_sub_order_no` → `uk_store_order_no`
- `uk_order_no` → `uk_pay_group_no`
- `idx_order` → `idx_pay_group`
- `idx_order_replaces` → `idx_pay_group_replaces`

### 2.3 取值

| 列 | 现在 | 改为 |
|---|---|---|
| `ord_payment.biz_type` | `SUB_ORDER`、`ORDER` | `STORE_ORDER`、`PAY_GROUP` |
| `ord_price_quote.source_type` | `SUB_ORDER` | `STORE_ORDER` |

**本次不改取值，挪到 D1b。** 实施时查到这些值不只在订单表里：发票来源类型（`InvoiceAutoIssueConsumer`、`SubOrderInvoiceSourcePortImpl`）、打印场景（`print-scene-examples.json`）、事件聚合类型（`shop-base` 的 `OrderEvents.AGG_SUB_ORDER`、`OrderPointsSourceEvent`）和 `OfflinePaymentMapper`、`PosActivitySaleMapper` 的写入 SQL 都用 `SUB_ORDER`，而 `shop-base` 是跟 near-pay 共用的发布件。只改订单表里的值，会让发票、打印、积分按来源类型查不到数据。D1b 改 Java 名时一起改：读取时两种写法都认，写入用新值，D7 清旧值。

### 2.4 不在本次范围

- **行业库**：美业 `bty_*`、餐饮 `fnb_*` 在 `n_industry`，跟插件一起放 D1c。
- **只在旧 Flyway 库里有的 `ord_*` 表**（`ord_status_log`、`ord_create_intent`、`ord_checkout_*`、`ord_industry_*` 等）：它们的 `sub_order_no`、`order_no` 本次不改名，列注释写明存的是门店订单号或合并支付单号；D2 补 .166 缺表（D6）时，按新名建。

## 3. 做法

| # | 改什么 | 怎么改 |
|---|---|---|
| 1 | 交易库脚本 | `deploy/ume/v2-166-release/39-trade-order-store-rename.sql` 加回退脚本 `39-…-rollback.sql`：`RENAME TABLE`、`ALTER TABLE … RENAME COLUMN`、`RENAME INDEX`、两条取值 `UPDATE`。可重复执行：每一步先查 `information_schema`，已经改过的跳过 |
| 2 | 旧 Flyway 库 | `V756__order_store_rename.sql`：和 1 同样的改名，只针对 §2 的表。`gen-test-schema.py` 已经支持重放 `RENAME TO`、`RENAME COLUMN` |
| 3 | 设计 DDL | 改 `scripts/gen-retail-ddl.py`，重新生成 `05-n_trade.sql`；再跑 `gen-trade-entities.py`，新实体是 `OrdStoreOrder`、`OrdPayGroup`；改掉对旧生成类的引用 |
| 4 | 旧实体 | `trade.entity.OrdSubOrder`、`OrdOrder` 等：改 `@TableName`；改名的列在字段上加 `@TableField("store_order_no")` 等。Lambda 查询条件随映射自动跟上 |
| 5 | 手写 SQL | 用脚本改写：表名直接替换；列名只在「语句里只出现改名的表」时直接替换。同一句里混着其他业务域表的，按别名逐处改，并人工核对（清单见 §5） |
| 6 | 测试库结构 | 重新生成 `schema-test.sql`、`schema-mysql-test.sql`、`schema-trade-design-mysql-test.sql`；测试里手写的建表、插数 SQL 一起改 |

## 4. 发布

按 P2 的决定：
1. 停写，维护窗口几分钟。
2. 先跑 39 号脚本。
3. 发新包。

改名期间新旧两版不能同时在线。核对方法：改名前后各数一次每张表的行数和号码集合（P4：`ord_order` 57、`ord_sub_order` 56……）。先在 .81 演练，再上 .166。

回退：先换回旧包，再跑 `39-…-rollback.sql`。

## 5. 风险与核对

| 风险 | 怎么防 |
|---|---|
| 同名的列被改错（其他业务域的 `sub_order_no`） | 脚本只改认得出属于 §2 表的引用；混用的语句列清单人工核对；全量测试 |
| 漏改的 SQL 运行时才报错 | 改完后在全仓搜旧表名，只允许出现在已执行的迁移和文档里；在 MySQL 上跑一次全量测试 |
| 其他会话同时在改这些文件 | D1a 尽快合并；合并前先 rebase 到最新的 `v2` |

## 6. 实施记录（2026-12-15）

**清单与生成**：清单只在 `scripts/order_store_rename.py`。`gen-retail-ddl.py` 生成 `05-n_trade.sql` 时最后调用 `rename_ddl()`；美业插件的设计库副本 `beauty-core/.../db/n_trade/V1__trade_design.sql` 与 `print-acceptance-schema.sql` 用同一函数改。`gen-trade-entities.py`、`gen-trade-mapper-list.py`、`gen-trade-design-test-overlay.py` 换成新表名后重新生成：生成实体 `store.entity.OrdOrder`/`OrdSubOrder` 变成 `OrdPayGroup`/`OrdStoreOrder`，`OrderMappers.OrderMapper`/`SubOrderMapper` 变成 `PayGroupMapper`/`StoreOrderMapper`，字段随列名变（`storeOrderNo`、`payGroupNo`）。用它们的 `PaymentPortImpl`、`OrderPlacementPortImpl`、`VisitPortImpl` 和打印、刷卡服务按编译报错逐行改了 getter。

**旧实体**：`trade.entity.OrdOrder`、`OrdSubOrder`、`OrdItem`、`OrdAfterSale` 与 `trade.order.entity.OrdAfterSaleItem` 只改 `@TableName` 并给改名列加 `@TableField`，Java 字段名不动（D1b）。

**代码里的 SQL**：`order_store_rename.py` 的 `rewrite_code()` 按语句改：语句里只有本次改名的表，就改表名和列名；还连着别的表（`ord_status_log`、`pmt_apply` 等仍叫 `sub_order_no`），只改带本次表别名前缀的列，不带前缀的列列出来人工核对。共改 249 个文件，列出 9 处，人工核对后改了 `RefundExecutionMapper`、`RefundLedgerMapper` 里 4 处 `ord_store_order` 自己的 `sub_order_no`，以及只读核对脚本 `backend/scripts/refund-closure-audit.sql` 里读 `ord_item` 的一段；`print-acceptance-schema.sql` 的建表由 `rename_ddl()` 改；其余是别的表的列（`ord_points_refund_execution`、`ord_card_sale_snapshot`、`stl_bill`），保持原样。

**脚本 39**：`39-trade-order-store-rename.sql` 与回退脚本由 `order_store_rename.py deploy [--rollback]` 生成。在本机临时 MySQL 9.7（不是 .61）上验证过：用改名前的设计 DDL 建库，插一行未决刷卡；执行 39 两次都成功，第二次全部跳过；结果与新设计 DDL 逐行一致（只有 `uk_otp_active` 在建表语句里排到了最后）；`active_key` 仍等于门店订单号，同一门店订单再插未决刷卡被唯一键拦下；回退两次，回到原结构，数据不丢。
验证时查出并修掉两个问题：`information_schema.statistics` 每个索引列一行，多列索引用 `COUNT(*) = 1` 永远不成立，改成数 `DISTINCT index_name`；唯一键还在时删生成列，MySQL 会把 `uk_otp_active` 悄悄缩成 `(tenant_no)`，现在删列前先确认唯一键已删。

**测试库结构**：`schema-test.sql` 没有整份重新生成。v2 上用 `gen-test-schema.py` 重新生成，打印域（`prn_*`）的表会变样，`file_export`、`job_cursor` 会丢，这是 D1a 之前就有的漂移，会让约 100 个测试类失败。所以只在提交的版本上按 V756 改了 6 张表的表名和列名（索引名照 V756 不改），`schema-mysql-test.sql` 由它重新生成。生成器与提交文件不一致的问题另行处理。

**结果映射**：自写的 `@Select` 不走 `@TableField`（MyBatis-Plus 3.5.16 只按列名自动映射），所以返回旧实体的 7 个 `SELECT *` 查询多选了旧列名别名（如 `SELECT *, store_order_no AS sub_order_no`），按列名取 Map 的两处（退款日志 `ord_refund_obligation`、积分退款来源）改读新列名。D1b 改 Java 字段名时去掉这些别名。

**测试**：本机全量 `mvn -o -fae test`（H2），与同一台机器上干净的 `v2` `5843dc7a9` 对比：两边都跑 7487 个用例，失败的测试类完全相同（99 个，都是 v2 上已有的，多数要真 MySQL 或旧的测试库漂移）。中间查出并修掉的都是同一类问题：不是 SQL 文本的列名（MyBatis-Plus 字符串条件 `.eq("order_no", …)`、按列名取 Map、`SELECT *` 映射旧实体），以及测试里回放旧迁移（V404、V581）的地方要换成新表名。

**没做的**：脚本 39 没在 .61 或任何共享库执行（要用户批准）；MySQL 专用测试没在真库上跑。
