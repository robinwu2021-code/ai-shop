# n_base 上线窗口 · 会话交接（基礎功能域）

状态：2026-12-02 代码已在 `origin/v2`；`.61` 只建了空库 `n_base`，**合库与四域迁移都没执行**，166 / 81 / .80 / near-pay 都没切换。

## 一句话

把 `n_platform` 与 `n_common` 两个库合并成 `n_base`，并在 `n_base` 上完成四域落地，同时让接口路径不再带编号。代码已经合进 v2，缺的是一次停机窗口：在 `.61` 上执行 SQL，再把各应用切到 `n_base`、部署、冒烟。卡点在数据库执行权限：本会话不能在 `.61` 上执行 SQL（详见第三节）。

## 一、目标

| # | 目标 | 设计 |
|---|---|---|
| 1 | `n_platform` + `n_common` 的 97 张表用一条 `RENAME TABLE` 并入 `n_base` | [TDD-平台基础库与基础能力库合并为n_base](../../technical/TDD-平台基础库与基础能力库合并为n_base.md) |
| 2 | 四域落地：连锁拆分、门店三维状态（`business_state` + 生成列 `accepting_orders`）、预置角色权限码、设备绑定、总部下发 | [TDD-n_base四域落地](../../technical/TDD-n_base四域落地.md) |
| 3 | 接口、控制器、服务、Mapper、表一一对齐；四个域的 URL 路径都不带编号，旧路径保留为别名，等各端切换后再删 | 同上 §6「路径清扫」 |
| 4 | 发版顺序是先代码后库，同一个窗口里一起切。上线后通知 pocket、ai-shop-bapp、near-pay 换成新路径 | [RUNBOOK-166](../../../deploy/ume/n-base-four-domains/RUNBOOK-166.md) |

用户已定的事（2026-12-02）：

- v2 整体推送，166 发整个 v2；`.61` 的 SQL 由有权限的人执行。
- 本会话只提交本地 v2，由「商品訂單域」会话统一推送。
- `.61 + 166` 是正式验收环境：先备份，先看 SQL，再执行，每一步都要登记。

## 二、当前状态

| 项 | 状态 |
|---|---|
| 代码 | 已在 `origin/v2`。n_base 四域 `dd19eefdc`，路径清扫合入后到 `c35ee58b2`，之后是执行单 `f6ff508f2`、TDD `47d129d98`、交接 `85bc9651f`、空库修正 `b99d16309`。**`c35ee58b2` 之后从 v2 构建的任何包都只能跑在迁移后的库上** |
| 验证 | MySQL 集成测试通过（无关的预存失败：`rvw_review` 缺默认值）。vue-tsc：b-app、c-app 都是 0 错误。vitest：b-app 418、c-app 642 全部通过。pre-push 只剩 v2 原有的 6 个红项 |
| 路径对齐 | 映射表已发布在 [n_base 路径对齐](https://claude.ai/artifact/ChDCE4U3TXurrHKMeyQ7vM)，已发给 pocket；**ai-shop-bapp、near-pay 还要人工转交**。旧路径别名共 15 条：pocket 8、bapp 6、near-pay 1 |
| 166 包 | `release/166-live-20261117` 已快进到 `f6ff508f2`。构建产物 shop-app：SHA-256 `f314a7afd8e73ddd…`，153178176 字节，放在会话临时目录（会被清掉，窗口前要按发布基线重新干净构建） |
| 166 现状 | 在跑 `ai-shop-retail-qa`（11/29 启动）和 `ai-shop-rehearsal-nacos`（11/20 启动），都是旧版本，日志正常 |
| 81 | 商品訂單域已备好 `releases/shop-app-v2-f6ff508f2-beauty.jar`（SHA-256 `049d41d8…`）和切换脚本 `/tmp/switch81-nbase.sh`（check / apply / revert，改 4 项共 5 处，先备份到 `releases/before-nbase-20261202/`）。81 现在跑旧版 `73e35b30d`，等「81 stop」「81 start」 |
| 81 另一项改动 | 13:20Z 经用户批准，`retail-v2-notification.env` 的 `canonical-pos-storage` 键名改成了 `canonical-storage`，备份为 `.before-canonical-storage-20261202`。与窗口不冲突 |
| .61 数据库 | 只有空库 `n_base`。两个包已放在 db61 的 `~/n-base-20261202/`，11 个 SQL 的 SHA-256 与 [HANDOFF-DB](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md) 一致。**一条 SQL 都没跑** |

## 三、卡在哪里

本会话想用 db61 上的 `~/deploy/v2-166-release-91ce0a3a6/mysqlw` 跑只读预检，三次都被权限拦下（Unauthorized Access）：读 root 口令文件、读 `mysqlw`、执行 `mysqlw`。不能绕过。解法二选一：

1. 用户在 Claude Code 设置的 `permissions.allow` 里放行 ume-db61 上的 `mysqlw`，会话按 HANDOFF-DB 逐步执行。
2. 有 `.61` DBA 权限的人按 [HANDOFF-DB](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md) 执行，把输出贴回会话。

## 四、开窗前还没定的事

| 事项 | 由谁定 |
|---|---|
| **.80（线上）**：`.61 n_platform` 也是 .80 的主库。.80 的 aishop docker 里有 platstore 商品目录、运营网关、`nearpay-prod` 等，分支 `573d7c1fe` 不在 v2 里。要么同窗口换成含 n_base 的版本，要么用预检名单证明它不连这两个库 | 用户 / .80 负责人。看第 0 步名单再定 |
| **应用账号授权**：已知 `shop80_retail_45f2`（.80 和 81 共用）；166、near-pay 用哪些账号，看第 0 步名单 | DBA |
| **near-pay**：连 `n_common.sys_sequence`，窗口里数据源要改成 `n_base`。重启 nearpay-prod 会让 ume-breakfast 返回 502 约 40 秒 | 事先通知 Oscar 会话，等它回复 |

## 五、现在要执行的动作（按顺序）

| # | 动作 | 谁 | 期望 / 交回 |
|---|---|---|---|
| 1 | 核对空库 `n_base`：字符集 `utf8mb4` / `utf8mb4_0900_ai_ci`，表数 0 | DBA | 不对就 `ALTER DATABASE`（空库，没有影响） |
| 2 | **第 0 步只读预检**：`$MYSQL < ~/n-base-20261202/n-base-merge/01-preflight.sql`，不停服 | DBA | `preflight passed`，加上连接与授权名单（db、user、host）。**名单交回会话** |
| 3 | 按名单定停机范围（166、81、near-pay，.80 是否在内）和窗口时间 | 用户 + 会话 | 窗口时间、应用清单、要授权的账号 |
| 4 | 开窗：通知 Oscar → 发「81 stop」→ 停 166 和 near-pay（.80 按第 3 步的结论处理） | 会话、商品訂單域、.80 负责人 | 第 1 步两条核对：连接为空，`leased` = 0 |
| 5 | HANDOFF-DB 第 2–4 步：备份 → 授权 → 合库预检 → `02-move` → 四域 01/02/05/06/08 → V728 | DBA | 备份目录 + SHA-256；`moved \| 97`；`chains` / `members` / `accepting_stores` / `entities_without_group` |
| 6 | 166 切到 `n_base`（主库 URL、platform 与 common 数据源、`shop.booking.rsv-read.platform-schema=n_base`、mall / foundation），按发布基线部署 `release/166-live-20261117` 的干净构建。near-pay 数据源改 `n_base` 后重启 | 会话 | 改之前留旧配置副本；核对运行 jar 的条目 |
| 7 | 发「81 start」 | 会话 → 商品訂單域 | 81 起在 `f6ff508f2` + n_base 上 |
| 8 | 冒烟（RUNBOOK-166 第 6 步） | 会话；数据库那两条由 DBA 核 | 能接单的门店数 = `accepting_stores`；旧库连接为空；pocket 旧路径别名能通 |
| 9 | 在 HANDOFF-DB 第五节登记执行记录，提交本地 v2，由商品訂單域推送 | 会话 | |
| 10 | 通知 pocket、ai-shop-bapp、near-pay 换新路径，附映射表链接 | 会话 / 人工 | |

回退：先停所有连 `n_base` 的应用，再按 HANDOFF-DB 第四节逆序执行（`rolled back | 97`），然后把配置改回、起旧版本（81 回 `73e35b30d`）。脚本回退不成时用第 2 步的备份恢复。`04-contract.sql` 这次不执行。

## 六、必须守的规矩

- DBA 的 cnf 和口令不进仓库，也不贴进任何会话；本会话也不让别的会话代跑被拦下的操作。
- 每一步都要看到期望输出再往下走。出现任何 `Check constraint '…' is violated` 都停下，不加 `--force`，不手改脚本。
- 重启 nearpay-prod 之前，先通知 Oscar 会话并等它回复。
- 共享工作区：只提交自己的行（`git commit -- <paths>`），不用裸 `git stash`，不 `git checkout` 共享文件。

## 相关文件

- [HANDOFF-DB.md](../../../deploy/ume/n-base-four-domains/HANDOFF-DB.md)：DBA 逐条命令、SHA-256、回退、执行记录
- [RUNBOOK-166.md](../../../deploy/ume/n-base-four-domains/RUNBOOK-166.md)：窗口全流程与冒烟
- [n-base-merge](../../../deploy/ume/n-base-merge/README.md)、[n-base-four-domains](../../../deploy/ume/n-base-four-domains/README.md)：两个 SQL 包
- [TDD-n_base四域落地](../../technical/TDD-n_base四域落地.md) §6：路径清扫、合入 v2、上线窗口
