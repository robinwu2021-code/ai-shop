# TDD · 三业态 Mapper 与字段整改

## §0 需求与落点

|验收|依据|实现|
|---|---|---|
|AC1 逐项核实 75 项|[三业态工作流](design/数据库设计/数据库v2/04-三业态工作流.md)、04d8e12dd3 的 08|09 逐条记调用、存储、处置、复验|
|AC2 清理无调用契约并对齐物理写权|插件注册、迁移、服务及历史读路径|Mapper、事务、实体与差异登记|
|AC3 分类 4,008 列，合理例外单列|[字段规范](design/数据库设计/02-命名与字段规范.md)、同版 06|10 按列保留全部命中项和去向|
|AC4 分批整改并验证|各库现行 DDL 和迁移|增量迁移、建库快照、回归|

## §1 设计

以使用方和数据源共同确定表。交易核心、行业库、会员库和插件独立建表分别验收。仅删除无生产调用且无动态契约的接口或语句。历史读取、异步补偿和功能开关保留入口，缺表时不凭相似表名改写，不新增表。字段按每条规则分别处置，优先可无损扩宽的批次，涉及去重、时区、编码语义及跨库依赖的列单列。禁止改共享库和历史迁移。

## §2 实施计划

- [x] AC1 固定两份基线，逐条查调用及建表归属，用测试重现绑定和列差异。
- [x] AC2 清理死语句、修正归属，验证三业态关键路径及插件独立建库。
- [x] AC3 分类每个字段，检查重叠规则、可空唯一键与业务例外。
- [x] AC4 分库增量变更、同步快照，重放本机 MySQL 9，核对差异及登记。
- [x] AC5 逐条登记超限查询和缓存或冗余方案，渠道与连锁先拆查询，测试单条最多三表。

## §3 数据与兼容

无端点、权限、界面、生产配置及消息格式变化。回退先回应用，保留扩宽后的列，缩窄前需检查新值长度并备份。插件数据迁移与历史协议切换不自动执行。

## §4 验证口径

对比清单以库表列和 Mapper 语句身份为键，按原始顺序保留编号。复验采用本机临时实例、真实 DDL 及 PREPARE，静态调用点不代表线上流量。门禁的未启用能力不得计为通过。

## §4.1 AC5 联查上限

用户追加约束，单条联合查询最多三张表。先扫描注解 SQL、JDBC 与 XML，再按查询一致性分组。跨表身份校验用同一只读事务内的候选键缓存，外部校验前后重新取数。聚合展示优先按页批量取值，不能逐行回查。只有能明确更新事务与失效责任时才持久冗余。对残余与动态 SQL 分开记录。

## §5 验收与交付

详见[逐项处置和联查优化](design/数据库设计/数据库v2/12-三表联查与整改.md)。基线为 04d8e12dd3，使用独立工作树和本机 MySQL 9.7.4。

|验收|证据与边界|
|---|---|
|AC1、AC2|09 覆盖 75 项，正式扫描余 49 项。先生成正式结果，再使用兼容夹具补 20 张表，余 0。对话中的“美业”按预约、接待、工单、履约执行。渠道与品牌成本的主库验证有独立安装条件|
|AC3、AC4|10 覆盖 4,008 个键，225 已改、48 整列例外、1,002 三库待迁、2,733 设计待核。MySQL 空库、旧库及重复执行验证通过。未改共享库|
|AC5|11 共 50 个待处理片段。已拆渠道身份、渠道统计、运营连锁和单店归属。限额扫描保留动态片段，未实施的清单按 12 组列方案|
|回归|Maven 两组合计 105 个用例通过，模块含 shop-core、shop-merchant、commerce-core、food-core、shop-app。Python 两套共 21 个通过。DDL 对比 96 个在册差异，未登记 0，过期 0。建表规范、目标生成、交易快照、生成实体和 SQL 方言检查通过|
|独立失败|ops-data-scope.test.ts 原来检查已迁出的 pay/pay-domain 导致无法收集。改查 pay/pay-api，增加 shop-store-mybatis。基线仅改支付路径后和当前各通过 5 个、失败 6 个，失败名称与异常条目一致。涉及授权反例、已有绕过、缺登记及失效豁免。未放宽守卫或增加豁免|

## §6 变更对账

本轮只提交在独立分支。历史迁移冻结，实际新增交易 V27 与会员 V18。运行库、设计稿、生成脚本及两种测试夹具分别核对。先在目标环境核实渠道安装库、品牌来源列、旧调度数据及 SQL 模式，避免读空库。

### §2 对账及偏差说明

- AC1、AC2 覆盖路由、实体、调度、成本事实、退款及历史协议。额外发现订单事实混用主库，拆出 BrandCostOrderFacts。旧测试隐式把 V652 来源金额改为会员库列名，此次改回主库原定义。调度复用生成实体后，默认和全量扫描都要能取得 Mapper。H2 与 MySQL 夹具生成时同步表和种子，避免重复执行再造旧表。
- AC3、AC4 的修改落在 V27、V18、现行设计、待迁出评审表、目标生成物及夹具。扩宽的原始 225 列含 80 个状态、90 个审计操作人和 55 个时间。09、10 在 04d8e12dd3 上逐键逐列比对，保留顺序。生成清单、旧表登记和生产者测试同步更新。
- AC5 覆盖 Commerce、连锁和三表检查。后补 pre-push 命令及 SQL 原文检查，防止 choose 只检首支。严格检查返回 1，仍有 50 条待拆或复核。增量检查阻断 0 个。hook 语法及两项依赖测试通过，未执行推送。
- 独立复核发现的生产者、旧表名两类登记和 choose 分支已补回归。存量超限仍按第 12 号文档治理。原 .61 原生检查套用在 V2 上与库结构及插件组合不匹配。保留原入口并删除 18 个已消失的语句登记，另用 V2 入口按 08 逐句验证。旧 .61 未连接。仅 V2 预编译缺表得到明确归因，未判定的语句未当成通过。

### 本机验收摘录

```text
Mapper 477 个，语句 1807 条，静态未判定 424
14 库，467 表，10881 列，3783 列待核，主链 193 表
49 项映射待核
旧协议夹具补入 20 表，仍有 0 项差异
trade prepare: prepared=1376 failed=202 undecided=383
三表上限检查，存量及候选 50，本次阻断 0
```

Maven 使用 JDK 21 和 food-embedded、food-verify、commerce-embedded、food-commerce-embedded、retail-commerce-embedded 组合。本机 MySQL 9.7.4 高于内置 Flyway 已验证的 MySQL 9.4，升级测试实际执行通过。原生 202 条缺表均匹配已复核的 17 个实体和 32 条语句，无新增缺列。兼容夹具仅对静态检查复验，未把它注册为正式库。

### 提交统计

```text
f36b5d5933 对齐三业态 Mapper、分批扩宽交易和会员字段并审查三表联查
 .../neargo/shop/commerce/config/CommerceCoreAutoConfiguration.java  |   16 +-
 .../main/java/ai/neargo/shop/commerce/mapper/AfterSaleMappers.java  |    5 +-
 .../neargo/shop/commerce/mapper/AvailabilityPublicationMapper.java  |    4 +-
 .../main/java/ai/neargo/shop/commerce/mapper/CommerceMappers.java   |   51 +-
 .../ai/neargo/shop/commerce/mapper/CommerceStatisticsMappers.java   |  100 +-
 .../java/ai/neargo/shop/commerce/mapper/RedemptionItemMapper.java   |    4 +-
 .../commerce/service/impl/ChannelCatalogAuthorityServiceImpl.java   |    9 +-
 .../java/ai/neargo/shop/food/entity/FnbReservationPreorder.java     |    5 +-
 .../neargo/shop/food/scenario/ReservationPreorderDispatchTest.java  |    4 +-
 backend/known-trade-tables-not-migrated.txt                         |   22 -
 backend/scripts/gen-test-schema.py                                  |    4 +
 .../src/main/java/ai/neargo/shop/config/DataScopeRegistration.java  |    4 +-
 .../src/main/java/ai/neargo/shop/config/StoreMapperScanConfig.java  |   10 +
 .../test/java/ai/neargo/shop/arch/OrderCoreTradeBindingTest.java    |    7 +-
 .../java/ai/neargo/shop/scenario/CanonicalRefundWorkFlowTest.java   |   14 +-
 backend/shop-app/src/test/resources/schema-mysql-test.sql           |   27 +-
 backend/shop-app/src/test/resources/schema-test-extra.sql           |   21 +-
 backend/shop-app/src/test/resources/schema-test.sql                 |    6 +-
 .../shop-app/src/test/resources/schema-trade-design-mysql-test.sql  |  118 +-
 .../src/main/java/ai/neargo/shop/fulfillment/entity/FulBatch.java   |   89 -
 .../java/ai/neargo/shop/fulfillment/mapper/FulfillmentMappers.java  |    5 -
 .../neargo/shop/fulfillment/service/impl/DispatchServiceImpl.java   |   48 +-
 .../ai/neargo/shop/promotion/cost/impl/BrandCostOrderFacts.java     |   41 +
 .../shop/promotion/cost/impl/BrandPromotionCostServiceImpl.java     |   40 +-
 .../ai/neargo/shop/promotion/entity/PmtActivityParticipant.java     |    1 +
 .../ai/neargo/shop/trade/mapper/EntitlementServiceOrderMapper.java  |    8 -
 .../src/main/java/ai/neargo/shop/trade/mapper/TradeMappers.java     |    3 -
 .../java/ai/neargo/shop/trade/order/mapper/RefundLedgerMapper.java  |   15 -
 .../main/resources/db/n_member/V18__widen_state_actor_and_time.sql  |  307 +++
 .../main/resources/db/n_trade/V27__widen_state_actor_and_time.sql   |  331 +++
 .../neargo/shop/fulfillment/service/ArrivalBatchPlanTimeTest.java   |    8 +-
 .../shop/promotion/cost/BrandPromotionCostNativeMysqlTest.java      |    6 +-
 .../neargo/shop/merchant/chain/impl/OpsChainQueryServiceImpl.java   |   34 +-
 .../main/java/ai/neargo/shop/merchant/mapper/OpsChainMapper.java    |   33 +-
 .../main/java/ai/neargo/shop/merchant/port/StoreChainPortImpl.java  |   19 +-
 docs/technical/TDD-三业态Mapper与字段整改.md                        |   51 +
 docs/technical/design/schema/ddl-target/05-n_trade.sql              |  116 +-
 docs/technical/design/schema/ddl-target/07-n_member.sql             |  286 +-
 docs/technical/design/schema/ddl/05-n_trade.sql                     |  118 +-
 docs/technical/design/schema/ddl/07-n_member-待迁出.sql             |   22 +-
 docs/technical/design/schema/ddl/07-n_member.sql                    |  286 +-
 docs/technical/design/数据库设计/字段/05-门店交易库.md              |  116 +-
 docs/technical/design/数据库设计/字段/07-会员营销库.md              |   44 +-
 docs/technical/design/数据库设计/数据库v2/04-三业态工作流.md        |    2 +
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv       |  262 +-
 docs/technical/design/数据库设计/数据库v2/06-字段审查.tsv           |  225 --
 docs/technical/design/数据库设计/数据库v2/07-清理与Mapper复核.md    |    2 +
 docs/technical/design/数据库设计/数据库v2/08-Mapper待核.tsv         |   26 -
 docs/technical/design/数据库设计/数据库v2/09-Mapper逐项处置.tsv     |   76 +
 docs/technical/design/数据库设计/数据库v2/10-字段分类.tsv           | 4009 +++++++++++++++++++++++++++++
 docs/technical/design/数据库设计/数据库v2/11-联查超限.tsv           |   51 +
 docs/technical/design/数据库设计/数据库v2/12-三表联查与整改.md      |   77 +
 packages/shared/tests/ops-data-scope.test.ts                        |   17 +-
 scripts/check-mapper-schema.py                                      |   22 +-
 scripts/review-workflow-db.py                                       |   44 +-
 scripts/test-v2-disposition.py                                      |  120 +
 scripts/workflow_joins.py                                           |   54 +
 57 files changed, 6159 insertions(+), 1286 deletions(-)
923506a944 核验 V2 原生 SQL 及表写入登记，限制新增和改写的超三表联查
 .githooks/pre-push                                                  |   6 ++
 backend/known-legacy-table-names.txt                                |   2 -
 backend/known-trade-prepare-failures.txt                            |  18 ------
 .../src/test/java/ai/neargo/shop/arch/TableHasProducerTest.java     |   2 +-
 .../test/java/ai/neargo/shop/arch/TradeMapperPrepareNativeTest.java |  39 ++++++++++--
 docs/technical/design/数据库设计/数据库v2/11-联查超限.tsv           | 102 +++++++++++++++---------------
 docs/technical/design/数据库设计/数据库v2/12-三表联查与整改.md      |   6 ++
 scripts/check-mapper-schema.py                                      |   3 +-
 scripts/review-workflow-db.py                                       |  35 ++++++++++
 scripts/test-v2-disposition.py                                      |  17 +++++
 scripts/workflow_joins.py                                           |  70 ++++++++++++++++++--
 11 files changed, 218 insertions(+), 82 deletions(-)
```
