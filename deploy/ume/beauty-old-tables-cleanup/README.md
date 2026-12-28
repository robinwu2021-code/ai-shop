# 美业旧表收尾：执行脚本

每一步做什么、前提、批准和退回，看[审查单](../../../docs/technical/审查单-美业旧表收尾-2026-12-24.md)。2026-12-28 交易库两批已完成。行业库已独立退役 3 张旧表及 5 个触发器，2 张 QA 工单已关闭，原绑定及字段保留。不得在该实例重放原 V9。

## 当前批次（先退役 7 张空表，再处理 11 张）

仅适用于已核实的四张历史工单，每单一个任务、一个开单草稿、一个成功接待操作和六个一对一时段。已完成的批次不要重放。早期 18 张表的演练仍可用旧入口复现。

在本机准备受限目录，名单每行一个工单号。用部署前版本的字段清单生成执行包，切勿把名单、执行包或数据备份提交到仓库。

```bash
bash deploy/ume/beauty-old-tables-cleanup/pack.sh "$OUTSIDE_REPO" "$ORDER_FILE" "$SERVER_UUID" "$PORT"
```

包内 run.sh 的 orders 和 tables 使用 current.sh。先 check orders，再 backup orders，隔离还原核对 before.tsv 后才可 apply orders --confirmed 和 verify orders。脚本在可串行化事务中核对数据指纹、交易和履约引用，作废工单、任务及旧预约并释放旧占用。OPEN / RECEIVED 仅在未送审、未付款、未绑定、无重试及履约痕迹时作为开单草稿保留。接待操作中只有预约号的历史签到须按预约号额外归档。

check tables 通过后另做 backup tables，确认旧库没有外部调用，独立还原备份并核对指纹后才可 apply tables --confirmed。只锁定交易库的 11 张旧表。verify tables 仍检查两张保留表。执行前须另查实际部署、动态调用、计划任务和非数据库依赖。自定义客户端 M 和 D 需自行确认目标实例及容器余量。

恢复时先在空白隔离库恢复，再逐对象评审。orders-backup 中的行业 SQL 只含选定工单，禁止整表覆盖。已释放的旧容量与当前行业库容量不得混用。交易库删除后若需回退，先在隔离环境还原 tables-backup。旧 restore orders/tables 不适用于本批。

## 历史演练与行业迁移

| 文件 | 用途 |
|---|---|
| `pack.sh` | 在本机把要传的文件收进一个空目录，附校验值 |
| `run.sh` | 在 .61 执行。默认只核对；改库要带 `--confirmed` |
| `legacy-trade.sql` | 只读，数旧柜台单还有几张没结清，不挡本次任何一步 |
| `rehearse.sh`、`rehearse-seed.py` | 本机演练：自己起一个 MySQL 9.7，跑完删掉，约一分半 |

清两条测试绑定用现成的 [`qa-bindings.sh`](../beauty-next-release/qa-bindings.sh)，`pack.sh` 会一起带上。

```bash
bash deploy/ume/beauty-old-tables-cleanup/pack.sh ~/releases/beauty-old-tables
```

整个目录传到 `.61:~/backup/beauty-old-tables/`，先只读核对一遍：

```bash
bash run.sh
```
