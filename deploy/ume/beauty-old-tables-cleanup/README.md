# 美业旧表收尾：执行脚本

每一步做什么、前提、批准和退回，看[审查单](../../../docs/technical/审查单-美业旧表收尾-2026-12-24.md)。**没有在任何服务器上执行过。**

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
