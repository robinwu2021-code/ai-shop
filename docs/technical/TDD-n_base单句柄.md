# TDD-n_base 单句柄：平台与公共合成一个句柄，n_base 表不再经主库访问

> 状态：已实现（2026-12-03）· 档位：1（改配置项 `shop.modules.platform/common.datasource` 的语义；修订 ADR-066 的「每模块各自绑定」）
> 依据：[基础功能域 · 旧库引用审查](基础功能域清单/40-旧库引用审查.md) §5 S1–S3；用户 2026-12-03「先做 S1–S3」。
> 上游：[TDD-平台基础库与基础能力库合并为n_base](TDD-平台基础库与基础能力库合并为n_base.md)（两个库已合成 n_base）。

## §0 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | Given 平台、公共两个模块只绑了其中一个，When 启动，Then 两个句柄指向同一组 {DataSource, SqlSessionFactory, TxManager} | `ModuleDataSourceRegistrar#baseBinding` |
| AC2 | Given 两个都绑了、但绑到不同的数据源名，When 启动，Then 拒绝启动并说明原因（同库两池会把同事务的写静默拆成两个事务） | 同上 |
| AC3 | Given 两个都没绑，When 启动，Then 两个句柄都是主库（与改动前一致） | 同上 |
| AC4 | 验证码、商户注销的套餐检查、commerce 门店目录读 n_base 表时走平台句柄，不走主库 | `OtpConfiguration`、`MerchantDeregisterChecks`、`CommerceStoreDirectoryConfiguration` |

## §1 设计

**一个句柄**：n_base 上只有一个库，平台与公共再各绑各的没有意义，还会让一个业务事务里的写分到两个池、两个事务管理器。规则：

```
base = shop.modules.platform.datasource ?: shop.modules.common.datasource ?: （主库）
两个都写了且不同 → 启动失败
platform、common 两组别名都指向 base
```

为什么「显式绑定优先于主库」：主库不一定是 n_base（166 的主库是旧版全量库），只要有一方显式绑了 n_base，另一方回落到主库就会读写旧副本。
标记接口 `PlatformTableMapper`、`CommonTableMapper` 本轮不改名（25 个 Mapper、共享工作区，收益只是名字），两者扫进的工厂已经是同一个。

**S2 / S3 收窄**：审查 §3 列的其余项逐个看了事务边界，下列不能只换数据源，本轮不动，原因写在 [40-旧库引用审查](基础功能域清单/40-旧库引用审查.md) §7：
核心发号（`sys_sequence` 与不在 n_base 的 `core_document_number` 在调用方的业务事务里成对写）、事件消费与外发（`sys_event_consumed`、`sys_outbox*` 随业务事务）、`SysIdempotentMapper`（防重随业务事务）、套餐购买与套餐 Mapper（与主库的 `mch_plan_*` 同事务；订阅与套餐 12-02 定为独立领域）、收款来源（与 `payment_collection_scope/stream`、`notify_message` 同事务）、`MerchantApplyMapper`（审批入驻在主库事务里经平台端口开主体）、`StoreFavoriteMapper` 与 `AppVersionMapper`（单表，但要连事务管理器一起改，留到有集成测试时）、预约三个跨库 JOIN 的 Mapper、`StoreRelinkHostFactsPortImpl`（另一会话正在改）。

## §2 计划（改哪些文件）

| 文件 | 改什么 |
|---|---|
| `backend/shop-store-mybatis/.../common/config/ModuleDataSourceRegistrar.java` | 平台与公共共用一个绑定（AC1–AC3） |
| `backend/shop-store-mybatis/.../common/config/ModuleDataSources.java` | 注释改为「n_base 一个句柄」 |
| `backend/shop-store-mybatis/src/test/.../ModuleDataSourceRegistrarTest.java` | 加 4 个用例，AC1–AC3 |
| `backend/shop-app/.../config/OtpConfiguration.java` | 验证码用平台 `JdbcTemplate` 与 `platformTxManager` |
| `backend/shop-gateway/.../merchantbridge/MerchantDeregisterChecks.java` | 套餐检查用平台数据源 |
| `backend/shop-gateway/.../commercebridge/CommerceStoreDirectoryConfiguration.java` | 总是用平台句柄（没绑时它就是主库，行为不变） |

## §5 验证

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `ModuleDataSourceRegistrarTest#platform_and_common_share_one_handle_when_only_one_is_bound`、`#platform_and_common_bound_to_the_same_source_start` | 通过 |
| AC2 | `ModuleDataSourceRegistrarTest#platform_and_common_bound_to_different_sources_fail_fast` | 通过 |
| AC3 | `ModuleDataSourceRegistrarTest#unbound_platform_and_common_stay_on_primary` | 通过 |
| AC4 | 编译 + `ArchitectureTest` + `BizCaptchaServiceTest`、`BizCaptchaHttpTest`；行为在 81 上不变（三处数据源都是 n_base） | 通过 |

## §6 实现记录

```
 shop-app/.../config/OtpConfiguration.java                            |  7 ++-
 shop-gateway/.../commercebridge/CommerceStoreDirectoryConfiguration  | 13 +++---
 shop-gateway/.../merchantbridge/MerchantDeregisterChecks.java        |  6 ++-
 shop-store-mybatis/.../ModuleDataSourceRegistrar.java                | 29 +++++++++++-
 shop-store-mybatis/.../ModuleDataSources.java                        |  8 ++--
 shop-store-mybatis/src/test/.../ModuleDataSourceRegistrarTest.java   | 52 +++++++++++++++
```

测试（2026-12-03，本机 MySQL）：

```
ModuleDataSourceRegistrarTest   Tests run: 9,  Failures: 0, Errors: 0
ArchitectureTest                tests=27, failures=0, errors=0, skipped=1
BizCaptchaServiceTest           tests=8,  failures=0, errors=0
BizCaptchaHttpTest              tests=8,  failures=0, errors=0
mvn -o -pl shop-gateway,shop-app compile   rc=0
```

**偏差说明**：§2 原计划新建 `ModuleDataSourceRegistrarBaseHandleTest`，实际把用例加进已有的 `ModuleDataSourceRegistrarTest`（同一个被测类，复用它的装配辅助方法）。S3 计划的 Mapper 搬迁全部不做，原因见 §1 与 40 审查 §7。

## 部署影响

- **81**：现配 `common → common61`、平台未绑。部署本版本后平台句柄也走 `common61`（同为 n_base），**平台的全部流量换到 common61 的连接池**：部署前把 `shop.datasources.common61.max-pool-size` 调到与主库相当，或显式写 `shop.modules.platform.datasource=common61`。
- **166**：切库时只需把平台（或公共）绑到指向 n_base 的数据源名，另一个自动跟随。

**修正（2026-12-03，商品訂單域审出）**：`CommerceStoreDirectoryConfiguration` 直接 `@Qualifier(platformDataSource)` 注入，在没有数据源注册器的精简装配里（`CommerceAccessSecurityFlowTest#missingFreshVerifierPreventsAssemblyOnMerchantApi`）提前缺 bean。改为：容器里有平台句柄就用它，否则回落主库（与改动前一致）。复测 `CommerceAccessSecurityFlowTest` tests=5, failures=0, errors=0。
