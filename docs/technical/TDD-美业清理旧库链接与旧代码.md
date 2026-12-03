# TDD-美业清理旧库链接与旧代码

状态：已实现
关联：[美业库表清单](design/数据库设计/美业-库表清单.md)（review 发现 1）· [TDD-美业接口路径不放编号](TDD-美业接口路径不放编号.md)（AC5 旧路径别名）· [TDD-美业域迁移新库](TDD-美业域迁移新库.md)
创建：2026-12-03

## §0 对账一 · 需求 → 设计

用户 2026-12-03 提出：「重新对一遍 api、controller、service、mapper、数据库表（两个库），清理掉旧库的链接、source 等，以及旧代码。」追问后定了两点：

- 预约操作表放哪个库：我建议交易库。理由是它的 SQL 要 JOIN 交易库的预约、修订、命令三张表，放行业库 JOIN 不到。
- 旧路径别名：「这次一起删」。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 美业只连两个库：行业库 `n_industry`、门店交易库 `n_trade`。美业不再有走主库句柄的 Mapper | `AppointmentOperationMapper` 改成交易句柄；删主库 `@MapperScan` 与 `beautySqlSessionTemplate` |
| AC2 | 预约操作表 `bty_appointment_operation` 归交易库。接待恢复里 JOIN 修订表、命令表的 SQL 在同一个库里执行 | 同 AC1；测试建表从 `db/main` 移到 `db/n_trade` |
| AC3 | 启动核对、门店换绑事实只看两个库。预约操作表仍按用户 11-29 的决定只告警、不拒绝启动（属防重，暂缓） | `BeautySchemaCheck` 去掉主库一项，操作表在交易库上告警；`BeautyStoreRelinkFactsPortImpl` 预约操作改查交易库 |
| AC4 | 删 17 个旧路径别名（`@Deprecated legacy*`），只留无编号的新路径 | 7 个美业控制器；测试改调新路径 |
| AC5 | 删零调用的旧代码：Mapper 方法、service 方法、只剩测试在用的旧入口 | §2 清单 |
| AC6 | 清掉旧主库与私有迁移的残留：校验器的主库限定和注释、`flyway-core` 编译依赖、`spring.flyway` 配置、退役表名 | §2 清单 |

不动的部分：
- 统一防重 `RequestIdempotencyPort` / `sys_idempotent`：属公共能力，走宿主端口，由宿主决定在哪个库。
- 后付执行（`startPostpaid` 等，目前只有测试在用）：属在途功能。
- `bty_service_step`、`ind_assignment` 只读不写：属功能缺口，不是死代码。
- 人员控制器 `BizPersonnelController` 的 3 个旧路径：不在这次的 17 个之内。

**孤立项**：无。

## §1 现状与影响面

调用链底稿是 [美业-接口到表调用链](美业-接口到表调用链.md)（静态分析，按「可能走到」计，是上界）：

- beauty-web：61 个接口，其中新路径 44 个、旧路径别名 17 个。
- beauty-server 内部接口 50 个。
- 美业只走主库的表只有 `bty_appointment_operation`。新路径里有 17 个接口会碰到它，3 个定时任务里有 2 个会碰到它。

缺陷：`AppointmentOperationMapper#receptionRecoverable` 走主库句柄，SQL 却 JOIN 交易库的 `ord_appointment*`。主库和交易库分开（.81 就是这样）时，接待恢复会报错。

部署：.61、.81 的 `n_trade_v2` 已经有这张空表（v2-166-release 的 05 号脚本建的，09 号脚本保留了它）。设计 DDL `05-n_trade.sql` 不收这张表：它是过渡表，防重方案定了以后就退役。

客户端：pocket 正式包美业、预约模块默认还走旧路径；ai-shop-bapp 商户 App 的 `service_store` 也走旧路径。删掉旧路径以后，这两端发新版之前，美业接口会回 404。

## §2 方案

### 契约变更

| 类别 | 变更 |
|---|---|
| 端点 | 删 17 个旧路径，见 [TDD-美业接口路径不放编号 §2](TDD-美业接口路径不放编号.md) 的「旧路径（别名）」列，人员 3 个除外 |
| 库表 | `bty_appointment_operation` 由主库移到门店交易库，结构不变 |
| 配置 | 美业不再要求主库句柄；`beauty-server` 删 `spring.flyway.enabled` |
| 权限码、i18n | 无 |

### 模块设计

| 动作 | 文件 | 说明 |
|---|---|---|
| 修改 | `BeautyMappers.AppointmentOperationMapper` | `BaseMapper` 改为 `TradeTableMapper` |
| 修改 | `BeautyPersistenceConfiguration` | 删主库 `@MapperScan` 与 `beautySqlSessionTemplate`；`BeautySchemaCheck.verify` 不再收主库 |
| 修改 | `BeautyWriteGuardConfiguration` | 独立部署时的防重回退直接用宿主主库工厂，不再借美业的主库模板 |
| 修改 | `BeautySchemaCheck`、`BeautySchemaReady` | 删主库核对，只剩交易、行业两项；`DESIGN` 的重复判断收成一处 |
| 修改 | `BeautyStoreRelinkFactsPortImpl` | 预约操作改查交易库；构造器不再收主库 |
| 修改 | `ServiceExecution*SchemaVerifier` | 构造参数去掉 `@Qualifier("dataSource")`（实际传入的是行业句柄）；注释去掉 primary、Flyway |
| 删除 | 7 个控制器的 `legacy*` 方法 | 以及 `PathVariable` 导入和类注释里关于旧路径的说明 |
| 删除 | 零调用的 Mapper 与 service 方法 | `AppointmentMapper#changeSchedule`、`#changeStatus`；`ServiceSubmissionMapper#selectActionKey`；`ServiceTaskExecutionService#queryTask`；`WorkOrderCoordinator#openUnassigned`；`ServiceSourceBinding#requireTaskMutableLocked`（其余候选见 §6「保留」） |
| 修改 | `beauty-core/pom.xml`、`beauty-server/application.yml` | `flyway-core` 改为 test 范围；删 `spring.flyway` |
| 修改 | 测试 | 建表 `db/main/V1__beauty_appointment_operation.sql` 移到 `db/n_trade`；调旧路径的测试改调新路径；`BeautyNoIdPathTest#legacy_paths_still_work` 改成断言旧路径回 404 |
| 修改 | 文档与生成物 | API 清单、网关清单、权限矩阵、孤儿基线重新生成；美业库表清单、旧路径 TDD 待办 |

计划：
1. 先改测试（先红）：交易库建表；旧路径回 404。
2. 预约操作表改交易句柄，删主库模板，改核对与换绑事实。
3. 删旧路径，测试改调新路径。
4. 删零调用代码，清理残留。
5. 跑美业全部测试与 shop-app 相关测试，跑生成器 `--check`。

## §5 对账三 · 实现 → 需求

| AC | 证据 |
|---|---|
| AC1 | `BeautyPersistenceWiringTest#onlyTradeAndIndustryTemplatesAndNoGlobalFlyway`（没有 `beautySqlSessionTemplate`，没有 Flyway）；`旧库调用清单` 里 `shop.beauty` 20 个 Mapper 全部走点名句柄（19 → 20） |
| AC2 | `BeautySchemaMigrationIT`（建表脚本改在 `db/n_trade/V2__…`）；`AppointmentBusinessIT` 26 条（接待恢复在交易库里 JOIN） |
| AC3 | `BeautySchemaMigrationIT#missingOperationTableOnTradeOnlyWarns`、`#missingIndustryColumnIsRefused`；`AppointmentBusinessIT#canonicalCreationReplayAndRecoveryNeedNoLegacyOperationTable` |
| AC4 | `BeautyNoIdPathTest#legacy_paths_are_gone`（旧路径回 404、服务零调用）；`gen-api-catalog.py --check`（B 端端点 −17） |
| AC5 | 编译通过即证明无调用方；`AppointmentPersistenceIT`、`AppointmentRevisionPersistenceIT` 改用仍在用的 `markArrived` |
| AC6 | 两份 `ServiceExecution*SchemaVerifier` 描述文件 owner 改 `beauty-core/industry`、去掉迁移脚本与校验和；`flyway-core` 改 test 范围 |

## §6 对账二 · 实现记录

与 §2 的偏差：

| 设计 | 实际 | 为什么 |
|---|---|---|
| 操作表移到交易库后「和其他交易表一样严格核对」（实施中途一度这样改） | 交易设计表严格；操作表仍只告警 | `AppointmentBusinessIT` 守着用户 11-29 的决定（操作表属防重，缺了不阻止启动）；保持原决定，只换库 |
| 删 §2 列的全部零调用 Mapper 方法 | 只删 3 个 Mapper 方法与 3 个 service 方法 | 其余（`freezeScope`、`closeFrozenScope`、`recordCompletion`、`selectDueForUpdate`、`advanceProgress`、`allocateQuantity`、`releaseUnconsumedQuantity`、`completeStep`、`endParticipation`）是还没接上的功能的持久层，有持久化 IT 守着，不是旧代码；`AppointmentRecovery#scan`、`ReceptionRecovery#scan` 同理 |
| `BeautySchemaReady.DESIGN` 收成一处 | 交易、行业模板不再各自复查，只查工厂、数据源、事务管理器是同一组 | 一致 |
| — | 测试 `PolicyDefinitionPersistenceIT` 改断言行业模板绑在行业工厂上；`BeautyDeploymentContractTest` 改断言没有 Flyway bean；`ManualExecutionSourceIT`、`BeautyStandaloneEndToEndIT` 建表路径改 `db/n_trade` | 原断言的是被删的主库模板与 `spring.flyway.enabled` 配置 |
| — | 生成物整份重生成：`API清单/*`、`60-API到数据库/*`、`docs/api/网关接口清单*.md`；`旧库调用清单`、`docs/technical/README.md` 只套本次的差异 | 前三份在 HEAD 已过期（含 pocket 仓库的新提交），不整份生成 `--check` 过不了；后两份与本次无关的红项（HEAD 原有）不碰 |

测试（2026-12-03，本机；干净 worktree = HEAD + 本次改动；美业 IT 用 MySQL 容器，shop-app 用 `SHOP_TEST_DB=mysql`）：

| 用例 | 结果 |
|---|---|
| 美业全部模块 `mvn test`（含 IT，576 条） | beauty-web 80/80、beauty-channel 64/64（1 跳过）、beauty-api 2/2；beauty-core、beauty-server 的失败逐个在 HEAD 上对照重跑，**本次没有新增失败**（HEAD 上同组还多 2 条）。本次引入的 4 处（操作表启动核对、`PolicyDefinitionPersistenceIT` 断言、两份测试的建表路径、`BeautyDeploymentContractTest` 断言 Flyway 关闭）已修 |
| `BeautySchemaMigrationIT`、`BeautyPersistenceWiringTest`、`AppointmentBusinessIT`、`PolicyDefinitionPersistenceIT` | 5/5、5/5、26/26（1 跳过，原有）、4/4 |
| HEAD 原有的失败：`BeautyPolicyPublicationIT` 3、`ServiceSourceObservationIT` 5、`ManualExecutionSourceIT` 26、`ServiceSubmissionIT` 2、`WalkInRecoveryIT` 1、`ReceptionBusinessIT` 1、`WorkOrderScopeIT` 1、`BeautyStandaloneEndToEndIT` 1 | HEAD 上同样失败（缺 `ind_config_revision`、`db/n_platform/V1__platform_design.sql`，数据源包装不能 unwrap，服务缺默认构造等），与本次无关 |
| shop-app `-Pbeauty-embedded`：`ArchitectureTest`、`BizEndpointPermTest`、`EndpointSnapshotTest`、`BeautyEmbeddedWiringTest`、`BeautyStoredValueLifecycleFlowTest` 等 | 全过 |
| shop-app `StoreScopedDailyRoutesFlowTest` | 28/29；失败的 `selectedNewModelStoreCanReadClaimDiagnosticsWithoutOpeningMutation` 在 HEAD 上同样失败（测试库没有 `ord_appointment`） |
| shop-app `BeautyPolicyEndToEndIT` | 失败，HEAD 上同样失败（测试上下文没有交易数据源） |
| shop-app native IT（`ManualSource*IT`、`ManualExecutionIT`、`BeautyReceptionIdentityIT`、`BeautyBm04EmbeddedHttpIT` 等） | **没跑**：要专用环境（`BEAUTY_BM04_FIXTURE_DIR`、`CHECKOUT_NATIVE_MYSQL_URL`、`MANUAL_INVENTORY_MYSQL_URL`），平时与 pre-push 都跳过；只验证了编译 |
| `gen-api-catalog.py --check`、`check-app-contract.py --check`、`check-app-backend-orphan.py --check` | 通过 |
| `check-generated-docs.mjs --check` | 红 9 项，与 HEAD 完全相同；本次没有新增 |

部署与客户端（后续）：

- 166 / .61 的 `n_trade_v2` 已有 `bty_appointment_operation`；缺了也只告警。
- pocket 正式包美业、预约模块默认仍走旧路径，须切到 `beauty,booking`（用户定在 166 冒烟后切）；ai-shop-bapp `service_store` 须改新路径。两端切换前，这 17 个接口会回 404。
- 人员 `BizPersonnelController` 的 3 个旧路径仍保留。
