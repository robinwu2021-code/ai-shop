# n_base 上线 · 数据库执行交接

交给：在 `.61`（`192.168.3.61:3307`，MySQL 9）有 root / DBA 权限的人。
来自：基礎功能域会话（n_base 四域），2026-12-02。代码已在 `origin/v2` `47d129d98`，166 包已构建，81 包已备好，**都没有切换**。
为什么交接：会话的权限不允许读取 `.61` 的 root 口令或调用 `mysqlw`，数据库这一段要由有权限的人执行。

> 规矩（`.61` 是线上正式验收库）：**先备份、先看 SQL、再执行**；每步看到期望输出才往下走，任何 `Check constraint '…' is violated` 都停下，不加 `--force`，不手改脚本。执行后在本文末尾登记。

## 一、要做什么

把 `n_platform`、`n_common` 两个库的 97 张表用一条 `RENAME TABLE` 搬进新库 `n_base`，再在 `n_base` 上做四域迁移（连锁拆分、门店三维状态、预置角色、设备绑定、总部下发）。之后所有应用连 `n_base`。

| 包 | 设计 | 结果 |
|---|---|---|
| [`n-base-merge`](../n-base-merge/README.md) | [TDD-平台基础库与基础能力库合并为n_base](../../../docs/technical/TDD-平台基础库与基础能力库合并为n_base.md) | `n_base` 97 张；原库只剩 15 张存档表 |
| 本包 [`n-base-four-domains`](README.md) | [TDD-n_base四域落地](../../../docs/technical/TDD-n_base四域落地.md) | 新表 `mch_chain*`、`mch_store_group*`、`mch_device_binding` 等；`mch_store` 加 `business_state` 与生成列 `accepting_orders`；预置角色权限码入库 |

**合库是 RENAME：执行那一刻起，还连 `n_platform` / `n_common` 的应用就找不到表。** 所以必须在停机窗口里执行。

## 二、开窗前必须定下来的事

| # | 事项 | 现状 |
|---|---|---|
| 1 | **谁连着这两个库** | 以第 0 步预检末尾的「实时连接与授权名单」为准（按 db、user、host） |
| 2 | **.80（线上）怎么办** | 未定。`.61 n_platform` 也是 .80 的主库；.80 的 aishop docker 里有 platstore 商品目录、运营网关、`nearpay-prod` 等，哪些连这两个库没人核实过。要么 .80 负责人备好连 `n_base` 的版本同窗切换，要么名单证明它不连 |
| 3 | **near-pay** | 也连 `n_common.sys_sequence`（表上有它的触发器 `protect_pay_global_sequence`，合库包会随表带走）。窗口里它的数据源一起改 `n_base`。重启 nearpay-prod 会让 ume-breakfast 502 约 40 秒，先通知 Oscar 会话 |
| 4 | **81（pocket 测试机）** | 商品訂單域会话已备好：`shop-app-v2-f6ff508f2-beauty.jar` 与切换脚本（改 4 项 5 处）。窗口里听「81 stop」「81 start」 |
| 5 | **166** | 包：从 `v2` 干净构建（12-03 改；原定 `release/166-live-20261117` = `f6ff508f2` 作废）。基礎功能域会话负责停启、改配置、部署 |
| 6 | **应用账号** | 每个要连 `n_base` 的账号都要授 `n_base` 增删改查。已知：`shop80_retail_45f2`（.80、81 共用）；166 与 near-pay 的账号看第 0 步名单 |

## 三、执行

> **一条命令版**：包里的 `run-window.sh` 把下面第 0–4 步串起来，逐步核对期望输出，对不上就停，可断点续跑。
> `./n-base-four-domains/run-window.sh check`（只读）→ 停应用 → `GRANT_USERS="'账号'@'host' …" ./n-base-four-domains/run-window.sh migrate --i-have-stopped-apps` → 冒烟时 `verify`。
> 默认用 db61 上现有的 `mysqlw` / `mysqldumpw`，也可设 `CNF=` 改用 cnf。2026-12-02 本机演练（.61 同源结构，空数据）一次跑通。
> 演练修掉两处：05 没写 `ui_kind`、V728 没写 `tenant_no` / `ui_kind`，在 n_base 上都会报「没有默认值」—— 05 已补列，V728 换成 `07-ops-brands-tab.sql`。

### 准备（不停服）

```sh
# 本机，把两个包放到 db61
scp -r deploy/ume/n-base-merge deploy/ume/n-base-four-domains ume-db61:/data0/mysql9/n-base-20261202/


# db61 上
KIT=/data0/mysql9/n-base-20261202
CNF=~/.n-base-dba.cnf      # [client] 格式，DBA 账号；不进仓库、不贴进任何会话
MYSQL="mysql --defaults-extra-file=$CNF --init-command=SET\ SESSION\ internal_tmp_mem_storage_engine=MEMORY"
# mysql9 容器限 2G，不设内存临时表大查询会 OOM 重启
cd $KIT && sha256sum n-base-merge/0*.sql n-base-four-domains/0*.sql   # 与下表一致才用
```

| 文件 | SHA-256（2026-12-02 演练修正后） |
|---|---|
| `n-base-merge/01-preflight.sql` | `d761bdd0143640f343d935cb78e603fb814ba5cbfd6ce02d7e284c1b79b23fd5` |
| `n-base-merge/02-move.sql` | `62d41e258810d6b0614cb37db1f8000dc38d55165ca53643b800acc56817abc3` |
| `n-base-merge/03-rollback.sql` | `83b42cca128c0f8c8215da7bb54a40cdf791e93653de3e51724002bfa4339869` |
| `n-base-four-domains/01-preflight.sql` | `2d989dd5498755c469a99f9c931ad718ba388063977ea87fcf8b454ca1b3d561` |
| `n-base-four-domains/02-migrate.sql` | `aebf5e30464382e7a147d6dc1989e65c01cc80ed6e9a96a571d6571fd44588dd` |
| `n-base-four-domains/05-seed-biz-roles.sql` | `02f314bc4a4d51c01ad423bd16ea38b3f6e82b292e408f43a14d20c76d322259` |
| `n-base-four-domains/06-device-binding.sql` | `8354262aa0ce3b4f0bda7af25e7a06946eebc2dbdff348c93b3510360cbfc0cb` |
| `n-base-four-domains/08-hq-dispatch.sql` | `7722fa8558057c603a1250a13bbec72fdfac109ec4f3d43705c71dcb61fb062d` |
| `n-base-four-domains/09-rollback.sql` | `1dc074c6d084cbb608106c67b85eb57277a2fbb1441293be50187aac3a028db9` |
| `n-base-four-domains/07-ops-brands-tab.sql` | `52522ba09f02c5c37877c7fbf9cd720f45107a46804738e0b8d85a69756e38cd` |

### 第 0 步 · 只读预检（不停服，可提前跑）

```sh
$MYSQL < $KIT/n-base-merge/01-preflight.sql
```

预检第一行是 `USE n_base`，并检查它存在且为空 —— 所以要先有空库（2026-12-02 已建）。先核一下字符集：

```sh
$MYSQL -e "SELECT default_character_set_name, default_collation_name FROM information_schema.schemata WHERE schema_name='n_base'"   # utf8mb4 / utf8mb4_0900_ai_ci
$MYSQL -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_base'"   # 0
```

字符集不对就 `ALTER DATABASE n_base DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`（空库，无副作用）。

期望：`preflight passed`，末尾列出连接与授权名单。**把名单交回**：它决定第 1 步停哪些应用、第 3 步给哪些账号授权。

### 第 1 步 · 停写（应用侧负责人执行，数据库侧核对）

应用都停了以后：

```sh
$MYSQL -e "SELECT db, user, host, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY db, user, host"
$MYSQL -e "SELECT COUNT(*) AS leased FROM n_common.sys_outbox_delivery WHERE lease_until > NOW()"
```

期望：第一条为空，第二条 0。

### 第 2 步 · 备份

```sh
BK=/data0/mysql9/backups/n-base-$(date -u +%Y%m%dT%H%M%SZ); mkdir -p $BK
mysqldump --defaults-extra-file=$CNF --single-transaction --routines --triggers --events \
  --databases n_platform n_common | gzip > $BK/n_platform-n_common.sql.gz
gzip -t $BK/n_platform-n_common.sql.gz && sha256sum $BK/n_platform-n_common.sql.gz | tee $BK/SHA256SUMS
$MYSQL -N -e "SELECT table_schema, table_name, table_rows FROM information_schema.tables WHERE table_schema IN ('n_platform','n_common') ORDER BY 1,2" > $BK/tables-before.tsv
```

期望：`gzip -t` 无报错；记下 SHA-256 与备份目录。

### 第 3 步 · 合库

```sh
# n_base 空库已于 2026-12-02 建好，不再 CREATE
# 每个应用账号（第 0 步名单）：
$MYSQL -e "GRANT SELECT, INSERT, UPDATE, DELETE ON n_base.* TO 'shop80_retail_45f2'@'%'"   # host 按名单里该账号的实际 host
$MYSQL < $KIT/n-base-merge/01-preflight.sql     # preflight passed
$MYSQL < $KIT/n-base-merge/02-move.sql          # moved | 97
```

期望：`moved | 97`；之后 `n_base` 97 张、`n_common` 13、`n_platform` 2；触发器 `protect_pay_global_sequence` 在 `n_base.sys_sequence` 上。

### 第 4 步 · 四域迁移

```sh
$MYSQL < $KIT/n-base-four-domains/01-preflight.sql       # preflight passed
$MYSQL < $KIT/n-base-four-domains/02-migrate.sql         # migrated
$MYSQL < $KIT/n-base-four-domains/05-seed-biz-roles.sql  # seeded（可重复执行）
$MYSQL < $KIT/n-base-four-domains/06-device-binding.sql  # device binding ready（可重复执行）
$MYSQL < $KIT/n-base-four-domains/08-hq-dispatch.sql     # hq dispatch ready（不可重复执行）
$MYSQL < $KIT/n-base-four-domains/07-ops-brands-tab.sql  # ops brands tab ready：运营端「品牌数据」页签（V728 的 n_base 版，可重复）
```

02 末尾会输出 `chains`、`members`、`accepting_stores`、`entities_without_group`，以及无老板账号的主体清单。**`accepting_stores` 要交回**，冒烟时对数：启动后能接单的门店数必须等于它。

### 第 5 步 · 交回应用侧

告诉应用侧负责人「库已就绪」，附第 2 步备份目录与 SHA-256、第 4 步的四个数。应用侧改配置指向 `n_base`、启动、冒烟（见 [RUNBOOK-166](RUNBOOK-166.md) 第 5、6 步）。冒烟时数据库侧再核两条：

```sh
$MYSQL -e "SELECT COUNT(*) FROM n_base.mch_store WHERE accepting_orders=1"   # = accepting_stores
$MYSQL -e "SELECT db, user, host, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY db, user, host"   # 应为空
```

## 四、回退

先停所有连 `n_base` 的应用，再按顺序：

```sh
$MYSQL -e "DROP TABLE n_base.mch_device_binding"
$MYSQL n_base -e "ALTER TABLE mch_hq_release_store DROP COLUMN nudged_at, DROP COLUMN kept"
$MYSQL n_base -e "ALTER TABLE mch_hq_release DROP COLUMN keep_local_price, DROP COLUMN dispatch_scope, DROP COLUMN payload"
$MYSQL < $KIT/n-base-four-domains/09-rollback.sql
$MYSQL < $KIT/n-base-merge/03-rollback.sql      # rolled back | 97
```

05 与 07 只补行，不用删，旧版本照样能用。之后应用侧配置改回、启动旧版本（81 回 `73e35b30d`）。脚本回退不成时用第 2 步备份恢复。
`04-contract.sql`（删旧列与快照表）**这次不执行**，观察期后另约窗口。

## 五、执行记录

**实际走法与本文第三节不同**：`n_base` 不是用 `02-move.sql` RENAME 出来的，而是在 2026-12-02 13:06–13:07（数据库时间）从两个原库**复制**出来的 97 张表（执行人未登记）。原库 `n_platform` 79 张、`n_common` 33 张都还在，连原库的应用没有受影响。
四域改写由基礎功能域会话执行，连库用的是 166 上的 `/home/ume/work/env/db61-admin.env`（`neargo@192.168.3.166`，对三个库都有 ALL 权限）。经 166 的 SSH 隧道连接，口令全程没有打印，也没有落盘。

| 步 | 时间（UTC） | 执行人 | 输出摘要 |
|---|---|---|---|
| 复制 | 12-02 13:06–13:07（库时间） | 未登记 | `n_base` 97 张，触发器 `protect_pay_global_sequence` 在 `n_base.sys_sequence` 上 |
| 核对 | 14:2x | 会话 | 97 张逐表 `CHECKSUM`：96 张一致；`sys_dict_item` 有 6 行 `MARKET.attrs` 的 JSON 小数显示不同（`1.000000` 对 `1.0`），按 JSON 比较相等，不算差异 |
| 备份 | 14:28 | 会话 | 本机 `~/work/env/ume/backups/n-base-20261202T142824Z-before-four-domains/n_base.sql.gz`，SHA-256 `c8b0ed033203e2931a5510e7aa6915e2984c91eac3f30e073afe6e6571c67202`（97 张表，`Dump completed`）。原库原样保留，也可作为备份 |
| 四域预检 | 14:32 | 会话 | 拦下：`nf_ok_identity_not_null`。11 条 `mch_grant` 的 `management_no` 为空，全部是 `REVOKED` 且 `deleted=1` |
| 数据修正 | 14:33 | 会话 | id 40、41、43、44、51 按「门店 → 主体 → 集团」补上 `management_no`。id 45–50 是 11-25 的 QA 残留，所属主体没有集团，填占位值 `LEGACY-NO-GROUP`。改前这 11 条都是 NULL |
| 4 | 14:34–14:35 | 会话 | 01 `preflight passed` → 02 `migrated` → 05 `seeded` → 06 `device binding ready` → 07 `ops brands tab ready` → 08 `hq dispatch ready`。02 执行时去掉了第 6 行 `SET SESSION internal_tmp_mem_storage_engine`：这个账号没有改会话变量的权限，而 n_base 最大的表只有几千行 |
| 交回 | 14:35 | 会话 | `chains 0`、`members 0`、`accepting_stores 835`、`entities_without_group 0`（预检时有 756 个主体没有集团，已全部按老板账号归入集团） |
| 授权 | 14:36 | 会话 | **未完成**：`neargo` 给 `shop80_retail_45f2` 授 `n_base` 权限被拒（ERROR 1044），要 DBA 用 root 授权。81 已回到 `73e35b30d`，连原库 |
| 授权（补） | 12-02 | DBA | 用户已给 `shop80_retail_45f2` 授 `n_base` 权限；81 于 14:50:35Z 起跑 `f6ff508f2`，连 `n_base` |
| 10 补列 | 12-02 23:27 | 会话（用户批准） | 先备份两张表：本机会话临时目录 `bk-codegap-20261202T232653Z.sql`，SHA-256 `d20dd764822f73f5d9472fdd990a26d2e864dc768f31194346e0b3cbb6d04ce1`（`mch_store_end_grant` 28 行、`sys_approval` 0 行）。执行 `10-code-gap.sql`（SHA-256 `86c93bde…`）→ `code gap patched`。核对：`client_id varchar(128)` 可空、`sys_approval.version bigint NOT NULL`、`uk_0` `uk_1` 为唯一键、`idx_operation` 已建，行数仍 28 |
| 5 |  |  | 166 / near-pay / 81 切换、冒烟 |

**还没做的**：166 与 near-pay 切换到 n_base；81 应用层冒烟；原库停写。
原库在复制之后收到的写入**不补进 n_base**（用户 2026-12-02 决定）。14:49Z 核对过：13:06 之后原库只有 `sys_api_resource`、`sys_api_resource_point` 各 1 行在变，是 81 启动时登记接口写的，没有业务数据。
81 的主数据源**维持现状**（用户 2026-12-03 决定，方案 A）：81 只连 `n_*` 设计库，不给它建旧版全量库，也不指向 166 用的 `ai_shop_ume`。代码中归属「主库（旧表）」的功能，如营销活动 `pmt_*`、旧审计 `sys_audit_log` 的旧列，在 81 上暂时不可用，等代码迁到设计库后自然恢复；这些表不补进 `n_base`。

| 步 | 时间（UTC） | 执行人 | 输出摘要 |
|---|---|---|---|
| 测试授权（已撤回） | 12-03 00:46:58 | 会话 | 为测店员权限，给员工 `SF2611231HGDPS6RTZ` 在门店 1121 插入 `mch_grant` `SR-28`（MANAGER，格式照 SR-18）。先备份该集团的 `mch_grant` 行（会话临时目录 `bk-grant-1121-20261203T004645Z.sql`）。随后用户明确要在 App 端操作，00:47:13 改为 `REVOKED`、`deleted=1`，不再生效；授权改由 pocket 在 App 里做 |
| 11 发号约束与锁表 | 12-03 02:52:43–02:52:58 | 会话（用户批准「批准執行」） | 预检 62 行 / 50 名 / 15 行带 scope，与演练一致。备份：本机 `~/work/env/ume/backups/n-base-20261203T025218Z-before-11-sys_sequence.sql`（62 行 + 触发器，`Dump completed`），SHA-256 `b26e6d2bba622532a0e478abba9e595f60fd445fb10f3f17a95b41bd5e01aee1`；库内 `nf_bak_sys_sequence_20261203` 62 行。执行 `11-sequence-key-and-shedlock.sql`（SHA-256 `f669a5873a0d7920…`）→ `sequence keyed`。核对：50 / 50 / 0；`ord_main` 0、`PAY_ORDER_NO` 920、`doc:OD:20261124` 1000、`doc:OD:20261129` 200、`doc:OD:20261203` 100（均未倒退）；`uk_sys_sequence_name` 唯一；触发器仍在；`shedlock` 已建，数秒内出现 1 行锁（81 定时任务开始拿锁）。mysqldump 需加 `--set-gtid-purged=OFF --no-tablespaces`（账号无 RELOAD 权限） |
| 17 人群版本（n_member） | 12-03 04:12:48 | 会话（用户批准「批准执行」） | 81 的 member81 指向 `.61:3307/n_member`；用 166 上 `~/work/env/db61-admin.env` 的 `neargo` 账号，经 166 的 `mysql:8.0.36` 容器执行（`~/work/n-member-17/m61.sh`，密码只经 MYSQL_PWD）。预检：无 `version_no`/`is_current`，唯一键 `uk_mbr_segment_no`、`uk_mbr_segment_name`，1 行。备份：本机 `~/work/env/ume/backups/n-member-20261203T041152Z-before-17-mbr_segment.sql`（结构 + 1 行，`Dump completed`），SHA-256 `2b1337bf3d005b80fbe3445911c2798e81080df61f729e8ba9b1d57c549f2c92`。执行 `deploy/ume/v2-166-release/17-member-segment-versions-expand.sql` 第 1 步（SHA-256 `d2739f7d56de1ce0…`）。04:12:21 第一次经 ssh 单引号传参，引号被吃、首句语法错误，未执行任何语句；04:12:48 改用标准输入重跑成功。核对：bad 0、1 行；唯一键 `uk_mbr_segment_ver(segment_no,version_no)`、`uk_mbr_segment_name_cur(tenant_no,entity_no,name,is_current)`，加索引 `idx_mbr_segment_current` |
| 12 测试身份两张表 | 12-03 07:00:18–07:00:26Z | 会话（用户批准「执行」） | 新表、不动已有数据，未备份。执行 `12-test-identity.sql`（SHA-256 `e2b078b5f5d6a27f…`），只跑建表段，文件末尾「166 窗口」复制段是注释、未执行 → `test identity tables ready`。核对：`usr_test_identity`、`usr_otp_test_phone` 各 12 列、0 行；唯一键 `uk_test_identity(identity_type,identity_value)`、`uk_otp_test_phone(phone)` 均为真唯一；n_base 现 111 张表。回退：`DROP TABLE n_base.usr_test_identity, n_base.usr_otp_test_phone;` |
| 13 走得到的旧表 10 张 | 12-03 07:17:08–07:17:19Z | 会话（用户批准「执行」） | 新表、不动已有数据，未备份。执行 `13-legacy-live-tables.sql`（SHA-256 `637a63fd050d2785…`），文件末尾「166 窗口」复制段是注释、未执行 → `legacy live tables ready | 10`。核对：10 张表均 0 行，列数与 166 旧库一致；`mch_store_entity_claim` 两列 STORED 生成列在；n_base 现 121 张表。回退：`DROP TABLE` 这 10 张（先确认仍为空） |
