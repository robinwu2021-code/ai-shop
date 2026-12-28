# n_base 四域迁移（连锁拆分 · 门店状态三维 · 约束修复 · 加盟与分组）

> 2026-12-28 更新。六张 `nf_bak_*` 回滚快照已归档并从 n_base 移除。09 的回退还依赖已经退役的 mch_store_setting。若需回退，先隔离恢复并复核现有结构和后续写入。04 另含业务字段与索引变更，本轮没有执行。11 的旧序列值不可直接回灌。见[退役记录](../db-cleanup/retired-tables.tsv)。


方案：[TDD-n_base四域落地](../../../docs/technical/TDD-n_base四域落地.md) WP1 · 设计：[08 数据库设计](../../../docs/technical/design/数据库设计/n_base/08-数据库设计.md)
前提：[n-base-merge](../n-base-merge/README.md) 已在同一窗口执行（`n_base` 有 97 张表）。
执行交接：[HANDOFF-DB](HANDOFF-DB.md)（数据库侧逐步命令、期望输出、回退、执行记录）· 窗口总单：[RUNBOOK-166](RUNBOOK-166.md)。

## 文件

| 文件 | 作用 |
|---|---|
| `01-preflight.sql` | 只读预检：未迁移过、合库已完成、品牌都有总部主体、身份列无空值、将加的唯一键无存量重复、角色表干净、门店旧状态只有已知值 |
| `02-migrate.sql` | 扩展（新表、新列、`mch_brand_store_binding` → `mch_chain_store`）→ 存原值快照 `nf_bak_*` → 回填（主体归集团、品牌 → 同号连锁 + 结算指定第一版、授权改挂 `CHAIN`、门店状态映射）→ 生成列与约束 → 结果检查 |
| `05-seed-biz-roles.sql` | B 端预置角色（`entity_no='*'`）与其权限码、B 端可勾权限点补种（TDD-B端角色授权单一真源）：判权不再回落代码静态表，库里缺行的角色发布后会零权限。全部 `INSERT … SELECT … WHERE NOT EXISTS`，可重复执行；已有码的预置角色不覆盖。回退不用删（只补原本缺的行，旧版本照样能用） |
| `06-device-binding.sql` | 新表 `mch_device_binding`（设备当前门店，pocket 切店，TDD WP5）；空表、可重复执行；回退 = `DROP TABLE` |
| `07-ops-brands-tab.sql` | 运营端「品牌数据」页签点与角色授权，内容同 Flyway `V728`，补上 n_base 没有默认值的 `tenant_no`、`ui_kind`；可重复执行 |
| `10-code-gap.sql` | 补代码已在用、.61 从没建过的列：`mch_store_end_grant` 按 `db/n_platform/V3__mall_end_activation.sql` 加 `client_id`（商城开通端会话），并把 5 列放宽到 64；`sys_approval.version`（轻量审批经 common 句柄读写）。不可重复执行；**待用户批准后在 .61 执行**。SHA-256 `86c93bde573174c2e710e2b2cf99998ed1156d484369b70ba380612be135d769` |
| `08-hq-dispatch.sql` | 总部下发补列（`payload`、`dispatch_scope`、`keep_local_price`、门店行 `kept`、`nudged_at`；操作人列放宽到 64；TDD WP5 连锁部分）；表在 .61 上为空；不可重复执行；回退语句见文件头 |
| `30-number-range.sql` | **未执行，待用户批准**。发号换 CosId：建 `sys_number_range` 并搬入计数；换新包前必须先跑；可重复执行（[TDD §12](../../../docs/technical/TDD-号码生成换CosId.md)） |
| `31-manager-grant-amount.sql` | **未执行，待用户批准**（结构已审）。店长授权单加减额一列；换新包前必须先跑，没有它退款、赠菜的授权也签不出来；可重复执行（[审查单](../../../docs/technical/审查单-平台库-店长授权单加减额-2026-12-26.md)） |
| `09-rollback.sql` | 回到 02 之前（按 `nf_bak_*` 还原数据、删新表新列、表名改回）。04 执行后不可用 |
| `04-contract.sql` | 观察期后另约窗口：删旧列 `brand_no` 等与快照表 |

检查方式与合库包相同：每项是带具名 CHECK 的临时表，报错里的约束名就是检查名（`nf_ok_*`），前一条 SELECT 列出具体行。

关键约定：**迁移生成的连锁号 = 原品牌号**，储值、会员、营销库里存的值不用改。

## 窗口内执行顺序（.61:3307 DBA；与 166 新版本同窗）

1. 停 166 上所有连 `n_platform` / `n_common` 的应用（含 near-pay，见下「near-pay」）。
2. 备份 `n_platform`、`n_common`（结构 + 数据，存 SHA-256）。
3. `n-base-merge`：`01-preflight.sql` → `02-move.sql`（看到 `moved 97`）。
（一条命令版：`run-window.sh check` / `migrate --i-have-stopped-apps` / `verify`，见 HANDOFF-DB §三。）
4. 本包：`01-preflight.sql`（看到 `preflight passed`）→ `02-migrate.sql`（看到 `migrated`；记下末尾「无老板账号的主体」清单）→ `05-seed-biz-roles.sql`（看到 `seeded`）→ `06-device-binding.sql`（看到 `device binding ready`）→ `07-ops-brands-tab.sql`（看到 `ops brands tab ready`）→ `08-hq-dispatch.sql`（看到 `hq dispatch ready`）。
5. 改配置指向 `n_base`（合库 README 第 6 步），启动 166 新版本（TDD WP2–WP7 的代码）。
6. 冒烟：B 端登录选店、门店上下文带 `state` / `chain`、连锁列表、运营门店列表筛选、停业 / 恢复、下单（能接单的门店数与 02 末尾 `accepting_stores` 一致）。
7. 回退：停新版本 → `DROP TABLE n_base.mch_device_binding`（06 的表）→ 08 文件头的两句 `DROP COLUMN` → `09-rollback.sql` → 合库 `03-rollback.sql` → 配置改回 → 启动旧版本。

## near-pay

演练发现 `n_common.sys_sequence` 上有 near-pay 建的触发器 `protect_pay_global_sequence`（保护支付号段，仓库里没有它的建表语句）。合库包已改为：搬表前删、搬后在 `n_base.sys_sequence` 原样重建（`gen.py` 的 `CARRIED_TRIGGERS`；.61 上没有它时预检 `nb_ok_carried_triggers_present` 会停）。
这说明 near-pay 也读写 `n_common.sys_sequence`：**窗口里 near-pay 的数据源同样要改到 `n_base`**，否则发号失败。执行前用合库预检末尾的连接与授权名单核对。

## 演练记录

**2026-12-02 本机临时 MySQL 9.7（`nf-rehearsal`，tmpfs，演练完即删）**。结构取自本机 `aishop-v2-verify` 的 `n_platform`（79）/ `n_common`（33）空库副本（与 .61 快照表数一致）；`sys_ops_staff` 在副本里是视图，演练时换成占位表。

种子：集团 1、主体 3（1 已归集团、1 有老板未归、1 无老板）、门店 6（`ACTIVE`、`READONLY`、`READONLY`+套餐只读、`SUSPENDED` 违规、`SUSPENDED`+待审、`CLOSED`）、品牌 1 + 绑定 2 + 下发 1、授权 3（`brand.manage`、`chain.goods.release`、门店角色）。

| 步骤 | 结果 |
|---|---|
| 合库 02 | `moved 97`；`protect_pay_global_sequence` 在 `n_base.sys_sequence` 上重建 |
| 01 预检 | `preflight passed` |
| 02 迁移 | `migrated`；能接单门店 1 → 1（`nf_ok_store_accepting_unchanged` 过）；连锁 `BR1`（主体 E1、储值 ACTIVE、范围版本 3）+ 结算指定 `CHAIN:BR1`；`chain.goods.release` 改挂 `CHAIN`，补 `chain.manage`；E2 新建集团；E3 列为无老板 |
| 门店映射 | S1 ACTIVE/接单；S2 DISABLED；S3 ACTIVE+套餐只读/不接单；S4 ACTIVE+下线 `LEGACY`；S5 PENDING_OPEN；S7 CLOSED |
| 09 回退 | `rolled back`；七张表数据与迁移前逐行一致；结构只余列宽放大、`NOT NULL`、注释 |
| 再次 01 + 02 | `preflight passed`、`migrated` |

演练中发现并已修：

- 合库包触发器检查把**不搬的存档表**（`pay_form_mapping_version`）也算进去 → 只查搬的表。
- `mch_store.status` 现为 `varchar(10)`，代码已在写 `PENDING_OPEN`（12 字符），现网会写失败；本包改为 `varchar(16)`。
- 预检的 `GROUP BY` 在 `only_full_group_by` 下报错 → 改为先拼键再分组。

**没覆盖到的**：.61 的真实数据（本机副本是空库；预检的存量重复、无总部主体品牌、无老板主体都要到窗口当场看）；违规下线门店的真实违规号（暂填 `LEGACY`，`mch_violation` 不在 `n_platform`）。
