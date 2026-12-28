# TDD · 三业态三表联查整改

## §0 需求与验收

遵循 [上轮处置方案](design/数据库设计/数据库v2/12-三表联查与整改.md)。本轮基线 96cf380ac9 的 11 清单按原顺序编号 1–50。验收为单条 SQL 至多三表、零新增豁免、数据一致性及分批性能验证，不涉及共享库变更。

验收按 §2 的 AC1–AC5 执行。AC1 对应 F2–F4，AC2 对应 B1、B3–B5，AC3 对应 R1、F3、S1、S5–S6，AC4 对应平台 S1。AC5 由脚本、预推送和逐项清单核对。表名和查询入口按 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 的原涉及表及文件列查阅。

## §1 设计

优先在同一事务内按范围批取、用业务键缓存，避免逐行补读。保留租户、主体、门店、数据权限和软删过滤，分页前确定过滤和排序。权限不得跨请求缓存。涉及履约和支付的条件写先锁定相同事实、核对版本，保持并发互斥。不得通过包装视图、改名或漏扫规避上限。

## §2 实施计划

- [x] AC1 餐饮 13–34，优先按份、行、批次和原单追溯账单归属，再处理出品。验证并桌拆份、空单、订单状态与营业日。
- [x] AC2 美业 1–12，预约资源时段、履约原子写、交易绑定及售后重查。验证状态、时间边界、并发旧版本、缺失可选行。
- [x] AC3 交易 35–41，迁店阻断、商品快照、原支付和促销分摊、结账与渠道履约。验证退款、金额、排序及重复回调。
- [x] AC4 授权与门店 42–50，分段读取授予范围及门店主体，验证停用、撤权和跨店。
- [x] AC5 复跑严格扫描和库表清单，按原编号保留逐项去向。在本机 MySQL 9、Java 或等价夹具对照数据、SQL 次数和耗时。

## §3 兼容与回退

不创建业务表。若确需改字段，先在本节记录写入方、回填及回退依据。无公共接口和权限码变更。执行环境为独立工作树和本机测试实例。

## §4 验证口径

用原始结果集和业务断言校验。SQL 严格检查覆盖语句及原始片段。性能区分本机样本与生产吞吐，记录样本量、是否预热、测量范围及退化。

补充 AC3。部分 SQL 常量包含枚举，扫描只保留完整可展开常量时漏掉退款列表 page 和 legs。补查 51、52 按业务范围缓存退款义务主键，保留原分组、紧急状态和游标。扩展只作用于联查原文核对，不能将部分 SQL 当成可执行语句。

## §5 验收与复测

在 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 追溯基线文件、位置、原表、改写和测试组。第 1–50 项按 96cf380ac9 原始记录保留。第 51、52 项为枚举常量遮住的退款列表，单列补查。[11 现状](design/数据库设计/数据库v2/11-联查超限.tsv) 由生成器输出，只剩表头。没有新增存储字段、跨请求授权缓存或共享库操作。

|验收项|改动及代表性断言|实际运行|
|---|---|---|
|AC1|餐饮行业库。DiningBatchQueryServiceTest.splitPortionsFilterBeforePagingAndReadOncePerGroup 验证先按份归属再分页。CheckAmendmentGuardTest.lockedEvidenceKeepsMembershipVersionsOrderAndNullsAfterPortionMoves 核验锁定读。ProductionConsumptionListMapperTest.sameTimeReceiptsKeepIdOrderAndDoNotReloadSourcesPerDish 验证同时间排序及来源复用。HandoverReportsTest.limitAppliesAfterRemovingAlreadyReportedAndMissingHandovers 核验补报续查|17 类 468 例，464 通过，4 个并发用例另在 MySQL 通过。原生复测组 50/50 含 18 MySQL 和 32 H2，数量有交叠|
|AC2|美业行业库。BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 与 dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources 覆盖缺失项目、跨批去重与排序。ServiceTaskPersistenceIT.splitWritesRequireIndustryTransactionEvenIfAnotherDatabaseHasOne 和 closeKeepsAllocationAndParticipationLockedUntilCommit 覆盖错库事务、持锁与条件写|MySQL 9.7.4 四轮 64、28、27、21，去重 83 例，失败及跳过均为 0|
|AC3|交易库。ThreeTableTradeMysqlTest.batchFacts 校验 100 笔样本的表归属、金额、退款时间边界和查询次数。渠道缺表用连接级临时表模拟，验证来源版本不符、缺父记录、CAS 重放。PosSaleCanonicalMysqlTest.linksStableLinesAndReportsCommittedActivityWithPaymentTimeMembership 校验支付时会员快照和行分摊。StoreRefundListTest.pagesNeitherRepeatNorSkip 验证分页|交易核心选测 85 例通过。迁店 30 例涵盖孤单、同主体兄弟店、归档和缺表。应用层另跑 StoreOrderProjectionTest.dineBatchFollowsItsBill 和 backfill|
|AC4|平台与网关。MerchantSnapshotQueryTest.operatorDecisionUsesOneRepeatableReadConnection 校验 3 次同连接读取。chainStoresAvoidPerStoreQueriesAndRejectPreparingBindings 校验 64 店查询总数不超过 5 次。65 条岗位登录与账号列表合计不超过 4 次。探针分成两组，回滚不进入共享缓存|H2 定向 26 例通过。独立运营库 64 点权限 100 次判定共 200 次 SELECT、120 ms，移除目录点后拒绝|
|AC5|WorkflowTest.test_incomplete_constant_does_not_hide_join 验证外部枚举不再掩盖表名。DispositionTest.test_ledger 核对原编号与去向，test_join_budget 要求 11 空、预推送严格模式生效。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 对照历史缺表|Python 两组各 11 例通过。无新增 SQL 方言。严格检查原 50 → 补查后 52 → 0|

### 性能与数据一致性

本机回环连接，单位为毫秒。SQL 条数为整个样本的数据库请求次数，与一条 SQL 的表数分开。不同测试组的连接、缓存和负载不同。以下为同组对照，不外推生产吞吐。

|场景|SQL 旧→新|旧版中位|新版中位|观察|
|---|---:|---:|---:|---|
|餐饮当前桌筛选，100 批|4→7|33.864|29.413|复用纯当前账单的筛后数量及本页归属证据|
|餐饮扣料，40 条取第二页 20 条|124→10|385.101 / 430.801|91.394 / 79.783|反序复测同方向，移除逐条补读|
|餐饮补报，3 批候选，H2|1→3|3.079 / 1.538|1.851 / 5.007|样本小、波动大，无法确认加速|
|美业占用 400、使用 400、逾期 40，另有 70 条缺预约|3→9|21.50 / 20.77|35.96 / 37.02|缺预约后续取，事务和往返有额外成本|
|美业 400 送审候选、100 绑定|2→6|17.40 / 22.74|25.10 / 47.48|保留全局前 N，多个候选批次需逐批核对|

餐饮预热 5 次测 11 次。美业按旧、新、新、旧各预热 1 次测 11 次。美业低效计划曾使绑定查询耗时超过一秒，已调整为按任务主键读取并指定绑定版本索引。17 份 EXPLAIN 中绑定和送审均命中预期索引，任务 13 次主键范围、2 次租户索引、2 次大范围全扫。送审复查的成本仍随符合条件的任务数增长。后续可按真实租户的候选数量分位数评估送审号索引，或在同事务维护待复查投影。时段看板可按门店、资源和营业日缓存稳定的人员资料。占用释放、撤销和履约状态仍需读当前事务事实。

交易用 96cf380ac9 的已编译 Mapper 和新版运行同一套 ThreeTableTradeMysqlTest 数据，固定数据库会话时钟，重复旧、新、新、旧、旧、新。每次独立建库重放 V1–V27，单连接，清 MyBatis 一级缓存，预热 5 次，测 31 次。各取 3 轮中位数及各轮 P95 的中位数。7 组返回记录排序规范化后 6 轮完全相同，另以用例断言顺序、跨店、退款与回调。

|场景，每组 100 条|SQL 旧→新|中位 旧→新|P95 旧→新|
|---|---:|---:|---:|
|账单查未付点菜单|1→2|3.207→3.944|5.573→5.561|
|已付账单反查|1→2|7.765→6.698|10.604→11.834|
|SKU 类目|1→2|2.673→3.462|6.224→5.324|
|原支付来源|1→2|3.819→4.364|5.514→5.954|
|退款列表取 50 条|1→2|3.152→4.123|6.169→5.683|
|退款明细|1→2|4.462→4.538|8.884→6.175|
|POS 无报价行|1→3|4.289→6.317|7.432→8.442|

POS 每 256 单批读，有报价时每批增加一次分摊查询。金额按原行、报价号和单号隔离。先在库内按售后原行聚合，防止优惠与退款相乘。退款列表的范围缓存随日期区间内退款义务数增长，大店长区间需关注参数数量及内存。未引入异步同步或新索引。

### 可复验范围

在仓库根目录将 MySQL 9 的 bin 放入 PATH，运行以下命令。预推送以 HEAD 为准。检查统计不同物理表，另拦截同一片段 3 个及以上 JOIN。动态分支取可见表的并集，部分常量展开不算作成功 PREPARE。扫描不能证明运行时所有拦截器改写及任意动态字符串。独立 V2 加载旧协议夹具前的 49 项与 08 登记一致。旧协议夹具仅说明映射能对上。

```sh
python3 scripts/test-workflow-db.py
python3 scripts/test-v2-disposition.py
python3 scripts/review-workflow-db.py --check --compat
python3 scripts/workflow_joins.py --strict
node scripts/check-sql-portability.mjs
```

原生测试仅在独立本机实例运行。ThreeTableTradeMysqlTest 使用已重放交易迁移的空库，设置 TRADE_V2_MYSQL_URL 指向 127.0.0.1 的 3308 或 3309 端口及 cm_trade_v2_ 前缀的库，凭据变量同 TradeMapperPrepareNativeTest。应用测试用 SHOP_TEST_DB=mysql 和 SHOP_TEST_MYSQL_URL 单独建库，服务器会话时区要支持 JVM 的 Asia/Shanghai。共用开发库不执行测试脚本。

### 实跑摘录

最后一次合并运行由 shop-core、shop-merchant、food-core、shop-app 依次输出，共 155 例，和分批结果有重叠。MySQL 初次建测试库缺少时区数据，给临时实例导入 Asia/Shanghai 后 19 条投影测试全部通过，含历史回填。日志中的 food down 来自测试主动模拟餐饮不可用，验证交易已提交和补扫恢复。交易原生 202 条失败是 09 已列出的缺表映射展开项，测试核对集合完全相等。392 条因参数等原因未能直接预编译。全仓扫描 478 个 Mapper、1851 条语句，有 448 条静态预编译未判定，不能解读为全部 SQL 可执行。

```text
sample unpaid n=100 sql=2 median=1.944ms p95=2.876ms
sample paid n=100 sql=2 median=2.549ms p95=3.258ms
sample sku n=100 sql=2 median=1.556ms p95=2.272ms
sample refund n=100 sql=2 median=2.270ms p95=3.533ms
sample heads n=50 sql=2 median=2.157ms p95=2.367ms
sample legs n=100 sql=2 median=2.418ms p95=3.292ms
sample pos n=100 sql=3 median=3.250ms p95=3.488ms
[INFO] Tests run: 85, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1383 failed=202 undecided=392
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
Ran 11 tests in 19.648s
Ran 11 tests in 3.010s
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10881 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
三表上限检查，存量及候选 0，本次阻断 0
✓ 没有新增的方言依赖
```

## §6 实现对账

AC1、AC2、AC3、AC4 分模块提交。AC5 额外增加 SQL 常量解析和退款两处检查，归档原记录后预推送不再接受历史基线。一律按请求或事务缓存，未改数据库契约。下列为各实现提交的 git show --stat 输出。本节验收文字另行提交。

```text
9b0ae91297 餐饮按批解析账单归属、交接与扣料，单条查询限制为三表
 .../java/ai/neargo/shop/food/mapper/DiningBatchQueryMapper.java     | 135 ++++++--------
 .../src/main/java/ai/neargo/shop/food/mapper/DishOwnership.java     | 119 +++++++++++--
 .../ai/neargo/shop/food/mapper/FoodBusinessOperationsMapper.java    | 150 ++++------------
 .../src/main/java/ai/neargo/shop/food/mapper/FoodMappers.java       | 287 ++++++++++++++++--------------
 .../ai/neargo/shop/food/mapper/FoodProductionEvidenceMapper.java    |  10 ++
 .../src/main/java/ai/neargo/shop/food/mapper/JdbcDishOwnership.java | 144 +++++++++++++++
 .../src/main/java/ai/neargo/shop/food/mapper/ServiceFormMapper.java |  24 ++-
 .../shop/food/service/impl/CheckBusinessGuardServiceImpl.java       |   4 +-
 .../neargo/shop/food/service/impl/DiningBatchQueryServiceImpl.java  |  34 +++-
 .../shop/food/service/impl/ProductionConsumptionServiceImpl.java    | 200 ++++++++++++---------
 .../ai/neargo/shop/food/service/support/ProductionSourceQuery.java  |   9 +-
 .../ai/neargo/shop/food/scenario/BusinessCloseEvidenceTest.java     |   3 +-
 .../java/ai/neargo/shop/food/scenario/CheckAmendmentGuardTest.java  |  60 ++++++-
 .../test/java/ai/neargo/shop/food/scenario/CheckServiceTest.java    |  12 +-
 .../ai/neargo/shop/food/scenario/DiningBatchQueryServiceTest.java   |  36 +++-
 .../src/test/java/ai/neargo/shop/food/scenario/FoodReadBudget.java  |  44 +++++
 .../test/java/ai/neargo/shop/food/scenario/HandoverReportsTest.java |  18 +-
 .../ai/neargo/shop/food/scenario/OrderOperationsAcceptanceTest.java |   1 +
 .../shop/food/scenario/ProductionConsumptionListMapperTest.java     |  23 +++
 .../shop/food/scenario/ServiceEntitlementPersistenceTest.java       |  13 +-
 20 files changed, 856 insertions(+), 470 deletions(-)

686224181a 美业时段和交易按批读取，履约在行业库锁定校验后按版本更新
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 219 +++++++++--
 .../neargo/shop/beauty/config/BeautyPersistenceConfiguration.java   |   2 +
 .../src/main/java/ai/neargo/shop/beauty/mapper/BeautyMappers.java   | 625 ++++++++++++++++++++----------
 .../shop/beauty/service/impl/ServiceTaskWorkflowServiceImpl.java    |   2 +-
 .../neargo/shop/beauty/service/impl/TradeExceptionServiceImpl.java  |  10 +-
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java | 124 ++++++
 .../ai/neargo/shop/beauty/scenario/ServiceTaskPersistenceIT.java    |  36 ++
 7 files changed, 774 insertions(+), 244 deletions(-)

8228de964c 按账单、订单行与页缓存拆分交易查询，锁定渠道履约来源并覆盖退款列表
 .../ai/neargo/shop/platform/port/StoreRelinkHostFactsPortImpl.java  |  22 ++--
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  37 +++++-
 .../java/ai/neargo/shop/trade/mapper/PosActivitySaleMapper.java     | 168 +++++++++++++++++-------
 .../java/ai/neargo/shop/trade/mapper/StoreRefundListMapper.java     |  58 +++++++--
 .../java/ai/neargo/shop/trade/order/mapper/DineBatchMapper.java     |  75 +++++++++--
 .../java/ai/neargo/shop/trade/order/mapper/StatusCasMapper.java     |  27 ++--
 .../ai/neargo/shop/trade/order/transition/TradeStatusWriter.java    |  13 +-
 .../neargo/shop/trade/service/impl/PosSaleCanonicalMysqlTest.java   |   4 +-
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java | 208 ++++++++++++++++++++++++++++++
 docs/technical/TDD-三业态三表联查整改.md                            |  27 ++++
 10 files changed, 537 insertions(+), 102 deletions(-)

dfbd4ce8eb fix(access): 在同一事务快照内分批核对商户授权、连锁和履约范围
 .../java/ai/neargo/shop/gateway/core/end/GatewayEndRuntimes.java    |  19 ++-
 .../java/ai/neargo/shop/gateway/iam/resource/JdbcResourceStore.java |  55 ++++--
 .../main/java/ai/neargo/shop/merchant/mapper/MerchantMappers.java   | 197 ++++++++++++++--------
 .../main/java/ai/neargo/shop/merchant/mapper/ReachMatchMapper.java  |  29 ++--
 .../ai/neargo/shop/merchant/port/MemberOperatingScopePortImpl.java  | 124 +++++++++++---
 .../main/java/ai/neargo/shop/merchant/reach/ReachSnapshotCache.java |  60 ++++---
 .../java/ai/neargo/shop/merchant/service/impl/StoreRoleGrants.java  |  63 +++++--
 .../ai/neargo/shop/merchant/port/MerchantSnapshotQueryTest.java     | 267 ++++++++++++++++++++++++++++++
 8 files changed, 647 insertions(+), 167 deletions(-)

fcdc3a8f7a 三表检查展开部分 SQL 常量并严格拦截全部超限，归档逐项整改依据
 .githooks/pre-push                                             |  6 ++--
 docs/technical/design/数据库设计/数据库v2/11-联查超限.tsv      | 50 ----------------------------------
 docs/technical/design/数据库设计/数据库v2/12-三表联查与整改.md | 10 ++++---
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv  | 53 ++++++++++++++++++++++++++++++++++++
 scripts/check-mapper-schema.py                                 | 28 ++++++++++++++++++-
 scripts/test-v2-disposition.py                                 | 10 ++++---
 scripts/test-workflow-db.py                                    | 11 ++++++++
 7 files changed, 106 insertions(+), 62 deletions(-)
```
