# TDD-支付密钥与餐饮启动换绑

状态：本地实现，正式待切换（2026-11-29）。关联 [支付域需求](../requirements/PRD-支付域.md)、[ADR-021](ADR/ADR-021-支付域独立为服务与独立库.md)、[餐饮迁库 TDD](TDD-餐饮域迁移新库.md) 和[数据库清单](design/数据库设计/01-清单.md)。

## §0 验收与归属

| 验收 | 归属 |
| --- | --- |
| 显式配置后两个连接池独立，旧库 URL 在创建连接前报错 | 支付和密钥装配，复用具名数据源的旧库检查 |
| 显式库的迁移可独立启用或关闭 | 各自的 Flyway 入口与历史，保留迁移版本 |
| 餐饮从交易句柄验证商品及订单事实 | 餐饮结构校验与 native MySQL 9 专项 |
| 生产数据逐库对账，脱离旧库整包启动后再切换 | .61 结构清单、生产结构本地副本、.80 启动与 Oscar 验收 |

## §1 当前实现与影响

支付和密钥的专用连接池从主库配置取地址，独立迁移还依赖平台迁移 Bean。餐饮结构校验从主库读取两张交易事实表。新库已有独立服务的迁移历史，是否可供内嵌模块使用以表、字段和索引对账为准。

## §2 实施计划

1. 将 .61 的 14 个设计库及实际使用的 `n_trade_v2` 与设计 DDL 比较，再核对内嵌模块运行所需的字段及历史。
2. 在 Shop 宿主验证支付和密钥分别使用 `shop.pay.datasource.*` 与 `shop.secret.datasource.*`。显式配置使私有迁移独立于平台 Flyway。指定独立地址时才使用该域的用户名和口令，私有迁移默认关闭。
   沿用新库共享环境和测试夹具的原配置，拒绝指向旧库。连接池、事务管理器和 Mapper 归属保持一致。
3. 在本地 MySQL 9 断开旧库，验证餐饮从交易句柄读取 `prd_goods` 和 `ord_order`。餐饮私有历史与留存写入表按现有持久化归属校验。
4. 用生产结构本地副本启动整包。专项通过后推送 `v2`，备份 .61 并执行平台增量及对账。验收 .80 健康与构建标识后，用 Oscar 验证登录、切店及三业下单。

## §5 验收记录

- .61 只读核对基线为 `8143287bd`。设计 DDL 定义 398 张表，用 `n_trade_v2` 对应门店交易库后，线上有 397 张同名基础表。缺少 `n_industry.ind_commission_rule`，匹配表仍存在字段和索引差异。
- `EmbeddedDomainDataSourceTest` 先复现旧宿主依赖主数据源。换绑后四项通过，覆盖独立连接池、事务、Mapper、拒绝旧库以及两域 Flyway 的独立启用。
- 8 项餐饮聚焦测试通过，验证 `prd_goods`、`ord_order` 只在交易库时餐饮能启动，逐表验证交易事实缺失时拒绝启用。
- 使用 .61 结构副本、只授予这些副本权限的 MySQL 9 账号启动整包。交易事实检查已通过，后续缺少 `fnb_flyway_history`，启动拒绝。该启动运行启用餐饮与美业生产校验。单独诊断美业同样缺少 `bty_flyway_history`。
- 现网 `n_pay.pay_transaction` 的字段、业务唯一键与内嵌模块使用的 `stl_payment` 不一致。`n_secret.sec_key_version` 缺少内嵌模块需要的摘要、凭据标识、标签、范围四列。旧支付 20 行按支付号或同方向外部单号均未匹配，其中待结 4 行。正式升级需针对现网结构补跨版本读写和存量对账。

- 宿主 MySQL 9 专项 43 项通过，覆盖登录、门店授权、收款回执与零售下单。完整餐饮原生夹具仍有 11 项可在基线复现的结构失败。

## §6 实现与设计对账

`EmbeddedDomainDataSource`、`PayDataSourceConfig` 和 `SecretDataSourceConfig` 提供独立的数据源配置，公用旧库检查来自 `ModuleDataSourceRegistrar`。`FoodSchemaValidator` 从交易句柄检查商品及订单事实。测试分别在 `EmbeddedDomainDataSourceTest`、`LegacyDatabaseGuardTest`、`FoodFirstTradeMapperDatabaseTest` 和 `FoodPrimaryDatabaseTest`。正式执行仍受 §5 的整包启动及字段对账约束。
