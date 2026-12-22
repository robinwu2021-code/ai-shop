# TDD-美业库表第一批

状态：已实现，.61 已执行（2026-12-22 10:25Z，[记录](../../deploy/ume/beauty-industry-standard/README.md)）；已合入本地 v2
关联：[美业-任务清单](美业-任务清单.md) 3.20、3.19、3.22（加新列、两列都写）、[字段规范](design/数据库设计/02-命名与字段规范.md) §3、§4
创建：2026-12-22 · 最后更新：2026-12-22

换包之前先把美业的表改到位：只加列、只放宽，.81 现在的包照跑。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 新包要的 7 列和索引能补上 | 已有的 `V3__store_pricing.sql`，不改内容 |
| AC2 | 美业 19 张表符合字段标准，再比对剩 0 条 | `V4__field_standard.sql` |
| AC3 | 没有收窄，数据不变 | V4 只放宽编号与状态；例外见 §2 |
| AC4 | 从空库建和从旧库升级，结果与设计 DDL 一致 | 设计 DDL 与测试建表脚本同步改 |
| AC5 | 能回退 | `deploy/ume/beauty-industry-standard/02-rollback-v4.sql` |
| AC6 | 改名第一步：新列先在库里 | V4 给送审表加 `trade_paid_amount` |
| AC7 | 改名第二步：新旧两列都写，值一样 | `ServiceSubmissionMapper` 的 `casTradeState`、`observeTrade` |

**孤立项**：无。

## §1 现状与影响面

- 餐饮与共用表已在 .61 对齐，美业 22 张没动。其中 3 张没有代码用，下一批就删，不对齐。
- .61 只执行过 V2，没有 V3，也没有迁移历史表。
- 编号列原来 32 位。零售的编号标准是 64 位，零售那边一旦变长，美业这边会存不下。
- 影响：美业插件的启动核对、测试建表脚本；餐饮的测试建表脚本里也有 10 张美业表，一起改。接口、权限码、词条、配置都不动。

## §2 方案

### V4 改什么

| 类 | 处数 | 改成 |
|---|---|---|
| 业务编号 `xxx_no` | 71 | `varchar(64)`，区分大小写 |
| 状态 | 15 | `varchar(24)` |
| 公共列 | 51 | 主键无符号；创建、更新时间有默认值；租户号默认 `MAIN`；`deleted` 用 `tinyint` |
| 币种 | 1 | `char(3)` |
| 只改注释 | 34 | 原来没有注释，或注释只是把列名抄了一遍 |
| 表默认排序规则 | 8 张表 | `utf8mb4_0900_ai_ci`，编号、摘要列仍各自写明区分大小写 |
| 新列 | 1 | `trade_paid_amount` |

看着像收窄的只有两处：`deleted` 从 `int` 改 `tinyint`，只存 0、1；订金币种从 8 位改 3 位，执行前先查有没有更长的值。创建人、更新人改成不区分大小写，没有代码按它们查。

### `trade_paid_amount` 分几步

1. 这一批：只加列，没有代码读写。
2. 下一个包：两列都写，仍读旧列。**代码已写完**：两处更新都用同一个值写两列；这次没带金额时，按旧列补齐新列。
3. 再下一个包：先把新列补齐，再改成只读写新列。
4. 确认不会退回旧包后，删旧列。

这一批不回填：现在的包还只写旧列，现在填了，换包前又会过时。

### 选择

- **正本是迁移文件**，不在部署目录另抄一份。.61 没有迁移历史表，由 root 执行同一份文件，与 V2 的做法一致。
- **V4 由 `scripts/ddl-standard.py` 生成**，不手写，设计 DDL 和测试建表脚本用同一个工具改，三处不会各写各的。
- **交易绑定、来源仲裁各 8 列旧来源列不补注释**：下一批就删（任务 3.23）。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-core/.../db/industry/beauty/V4__field_standard.sql` | 19 条 `ALTER` |
| 修改 | `BeautySchemaCheck.java` | 最新版本改为 4 |
| 修改 | `BeautySchemaMigrationIT.java` | 迁移历史多一版 |
| 修改 | 美业、餐饮的 `db/n_industry/V1__industry_design.sql`，美业 `V2__beauty_supplement.sql` | 与设计 DDL 同步；V2 里补租户默认值的那句已经用不着，删掉 |
| 修改 | `docs/technical/design/schema/ddl/06-n_industry.sql` | 目标结构 |
| 修改 | `scripts/ddl-standard.py` | 加上美业前缀；跳过要删的表；补注释；开始管表默认排序规则 |
| 新增 | `deploy/ume/beauty-industry-standard/` | 执行说明与回退脚本 |

## §5 对账三 · 实现 → 需求（测试）

下表都在本机 MySQL 9.7 上验。.61 执行后也核对过：结构与演练一致，数据没变。

| AC | 怎么验 | 结果 |
|---|---|---|
| AC1、AC2 | 按 V1、V2 建库并放 5 行数据，执行 V3、V4，再用 `ddl-standard.py --alter` 比对 | ✅ 剩 0 条 |
| AC3 | 同一次演练，前后逐列导出数据比对；连接用 latin1，注释没有乱码 | ✅ 无差异 |
| AC4 | `beautyFlywayBuildsTheDesignShapeOnAnIndustryDatabaseWithoutBeautyTables`、`existingUntrackedBeautyTablesAreAdoptedAtBaselineOne` | ✅ |
| AC5 | 演练最后执行回退脚本，与 V3 的结构比对 | ✅ 只差一条约束的字符集标记，含义不变 |
| AC6 | AC4 的第一个用例逐列比对，新列在内 | ✅ |
| AC7 | `tradeStateOnlyMovesForwardAndKeepsItsStoreOrder`、`observingAnOldRowFillsTheRenamedColumn` | ✅ 改前失败 |

代码在新结构上照常工作：美业核心 45 个测试类、393 个用例，0 失败；餐饮读这份建表脚本的 4 个测试类、40 个用例，0 失败；`BeautyBm04AssemblyTest` 3 个 0 失败。`BeautyStandaloneEndToEndIT` 仍然失败，是独立部署时缺一个 Bean，以前就这样，与库表无关。

## §6 对账二 · 设计 → 实现

**与设计一致**：没有改接口、权限码、词条、配置。第一步业务代码只改了最新版本号；第二步只改两处更新语句。

**实现时多出来的**

- 演练发现 8 张美业表的默认排序规则是 `utf8mb4_bin`，工具原来不管这一项，创建人、更新人两列因此对不齐。工具补上了，V4 一并改掉。
- 比任务清单多补了 35 列注释：原来的注释只是把列名抄了一遍。

**没有验证的**

- .81 的旧包在新结构上运行正常，但没有重启过，登录后的流程也没有验证。
