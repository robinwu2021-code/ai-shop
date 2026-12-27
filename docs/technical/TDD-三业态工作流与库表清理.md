# TDD · 三业态工作流与库表清理

状态：已实现，基于 v2@6b9c4f8cf7，2026-12-27。范围为本地实现与验证。

## §0 需求与落点

| 验收项 | 依据 | 落点 |
|---|---|---|
| AC1 从原始需求与实现串起零售、餐饮、美业正逆向 | [工作流](../v2/04-工作流.md)、[统一订单](../requirements/PRD-统一订单与开票资料.md) §五、[餐饮需求](../requirements/餐饮系统-完整需求文档.md) §五至六、[美业矩阵](../requirements/美业系统-多端功能矩阵.md) §三 | 流程图、步骤、业务键与 Mapper 索引 |
| AC2 查不合规范字段和重复存储 | [命名与字段规范](design/数据库设计/02-命名与字段规范.md) §3–4、[11 月基线](design/数据库设计/数据库v2/03-Review.md) | 逐库逐表清单、逐字段例外、按业务写权审查 |
| AC3 清除冗余且不丢存量 | [餐饮切库](TDD-餐饮点餐表换行业库.md) §2–4、FoodIndustryTables.retired() | 餐饮单库新增 V53，空表清理，有数据保留。交易库独立时拦截私有迁移 |
| AC4 按清理后的表对齐 Mapper | [餐饮分库脚本](../../deploy/ume/food-tables/README.md) §1、[美业对账](美业-功能接口库表对齐.md)、[零售对账](零售-功能接口库表对齐.md) | 行业库外送及渠道四表、同事务的购物车、启动校验、三线表路由核查 |

## §1 现状与影响面

11 月快照保留。现行结构以模块迁移和分库安装脚本为依据，目标 DDL 单列。交易 V23 已建行业来源，V24 已建八张餐饮结账退菜表。预约以行业库为准。餐饮私有历史迁移仍建退役表，分库可选外送和渠道的建表稿指向行业库，原 Mapper 和事务仍用主库。只换表名会让地址和购物车版本分两次提交。

采用按流程核实写权后删除空表的方案。单凭同名、估算行数或静态零引用删表无法保护历史数据。保留历史 Flyway、外部库存与支付、现有功能开关和接口。不在共享环境执行 DDL。

## §2 实施计划

### Task 1: 三业态流程与迁移、Mapper 对账

- [x] 从三份需求、节点清单、服务和 Mapper 还原三条流程及共享交易。图、审查和逐表逐列数据放在 design/数据库设计/数据库v2/ 下。
- [x] 在 scripts/test-workflow-db.py 和 food-core 的 FoodPrimaryDatabaseTest、FoodIndustryDatabaseTest 先复现旧表仍创建、分库路由错误。使用隔离 MySQL 9 与 JDK 21。
- [x] scripts/review-workflow-db.py 复用 check-ddl-vs-flyway.py 重放，提取真实字段、索引与映射，按库名限定对象。核对同名异库、可空唯一键、毫秒时间、金额与状态、按需表。
- [x] food-core 的 db/industry/food 新增 V53，验证旧表缺失、已有行、首次建库、重放。更新 FoodSchemaValidator、版本断言、DDL 差异登记。旧表有历史时保留，后续归档另行处理。
- [x] 修改 FoodIndustryTables、DiningChannelMappers、DiningDeliveryMapper 与同名装配，随购物车走行业事务。验证关开关可缺表，开开关必须在行业库，交易与行业职责不串库。
- [x] 按影响跑 Python、MySQL 9、Maven、SQL 方言与登记检查，核对变更后单独提交。

### 实施中补充的证据

- AC3 同名专题表的商品句柄已指向交易 V11。会员 V17 仅在确认为旧版结构、主从列序与唯一键一致、无交易单表且主从两表同时为空时清除。任何历史行都保留，手工搬数脚本仅对保留的来源适用。
- AC4 RefundExecutionMapper 只需显式 SQL。取消对旧 ord_refund_execution 的通用绑定，保留积分协议与 ord_refund_obligation 现金记录。图片回收使用 ind_config_revision.policy_version_no。
- AC2 Mapper 扫描新增绑定导出，限定名按类解析。旧扫描将 DishOwnership.OWNER 解析为其他类的权限词，产生 SQL 误报。

- 复核 AC3 时增加分库防误迁。主库兼交易库的旧部署保留显式私有迁移。交易库独立时拒绝 MIGRATE，完整三库仅按脚本校验。V17 先比对两表列序与业务唯一键再查空。
- AC2 补验 ddl-standard.py。三份行业建表稿中，美业过敏提醒、工单码、加项的 15 处字段与规范不符。增加美业 V16、BeautySchemaCheck、BeautySchemaMigrationIT 与行业夹具，并将复制工单号的 open_key 同步扩至 64。先验证旧行版本、长编号和毫秒，再核对设计形态。版本默认改零，已有值和过敏提醒服务显式初版不改。

- AC2、AC3 按索引有序列核对重复存储。交易 V26 只在 ord_store_order 的普通 idx_pickup_code 与唯一键完全同列同序且有效时删除普通索引。保留唯一键及所有仅前缀重合的索引。同步现行 DDL、测试建库及目标规则，测试缺索引、列序漂移、重复执行。08 清单增加历史建表文件与复核建议。

## §5 验收

| 验收 | 实测结果（本机 MySQL 9.7、JDK 21） |
|---|---|
| AC1 | [04 流程图与节点](design/数据库设计/数据库v2/04-三业态工作流.md) 经 test_diagram_and_review 核对，与 SVG 节点集合一致，19 个节点关联 193 张表。重放验证节点中的库表全部存在 |
| AC2 | [07 审查结论](design/数据库设计/数据库v2/07-清理与Mapper复核.md) 对照 05、06、08 清单。test_field_review 覆盖规则，test_beauty_upgrade_preserves_revision_and_accepts_full_order_no 验证 V16 的历史值、长编号及毫秒。14 库 467 表，10,881 列中 4,008 列待核。review-workflow-db.py --check 重算一致 |
| AC3 | test-workflow-db.py 共 10 项通过。test_private_upgrade、test_topics_only_removed_from_empty_legacy_member 及 retiredTablesKeepHistoryButEmptySiblingsDisappear。私有 V52 升至 V53，临时空库减少 69 张，缺表不重建，含行表仍可查。会员 V16 升 V17 的空库减少两张，主表或明细有行、混合结构、缺表均跳过。两段 SQL 均重放两次 |
| AC4 | 餐饮、退款及图片引用 46 个 Java 定向测试通过，无跳过。含 industryMappersResolveOnTheNewIndustryDatabaseAndPrimaryNoLongerHoldsThem 的实体读、eachMapperWritesAndRollsBackInItsOwnDatabase 的三库提交与回滚、FoodPrimaryDatabaseTest 的开关及约束、FoodServerPrimaryDatabaseTest 的版本、图片引用和退款存储。扫描留 75 条三库待核记录，分支限制见 07 §四 |

Maven 使用 food-embedded、food-verify、commerce-embedded、food-commerce-embedded、retail-commerce-embedded 组合，覆盖 shop-core、food-core、food-web、food-server 与 shop-app 相关用例。SQL 方言检查无新增，三库 DDL 差异 96 处均有登记，无过期项。未跑全仓或线上端到端，未执行共享库 DDL。升级须停旧写入、核对原库四表及历史，步骤见 07 §二。

美业在 beauty-embedded 下验证 BeautySchemaMigrationIT（含 beautyFlywayBuildsTheDesignShapeOnAnIndustryDatabaseWithoutBeautyTables）、CustomerAllergyIT、WorkOrderPassIT、ItemProposalIT。三库分离使用 splitDeploymentNeverRunsPrivateMigrationEvenWithV52History，重复索引使用 test_trade_removes_only_equivalent_pickup_index。脚本入口见 [07 §五](design/数据库设计/数据库v2/07-清理与Mapper复核.md)。

补充核对 MemberSchemaMysqlTest 和 TradeSchemaMysqlTest 各自的 emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined。新会员库两张专题表均不存在，存量库写入一条专题后升级，主从表和原值都保留。餐饮扩大回归先跑完 28 个主库用例，56 个跨域用例中有 4 个在测试建库阶段被旧宴会表 ALTER 拦住。移除该语句后，按失败方法复跑 8 个用例（含参数化分支）均通过。不同批次有重叠，不将次数累加为一次全量回归。

### 验收输出摘录

Python 与临时 MySQL 9

```text
..........
----------------------------------------------------------------------
Ran 10 tests in 17.423s

OK
```

工作流清单重算

```text
75 项映射待核
14 库，467 表，10881 列，4008 列待核，主链 193 表
```

三库结构登记

```text
  n_trade         19 处差异
  n_member        3 处差异
  n_industry      74 处差异

差异 96 处；未登记 0；白名单过期 0。
```

餐饮、退款、媒体和宿主

```text
[INFO] Tests run: 19, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 22, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

美业迁移、过敏提醒、服务单码与加项

```text
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

会员与交易空库及存量库

```text
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

餐饮跨域中断后的定向复跑

```text
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

## §6 实现对账

对照 §2，工作流文档和生成脚本对应 AC1–2，V53、V17、V26、行业和交易设计、差异登记及生成器对应 AC3。餐饮配置、实体路由、交易退款、媒体引用及配套测试对应 AC4。测试 V13 逐字镜像分库安装稿 02，未更改生产旧版本迁移。

**偏差说明**　美业 V16 是复核字段标准时定位的可独立迁移项。存量上补毫秒可能重建表，运行前检查维护窗口。V26 对应清理重复存储，设计规则同步移除已执行的索引项。重出目标形态时一并同步了基线在 n_base 的金额改名规则和 n_common 现有发号表的设计文档，这两库未增加迁移。行业、交易测试建库随设计稿同步，餐饮 V2 去掉已退役表的 ALTER。美业形态比较延用既有字符集前缀归一化，覆盖 MySQL 重建表后给状态常量附加的 _ascii，仍对照列排序、约束表达式和业务枚举。

### 代码与设计提交统计

```text
17cf4be097 按零售、餐饮、美业工作流核对 V2 库表，保护存量并校正行业与退款映射
 .../java/ai/neargo/shop/food/config/DiningDeliveryAutoConfiguration.java    |    5 +-
 .../java/ai/neargo/shop/food/config/FoodChannelOrderAutoConfiguration.java  |    3 +-
 .../src/main/java/ai/neargo/shop/food/config/FoodIndustryTables.java        |    9 +-
 .../main/java/ai/neargo/shop/food/config/FoodPersistenceConfiguration.java  |    2 +-
 .../src/main/java/ai/neargo/shop/food/config/FoodSchemaValidator.java       |    4 +-
 .../src/main/java/ai/neargo/shop/food/mapper/DiningChannelMappers.java      |   14 +-
 .../src/main/java/ai/neargo/shop/food/mapper/DiningDeliveryMapper.java      |   10 +-
 .../src/main/resources/db/industry/food/V53__retire_empty_food_tables.sql   |   51 +
 .../test/java/ai/neargo/shop/food/scenario/FoodCrossDomainDatabaseTest.java |    3 +-
 .../java/ai/neargo/shop/food/scenario/FoodFirstTradeMapperDatabaseTest.java |   24 +-
 .../test/java/ai/neargo/shop/food/scenario/FoodIndustryDatabaseTest.java    |   13 +-
 .../src/test/java/ai/neargo/shop/food/scenario/FoodPrimaryDatabaseTest.java |   46 +-
 .../food-core/src/test/resources/arch/main-datasource-mappers.txt           |    4 -
 .../src/test/resources/db/n_industry/V13__delivery_and_channel.sql          |  121 ++
 .../src/test/java/ai/neargo/shop/food/scenario/FoodServerDatabase.java      |    3 +-
 .../java/ai/neargo/shop/food/scenario/FoodServerPrimaryDatabaseTest.java    |    2 +-
 .../main/java/ai/neargo/shop/food/config/FoodMediaRefAutoConfiguration.java |    2 +-
 .../java/ai/neargo/shop/food/config/FoodMediaRefAutoConfigurationTest.java  |    2 +-
 .../shop-app/src/test/java/ai/neargo/shop/arch/MediaRefCoverageTest.java    |   10 +-
 .../src/test/java/ai/neargo/shop/scenario/FoodEmbeddedStartupIT.java        |    3 +-
 .../src/main/java/ai/neargo/shop/trade/order/entity/OrdRefundExecution.java |    4 +-
 .../main/java/ai/neargo/shop/trade/order/mapper/RefundExecutionMapper.java  |    7 +-
 .../src/main/resources/db/n_member/V17__retire_empty_topic_copies.sql       |   31 +
 .../src/test/java/ai/neargo/shop/media/MediaAssetQueryPortTest.java         |    8 +-
 .../neargo/shop/trade/order/refund/policy/RefundExecutionStorageTest.java   |    5 +
 docs/technical/TDD-三业态工作流与库表清理.md                                |   50 +
 docs/technical/design/schema/ddl/06-n_industry.sql                          |   24 -
 docs/technical/design/schema/ddl/flyway-drift-allowlist.tsv                 |   90 +-
 docs/technical/design/数据库设计/数据库v2/04-三业态工作流.md                |   50 +
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv               |  468 +++++
 docs/technical/design/数据库设计/数据库v2/06-字段审查.tsv                   | 3884 +++++++++++++++++++++++++++++++++++
 docs/technical/design/数据库设计/数据库v2/07-清理与Mapper复核.md            |   69 +
 docs/technical/design/数据库设计/数据库v2/08-Mapper待核.tsv                 |   76 +
 docs/technical/design/数据库设计/数据库v2/workflow-db.svg                   |  153 ++
 scripts/check-mapper-schema.py                                              |   30 +-
 scripts/gen-retail-ddl.py                                                   |    2 +
 scripts/review-workflow-db.py                                               |  184 ++
 scripts/test-workflow-db.py                                                 |  103 +
 38 files changed, 5385 insertions(+), 184 deletions(-)
```

```text
9f76acca0d 加固分库与专题迁移保护，统一美业服务字段并移除零售重复索引
 .../src/main/java/ai/neargo/shop/beauty/config/BeautySchemaCheck.java       |   2 +-
 .../src/main/resources/db/industry/beauty/V16__align_service_fields.sql     |  25 ++
 .../test/java/ai/neargo/shop/beauty/scenario/BeautySchemaMigrationIT.java   |  11 +-
 .../beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql    |  56 ++---
 .../beauty-core/src/test/resources/db/n_trade/V1__trade_design.sql          |   1 -
 .../src/main/java/ai/neargo/shop/food/config/FoodSchemaValidator.java       |   8 +-
 .../src/test/java/ai/neargo/shop/food/scenario/FoodPrimaryDatabaseTest.java |  32 +++
 .../food-core/src/test/resources/db/n_industry/V1__industry_design.sql      |  56 ++---
 .../food-core/src/test/resources/db/n_industry/V2__industry_supplement.sql  |   1 -
 .../shop-app/src/test/java/ai/neargo/shop/config/MemberSchemaMysqlTest.java |   7 +-
 backend/shop-app/src/test/resources/schema-trade-design-mysql-test.sql      |   1 -
 .../src/main/resources/db/n_member/V17__retire_empty_topic_copies.sql       |  28 ++-
 .../src/main/resources/db/n_trade/V26__drop_duplicate_pickup_index.sql      |  19 ++
 docs/technical/TDD-三业态工作流与库表清理.md                                |  23 +-
 docs/technical/design/schema/ddl-target/01-n_base.sql                       |   2 +-
 docs/technical/design/schema/ddl-target/02-n_common.sql                     |   7 +
 docs/technical/design/schema/ddl-target/changes.tsv                         |   2 +-
 docs/technical/design/schema/ddl-target/rules.json                          |   2 -
 docs/technical/design/schema/ddl/05-n_trade.sql                             |   1 -
 docs/technical/design/schema/ddl/06-n_industry.sql                          |  32 +--
 docs/technical/design/schema/retail-ddl/food-industry-tables.sql            |  26 +-
 docs/technical/design/数据库设计/字段/01-平台基础库.md                      |   2 +-
 docs/technical/design/数据库设计/字段/02-基础能力库.md                      |  12 +
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv               | 482 ++++++++++++++++++------------------
 docs/technical/design/数据库设计/数据库v2/06-字段审查.tsv                   | 179 +++++++++++--
 docs/technical/design/数据库设计/数据库v2/07-清理与Mapper复核.md            |  43 +++-
 docs/technical/design/数据库设计/数据库v2/08-Mapper待核.tsv                 | 152 ++++++------
 docs/technical/库表目标形态-迁移与改名清单.md                               |  10 +-
 scripts/gen-retail-ddl.py                                                   |   9 +-
 scripts/review-workflow-db.py                                               |  54 +++-
 scripts/test-workflow-db.py                                                 |  76 +++++-
 31 files changed, 838 insertions(+), 523 deletions(-)
```
