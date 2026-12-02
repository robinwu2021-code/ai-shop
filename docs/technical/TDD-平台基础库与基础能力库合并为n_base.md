# TDD-平台基础库与基础能力库合并为 n_base

状态：草稿（2026-12-02；待定见 §4）
关联：[n_base 设计 review](design/数据库设计/平台底座库n_base-review.md) · [TDD-基础能力库对齐](TDD-基础能力库对齐.md) · [TDD-平台基础库换表](TDD-平台基础库换表.md) · [ADR-066](ADR/ADR-066-业务模块按配置选数据源.md) · [ADR-067](ADR/ADR-067-异步事件统一走RabbitMQ与发件箱只补提交缺口.md) 第 10、11 条
创建：2026-12-02 · 最后更新：2026-12-02

档位：1 · 依据：本文 §0 的 AC（用户 2026-12-02：两库合一、用新库名 `n_base`） · 产出：本文件、review、`deploy/ume/n-base-merge/`

## 一句话

新建 **平台底座库 `n_base`**，把 `n_platform` 与 `n_common` 里设计表和代码在用的过渡表一次 `RENAME TABLE` 搬进去；两个原库只剩存档。
代码不改：`platform`、`common` 两个句柄和主库（在用 `n_platform` 当主库的实例）都改指 `n_base` 的同一个数据源，共用连接池与事务。
表结构在搬表这一步**零变化**；review 里的约束修复放在第二步，单独窗口。

## 为什么合、为什么用新库名（L1）

合：运营端认证被拆在两库（`OpsServiceImpl` 13 个事务跨库）；发件箱为跨库加了「提交后写」和「同实例模式」两层补救；两库总在同一实例、授权完全相同，分开没有换来隔离。详见 review §3.2。
新库名：两个旧名各自代表一半职责；用 `n_base` 让「合并完成」可以从库名上判断——还有谁连 `n_platform` / `n_common`，就是没切完。

## §0 对账一 · 需求 → 设计

| AC | Given / When / Then | 落点 |
|---|---|---|
| AC1 | Given `platform` 与 `common` 绑同一个数据源名 When 启动 Then 两个句柄的 DataSource、SqlSessionFactory、TxManager 是同一组 bean | `ModuleDataSourceRegistrar`（已有，不改）；`ModuleDataSources.COMMON` 注释写明「部署时与 PLATFORM 绑同名」 |
| AC2 | Given 主库与 `common` 是同一个数据源（.80/.81 形态）When 业务事务发事件后回滚 Then 发件箱行一起回滚 | `OutboxEventBus#setStores`（已有） |
| AC3 | Given 同实例统一模式开启、`common` 的库是 `n_base` When 启动并发布 Then 前置核对通过，事件进 `n_base.sys_outbox` | `JdbcOutboxStore#platformOnSameMysqlInstance`（已有） |
| AC4 | Given 与 .61 同形态的两库 When 跑搬表脚本 Then 清单内表全部出现在 `n_base`、逐表行数与搬前一致；原库只剩存档表；清单外多出或缺少表、目标已有同名表、表上有触发器、别的库有视图或存储过程引用原库时，整批拒绝且不改任何东西 | `deploy/ume/n-base-merge/01-preflight.sql`、`02-move.sql` |
| AC5 | Given 已搬 When 跑回退脚本 Then 表回到原库、行数不变 | `03-rollback.sql` |
| AC6 | Given 切换完 When 运营登录、打开菜单、商户建店选业态、预约读表、触发一条跨库事件 Then 都成功；`processlist` 里没有连接还停在 `n_platform`/`n_common` | `deploy/ume/n-base-merge/README.md` 冒烟清单 |
| AC7 | 设计真源只写一个库 | §2「设计文档」 |

孤立项：无。**不在本 TDD**：`OpsServiceImpl` 在主库不是 `n_base` 的实例（.61 形态）上的事务指向（Q1）；review §5 的约束修复（本文 §2 第二步，单列验收）。

## §1 现状与影响面

### 1.1 谁连这两个库

两库都在 .61:3307 一个 MySQL 实例上。

| 应用 | 主库 | `platform` | `common` | 其他写死库名的配置 |
|---|---|---|---|---|
| .80 | `n_platform` | 未绑（= 主库） | 与 .81 相同（run.sh：「主库与 .80 相同」） | 待预检确认 |
| .81 美业 | `n_platform` | 未绑 | `common61` → `n_common` | `shop.booking.rsv-read.platform-schema=n_platform`；商城 mall → `n_platform`、foundation → `n_common` |
| v2 按 .61 形态的部署（`数据库更新清单` §1） | `n_trade_v2` | 具名 → `n_platform` | 具名 → `n_common`；`same-instance-common=true` | — |

`.81` 的配置见 `deploy/ume/v2-166-release/beauty81/run.sh`；.80 与其「主库相同」。切换前由预检列出实时连接（`processlist`）与授权，凡出现在名单上的应用**同一窗口**改配置。

### 1.2 搬哪些表（详细见 review §3、§4）

| 来源 | 张数 | 说明 |
|---|---:|---|
| `n_platform` 设计表 | 39 | |
| `n_common` 设计表 | 20 | |
| `n_platform` 的 `sys_event_consumed` | 1 | 设计归基础能力库；现场用平台库这份（76 行），基础能力库那份 0 行留存档 |
| `n_platform` 过渡表 | 37 | 设计外、代码在用 |
| **合计进 `n_base`** | **97** | 设计 60 + 过渡 37 |
| 留在 `n_platform` 存档 | 2 | `mch_store_device`、`sys_ops_staff`（均 0 行） |
| 留在 `n_common` 存档 | 13 | `flyway_schema_history`、空的 `sys_event_consumed`、11 张非设计表 |

清单以 2026-12-01 快照为准；执行当天预检会把「实有表 − 清单」打出来，多一张少一张都停。

### 1.3 代码

- 所有 `common` 用法都经 `ModuleDataSources.COMMON_*` 取 bean；主代码没有写死 `n_platform`/`n_common` 的 SQL。唯一写死库名的是配置 `shop.booking.rsv-read.platform-schema`。
- 同实例模式读 `common` 连接的 `DATABASE()`，切换后自动是 `n_base`。

**不受影响**：near-pay（不连这两个库）；`n_trade*`、`n_industry`、`n_member`、`n_service` 等其余库。

## §2 方案

### 契约变更

- 库：新建 `n_base`（`utf8mb4` / `utf8mb4_0900_ai_ci`）；97 张表 `RENAME` 进来，结构与数据不变。不加 Flyway 迁移。
- 配置（每个连这两个库的应用）：
  - 主库 URL 是 `n_platform` 的 → 改 `n_base`。
  - `shop.datasources.<名>.url` 指 `n_platform` 或 `n_common` 的 → 两者合成一个指 `n_base` 的数据源；`platform`、`common` 句柄都绑它（主库就是 `n_base` 时两者都不绑）。
  - `shop.booking.rsv-read.platform-schema` → `n_base`。
  - 商城 mall / foundation 数据源指这两库的 → `n_base`。
  - `shop.outbox.sources.platform.same-instance-common` 保留原值。
- 授权：应用账号对 `n_base` 授增删改查；对两个原库只留 `SELECT`，30 天后收回（Q2）。
- 端点、权限码、i18n：不动。

### 第一步：搬表（本 TDD 主体）

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `deploy/ume/n-base-merge/README.md` | 窗口、停写、备份、执行、冒烟（AC6）、回退 |
| 新增 | `deploy/ume/n-base-merge/tables.tsv` + `gen.py` | 97 张进 `n_base` 的表与来源库、15 张存档表；`gen.py` 由它生成 01–03（`--check` 核对是否最新） |
| 新增 | `deploy/ume/n-base-merge/01-preflight.sql` | 只读；任何一项不过就 `SIGNAL` 停：`n_base` 不存在或为空；清单表在源库齐全且源库没有清单外的表；源表无触发器；其他库的视图、存储过程、触发器不引用两个原库；`n_common.sys_event_consumed` 0 行；打印各表行数、外键、实时连接、授权 |
| 新增 | `deploy/ume/n-base-merge/02-move.sql` | 一条 `RENAME TABLE … TO n_base.…`（97 对，单条语句原子）；之后逐表行数比对 |
| 新增 | `deploy/ume/n-base-merge/03-rollback.sql` | 反向一条 `RENAME TABLE` |
| 修改 | `backend/shop-store-mybatis/.../ModuleDataSources.java` | 只改 `COMMON`、`PLATFORM` 的 Javadoc：两者在 `n_base`，部署必须绑同名 |
| 修改 | `backend/shop-app/src/test/.../CommonHandleBindingTest.java` | AC1 用例 |
| 修改 | `backend/shop-app/src/test/.../OutboxCommonMysqlTest.java` | AC2、AC3 用例 |

执行顺序：

1. 预检通过。
2. 停所有在 §1.1 名单上的应用的写入与投递；确认 `sys_outbox_delivery` 无未到期租约。
3. 备份两个原库（结构 + 数据，存 SHA-256）。
4. 建 `n_base`、授权；跑 `02-move.sql`，行数比对。
5. 改各应用配置并启动；跑冒烟（AC6）。
6. 失败：停应用 → `03-rollback.sql` → 配置改回 → 启动。

.61 是正式验收环境：第 2–6 步要用户单独授权、约定窗口。

### 第二步：约束修复（review §5，独立窗口）

`deploy/ume/n-base-merge/04-constraints.sql`：逐条先查重复、再加唯一键或放宽列；有重复整批停。是否合进第一步窗口见 Q3。

### 第三步：设计文档改成一个库

| 动作 | 路径 |
|---|---|
| 新增 | `docs/technical/design/schema/ddl/01-n_base.sql`：演练库上搬完后 `SHOW CREATE TABLE` 导出（真源从字段草案改为现场结构，见 review §2） |
| 修改 | `ddl/01-n_platform.sql`、`02-n_common.sql`：只留「已并入 `n_base`」说明 |
| 修改 | `数据库设计/01-清单.md`；`库/01-平台基础库.md` 改为 `n_base` 的库说明（加「公共能力 `sys_`」与「过渡表」两组），`库/02-基础能力库.md` 只留去向；`字段/01`、`字段/02` 同理 |
| 修改 | `schema/db-module-tables.csv`、`db-table-naming.csv`：`database` 列 |
| 修改 | `backend/scripts/module-db-reconcile.py`、`backend/scripts/trade-dev-inventory.py`、`scripts/gen-legacy-db-usage.py`：库映射 |
| 修改 | `scripts/gen-retail-ddl.py`：产物 `01-n_platform.sql` 那段停用或改指 `01-n_base.sql` |
| 修改 | ADR-067 第 10、11 条后加一句指向本文；`deploy/ume/v2-166-release/数据库更新清单.md` §1 |

## §4 待决

| # | 问题 | 建议 |
|---|---|---|
| R1 | review §4 D、E 类 14 张（订阅 8、套餐 4、`mall_catalog_change`、`mall_end_entitlement`）在设计里没有归宿 | **已定（2026-12-02）**：订阅与套餐是独立领域，不归 `n_base`，暂住到它有自己的库；`mall_catalog_change` 建议归 `n_mall`（待定） |
| R3 | 过渡表 23 张是否立「只准变短」守卫 | 是 |
| Q1 | 主库不是 `n_base` 的部署里，`OpsServiceImpl`、`PermConfigServiceImpl` 的无参 `@Transactional` 走主库事务管理器，运营端双写仍不同事务 | 另起一项改指 `platformTxManager`，先核对它们是否还写主库表 |
| Q2 | 两个原库何时删 | 只读存档 30 天，期间收回写权限；到期备份后删 |
| Q3 | 约束修复是否与搬表同窗口 | 不同窗口：先纯搬，观察一天 |
| Q4 | 句柄名 `platform`、`common` 要不要改 | 不改；它们表达模块分组，不是库名，改名要动 17 个类 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 / 验证 | 跑过 |
|---|---|---|
| AC1 | `CommonHandleBindingTest#platform_and_common_bound_to_one_source_share_transaction_manager`（新增） | |
| AC2 | `OutboxCommonMysqlTest#outbox_rolls_back_with_business_when_common_is_main`（新增） | |
| AC3 | `OutboxCommonMysqlTest#same_instance_mode_accepts_common_on_n_base`（新增） | |
| AC4 | 本机临时 MySQL 9.7.4：按 .61 形态建 `n_platform`（V1 + V2 + V3 + 连锁表 + 过渡表占位，79 张）、`n_common`（02 + 04 + 存档表占位，33 张），灌行；预检通过、搬表后逐表行数一致；七种异常预检各自拒绝 | ✅ 2026-12-02，逐项见 `deploy/ume/n-base-merge/README.md`「演练记录」 |
| AC5 | 同一演练库跑回退，行数一致；回退前 `n_base` 有新表、原库被占用时拒绝 | ✅ 2026-12-02，同上 |
| AC6 | 切换后冒烟输出（README 记录） | |
| AC7 | `grep -rn 'n_platform\|n_common' docs/technical/design/schema backend/scripts scripts` 只剩「已并入」说明 | |

## §6 对账二 · 设计 → 实现

（实现完填。）

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | 用户定：两库合一、新库名 `n_base`；草稿与 review |
| 2026-12-02 | 第一步脚本完成，本机演练 AC4、AC5 通过；.61 未执行 |
