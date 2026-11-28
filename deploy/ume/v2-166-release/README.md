# v2 上 UME 166（线上验收环境）· 补缺的增量脚本

总清单见 [数据库更新清单](数据库更新清单.md)。本目录只放 RobinWu 的 [`industry-release`](../industry-release/README.md) 套件里没有、而 v2 在验收库上启动又需要的增量。**都还没在 .61 执行**；执行前先把 SQL 给用户看、先备份、root 执行（经 .61 `~/deploy/*/mysqlw`），执行后在本文末尾登记。

| 文件 | 目标库 | 内容 | 可重复执行 | 前置 |
|---|---|---|---|---|
| `01-beauty-tenant-default.sql` | `n_industry` | `bty_service_step.tenant_no` 默认 `MAIN`（只改默认值） | 是 | — |
| `02-industry-commission-rule.sql` | `n_industry` | 补建设计 DDL 有、.61 没有的 `ind_commission_rule`（无代码读写，只为与设计一致） | 是（`IF NOT EXISTS`） | — |
| `03-food-remaining-tables.sql` | `n_trade_v2` | 餐饮校验要求、但不在 `industry-release/02-food-trade.sql` 里的 60 张餐饮表，从 `ai_shop_ume` 取定义、不搬数据 | 否（执行一次） | 02 已执行；旧库这 60 张为 0 行（11-29 只读核对）；目标库无同名表 |
| `04-food-flyway-history.sql` | `n_trade_v2` | 建 `fnb_flyway_history` 并补登基线 + V1–V37，校验和取自按冻结脚本真实执行的结果 | 否 | 03 已执行 |
| `05-beauty-private-schema.sql` | `n_trade_v2` | 美业私有迁移 V1–V11（含 V9.1）的结果：30 张私有表、5 个触发器、`bty_flyway_history` 12 行 | 否 | 目标库无 `bty_` 表；含 DELIMITER，用 mysql 客户端 |
| `06-trade-request-receipt.sql` | `n_trade_v2` | 主库自己的请求回执表 `sys_idempotent`（结构取 `n_platform`），空表 | 是（`IF NOT EXISTS`） | `n_platform.sys_idempotent` 已存在 |

## 为什么要这些（本机演练，2026-11-29）

照 .61 的形态在本机 MySQL 9.7 搭库（主库 = `n_trade_v2`，行业库 = `n_industry`，发件箱在 `n_common`），用代码里真实的启动校验器验证：

| 主库里有什么 | 餐饮校验 | 美业校验 |
|---|---|---|
| 只有 02 的 44 张 + 补登的历史 | 拒：缺其余 60 张的列 | — |
| 只有补登的美业历史 | — | 拒：私有表结构不符 |
| 美业私有表用 `CREATE TABLE LIKE` 复制 + 历史 | — | 拒：CHECK 约束名被 LIKE 改了 |
| 02 + 03 + 04 + 05，发件箱按同实例在 `n_common` | 只差 `sys_idempotent` | **通过** |
| 再加 06 | **通过**（`ready=true`，无缺项） | 通过 |

其他核对：
- 旧库 `ai_shop_ume.fnb_flyway_history` 为 0 行，没有真实的餐饮历史可搬，所以按冻结脚本补登（用户 2026-11-29 定）。
- 旧库 `bty_flyway_history` 13 行，与冻结脚本逐版校验和一致（只差基线行）。
- 03 涉及的 60 张多为餐饮 TDD 里 P3、P4 的表（库存同步、收银班次、日结、离线收银、配方耗料、顾客会话、动作日志等）。放在主库是为了让现有代码与校验能跑，归属定了以后再迁走，作为债登记。
- 05 的大多数表已退役或迁到 `n_industry`，这里只建空表以满足私有迁移校验；预约操作 `bty_appointment_operation` 代码仍经主库读写。

## 生成方法

- 03：`industry-release/02-food-trade.sql` 之外、`FoodIndustryTables` 名单之外的旧库餐饮表。
- 04、05：本机空库上分别以餐饮私有 Flyway（`db/industry/food`，历史表 `fnb_flyway_history`，基线 0）与 `BeautySchemaValidator` 的 migrate 模式执行冻结脚本，导出历史行与（美业）`mysqldump --no-data --triggers` 的结构，去掉 DEFINER 与会话设置。

## 执行记录

### .61 · 2026-11-28 21:58:54–21:58:57Z（UTC，北京时间 11-29 05:58）· 01～06

- 依据：用户 2026-11-29「在61上执行」。执行人：本会话，经 `~/deploy/v2-166-release-91ce0a3a6/mysqlw`（root，口令不出容器），不加 `--force`，逐份执行、遇错即停。
- 脚本：提交 `91ce0a3a6`，上传后 sha256 与仓库逐份一致。
- 执行前只读复核（21:58:29Z）：库里无其他在跑会话；`n_trade_v2` 113 张（`fnb_*` 44 张、无 `bty_*`、无 `fnb_flyway_history`、无 `sys_idempotent`）；03 的 60 张在旧库都在、合计 0 行、目标库无同名；`n_platform.sys_idempotent` 存在；`bty_service_step` 无默认、0 行；`ind_commission_rule` 不存在。
- 备份：`.61:~/backup/v2-166-release-20261128T215842Z/`——两个库执行前的结构（`--no-data --triggers --routines`）、表与行数清单、`SHA256SUMS`。
- 结果：6 份全部成功。执行后核对：`n_trade_v2` 206 张（`fnb_*` 105、`bty_*` 31）、触发器 5 个；`fnb_flyway_history` 38 行到 V37 全成功；`bty_flyway_history` 12 行（V1–V9、V9.1、V10、V11）全成功；`bty_store_policy` 的 CHECK 约束名为 `ck_bty_store_policy_1/2`；`sys_idempotent` 8 列；`n_industry` 40 张，`bty_service_step.tenant_no` 默认 `MAIN`，`ind_commission_rule` 已建。与本机演练一致。
- 未做：用应用账号在 .61 上跑一次餐饮、美业启动校验（要等 v2 包按验收配置起来时一起看）。
- 回退：删除本批新建的对象——`n_trade_v2` 里 03 的 60 张、`fnb_flyway_history`、05 的 31 张（触发器随表删除）、`sys_idempotent`；`n_industry` 里 `ind_commission_rule`；`ALTER TABLE n_industry.bty_service_step ALTER COLUMN tenant_no DROP DEFAULT`。
