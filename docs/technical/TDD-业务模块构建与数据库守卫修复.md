# 业务模块构建与数据库守卫修复

状态：已实现 · 2026-12-28

## §0 需求与验收

依据[按需打包验收记录](TDD-餐饮与美业按需打包.md)、[基础能力库对齐](TDD-基础能力库对齐.md)及本次修复要求。

| 条件 | 设计落点 |
|---|---|
| AC1 修复原脚本失败项，保留负例 | 餐饮迁移清单、配方版本、收银 DDL 与阶段约束 |
| AC2 数据库访问守卫通过，越界清单不得增加 | 认证存储层与发件箱事件接口 |
| AC3 保持原始扫描与历史迁移完整性，验证实际方言 | MySQL 9 迁移适配、测试夹具、逐字节校验与隔离执行 |
| AC4 保留第三方销售渠道目录，打包时可包含或排除 | 宿主构建配置、构件测试、[业务模块说明](../../backend-modules/README.md) |

## §1 影响范围

餐饮 V1 初始建库记录、已验收版本与当前源码目标分开记录。消费者会话继续使用消费者专用连接或平台连接，退款事件仍校验身份和幂等性。没有变更业务端点、生产表结构、权限或已发布迁移。

`backend/commerce` 提供门店采购商城。第三方销售渠道位于 `backend-modules/shop-commerce-integration`，由 `commerce-embedded` 选入。餐饮和零售分别选配 `food-commerce-embedded`、`retail-commerce-embedded`。省略三项时不打包第三方销售渠道及桥接。

## §2 设计与计划

| 步骤 | 实现与验证 |
|---|---|
| 1 | 复现 14 项失败，核对版本、路径、表归属，覆盖缺号、重复、错误 CLI 及配置隔离 |
| 2 | 认证存储层负责身份读写。事件层传递事件号、聚合号、正文。回归行为和数据库访问架构 |
| 3 | 库存执行时采用身份契约中的排序规则，宿主历史表沿用 MySQL 的 utf8mb4 默认排序规则。回放真实条件 DDL，核验文件摘要与实际结果 |
| 4 | 保留销售渠道目录，按构建组合核对宿主类路径、Mapper 隔离与最终 JAR 内容 |

### 冻结迁移的校验顺序

1. `node scripts/check-sql-portability.mjs` 原样报告扫描命中。`--check` 继续拒绝失效基线项，要求基线外的全部结果与下表逐项一致，包含文件、规则、行号和次数。基线文件未扩充。
2. 核对原始字节的 SHA-256。运营迁移依赖的 V62 权限表和超级管理员种子也从已校验的原文取出。
3. 启动仅使用私有 Unix 套接字的 MySQL 9，执行迁移并查询实际结果。库存适配与 Java 端共用排序规则描述文件，另由原生 Flyway 测试验证 V1 到 V17 整条链。校验失败、文件缺失、额外命中或缺少 MySQL 9 均阻断检查。安装路径见[后端说明](../../backend/README.md#sql-方言检查)。

| 迁移 | 原始规则及行号 | 数据库验证 |
|---|---|---|
| 库存 V17 | `uca1400-collation` 77、122、167 | 两张表和 owner_id 排序规则、四个触发器 |
| 发票 V18 | `mysql-0900-collation` 34 | 发票投递表及排序规则 |
| 运营 V701 | `mysql-0900-collation` 14 | API 密钥表及排序规则、管理员授权 |

## §5 验收证据

| 条件 | 测试 | 实际输出 |
|---|---|---|
| AC1 | `manual migration inventory includes the entire contiguous sequence after V1 without rewriting actual initial database evidence`、`invalid CLI rejects before any native tools or lock mutation` 等 | 原 11 份脚本 `tests 111 / pass 111 / fail 0 / skipped 0`。扩展至全部餐饮、库存冻结和方言校验后 `tests 164 / pass 164 / fail 0 / skipped 0` |
| AC2 | `CommonTableAccessTest.common_tables_are_reached_only_through_their_single_implementation`、`PlatformTableAccessTest.platform_tables_are_reached_only_through_the_platform_handle` | 两项各为 `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`。消费者身份限制与退款幂等行为测试另有 3 项通过 |
| AC3 | `ExecutionRetentionSchemaNativeMysqlTest.genuineV16AbsenceThenForwardV17IsInstalledWithoutBackfilledQuantity`、`FlywayMysql9DialectNativeTest.conditionalMultiColumnDdlPreservesExistingColumnsAndQuotedCommaValues`、`frozen-migrations.test.mjs` | `✓ 3 份冻结迁移已通过 SHA-256 与隔离 MySQL 9 执行校验，无其他新增方言依赖` |
| AC4 | `CommerceMapperScanIsolationTest.channelComponentsFollowBuildProfilesIndependentlyOfThePlatformMall`、`globalScanAloneDoesNotRegisterPackagedMappers` 与 `BOOT-INF/lib` | 五种组合均为 `BUILD SUCCESS`，详见下表 |

[修复前原始报告](evidence/business-modules/sql-portability-before.txt)与[修复后原始报告](evidence/business-modules/sql-portability-after.txt)保留扫描器输出。基线外的 35 处降至 5 处，54 条历史基线未变。扫描器的通用修复建议不适用于冻结原文。

| 宿主构建 | 销售渠道 | 采购商城 | 专项用例数 / 失败 / 跳过 |
|---|---|---|---|
| 默认零售 | 无 | 保留 | 19 / 0 / 4 |
| 餐饮、美业内嵌 | 无 | 保留 | 21 / 0 / 4 |
| 餐饮、美业独立服务入口 | 无 | 保留 | 19 / 0 / 1 |
| 仅增加 `commerce-embedded` | 渠道 API、Core、Web、Channel，无桥接 | 保留 | 92 / 0 / 0 |
| 餐饮、美业内嵌，加渠道和两项桥接 | 渠道和两项桥接均存在 | 保留 | 34 / 0 / 3 |

各组合运行的专项不同。跳过项由独立服务形态或渠道 Mapper 存在条件控制，已在匹配组合执行。JDK 21、MySQL 9.7.4，使用临时构建副本和一次性数据库。固定端口的 Java 测试在副本中将 3308 改为 49381，储值账户测试在副本中读临时凭据。另跑认证切换 1 项、储值账户 5 项，均通过。未部署。

## §6 实现对账

工作区有并行改动，未提交。按 §2 核对本次修改范围。

| 步骤 | 代码与产物 | 对账结果 |
|---|---|---|
| 1 | `scripts/lib/food-source-inventory.mjs`、生成器、餐饮与收银测试、设计 JSON 与文档 | 当前 FOOD V37、CORE V725、INVENTORY V27。生产记录 V25 / V587 / V15 未动。餐饮 140 张、共享 6 张。收银固定到 V602，保留历史结账夹具 |
| 2 | `shop-auth-store`、`shop-store-mybatis`、`shop-gateway`、`shop-app` | 身份查询由 ConsumerSessionIdentityDao 负责，退款消费通过 OutboxPayloadConsumer 接收内容。架构规则和例外未变 |
| 3 | 库存与宿主迁移适配、商户与储值等测试、方言检查脚本和命令行回归 | 三份原始迁移及已知方言基线相对 HEAD 无差异。校验保护换行、缺失及重复命中、额外文件和数据库不可用等情况 |
| 4 | `shop-app/pom.xml`、构建隔离测试、构建说明与验收记录 | 保留原有构建选项，新增属性仅用于测试对照。原目录保留 |

偏差说明：扩展回归另发现一处餐饮非支付测试沿用历史 119 张表，已同时核验历史口径与当前表归属。餐饮生成器在隔离目录重跑，仅同步本次目标版本和说明，未覆盖其他会话的接口和类清单。

## 销售渠道按需装配

### §0 需求与验收

依据[统一销售渠道接入 AC15](../requirements/PRD-统一销售渠道接入.md)和本次配置调整。

| 验收条件 | 落点 |
|---|---|
| C1 打包即装配，排除即不可用 | 宿主、网关、渠道核心及零售桥接按构件决定能力 |
| C2 采购商城配置与销售渠道隔离 | 销售渠道路由忽略商城开关与旧网关覆盖项 |
| C3 独立进程保持内部服务边界 | 独立服务不注册商家及运营入口，保留内部鉴权、专项开关和迁移校验 |
| C4 清理重复配置 | 联调脚本、模块说明、设计真源与生成清单一致 |

### §1 影响范围

调整启动装配与网关，不新增权限、接口和迁移。此前依赖运行时总开关禁用渠道的部署，升级前须从构建中移除对应构件。

### §2 实施计划

1. 用默认和带渠道的宿主测试验证网关及 Mapper 边界，覆盖采购商城开启、关闭以及旧配置残留。
2. 去掉核心、适配器、公开入口及零售桥接的重复总开关，保留专项能力条件。验证没有迁移历史时拒绝启动。
3. 验证独立服务的内部合同与公开入口隔离。同步脚本、文档和生成清单，核对实际 JAR 及回归结果。
4. 餐饮渠道桥接随构件及原业务依赖装配。无渠道来源时不注册接单与履约服务，履约事件仍需专项授权。
5. 覆盖交易域中未使用渠道路由前缀的商家和内部接口。按渠道构件限制入口，保留新外部应收准入的专项限制和历史交易查询。
6. 扩大到全部脚本后，按真实参数模拟收银建表输出，复用管理端路由和权限解析器，依据 V478 还原租户内权益模板与版本的双向关系。保持既有失败断言和基线。
7. MySQL 9.7.2 实测发现活动权益夹具缺少整退凭证演进。按 V535、V712 原文回放，目标设计对齐追加列顺序，保持逐列比较，验证无原凭证的整退写入被拒绝。

### §5 验收证据

| 条件 | 验证用例 | 结果 |
|---|---|---|
| C1 | `CommerceMapperScanIsolationTest`、`FoodChannelSourceFactsWiringTest.packagedBridgeRequiresOriginalOwners`、`FoodConditionalWiringTest.fulfillmentEventsAloneCannotActivateChannelsWithoutAnOrderSource` | 验证宿主构件、Mapper 和桥接的实际依赖。仅开履约事件无法装配接单和履约。 |
| C2 | `IntegrationRegistryTest.salesChannelRoutesFollowTheJarEvenWithConflictingMallAndGatewaySettings`、`CommerceMapperScanIsolationTest.tradeChannelEndpointsRequireThePackagedChannelRegardlessOfReceivableAdmission` | 渠道商家、运营前缀与 5 个交易侧控制器均随包生效。采购商城配置和新应收准入不改变入口。 |
| C3 | `ChannelFoundationPersistenceTest.packagedCoreRequiresValidHistoryByDefault`、`CommerceWebContractTest.webArtifactAloneHasNoLocalChannelImplementation`、`InternalChannelCatalogAuthorityApiTest` | 无有效历史时拒绝启动。Web 单独存在不提供本地实现。独立服务提供内部合同，验证鉴权和公开入口隔离。 |
| C4 | `node scripts/gen-commerce-integration-design.mjs --check`、`node --test --test-concurrency=3 scripts/tests/*.test.mjs`、`node scripts/check-sql-portability.mjs --check` | 4 份生成产物一致。379 项脚本测试通过，无失败或跳过。保留原扫描输出，3 份冻结迁移通过完整性与 MySQL 9 执行校验。 |

在隔离源码副本中用 JDK 21 构建。带零售桥接的渠道专项运行 374 项，含独立 JVM 模拟渠道测试，全部通过。交易侧入口调整后复跑宿主 `FunctionRegistryTest`、`MapperSmokeTest`、两项数据库访问检查及装配、网关测试，23 项通过。销售渠道构建检查独立执行 38 项，无跳过。餐饮渠道组合专项 73 项中通过 72 项，跳过仅适用于独立餐饮的用例。各批次存在重叠，不合计。

每次清空隔离副本的宿主构建目录后重新打包，逐项核对 `BOOT-INF/lib`。各包均保留采购商城。跳过项为当前组合不具备的渠道 Mapper 或独立服务形态用例。

| 宿主构建 | 销售渠道构件 | 专项用例数 / 失败 / 跳过 |
|---|---|---|
| 默认零售 | 无 | 28 / 0 / 4 |
| 餐饮与美业 | 无 | 28 / 0 / 4 |
| 仅增加销售渠道 | API、Core、Web、Channel | 28 / 0 / 3 |
| 销售渠道和零售桥接 | 渠道及零售桥接 | 28 / 0 / 3 |
| 餐饮、美业、销售渠道和两项桥接 | 渠道及两项桥接 | 33 / 0 / 3 |

### §6 实现对账

| 计划 | 实现与边界 |
|---|---|
| 1、2 | 网关与宿主交易接口共用渠道 Web、Core 的构件标识。销售渠道核心、零售桥接不再需要运行时总开关。采购商城保留独立配置。 |
| 3 | 独立服务注册交易数据源和内部接口。生产默认 `VALIDATE`，只有临时 H2 用例显式迁移。更新构建检查、联调命令、[部署说明](design/后端部署-流程与约定.md)和[渠道设计清单](design/统一销售渠道接入-代码清单.md)。 |
| 4、5 | 餐饮按订单来源、接单服务和履约服务依次装配。保留事件发布、回调、核销等专项控制。`SHOP_TRADE_CHANNEL_ENABLED` 仅限交易侧新外部应收准入，默认关闭。 |
| 6、7 | 收银夹具使用生成器实际输出路径。管理端检查复用真实路由与权限目录。权益 ER 图补齐模板与版本的租户内关系。活动权益建表草案按原迁移追加整退列，保留按顺序逐列核对和整退约束负例。未修改历史迁移。 |

脚本原生迁移用例使用一次性 MySQL 9.7.2 容器，测试后移除。宿主装配测试使用 H2。未连接生产库、未发布，未执行要求指定 MySQL 模板库的餐饮双服务脚本。

## 共享实体对账

### §0 需求与验收

依据[多数据源与发票打印对齐新库](TDD-多数据源与发票打印对齐新库.md)、[基础能力库对齐](TDD-基础能力库对齐.md)以及本次五项失败修复要求。

| 条件 | 实现落点 |
|---|---|
| E1 实体与所属库的字段双向对齐 | 库存生成列、主库及支付实体、发票服务库和旧库映射 |
| E2 非 ORM 持久化逐表可验证 | 生产适配器、真实行模型、迁移来源与目标 |
| E3 未登记表及伪造证据继续失败 | 共享实体测试、脚本负例和实际数据库校验 |

### §1 影响范围

检查平台、库存、支付、密钥和发票的既有库表契约。已执行迁移原文冻结，不引入业务权限或运行配置。新增映射须避免回写数据库生成列、覆盖专项 SQL 持有的字段或改变既有接口响应。

### §2 实施计划

1. 复跑五项失败并逐项核对列来源。针对生成列写入、发票分库误配、迁移及适配器失联增加负例。
2. 补齐真实映射，按数据源核验发票实体。现行非 ORM 表从生产查询和模型取证，历史表沿迁移追溯至接收方，保留所有原断言。
3. 验证脚本、共享包全量测试、受影响 Java 模块和数据库，复核生成物及历史 SQL，记录未覆盖边界。

### §3 映射规则

| 来源 | 对账方式 |
|---|---|
| 实体字段 | 库存 2 个生成键，会员档案 4 列，支付通道 4 列，主体与门店归属各 1 列，打印和媒体各 2 列，发票申请及修订共 5 列。21 列均参与读取，通用插入和更新使用 `FieldStrategy.NEVER`，不进入 JSON |
| 发票 | 旧库仍负责申请事件、邮件投递等记录。与 `InvoiceServiceMysqlTest` 一致，读取 `db/n_service` 的设计 DDL 和补充脚本。服务库的同名表须完整保留旧列，再以服务库定义做双向字段比对 |
| 手写 SQL | [生产查询登记](../../scripts/lib/persistence-queries.json)按 Java 源文件分组。17 张表核实 record 类型，20 张核实行映射 Map，10 张按执行语句核对全部业务列。均校验实际 JDBC 或 MyBatis 适配器和表绑定 |
| 已合并 | V723 将活动预算、参与者和预留记录转入配额和预留表。V725 将会员门店关系转入门店档案。与既有 V706 一样，核对完整复制语句、目标表和实际映射 |
| 已停用 | 支付设置改走 SettingPort，库存凭证和运营密钥改走 CredentialVerifier，发票当前路由并入税制档案。核实接收表与生产调用，拒绝旧表恢复读写。保留历史表，不执行删表或数据复制 |

新增手写查询时在对应源码下列出精确表名。值为本文件的 record 名、跨文件的 `[模型路径, record 名]`、 `map` 或 `columns`。查询经独立适配器执行时同时指定 `owner`。可执行 SQL、列及模型验证见[持久化检查](../../scripts/lib/persistence-owners.mjs)。旧表停用依据和迁移检查见[历史表检查](../../scripts/lib/persistence-history.mjs)。不向 `IGNORE`、 `NO_ENTITY_YET` 或字段豁免表追加条目。

### §5 验收证据（2026-12-28）

首次复跑 `entity-alignment.test.ts` 为 `5 failed | 12 passed (17)`。三项非 ORM 断言共用同一批未登记表。修复后保留全部 17 项，并新增发票两套库表的校验。

| 条件 | 测试 | 实际结果 |
|---|---|---|
| E1 | `ManagedColumnMappingTest`、 `InvoiceColumnMappingTest` 的 `managedColumnsAreReadButNeverWrittenByGenericCrud` | 2 项通过，核对 MyBatis-Plus 实际生成的 SELECT、INSERT、UPDATE 列 |
| E1 | `PrintDatabaseAcceptanceTest` | 推送前全量检查发现 5 项导出查询失败。独立打印夹具按 V696 补齐 `storage_provider_code` 和 `storage_location_ref`，保留通用查询及所有断言。复跑 13 项均通过，无跳过。 |
| E1 | `InvoiceServiceMysqlTest`、反引号 ALTER 回放测试 | 隔离 MySQL 9 双库 64 项通过，DDL 回放覆盖列增加、修改、改名、删除及伪语句 |
| E2 | `entity-alignment.test.ts` 的双向列检查、业务表登记与 SQL 列覆盖 | `18 passed (18)` |
| E3 | `persistence-owners.test.mjs` 的未接线、伪模型、仅注释、缺列、断链和旧表访问负例 | 6 项通过。 `CommonTableAccessTest` 和 `PlatformTableAccessTest` 各 1 项通过 |
| E3 | 共享包、脚本、生成物与 SQL 校验 | 共享包 105 个文件、756 项通过。Node 脚本 386 项通过，0 跳过。29 个生成器一致。3 份冻结迁移保留原始 5 处命中，摘要与 MySQL 9 执行校验通过 |

复验入口如下。原生发票测试的 `COMMERCE_MYSQL_URL` 使用本机临时 MySQL 9 实例的无库名连接串，配置 `COMMERCE_MYSQL_USER`、 `COMMERCE_MYSQL_PASSWORD`。测试会自行创建并清理两个随机库。

```bash
(cd packages/shared && npm test -- --maxWorkers=4)
node --test --test-concurrency=3 scripts/tests/*.test.mjs
mvn -B -f backend/pom.xml -pl shop-app -am test \
  -Dtest=ManagedColumnMappingTest,InvoiceColumnMappingTest,InvoiceServiceMysqlTest,CommonTableAccessTest,PlatformTableAccessTest \
  -Dsurefire.failIfNoSpecifiedTests=false
node scripts/check-sql-portability.mjs --check
node scripts/check-generated-docs.mjs --check
```

### §6 实现对账与偏差

| §2 步骤 | 交付结果 |
|---|---|
| 1 | 复现 5 项失败，定位 8 张缺列实体、2 张发票表的库来源错误及 55 张缺登记表。新库对账又暴露出 5 个尚未映射的发票字段，以及反引号 ALTER 被遗漏的问题 |
| 2 | 修改 10 个实体，补齐 47 张现行表和 8 张历史表的证据。抽取共用 [Java SQL 解析器](../../scripts/lib/java-sql.mjs)，修复 [DDL 回放](../../scripts/lib/ddl.mjs)。无新增迁移、接口字段、豁免或基线 |
| 3 | 新增两组 Java 映射测试，扩展共享包和脚本负例。真实发票回归发现期末前五天会触发额外提醒，且 MySQL 会自动刷新更新时间。测试明确指定检查窗口和两个时间戳，覆盖未满 24 小时、达到阈值、重复轮询及期末提醒。未改生产提醒逻辑 |

以上为本地工作区结果，未连接或修改服务器。
