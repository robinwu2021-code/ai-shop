# TDD-密钥库共享装配与主密钥切换

状态：已实现（2026-12-07）
档位：2（选型 + 跨服务装配 + 配置项改名）· 决策见 [ADR-069](./ADR/ADR-069-密钥存储用独立MySQL密钥库与信封加密不引入Vault.md)
关联需求：无 PRD；验收标准由 2026-12-07 会话中用户的决定整理（见 §0）。前序设计：[TDD-支付服务-W5密钥模块](./TDD-支付服务-W5密钥模块.md)
创建：2026-12-07 · 最后更新：2026-12-07

## 验收标准（用户 2026-12-07 口头需求整理）

- **AC1** Given 一个服务依赖 `secret-spring-boot-starter` 并配了 `neargo.secret.datasource.url/username/password`
  When 启动 Then 容器里有 `SecretVault`、`KeyRegistry`、`KeyVault`、`CredentialVerifier`，它们走名为 `secret-pool` 的独立连接池，
  这个池不是按类型注入时的默认数据源。
- **AC2** Given 没配 `neargo.secret.datasource.url`，也没声明 `neargo.secret.datasource.share-primary=true`
  When 启动 Then 启动失败，消息点名 `neargo.secret.datasource.url`（密钥库必须独立配置）。
  声明了 `share-primary=true`（只给测试与本机）时借用 `spring.datasource.*`。
- **AC3** Given 环境里还有旧前缀 `shop.secret.*` 的任何配置 When 启动 Then 启动失败，消息给出对应的 `neargo.secret.*` 新名字。
- **AC4** Given `neargo.secret.flyway.enabled` 未配（默认 false）且密钥库缺表 When 启动 Then 启动失败并说明要由迁移持有者建表；
  Given `enabled=true` When 启动 Then 迁移记在 `sec_flyway_history`，重复启动不重跑。
- **AC5** Given `master-keys[n].provider` 为 `ENV` / `KMS` 混配 When 创建主密钥提供者 Then 按别名路由到各自的提供者；
  配了 KMS 条目却没有 `KmsClient` 适配器 → 启动失败；KMS 条目带 `material` → 启动失败；未写 provider 视为 `ENV`。
- **AC6** Given ai-shop 改用 starter When 跑密钥相关测试 Then 行为不变（开放 API 凭据签发与校验、迁移、连接池配置）；
  shop-app 里不再有自己的密钥装配类。
- **AC7** Given ai-shop 的密钥库地址指向已作废的旧库 When 启动 Then 仍按原规则拒绝（宿主守卫通过 starter 的扩展点接入）。

**不做（本 TDD 之外）**：inventory 与 near-pay 改用 starter（各自仓库、另开会话）；具体云厂商的 `KmsClient` 适配器；
取用结果缓存与密钥库不可用时的降级；孤儿密文清理；Nacos 服务端开鉴权与加密插件。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | 新模块 `secret-spring-boot-starter`：`SecretAutoConfiguration`（数据源、事务、MyBatis 工厂与 Mapper 扫描均 `defaultCandidate=false`） |
| AC2 | `SecretDataSources#create`：`url` 必填，`share-primary` 显式开关 |
| AC3 | `SecretAutoConfiguration` 的旧前缀检查 `LegacyPrefixGuard` |
| AC4 | `SecretSchema#migrateOrVerify`（迁移或校验表结构） |
| AC5 | secret-core 新增 `MasterKeyProviderFactory` / `InjectedMasterKeyProviderFactory` / `KmsMasterKeyProviderFactory` / `KmsClient` / `KmsClients` / `KmsClientMasterKeyProvider` / `CompositeMasterKeyProvider` / `MasterKeyProviders` / `MasterKeyEntry`（移植自 near-pay 删除前的实现） |
| AC6 | shop-app 删 `SecretDataSourceConfig`、`SecretProperties`、`EmbeddedDomainDataSource`，依赖 starter；测试配置改前缀 |
| AC7 | starter 扩展点 `SecretDataSourceGuard`；shop-app 提供一个调 `ModuleDataSourceRegistrar.rejectLegacyTarget` 的实现 |

孤立项：无。

## §1 现状与影响面

- **现有模块**：`backend/secret/{secret-api,secret-store,secret-core}`，契约与信封加密已实现（W5 TDD「已实现」）。
- **重复装配**（本次要收掉的）：
  - ai-shop `shop-app/.../config/SecretDataSourceConfig.java`（前缀 `shop.secret.*`，无独立 url 时回落主数据源，迁移默认 = 非独立库才跑）；
  - inventory `../inventory/inventory-svc/.../InventorySecretConfig.java`（前缀 `inventory.secret.*`，不跑迁移、只用摘要档）；
  - near-pay 删除前的 `SecretModuleConfiguration` + `masterkey/*`（已删，12-04 改为明文 `PlainSecretVault`）。
- **可直接复用**：near-pay 工作区 `acq-gaps-777c9d` 里的 `masterkey/*` 九个类（策略工厂 + 组合 + KMS 适配器端口），逐字移植、改包名与配置前缀。
- **会被改到的**：shop-app 启动装配；测试里写 `shop.secret.*` 的五处；`SecretLifecycleSchedule`（只换注入来源，不改逻辑）。
- **部署影响**：166 上 ai-shop 的 `shop.secret.datasource.*`（指 `n_secret`）与 `shop.secret.env`、`shop.secret.master-keys` 下次发版必须改成 `neargo.secret.*`，
  否则按 AC3 启动失败。166 的 `n_secret` 由 root 建表，应用账号无 DDL —— 与 `flyway.enabled` 默认 false 一致。
- **明确不受影响**：`sec_*` 表结构与迁移脚本（一个字节不动）；`SecretVault` 等契约；业务域（发票、通知、开放 API 凭据）的调用代码。

## §2 方案

### 契约变更

- 端点 / 库表 / 权限码 / i18n：无。
- **配置项**（前缀 `shop.secret.*` → `neargo.secret.*`）：

| 配置 | 默认 | 说明 |
|---|---|---|
| `neargo.secret.env` | 无 | `SANDBOX` / `PRODUCTION`；不配就拒绝加解密（沿用 `SecretSettings`） |
| `neargo.secret.datasource.url` / `username` / `password` / `driver-class-name` | 无 | 密钥库独立连接；`url` 必填 |
| `neargo.secret.datasource.share-primary` | `false` | 只给测试与本机：借用 `spring.datasource.*` |
| `neargo.secret.pool.max-size` / `min-idle` | `4` / 不设 | 连接池 |
| `neargo.secret.flyway.enabled` / `locations` | `false` / `classpath:db/secret` | 只在迁移持有者上开 |
| `neargo.secret.master-keys[n].alias` / `namespace` / `provider` / `material` / `active` | — | `provider` 缺省 `ENV`；`KMS` 条目不得带 `material` |
| `neargo.secret.kms.vendor` | 无 | 类路径上有多个 `KmsClient` 时选一个 |

Nacos 共享配置（模板，只放非机密项；ai-shop 目前不从 Nacos 取配置，这份给以后接入时用）：

```yaml
# dataId: neargo-secret.yaml
neargo:
  secret:
    env: PRODUCTION
    datasource:
      url: jdbc:mysql://<密钥库地址>:3306/n_secret
      username: ${NEARGO_SECRET_DB_USER}
      password: ${NEARGO_SECRET_DB_PASSWORD}
    pool: { max-size: 4 }
```

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/secret/secret-spring-boot-starter/pom.xml` | 依赖 secret-core、secret-store、spring-boot-autoconfigure、HikariCP |
| 新增 | `.../ai/neargo/secret/boot/SecretAutoConfiguration.java` | 由 shop-app `SecretDataSourceConfig` 收拢；自带乐观锁拦截器与审计填充器，不依赖宿主 Bean |
| 新增 | `.../boot/SecretProperties.java` | `neargo.secret.*` 绑定 |
| 新增 | `.../boot/SecretDataSources.java` | 独立连接池创建 + `share-primary` + 宿主守卫 |
| 新增 | `.../boot/SecretSchema.java` | 迁移或校验 |
| 新增 | `.../boot/SecretDataSourceGuard.java` | 宿主扩展点：建池前校验地址 |
| 新增 | `.../boot/SecretAuditFill.java` | 审计列填充（宿主没提供时用，操作人 `SYSTEM`） |
| 新增 | `.../META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | 注册自动配置 |
| 新增 | `secret-core/.../core/{MasterKeyEntry,MasterKeyProviderFactory,InjectedMasterKeyProviderFactory,KmsMasterKeyProviderFactory,KmsClient,KmsClients,KmsClientMasterKeyProvider,CompositeMasterKeyProvider,MasterKeyProviders}.java` | 主密钥按配置切换 |
| 修改 | `backend/secret/pom.xml` | 加模块 |
| 修改 | `backend/shop-app/pom.xml` | 依赖 starter |
| 删除 | `shop-app/.../config/{SecretDataSourceConfig,SecretProperties,EmbeddedDomainDataSource}.java` | 收进 starter |
| 新增 | `shop-app/.../config/SecretLegacyDatabaseGuard.java` | AC7 |
| 修改 | `shop-app/.../config/SecretLifecycleSchedule.java` | 如有对旧配置类的引用则改 |
| 修改 | shop-app 测试：`ConfigurablePoolsTest`、`SecretMigrationTest`、`OpsApiKeyFlowTest`、`OpsKitPassThroughTest`、`PayOpsPassThroughTest` | 前缀与迁移入口 |
| 新增 | `shop-app/src/test/resources/config/application.yml` | 测试统一：`share-primary=true`、`flyway.enabled=true` |
| 新增 | starter 测试 `SecretAutoConfigurationTest`、secret-core 测试 `MasterKeyProvidersTest` | AC1–AC5 |
| 修改 | `deploy/ume/v2-166-release/{数据库更新清单,代码与61库对齐清单}.md` | 前缀改名 |

### 关键接口

```java
/** 宿主扩展点：建密钥库连接池前校验地址（如拒绝旧库）。抛异常即启动失败 */
public interface SecretDataSourceGuard {
    void check(String property, String jdbcUrl);
}

/** 云 KMS 适配器端口：主密钥不出 KMS，只调加密 / 解密；context 作为 KMS 加密上下文 */
public interface KmsClient {
    String vendor();
    boolean usable(String keyId);
    byte[] encrypt(String keyId, byte[] plaintext, Map<String, String> context);
    byte[] decrypt(String keyId, byte[] ciphertext, Map<String, String> context);
}
```

### 实施计划（writing-plans）

1. secret-core：移植主密钥工厂九个类 + `MasterKeyProvidersTest`（先写测试，AC5）。
2. 新建 starter 模块与自动配置 + `SecretAutoConfigurationTest`（AC1–AC4，H2）。
3. shop-app 切到 starter：删三个类、加守卫、改测试前缀、加测试配置（AC6、AC7）。
4. 编译 shop-app 并跑密钥相关测试；`ArchitectureTest`。
5. 更新部署清单与本 TDD §5 §6；状态改「已实现」。

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A. 公用 starter + 一个独立密钥库 | 一份装配、一处管理；无新中间件 | 各服务要配第二个数据源 | ✅ 采用（用户 12-07 定） |
| B. 每服务各建一套 `sec_*` | 故障隔离 | 表与管理分散 | ❌ 用户否决：管理不方便 |
| C. 复用业务数据源跨 schema 访问 | 不多配数据源 | 要求同实例；密钥库不独立 | ❌ 用户定：密钥库独立实例 |
| D. Vault / OpenBao | 动态凭据、PKI | 独立有状态服务、解封、高可用 | ❌ 见 ADR-069 |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 166 发版时没改配置前缀 | ai-shop 起不来 | AC3 启动即失败并给出新名字；部署清单已改；交接里写明 |
| starter 自带的审计填充器替换了宿主的 | `created_by` 变成 `SYSTEM` 而不是登录人 | 宿主容器里有唯一 `MetaObjectHandler` 时沿用宿主的（与现状一致） |
| 数据源标 `defaultCandidate=false` 后，有代码按类型注入拿到的不是它 | 无（现在也不该拿到它） | 现有注入点都用 `@Qualifier("secretDataSource")` |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `SecretAutoConfigurationTest#dedicatedStoreWiresContracts` | ✅ |
| AC2 | `SecretAutoConfigurationTest#missingUrlFails`、`#sharePrimaryBorrowsSpringDatasource` | ✅ |
| AC3 | `SecretAutoConfigurationTest#legacyPrefixFails` | ✅ |
| AC4 | `SecretAutoConfigurationTest#migrationOwnerAndVerifiers`、`SecretMigrationTest`（由 shop-app 移入 starter；真 MySQL 用例给了 `-Dsecret.mysql.url` 才跑） | ✅（真 MySQL 用例跳过） |
| AC5 | `MasterKeyProvidersTest`（8 例，移植自 near-pay）、`SecretAutoConfigurationTest#kmsWithoutAdapterFails` | ✅ |
| AC6 | shop-app `OpsApiKeyFlowTest`、`OpsKitPassThroughTest`、`PayOpsPassThroughTest`、`ConfigurablePoolsTest`、`NoSecretDefaultInConfigTest` | ✅ |
| AC7 | `SecretAutoConfigurationTest#hostGuardRuns`（扩展点被调用）；shop-app 的 `SecretLegacyDatabaseGuard` 随 AC6 的上下文装配 | ✅ |

```
mvn -o -pl shop-app -am test -Dtest='ConfigurablePoolsTest,OpsApiKeyFlowTest,OpsKitPassThroughTest,PayOpsPassThroughTest,
  NoSecretDefaultInConfigTest,SecretAutoConfigurationTest,SecretMigrationTest,MasterKeyProvidersTest'
Tests run: 8,  Failures: 0, Errors: 0, Skipped: 0   -- ai.neargo.secret.core.MasterKeyProvidersTest
Tests run: 3,  Failures: 0, Errors: 0, Skipped: 1   -- ai.neargo.secret.boot.SecretMigrationTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0   -- ai.neargo.secret.boot.SecretAutoConfigurationTest
Tests run: 1 / 2 / 4 / 4 / 9, Failures: 0, Errors: 0 -- NoSecretDefaultInConfigTest / 连接池 / OpsKit 透传 / 支付运营透传 / OpsApiKeyFlowTest
BUILD SUCCESS
```

`ArchitectureTest`（27 例）跑过：1 例失败 `svcModulesMustNotDependOnEachOther`（marketing → promotion），
涉及的文件不在本次改动里、工作区里也没有人改它们，是 HEAD 上已有的问题，与本 TDD 无关。

## §6 对账二 · 设计 → 实现

提交「Secret store: one starter…」对照 §2：

| §2 条目 | 实际 |
|---|---|
| starter 模块（pom、`SecretAutoConfiguration`、`SecretProperties`、`SecretDataSources`、`SecretSchema`、`SecretDataSourceGuard`、`SecretAuditFill`、自动配置登记） | ✅ 一致 |
| secret-core 九个主密钥类 | ✅ 一致 |
| `backend/secret/pom.xml`、`shop-app/pom.xml` | ✅ |
| 删除 shop-app 三个类；新增 `SecretLegacyDatabaseGuard` | ✅ |
| `SecretLifecycleSchedule` | 未改：它只依赖 `SecretLifecycleService`，Bean 由 starter 提供，类型不变 |
| shop-app 测试改前缀；`src/test/resources/config/application.yml` | ✅；`SecretMigrationTest` 由 shop-app 移入 starter |
| 部署清单两份 | ✅；另改了 `deploy/env-templates/shop-app.env.example` 与 `scripts/start-platform-full-local.py`（§2 未列） |
| — | 另改注释与报错文案里的旧前缀：`SecretSettings`、`DigestCredentialVerifier`（含其测试显示名）、`SecretVault`、`SecretException`、`SecretMappers`、`secret-store/pom.xml` |

### 偏差说明

1. **测试不跑密钥库迁移、只校验**：原计划测试配置开 `flyway.enabled=true`，实际测试库的 `sec_*` 由
   `schema-test.sql` / `schema-mysql-test.sql` 建，再迁移会撞「表已存在」。改为只校验，并给校验加
   `@DependsOnDatabaseInitialization`，让它排在宿主的建表脚本之后（starter 因此多依赖 `spring-boot-sql`）。
   这与改造前一致：旧装配在「借主库且没有平台迁移」时也不跑密钥迁移。
2. **非迁移持有者对空库的行为变了**：旧代码借主库时、未开迁移就什么都不做；现在一律校验表结构，缺表即启动失败（AC4 的本意）。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-07 | 用户确认方案口径（ADR-069），要求「给出详细方案然后执行」 |
| 2026-12-07 | 已实现；跑过 §5 所列测试与 `ArchitectureTest`（扫 shop-app 全部类，1 例 HEAD 既有失败与本次无关） |
