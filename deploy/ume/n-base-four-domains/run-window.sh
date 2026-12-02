#!/usr/bin/env bash
# n_base 上线窗口 · 一键执行（在 db61 上跑）。交接：docs/handoff/n-base-window-2026-12-02/n_base上线交接.md
#
#   ./run-window.sh check                       只读：核 SHA-256、n_base 空库与字符集、合库预检 + 连接与授权名单。不停服可跑
#   GRANT_USERS="'u1'@'%' 'u2'@'10.%'" \
#   ./run-window.sh migrate --i-have-stopped-apps
#                                               窗口：停写核对 → 备份 → 授权 → 表与数据进 n_base → 四域改写（02/05/06/07/08）→ 交回四个数
#   ./run-window.sh verify                      只读：冒烟时数据库侧两条核对
#
# 连接方式（不在本文件里放任何口令）：
#   默认用本机现有的 mysqlw / mysqldumpw（MYSQLW、MYSQLDUMPW 可改路径）；
#   或设 CNF=<[client] 格式的 cnf>，改用 mysql / mysqldump --defaults-extra-file。
# 规矩：每步看到期望输出才往下走，对不上就停；不加 --force，不手改 SQL。日志在 $KIT/logs/。
set -euo pipefail

KIT="$(cd "$(dirname "$0")/.." && pwd)"          # 放置目录：$KIT/n-base-merge、$KIT/n-base-four-domains
MERGE="$KIT/n-base-merge"; FOUR="$KIT/n-base-four-domains"
MYSQLW="${MYSQLW:-$HOME/deploy/v2-166-release-91ce0a3a6/mysqlw}"
MYSQLDUMPW="${MYSQLDUMPW:-$HOME/deploy/v2-166-release-91ce0a3a6/mysqldumpw}"
INIT="--init-command=SET SESSION internal_tmp_mem_storage_engine=MEMORY"   # mysql9 容器限 2G，大查询要用内存临时表

if [[ -n "${CNF:-}" ]]; then
  sql()  { mysql --defaults-extra-file="$CNF" "$INIT" "$@"; }
  dump() { mysqldump --defaults-extra-file="$CNF" "$@"; }
else
  [[ -x "$MYSQLW" ]] || { echo "找不到 $MYSQLW；设 MYSQLW 或 CNF" >&2; exit 2; }
  sql()  { "$MYSQLW" "$INIT" "$@"; }
  dump() { "$MYSQLDUMPW" "$@"; }
fi

mkdir -p "$KIT/logs"
LOG="$KIT/logs/${1:-none}-$(date -u +%Y%m%dT%H%M%SZ).log"
exec > >(tee -a "$LOG") 2>&1
say()  { printf '\n== %s  [%s]\n' "$*" "$(date -u +%H:%M:%SZ)"; }
die()  { printf '\n!! 停：%s\n   日志：%s\n' "$*" "$LOG"; exit 1; }
q()    { sql -N -B -e "$1"; }                     # 单值查询
run()  { local f="$1" want="$2"; shift 2; local out; out="$(sql -t "$@" < "$f")" || { echo "$out"; die "$(basename "$f") 报错"; }
         echo "$out"; grep -q -- "$want" <<<"$out" || die "$(basename "$f") 没看到「$want」"; }

SUMS='d761bdd0143640f343d935cb78e603fb814ba5cbfd6ce02d7e284c1b79b23fd5  n-base-merge/01-preflight.sql
62d41e258810d6b0614cb37db1f8000dc38d55165ca53643b800acc56817abc3  n-base-merge/02-move.sql
83b42cca128c0f8c8215da7bb54a40cdf791e93653de3e51724002bfa4339869  n-base-merge/03-rollback.sql
2d989dd5498755c469a99f9c931ad718ba388063977ea87fcf8b454ca1b3d561  n-base-four-domains/01-preflight.sql
aebf5e30464382e7a147d6dc1989e65c01cc80ed6e9a96a571d6571fd44588dd  n-base-four-domains/02-migrate.sql
02f314bc4a4d51c01ad423bd16ea38b3f6e82b292e408f43a14d20c76d322259  n-base-four-domains/05-seed-biz-roles.sql
8354262aa0ce3b4f0bda7af25e7a06946eebc2dbdff348c93b3510360cbfc0cb  n-base-four-domains/06-device-binding.sql
7722fa8558057c603a1250a13bbec72fdfac109ec4f3d43705c71dcb61fb062d  n-base-four-domains/08-hq-dispatch.sql
1dc074c6d084cbb608106c67b85eb57277a2fbb1441293be50187aac3a028db9  n-base-four-domains/09-rollback.sql
52522ba09f02c5c37877c7fbf9cd720f45107a46804738e0b8d85a69756e38cd  n-base-four-domains/07-ops-brands-tab.sql'

checksums() { say "SHA-256"; printf '%s\n' "$SUMS" > "$KIT/logs/SHA256SUMS"
  (cd "$KIT" && sha256sum -c logs/SHA256SUMS) || die "SQL 文件与交接文档的 SHA-256 不一致"; }

nbase_tables() { q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_base'"; }
old_conns()    { q "SELECT COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') AND id <> CONNECTION_ID()"; }

cmd_check() {
  checksums
  say "n_base 空库与字符集"
  sql -t -e "SELECT schema_name, default_character_set_name, default_collation_name FROM information_schema.schemata WHERE schema_name='n_base'"
  [[ "$(q "SELECT CONCAT(default_character_set_name,'/',default_collation_name) FROM information_schema.schemata WHERE schema_name='n_base'")" == "utf8mb4/utf8mb4_0900_ai_ci" ]] \
    || die "n_base 不存在或字符集不是 utf8mb4/utf8mb4_0900_ai_ci（空库可 ALTER DATABASE 改）"
  [[ "$(nbase_tables)" == 0 ]] || die "n_base 不是空库：$(nbase_tables) 张表"
  say "合库预检（只读）"
  run "$MERGE/01-preflight.sql" "preflight passed"
  say "连接名单（窗口里要停的应用）"
  sql -t -e "SELECT db, user, SUBSTRING_INDEX(host, ':', 1) AS host, COUNT(*) AS conns FROM information_schema.processlist WHERE db IN ('n_platform','n_common') GROUP BY 1,2,3 ORDER BY 1,2,3"
  say "授权名单（要授 n_base 的账号）"
  sql -t -e "SELECT DISTINCT table_schema AS db, grantee FROM information_schema.schema_privileges WHERE table_schema IN ('n_platform','n_common') ORDER BY 1,2"
  say "check 完成：把本段输出整段贴回会话。日志 $LOG"
}

cmd_migrate() {
  [[ "${1:-}" == "--i-have-stopped-apps" ]] || die "窗口命令要带 --i-have-stopped-apps（先停所有连旧库的应用）"
  if [[ "$(nbase_tables)" == 0 ]]; then
    [[ -n "${GRANT_USERS:-}" ]] || die "GRANT_USERS 为空：按 check 的授权名单填，如 GRANT_USERS=\"'shop80_retail_45f2'@'%'\""
    for u in $GRANT_USERS; do [[ "$u" =~ ^\'[A-Za-z0-9_.-]+\'@\'[A-Za-z0-9_.%:-]+\'$ ]] || die "账号格式不对：$u"; done
  fi
  checksums

  say "第 1 步 停写核对"
  local c; c="$(old_conns)"
  [[ "$c" == 0 ]] || { sql -t -e "SELECT db, user, host, command, time FROM information_schema.processlist WHERE db IN ('n_platform','n_common') AND id <> CONNECTION_ID()"; die "还有 $c 个连接连着旧库"; }
  if [[ "$(nbase_tables)" == 0 ]]; then
    local leased; leased="$(q "SELECT COUNT(*) FROM n_common.sys_outbox_delivery WHERE lease_until > NOW()")"
    [[ "$leased" == 0 ]] || die "sys_outbox_delivery 还有 $leased 条租约未到期，等它到期再来"
  fi
  echo "旧库连接 0，租约 0"

  local BK
  if [[ "$(nbase_tables)" == 0 ]]; then
    say "第 2 步 备份"
    BK="/data0/mysql9/backups/n-base-$(date -u +%Y%m%dT%H%M%SZ)"; mkdir -p "$BK" 2>/dev/null || BK="$KIT/backups/$(basename "$BK")"; mkdir -p "$BK"
    dump --single-transaction --routines --triggers --events --databases n_platform n_common | gzip > "$BK/n_platform-n_common.sql.gz"
    gzip -t "$BK/n_platform-n_common.sql.gz" || die "备份 gzip 校验失败"
    (cd "$BK" && sha256sum n_platform-n_common.sql.gz | tee SHA256SUMS)
    q "SELECT table_schema, table_name, table_rows FROM information_schema.tables WHERE table_schema IN ('n_platform','n_common') ORDER BY 1,2" > "$BK/tables-before.tsv"
    echo "备份目录 $BK（$(du -h "$BK/n_platform-n_common.sql.gz" | cut -f1)）"

    say "第 3 步 授权"
    for u in $GRANT_USERS; do
      sql -e "GRANT SELECT, INSERT, UPDATE, DELETE ON n_base.* TO $u"; echo "granted $u"
    done

    say "第 3 步 表与数据进入 n_base"
    run "$MERGE/01-preflight.sql" "preflight passed"
    run "$MERGE/02-move.sql" "moved"
    [[ "$(nbase_tables)" == 97 ]] || die "n_base 应为 97 张，实际 $(nbase_tables)"
    [[ "$(q "SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema='n_base' AND trigger_name='protect_pay_global_sequence'")" == 1 ]] \
      || die "触发器 protect_pay_global_sequence 不在 n_base"
  else
    say "第 2–3 步 已完成（n_base 已有 $(nbase_tables) 张表），跳过；备份见 /data0/mysql9/backups 或 $KIT/backups"
  fi

  say "第 4 步 四域改写"
  if [[ "$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_base' AND table_name='mch_chain'")" == 0 ]]; then
    run "$FOUR/01-preflight.sql" "preflight passed"
    run "$FOUR/02-migrate.sql" "migrated"
  else
    echo "02-migrate 已执行过（mch_chain 已存在），跳过"
  fi
  run "$FOUR/05-seed-biz-roles.sql" "seeded" n_base
  run "$FOUR/06-device-binding.sql" "device binding ready"
  if [[ "$(q "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_base' AND table_name='mch_hq_release' AND column_name='payload'")" == 0 ]]; then
    run "$FOUR/08-hq-dispatch.sql" "hq dispatch ready"
  else
    echo "08-hq-dispatch 已执行过（payload 列已存在），跳过"
  fi
  run "$FOUR/07-ops-brands-tab.sql" "ops brands tab ready"

  say "交回"
  sql -t -e "SELECT (SELECT COUNT(*) FROM n_base.mch_chain) chains, (SELECT COUNT(*) FROM n_base.mch_chain_store) members,
    (SELECT COUNT(*) FROM n_base.mch_store WHERE accepting_orders = 1) accepting_stores,
    (SELECT COUNT(*) FROM n_base.mch_entity WHERE management_no IS NULL AND deleted = 0) entities_without_group,
    (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='n_base') n_base_tables"
  say "migrate 完成：库已就绪，可以切应用。把本段输出整段贴回会话。日志 $LOG"
}

cmd_verify() {
  say "冒烟 · 数据库侧"
  sql -t -e "SELECT COUNT(*) AS accepting_stores FROM n_base.mch_store WHERE accepting_orders = 1"
  sql -t -e "SELECT db, user, SUBSTRING_INDEX(host, ':', 1) AS host, COUNT(*) FROM information_schema.processlist WHERE db IN ('n_platform','n_common') AND id <> CONNECTION_ID() GROUP BY 1,2,3"
  echo "第二条应为空"
}

case "${1:-}" in
  check)   cmd_check ;;
  migrate) shift; cmd_migrate "$@" ;;
  verify)  cmd_verify ;;
  *) sed -n '2,13p' "$0"; exit 2 ;;
esac
