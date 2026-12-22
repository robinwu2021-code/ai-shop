# n_base 上线窗口 · 166 + .61 执行单

代码：`v2` 构建（用户 12-03：「没有发布分支，统一用v2」）。
库：两个包按顺序 —— [`n-base-merge`](../n-base-merge/README.md)（合库）→ 本包（四域迁移）。
分工（用户 2026-12-02 定）：**.61 上的 SQL 由用户执行**，每步把输出贴回会话核对后再走下一步；166 应用的停启与配置由会话执行。

## 0 窗口前（不停服）

在 db61 上准备：

```sh
# 两个包放到 db61（任选目录，下文记作 $KIT）
KIT=/data0/mysql9/n-base-20261202
# 本机：scp -r deploy/ume/n-base-merge deploy/ume/n-base-four-domains db61:$KIT/

# DBA 账号写进 [client] 格式的 cnf（不进仓库、不进会话），下文记作 $CNF
CNF=~/.n-base-dba.cnf
# mysql9 容器限 2G：大查询会话要用内存临时表，否则会 OOM 重启
MYSQL="mysql --defaults-extra-file=$CNF --init-command=SET\ SESSION\ internal_tmp_mem_storage_engine=MEMORY"

# 只读预检，不改任何东西，提前跑一次看有没有拦
$MYSQL < $KIT/n-base-merge/01-preflight.sql
```

**贴回**：末尾应是 `preflight passed`，以及实时连接与授权名单（名单上的每个应用都要在窗口里改配置）。
四域预检要在合库之后才能跑，窗口前跑不了。

## 1 停写（会话执行）

先通知 Oscar 会话、等它回复（nearpay-prod 重启会让 ume-breakfast 502 约 40 秒），再停所有连 `n_platform` / `n_common` 的应用，含 near-pay。
**不止 166**：.61 `n_platform` 也是线上 **.80** 与 pocket 测试实例 **81**（ai-shop-v2-beauty）的主库（商品訂單域会话 2026-12-02 确认）。合库是 `RENAME`，搬完旧库名下就没有这些表 —— .80、81 要么同窗停机并换成含 n_base 的版本，要么窗口推迟到它们也能切。
**反过来**：`origin/v2` 自 `c35ee58b2` 起含 n_base 代码，从它构建的任何版本（166 / .80 / 81）都只能跑在迁移后的库上。

**用户核对**：

```sh
$MYSQL -e "SELECT db, user, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY db, user"
$MYSQL -e "SELECT COUNT(*) AS leased FROM n_common.sys_outbox_delivery WHERE lease_until > NOW()"
```

两条都应为空 / 0。

## 2 备份（用户）

```sh
BK=/data0/mysql9/backups/n-base-$(date -u +%Y%m%dT%H%M%SZ); mkdir -p $BK
mysqldump --defaults-extra-file=$CNF --single-transaction --routines --triggers --events \
  --databases n_platform n_common | gzip > $BK/n_platform-n_common.sql.gz
sha256sum $BK/n_platform-n_common.sql.gz | tee $BK/SHA256SUMS
gzip -t $BK/n_platform-n_common.sql.gz && echo backup-ok
```

**贴回**：`backup-ok` 与 SHA-256。

## 3 合库（用户）

```sh
$MYSQL -e "CREATE DATABASE n_base DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
# 给应用账号授 n_base 的增删改查（账号名取第 0 步名单）
$MYSQL < $KIT/n-base-merge/01-preflight.sql   # preflight passed
$MYSQL < $KIT/n-base-merge/02-move.sql        # moved | 97
```

**贴回**：两条的末尾输出。任何 `Check constraint 'nb_ok_…' is violated` 都停下贴回，不要往下走。

## 4 四域迁移（用户）

```sh
$MYSQL < $KIT/n-base-four-domains/01-preflight.sql     # preflight passed
$MYSQL < $KIT/n-base-four-domains/02-migrate.sql       # migrated + 无老板账号的主体清单 + accepting_stores
$MYSQL < $KIT/n-base-four-domains/05-seed-biz-roles.sql  # seeded
$MYSQL < $KIT/n-base-four-domains/06-device-binding.sql  # device binding ready
$MYSQL < $KIT/n-base-four-domains/08-hq-dispatch.sql     # hq dispatch ready
```

**贴回**：每条的末尾输出，尤其 02 的 `accepting_stores`（冒烟时对数）。

## 5 切换与启动（会话执行）

1. 166 配置：主库 / 具名数据源 URL 改 `n_base`；`platform` 与 `common` 绑同一数据源；~~`shop.booking.rsv-read.platform-schema=n_base`~~（v2 自 `5e40b5aee` 起预约经平台接口读主体 / 门店 / 任职，此键不再生效，可不配；`rsv-read.trade-schema` 仍按 81 配）；商城 mall / foundation 指 `n_base`；near-pay 的 `n_common` 数据源改 `n_base`。改前留旧文件副本。
   同时加这几个开关（81 已在用，12-03 起逐个验证过；不配就会按旧表名读写，n_base 上走到就报缺表）：

   | 配置键（env 写法） | 值 | 不配的后果 | 来源 |
   |---|---|---|---|
   | `shop.numbering.register-table`（`SHOP_NUMBERING_REGISTER_TABLE`） | `sys_document_number` | 建单 10500（81 #4） | `9fa2f7946` |
   | `shop.perm.role-member-table`（`SHOP_PERM_ROLE_MEMBER_TABLE`） | `sys_grant` | 运营端登录取不到角色 | `3812ffb40` |
   | `shop.audit.table-shape`（`SHOP_AUDIT_TABLE_SHAPE`） | `design` | 记审计报 `Unknown column 'staff_no'` | `25876047b` |
   | `shop.master-data.common-dictionary-enabled`（`SHOP_MASTER_DATA_COMMON_DICTIONARY_ENABLED`） | `true` | 进件行业 / 主体类型、运营端行业管理读 `sys_industry` / `sys_legal_form` 缺表 | 已有开关；运营端行业管理 `b3572cce4` |
| `shop.modules.risk.datasource` + `shop.risk.banned-word-table`（`SHOP_MODULES_RISK_DATASOURCE`、`SHOP_RISK_BANNED_WORD_TABLE`） | 服务库数据源名、`risk_banned_word` | 商品提交审核 10500（n_base 无 `sys_banned_word`） | [TDD-违禁词换到服务库](../../../docs/technical/TDD-违禁词换到服务库.md) |
| `shop.modules.logistics.datasource`（`SHOP_MODULES_LOGISTICS_DATASOURCE`） | 服务库数据源名 | 订单列表、订单详情、运单列表 10500（n_base 无 `lgs_waybill`） | [TDD-订单售后与收款商户读对库](../../../docs/technical/TDD-订单售后与收款商户读对库.md) |

   另：`12-test-identity.sql` 先建表，并执行文件末尾「166 窗口」一段把测试身份带过来；
   `13-legacy-live-tables.sql` 同理（10 张页面走得到的旧表，末尾一段带建店申请 5 行）。
2. **部署 v2 构建**（用户 12-03：「改用 v2 構建」「没有发布分支，统一用v2」）。按发布基线：干净构建、只覆盖差异、核对运行 jar 条目。
   v2 已含 n_base 的全部修复（`9fa2f7946`、`eced3e87a`、`673a5bfd5`、`3812ffb40`、`25876047b`、`b3572cce4`、`55673205d`、`c2d66ed86`）。
   v2 同时带来各域的分库：交易、行业、服务、会员各有具名数据源，166 的配置要照 81 的绑定写（81 现行见 `deploy/ume/v2-166-release/run.sh`），
   各库的补缺脚本见 [v2-166-release](../v2-166-release/README.md)，与本执行单同一个窗口、同一套备份。
   拼团 `4a003203a` 要求会员营销句柄指 `n_member`（81 为 `member81`），166 照配。
3. 运营端「品牌数据」页签由 `07-ops-brands-tab.sql` 写入（V728 的 n_base 版，`run-window.sh migrate` 已含）。

## 6 冒烟（会话执行，用户看结果）

- 运营：登录与菜单、客户管理 · 门店连锁（连锁 / 品牌页签）、门店列表 `chainNo` 筛选、停业 / 恢复。
- B 端：登录选店、`GET /biz/store/context` 带 `state` / `chain`、店长权限正常（预置角色有码）、下单。
- 能接单的门店数 = 第 4 步的 `accepting_stores`：

```sh
$MYSQL -e "SELECT COUNT(*) FROM n_base.mch_store WHERE accepting_orders=1"
$MYSQL -e "SELECT db, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY db"   # 应为空
```

- 旧路径别名仍通：pocket 现版本的 `GET /biz/store/{storeNo}/categories`、`/biz/stores/{storeNo}/context`。

## 回退

停新版本 → 用户执行：

```sh
$MYSQL -e "DROP TABLE n_base.mch_device_binding"
# 08-hq-dispatch.sql 文件头的两句 DROP COLUMN
$MYSQL < $KIT/n-base-four-domains/09-rollback.sql
$MYSQL < $KIT/n-base-merge/03-rollback.sql       # rolled back | 97
```

→ 配置改回 → 启动旧版本。实在不行用第 2 步备份恢复。

## 执行记录

（窗口里逐步填：时间、执行人、输出摘要）
