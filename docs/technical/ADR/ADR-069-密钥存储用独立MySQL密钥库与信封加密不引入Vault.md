# ADR-069 密钥存储用独立 MySQL 密钥库与信封加密，不引入 Vault

状态：**已接受**（2026-12-07 用户确认：「用 MySQL 不引 Vault」「全平台一个密钥库、不在各库各建一套表」「密钥库是独立的库，与业务库不在一起，需要独立配置」「与 KMS 兼容，通过配置切换」）
关联：[TDD-密钥库共享装配与主密钥切换](../TDD-密钥库共享装配与主密钥切换.md) ·
[TDD-支付服务-W5密钥模块](../TDD-支付服务-W5密钥模块.md) ·
[ADR-066 业务模块按配置选数据源](./ADR-066-业务模块按配置选数据源.md)

## 背景

- 敏感信息盘点（文档「敏感信息清单与存储方案」）列出平台、商户、门店、顾客四类要加密的内容，
  其中商户渠道凭据、发票平台密钥、终端设备密钥等至今有明文落库的。
- 仓库里已有平台级密钥模块 `backend/secret`（契约 `SecretVault` / `KeyRegistry` / `KeyVault` / `CredentialVerifier`，
  AES-256-GCM 信封加密，七张 `sec_*` 表），ai-shop 在 166 上已连独立的 `n_secret` 库。
- 但「怎么连密钥库」的装配被抄了三份：ai-shop `SecretDataSourceConfig`、inventory `InventorySecretConfig`、
  near-pay 删掉前的 `SecretModuleConfiguration`。near-pay 12-04 起改成明文 `PlainSecretVault`。
- 是否引入 HashiCorp Vault 需要定下来。

## 决策

1. **不引入 Vault（含 OpenBao）。** 密钥存储用 MySQL + 信封加密：数据密钥逐条随机生成，主密钥只包裹数据密钥、不落库。
   理由：Vault 是要独立部署的有状态服务（高可用要 3 节点、重启要解封、单独备份监控），对平台现在的规模
   换来的能力（动态库账号、PKI）用不上，而 Vault 不可用时所有取密钥的请求都失败。
2. **全平台一个密钥库、一套 `sec_*` 表**；密钥库是**独立的库（可独立实例）**，不与任何业务库同处。
   各服务按命名空间（`SecretNamespace`）分数据，隔离靠：主密钥按命名空间下发（主隔离）、每服务一个库账号且不授 DELETE、
   附加认证数据把密文绑在行上。
3. **用密钥的服务都独立配置密钥库数据源**（`neargo.secret.datasource.*`），不复用业务数据源、不跨 schema 访问。
   只有测试与本机可以显式声明 `share-primary=true` 借用主数据源。
4. **装配收成一个 starter**：`secret-spring-boot-starter`，各服务只加依赖与配置，不再各写一份装配。
5. **迁移只由一个持有者负责**：`neargo.secret.flyway.enabled` 默认 `false`，其他进程启动时只校验表结构；
   166 一类应用账号没有 DDL 权限的环境，由 root 执行迁移。
6. **与 KMS 兼容靠配置切换**：每把主密钥声明 `provider`（`ENV` / `KMS`），同一环境可混用（迁移期），
   按别名路由；切到 KMS 后用现有重新包裹任务把数据密钥改由 KMS 包裹，业务密文不动。
   缺 KMS 适配器而配了 KMS 条目时启动失败，不悄悄退回注入式。
7. **Nacos 不存密钥**：Nacos 只放非机密的公共配置（密钥库地址、连接池、环境），口令与主密钥走环境变量 / 容器密钥。

## 后果

- 新服务接入只需：依赖 starter、配密钥库地址与本服务库账号、注入本命名空间的主密钥。
- 配置前缀统一成 `neargo.secret.*`，旧前缀 `shop.secret.*` 一旦出现就启动失败并给出新名字 —— 166 下次发版要同步改配置。
- 密钥库成为所有持密钥服务的共同依赖；它和业务库同在一套 MySQL 运维体系里，不新增一种中间件。
- 以后真有跨云共享、动态库账号或合规要求独立密钥系统时，优先把主密钥换成云 KMS（第 6 条），而不是整体迁到 Vault。
- **换密钥库必须按原 id 迁行，不得只换地址**：业务表里存的是 `sec_secret_blob.id`，换库不迁行，引用就会悬空或落到别人的行上。2026-11-28 .81 从 `ai_shop_ume` 换到 `n_secret` 时没迁，发票凭据撞上 PAY 命名空间的行（B10，`NAMESPACE_MISMATCH`）。当天的临时修法是改成明文列（43defa9d6），已由 [TDD-发票凭据回到密钥库](../TDD-发票凭据回到密钥库-2026-12-07.md) 撤回。
- **业务读自己的密文用 `SecretVault.open(KeyOwner, SecretRef)`**：命名空间与归属（owner_type / owner_id）都对上才解密。只比对命名空间时，同命名空间的悬空引用会静默解出别人的密文（2026-12-07 补）。
