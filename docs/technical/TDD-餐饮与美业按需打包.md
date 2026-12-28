# 餐饮与美业按需打包

状态：已实现

## §0 需求与验收

依据本次打包要求、[餐饮完整需求](../requirements/餐饮系统-完整需求文档.md)的双部署约定和[美业部署边界](./TDD-美业系统-独立项目与包依赖方案.md)。

| 验收条件 | 设计落点 |
|---|---|
| AC1 默认零售无行业入口，配置不能补装缺失的模块 | Maven 依赖、网关路径拦截 |
| AC2 可单选或同时打入餐饮、美业，启动无需再开开关 | 宿主构建、模块自动配置 |
| AC3 独立服务接入保留，宿主只走远程调用，不装本地写入实现 | Web、Channel、网关、独立服务 |
| AC4 四个工程仅通过新目录构建，业务称呼统一 | Maven、检查脚本、生成器、业务文档与历史引用 |

## §1 影响范围

旧版 Maven 选构件后还需通过环境变量选择启用和部署方式，网关又可覆盖。改为构件决定装配。原先打包后再禁用的环境，升级前必须重打包并排除对应模块。四个业务模块工程统一放在 `backend-modules/`，同步切换构建入口和生成器。端点、鉴权、数据库迁移、门店业务权限和专项功能开关保持原有边界。

## §2 设计与计划

沿用 Java 21、Maven profile 和 Spring Boot 自动配置。仅改默认值仍允许环境与产物冲突，因此删除模块级 enabled、deployment 绑定。宿主包含 Web 即具备入口，含 Core 用本地实现，仅 Web 和必要的客户端构件时访问独立服务。独立进程负责本地实现。缺少服务地址、数据库或凭证仍按原合同拒绝启动或调用。

| 步骤 | 改动与验证 |
|---|---|
| 1 | 在 shop-app 的 IntegrationRegistryTest、两组 EmbeddedWiringTest 和模块装配测试中先验证无配置加载、旧值无效、排除和远程隔离 |
| 2 | 对齐 backend 与 shop-app POM 的构件选择，移除两份 DeploymentConfiguration。shop-gateway 的 IntegrationRegistry 和 ServiceExecutionSourceConfiguration 按构件装配 |
| 3 | 在 backend-modules/shop-industry-{food,beauty} 清除重复组件条件，保留端角色和专项条件。调整独立服务配置、测试夹具与验证脚本 |
| 4 | 更新后端及两模块 README、网关说明和部署示例，执行针对性测试并检查可执行 jar 的 BOOT-INF/lib |
| 5 | 先将 SQL 扫描范围测试切至新目录，验证旧扫描器漏检。迁移整个目录，更新所有路径、标识符、文档名称与链接，核对文件集并从新目录构建 |

## §5 验收证据

| 条件 | 验收测试 | 验证结果 |
|---|---|---|
| AC1 | `IntegrationRegistryTest.industryRoutesFollowPackagedModules`、`FoodHostConfigurationParsingTest.realHostOnlyRegistersPackagedModules` | 默认包无行业路由和本地 SQL 会话，旧开关与网关覆盖值无法开启入口 |
| AC2 | `FoodEmbeddedWiringTest`、`BeautyEmbeddedWiringTest` 的 `hostClasspathMatchesSelectedBuild` 和 `packagedWebLoadsWithoutRuntimeSwitches` | 单选、双选均无需启用配置。双选内嵌时宿主同时注册两组路由和 SQL 会话 |
| AC3 | `IntegrationRegistryTest.onlyRemoteModulesRequireAnAddress`、`BeautyEmbeddedWiringTest.standaloneAutoConfigurationProvidesBothRemoteServicesWithoutCore`、`ReportStandaloneWorkerWiringTest.workerHasRemoteFactsDayAndCorrectionPortsWithoutPublicControllersOrLocalCore` | 独立接入要求服务地址，宿主无本地 Core，worker 无公开入口 |
| AC3 | `FoodDeploymentContractTest`、`BeautyDeploymentContractTest` 的 `standaloneServerHasNoPublicClientMappings` | 两个独立服务均未暴露端侧路由 |

Java 21 下先复现美业 Web 无开关时未装配，再用 [构建说明](../../backend/README.md#可选业务模块) 中的组合逐一检查宿主 jar 的 `BOOT-INF/lib`。下表只列餐饮和美业构件。各组合均构建成功，跳过项为依赖特定构建形态的测试。

| Maven profile | 宿主实际构件 | 装配测试输出 |
|---|---|---|
| 默认 | 无 | Tests run: 25, Failures: 0, Errors: 0, Skipped: 5 |
| food-embedded | food-api、food-web、food-core | Tests run: 25, Failures: 0, Errors: 0, Skipped: 4 |
| beauty-embedded | beauty-api、beauty-web、beauty-core | Tests run: 25, Failures: 0, Errors: 0, Skipped: 5 |
| food-embedded,beauty-embedded | 两组 api、web、core | Tests run: 25, Failures: 0, Errors: 0, Skipped: 4 |
| food-standalone,beauty-standalone | 两组 api、web，另含 beauty-channel | Tests run: 25, Failures: 0, Errors: 0, Skipped: 1 |

补强宿主配置解析断言后，在默认、双内嵌和双独立接入三种组合下分别重跑，均得到以下结果。

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
```

餐饮专项共 1262 项，跳过 65 项。美业检查脚本报告 285 项。两项检查均无失败。独立服务与架构专项 56 项全部通过。独立服务缺少数据源配置时按预期拒绝启动。本次未执行真实 MySQL 端到端测试或部署。

### AC4 目录迁移核验

将 SQL 范围测试先切到新路径时，原有 16 项中有 14 项失败。迁移后 `beautySqlAndJavaUseTheSamePortabilityRules`、`commerceModuleSqlIsScanned` 和 `missingRequiredRootFailsExplicitly` 等 17 项全部通过。目录缺失会使检查失败，避免漏扫。

| 新目录下的构建 | 实际来自四个工程的构件数 | 核验 |
|---|---:|---|
| 默认零售 | 0 | BUILD SUCCESS |
| 餐饮、美业独立接入 | 5 | BUILD SUCCESS |
| 餐饮、美业内嵌，含商城接入和两项桥接 | 12 | BUILD SUCCESS |

逐一检查 `BOOT-INF/lib`。零售和联合构建单独执行 `package -DskipTests`，测试结果另列。商城共用 starter 所属的 `ai.neargo.commerce` 不计入可选的 `ai.neargo.shop` 商城接入工程。

| 测试或检查 | 结果 |
|---|---|
| `OrphanModuleTest.noJavaOutsideTheMavenBuild` 及同类检查 | Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 |
| `CommerceArchitectureTest.hostExcludesModulePackagesAndDefaultBuildOmitsCommerceIntegration` 及同类检查 | Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 |
| 网关清单与文档 | 重新生成 2129 条入口，四份清单逐字节一致。62 处相关链接可解析 |
| 工作区检查 | 四个工程的相对文件名集合与迁移前一致。版本管理范围内旧目录引用为 0 |

以下为迁移前后复现的历史失败记录。后续修复和复验结果见[业务模块构建与数据库守卫修复](TDD-业务模块构建与数据库守卫修复.md)。

- 联合构建的 Java 专项共 33 项，2 项失败，3 项跳过。`CommonTableAccessTest` 指向 `SandboxSkuRefundConsumer`，`PlatformTableAccessTest` 指向 `DbMpSessionService`。
- JDK 21 下 11 份 Node 测试共 111 项，97 项通过，14 项失败。失败项与原副本一致，涉及餐饮迁移与配方断言、收银验收脚本及其依赖的历史记录。
- SQL 方言扫描报告 22 个文件中 35 处未纳入基线的用法。归一化目录名后输出逐字节一致。

## §6 实现对账

步骤 1–4 按迁移前工作区相对 HEAD 的差异分组统计，路径按新目录展示。共享工作区未提交。

| 对应 §2 | 路径 | 文件数 | 核对结果 |
|---|---|---:|---|
| 1、2 | backend | 28 | 含宿主、网关、持久层、构建说明与回归测试 |
| 3、4 | backend-modules/shop-industry-food | 265 | 删除重复启用条件及测试参数，集中判断远程调用 |
| 3、4 | backend-modules/shop-industry-beauty | 87 | 统一自动配置、独立服务与构件依赖 |
| 3、4 | scripts | 13 | 更新构建、部署与检查脚本，美业检查入口改名为 `check-beauty-module.sh` |
| 4 | docs/technical | 6 | 同步网关与两行业部署说明，含本文 |

验证中发现两处额外依赖。餐饮原生集成测试引用商城代码，改由 `food-verify` 引入该测试目录，保证仅打包餐饮也能编译。美业独立服务补齐数据源注册和运行时加密库依赖。美业检查确认 `BeautyBm04AssemblyTest.wireAddsNoMigrationAndPublicApiCountsRemainStable` 已通过，已移除对应的历史失败记录。

步骤 5 整体迁移 2140 个文件，含餐饮 1247、美业 405、商城接入 441、零售商城桥接 47。新增 [业务模块目录](../../backend-modules/README.md)，同步 Maven 工程引用、部署与检查脚本、提交钩子、测试、设计图、文档索引和历史资料的源码路径。商城架构测试改为核验宿主排除规则是否匹配业务包，并按 Maven 坐标区分共享构件和可选业务模块。已执行的 Flyway 迁移保留原始字节。
