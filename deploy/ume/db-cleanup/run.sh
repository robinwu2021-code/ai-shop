#!/usr/bin/env bash
# 在 .61 上清理没用的库。用法：run.sh check | backup [已有目录] | verify <备份目录> | drop <备份目录> --confirmed
# 名单只读同目录 databases.tsv 的 action=drop。keep / hold 一律不动。
set -euo pipefail
cd "$(dirname "$0")"
W=${W:-$HOME/deploy/v2-166-release-91ce0a3a6}
q() { "$W/mysqlw" -N -B </dev/stdin; }
mapfile -t DROP < <(awk -F'\t' 'NR>1&&$2=="drop"{print $1}' databases.tsv)
IN=$(printf "'%s'," "${DROP[@]}"); IN=${IN%,}

check() {
  local bad=0 r
  # 1 实例上有、名单里没有的库：先登记再说
  r=$(comm -13 <(awk -F'\t' 'NR>1{print $1}' databases.tsv | sort) <(q <<<"SELECT schema_name FROM information_schema.schemata WHERE schema_name NOT IN('mysql','sys','information_schema','performance_schema')" | sort))
  [ -z "$r" ] || { echo "未登记的库：$r"; bad=1; }
  # 2 现在有连接
  r=$(q <<<"SELECT DISTINCT db,user,host FROM information_schema.processlist WHERE db IN($IN)")
  [ -z "$r" ] || { echo "还有连接：$r"; bad=1; }
  # 3 数据库启动以来有写入
  r=$(q <<<"SELECT object_schema,SUM(count_insert+count_update+count_delete) n FROM performance_schema.table_io_waits_summary_by_table WHERE object_schema IN($IN) GROUP BY 1 HAVING n>0")
  [ -z "$r" ] || { echo "启动后有写入：$r"; bad=1; }
  # 4 保留的库里有视图、外键指向要删的库
  r=$(q <<<"SELECT DISTINCT view_schema,view_name,table_schema FROM information_schema.view_table_usage WHERE table_schema IN($IN) AND view_schema NOT IN($IN) UNION ALL SELECT constraint_schema,constraint_name,unique_constraint_schema FROM information_schema.referential_constraints WHERE unique_constraint_schema IN($IN) AND constraint_schema NOT IN($IN)")
  [ -z "$r" ] || { echo "保留的库还引用：$r"; bad=1; }
  # 5 保留的库里有存储过程、触发器写着要删的库名
  r=$(q <<<"SELECT routine_schema,routine_name,routine_definition FROM information_schema.routines WHERE routine_schema NOT IN($IN,'sys') UNION ALL SELECT trigger_schema,trigger_name,action_statement FROM information_schema.triggers WHERE trigger_schema NOT IN($IN,'sys')" | grep -E "\b($(IFS='|'; echo "${DROP[*]}"))\b\`?\." | cut -c1-200 || true)
  [ -z "$r" ] || { echo "过程或触发器还引用：$r"; bad=1; }
  [ $bad = 0 ] && echo "check passed：${#DROP[@]} 个库可删" || return 1
}
one() { # 库 目录
  "$W/mysqldumpw" --single-transaction --set-gtid-purged=OFF --routines --triggers --events --hex-blob --databases "$1" 2>"$2/$1.err" | gzip >"$2/$1.sql.gz"
}
mem() { # mysql9 容器已用内存（MB）
  sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock stats --no-stream --format '{{.MemUsage}}' mysql9 |
    awk '{v=$1; if (v ~ /GiB/) printf "%d", v*1024; else printf "%d", v}'
}
backup() {
  # 逐个跑，不并行：容器只有 2 GB，2026-12-22 用 4 个并行备份把它撑爆重启过（见 README）。
  umask 077; local d x m; d=${1:-$HOME/backup/db-cleanup-$(date -u +%Y%m%dT%H%M%SZ)}; mkdir -p "$d"
  for x in "${DROP[@]}"; do
    # 上次已完整备好的跳过，可接着跑
    [ -s "$d/$x.sql.gz" ] && zcat "$d/$x.sql.gz" 2>/dev/null | tail -1 | grep -q '^-- Dump completed' && continue
    m=$(mem); [ "$m" -lt "${MEM_LIMIT:-1500}" ] || { echo "内存 ${m}MB，停在 $x 之前；等它降下来再接着跑"; return 1; }
    one "$x" "$d" || { echo "$x 备份失败，停止"; return 1; }
    echo "$(date -u +%TZ) $x 内存 ${m}MB"; sleep 2
  done
  rm -f "$d/FAILED"
  q <<<"SELECT table_schema,table_name,table_type FROM information_schema.tables WHERE table_schema IN($IN) ORDER BY 1,2" >"$d/tables.tsv"
  (cd "$d" && sha256sum ./*.sql.gz tables.tsv >SHA256SUMS); cp databases.tsv "$d/"; echo "$d"; verify "$d"
}
verify() {
  local d=$1 bad=0 x a b
  [ ! -e "$d/FAILED" ] || { echo "备份失败：$(cat "$d/FAILED")"; return 1; }
  (cd "$d" && sha256sum --quiet -c SHA256SUMS) || return 1
  for x in "${DROP[@]}"; do
    zcat "$d/$x.sql.gz" | tail -1 | grep -q '^-- Dump completed' || { echo "$x 备份不完整"; bad=1; }
    a=$(zcat "$d/$x.sql.gz" | grep -c '^CREATE TABLE ' || true); b=$(awk -F'\t' -v s="$x" '$1==s&&$3=="BASE TABLE"' "$d/tables.tsv" | wc -l)
    [ "$a" = "$b" ] || { echo "$x 表数不符：备份 $a，现场 $b"; bad=1; }
  done
  [ $bad = 0 ] && echo "verify passed：$d" || return 1
}
drop() {
  [ "${2:-}" = --confirmed ] || { echo "要加 --confirmed（用户已确认名单）"; return 2; }
  cmp databases.tsv "$1/databases.tsv"; verify "$1"; check
  local x; for x in "${DROP[@]}"; do echo "$(date -u +%TZ) DROP $x"; q <<<"DROP DATABASE \`$x\`"; done | tee "$1/drop.log"
  q <<<"SELECT CONCAT('剩余：',schema_name) FROM information_schema.schemata ORDER BY 1"
}
"$@"
