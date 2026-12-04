#!/usr/bin/env bash
# .61 行业库建预约表、复制配置（TDD-美业预约收口行业库 §2.9，ADR-068 修订三）。须用有建表权限的账号执行。
#
#   run.sh check <mysql.cnf> [库名] [源库]  只看：行业库里这 10 张表在不在、几行、与定稿差在哪；源库（交易库）旧表几行
#   run.sh apply <mysql.cnf> [库名]         改：核对 10 张表全部为空 → 备份已有的（结构）→ 02 建表 → 按期望结构核对
#                                          → 共用表 ind_config_revision 缺防重两列时跑 04（§7 Q8），再核对两列与唯一键
#   run.sh copy  <mysql.cnf> [库名] [源库]  改：核对目标三张配置表为空、源表有全部列 → 03 一个事务复制 → 报行数
#
# 库名默认 n_industry，源库默认 n_trade_full。mysql.cnf 为 MySQL [client] 格式（host、port、user、password）。
# 备份目录 BACKUP_DIR（默认 ./backups）。MYSQL、MYSQLDUMP 可指定客户端。先 apply 再 copy；源库的旧表不删。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
MODE="${1:?用法: run.sh check|apply|copy <mysql.cnf> [库名] [源库]}"
CNF="${2:?缺 mysql.cnf}"
DB="${3:-n_industry}"
SRC="${4:-n_trade_full}"
MYSQL="${MYSQL:-mysql}"
MYSQLDUMP="${MYSQLDUMP:-mysqldump}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
q() { $MYSQL --defaults-extra-file="$CNF" --batch --raw --skip-column-names "$@"; }
case "$DB$SRC" in *[!A-Za-z0-9_]*) echo "!! 库名只允许字母数字下划线" >&2; exit 2 ;; esac

TABLES=$(cat "$HERE/tables.txt")
IN=$(printf "'%s'," $TABLES); IN="${IN%,}"
CONFIG="rsv_resource rsv_schedule_rule rsv_personnel_skill"

rows() { q "$1" -e "SELECT COUNT(*) FROM \`$2\`" < /dev/null; }
existing=$(q -e "SELECT table_name FROM information_schema.tables WHERE table_schema='$DB' AND table_name IN ($IN) ORDER BY table_name" < /dev/null)
echo "== $DB 里已有的预约表：$(echo "$existing" | grep -c . || true) 张"
nonempty=""
for t in $existing; do
  n=$(rows "$DB" "$t"); printf '  %-32s %s 行\n' "$t" "$n"
  [ "$n" != "0" ] && nonempty="$nonempty $t"
done

structure() {
  {
    q -e "SELECT 'column', table_name, column_name, column_type, is_nullable, IFNULL(column_default,'<null>') FROM information_schema.columns WHERE table_schema='$DB' AND table_name IN ($IN) ORDER BY table_name, ordinal_position" < /dev/null
    q -e "SELECT 'unique', table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$DB' AND table_name IN ($IN) AND non_unique=0 GROUP BY table_name, index_name ORDER BY table_name, index_name" < /dev/null
  } | sort
}
diff_expected() { diff <(sort "$HERE/expected-structure.tsv") <(structure) ; }
# 共用表的防重两列（§7 Q8）：0 = 未加，2 = 已加，其他 = 半截状态
request_cols() { q -e "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$DB' AND table_name='ind_config_revision' AND column_name IN ('request_key_hash','request_hash')" < /dev/null; }
request_key() { q -e "SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$DB' AND table_name='ind_config_revision' AND index_name='uk_ind_config_revision_request' AND non_unique=0" < /dev/null; }

if [ "$MODE" = "check" ]; then
  echo "== 源库 $SRC 的旧表行数（只读；预约与占用不搬，配置三张由 copy 复制）"
  for t in rsv_resource rsv_schedule_rule rsv_personnel_skill rsv_resource_bucket rsv_booking rsv_booking_unit rsv_booking_segment \
           ord_appointment ord_appointment_item ord_appointment_revision ord_appointment_command; do
    have=$(q -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$SRC' AND table_name='$t'" < /dev/null)
    if [ "$have" = 1 ]; then printf '  %-32s %s 行\n' "$t" "$(rows "$SRC" "$t")"; else printf '  %-32s 不存在\n' "$t"; fi
  done
  echo "== 与定稿结构的差异（< 定稿要有、现场没有；> 现场有、定稿没有）"
  diff_expected && echo "  无差异"
  echo "== ind_config_revision 防重两列：$(request_cols)/2；唯一键：$(request_key)"
  [ -n "$nonempty" ] && echo "!! 预约表有数据：${nonempty}（apply 会拒绝执行）"
  exit 0
fi

stamp=$(date -u +%Y%m%dT%H%M%SZ)
if [ "$MODE" = "apply" ]; then
  [ -n "$nonempty" ] && { echo "!! 这些预约表有数据，本脚本只重建空表，已停止：$nonempty" >&2; exit 1; }
  if [ -n "$existing" ]; then
    dir="$BACKUP_DIR/beauty-booking-industry-$stamp"; mkdir -p "$dir"
    # shellcheck disable=SC2086
    $MYSQLDUMP --defaults-extra-file="$CNF" --single-transaction --skip-lock-tables --set-gtid-purged=OFF --no-data \
      "$DB" $existing > "$dir/$DB.sql" < /dev/null
    echo "== 备份（已有的空表结构）：$dir/$DB.sql"
  fi
  q "$DB" < "$HERE/02-create-booking-tables.sql"
  echo "== 已执行 02-create-booking-tables.sql"
  if diff_expected; then
    echo "== 核对通过：$(wc -l < "$HERE/tables.txt" | tr -d ' ') 张预约表的列与唯一键与定稿一致"
  else
    echo "!! 核对不通过，见上面的差异" >&2; exit 1
  fi
  case "$(request_cols)" in
    0) q "$DB" < "$HERE/04-config-revision-request-key.sql"; echo "== 已执行 04-config-revision-request-key.sql" ;;
    2) echo "== ind_config_revision 已有防重两列，跳过 04" ;;
    *) echo "!! ind_config_revision 防重两列只有一列，需人工处理" >&2; exit 1 ;;
  esac
  [ "$(request_cols)" = 2 ] && [ "$(request_key)" = "tenant_no,entity_no,store_no,config_kind,request_key_hash" ] \
    || { echo "!! ind_config_revision 防重两列或唯一键与定稿不符" >&2; exit 1; }
  echo "== 核对通过：ind_config_revision 防重两列与唯一键就位"
  exit 0
fi

[ "$MODE" = "copy" ] || { echo "未知模式 $MODE" >&2; exit 2; }
for t in $CONFIG; do
  n=$(rows "$DB" "$t"); [ "$n" = "0" ] || { echo "!! 目标 $DB.$t 已有 $n 行，复制只做一次，已停止" >&2; exit 1; }
done
missing=$(while IFS=$'\t' read -r t c; do
  have=$(q -e "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$SRC' AND table_name='$t' AND column_name='$c'" < /dev/null)
  [ "$have" = 1 ] || echo "$t.$c"
done < "$HERE/config-columns.tsv")
[ -z "$missing" ] || { echo "!! 源库 $SRC 缺列：$missing" >&2; exit 1; }
sed "s/__SOURCE__/$SRC/g" "$HERE/03-copy-config.sql" | q "$DB"
echo "== 已复制（源 $SRC → $DB）："
for t in $CONFIG; do printf '  %-24s 源 %s 行 → 目标 %s 行\n' "$t" "$(rows "$SRC" "$t")" "$(rows "$DB" "$t")"; done
