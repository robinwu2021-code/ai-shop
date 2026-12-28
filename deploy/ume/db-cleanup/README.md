# 数据库和表清理

## 表级核查

[退役清单](retired-tables.tsv)按批次、库名、表名登记退役原因，详见[清理设计](../../../docs/technical/design/TDD-v2部署表清理.md)。在仓库根目录执行 `python3 scripts/table_inventory.py --check` 检查清单和查询文件。修改登记后用 `python3 scripts/table_inventory.py` 重新生成。

在具有七库元数据可见性的连接上执行 [check-retired.sql](check-retired.sql)。查询结果应为空；有返回行时先调查重建来源。查询不执行删除，也不能代替备份、依赖核对和恢复验证。

同名表按库隔离。保留 n_mall 的商城对象、n_trade_full 的商品专题和 n_base 的开店防重。历史合库、迁移、回退及设计基线保留当时的表定义，仅用于复现对应版本。以下整库操作和表级核查分开执行。

## 旧库清理记录

状态：**2026-12-22 已删 59 个库**（用户确认）；还有 8 个等重新备份后再问用户。创建：2026-12-22。
正式库清单：[正式数据库清单](../../../docs/technical/reference/正式数据库清单.md)。

| 文件 | 作用 |
|---|---|
| `databases.tsv` | .61 全部 92 个库的去留：`drop` 59（已删）、`pending` 8（待重备）、`keep` 18、`hold` 7。**改名单只改这里** |
| `run.sh` | `check` 只读检查；`backup` 逐个备份；`verify` 核对备份；`drop … --confirmed` 先核对备份、再检查一遍，然后删除 |

`check` 不通过就不能删：有未登记的库、还有连接、启动后有写入、保留的库里有视图、外键、过程或触发器引用。

## 顺序

1. `run.sh check`
2. `run.sh backup [目录]`，看到 `verify passed`
3. 用户确认名单
4. `run.sh drop <目录> --confirmed`，再确认各服务健康

恢复一个库：`zcat <目录>/<库>.sql.gz | mysqlw`。备份**没有做过恢复演练**。备份目录只有 `ume` 能读，里面有商户资料和密钥表。

## 执行记录

- 2026-12-22 02:01Z 前后：`check passed`，67 个库可删。
- 2026-12-22 02:02Z：第一版 `backup` 用 4 个并行，把 `mysql9` 容器的 2 GB 内存用满，被系统强制结束（`OOMKilled=true`）。容器 02:05:13Z 自动重启，02:07:24Z 恢复可用，整台 .61 MySQL 至少中断约 2 分钟，影响 ai-shop、near-pay、库存、appops、opskit、globalone。恢复后各服务已重新连上，ai-shop 健康检查 200。脚本改为逐个备份，超过 1,500 MB 就停。
- 这次备份在 `.61:~/backup/db-cleanup-20261222T020212Z/`：59 个库的文件有完整结尾，表数还没核对；8 个不完整，要重备：`ai_shop_ume_bak`、`ai_shop_ume_rehearsal`、`ai_shop_ume_inv_rehearsal`、`ai_shop_ume_job_pilot`、`ai_shop_ume_report_pilot`、`pos_workflow_restore_f560154c37a23021`、`prodqa81_418866de_host`、`shopqa81_ca0639fd_platform`。
- 2026-12-22 02:11:47Z–02:12:36Z：先核对 59 个备份（表数、结尾、校验码），`verify passed`、`check passed`，再逐个删除 59 个库，`EXIT=0`。日志在备份目录的 `drop.log`、`drop-run.log`。MySQL 没有重启。删后核对：10 个正式库的表数与删前一致；各服务都连着自己的库；ai-shop 健康检查 200；.166 的 near-pay、globalone、inventory-test 没有报错。.81 的容器日志没有权限看，没核对。
- 遗留：19 个已删库名在 `mysql.db` 里还留着授权，不影响运行；重建同名库时旧账号会直接有权限，清理要另外批准。

## 刷新七库结构

在目标实例使用能查看七库完整元数据的只读账号。先核对实例和库名，用 MySQL 客户端的批处理、无表头模式执行 [read-structure.sql](read-structure.sql)，将结果保存到仓库外。只导出对象、字段名、类型、可空性和键标识。数据不完整时不要覆盖快照。

在仓库根目录运行以下命令。第一条将导出与已提交结构比较。确认差异后再执行第二条刷新文档。

```sh
python3 scripts/table_inventory.py --structure "$META_TSV" --check
python3 scripts/table_inventory.py --structure "$META_TSV"
python3 scripts/table_inventory.py --check
```

其中 `META_TSV` 指向上一步的导出文件。按[数据库设计](../../../docs/technical/design/数据库设计/README.md)复核清单外表和预期库缺口。退役对象重新出现时停止生成，先查明实例、路由与迁移版本。
