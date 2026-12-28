# 美业表迁到行业库：.61 `n_industry` 变更

依据 [TDD-美业域迁移新库](../../../docs/technical/TDD-美业域迁移新库.md) B-6。本批只动 `n_industry` 里**美业的表**与**和餐饮共用的指派表 `ind_assignment`**；门店策略的两张共用表（`ind_store_policy`、`ind_config_revision`）餐饮的变更脚本已改好，这里不动；门店交易库、旧主库 `ai_shop_ume`（已作废）都不动。

## 做法

与[餐饮的变更](../food-industry-cutover/README.md)同一套：只读核对 → 备份 → 执行 → 按期望结构核对。

- 定稿结构 = 美业测试建表脚本 `db/n_industry/V1`（设计 DDL `06-n_industry.sql` 原样）、`V2`（触发器）执行后的结构，也就是 `BeautyIndustryDatabaseIT` 在本机 MySQL 上验证过的那一份。`gen.py` 在一次性库里执行 V1、V2 后逐表 `SHOW CREATE TABLE`，产出建表脚本与期望结构。
- 美业的表任何一张有数据，`run.sh apply` 拒绝执行；空表（或不存在）一律按定稿结构重建。
- 共用指派表 `ind_assignment` 只补美业的两列、对象类型注释加 `TASK`，不重建、不动数据；两列都已有时跳过。它不存在时停止（先跑餐饮的变更）。
- 执行后按期望结构逐表核对列（名、类型、可空、默认值）、唯一键与触发器，不一致即报错并给出备份位置。

| 文件 | 用途 |
|---|---|
| `run.sh` | `check`：只看；`apply`：核对为空 → 备份（美业表 + 指派表连数据，含触发器）→ 执行 02、03、04 → 核对 |
| `02-create-beauty-tables.sql` | 美业在行业库的 12 张表按定稿结构建（已有的先删） |
| `03-alter-shared-table.sql` | `ind_assignment` 补 `employment_assignment_no`、`planned_assignment_no`，改 `target_type` 注释 |
| `04-triggers.sql` | 来源观察、执行围栏、库存意向的 5 个触发器（设计 DDL 不收触发器） |
| `expected-structure.tsv` | 期望的列、唯一键、触发器 |
| `tables.txt` | 美业在行业库的表（取 `BeautyIndustryTables`） |
| `gen.py` | 重新生成以上产物；`--check` 核对是否最新 |

## 变更清单

已部署有数据的美业库通过独立的 `05-enable-service-postpay.sql` 增量扩展后付来源校验。执行前核对目标库为 `n_industry`，记录两张表的 CHECK 定义和存量数据。该脚本保留旧分支与存量行，适用于 B02 服务端完成联合验证后的发布。

对照基准：.61 现场（2026-11-28 只读核对）`n_industry` 28 张表，美业只有 `bty_service_step`（空表，按旧设计稿 `status varchar(10)`），没有美业触发器；`ind_assignment` 由餐饮的变更建好、0 行，没有美业两列。

| 表 | 变化 |
|---|---|
| `bty_work_order`、`bty_service_task`、`bty_trade_binding`、`bty_service_submission`、`bty_reception_operation`、`bty_guest_claim_receipt`、`bty_arrival_challenge`、`bty_source_observation`、`bty_source_allocation_guard` | 新建（A6 后留在行业库的美业执行表；工单已含并入的上下文列） |
| `bty_service_execution_fence` | 新建（原美业私有迁移 V10，表结构取服务端规范化写法） |
| `bty_service_execution_stock_intent` | 新建（原美业私有迁移 V11，§2.6 第 11 项从主库搬来） |
| `bty_service_step` | 重建（旧设计稿的公共字段写法与定稿不同）；`status` 保持 `varchar(10)`，代码改用短值 `DOING` |
| `ind_assignment` | 补两列、改注释（B-4 服务参与并入） |
| 触发器 | 新建 5 个：`trg_bty_source_observation_domain_guard`、`trg_bsef_immutable`、`trg_bsef_no_delete`、`trg_bsesi_immutable`、`trg_bsesi_no_delete` |

数据：美业旧数据在已作废的 `ai_shop_ume`，不搬（用户 2026-11-28 定，预定义数据与测试数据重新生成）。

**对餐饮变更脚本的影响**：餐饮的 `run.sh check` 把 `ind_assignment` 也列在它的期望结构里，执行本批后会显示这张表多出美业两列（`>` 行）。这是预期的，以本批为准。

## 本机演练（2026-11-28）

一次性库按旧设计稿建（只留 `bty_service_step`，`ind_assignment` 放 1 行数据）：`check` 列出差异 → `apply` 建表、补列、建触发器，核对通过、数据保留 → 再 `check` 无差异 → 再 `apply` 跳过补列、核对仍通过。

## 服务步骤租户号默认 MAIN（2026-11-28）

`bty_service_step.tenant_no` 取自设计稿，非空且没有默认值；实体插入时 `tenantNo` 为空就不带这一列，写入会直接报错（美业现在只读这张表）。
与行业库其余表对齐，改为 `DEFAULT 'MAIN'`（美业 V2 补充脚本、生成器 `REPLACE_COLUMNS`、设计 DDL 同步）。`gen.py` 重新生成后 `02`、`expected-structure.tsv` 各改这一行。
.61 上已按旧定稿执行过；重跑 `run.sh apply` 即可补上（这张表为空），须用户批准，未执行。

## 状态改短值（2026-11-28，用户定）

用户 11-26 定「状态取值不超过 10 个字符、列宽不放宽」，B-6 初版把 `bty_service_step.status` 放宽到 24、并沿用了设计稿里美业几张执行表宽于 10 的状态列，与之不符。改为：美业行业库所有 `status`、`state`、`*_state` 与接待操作的 `phase` 一律 `varchar(10)`，取值按[状态短值换值表](../../../docs/technical/零售域-状态短值换值表.md) §3.9。本目录产物已重新生成；.61 已执行的初版表都是空表，重跑 `apply` 即按新结构重建（`ind_assignment` 两列已有，跳过 03）。

> 2026-11-28 修：`run.sh` 里变量后紧跟全角标点的写法（如 `$REV：`）在部分 Bash / 区域设置下会被当成变量名的一部分（三业发布演练时发现，当时以 `LC_ALL=C` 绕开）；已一律改为 `${变量}`，在 `zh_CN.UTF-8` 下重新演练通过，不再需要 `LC_ALL=C`。

## 执行记录

### .61 · 2026-11-28 14:12:25–14:12:28Z（UTC）

- 执行：Claude 会话（用户批准），提交 `7ac7bf71b` 的脚本复制到 .61 `~/deploy/beauty-industry-cutover-7ac7bf71b/`，六个产物 sha256 与仓库一致；root 经容器内的 `mysqlw` / `mysqldumpw` 包装执行（口令不出容器，同餐饮）。
- 执行前：`read_only=0`，没有连接在用 `n_industry`；`check` 差异与上面变更清单一致（缺 11 张表、`bty_service_step` 旧结构、`ind_assignment` 缺两列、无触发器），没有多出的 `>` 行。
- `apply`：美业表全空（只有 `bty_service_step` 0 行）→ 备份 `~/backup/beauty-industry-20261128T141226Z/n_industry.sql`（`bty_service_step` + `ind_assignment` 结构，`ind_assignment` 0 行故无 INSERT）→ 02、03、04 → 核对通过（12 张美业表与 `ind_assignment` 的列、唯一键、触发器与定稿一致）。
- 执行后再 `check`：12 张美业表都 0 行，`ind_assignment` 美业两列 2 列，与定稿无差异。`n_industry` 由 28 张变 39 张。

### .61 · 2026-11-28 15:04:46–15:04:49Z（UTC）· 状态改短值后重跑

- 执行：Claude 会话（用户批准），提交 `23449fd7e` 的脚本复制到 .61 `~/deploy/beauty-industry-cutover-23449fd7e/`，六个产物 sha256 与仓库一致；同样经 `mysqlw` / `mysqldumpw` 包装执行。
- 执行前：`read_only=0`，没有连接在用 `n_industry`；12 张美业表都 0 行；`check` 差异恰为 11 个状态列的宽度（`> varchar(16|24|32|40)` → `< varchar(10)`）。
- `apply`：备份 `~/backup/beauty-industry-20261128T150448Z/n_industry.sql` → 02 按新结构重建 12 张表 → `ind_assignment` 两列已有、跳过 03 → 04 → 核对通过。
- 执行后再 `check`：无差异；`n_industry` 仍是 39 张；`ck_bsef_state` 已是短值（`FROZEN / TO_EXEC / PREP_SEEN / REJECTED / TO_SUSPEND`）。

## 美业 V17、V18 升级与核对（历史，仅适用于 V18）

本节适用于已经对齐美业 V16 的行业库。先在副本核实数据库版本、表结构、索引空间和写入耗时，核对触发器定义账户的长期权限。暂停涉及预约、资源、任务、送审和工单的相关写入，等在途事务结束，备份完整行业库及触发器、迁移历史。MySQL 的 DDL 会隐式提交。

1. 已登记美业 Flyway 的库由迁移账户按版本升级到 V18。未登记历史的 V16 库按顺序执行同源脚本 [V17 送审范围](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V17__submission_scope.sql) 和 [V18 预约占用](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V18__overdue_scope.sql)。每份脚本仅执行一次。新建库若已使用最新完整设计 DDL，派生列和触发器已包含在内。
2. 用有触发器可见权限的账户在目标行业库执行 [06 核对](06-verify-read-scope.sql)，确认 18 个触发器全部安装，四类差异都为零。检查预约、结束、核销、退款、换绑和关单，确认审计时间和版本没有因派生列更新而改变，再恢复写入。
3. 若恢复写入前需要回退，恢复此次备份及对应版本的应用，核对 Flyway 历史与触发器。恢复写入后若发生问题，先阻止相关写入，保全新增数据，优先前向修复并重新核对。旧包会检查 Flyway 最新版本，不能只切换应用或单独删除历史记录。

工单和预约变化会在同一事务内同步送审范围，预约占用来源或技师变化会更新相关的活动单元或段。不要直接改派生列、禁用触发器或用 TRUNCATE 代替逐行删除。大批迁移或恢复需重新核对。逾期索引覆盖时间、来源和资源字段，需为索引构建及后续写入预留空间。

## 美业 V19 预约与结算复查

1. 先在副本按顺序重放至 V18，执行 06。生产切换前停旧版读写、复查任务，排空事务，备份行业库、触发器、过程及 Flyway 历史。预留索引重建空间。DDL 隐式提交。
2. 由具备表结构修改、触发器、CREATE ROUTINE 和 ALTER ROUTINE 权限的迁移账户升级到 [V19](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V19__reduce_booking_writes.sql)。新建库已用完整设计 DDL 时不要重复执行。应用账户要能查询对应业务表，另授予 bty_current_binding 和 bty_due 两个过程的 EXECUTE。二者以调用者权限读取，无动态 SQL。自动提交的独立调用使用只读可重复读事务，已有事务沿用其隔离级别，调用方应使用可重复读。
3. 在行业库用迁移账户执行 [07 核对](07-verify-v19.sql)。前三项分别为 8、2、3，余项为零。用应用账户核实两项 CALL 可执行，检查预约、开工、结束、换技师、冻结与解冻、退款复查。只启动匹配 V19 的应用。06 查询引用已删列，升级后不要再跑。
4. 活动段仍由预约占用和技师同步，不能禁用触发器或用 TRUNCATE 绕过删除。恢复流量前如出错，恢复备份、迁移历史与对应应用并重验。恢复流量后先停相关读写并保全新增数据，优先前向修复。

## 美业 V20 逾期提醒

1. 暂停写入和扫描任务、备份结构，按版本升级至 [V20](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V20__overdue_access.sql)。在大表上预留重建索引所需空间和元数据锁窗口。
2. 用应用连接执行 [08 核对](08-verify-v20.sql)。三个计数应依次为 9、0、0。V19 的 07 脚本只适用于 V19。不得在全局或连接池开启 use_invisible_indexes。应用端仅在逾期 SELECT 中使用 SET_VAR。按门店试读并复核提醒数量、换人和关段后再恢复写入。
3. 回退须停写并配套恢复 V19 五列可见索引和旧应用。通过后续纠正迁移保存历史，不得将 V20 九列索引直接改为可见。

## 美业 V21 实际占用查询

1. 核对 V20 已生效。在维护窗口暂停写入，备份结构，预留建索引空间并检查元数据锁。运行 [V21](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V21__segment_usage.sql)。
2. 用应用账户运行 [09-verify-v21.sql](09-verify-v21.sql)，结果依次为 4、0。原 idx_rcs_resource 仍服务看板。仅容量查询通过语句提示启用 idx_rcs_busy。抽查未结束服务、未完成清洁和刚结束清洁的容量。
3. 回退时停写并切回配套应用和库版本。按迁移管理流程移除 idx_rcs_busy，保留旧索引及历史迁移记录。旧应用会校验版本，单独删除索引不能完成版本回退。
