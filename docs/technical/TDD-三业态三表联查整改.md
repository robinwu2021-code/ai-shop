# TDD · 三业态三表联查整改

## §0 需求与验收

遵循 [上轮处置方案](design/数据库设计/数据库v2/12-三表联查与整改.md)。本轮基线 96cf380ac9 的 11 清单按原顺序编号 1–50。验收为单条 SQL 至多三表、零新增豁免、数据一致性及分批性能验证，不涉及共享库变更。

初轮验收按 §2 的 AC1–AC5 执行。后续性能验收见 AC6–AC8，涉及美业 V17、V18 与交易 V28。AC1 对应 F2–F4，AC2 对应 B1、B3–B5，AC3 对应 R1、F3、S1、S5–S6，AC4 对应平台 S1。AC5 由脚本、预推送和逐项清单核对。表名和查询入口按 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 的原涉及表及文件列查阅。

**最新结果**　本机对照拆分前 96cf380ac9。合并后预约看板与逾期提醒组合 P50 降低 7.6%，已付复查与当前绑定组合降低 18.7%。交易 100 笔样本八个场景的 P50 降低 10.8%–80.6%。最终各组及 SKU 扩样的 P95 也低于基线。§5 保留初测波动、样本定义和各轮证据。未验证生产并发吞吐与触发器写放大。上线前按 §3 复核。

## §1 设计

优先在同一事务内按范围批取、用业务键缓存，避免逐行补读。保留租户、主体、门店、数据权限和软删过滤，分页前确定过滤和排序。权限不得跨请求缓存。涉及履约和支付的条件写先锁定相同事实、核对版本，保持并发互斥。不得通过包装视图、改名或漏扫规避上限。

## §2 实施计划

- [x] AC1 餐饮 13–34，优先按份、行、批次和原单追溯账单归属，再处理出品。验证并桌拆份、空单、订单状态与营业日。
- [x] AC2 美业 1–12，预约资源时段、履约原子写、交易绑定及售后重查。验证状态、时间边界、并发旧版本、缺失可选行。
- [x] AC3 交易 35–41，迁店阻断、商品快照、原支付和促销分摊、结账与渠道履约。验证退款、金额、排序及重复回调。
- [x] AC4 授权与门店 42–50，分段读取授予范围及门店主体，验证停用、撤权和跨店。
- [x] AC5 复跑严格扫描和库表清单，按原编号保留逐项去向。在本机 MySQL 9、Java 或等价夹具对照数据、SQL 次数和耗时。

### 性能复核与优化（起点 7eacc78c60）

目标是每组端到端查询耗时不高于拆分前 96cf380ac9，查询仍遵守三表限制。用原夹具在同实例按相同顺序与相同数据复跑，比较预热后中位数并报告 P95、查询数和差异。拒绝跨事务复用未核实的状态，保留读一致性和写锁。

- [x] AC6 预约占段与结算复查。先记录执行计划，再压缩批量读取，核对有效期、无效父记录、跨批排序及绑定版本。
- [x] AC7 交易七组。记录原始执行计划，减少冗余投影、重复参数和中间结果。核对会员、冲正、原单、类目、状态、金额与排序。仅在确需补索引时新增增量迁移。
- [x] AC8 用原夹具测交易及美业，严格三表扫描和库表检查回归。区分未达标项和已验证项。

## §3 兼容与回退

不创建业务表。若确需改字段，先在本节记录写入方、回填及回退依据。无公共接口和权限码变更。执行环境为独立工作树和本机测试实例。

### AC6 美业预约与结算

看板共用有效占用与已用时段的事务快照，按本次预约号、项目号缓存。逾期提醒在 rsv_booking_segment 维护有效占用的 source_appointment_no 和在用资源的 resource_personnel_no，优先消除跨页重复查询。变更与删除在原事务内同步。独立冲突检查只查所需时段字段，未释放未核销的 rsv_booking_unit 保留来源预约号。部署前回填并核对。

在 bty_service_submission 冗余有效工单门店 order_store_no、符合复查条件的工单创建时间 paid_opened_at、预付预约确认状态 prepay_confirmed。通过工单和预约写入时的同步维护，验证删除、冻结、跨店及并发。通过送审、任务、绑定单句复查，参加外部事务。切换前停相关写入并核对三列与父记录。若尚未恢复写入，回退要同时恢复备份、迁移历史及匹配的应用版本。若已恢复写入，先停写保全增量，再按[美业升级说明](../../deploy/ume/beauty-industry-cutover/README.md)处理，旧包会校验版本。

切换时须以有触发器权限的账号执行 V17、V18，并按[美业核对脚本](../../deploy/ume/beauty-industry-cutover/06-verify-read-scope.sql)确认 18 个触发器齐备、四类差异均为 0。预约占用、资源、开工及送审链路在迁移和核对期间均需停写。

### AC7 交易库 V28

- 在原单写入时，从已创建、支付号唯一的建单意图取点菜单批次，写入 ord_store_order.dine_idem_key。结账按租户、门店、先后顺序和该批次查，不跨店认领。ord_item 按来源批次与单号建索引。POS 在门店订单按租户、门店、受理方式与支付时间限定范围。
- ord_refund_obligation.entity_no、store_no 取同租户原门店订单的归属，缺失时不授权。订单号、建单幂等键、订单原始归属均属建单事实，业务流不改写。退款页仍由数据库统一聚合、过滤状态并截页。
- prd_goods.category_name 只用于收银快照。类目号全局唯一，商品新增、改类目时读取当前有效名称，类目新增、改名、删除、恢复时按类目号索引同事务刷新。保留旧版 changed_at 计算。300 行实测增加回表耗时，原 idx_goods 扩为按商品、市场、租户过滤的覆盖索引，保留商品号左前缀。
- 先在独立库验证存量回填和新增。部署须具备触发器权限，暂停相关写入直至回填核对结束。升级前备份数据、触发器和迁移历史，未开放写入时可恢复成套备份和 7eacc78c60 代码。恢复写入后需先停写、保护新增数据并前向修复。如需另行设计回退迁移，需同步恢复旧读取和版本校验，移除触发器、新增索引及四列，将 idx_goods 恢复为仅 goods_no。所有回填保持原 updated_at。

### 回填验收

在交易库执行以下只读核对。所有不一致数应为 0，缺失原单的退款义务不得出现主体或门店归属。若有不一致，先保留原读路径并定位缺失的来源、触发器或越过正常建单流程的手工写入。平台类目改名会写入关联商品，SKU 覆盖索引会增加改价成本。美业的开工与释放需要同步派生字段。正式上线前需在实际数据规模上复核写锁时长和索引空间。

```sql
SELECT COUNT(*) AS batch_mismatch
FROM ord_store_order s LEFT JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
WHERE s.order_kind='DINE_BATCH' AND NOT (CAST(s.dine_idem_key AS BINARY) <=> CAST(c.idem_key AS BINARY));

SELECT COUNT(*) AS refund_scope_mismatch
FROM ord_refund_obligation o LEFT JOIN ord_store_order s
  ON s.tenant_no=o.tenant_no AND s.store_order_no=o.store_order_no
WHERE NOT (s.entity_no <=> o.entity_no) OR NOT (s.store_no <=> o.store_no);

SELECT COUNT(*) AS category_mismatch
FROM prd_goods g LEFT JOIN prd_category c ON c.category_no=g.category_no AND c.deleted=0
WHERE NOT (CAST(g.category_name AS BINARY) <=> CAST(c.name AS BINARY));
```

## §4 验证口径

用原始结果集和业务断言校验。SQL 严格检查覆盖语句及原始片段。性能区分本机样本与生产吞吐，记录样本量、是否预热、测量范围及退化。

补充 AC3。部分 SQL 常量包含枚举，扫描只保留完整可展开常量时漏掉退款列表 page 和 legs。补查 51、52 初轮按业务范围缓存退款义务主键，V28 改为直接按退款义务上的原单归属筛选，保留原分组、紧急状态和游标。扩展只作用于联查原文核对，不能将部分 SQL 当成可执行语句。

## §5 验收与复测

在 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 追溯基线文件、位置、原表、改写和测试组。第 1–50 项按 96cf380ac9 原始记录保留。第 51、52 项为枚举常量遮住的退款列表，单列补查。[11 现状](design/数据库设计/数据库v2/11-联查超限.tsv) 由生成器输出，只剩表头。初轮未新增存储字段。性能复核新增的冗余列见 §3。无跨请求授权缓存或共享库操作。

|验收项|改动及代表性断言|实际运行|
|---|---|---|
|AC1|餐饮行业库。DiningBatchQueryServiceTest.splitPortionsFilterBeforePagingAndReadOncePerGroup 验证先按份归属再分页。CheckAmendmentGuardTest.lockedEvidenceKeepsMembershipVersionsOrderAndNullsAfterPortionMoves 核验锁定读。ProductionConsumptionListMapperTest.sameTimeReceiptsKeepIdOrderAndDoNotReloadSourcesPerDish 验证同时间排序及来源复用。HandoverReportsTest.limitAppliesAfterRemovingAlreadyReportedAndMissingHandovers 核验补报续查|17 类 468 例，464 通过，4 个并发用例另在 MySQL 通过。原生复测组 50/50 含 18 MySQL 和 32 H2，数量有交叠|
|AC2|美业行业库。BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 与 dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources 覆盖缺失项目、跨批去重与排序。ServiceTaskPersistenceIT.splitWritesRequireIndustryTransactionEvenIfAnotherDatabaseHasOne 和 closeKeepsAllocationAndParticipationLockedUntilCommit 覆盖错库事务、持锁与条件写|MySQL 9.7.4 四轮 64、28、27、21，去重 83 例，失败及跳过均为 0|
|AC3|交易库。ThreeTableTradeMysqlTest.batchFacts 校验 100 笔样本的表归属、金额、退款时间边界和查询次数。渠道缺表用连接级临时表模拟，验证来源版本不符、缺父记录、CAS 重放。PosSaleCanonicalMysqlTest.linksStableLinesAndReportsCommittedActivityWithPaymentTimeMembership 校验支付时会员快照和行分摊。StoreRefundListTest.pagesNeitherRepeatNorSkip 验证分页|交易核心选测 85 例通过。迁店 30 例涵盖孤单、同主体兄弟店、归档和缺表。应用层另跑 StoreOrderProjectionTest.dineBatchFollowsItsBill 和 backfill|
|AC4|平台与网关。MerchantSnapshotQueryTest.operatorDecisionUsesOneRepeatableReadConnection 校验 3 次同连接读取。chainStoresAvoidPerStoreQueriesAndRejectPreparingBindings 校验 64 店查询总数不超过 5 次。65 条岗位登录与账号列表合计不超过 4 次。探针分成两组，回滚不进入共享缓存|H2 定向 26 例通过。独立运营库 64 点权限 100 次判定共 200 次 SELECT、120 ms，移除目录点后拒绝|
|AC5|WorkflowTest.test_incomplete_constant_does_not_hide_join 验证外部枚举不再掩盖表名。DispositionTest.test_ledger 核对原编号与去向，test_join_budget 要求 11 空、预推送严格模式生效。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 对照历史缺表|Python 两组各 11 例通过。无新增 SQL 方言。严格检查原 50 → 补查后 52 → 0|

### AC6 美业复测

#### V17、V18 合入后的初测（fa7569aa56）

在独立 MySQL 9.7.4 上运行 [compare.sh](../../backend-plugins/shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh)。用 git show 加载 96cf380ac9 的 Mapper，同一 JVM、连接池和拦截器。更新统计信息后先对实际语句做 EXPLAIN，再预热 5 对、交替顺序测 201 对。表内为旧 → 新，单位毫秒，含 JDBC、映射、内存组装和样本断言。测试覆盖看板查询和逾期提醒的组合、已付复查和当前绑定的组合，未计入页面渲染和其他服务调用。

|场景|SQL|P50|P95|
|---|---:|---:|---:|
|占用 400、已用 400、逾期 40|3 → 3|4.235 → 4.076|7.065 → 5.282|
|延时与异常检查，含逾期提醒|3 → 3|4.392 → 3.890|7.560 → 6.821|
|400 送审候选取 30、当前绑定 100|2 → 2|3.453 → 2.825|15.619 → 10.025|
|每四对修改项目 SKU，看板|3 → 3|4.539 → 4.534|7.333 → 7.502|
|每四对修改绑定信息，结算|2 → 2|3.946 → 3.093|16.267 → 10.217|

原 V16 库配拆分前代码独立跑 201 次，看板 P50 / P95 为 5.559 / 8.920，结算为 4.256 / 29.831。上表采用同库交替以减少连接和运行环境差异。混合组在每四对查询前更新数据，耗时不包含变更本身。

执行计划中，看板先查占用和已用段，分别估算 400 和 470 行，资源命中唯一键，按相同投影归组后恢复份数。第二条批量取占用头、预约与项目，预约和占用头走唯一键。逾期提醒从 idx_rcs_overdue 覆盖索引查段，项目与预约用 eq_ref。已付复查在 idx_bty_submission_paid 范围扫描估算 51 行，按 idx_bty_binding_submission 估算每次 2 行，再用任务唯一键核对版本。当前绑定按工单取任务估算 50 行，绑定修订估算每次 2 行，再查送审唯一键。实际查询次数随看板批数增加。

BeautyBatchReadIT 的 spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 核对缺项目、无效父记录、看板共用快照，dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources 核对跨批去重和全局排序。readersSeeTheWholeOrderChangeOnlyAfterCommit 使用两连接核对提交前、回滚和提交后可见性。submissionFollowsParentScopeAndPreservesAudit 核对父单变更及审计信息。BeautySchemaMigrationIT.readColumnsBackfillFromSixteenWithoutChangingAudit 从 V16 升级并核对存量。基准每轮校验行数、关键字段或顺序，未对美业返回值逐列做全量比对。

#### 混合负载的进一步整改

初版每四对改一次 SKU 时，看板 P95 曾多 0.169 ms。扩大至三轮各 501 对时，看板 P50 为 4.629 → 4.461、7.568 → 7.646、5.190 → 5.324，P95 为 12.169 → 12.990、16.221 → 16.003、10.660 → 9.669。额外一轮 P50 为 4.526 → 4.302，P95 为 9.409 → 9.589。结算三轮 P50 为 5.486 → 4.540、4.881 → 3.959、4.923 → 3.986，P95 为 20.699 → 14.975、17.229 → 13.705、14.611 → 12.626。

用 MyBatis 拦截器拆分计时，看板第一条合并占用查询的中位耗时约 1.924 ms，整组约 4.025 ms。执行计划显示有派生表分组，二次分组时用资源主键替代资源编号与技师号两个字符串。两列都由同一资源主键唯一确定，按相同的预约占用、资源、项目、时间及份数还原。提醒在覆盖索引上先排除无来源预约的在用段。新增 BeautyBatchReadIT.boardKeepsBothResourcesForTheSameItemAndTime，核对同一项目、同一时段的两位技师分别保留 398 与 2 份。

用相同 compare.sh 及数据，单独复测看板，省略后续结算阶段，每轮独立重建行业库。每轮预热 5 对后各测 501 对。下表均为拆分前 → 最终版本，单位毫秒。

|混合看板|P50|P95|
|---|---:|---:|
|第一轮|4.355 → 3.988|6.911 → 5.504|
|第二轮|3.958 → 3.568|5.465 → 4.903|
|第三轮|4.059 → 3.657|5.503 → 5.075|

#### 最终合并回归

在合并后的工作树从源码重新编译，11 个美业测试类覆盖预约、延时、排程、异常、送审、结算、退款、支付、建库、迁移与事务。下方为 Maven 运行结果及单独执行美业核对脚本的结果。独立库先重放至 V16，写入工单、已绑定及未绑定送审、资源、预约占用、单元和在用段，再升级。第二次核对前变更技师、冻结工单、释放占用单元并软删占用头。数组首项为已安装触发器数，其余依次为已绑定、未绑定、在用段、占用单元差异数。

```text
[INFO] Tests run: 158, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
backfill ['18', '0', '0', '0', '0']
change ['18', '0', '0', '0', '0']
```

在 beauty-core 下执行 bash src/test/benchmark/compare.sh "$url" 501 后接 paired、direct 或 mixed，使用仅限本机的临时 MySQL 测试连接。同一数据下逐对交替执行两个版本，结果含每次查询的样本断言。下方为原始输出节选。

```text
perf paired booking old n=501 SQL=3 p50=4.022ms p95=5.656ms
perf paired booking new n=501 SQL=3 p50=3.717ms p95=5.476ms
perf paired paid old n=501 SQL=2 p50=3.225ms p95=11.199ms
perf paired paid new n=501 SQL=2 p50=2.622ms p95=9.412ms
perf direct booking old n=501 SQL=3 p50=4.272ms p95=6.200ms
perf direct booking new n=501 SQL=3 p50=3.755ms p95=5.717ms
perf mixed booking old n=501 SQL=3 p50=4.022ms p95=5.976ms
perf mixed booking new n=501 SQL=3 p50=3.667ms p95=5.390ms
perf mixed paid old n=501 SQL=2 p50=3.775ms p95=14.304ms
perf mixed paid new n=501 SQL=2 p50=2.951ms p95=10.122ms
```

### AC7 交易复测

在本机 MySQL 9.7.4 上分别重建 V1–V27 和 V1–V28。取 96cf380ac9 的四个 Mapper 与 2570549a9d 同 JVM 运行，两个独立连接使用相同的会话时钟与初始化数据。ThreeTableTradeMysqlTest.batchFacts 的七组之外，再增加所有订单带报价及会员状态、每单一个活动分摊的样本，保留退款和现金冲正。先用绑定实参的 EXPLAIN ANALYZE 验证计划。全字段对比，未指定同值顺序的集合按多重集比对，其余按实际顺序逐行比对。两种规模各三轮均一致。

每对交替执行旧、新，下一对交换顺序，每次清空 MyBatis 一级缓存。每轮 100 笔预热 42 对再测 171 对，300 笔预热 15 对再测 51 对。单位毫秒，取各轮中位数和 P95 的中位数。每格为拆分前 → 优化后，计时含 JDBC、映射与内存合并，旧版各一条 SQL。SQL 列是新版整次调用的请求数。

|场景|SQL|100 笔 P50|100 笔 P95|300 笔 P50|300 笔 P95|
|---|---:|---:|---:|---:|---:|
|未付点菜单|1|1.034 → 0.745|1.434 → 1.105|2.567 → 1.737|3.383 → 2.274|
|已付账单归属|1|4.033 → 0.929|4.521 → 1.122|31.546 → 2.386|33.391 → 2.891|
|SKU 快照|1|0.669 → 0.597|0.846 → 0.756|1.568 → 1.384|1.841 → 1.870|
|退款归属|1|1.112 → 0.690|1.407 → 0.885|3.157 → 1.950|4.151 → 2.251|
|退款页头（取 50）|1|1.042 → 0.867|1.262 → 1.086|1.987 → 1.505|2.410 → 1.716|
|退款明细|1|1.129 → 0.936|1.306 → 1.133|2.349 → 1.802|3.057 → 2.396|
|POS 无报价|2|1.837 → 1.532|2.137 → 1.883|4.028 → 3.309|4.651 → 3.986|
|POS 有报价、活动及退款|3|16.919 → 3.281|17.805 → 3.863|144.359 → 7.922|162.835 → 11.028|

300 笔 SKU 短测 P95 慢 0.029 ms，单独按相同流程扩大至三轮、每轮预热 150 对再测 601 对，三轮的两个统计量都低于旧值。P50 汇总 1.449 → 1.246，P95 汇总 2.050 → 1.765。未删除原始短测结果。独立库样本的绝对时间受统计信息、并发负载和数据分布影响，尤其是旧版报价相关子查询，不用作生产延迟上界。

- 餐饮原先按不同排序规则的支付号反复匹配建单意图。现在从点菜单按 idx_item_batch_order 覆盖查原行，再按 uk_store_order_no 查账单。原意图的 idem_key 最长 128，dine_idem_key 等宽保留原键，和来源批次按原二进制排序规则比较。
- SKU 从 idx_goods 按商品、市场、租户覆盖读取，消除每行一次类目查找。类目改名、软删、恢复、换类目、补建和物理删除均验证。退款来源直接按已同步归属过滤，在 100 家店、10,000 条义务的核对库中，主体、店和日期条件命中 idx_refund_store_time 范围扫描，读取 50 行。先回填各 5,000 条点菜单、商品和退款义务，再改名、补建类目和追加 5,000 条义务，§3 三项差异均为零。
- POS 用 idx_order_store_paid 限定付款区间。按订单和报价归属校验会员及活动，按行号归集优惠，按原行主键归集退款。约 512 行一批，同单不拆，验证一单 513 行及另 100 单。BatchNumberDriver 每条语句最多复用 16 种占位符组合，逐次绑定，超 512 个编号回退普通 foreach，不保存交易结果。并发、空集合与不同退款子集由 BatchNumberDriverTest 覆盖。
- TradeSchemaMysqlTest.emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined 通过空库与存量升级。混合库测试补齐新列和 MySQL 触发器。重新生成时把已有分账和状态日志补丁移出生成区，保留 H2 的 attempt_count 宽度。StoreOrderProjectionTest 19 例与 StoreRefundListTest 25 例通过。模块顺序为 shop-core、shop-merchant、food-core、shop-app，共 158 例。预编译基线用例按登记的独立库缺口比对，202 为语句失败数，不等于 49 个映射条目。

```text
[INFO] Tests run: 87, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1378 failed=202 undecided=387
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
backfill ['0', '0', '0']
writes ['0', '0', '0']
```

### AC8 全库与三表回归

用 MySQL 9.7.4 禁用 TCP 的临时实例从空库重放。行业库先加载公共设计与餐饮安装脚本，再由美业迁移按版本安装美业表及触发器。WorkflowTest.test_beauty_triggers_are_installed_once_from_migrations 防止先建附属于美业表的触发器，也检查不移除餐饮触发器。美业迁移至 V18，交易迁移至 V28，六张表增加十列，字段审查与 4,008 项分类清单没有新增待核项。未改历史豁免。Mapper 的 49 项只在旧协议兼容夹具下清零。原始扫描中的动态片段未全部判定，不能推断所有运行期参数均通过预编译。

以下为 test-workflow-db.py、test-v2-disposition.py、review-workflow-db.py --check --compat、workflow_joins.py --strict、SQL 方言、V2 文档、三份交易测试建库脚本的核对输出节选。最后两行分别为交易与行业的 check-ddl-vs-flyway.py --check 结果。

```text
Ran 12 tests in 18.555s
OK
Ran 11 tests in 3.057s
OK
三表上限检查，存量及候选 0，本次阻断 0
✓ 没有新增的方言依赖
✅ V2 文档守卫通过（70 份文档：断链 · 表名集合 · 自称数字 · 能力码 · 设计⇄真实 schema）
✓ MySQL 测试建表脚本是最新的
✓ 交易设计结构测试脚本与 05-n_trade.sql 一致
✓ 交易设计表段落与 05-n_trade.sql 一致（381 条）
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10891 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
差异 19 处；未登记 0；白名单过期 0。
差异 74 处；未登记 0；白名单过期 0。
```

### 初轮性能与数据一致性（7eacc78c60，供追溯）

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

初轮合并运行由 shop-core、shop-merchant、food-core、shop-app 依次输出，共 155 例，和分批结果有重叠。MySQL 初次建测试库缺少时区数据，给临时实例导入 Asia/Shanghai 后 19 条投影测试全部通过，含历史回填。日志中的 food down 来自测试主动模拟餐饮不可用，验证交易已提交和补扫恢复。交易原生 202 条失败是 09 已列出的缺表映射展开项，测试核对集合完全相等。392 条因参数等原因未能直接预编译。全仓扫描 478 个 Mapper、1851 条语句，有 448 条静态预编译未判定，不能解读为全部 SQL 可执行。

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

初轮 AC1、AC2、AC3、AC4 分模块提交。AC5 额外增加 SQL 常量解析和退款两处检查，归档原记录后预推送不再接受历史基线。一律按请求或事务缓存，未改数据库契约。下列为各实现提交的 git show --stat 输出。本节验收文字另行提交。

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


### 性能复核实现对账

AC6、AC7 采用增量迁移与原表同步列，未建新的业务表。初轮事务内批量查询的开销超过预期，按实测追加覆盖索引、数据库同步及分组优化。AC8 的清单生成器随迁移调整。下列为实现提交的 git show --stat，本文最后单独提交。

```text
2570549a9d 交易 V28 同步批次、退款归属和类目，按支付时间与原行批读 POS
 backend/scripts/gen-mysql-test-schema.py                            |   5 +-
 backend/scripts/gen-trade-design-test-overlay.py                    |   6 +
 .../src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java   |  23 +++-
 .../shop/trade/order/projection/StoreOrderProjectionTest.java       |   3 +-
 backend/shop-app/src/test/resources/schema-mysql-test.sql           | 202 ++++++++++++++++++------------
 backend/shop-app/src/test/resources/schema-test-extra.sql           | 161 ++++++++++++------------
 .../shop-app/src/test/resources/schema-trade-design-mysql-test.sql  |  10 +-
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  39 +-----
 .../java/ai/neargo/shop/trade/mapper/PosActivitySaleMapper.java     | 155 ++++++++++++-----------
 .../java/ai/neargo/shop/trade/mapper/StoreRefundListMapper.java     |  69 +++-------
 .../java/ai/neargo/shop/trade/order/mapper/DineBatchMapper.java     |  94 ++++----------
 .../main/java/ai/neargo/shop/trade/support/BatchNumberDriver.java   |  62 +++++++++
 .../src/main/resources/db/n_trade/V28__trade_read_projections.sql   |  60 +++++++++
 .../neargo/shop/trade/service/impl/PosSaleCanonicalMysqlTest.java   |   4 +
 .../java/ai/neargo/shop/trade/service/impl/StoreRefundListTest.java |   7 +-
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java |  66 ++++++++--
 .../java/ai/neargo/shop/trade/support/BatchNumberDriverTest.java    |  44 +++++++
 docs/technical/design/schema/ddl/05-n_trade.sql                     |  10 +-
 scripts/gen-retail-ddl.py                                           |  18 +++
 19 files changed, 635 insertions(+), 403 deletions(-)
fa7569aa56 perf(beauty): 在同一快照拼排程并同步送审和活动占用的查询字段
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 410 ++++++++++++++----------------
 .../ai/neargo/shop/beauty/config/BeautyIndustrySchemaCheck.java     |  12 +-
 .../main/java/ai/neargo/shop/beauty/config/BeautySchemaCheck.java   |   2 +-
 .../ai/neargo/shop/beauty/config/BeautySourceConfiguration.java     |   4 +-
 .../src/main/java/ai/neargo/shop/beauty/mapper/BeautyMappers.java   | 116 ++++-----
 .../main/java/ai/neargo/shop/beauty/service/impl/OverrunReader.java |   4 +-
 .../neargo/shop/beauty/service/impl/ScheduleBoardServiceImpl.java   |  12 +-
 .../shop/beauty/service/impl/ScheduleExceptionServiceImpl.java      |   2 +-
 .../src/main/resources/db/industry/beauty/V17__submission_scope.sql | 158 ++++++++++++
 .../src/main/resources/db/industry/beauty/V18__overdue_scope.sql    | 148 +++++++++++
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        | 159 ++++++++++++
 .../shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh  |  32 +++
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java | 201 ++++++++++++++-
 .../ai/neargo/shop/beauty/scenario/BeautyIndustryDatabaseIT.java    |  12 +-
 .../ai/neargo/shop/beauty/scenario/BeautySchemaMigrationIT.java     |  61 ++++-
 .../src/test/resources/db/n_industry/V1__industry_design.sql        | 275 ++++++++++++++++++++
 deploy/ume/beauty-industry-cutover/06-verify-read-scope.sql         |  38 +++
 deploy/ume/beauty-industry-cutover/README.md                        |  10 +
 docs/technical/design/schema/ddl/06-n_industry.sql                  | 275 ++++++++++++++++++++
 docs/technical/design/schema/retail-ddl/beauty-execution-tables.sql |   6 +
 scripts/gen-retail-ddl.py                                           |  17 ++
 21 files changed, 1633 insertions(+), 321 deletions(-)
30a692793b 美业看板按资源主键分组，逾期提醒提前排除无预约来源的段
 .../src/main/java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java         | 13 ++++++++-----
 .../src/test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java            | 16 ++++++++++++++++
 2 files changed, 24 insertions(+), 5 deletions(-)
7d5c62572c 重放行业库时按迁移安装美业触发器，更新工作流列数与逐项处置
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv | 338 ++++++++++++++++++------------------
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv |  26 +--
 scripts/review-workflow-db.py                                 |   8 +-
 scripts/test-workflow-db.py                                   |  18 ++
 4 files changed, 207 insertions(+), 183 deletions(-)
```
