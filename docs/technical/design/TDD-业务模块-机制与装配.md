# TDD 业务模块的构建与装配

状态：已实现 · 2026-12-28 更新

[ADR-019](../ADR/ADR-019-行业工作流做成独立业务模块.md) · [业务模块功能清单](../reference/业务模块功能清单.md) · [验收记录](../TDD-餐饮与美业按需打包.md)

## 1. 业务范围

按需交付的业务流程放在 [backend-modules](../../../backend-modules/README.md)。餐饮、美业和销售渠道各自包含多个 Maven 构件。构建选择对整个部署生效，具体门店仍需满足授权和业务条件。

| 决策 | 依据 |
|---|---|
| 产物提供哪些业务 | Maven profile 和最终 jar 依赖 |
| 进程提供哪类入口或任务 | Spring 的 api、ops、worker 职责 |
| 门店可以使用哪些功能 | 门店业务配置、权限与专项功能开关 |
| 主体适用哪些支付通道 | `sys_industry` 和 `mch_entity.industry` 等准入数据 |

## 2. 构建

[聚合 POM](../../../backend/pom.xml) 选择参与构建的源码，[宿主 POM](../../../backend/shop-app/pom.xml) 选择随应用发布的依赖。使用 `-pl shop-app -am` 构建宿主及其依赖。测试专用的 `food-verify`、`beauty-verify` 用于专项检查。部署参数见[构建说明](../../../backend/README.md#可选业务模块)。

第三方销售渠道单独选用 `commerce-embedded`。餐饮和零售按需增加各自的桥接模块。不选择销售渠道时，宿主仍保留门店采购商城。构件边界和验证组合见[验收记录](../TDD-业务模块构建与数据库守卫修复.md)。

## 3. 启动

宿主的通用扫描排除业务模块的包。模块通过 Spring Boot 的 `AutoConfiguration.imports` 声明配置入口。网关根据 Web、Core 自动配置类是否随包提供识别餐饮、美业和销售渠道。销售渠道目前仅支持宿主同时打入 Web 和 Core。独立的 `commerce-server` 提供内部合同，不注册商家和运营入口。

| 打入宿主的构件 | 入口 | 写入责任 |
|---|---|---|
| 无 | 不注册，网关拦截 | 无 |
| API、Web、Core | 按进程角色注册 | 宿主内的 Core |
| API、Web 及所需客户端（餐饮、美业） | 按进程角色注册，需配置服务地址 | 独立服务 |

独立接入时，美业客户端来自 `beauty-channel`，餐饮客户端由 `food-web` 提供。宿主不得引入对应的 Core 或 Server。两种形态共用端侧 API 契约，内部调用继续遵守签名、超时和幂等约束。

## 4. 数据与业务边界

交易、支付、库存、会员资产等能力由所属模块提供。餐饮和美业通过契约调用，业务专属状态保存在各自的数据源内。模块迁移历史相互隔离，构建选择不替代数据迁移或授权。

## 5. 验收

检查宿主 jar 的 `BOOT-INF/lib`、网关路径和 Spring 注册结果。默认包不含餐饮、美业、销售渠道及两项桥接。仅选餐饮和美业也不引入销售渠道。独立接入时宿主不注册本地写入实现。详见[餐饮与美业验证](../TDD-餐饮与美业按需打包.md)和[销售渠道验证](../TDD-业务模块构建与数据库守卫修复.md#销售渠道按需装配)。

## 2026-12-28 · M01～M07 构建矩阵

### §0 需求与落点

依据[销售渠道 AC15](../../requirements/PRD-统一销售渠道接入.md)、[网关权限 AC4、AC5](../TDD-网关层与统一权限-五层架构对齐.md)及本次确认的构建矩阵。

| 范围 | 验收条件 |
|---|---|
| M01、M02 | Maven 统一选择形态，桥接缺前置模块、同时选择本地与远程写入时构建失败，不能靠本地仓库补齐。 |
| M03、M04 | 运行时配置不能改变打包选择。移走业务模块源码仍能编译默认宿主，检查最终包和传递依赖。 |
| M05 | 排除模块不引入专属迁移、Mapper 和连接池。MySQL 9 分别跑空库初始化及有历史版本的升级。 |
| M06 | 验证入口、专有权限、任务与事件监听器边界，保留共享权限及门店授权规则。 |
| M07 | 采购商城和第三方销售渠道的权限归属与构建选择互不影响。 |
| 自动化 | 七种交付组合，另测仅渠道和独立服务入口。校验 Maven 返回码、实际测试报告和可执行 JAR。推送及 CI 使用同一入口。 |

### §1 影响范围

沿用现有 Maven profile、网关前缀与权限码。保留三类独立迁移历史、已部署 SQL、交易侧新外部应收准入和专项开关。支付、库存、打印等原有来源保持不变。未选择本地行业实现时不为仅供行业模块使用的配置建立连接。独立服务仅按自身职责装配。

### §2 计划

1. 在宿主测试补齐权限、装配、数据源隔离负例。用 Maven validate 复现桥接缺依赖。对打包检查增加错误构件、过期或缺失报告等负例。
2. 在聚合 POM 和宿主 POM 整理 profile 和前置检查。网关与功能点登记共用构件标识，校准数据源注册与扫描范围。
3. 新增 scripts/check-business-modules.py，在隔离副本编译、运行各形态测试并检查嵌套 JAR。用打包构件在临时 MySQL 9 验证空库和升级路径，不访问配置库。
4. 接入 check-head-compiles、缓存校验、pre-push 和 backend 工作流，同步部署指南。保留现有各专项数量、失败清单与数据库规则。

### §3 构建边界

默认宿主的公共库不应携带行业实现。餐饮与渠道共用的内部范围凭证按原协议单独打成 `shop-internal-scope`，仅由这两类 API 传递引入，保留包名、类名、请求头和签名格式。采购商城和美业不依赖它。渠道事件监听器在 Jackson 和来源服务完成声明后再判断依赖，仍受事件投递专项配置控制。

### §4 运行与升级

构建入口和组合见[业务模块构建矩阵](../../../backend-modules/README.md#构建矩阵)。从全量包切换为精简包时，只变更构建参数，不删除既有业务表和历史记录。重新加入模块前，按该模块的迁移策略准备数据库。没有本地行业实现时仍校验具名数据源配置，只有行业独占的池和显式绑定不注册。共享池及未绑定模块的默认别名沿用原契约。

### §5 验收记录

| 任务 | 可重复检查 | 本次结果 |
|---|---|---|
| M01 | `check-business-modules.py` 的 `build` 和 `check_coordinates` | 10 个成品包的 Maven 坐标与选择一致，包括同名的两组 commerce-api、commerce-core |
| M02 | `INVALID` 的六次 Maven validate | 未知 profile、缺前置模块和双写均按指定原因拒绝 |
| M03 | `IntegrationRegistryTest.industryRoutesFollowPackagedModules`、`salesChannelRoutesFollowTheJarEvenWithConflictingMallAndGatewaySettings` | 旧运行时配置不能改变交付范围，独立入口继续校验服务地址 |
| M04 | 无业务源码的首轮构建、`MatrixTest.test_host_cannot_embed_module_classes_or_migrations` | 默认包排除业务实现和内部范围凭证，两种桥接均无残留 |
| M05 | `BusinessModuleBoundaryTest.industryPoolRequiresALocalWriterUnlessShared`、`FoodHostConfigurationParsingTest.realHostOnlyRegistersPackagedModules`、`BusinessModuleMigrations.main` | 专属池、Mapper、迁移按构件隔离。餐饮 37、美业 12、渠道 18 份迁移在两条路径上均通过校验 |
| M06 | `realHostOnlyRegistersPackagedModules`、`FunctionRegistryTest.everyCodeUsedByAnEndpointIsRegistered`、`MerchantRoleFlowTest.assignablePermsComeFromBackend` | 入口、任务、商品和税务监听器按条件注册。默认零售排除 7 项美业权限，内嵌与独立入口均完整提供 |
| M07 | `BusinessModuleBoundaryTest.permissionsFollowThePackageEvenWhenMallSettingsDisagree`、`CommerceMapperScanIsolationTest.channelComponentsFollowBuildProfilesIndependentlyOfThePlatformMall` | 采购商城保留，渠道权限和采购权限互不代开 |

在仓库根目录使用 JDK 21 执行 `python3 scripts/check-business-modules.py --offline`，输出节选如下。

```text
MySQL 9.7.4 matrix_empty 迁移与校验通过
MySQL 9.7.4 matrix_upgrade 迁移与校验通过
业务模块矩阵通过，10 组构建、6 组非法组合、MySQL 9 空库与升级
```

额外验证了 Docker MySQL 9.7.2 两条路径。销售渠道专项按原脚本核对 5 份独立报告，宿主、持久化、Web 与独立服务合计 38 项，零失败、零跳过。全量装配复验中，宿主 20 项及数据源 5 项均无失败、无跳过，包括 `CommonTableAccessTest`、`PlatformTableAccessTest`。网关及角色接口在默认零售、独立美业和内嵌美业下分别执行 16 项，均无失败、无跳过。内嵌美业在临时 MySQL 9 上使用转为 MySQL 语法的测试夹具和原始美业迁移，未在 H2 上模拟 MySQL 迁移。

`node --test --test-concurrency=3 scripts/tests/*.test.mjs` 输出 `tests 380 / pass 380 / fail 0 / skipped 0`。`node scripts/check-sql-portability.mjs --check` 保留原报告，三份历史迁移通过原文哈希和隔离 MySQL 9 执行校验。

### §6 实现对账与偏差

| §2 步骤 | 实现与核对 |
|---|---|
| 1 | 新增权限、数据源和矩阵负例。初次 `BusinessModuleBoundaryTest` 两项均失败，修复后通过。角色接口断言按构建参数列出完整期望，并保留重复项检查 |
| 2 | 聚合与宿主 POM、`BusinessModules`、网关登记、数据源注册及渠道事件自动配置。实测拼错 profile 仍能构建，补充 Enforcer 校验。零售带渠道时监听器可能早于 Jackson 判断依赖，补齐自动配置顺序 |
| 3 | `scripts/check-business-modules.py`、`scripts/lib/module_mysql.py`、`backend/shop-app/src/module-verify/java/ai/neargo/shop/config/BusinessModuleMigrations.java`。全量矩阵通过 `module-verify` 编译迁移验证器。成品核验再用包内依赖独立编译执行，避免加载测试资源。嵌套包检查在公共库发现范围凭证，抽取为独立共享构件。测试容器初始化曾误连临时进程，15 个原生用例改用容器回环 TCP 验证目标库就绪 |
| 4 | `check-head-compiles.sh`、`backend-gate-cache.sh`、`deploy-backend.sh`、pre-push 和 backend 工作流共用矩阵或输入清单。原专项测试数下限和失败基线不变。工作区验证不签发提交验收记录 |

补充修复架构检查发现的 `LoginIdentityServiceImpl` 全限定注解引用，仅改为 import。当前是未提交的工作区对账，不登记提交号或部署记录。

## M08 起 · 部署与前端联动

### §0 验收范围

沿用[网关 AC4、AC5](../TDD-网关层与统一权限-五层架构对齐.md)、[门店矩阵](../TDD-B端门店功能矩阵与方案准入.md)和[销售渠道 AC15](../../requirements/PRD-统一销售渠道接入.md)。上轮待办在 M07 后按主题列出，本轮按以下顺序编号。

| 编号 | 验收条件 |
|---|---|
| M08 | 用相同构建参数打包与部署。包内清单与成品依赖不符时拒绝交付。启动日志展示装配结果 |
| M09 | 可检查历史环境变量，保留专项控制。能验证增加、移除、升级和回滚，避免选错服务或回滚目标 |
| M10 | 在独立 MySQL 9 副本上运行餐饮及销售渠道服务，验证内部鉴权、持久化与重启 |
| M11 | 商家上下文和方案、门店功能矩阵排除未交付的业务。通配权限、独立权益均不能复活缺失的模块 |
| M12 | 顾客端仅展示已提供的业务入口，商家和顾客端历史消息、推送和跳转遵循相同边界 |
| M13 | 运营端按实际交付范围裁剪权限与菜单，采购商城保持独立。会话变更、旧接口缺字段或请求失败不沿用过期授权 |
| M14 | 自动化验证前后端契约、构建与配置，统一模块说明及部署文档，保留现有架构与 SQL 检查 |

### §1 契约

三端既有的启动、商家上下文、运营身份接口增加只读 businessModules 字段，枚举 food、beauty、sales-channel、food-commerce、retail-commerce。只返回相应端需要的代码。缺失和未知代码一律不授予额外能力。后端根据自动配置类确定范围，门店权益、平台凭据、角色和服务端鉴权仍独立生效。保留零售、采购、付款、资质和意向登记。无新增库表、权限码或运行时装配配置。

### §2 实施计划

1. 先补默认包、通配、门店独立授权、错误清单、旧链接和会话切换的负例，再统一构件识别、启动日志及各接口的投影。
2. 建立共用构建与成品核对入口，部署和回滚沿用锁、版本和健康校验。检查环境模板，在隔离副本验证独立服务。
3. b-app、c-app、ops-web 和 Pocket 复用业务代码与路径匹配规则，接入既有菜单、消息和导航。Pocket 通过门店 features 响应同时获取 businessModules 和功能矩阵，避免两次请求跨版本，防止切店和深链绕过。环境变量只操作本地模板及副本。运行各端类型检查、单测、构建矩阵和文档校验。

### §3 成品与上线

构建清单只用于核验。由 `BusinessModules` 检测类路径中的入口和实现，登记结果供网关、权限和接口投影共用。宿主有独立入口时允许访问远程服务，本地写入仍需要相应 Core。餐饮渠道桥接同时依赖餐饮入口和销售渠道，零售渠道桥接依赖销售渠道。采购商城保持独立。

[交付流程](../../../backend-modules/README.md#交付流程)提供构建、验包、预演和回滚命令。发布按目标提交核对清单、迁移和实际 JAR，锁内检查目标服务、当前链接及历史记录。回滚复用上一个不同版本并检查提交号和健康状态。历史变量只在本地检查或生成新副本，不改服务器。数据库只前向迁移，应用回滚前先确认旧版能读取当前结构。

### §4 接口与客户端

| 入口 | 返回范围 | 准入与失效 |
|---|---|---|
| `GET /biz/context` | 已交付模块和角色权限 | b-app 切店或更换会话时清空旧状态，丢弃晚到的响应。校验模块后再判断通配权限 |
| `GET /biz/stores/{storeNo}/features` | 同一响应里的模块和本店功能 | Pocket 使用同一份快照校验首页和目标页。未交付餐饮桥接时仍可按原权益进入厨房 |
| `GET /mp/config/bootstrap` | 仅餐饮和美业 | c-app 刷新配置后检查消息、推送和页面跳转 |
| 运营登录与当前身份 `StaffVO` | 已交付模块和运营权限 | ops-web 刷新身份后更新菜单。会话切换或范围收窄时清空旧菜单。浏览器不持久化授权范围 |

模块代码只决定业务能否提供。权益、岗位、凭据和专项准入仍按原规则判断。旧版接口缺字段时保留基础业务，关闭可选入口。先升级宿主，再升级客户端。当前 b-app、c-app、ops-web 只处理已有页面和导航，未新增行业操作页。

本仓客户端验收显式传入 `--client-runner` 可执行文件，参数依次为场景名和私有 ready 文件路径。验收要求进程成功退出并单独输出 `PASS <场景名>`。门店认领、渠道认领、商家链路和统一进件场景分别为 `store-claim`、`channel-claim`、`chain`、`unified-nearpay`，缺少程序直接拒绝。独立 `nearpay` 场景允许仅验收服务端，结果分别记录。Java 本地联调通过 `BAPP_PLATFORM_CLIENT_RUNNER` 指定程序、 `BAPP_PLATFORM_SCENARIO` 选择 `merchant-platform` 或 `store-relink`。不推断相邻工程位置。

商家端分阶段计划仍按[开店接口清单](../../api/backend-ui-delivery-onboarding.json)和[验证码清单](../../api/backend-ui-delivery-auth-captcha.json)逐条验收。先接挑战和验证，再接开店、门店上下文与权益，最后验收对应终端会话、方案和功能矩阵。每项需具备本仓真实调用、成功及拒绝测试后才能退出待接入清单。Pocket 调用不代替本仓页面交付。

### §5 验收记录（2026-12-28）

| 编号 | 可复核的证据 | 本地结果 |
|---|---|---|
| M08 | `scripts/check-business-modules.py --offline`、 `test_business_modules.py` | 10 组构建通过，6 组非法组合按预期拒绝。验证实际依赖、清单、迁移、入口和缺失报告 |
| M09 | 成品切换、 `test_module_release.py` | 零售、增加餐饮、升级全量、移除业务、回滚全量均核验成功。两组 Python 测试共 8 项通过，发布脚本通过模拟 SSH 验证 |
| M10 | 独立服务和临时 MySQL 9.7.4 副本 | 两个真实服务进程验证了签名、越权拒绝、库存变更、幂等重放和餐饮重启。渠道验证覆盖内部鉴权和不存在的资源 |
| M11 | `BusinessModuleBoundaryTest`、 `MerchantRoleFlowTest` 和门店矩阵用例 | 未交付模块对店主也不可见。宿主定向测试 58 项通过，含两项数据库访问架构测试，无跳过 |
| M12 | `BootstrapFlagsFlowTest`、 `business-modules.test.ts`、应用单测和 Pocket 导航测试 | b-app 414 项、c-app 645 项通过，两端 vue-tsc 通过。Pocket 六个 Gradle 模块测试及真实后端调试包构建通过 |
| M13 | ops-web 身份、菜单和页面测试 | TypeScript 及 1503 项测试通过。通配授权不会恢复未交付业务，采购商城入口保留 |
| M14 | SQL、脚本、接口及生成物 | 380 项 Node 脚本测试通过。冻结三份迁移的原文和 MySQL 9 执行均通过，原始 5 处扫描命中保留。接口出口基线未增加，29 个生成器和 348 个界面一致 |

独立服务复验需要本机 `127.0.0.1:3308` 上已有历史的 `food_host_smoke` 测试模板和私有客户端配置。脚本只读取模板， `--upgrade-clone` 仅升级临时副本，重启后严格校验。

```bash
mvn -B -f backend/pom.xml -Pfood-embedded,food-verify,commerce-embedded,food-commerce-embedded \
  -pl :food-server,:commerce-server -am package -DskipTests
python3 scripts/verify-food-standalone-mysql.py --mysql-defaults "$MYSQL_DEFAULTS" \
  --template food_host_smoke --upgrade-clone \
  --food-jar backend-modules/shop-industry-food/food-server/target/food-server-*.jar \
  --commerce-jar backend-modules/shop-commerce-integration/commerce-server/target/commerce-server-*.jar
```

### §6 实现对账与偏差

1. 对应 §2 第 1 步。初次未交付餐饮仍能通过店主权益看到功能，修正为先按实际装配筛选候选功能。商家接口示例与 [OpenAPI](../../api/openapi-b-onboarding.json) 同步。Android 清单中 29 条可在 Pocket 核实。T10 活动成效仅保留[历史 Android 凭据](../evidence/handheld-activity-effect-20261127/android-source.json)，校验固定摘要及处理器，当前 Pocket 暂未实现。
2. 对应第 2 步。发布预演与回滚验证限本地，未连接生产、修改服务器环境、回退生产代码或提交外卖平台订单。独立服务验证未覆盖外部平台完整菜单、接单和售后链路。
3. 对应第 3 步。按确认范围接入三端与 Pocket，保留相邻客户端工程和历史交付记录。未执行真机和依赖外部客户端程序的联调。首次共享包全量测试中 `entity-alignment.test.ts` 有 5 项失败。现已修复并通过全量回归，见[共享实体对账](../TDD-业务模块构建与数据库守卫修复.md#共享实体对账)。
