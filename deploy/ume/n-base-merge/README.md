# n_platform + n_common → n_base

方案：[TDD-平台基础库与基础能力库合并为n_base](../../../docs/technical/TDD-平台基础库与基础能力库合并为n_base.md) §2 第一步 · 设计 review：[平台底座库n_base-review](../../../docs/technical/design/数据库设计/平台底座库n_base-review.md)

把两个库里设计表与代码在用的过渡表共 97 张，用**一条** `RENAME TABLE` 搬进新库 `n_base`；结构、索引、数据都不变。
原库只剩 15 张存档表（`n_platform` 2、`n_common` 13）。

## 文件

| 文件 | 作用 |
|---|---|
| `tables.tsv` | 逐表去向：`move` 97 张（design 60、transitional 22、订阅与套餐暂住 transitional-independent 14、归属待定 transitional-gap 1）、`archive` 15 张。**改清单只改这里** |
| `gen.py` | 由 `tables.tsv` 生成下面三个脚本；`--check` 只核对是否最新 |
| `01-preflight.sql` | 只读预检 |
| `02-move.sql` | 再跑一遍预检 → 记行数 → 一条 `RENAME TABLE` → 逐表比对行数 |
| `03-rollback.sql` | 反向搬回，同样先检查、后比对 |

每条检查是一张带具名 CHECK 的临时表，不过时报错就是检查名（如 `Check constraint 'nb_ok_no_unplanned_tables' is violated`），它前面那条 SELECT 列出具体是哪几张表。

| 检查 | 拦什么 |
|---|---|
| `nb_ok_target_empty` | `n_base` 已有表（包括搬完后误跑第二次） |
| `nb_ok_planned_tables_present` | 清单里的表在源库不存在 |
| `nb_ok_no_unplanned_tables` | 源库有清单外的表（执行当天与快照不一致） |
| `nb_ok_no_triggers_on_sources` | 源表有触发器（MySQL 不允许跨库改名带触发器的表） |
| `nb_ok_no_external_views` / `_routines` / `_triggers` / `_events` | 别的库里有对象写死引用 `n_platform` / `n_common` |
| `nb_ok_common_event_consumed_empty` | `n_common.sys_event_consumed` 不再为空（它不搬，留存档） |
| `nb_ok_rows_unchanged` / `_total` | 搬前搬后逐表行数不一致、表数不是 97 |
| `nb_ok_base_has_all_moved` / `nb_ok_base_has_no_strays` / `nb_ok_sources_free` | 回退时 `n_base` 缺表、多了新表、原库已被占用 |

## 执行（.61:3307，DBA 账号；用户单独授权、约定窗口）

1. `CREATE DATABASE n_base DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;`，给应用账号授 `n_base` 的增删改查。
2. `mysql … < 01-preflight.sql`，看到 `preflight passed`。记下末尾的实时连接与授权名单——**名单上的每个应用都要在本窗口改配置**。
3. 停名单上所有应用的写入与投递；确认 `n_common.sys_outbox_delivery` 没有未到期的租约。
4. 备份 `n_platform`、`n_common`（结构 + 数据，存 SHA-256）。
5. `mysql … < 02-move.sql`，看到 `moved | 97`。
6. 改配置（TDD §2 契约变更）：主库 / 具名数据源 URL 改 `n_base`，`platform` 与 `common` 绑同一个数据源名，~~`shop.booking.rsv-read.platform-schema=n_base`~~（`5e40b5aee` 起不再生效，可不配），商城 mall / foundation 指 `n_base`。启动。
7. 冒烟：运营登录与菜单；商户建店选业态（读 `sys_dict_item`）；预约列表（读表改写到 `n_base`）；触发一条跨库事件并看到投递；`SELECT db, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY db` 为空。
8. 应用账号对两个原库改为只读，30 天后收回（TDD Q2）。

**回退**：停所有连 `n_base` 的应用 → `03-rollback.sql`（看到 `rolled back | 97`）→ 配置改回 → 启动。切换后写入的数据随表一起回去，不丢。

## 演练记录

**2026-12-02 本机临时 MySQL 9.7.4 容器**（`mysql:9.7`，演练完即删）。
建库：`n_platform` = `V1__platform_design.sql` + `V2__platform_supplement.sql` + `V3__mall_end_activation.sql` + 连锁表 `mch_settlement_designation`；
`n_common` = `02-n_common.sql` + `04-common-outbox.sql`；本机没有建表语句的 36 张过渡表和 12 张存档表用占位表（`id, v`）并灌 1–37 行。
表数与 .61 快照一致：`n_platform` 79、`n_common` 33。

| 场景 | 结果 |
|---|---|
| 预检（正常） | `preflight passed` |
| `n_base` 已有同名表 | 拒绝：`nb_ok_target_empty` |
| 源库多一张表 | 拒绝：`nb_ok_no_unplanned_tables` |
| 源表有触发器 | 拒绝：`nb_ok_no_triggers_on_sources` |
| 外库视图引用 `n_platform` | 拒绝：`nb_ok_no_external_views` |
| 外库存储过程引用 `n_common` | 拒绝：`nb_ok_no_external_routines` |
| 清单表缺失 | 拒绝：`nb_ok_planned_tables_present` |
| `n_common.sys_event_consumed` 非空 | 拒绝：`nb_ok_common_event_consumed_empty` |
| 搬表 | `moved 97`；之后 `n_base` 97、`n_common` 13、`n_platform` 2 |
| 搬完再跑一次 | 拒绝：`nb_ok_target_empty` |
| 回退时 `n_base` 多了新表 | 拒绝：`nb_ok_base_has_no_strays` |
| 回退时原库已有同名表 | 拒绝：`nb_ok_sources_free` |
| 回退 | `rolled back 97`；`n_platform` 79、`n_common` 33 |

演练中发现并已修：`02`/`03` 的行数比对在一条语句里两次引用同一张临时表，MySQL 报 `Can't reopen table`（搬表本身已完成，只是比对没跑完）。改为逐表比对与总数分成两条检查。

**2026-12-02 第二次（`aishop-v2-verify` 空库副本结构，79 + 33）**：发现两处并已修——
触发器检查把不搬的存档表 `pay_form_mapping_version` 也算进去（改为只查搬的表）；
`n_common.sys_sequence` 上有 near-pay 建的 `protect_pay_global_sequence`（仓库无建表语句），改为随表带走：搬前删、搬后在 `n_base` 重建，回退反之（`gen.py` `CARRIED_TRIGGERS`，预检 `nb_ok_carried_triggers_present`）。
结果：`moved 97` → 触发器在 `n_base.sys_sequence`；`rolled back 97` → 触发器回到 `n_common.sys_sequence`，表数 79 / 33。
**near-pay 也连 `n_common.sys_sequence`，窗口里它的数据源要一并改到 `n_base`。**

**没覆盖到的**：过渡表的真实结构（本机只有占位）；.61 上的实际授权与连接；应用切到 `n_base` 后的运行（TDD AC1–AC3、AC6）。
