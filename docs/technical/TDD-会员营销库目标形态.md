# TDD · 会员营销库目标形态（约束、金额列、时间列）

> 状态：三批都已实现，未部署 · 2026-12-24 · 档位：1（动库表）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 库-14；[库表目标形态清单](库表目标形态-迁移与改名清单.md)；[列写法约定与规则](design/schema/ddl-target/README.md)
> 边界：对外 JSON 字段名不变；V1 冻结；不改其他库；现场由 root 执行，本文没有连任何现场库。

## 0 需求与验收

| AC | 验收 | 落点 | 批 |
|---|---|---|---|
| AC1 | 业务编号和代码依赖的组合在正式库里有唯一键，键里的列非空 | `V13__target_constraints.sql` | 一 |
| AC2 | `updated_at` 统一 `datetime(3)`，自动更新，存量值不变 | 同上 | 一 |
| AC3 | 每条约束前有只读核对语句；有脏数据时能查出来，硬跑会停下且不丢行 | 同上 | 一 |
| AC4 | 现有写入都还能写：改券出新版本、一个活动多个顾客、待发触达没有触达号 | 同上，Java 逻辑不改 | 一 |
| AC5 | 测试建表与 V13 一致 | `schema-test-extra.sql`、`schema-mysql-test.sql` | 一 |
| AC6 | 金额列统一 `_amount`，接口字段名不变 | `V14__amount_columns.sql` | 二 |
| AC7 | 毫秒时间列换成 `datetime(3)`（UTC），存量换算不丢，接口仍收发毫秒 | `V15__time_columns.sql` | 三 |
| AC8 | 程序没写的列有默认值，与测试建表一致 | `V16__column_defaults.sql` | 补 |

不做：待迁出的 `rvw_*`、`prd_topic*` 5 张表；设计评审里没有提的可空列（见 §1 末）。

## 1 现状与差异

任务清单写的「42 张表、223 项」是储值合并前的数。以 V1–V12 跑完的结构为准重新比，是 **36 张表、145 项**：

| 批 | 内容 | 项数 |
|---|---|---:|
| 一 | 唯一键、索引、非空 | 45 |
| 一 | `updated_at`：`timestamp` → `datetime(3)` | 35 |
| 二 | 金额列改名 | 41 |
| 三 | 毫秒 `bigint` → `datetime(3)` | 24 |

已被后来的迁移做掉或删掉的不再列：`mbr_member` 的键与非空（V5）、`mbr_favorite` 唯一键（V4）、储值旧表 `sv_account` 等 7 张（V11 换了新结构）。

### 第一批逐表（V13）

| 表 | 唯一键 | 索引 | 非空 |
|---|---|---|---|
| `pmt_activity` | `uk_pmt_activity_no`(活动号)，原来是普通键 | | 活动号 |
| `pmt_activity_version` | 已有 | | 租户、版本号、活动号、版本序号 |
| `pmt_reservation` | 已有 | | 租户、预留号、预留类型 |
| `pmt_quota` | 加 `uk_quota_no`(租户, 额度号)、`uk_quota_target`(租户, 对象类型, 对象号, 维度, 用户)；去 `uk_budget` | 去 `ix_quota_target` | 左列全部；用户号默认空串 |
| `ent_template` | `uk_template` 换成 `uk_template_version`(租户, 版本号) | `ix_template_no`(租户, 模板号) | 租户、模板号、版本号 |
| `ent_issue_batch` | `uk_batch` | | 租户、批次号 |
| `ent_grant` | `uk_grant` | | 租户、发放号 |
| `ent_instance` | `uk_instance`、`uk_grant_unit` | | 租户、券号、发放号、第几张 |
| `ent_ledger` | `uk_ent_entry`、`uk_asset_seq` | | 租户、流水号、券号、序号 |
| `ent_usage` | 已有 | | 租户、使用记录号 |
| `mbr_level_rule` | `uk_mbr_level_rule_version`(租户, 版本号) | 规则号、范围两条 | 租户、规则号、版本号 |
| `mbr_setting` | `uk_mbr_setting_entity`(租户, 主体) | | 主体号 |
| `mbr_reach_log` | `uk_mbr_reach_no`(触达号)、`uk_mbr_reach_task_member`(任务, 会员) | 频控、待发两条 | 会员号 |
| `sv_issuer`（没有代码读写） | `uk_sv_issuer_version`、`uk_sv_issuer_version_no` | 范围一条 | 租户、发行方号、版本号 |

这 14 张和另外 21 张同时换 `updated_at`：`ent_use_intent`、`mbr_brand_audience_snapshot`、`mbr_favorite`、`mbr_member`、`mbr_member_source`、`mbr_member_tag`、`mbr_reach_task`、`mbr_segment`、`mbr_store_profile`、`mbr_tag`、`mkt_attribution`、`pmt_activity_scope`、`pmt_auto_coupon_rule`、`pmt_brand_cost_rule`、`pmt_brand_cost_source`、`pmt_enrollment`、`pmt_group`、`pmt_group_member`、`pmt_invite`、`pmt_platform_subsidy`、`sv_issuer_store_access`。

### 与原目标不同的地方

原目标的三条照做会让现有功能写不进去，已改目标：

| 原目标 | 会坏什么 | 改成 |
|---|---|---|
| `ent_template`(租户, 模板号) 唯一 | `CouponTemplateServiceImpl#revise` 改券时用同一个模板号插新版本 | (租户, 版本号) 唯一 |
| `pmt_quota`(租户, 活动号) 唯一 | `PmtActivityParticipantMapper` 给每个顾客插一行，都带活动号，第二个顾客就报错 | (租户, 对象类型, 对象号, 维度, 用户) 唯一 |
| `mbr_reach_log.reach_no` 非空 | `ReachRecipientMapper#insertCandidates` 先插待发行，发出时才有号，跳过的行一直没有 | 保持可空；加了唯一，空值不参与比较 |

多做的：键里其他列也补非空（MySQL 唯一键不比较空值，不补等于没加）；`pmt_quota` 加额度号唯一。

### 依赖唯一键的写入点

| 写入点 | 以前 | V13 之后 |
|---|---|---|
| `MemberGradeServiceImpl` 首次发布等级规则，捕获重复键 | 正式库没有这个键，两人同时发布会留两份 | 后到的提示冲突 |
| `MemberServiceImpl#saveSettings` 首次保存 | 并发会留两行 | 后到的那次报重复键，重试即成功 |
| 发券、卖次卡、邀请奖：发放号由来源算出 | 靠先查后插 | 重复执行被 `uk_grant` 挡住 |
| `PmtActivityBudgetMapper`、`PmtActivityParticipantMapper` 建额度行 | 靠先锁总量行排队 | 同上，唯一键兜底 |
| `ScheduledReachServiceImpl` 圈人 | 靠任务状态 | 同一任务同一会员只有一行 |

### 留着没动，要另定

- 键里仍可空的列：`pmt_activity_scope` 的租户与版本号、`mbr_favorite` 各列、`mbr_store_profile` 会员号等。目标里没列，部分有意可空。
- `pmt_brand_cost_rule` 正式库没有编号唯一键，且 `BrandPromotionCostServiceImpl` 写的列名是 `rule_version_no`，正式库是 `version_no`，一跑就报错。品牌线暂停，恢复时一起修。
- H2 测试建表里很多编号列是 64 位，正式库是 32 位；本批没有逐列收窄。
- `mkt_attribution_rule.updated_at` 是 `datetime`，约定允许，不改。

## 2 设计

### 契约变化

- **库表**：`db/n_member/V13__target_constraints.sql`。列名都不变，新旧程序都能跑在 V13 的结构上，可以先执行脚本再换包。
- **库表**：`db/n_member/V14__amount_columns.sql`。41 个金额列改名，类型、可空、取值都不变。**新旧程序不能同时跑**：停机，执行脚本，换包，再启动。要退回旧包，得先把列名改回去。
- **库表**：`db/n_member/V15__time_columns.sql`。24 个毫秒列换成 `datetime(3)`，存 UTC。同样**新旧程序不能同时跑**，和 V14 放在同一次停机里做。
- **库表**：`db/n_member/V16__column_defaults.sql`（2026-12-24，分库验收查出）。5 张表的租户号改成非空、默认 `MAIN`，另外 42 列补默认值，不动列名，新旧程序都能跑。漏了默认值时，商家建的活动 `tenant_no`、`owner` 是空的，报价找不到，一单都不减。执行后这些进行中的活动会开始生效，脚本开头第 1 条核对先列给业务看。
- 端点、权限码、词条、配置：无。

### 怎么执行

1. 次卡交付收尾没有用到库表，这份脚本用 V13，接在 V12 后面。
2. 脚本里每条 `-- 核对：` 先单独跑，都应当没有结果。有结果先处理数据，留哪一行由业务定，脚本不替人决定。
3. 会话时区用数据库默认的，不要另设。`timestamp` 换 `datetime` 按会话时区取值，要和程序现在读到的一样。
4. 每张表一条 `ALTER`，中途报错时前面的表已改好；处理完数据，从报错那张表的 `UPDATE` 起接着跑。
5. 空租户号补 `MAIN`，`pmt_quota` 总量行的空用户号补空串（代码按空串找）；补值不改 `updated_at`。

### 模块设计

| 文件 | 变化 |
|---|---|
| `db/n_member/V13__target_constraints.sql` | 新增 |
| `design/schema/ddl/07-n_member.sql` | 跟到 V13 |
| `design/schema/ddl-target/rules.json` | 去掉已落地的会员营销库约束规则；去掉失效的 `rfq_request.locked_price`（交易库 V11 已改，留着生成器跑不起来） |
| 目标 DDL、`changes.tsv`、两份字段文档、改名清单 | 重新生成 |
| `schema-test-extra.sql` | `pmt_quota`、`pmt_reservation` 跟到 V13；`mbr_reach_log` 加任务加会员唯一 |
| `schema-mysql-test.sql`、`schema-product-test.sql` | 重新生成 |
| `MemberSchemaMysqlTest` | `TOUCHED_TABLES` 改为取 V1 全部表（V13 几乎每张都改） |
| `MemberTargetSchemaMysqlTest` | 新增 |
| `PmtActivityParticipantMapper` | 只改注释 |

### 第二批怎么改的

- 实体字段跟着列改名（`totalSpentMinor` → `totalSpentAmount`），出入参对象和接口 JSON 字段名（`xxxMinor`）不动，两边在原来的赋值处对上。
- 手写 SQL 换列名；返回给记录类的别名（如 `AS amount_minor`）不动。
- `pmt_brand_cost_source.total_minor` 改了名，同一服务里的核算单、事实两张表不在本库范围，列名不变。
- 测试建表：`schema-test-extra.sql` 末尾统一改名，`pmt_quota`、`pmt_reservation` 直接按新名建。
- 不改的：旧主库的触发器和一次性盘点、对账、割接脚本（`scripts/member-marketing-inventory.sql`、`scripts/sql/stored-value-*`），它们只对旧主库的列名。

### 第三批怎么改的

- 迁移照交易库 V11：旧列改名 `_ms`、加新列、从固定的 UTC 起点按毫秒相加、去旧列并把 11 个索引加回。会话时区不影响结果，`updated_at` 不动。脚本开头有 24 条核对，查出不是正常毫秒时间的值。
- 实体字段换成 `LocalDateTime`；接口、出入参、事件仍是毫秒，只经 `UtcTime` 换算，不用 JVM 默认时区。
- 条件构造器的参数不受编译器检查，24 列的比较和赋值已逐处核对；字符串列名的两处（`MemberLevelServiceImpl` 的 `occurred_at`、`AttributionPortImpl` 的 `at`）也改了。
- 活动规则摘要仍按毫秒算，存量活动的版本摘要不变。
- 以前写 0 表示「还没发」的触达任务，换算后是 1970-01-01，接口仍返回 0。
- `backend/scripts/job-backlog-check.sql` 的团购、触达两条改按 `datetime` 比，要在 V15 之后用。

### 第二、三批的影响面（静态统计，开工时再核）

| | 第二批 金额列 | 第三批 时间列 |
|---|---|---|
| 列 | 41（26 列有实体字段，15 列现在没有） | 24（都有实体字段） |
| 实体 | 14 | 13 |
| 主代码文件 | 约 56，其中写 SQL 的 10 | 约 49，其中写 SQL 的 10 |
| 测试文件 | 约 35 | 约 28 |
| 取值、赋值处 | 约 264 | 约 212 |
| 难点 | 机械改名；出入参对象不跟着改，保住 JSON 字段名 | 类型从 `Long` 变时间，接口仍要出毫秒，换算放在实体转出参这一处；过期、频控、到期扫描的比较 SQL 要逐条改 |

第二批只改名，新旧程序不能同时跑，脚本与换包同一次停机做。第三批照交易库 V11 的写法：旧列改名、加新列、按 UTC 起点换算、去旧列。
建议第三批比第二批单独留更多验证时间：改错时区不会报错，只会算错过期。

## 5 验证

用户 12-23 定：开发期只做基本单元测试，全部完成后统一做完整测试。真 MySQL 用例 12-24 在本机 3499 上跑过，结果见下表。

| AC | 核对 | 结果 |
|---|---|---|
| AC1、AC2 | V1–V12 加 V13 用 mysql 命令行在本机 9.7.4 从空库跑；结构与 `ddl/07` 逐列逐键比 | 通过；只差 `ent_ledger.biz_type` 一处旧注释 |
| AC1、AC2、AC3 | `MemberTargetSchemaMysqlTest`：先迁到 V13 之前，存量行、空值、更新时间保留；21 组脏数据逐组能被核对语句查出、迁移停下、行数不变 | 通过（28 条全过）。先有 8 条不过，都是用例的问题：数据没写必填列、按表名找报错信息、没排除不改的 `rvw_*` |
| AC1 | `MemberSchemaMysqlTest`、`MemberScopeMergeMysqlTest`（空库与只记基线的存量库） | 通过（1/1、5/5） |
| AC4、AC5 | `ActivityOrderQuotaTest`、`ActivityParticipationTransactionTest`、`MerchantCouponTemplateFlowTest`、`MemberReachFlowTest`、`MemberGradeFlowTest`（H2） | 45 条全过 |
| AC6 | V1–V14 在本机 9.7.4 的临时空库按顺序跑 | 通过；跑前核对语句查出 41 列，跑后为空 |
| AC6 | 活动、券、触达、会员消费、储值、平台补贴等 36 个直接相关的测试类（H2） | 只有 `MemberMarketingWithoutLegacyTablesTest.counterOrderWithPublishedActivity` 一条不过；改动前的 v2（`0457bd22e6`）上同样不过，见 §6 |
| AC6、AC7 | `MemberTargetSchemaMysqlTest.everyTouchedColumnKeepsItsValueThroughV14AndV15`：动到的每张表放一行、每列都有值，V14、V15 执行后 41 个金额列、24 个时间列和其余各列都与执行前一致 | 通过 |
| AC7 | V1–V15 在本机 9.7.4 的临时库按顺序跑，V15 在 +8 会话时区下执行；结构与 `ddl/07` 比 | 通过；毫秒 1767225600123 换成 2026-01-01 00:00:00.123，空值仍空，`updated_at` 不变；负数能被核对语句查出 |
| AC7 | 会员、触达、归因、裂变、拼团、活动、平台活动、储值等相关测试类（H2），共 574 条，其中 24 条要真 MySQL、跳过 | 剩 3 条不过，改动前的 v2 上同样不过，见 §6 |
| AC7 | `MemberTargetSchemaMysqlTest.millisecondColumnsBecomeUtcTimes`；`CustomerReportingMysqlTest`、`MemberScopeMergeMysqlTest`、`FoodMenuPricePostpayNativeIT` 跟着改了 | 通过（1、7/7、5/5、10/10） |
| AC8 | `MemberTargetSchemaMysqlTest`：V16 后存量空值补齐、更新时间不动，新行带默认值；测试建表有的默认值正式库都有。`MemberMarketingSplitDatabaseMysqlTest`：分库跑通活动、券的下单、取消、退款 | 28/28、9/9 |
| 文档一致 | `check-ddl-vs-flyway.py --lib n_member --check`、`check-generated-docs.mjs` | 通过 |

`StoredValue*MysqlTest` 7/7、`MemberMarketingMysqlDualDatabaseTest` 5/5 也已跑过。最后统一测试时要补跑次卡、裂变、自动发券、平台活动的场景测试。
真 MySQL 用例要设 `COMMERCE_MYSQL_URL`、`COMMERCE_MYSQL_USER`、`COMMERCE_MYSQL_PASSWORD`，不设时会跳过，不算通过。

## 6 实现与设计的差异

- 设计之外多改了 `schema-product-test.sql`：它由设计 DDL 生成，三张表的 `updated_at` 跟着变。
- `ddl-target/05-n_trade.sql` 和交易库的字段文档也有改动：生成器此前因失效规则跑不起来，这次补上了交易库已落地的迁移，本批没有改交易库的表。
- `MemberMarketingWithoutLegacyTablesTest.counterOrderWithPublishedActivity` 期望减 150、实际减 100，合入前的 v2 就有，本批没有处理。
- 同样在 v2 上就不过、没有处理的还有 `OpsGrowthFlowTest.conflictPolicyDecidesAndLeavesTrace` 和 `SchemaSeedReplayTest`（测试建表重复执行时停在 `sv_account.user_no`）。后者修好以后，`schema-test-extra.sql` 里第一批的加约束和第二批的改列名也不能重复执行，要一起处理。
