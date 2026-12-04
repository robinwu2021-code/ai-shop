# 美业预约变更：.61 `n_trade_v2`

> **已作废（2026-12-04）**：ADR-068 修订三把预约单与资源预约移到行业库（[TDD-美业预约收口行业库](../../../docs/technical/TDD-美业预约收口行业库.md)），`ord_appointment_command` 不再建。新脚本见 [beauty-booking-industry](../beauty-booking-industry/README.md)。本目录留作记录，设计 DDL 已不含这些表，`gen.py --check` 不再适用。

依据 [TDD-美业域迁移新库](../../../docs/technical/TDD-美业域迁移新库.md) §2.6 第 4–6 项（方向 A：预约修订 + 资源命令），步骤 4-11。全貌见 [美业数据库清单与部署方案](../../../docs/technical/美业-数据库清单与部署方案.md)。

本批只动门店交易库里**美业预约用到的两张表**：`ord_appointment_revision` 补列、`ord_appointment_command` 新建。`ord_appointment`、`ord_appointment_item` 与服务定义两张表在 .61 已与定稿一致，只核对、不改。

## 做法

与[美业行业库变更](../beauty-industry-cutover/README.md)同一套：只读核对 → 备份 → 执行 → 按期望结构核对。

- 定稿结构 = 门店交易库设计 DDL `docs/technical/design/schema/ddl/05-n_trade.sql`（由 `scripts/gen-retail-ddl.py` 生成）。`gen.py` 在一次性库里执行它，取修订表与命令表的建表语句；补列以 `baseline-revision-columns.txt`（.61 2026-11-28 只读核对时修订表已有的 26 列）为基线算出。
- 修订表有数据也照常执行：新列都可空，「在途闸门」`applying_key` 是生成列；执行前核对现有数据加得上三个新唯一键（预览号不重复、同一预约至多一个在途），加不上即停。
- 修订表的 9 个新列只有一部分时停止（现场与预期不符）；全有则跳过补列；命令表已有则跳过建表。
- 执行后按期望结构逐表核对 6 张表的列（名、类型、可空、默认值）与唯一键，不一致即报错并给出备份位置。

| 文件 | 用途 |
|---|---|
| `run.sh` | `check`：只看；`apply`：核对 → 备份修订表（连数据，命令表已有时一并）→ 01、02 → 核对 |
| `01-alter-revision.sql` | 修订表补 9 列（变更号、基于版本、发起人类型、动作、冻结计划与摘要、原因码、下次重试、在途闸门生成列）、3 个唯一键（预览号、变更号、在途闸门）与 1 个重试扫描索引 |
| `02-create-command.sql` | 资源命令表整表新建（一条命令一行；许可一经写入不改） |
| `expected-structure.tsv` | 期望的列与唯一键 |
| `baseline-revision-columns.txt` | .61 修订表现有列（补列的基线） |
| `gen.py` | 重新生成以上产物；`--check` 核对是否最新 |

## 本机演练（2026-11-28）

一次性库按 4-1 之前的设计稿建（修订表与 .61 现有结构相同、放 2 行数据，无命令表）：`check` 列出差异 → `apply` 备份、补列、建表，核对通过、2 行数据保留 → 再 `apply` 两步都跳过、核对仍通过。

> 2026-11-28 修：`run.sh` 里变量后紧跟全角标点的写法（如 `$REV：`）在部分 Bash / 区域设置下会被当成变量名的一部分（三业发布演练时发现，当时以 `LC_ALL=C` 绕开）；已一律改为 `${变量}`，在 `zh_CN.UTF-8` 下重新演练通过，不再需要 `LC_ALL=C`。

## 执行记录

（.61 执行后在此追加：时间、执行人、备份位置、核对结果。须用户批准。）

## .61 执行方法

照美业行业库那次：把本目录（指定提交）复制到 .61 `~/deploy/beauty-trade-cutover-<提交>/`，核对 sha256 与仓库一致，复制 `mysqlw`、`mysqldumpw` 包装（root 口令不出容器），然后

```bash
MYSQL=./mysqlw ./run.sh check dummy.cnf n_trade_v2
MYSQL=./mysqlw MYSQLDUMP=./mysqldumpw BACKUP_DIR=~/backup ./run.sh apply dummy.cnf n_trade_v2
MYSQL=./mysqlw ./run.sh check dummy.cnf n_trade_v2
```
