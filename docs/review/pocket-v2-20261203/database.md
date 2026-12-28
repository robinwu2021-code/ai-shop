# 数据库与模块审查

> 历史取证。配套 TSV 中已撤下的 11 月清单路径和行号均可在 Git 提交 `67ebf85897` 追溯。现行结构见[七库设计](../../technical/design/数据库设计/README.md)。

服务端基线为 `v2@25876047b`，手持端基线为 `pocket@1d020b25`。库和表的现场证据来自仓库内有日期的导出、部署记录和执行回执。本次只读核对源码，未连接运行实例。

## 从模块查到表

| 查什么 | 清单及口径 |
|---|---|
| 库的职责、.81 句柄、现场记录时间 | [逐库清单](database-schemas.tsv)。11 月 30 日 .61 的 88 库，另列 12 月 2 日建立的 n_base。 |
| 同名表在哪几个库，什么时候见过 | [库与对象](database-objects.tsv)。2,605 个库名和对象名组合，包含快照表、视图、旧库历史登记和仅在当前设计中出现的对象。 |
| 表由哪个模块建、由哪些模块读写或映射 | [表名与源码证据](database-table-evidence.tsv)。1,301 个不同名称；870 个在 HEAD 的生产 Java/Kotlin/XML 出现了 SQL 或实体映射。列出各命中模块的一个文件与行号、同名建表 SQL、既有 Pocket/交易调用链及旧表拆分去向。 |
| 手持机本机存储 | 下文列出 Android 源码注册的两份 SQLite 数据库和四张应用表。 |

把两个 TSV 按对象名连接。模块证据逐一取自 `backend` 和 `backend-plugins` 的 `src/main`，排除 Java 迁移包和块注释，提取实体映射及 FROM、JOIN、INTO、UPDATE 字面量。设计 DDL 按库与名双键匹配，保留 SQL 迁移文件中的建表行。未命中可能源自字符串拼接、框架管理、外部写入或 Java 迁移。相同名称在旧库、快照、路由视图和目标库重复出现时，须结合句柄判读使用情况。历史调用链中的数量只覆盖其登记的页面或端点。

## 覆盖与版本

- **目标设计。** 14 份编号主 DDL 实有 392 张表。平台 39、公共 21、密钥 7、商城 27、交易 69、行业 40、会员 41、库存 25、支付商户 19、支付 24、结算 15、服务 49、报表 12、任务 4。交易 DDL 以 `n_trade_full` 对照。另有 9 张会员待迁出表的 DDL 单独归档。11 月 30 日报告的 399 张对应当日会员 48 张。 [主 DDL](../../technical/design/schema/ddl) · [会员收敛记录](../../technical/design/数据库设计/会员营销重构任务清单.md)
- **实例盘点。** 11 月 30 日 88 库逐行加总得到 7,825 张实体表、605 个视图、84 个系统视图。原始逐名资料覆盖 44 个 n_* 与 NearPay 库的 1,728 个对象。12 月 1 日另有 936 行库表导出，旧库 ai_shop_ume 有 758 个名称的早期逐表登记。其他外围、系统、演练库仅具总数的保留空明细，旧库的 758 个名字也不能还原 11 月 30 日全部 858 张表。对象数跨日期取并集，不能当作今天实例上的表数。 [现行部署表清单](../../technical/design/数据库设计/部署表清单.md) · [12 月 1 日导出](../../../deploy/ume/v2-166-release/代码与81库对账/db61-tables-20261201.tsv)
- **基础库部署。** 两个原库向 n_base 复制了 97 张表。四域迁移后的逐表导出有 107 张，之后执行的脚本又建立备份表与 `shedlock`，故本次可逐名定位 109 个对象。12 月 3 日执行回执还确认了 `sys_sequence.seq_name` 的唯一索引和实际锁记录。.81 已接 n_base；.80、166、near-pay 各有独立部署状态。 [107 表导出](../../technical/基础功能域清单/n_base实库表.tsv) · [实际执行记录 §五](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md#五执行记录)
- **会员部署。** 41 张主 DDL 与 12 月 1 日导出对比，有 10 张当时未见，其中包括 `mbr_reach_log`、`mbr_setting`、`ent_use_reversal` 和 7 张储值表。12 月 3 日执行回执只确认了 `mbr_segment` 版本列与约束；这 10 张在当前实例的存在性仍待逐表核验。删除逐人触达旧表和权益分摊旧表的收缩脚本仍标明待发布。 [人群版本回执](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md#五执行记录) · [收缩脚本及发布前置](../../../deploy/ume/v2-166-release/16-member-contract-pending.sql)
- **部署与遗留。** .81 的启动脚本加载美业，关闭餐饮并调用外部支付服务。交易、行业、会员分别有 n_trade_full、n_industry、n_member 的显式参数。.80 或 166 上交易库切换进度另有未关闭的核验项。12 月 3 日已决定不搬旧交易数据。 [美业启动器](../../../deploy/ume/v2-166-release/beauty81/run.sh) · [交易旧库核验决定](../../../deploy/ume/trade-legacy-verify/README.md)

## 最终冻结提交的增量

从 `504a74319` 到 `25876047b` 共 11 个提交，重新扫描后的库、对象、静态引用总数均相同。两张拼团表及审计表原已存在，变化集中在表结构的选择、写入方、事务和部署条件。

| 模块 | 当前源码 | 部署与验证边界 |
|---|---|---|
| 拼团 | 两个拼团 Mapper 使用会员营销句柄，实体映射改为 n_member.pmt_group、pmt_group_member，设计补充 PENDING 状态。同包求购报价继续使用交易句柄。旧 mkt_* 的生成清单保留历史去向。 | 目标表早已见于 .61 快照。18 号脚本只提供核对 SQL 和补拷说明，TDD 明载未执行。切换前须核对旧库有效团及参团关系、补拷和唯一键；现有测试记录不能证明真实双数据源的付款或回滚。 [拼团实施记录](../../technical/TDD-会员营销库收敛.md) · [18 号脚本](../../../deploy/ume/v2-166-release/18-member-group-expand.sql) |
| 会员与活动 | 拼团换句柄只覆盖两个 Mapper。活动、报名、会员及归因仍有 Mapper 绑定主库。.81 有 GET /biz/activities 访问 n_base.pmt_activity 缺表的现场报告。 | 逐表处理句柄与事务，同一包内还有交易表和待迁出的旧表。 [会员营销句柄逐表核查](../../technical/design/数据库设计/会员营销Mapper句柄路由清单-2026-12-03.md) |
| 平台审计 | sys_audit_log 的两套字段由 shop.audit.table-shape 选择，默认 legacy。design 模式写设计列并固定 source_system=SHOP，查询按 SHOP 隔离支付记录。 | .81 12-03 04:28:42Z 留有旧列 staff_no 不存在的错误。该提交包含修复与测试，仓库未见 .81 启用 design 并部署新版后的复测回执；验收时从商家查看支付单到运营审计列表核对同一条 SHOP 记录。 [审计设计与部署步骤](../../technical/TDD-审计按设计表读写.md) |
| 餐饮预约与桌台 | 取消、爽约拆分交易与行业两个事务，交易侧保管回执并清理预订单，行业侧变更预约与桌台；恢复扫描按页读取，可处理已到店但尚无账单的记录。 | 源码有改动，.81 美业启动器关闭餐饮。验收应在开启餐饮且分离数据源的实例覆盖失败后的重试。 [餐饮代码审查与修复方案](../../technical/餐饮-代码审查与修复方案-2026-12-03.md) |

## 会影响交付的问题

| 优先级 | 触发与影响 | 证据 | 验收 |
|---|---|---|---|
| P1 | 按仓库启动器重建 .81 时，预约人员和门店查询会重新读 n_platform。原库停写后新员工、门店变更在预约端可能不可见。12 月 3 日现场记录的当前容器已使用 n_base。 | `deploy/ume/v2-166-release/beauty81/run.sh:12` 显式传旧库名，行 30 将参数交给 JVM。对照 `docs/technical/基础功能域清单/40-旧库引用审查.md:20`。拦截器 `BookingReadTables.java:64` 将人员、主体、门店读表限定至传入的库。 | 将仓库启动参数对齐现场配置，并用脚本重建隔离实例；在 n_base 登记员工和门店后从预约端读回。 |
| P1 | .81 营销活动访问曾报 10500，活动编辑与版本写入仍有落在主库的 SQL。该实例主库 n_base 的清单无 pmt_activity；n_member 有该表。 | `UnifiedActivityManagementMapper.java:11` 写 pmt_activity，`ActivityVersionServiceImpl.java:398` 调用；`MybatisPlusConfig.java:107` 把其包下的普通 @Mapper 注册到主会话工厂。见 `docs/technical/基础功能域清单/50-81问题分析与方案.md:13`。 | 在 n_base/n_member 分离的 .81 同构实例，验证创建草稿、编辑、发布共用正确数据源和事务，回读版本号。 |
| P1 | 合格已支付子单即使已有冻结税别，读取发票来源仍先查询旧行业来源表。以正式交易 DDL 灌库会在计算税项前遇到缺表。 | `SubOrderInvoiceSourcePortImpl.java:98`、`TradeMappers.java:56`、`OrdIndustryOrderSource.java:11`；n_trade_full 的 69 张设计表和 12 月 1 日导出均无 ord_industry_order_source。旧 n_trade_v2 上同 Mapper 的历史 PREPARE 缺表也有留档，不能视作本次重跑。 | 对齐权威行业来源，以目标交易库验证零售新单、历史单及预约/餐饮子单的发票来源和税类。 |
| P1 | 拼团付款并发可留下人数未达门槛、状态却为 FORMED 的团。例如两笔相同用户付款均通过前置读，两次暂增人数使第二笔刚好跨过门槛。成员唯一键拒绝第二笔后人数恢复，成团状态仍保留。 | `GroupJoinPortImpl.java:166` 先更新人数和状态，行 189 插成员，行 192 的冲突补偿只减人数。目标 `07-n_member.sql` 的 pmt_group_member 对团号与用户设唯一键。付款入口为 `OrderServiceImpl.java:3607`。此结论来自源码路径，未执行并发回放。 | 在独立会员库并发处理同一用户的两笔付款，核对只有一名成员、人数与成员表一致、未达门槛仍 OPEN 且没有成团通知；同时覆盖插入失败、重试。 |
| P2 | 按设计 DDL 建公共库时，系统配置的并发首次创建可同时成功。带预期版本的创建路径依赖重复键异常返回冲突，重复记录会使后续按键查值产生歧义。 | `docs/technical/design/schema/ddl/02-n_common.sql:532` 的 uk_sys_setting_key 仅为普通 KEY，原迁移 `V8__sys_setting.sql:25` 为 UNIQUE。应用 `SettingServiceImpl.java:78` 直接插入并捕获 DuplicateKeyException。当前 n_base 的实际索引和历史重复行未经本次现场核验。 | 从正式建库入口验证业务键唯一性，两次并发首建只能成功一次；核对已有库索引与重复记录。 |

## Pocket 本机库

以下路径相对于 Pocket 提交 `1d020b25`。表结构、升级和注入位置均取自该提交；本次没有读取用户设备上的单据。

| 数据库 / 版本 | 表 | 用途、阶段及使用证据 |
|---|---|---|
| pos_sync.db / 2 | sync_task | 离线补传任务。DDL 在 SyncTaskDatabase.kt:42，事务写入在行 215；1→2 按记录中的身份迁移。 |
| pos_sync.db / 2 | offline_doc | 离线订单、退款、会员、草稿原始记录与同步状态。DDL 在同文件行 59，写入在行 136，已同步标记在行 152。 |
| pos_sync.db / 2 | legacy_outbox | DataStore 旧离线收款的原文、认领和作废记录。DDL 在同文件行 77，认领状态更新在行 209。 |
| pos_store_snapshots.db / 1 | store_snapshot_parts | 可重新下载的门店快照。按环境、身份、主体、门店、类型及分块序号组成主键。StoreSnapshotDatabase.kt:30 建表，行 48 与 78 负责存取。 |

两类实现均在 `android/core/storage/src/main/kotlin/ai/neargo/pos/core/storage/`。应用装配位于 `android/app/src/main/kotlin/ai/neargo/pos/handheld/di/SyncModule.kt:83`、`SettingsModule.kt:53` 和 `OfflineSyncBridge.kt:43`。
