# TDD-通知与基础能力换句柄

状态：已实现（2026-12-01；待部署 .81）
档位：1（新增模块句柄 `notification` 与配置项 `shop.modules.notification.datasource`；审计、设置、审批改走 `common` 句柄；不动端点、库表、权限码、i18n）
依据：[代码与81库对账](../../deploy/ume/v2-166-release/代码与81库对账/README.md) §三、§六第 1 条；ADR-066；[TDD-基础能力库对齐](TDD-基础能力库对齐.md) Q2（公共能力独立句柄，未绑定时指向主库）、1c/1e/1i；用户 2026-12-01「先做模块对账表」「开始修」。

## 起因

.81 美业实例主库是新设计库 `n_platform`。对账表列出：消息模块 10 张表在服务库 `n_service`、审计/设置/审批 3 张表在基础能力库 `n_common`，代码却经主库读写：

- `GET /biz/message/unread-count` 10500（`n_platform.notify_message` 不存在）；
- 审计全部写丢（`AuditLogPortImpl` 写 `n_platform.sys_audit_log` 失败，只记 `audit.write_failed`）；
- 设置、店内改价审批同样会失败。

这些表在新库里都在（`n_service.notify_*` 等 10 张、`n_common.sys_audit_log`/`sys_setting`/`sys_approval`），只差代码这侧的句柄。

## 验收标准

- N1：Given `shop.modules.notification.datasource` 绑到服务库 When 读写消息（未读数、站内信、推送任务、订阅、渠道与模板）Then 经 `notification` 句柄落在该库；未绑定时与今天一样在主库。
- N2：Given 消息包里的事务 When 声明事务 Then 点名 `notificationTxManager`（守卫 `ModuleTxManagerConventionTest` 登记消息包）。
- C1：Given `common` 句柄绑到基础能力库 When 写审计、读写 `sys_setting`、提交/决定店内审批 Then 落在 `n_common`；未绑定时在主库。
- C2：Given 设置的写事务 When 声明事务 Then 点名 `commonTxManager`。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| N1 | `ModuleDataSources` 登记 `notification`；`ModuleMapperScanConfig` 把 `ai.neargo.shop.message.mapper` 收到 `notificationSqlSessionFactory`；全局扫描按包排除 `message` |
| N2 | `message` 包 27 处 `@Transactional` 与 `StoredValueNotificationServiceImpl` 的事务管理器点名 `NOTIFICATION_TX_MANAGER`；守卫 `MODULE_SOURCES` 加消息包 |
| C1 | `PlatformMappers.AuditLogMapper`、`SettingMapper` 改继承 `CommonTableMapper`；`LightApprovalPortImpl` 改用 `commonJdbcTemplate` |
| C2 | `SettingServiceImpl` 两处 `@Transactional` 点名 `COMMON_TX_MANAGER` |

## §1 现状与影响面

- 模块句柄现有 9 个（发票、打印、平台、支付商户、交易、商品、行业、基础能力、会员营销），没有通知。.80/.81 的配置里已写 `shop.modules.notification.datasource=service61`，但代码不读。
- 消息包外没有代码直接用消息的 Mapper；写入入口是 `MessageServiceImpl`（26 处 `@Transactional`）、`StoredValueNotificationServiceImpl`（`TransactionTemplate`，注入主库事务管理器）与 `NotificationConsumer`。
- 审计：1i 已改为提交后在后台线程写，不和业务事务耦合。设置：`SettingServiceImpl` 两处裸 `@Transactional`（主库）。
- 审批：`LightApprovalPortImpl` 用主库 `JdbcTemplate`，在 `PricingManualAdjustmentServiceImpl` 的交易事务内被调；它不依赖同事务行锁（决定靠带状态条件的 `UPDATE` 判是否生效）。

## §2 设计

**新句柄 `notification`**（照打印模块）：

| 文件 | 变化 |
|---|---|
| `shop-store-mybatis` `common/config/ModuleDataSources.java` | 加 `NOTIFICATION` 与 `NOTIFICATION_TX_MANAGER`/`_DATA_SOURCE`/`_SQL_SESSION_FACTORY`，登记进 `MODULES` |
| `shop-app` `config/ModuleMapperScanConfig.java` | `@MapperScan("ai.neargo.shop.message.mapper", markerInterface=BaseMapper, sqlSessionFactoryRef=NOTIFICATION_SQL_SESSION_FACTORY)` |
| `shop-app` `config/MybatisPlusConfig.java` | 全局扫描的排除正则加 `message` |
| `shop-core` `message/**` | 事务点名 `NOTIFICATION_TX_MANAGER` |
| `shop-app` `arch/ModuleTxManagerConventionTest.java` | `MODULE_SOURCES` 加消息包；常量与命名规则断言加 `NOTIFICATION` |

**基础能力**：

| 文件 | 变化 |
|---|---|
| `shop-core` `platform/mapper/PlatformMappers.java` | `AuditLogMapper`、`SettingMapper` 继承 `CommonTableMapper`（`common` 扫描已覆盖 `ai.neargo.shop.platform`） |
| `shop-core` `platform/impl/SettingServiceImpl.java` | 事务点名 `COMMON_TX_MANAGER` |
| `shop-core` `platform/port/LightApprovalPortImpl.java` | 注入 `@Qualifier(COMMON_JDBC_TEMPLATE)` |

**部署**：.81 的 `shop.modules.notification.datasource=service61` 已在配置里，新包上线即生效；`common` 已绑 `n_common`。不改库表。

## §3 不在本步

- **订单与售后（`trade.order` 等不带标记的 `@Mapper`、主库 `JdbcTemplate` 读 `ord_*`）**：属 [TDD-零售域对齐门店交易库](TDD-零售域对齐门店交易库.md) S4、簇乙「在专用分支逐子模块对齐新表、全部完成后一次绑定」（用户 2026-11-26），且新表有 D3 缺列（`ord_refund_obligation.input_hash`）。对账表把它列为「改绑即可」不成立，已在对账文档更正。
- 消息里的旧表 `msg_faq`、`notify_ticket`、`notify_stored_value_task`：服务库与主库都没有，改绑后行为不变（仍失败），按设计另改。
- `paybridge.PaymentCollectionProjection` 用主库 `JdbcTemplate` 读 `notify_message`：属收款投影，另评估。
- 营销活动（promotion）、会员、评价、打印、风控、物流：对账表 §六第 2、3 条，后续批次。

## §4 风险

- 消息写入原先若与调用方同在主库事务里提交，改绑后各自提交。写入入口都在消息包内（事件消费与服务方法），属附带效果；.81 上主库与交易库本已分开，交易事务内的推送原本就不同事务。
- 审批与改价不同事务：审批行写入成功而调价事务回滚，会留下一条 `PENDING` 审批（今天 .81 上主库与交易库分开，已是如此）。改价侧以调价行为准，过期审批不生效。
- 单库部署（未绑定 `notification`、`common`）：句柄是主库别名，行为与今天一致。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 跑过 |
|---|---|---|
| N1、N2 | `ModuleTxManagerConventionTest`（消息包、设置服务已登记并通过；守卫仍报美业预约命令 3 处，属合并前已有）、`ModuleDataSourceRegistrarTest` 5/5、`M8MessageFlowTest` 16/16、`PushNotifyFlowTest` 6/6、`OpsNotifyFlowTest`、`GroupNotifyFlowTest`、`OrderPaidFourChannelsFlowTest` 19/19、`StoredValueNotificationServiceTest` 6/6 等 | 2026-12-01 通过 |
| C1、C2 | `CommonTableAccessTest`（守卫把句柄标记接口的泛型声明也算定义；基线删去 `PricingManualMappers` 一条误报）、`AuditLogAfterCommitTest` 4/4、`LightApprovalFlowTest`、`SettingKeyOwnershipTest`、`PricingManualAuthorityTest` 8/8 | 2026-12-01 通过 |
| 对账复核 | `backend/scripts/module-db-reconcile.py` 认 `notification` 句柄后重跑：`message` 10 张、`sys_audit_log`/`sys_setting`/`sys_approval` 全部 OK；挂错句柄 141 → 128 | 2026-12-01 |

已知与本步无关：`BizNotifyFlowTest.badReviewNotifiesOwnerByName` 在不含本改动的 HEAD worktree 上同样失败（第 211 行，评价通知）。

## §5.1 同批次的两处修正（2026-12-01）

- **端上下文签发吞异常**：`EndAccessService.guarded` 把任何运行时异常转成 `CHECK_UNAVAILABLE` 且不留原因，.81 上 end-sessions 的 503 无从定位。
  改为 `AccessDenied.unavailable(cause)` 带着原始异常（commerce-api 新增工厂方法，commerce-core 仍不依赖日志框架），宿主统一入口 `CommerceAccessErrors` 记一条 `commerce.end_access_unavailable`（异常类型与一次堆栈，§9 日志规范）。
  测试：`EndAccessTest#unavailableCheckKeepsTheOriginalFailureForTheHost`（改前失败：cause 为 null）。
- **美业预约命令的事务不是缺陷**：`RsvCommandCompletion`、`RsvResourceCreateStore`、`RsvCommandAcceptance` 有意用主库连接与主库事务管理器，配合带库名的 `n_trade_full.rsv_*`，
  让人员锁、防重回执与预约写在同一连接同一事务里（TDD-零售域对齐门店交易库 §2.0；前提主库与交易库同实例）。在 `ModuleTxManagerConventionTest` 的「有意用主库」名单登记并写明理由。

## §6 偏差说明

- `CommonTableAccessTest` 原只把 `BaseMapper<实体>` 声明当作定义，`AuditLogMapper`、`SettingMapper` 改继承 `CommonTableMapper` 后被误判为越界；按守卫注释的本意改为同样认句柄标记接口，基线随之变短一条。
- `MODULE_SOURCES` 从 `Map.of` 改为 `Map.ofEntries`（`Map.of` 最多 10 对）。
