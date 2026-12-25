# TDD-交易库迁移补齐在用表

状态：已实现，未合并、未部署；§6 八项用户 2026-12-24 定「都按建议」。V24（餐饮 8 张）同日补上
关联：[零售任务清单](零售-任务清单.md) §87；[会员营销任务清单](会员营销-任务清单.md) 代码-14
创建：2026-12-24 · 最后更新：2026-12-24

门店交易库的模块迁移（`backend/shop-core/src/main/resources/db/n_trade`）建出来的库，缺代码正在读写的表。用它从零建的库，下单、付款、取消会报错（10500）。本篇定每张表建不建、照什么结构建，迁移是 V23。

**结论**

- 会员营销线报的 7 张里，**建 4 张**：`ord_create_intent`、`ord_status_log`、`ord_industry_order_source`、`ord_payment_resolution`。
- **不建 3 张**：`ord_refund_coupon_scope` 改代码；`ord_ent_order_use`、`ord_ent_payment_seal` 代码已能在没有它们时正常付款、取消。
- **另查出 1 张同样要建**：`ful_verify_log`，自提核销每次都写。
- 其余缺表 62 张，多数属于默认关闭、只读历史单或别的线的功能，登记，不在这次建（§1.4）。其中 `ful_group_pickup` 例外：现场也没有，有团时拼团会报错，要单独定。
- 建的 5 张，2026-12-22 的现场表清单里都已经有。所以这次补的是「从零建库」，不是现场故障。

**怎么读证据**：现场情况来自仓库里的 [全库表清单](design/数据库设计/04-全库表清单.tsv)（2026-12-22 对 .61 只读取回），之后有没有变没核。缺表是静态扫描源码得出的，没有在真库上逐条预编译。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 空库只跑交易库迁移，下单、付款、取消、补单、自提核销用到的表都在 | `V23__order_runtime_tables.sql`（§2.1） |
| AC2 | 已有这些表的库再跑一遍，结构与数据都不变 | 全部 `CREATE TABLE IF NOT EXISTS` |
| AC3 | 餐饮散客单在新建的库里能写建单记录 | `ck_counter_intent_party` 用放宽后的条文（§2.2） |
| AC4 | 以后交易库数据源下再用到迁移没建的表，单元测试变红 | `TradeTablesInMigrationTest`（§2.5） |
| AC5 | 不建 `ord_refund_coupon_scope` 时，商城下单不再写它 | `RefundCouponScopeServiceImpl#freeze` 开关开着才写 |

**孤立项**：没有。

**不做**：不搬表、不改列名和类型、不建默认关闭功能的表、不执行现场脚本。

## §1 现状与影响面

### 1.1 七张表逐张

「缺了会怎样」指用交易库迁移从零建的库。七张的代码都走交易库数据源。

| 表 | 做什么、谁在用 | 缺了会怎样 | 现场 12-22 | 归属 | 建议 |
|---|---|---|---|---|---|
| `ord_create_intent` | 下单占货的意图与补偿：要占的货、占货状态、重试时间。下单、行业建单、占货恢复、退款准备、堂食后付点菜单 | 下单报错 | 有，0 行 | 交易库。它不只是防重：堂食后付靠它把批次号连到支付单，占货失败靠它恢复，属订单业务数据 | **建** |
| `ord_status_log` | 订单状态时间线，与改状态同一事务。约 20 处写入 | 下单、付款、取消报错 | 有，41 行 | 交易库。要与订单同事务，订单详情也读它 | **建** |
| `ord_industry_order_source` | 行业订单的来源、报价、付款参数。每笔线上单付款、取消都会查它判断是不是行业单 | 付款、取消报错 | 有，0 行 | 交易库。它是商家订单的属性，目标是并进 `ord_store_order` | **建**，并表落地后删 |
| `ord_payment_resolution` | 收到了但订单用不上的线上付款，及自动退款结果 | 关单后到账等补单异常、运营处理页报错；正常付款不受影响 | 有，0 行 | 交易库。用户 12-22 已定并进 `ord_payment` 与 `ord_refund_obligation` | **过渡建**，并表第 10 步删（§6 第 2 项） |
| `ord_refund_coupon_scope` | 下单时存一份退券范围，不用券也写。只有退款闭环开关（默认关）打开才读 | 商城下单报错 | **没有** | 交易库；目标并入 `ord_refund_obligation` | **不建，改代码**（§6 第 3 项） |
| `ord_ent_order_use` | 旧权益支付：订单用了哪份权益 | 不报错。代码先查表在不在，不在就跳过 | **没有** | 交易库；目标并入 `ord_price_quote_allocation` | **不建** |
| `ord_ent_payment_seal` | 旧权益支付：付款前封存应付金额 | 同上，由上一张在不在决定 | **没有** | 交易库；目标并入支付单 `ord_pay_group` | **不建** |

两张 `ord_ent_*` 不建还有一个理由：只建这两张，功能仍开不了，因为还缺 `ord_ent_authorization`、`ord_ent_source_decision`；而每笔线上付款会多写一行封存。要建就得整组建。

### 1.2 归属与实际访问的库不一致

七张的主要读写都在交易库，一致。只有一处例外，单独列出，这次不改：

- `StoreRelinkHostFactsPortImpl`（门店换绑前查有没有未结业务）用的是**主库**连接，却查 `ord_industry_order_source`、`ord_pay_group`、`ord_store_order`、`ord_payment`、`ord_after_sale` 等一批交易库表。分库后它会报缺表，补这次的迁移也救不了。

### 1.3 列写法

规范是时间 `datetime`、金额 `_amount`。不符合的：

| 表 | 金额 | 时间（现为 bigint 毫秒） |
|---|---|---|
| `ord_payment_resolution` | `amount_minor` | 无 |
| `ord_status_log` | 无 | `at` |
| `ord_create_intent` | 无 | `next_attempt_at` |
| `ord_industry_order_source` | 无 | `params_expires_at`、`next_recovery_at` |
| `ful_verify_log` | 无 | `at` |
| 建议不建的三张 | 无 | 无 |

**建议照原样建**（§6 第 5 项）。现场的表已经是这个写法，而 `IF NOT EXISTS` 遇到已有的表会跳过：这次改列名，新库和现场就成了两种结构，同一份代码只能对上一种。要改应另写一份迁移，两边一起改，并同时改实体。

### 1.4 另外查出的缺表

方法：重放交易库迁移得到建出的表，再从 174 个交易库、商品 Mapper 的实体与注解 SQL，以及直接拿交易库连接的手写 SQL 里取表名，两边相减。没有 Mapper XML。拼接出来的表名只人工看了几个类，可能有漏。

| 组 | 表 | 会不会碰到 | 做法 |
|---|---|---|---|
| 自提核销 | `ful_verify_log` | **会**，每次核销都写。现场有，2 行 | **并入这次** |
| 旧人工收款单 | `ord_manual_service_admission` | 只在看、退旧的人工收款单时读；这种单不再新建，空库里不会有 | 不建 |
| 团购代收 | `ful_group_pickup` | **会**：只要有团，团列表与开团就要查它。**现场也没有**，拼团在现场同样会报错 | 等定（§6 第 8 项） |
| 分拣 | `ful_batch` | 运营端分拣页。现场也没有 | 不建，随 `ord_fulfillment` 归并定 |
| 餐饮结账与退菜 | `fnb_settlement`、`fnb_settlement_item`、`fnb_charge_intent`、`fnb_business_share_plan`、`fnb_return`、`fnb_return_item`、`fnb_return_action`、`fnb_return_amendment` | 开餐饮就会 | **已补进 V24**（§2.6） |
| 餐饮套餐与加料 | `fnb_bundle`、`fnb_bundle_group`、`fnb_bundle_choice`、`fnb_modifier`、`fnb_modifier_component` | 不会。已并入商品表 `prd_bundle_*`、`prd_spec_*`，代码不再读写（[TDD-餐饮F1商品并入prd](TDD-餐饮F1商品并入prd.md) §8） | **不建**，已从名单去掉 |
| 餐饮餐牌与外卖渠道 | `fnb_menu_channel_binding` | 只有餐牌绑了外卖渠道，或直接调绑定接口时 | 不建。启用外卖渠道时改用 V1 已有的 `chn_connection`、`chn_resource_mapping`（§2.6） |
| 旧权益支付 | `ord_ent_authorization`、`ord_ent_source_decision`、`ord_ent_service_order` | 只有旧权益入口 | 不建 |
| 行业计价 | `ord_pricing_fee_rule`、`_revision`、`_scope`、`_application`、`_advice`、`_reconciliation`（前缀同为 `ord_pricing_fee`）、`ord_pricing_funding_source`、`ord_manual_price_adjustment` | 行业试算带费用、人工改价时；带费用的行业单开发票也会读 | 不建，等启用行业试算时一起定。12-23 批准不建的五张里没有这几张 |
| 积分退款 | `ord_points_refund_execution`、`ord_points_refund_binding` | 普通退款会读，没建时读作空表，不报错。写只在退积分单时发生，积分抵扣还没启用 | 不建，见下 |
| 旧退款 | `ord_refund_execution` | 只剩旧实体挂名，没找到读写它的语句 | 不建 |
| 渠道订单 | `ord_channel_import`、`ord_channel_policy`、`ord_channel_quote`、`ord_channel_admission_guard`、`retail_channel_import_guard`、`retail_channel_order_source`、`retail_channel_party`、`rtl_channel_selection`、`rtl_channel_selection_revision`、`rtl_channel_selection_command`、`rtl_channel_selection_draft` | 只有渠道单；渠道开关默认关 | 不建，启用渠道时一起定 |
| 旧候选库的规格取值 | `prd_spec_value_usage` | 开关默认关，给旧候选库用；已定并入 `prd_spec_usage` | 不建 |
| 支付沙盒 | `sandbox_sku_sale` | 开关默认关，验证用的临时表 | 不建 |
| 渠道接入 | `cim_*` 18 张 | 开关默认关；另有自己的迁移 `db/commerce-integration` | 不建，归哪个库另定 |

**`ord_points_refund_execution` 单独说明**（会员营销线的真 MySQL 测试也报了它）：

- 用到它的不止一条语句，交易库的 Mapper 里有 14 条：10 条在查询或条件里读它，其中包括每次退款记账都执行的两条更新；4 条往里写。读的由 `AbsentTables` 改成空表，写的缺表时会失败。
- **归属**：积分余额和流水归支付库。这张表记的不是积分账，是「这笔退款的积分退到哪一步」，属于退款义务，应并入交易库已有的 `ord_refund_obligation`（`kind='POINTS'`），所以交易库和支付库都不补建它。
- 用户 2026-12-23 已批准[不建](审查单-交易库-行业履约与定价五张表-2026-12-23.md)。启用积分抵扣前，要先把写入改到 `ord_refund_obligation`。

现场有而迁移建不出的旧表还有 18 张（预约、旧结账等），现在没有代码在交易库数据源下用它们，不处理。

### 1.5 影响面

- 生产不跑这条迁移：`shop.trade.flyway.enabled` 默认关，现场由人执行脚本。合入后现场没有变化。
- 会受影响的是从零建库和跑交易库迁移的测试。
- `MemberMarketingSplitDatabaseMysqlTest` 会临时补这几张表，补之前先查有没有，所以 V23 不会弄坏它；它名单里已建的几张由会员营销线自己删。

## §2 方案

### 2.1 迁移

任务里写的下一个号 V22 已被 `V22__pricing_definition_versions.sql` 用掉，**这次用 V23**。2026-12-24 查过本机全部分支、已取到本地的远程分支和各工作树，没有别的线占用；真正写之前再查一次。

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-core/src/main/resources/db/n_trade/V23__order_runtime_tables.sql` | 5 条 `CREATE TABLE IF NOT EXISTS`，没有 `ALTER`、没有数据 |
| 修改 | `docs/technical/design/schema/ddl/flyway-drift-allowlist.tsv` | 见 §2.4 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/arch/TradeTablesInMigrationTest.java`、`backend/known-trade-tables-not-migrated.txt` | 见 §2.5 |
| 修改 | `RefundCouponScopeServiceImpl` 及其单元测试 | 读同一个开关 `shop.refund.closure.enabled` |

已有同名表但结构不同的库，迁移会跳过、不报错、不修正。所以现场要先按 §2.3 核对。

回退：新库里这 5 张没有数据时可以直接删表；已有数据的不删。

### 2.2 照什么结构建

| 表 | 结构来源 |
|---|---|
| `ord_create_intent` | `deploy/ume/v2-166-release/41-trade-missing-order-tables.sql`，其中 `ck_counter_intent_party` 换成 `53-trade-food-party-intent.sql` 的条文 |
| `ord_industry_order_source` | 同一份 41 号脚本 |
| `ful_verify_log` | `15-pickup-verify-log.sql` |
| `ord_status_log`、`ord_payment_resolution` | 主库迁移 V1＋V402、V412＋V646 合成，见下 |

41 号脚本是主库迁移全部跑完后导出的结果，与代码实体的列一致。53 号放宽的是餐饮散客单（没有会员号）的写入，结构用户 12-23 已批准，现场还没执行。不带上它，新库里餐饮散客单会被约束拒绝。

```sql
CREATE TABLE IF NOT EXISTS `ord_status_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `sub_order_no` varchar(64) NOT NULL,
  `status` varchar(24) NOT NULL,
  `label` varchar(64) DEFAULT NULL,
  `operator_type` varchar(16) NOT NULL DEFAULT 'SYSTEM',
  `operator_no` varchar(64) DEFAULT NULL,
  `at` bigint NOT NULL,
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `aggregate_type` varchar(16) NOT NULL DEFAULT 'ORDER',
  `aggregate_no` varchar(64) DEFAULT NULL,
  `event` varchar(32) DEFAULT NULL,
  `from_status` varchar(24) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_sub_order` (`sub_order_no`,`at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='订单状态时间线，只追加';

CREATE TABLE IF NOT EXISTS `ord_payment_resolution` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `pay_no` varchar(64) NOT NULL,
  `payment_no` varchar(64) NOT NULL,
  `user_no` varchar(64) NOT NULL,
  `source_user_no` varchar(64) DEFAULT NULL,
  `source_pay_no` varchar(64) DEFAULT NULL,
  `amount_minor` bigint NOT NULL,
  `currency` varchar(8) NOT NULL,
  `pay_channel` varchar(32) NOT NULL,
  `trade_no` varchar(128) NOT NULL,
  `reason` varchar(32) NOT NULL,
  `status` varchar(32) NOT NULL,
  `refund_no` varchar(64) DEFAULT NULL,
  `tenant_no` varchar(32) NOT NULL DEFAULT 'MAIN',
  `created_at` datetime NOT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `updated_at` datetime NOT NULL,
  `updated_by` varchar(64) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `deleted` tinyint NOT NULL DEFAULT '0',
  `origin_out_trade_no` varchar(64) DEFAULT NULL,
  `refund_error_code` varchar(128) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ord_payment_resolution` (`pay_no`,`payment_no`),
  KEY `idx_ord_payment_resolution_status` (`status`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='线上异常收款，并入收款记录后删除';
```

### 2.3 现场上线前的只读核对

由人在交易库（`n_trade_full`）执行，只读。结果与 §2.2 的结构逐项比：缺表就按审查单流程另出脚本；结构不同先停，不自动改。

```sql
SELECT DATABASE();

-- 1 表在不在：预期 5 行
SELECT table_name, table_collation, table_comment FROM information_schema.tables
 WHERE table_schema = DATABASE() AND table_name IN
 ('ord_create_intent','ord_status_log','ord_industry_order_source','ord_payment_resolution','ful_verify_log');

-- 2 列：预期列数 37、13、42、22、10
SELECT table_name, ordinal_position, column_name, column_type, is_nullable, column_default, collation_name
  FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name IN
 ('ord_create_intent','ord_status_log','ord_industry_order_source','ord_payment_resolution','ful_verify_log')
 ORDER BY table_name, ordinal_position;

-- 3 主键、唯一键、索引
SELECT table_name, index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
  FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name IN
 ('ord_create_intent','ord_status_log','ord_industry_order_source','ord_payment_resolution','ful_verify_log')
 GROUP BY table_name, index_name, non_unique ORDER BY table_name, index_name;

-- 4 约束：预期 ck_counter_intent_party、ck_counter_intent_stage 两行；
--   allows_food 为 0 表示 53 号脚本还没执行
SELECT t.constraint_name, c.check_clause LIKE '%FOOD%' AS allows_food
  FROM information_schema.table_constraints t
  JOIN information_schema.check_constraints c
    ON c.constraint_schema = t.constraint_schema AND c.constraint_name = t.constraint_name
 WHERE t.table_schema = DATABASE() AND t.table_name = 'ord_create_intent';

-- 5 不建的三张：预期 0 行
SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()
   AND table_name IN ('ord_refund_coupon_scope','ord_ent_order_use','ord_ent_payment_seal');
```

### 2.4 与设计 DDL、比对闸门对齐

**5 张都不加进 `ddl/05-n_trade.sql`，在闸门白名单登记为「迁移独有表」。** 两个原因：

- 实体生成器照这份文件给每张表生成实体与 Mapper，会和现有手写的重复；`ord_status_log`、`ful_verify_log` 没有全套审计列，生成器会直接报错退出。
- 它们的目标都是并入别的表，本来就不在设计里。

| 表 | 白名单处置 | 说明 |
|---|---|---|
| `ord_industry_order_source`、`ord_payment_resolution`、`ful_verify_log` | 尚未实施 | 分别等并入 `ord_store_order`、`ord_payment`、`ord_fulfillment` |
| `ord_create_intent`、`ord_status_log` | 改设计 | 用户定长期留交易库，设计 DDL 以后要补 |

`ddl-target` 的白名单同样登记。`gen-trade-entities.py`、`gen-target-ddl.py`、`gen-trade-design-test-schema.py` 的产物都不应变化，跑 `--check` 确认。主库测试建表脚本早已有这几张，也不变。

**V7、V8、V19 建的 6 张零售表也已补登（2026-12-24）**：`ord_pos_hold`、`ord_cash_shift`、`ord_cash_entry`、`ord_cash_count`、`ord_day_close`、`ord_payment_exception_notice`。它们建表时没登记，闸门因此一直是红的。

- 处理与上面 5 张相同：不进 `ddl/05-n_trade.sql`，登记为「迁移独有表」。这几张已有手写的实体或 SQL，进设计 DDL 会再生成一份重复的。
- 6 张都长期留在交易库，不并入别的表，所以处置是「改设计」。
- 目标形态 `ddl-target/05-n_trade.sql` 已有前 5 张，那份白名单只补 `ord_payment_exception_notice` 一张。

### 2.5 守住以后不再缺

`TradeTablesInMigrationTest`，纯读源码，不起 Spring、不连库：

1. 重放 `db/n_trade` 的建表、删表、改名，得到迁移建出的表。
2. 找出所有实现 `TradeTableMapper`、`TradeSqlMapper`、`ProductTableMapper` 的接口（含行业插件），从实体 `@TableName` 与注解 SQL 取表名；直接注入交易库连接的类取 SQL 字面量里的表名。连接由别处传进来的，已知的（零售渠道选品）写在测试里。
3. 用到而没建的，必须在名单文件里，每行写表名与原因。没登记就失败；登记了但已建出或已没人用，也失败，名单因此只会变短。

名单初始内容就是 §1.4 不建的那些，加上 §1.1 不建的三张。守不住的：运行时拼出来的表名，以及列对不对得上。

### 2.6 餐饮结账与退菜（V24）

`V24__food_settlement_and_return.sql` 建 8 张表。条文取自 `deploy/ume/food-tables/03-n_trade_full-create.sql`（用户 2026-12-22 批准），逐字相同，只多了 `IF NOT EXISTS`。`TradeTablesInMigrationTest` 比对两份文本，改了一份另一份没跟上就失败。

- **现场**：仍由人执行 `03`，这条迁移不在现场跑（`shop.trade.flyway.enabled` 默认关）。`03` 没有 `IF NOT EXISTS`：先跑 `03` 再跑 V24 没有影响，反过来 `03` 会报表已存在。
- **比对闸门**：8 张在两份白名单登记「尚未实施」，它们的目标是并入订单、售后与付款（`db-split-manifest.csv`）。
- **套餐与加料 5 张不建**：已并入商品表。新代码用到的 `prd_bundle_group`、`prd_bundle_choice`、`prd_spec_dim`、`prd_spec_value`、`prd_spec_usage` 都在 V1，正式库也已经有。
- **`fnb_menu_channel_binding` 不建**：代码还在（绑定接口、餐牌定义与发布），但餐牌没绑渠道时不读它，三端也没有页面调绑定接口。它记的是「哪张餐牌对应外卖平台的哪家店」，`chn_connection` 记平台门店、`chn_resource_mapping`（`object_type='MENU'`）记餐牌，两张都已在交易库。启用外卖渠道前把读写改过去，再删旧实体。

## §5 对账三 · 实现 → 需求（测试）

开发期只跑新增或改到的单元测试类。

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 | `TradeTablesInMigrationTest#orderRuntimeTablesAreMigrated` | 过 |
| AC2 | `TradeSchemaMysqlTest`：已有的 `ord_create_intent` 数据与结构不变 | 过（2026-12-24，本机 MySQL 9.7） |
| AC3 | 同上：餐饮散客一行写得进，别的行业写不进 | 过（同上） |
| AC4 | `TradeTablesInMigrationTest#everyTradeTableIsMigratedOrRegistered`、`#scannerFindsTablesInEveryPlace` | 过 |
| AC5 | `RefundCouponScopeServiceImplTest`：先红后绿；`RefundObligationStorageTest` 一起跑 | 过 |

V24：`TradeTablesInMigrationTest#foodTablesMatchTheApprovedScript` 比文本；`TradeSchemaMysqlTest` 比空库跑完迁移与 `03` 建出来的完整建表语句，并核对已有的表和数据不变。两条都过。

迁移本身能在 MySQL 上从 V1 跑到 V23：比对闸门在临时库里执行过。

## §6 用户决定

用户 2026-12-24 答复：八项**都按建议**。

| # | 要定的 | 建议 | 另一种选法与代价 |
|---|---|---|---|
| 1 | `ord_create_intent`、`ord_status_log`、`ord_industry_order_source` 与 `ful_verify_log` 建进 V23 | **建** | 不建：新库不能下单、付款、取消、核销，要等三处归并都做完 |
| 2 | `ord_payment_resolution`：12-22 定的方案里写过「现场没有就不要再补建，把并表提前」 | **过渡建**。那句话针对的是现场没有，而清单显示现场有；并表还没做，代码仍在用 | 不建：把「收款统一」余下步骤提到前面做，在那之前新库处理不了异常到账 |
| 3 | `ord_refund_coupon_scope`，与 [12-24 审查单](审查单-顾客地址与券范围-2026-12-24.md) 是同一个决定 | **甲：不建，改成退款闭环开关开着才写** | 乙：建表，给一个从没开过的开关存数据，现场也要补建 |
| 4 | `ord_ent_order_use`、`ord_ent_payment_seal` | **不建** | 整组 5 张一起建，才能启用旧权益支付 |
| 5 | 列写法 | **照原样建**，以后另写迁移统一改 | 现在就改：现场已有的 5 张要同时改列、改代码、停机换包 |
| 6 | `ord_create_intent`、`ord_status_log` 的长期去处。拆库清单说前者「不建表」、后者「并入统一审计」，对照表说前者「补进交易库」、后者「先留」 | **都长期留交易库**：前者有占货恢复数据，后者要与订单同事务 | 以后移走：不影响这次先建 |
| 7 | 餐饮散客约束用放宽后的条文 | **用** | 用原条文：新库要再手工跑 53 号脚本 |
| 8 | `ful_group_pickup`：拼团要不要用 | **先不建，单独定拼团开不开**；开的话与现场一起补 | 现在并进 V23：新库的拼团能用，现场仍报错，除非另出脚本 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-24 | 第一步：查清现状，写本篇，等 §6 |
| 2026-12-24 | §6 定；第二步实现 |
| 2026-12-24 | 餐饮线补 V24：结账与退菜 8 张；套餐与加料 5 张已并表，从名单去掉 |
