# 行业库 n_industry 字段标准对齐（餐饮与共用表）

状态：**已在 .61 执行**（2026-12-22 03:19Z，用户批准「備份並執行」）。创建：2026-12-22。
标准：[命名与字段规范](../../../docs/technical/design/数据库设计/02-命名与字段规范.md) §3、§4。

范围：`fnb_*`、`ind_*` 共 31 张，其中 30 张要改。美业的 `bty_*`、`rsv_*` 22 张不动（美业开发暂停）。

| 文件 | 作用 |
|---|---|
| `01-align.sql` | 30 条 `ALTER TABLE` |
| `02-rollback.sql` | 改回执行前的结构（含原来的乱码注释）。之后若写入了超过旧长度的编号或状态，会报错停下 |

都由 `scripts/ddl-standard.py --alter <现场结构>` 生成，不要手改。

## 改什么

- 状态列放宽到 `varchar(24)`。
- 业务编号（`xxx_no`）放宽到 `varchar(64)`，排序规则统一为 `utf8mb4_bin`；主体、门店、租户仍是 32 位。
- `tenant_no` 统一为非空、默认 `MAIN`。
- `fnb_kds_voice_command` 补 `id` 与审计列，原主键 `command_no` 改为唯一键。这张表没有数据。
- 补上缺的表注释、字段注释，并还原存坏的中文注释。

只放宽，不收窄；代码不用改，.81 不用换包。

## 顺序

1. 备份 `n_industry`（结构和数据，单独一个库，不并行）。
2. 核对 `tenant_no` 没有空值。
3. `mysqlw n_industry < 01-align.sql`
4. 重新导出结构，`ddl-standard.py --alter` 应输出 0 条；.81 健康检查 200。

## 演练结果（2026-12-22，本机 mysql:9.7）

- 用 .61 导出的结构执行 `01-align.sql` 成功，之后再比对标准为 0 条；美业 22 张没有变化。演练库没有数据，.61 上有数据的只有 `ind_assignment` 2 行、`ind_config_revision` 1 行、`ind_store_policy` 1 行。
- 执行 `02-rollback.sql` 后结构与原来一致，只有 `fnb_table_occupancy` 一条约束里英文常量的字符集标记从 latin1 变成 utf8mb4，含义不变。
- 逐列比对：只有放宽，没有收窄；7 个 `tenant_no` 改为非空，.61 上没有空值。
- 餐饮测试连真 MySQL：核心 901 项、接口 289 项，0 失败，跳过 1 项。
- 美业测试：只有 `ServiceSubmissionIT.concurrentSameEndpointKeyReplaysOneCommittedSubmission` 失败；改之前的代码跑 3 次也失败 2 次，是原有的不稳定用例，留给美业恢复开发时修。

## 执行记录（2026-12-22）

- 备份：`.61:~/backup/industry-standard-20261222T031811Z/n_industry.sql.gz`，53 张表，压缩包校验通过，没有做过恢复演练。只有 `ume` 可读，不要删。
- 执行：03:19:27Z 开始，03:19:35Z 前完成，30 条全部成功。`01-align.sql` 的 SHA-256 为 `37a9512f946812d369933c34606649a881054bbb63bad6c2bb61ed49ae857b27`。
- 核对：再比对标准剩 0 条；结构与本机演练结果一致；53 张表行数不变，三张有数据的共用表内容不变；.81 健康检查 200。
- .81 不用换包，没有重启。

执行后若要回退：先确认没有写入超过旧长度的编号或状态，再执行 `02-rollback.sql`。
