# TDD-云端挂单表进模块迁移

状态：已实现（分支 `claude/retail-t14-pos-hold-f8821e`，未合入 v2）
关联需求：`docs/technical/零售-任务清单.md` T1.4、T8.12（挂单状态常量那一部分）；出处 `零售-功能接口库表对齐.md` Q2、`零售-接口库表代码评审.md` D3、C15；功能 RTL-D09、节点 R26
创建：2026-12-22 · 最后更新：2026-12-22

云端挂单（店员挂单、收银员认领后收现金）的原设计在 [TDD-商家接口数据库鉴权](TDD-商家接口数据库鉴权.md)「§2 跨设备挂单、取单和自提核销」。本篇只补两件事：建表语句进门店交易库的模块迁移；三个状态值收成一处常量。接口、权限、业务规则都不动。

## 验收标准

- AC1：Given 一个空的门店交易库 When 跑模块迁移 `db/n_trade` Then 库里有 `ord_pos_hold`，列、主键、唯一键、索引与 `deploy/ume/v2-166-release/14-pos-hold.sql` 建出来的一致（注释除外）。
- AC2：Given 已经手工执行过 `14-pos-hold.sql`、表里有数据的存量库 When 跑模块迁移 Then 新迁移不报错，表结构和数据原样保留。
- AC3：Given 用模块迁移建出的库 When 用真实的 `PosHoldMapper` 走一遍挂单、列表、认领、放回、再认领、收款 Then 每条 SQL 都能执行，状态依次是待取、已认领、待取、已认领、已收款。
- AC4：挂单状态 `OPEN`、`CLAIMED`、`PAID` 只在一处定义；`PosHold*` 的 Java 与注解 SQL 不再写这三个字面量；拼出来的 SQL 与改之前相同（只差空白）。

不做：不改设计库表文件（`docs/technical/design/schema/`）、不改 `零售-*.md`；不动 `14-pos-hold.sql`；挂单以外的状态字面量不在本篇。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点（模块 / 接口 / 表） |
|---|---|---|
| AC1 | 从零建库要有挂单表 | 新迁移 `backend/shop-core/src/main/resources/db/n_trade/V7__pos_hold.sql` |
| AC2 | 已有表的环境迁移不报错 | 同一迁移，`CREATE TABLE IF NOT EXISTS` |
| AC3 | 表结构以代码实际用到的列为准 | `PosHoldMapper` 全部 7 条 SQL 在迁移建出的库上跑通 |
| AC4 | 状态值走常量 | 新类 `ai.neargo.shop.trade.service.PosHoldStatus`；`PosHoldMapper`、`PosHoldServiceImpl`、`PosHoldTest` 改引用 |

**孤立项**：没有。

## §1 现状与影响面

- 建表语句只在 `deploy/ume/v2-166-release/14-pos-hold.sql`（提交 `34c07271d`）。门店交易库的模块迁移 `db/n_trade` 现有 V1–V6，没有这张表；设计 DDL `05-n_trade.sql` 里也没有。12-10 已定建库只认模块迁移，所以从零建出的库缺表，`/biz/register/holds` 等五个接口一调就报表不存在。
- 代码没有实体类：`PosHoldMapper` 继承 `TradeSqlMapper`，全是注解 SQL，读出来的是 `PosHoldMapper.Row`。「以实体与 Mapper 为准」在这里就是以 Mapper 的 SQL 为准。
- 状态值 `OPEN`、`CLAIMED`、`PAID` 在 `PosHoldMapper` 的 SQL 里写了 11 处、`PosHoldServiceImpl` 里 5 处、`PosHoldTest` 里 1 处，全仓没有常量。
- 存量环境的情况：`deploy/ume/v2-166-release/部署交接-订单与收款-2026-12-17.md` §3 写着 .61 `n_trade_full` 上 `14-pos-hold.sql`「线上是否执行过没有核对」。所以新迁移必须两种情况都能跑：表已在、表不在。

### 代码用到的列与 `14-pos-hold.sql` 对照

| 列 | `14-pos-hold.sql` | 代码怎么用 | 结论 |
|---|---|---|---|
| `id` | bigint unsigned 自增主键 | 列表按它排序；插入撞唯一键时 `UPDATE id=id` | 一致 |
| `tenant_no`、`entity_no`、`store_no` | varchar(32) 非空 | 每条 SQL 的范围条件；`tenant_no` 固定写 `MAIN` | 一致 |
| `hold_no` | varchar(40) 非空 | `H` 加 32 位十六进制，共 33 位；接口入参上限 40 | 一致 |
| `request_hash`、`claim_hash` | char(64) | SHA-256 十六进制，64 位 | 一致 |
| `currency` | char(3) 非空 | 接口校验三位大写字母 | 一致 |
| `amount_minor` | bigint 非空 | 上限 99,999,999,999 | 一致 |
| `items` | json 非空 | 商品行快照的 JSON 数组 | 一致 |
| `status` | varchar(12) 非空 | 三个值，最长 7 位 | 一致 |
| `expires_at`、`lease_end` | datetime(3) | 挂出后 15 分钟失效；认领租约 3 分钟 | 一致 |
| `cashier_no`、`created_by` | varchar(64) | 当前登录人编号 | 一致 |
| `store_order_no`、`record_no` | varchar(64) 可空 | 收款后回写；`ord_store_order.store_order_no` 是 varchar(32)，这里更宽 | 能用，宽度比订单表大，不改 |
| `created_at`、`updated_at` | datetime(3) 带默认值 | 代码不读不写，由默认值维护 | 一致 |
| 唯一键 `uk_hold (tenant_no, entity_no, store_no, hold_no)` | 有 | `ON DUPLICATE KEY UPDATE id=id` 靠它做幂等 | 一致 |
| 索引 `idx_store_queue (tenant_no, entity_no, store_no, status, expires_at)` | 有 | 列表查询的条件 | 一致 |

代码用到的 17 列在脚本里全有，类型和宽度都够；脚本里代码没用到的只有 `created_at`、`updated_at`。**结构上没有出入**，新迁移照搬，只加注释。

与交易库其他表不一样的地方（只记录，不改，改了就和已有环境对不上）：

- 没有 `deleted`、`version`、`updated_by` 这三个通用列；`tenant_no` 没有默认值 `MAIN`。
- 整表排序规则是 `utf8mb4_bin`，其他表是表级默认、编号列单独指定 `utf8mb4_bin`。
- 键名是 `uk_hold`、`idx_store_queue`，其他表多用 `uk_<表缩写>_…`、`ix_…`。
- `Mapper` 里 `tenant_no` 写死 `'MAIN'`，没有取当前租户。

- 可直接复用：交易库迁移入口 `TradeSchemaConfig.migrate`、`TradeSchemaMysqlTest`；常量类的写法照 `trade.service.CollectionEntry`、`CollectionAttemptStatus`。
- 会被改到的：`PosHoldMapper`、`PosHoldServiceImpl`（只换字面量，SQL 文本不变）。
- 明确不受影响的：`BizHoldController` 的五个接口与入参出参、权限规则（`V769__pos_hold_actions.sql`）、`StoreOrderService`、`OfflineRecordService`；设计 DDL；`14-pos-hold.sql`。

## §2 方案

### 契约变更

- 端点：无。
- 库表 / 字段 / 迁移号：门店交易库 `db/n_trade` 新增 **`V7__pos_hold.sql`**，建 `ord_pos_hold`。**带 DDL**。开工时各工作树的 `db/n_trade` 最大都是 V6，没有人占 V7；合并时如果别的分支先占了 V7，本迁移顺延改号（改号后要 `clean package`）。
- 权限码、i18n 词条、配置项：无。

### 迁移怎么写

```sql
CREATE TABLE IF NOT EXISTS ord_pos_hold ( …与 14-pos-hold.sql 相同的列和键，另加注释… ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='…';
```

- **幂等靠 `IF NOT EXISTS`**：表已在的库里这条语句什么都不做（MySQL 只给一条提示，不报错），表结构和数据原样保留；表不在的库里建表。空库从 V1 跑到 V7；没有历史表的存量库由 `baselineOnMigrate` 记作 V1，再跑 V2–V7。
- 防住什么：.61、166 上这张表有没有建过没人核对过。写成普通的 `CREATE TABLE`，表已在时 Flyway 会记一条失败，之后所有版本的包都起不来。
- 代价：表已在但结构和脚本不一样时，本迁移看不出来。上线前要只读核对一次 `SHOW CREATE TABLE ord_pos_hold`。
- 已有表的库不会补上注释（表已在就整条跳过）。注释不影响读写；要补可以以后单独出一条只改注释的迁移，本篇不做。
- 上线：166 一类应用账号没有建表权限，本迁移要由 root 先执行（或由有权限的账号跑 Flyway）。

### 状态常量

`ai.neargo.shop.trade.service.PosHoldStatus`（final 类，三个 `public static final String`）。没有状态机、没有实体，所以用常量类，和同包的 `CollectionEntry` 一个做法；注解 SQL 要编译期常量，枚举的 `name()` 不是。

`PosHoldMapper` 里的 SQL 用常量拼接，拼出来的文本与现在相同（只差空白）。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-core/src/main/resources/db/n_trade/V7__pos_hold.sql` | 建表，`IF NOT EXISTS` |
| 新增 | `backend/shop-core/src/main/java/ai/neargo/shop/trade/service/PosHoldStatus.java` | 三个状态常量 |
| 修改 | `backend/shop-core/src/main/java/ai/neargo/shop/trade/mapper/PosHoldMapper.java` | SQL 里的状态字面量换成常量拼接 |
| 修改 | `backend/shop-core/src/main/java/ai/neargo/shop/trade/service/impl/PosHoldServiceImpl.java` | 比较处换成常量 |
| 修改 | `backend/shop-app/src/test/java/ai/neargo/shop/gateway/PosHoldTest.java` | 字面量换常量 |
| 修改 | `backend/shop-app/src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java` | 迁移条数 6 → 7、5 → 6；存量库先按 `14-pos-hold.sql` 建表并放一行，验证 AC1、AC2 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/config/PosHoldSchemaMysqlTest.java` | AC3：迁移建出的库上用真实 Mapper 走一遍 |
| 修改 | `docs/technical/README.md` | 文档索引生成器重新生成 |

### 实施步骤

1. 写本篇。
2. 加 `V7__pos_hold.sql`；改 `TradeSchemaMysqlTest`，加 `PosHoldSchemaMysqlTest`。
3. 加 `PosHoldStatus`，改 `PosHoldMapper`、`PosHoldServiceImpl`、`PosHoldTest`。
4. 本机 MySQL 跑三个测试类；跑 SQL 方言检查、设计 DDL 与迁移的比对、生成文档检查。
5. 回填 §5、§6，状态改成已实现。

## §5 对账三 · 实现 → 需求（测试）

本机 MySQL 9.7.4（127.0.0.1:3306），每个测试自己建随机名字的库（`trade_fw_fresh_*`、`trade_fw_old_*`、`trade_fw_hold_*`），跑完删掉。

| AC | 测试方法 | 跑过 | 说明 |
|---|---|---|---|
| AC1 | `TradeSchemaMysqlTest#emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined` | ✅ | 空库跑出 7 条迁移，有 `ord_pos_hold`；表的排序规则、19 列、3 个键共 30 项，与 `14-pos-hold.sql` 建出的逐项相等 |
| AC2 | 同上 | ✅ | 存量库先执行 `14-pos-hold.sql` 并放一行，再跑迁移：V2–V7 共 6 条成功，那一行还在 |
| AC3 | `PosHoldSchemaMysqlTest#holdMapperRunsOnTheDatabaseBuiltByModuleMigrations` | ✅ | 7 条 SQL 全部执行过；租约到期后库里仍是已认领、读出来是待取 |
| AC4 | `PosHoldTest`（2 条）＋ 一次性比对 | ✅ | 见下 |

```
mvn -o -pl shop-app -am test -Dtest='PosHoldTest,TradeSchemaMysqlTest,PosHoldSchemaMysqlTest'
PosHoldTest              tests=2 errors=0 skipped=0 failures=0
TradeSchemaMysqlTest     tests=1 errors=0 skipped=0 failures=0
PosHoldSchemaMysqlTest   tests=1 errors=0 skipped=0 failures=0
```

存量库那一段的迁移日志（表已在时只有一条提示）：

```
Migrating schema `trade_fw_old_…` to version "7 - pos hold"
WARN  DB: Table 'ord_pos_hold' already exists (SQL State: 42S01 - Error Code: 1050)
Successfully applied 6 migrations to schema `trade_fw_old_…`, now at version v7
```

AC4 的一次性比对：把改之前的 `PosHoldMapper` 单独编译，和改之后的各自用反射取出 7 个方法上的注解 SQL。去掉空白差异后 7 条完全相同；原文只有 `insert`、`list` 两条差在换行和缩进。改后 `PosHold*` 四个源文件和 `PosHoldTest` 里搜不到 `OPEN`、`CLAIMED`、`PAID` 的字符串字面量。

没有做的验证：没有起整个应用走 `/biz/register/holds` 接口；没有连 .61、166 等任何远程库，那边表在不在、结构是否一致没有核对。

## §6 对账二 · 设计 → 实现

```
975329ac9 feat(trade): 云端挂单表进门店交易库模块迁移，挂单状态收成常量

 .../src/test/java/ai/neargo/shop/config/PosHoldSchemaMysqlTest.java         |  89 +++++++++++++++++++++
 .../shop-app/src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java  |  31 +++++++-
 backend/shop-app/src/test/java/ai/neargo/shop/gateway/PosHoldTest.java      |   3 +-
 .../shop-core/src/main/java/ai/neargo/shop/trade/mapper/PosHoldMapper.java  |  30 ++++---
 .../shop-core/src/main/java/ai/neargo/shop/trade/service/PosHoldStatus.java |  18 +++++
 .../src/main/java/ai/neargo/shop/trade/service/impl/PosHoldServiceImpl.java |  11 +--
 backend/shop-core/src/main/resources/db/n_trade/V7__pos_hold.sql            |  26 ++++++
 docs/technical/README.md                                                    |   1 +
 docs/technical/TDD-云端挂单表进模块迁移.md                                  | 153 ++++++++++++++++++++++++++++++++++++
 docs/technical/reference/glossary.json                                      |  21 +++++
 docs/technical/reference/中英文对照-实体与字典.md                           |  12 ++-
 docs/technical/reference/静态常量清单.md                                    |   2 +-
 12 files changed, 374 insertions(+), 23 deletions(-)
```

| 差异 | 说明 |
|---|---|
| TDD 里没有、实际改了的文件 | `docs/technical/reference/` 下三份生成物（`glossary.json`、`中英文对照-实体与字典.md`、`静态常量清单.md`）：新增常量类后 `scripts/gen-glossary.mjs` 的产物变了，差异只有 `PosHoldStatus` 这一组 |
| TDD 列了、实际没动的文件 | 无 |

### 偏差说明

- AC4 原来写「SQL 逐字相同」。Java 文本块在拼接处会丢掉行尾空白，`insert`、`list` 两条的换行和缩进与原来不同，其余 5 条逐字相同。改成「只差空白」，并按这个口径比对过。

### 闸门

| 闸门 | 结果 | 扫了什么 |
|---|---|---|
| `node scripts/check-sql-portability.mjs --check` | 红，27 个文件，**去掉本迁移也是 27 个**，名单里没有 `V7__pos_hold.sql` | 全仓 SQL |
| `python3 scripts/check-ddl-vs-flyway.py --lib n_trade` | 报 1 处未登记差异：`n_trade · 迁移独有表 · ord_pos_hold · 迁移建了，设计 DDL 没有` | 设计 DDL `05-n_trade.sql` 对 `db/n_trade` V1–V7 的表名和主键、唯一键 |
| `node scripts/check-generated-docs.mjs --check` | 先红（常量清单三份），重新生成后只剩本篇引起的差异，已一起提交 | 全部登记的生成物 |
| `ArchitectureTest` | 31 条里 3 条红：`implsMustLiveInDedicatedPackage`（`paybridge.StoreOrder*` 三个类）、`serviceMustBeInterface`（`trade.payment.OnlinePaymentService`）、`svcModulesMustNotDependOnEachOther`（marketing → promotion）。违规的类都不是本篇改的，日志里没有 `PosHold` | `shop-app` 测试类路径上的全部类 |
| `BizP0PolicyTest` | 3 条全过 | 挂单五个接口的权限规则 |

比对闸门那一条差异没有登记：白名单 `flyway-drift-allowlist.tsv` 和设计 DDL 都在 `docs/technical/design/schema/` 下，本批约定不改。这道闸门不在 `pre-push` 里，不挡推送；`--check` 会因为这一条失败。处置等用户定：把表补进设计 DDL（处置「改设计」），或先在白名单登记。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 按零售任务清单 T1.4 开工（12-10 用户已定建库只认模块迁移） |
| 2026-12-22 | 已实现，提交 `975329ac9`；闸门见 §6 |
