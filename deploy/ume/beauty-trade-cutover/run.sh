#!/usr/bin/env bash
# .61 门店交易库美业预约变更（TDD-美业域迁移新库 §2.6 第 4–6 项，4-11）。须用有改表权限的账号（root）执行。
#
#   run.sh check <mysql.cnf> [库名]   只看：修订表的行数与能否加唯一键、命令表在不在，以及与定稿结构的差异，不改任何东西
#   run.sh apply <mysql.cnf> [库名]   改：核对能加唯一键 → 备份修订表（连数据）→ 01 补列（还没有时）→ 02 建命令表（还没有时）
#                                     → 按期望结构核对
#
# mysql.cnf 为 MySQL [client] 格式（host、port、user、password）。库名默认 n_trade_v2。
# 备份目录 BACKUP_DIR（默认 ./backups）。MYSQL、MYSQLDUMP 可指定客户端路径。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
MODE="${1:?用法: run.sh check|apply <mysql.cnf> [库名]}"
CNF="${2:?缺 mysql.cnf}"
DB="${3:-n_trade_v2}"
MYSQL="${MYSQL:-mysql}"
MYSQLDUMP="${MYSQLDUMP:-mysqldump}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
REV=ord_appointment_revision
CMD=ord_appointment_command
TABLES="'ord_appointment','ord_appointment_item','ord_appointment_revision','ord_appointment_command','prd_service_definition','prd_fulfillment_requirement'"
q() { "$MYSQL" --defaults-extra-file="$CNF" --batch --raw --skip-column-names "$@"; }

rev_exists=$(q -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DB' AND table_name='$REV'" < /dev/null)
[ "$rev_exists" = 1 ] || { echo "!! $DB 没有 ${REV}，应先按门店交易库定稿建库，已停止" >&2; exit 1; }
added=$(q -e "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$DB' AND table_name='$REV' AND column_name IN ('change_no','based_on_revision','actor_kind','action','frozen_plan','plan_hash','reject_code','next_retry_at','applying_key')" < /dev/null)
cmd_exists=$(q -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DB' AND table_name='$CMD'" < /dev/null)
rows=$(q "$DB" -e "SELECT COUNT(*) FROM \`$REV\`" < /dev/null)
dup_preview=$(q "$DB" -e "SELECT COUNT(*) FROM (SELECT 1 FROM \`$REV\` WHERE preview_no IS NOT NULL GROUP BY tenant_no, entity_no, preview_no HAVING COUNT(*)>1) d" < /dev/null)
dup_flight=$(q "$DB" -e "SELECT COUNT(*) FROM (SELECT 1 FROM \`$REV\` WHERE status IN ('APPLYING','RELEASING') GROUP BY tenant_no, entity_no, appointment_no HAVING COUNT(*)>1) d" < /dev/null)
echo "== $DB.${REV}：$rows 行；新列已有 $added / 9；预览号重复 $dup_preview 组；同一预约多个在途 $dup_flight 组"
echo "== $DB.${CMD}：$( [ "$cmd_exists" = 1 ] && echo 已存在 || echo 不存在)"

structure() {
  {
    q -e "SELECT 'column', table_name, column_name, column_type, is_nullable, IFNULL(column_default,'<null>') FROM information_schema.columns WHERE table_schema='$DB' AND table_name IN ($TABLES)" < /dev/null
    q -e "SELECT 'unique', table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics WHERE table_schema='$DB' AND table_name IN ($TABLES) AND non_unique=0 GROUP BY table_name, index_name" < /dev/null
  } | sort
}
diff_expected() { diff <(sort "$HERE/expected-structure.tsv") <(structure) ; }

if [ "$MODE" = "check" ]; then
  echo "== 与定稿结构的差异（< 定稿要有、现场没有；> 现场有、定稿没有）"
  diff_expected && echo "  无差异"
  exit 0
fi
[ "$MODE" = "apply" ] || { echo "未知模式 $MODE" >&2; exit 2; }

case "$added" in 0|9) ;; *) echo "!! $REV 的新列只有一部分（$added / 9），现场与预期不符，已停止" >&2; exit 1 ;; esac
[ "$dup_preview" = 0 ] && [ "$dup_flight" = 0 ] || { echo "!! 现有数据加不上唯一键（见上），已停止" >&2; exit 1; }

stamp=$(date -u +%Y%m%dT%H%M%SZ)
dir="$BACKUP_DIR/beauty-trade-$stamp"; mkdir -p "$dir"
backup_tables="$REV"; [ "$cmd_exists" = 1 ] && backup_tables="$REV $CMD"
# shellcheck disable=SC2086
"$MYSQLDUMP" --defaults-extra-file="$CNF" --single-transaction --skip-lock-tables --set-gtid-purged=OFF \
  "$DB" $backup_tables > "$dir/$DB.sql" < /dev/null
grep -q "CREATE TABLE \`$REV\`" "$dir/$DB.sql" || { echo "!! 备份里没有 $REV 的建表语句，已停止" >&2; exit 1; }
if [ "$rows" != "0" ]; then
  grep -q "^INSERT INTO \`$REV\`" "$dir/$DB.sql" || { echo "!! 备份里没有 $REV 的数据行，已停止" >&2; exit 1; }
fi
echo "== 备份：${dir}（$REV $rows 行，连数据）"

if [ "$added" = 0 ]; then
  q "$DB" < "$HERE/01-alter-revision.sql"; echo "== 已执行 01-alter-revision.sql"
else
  echo "== $REV 新列已有，跳过 01"
fi
if [ "$cmd_exists" = 0 ]; then
  q "$DB" < "$HERE/02-create-command.sql"; echo "== 已执行 02-create-command.sql"
else
  echo "== $CMD 已存在，跳过 02"
fi

if diff_expected; then
  echo "== 核对通过：美业用到的 6 张交易表的列与唯一键与定稿一致"
else
  echo "!! 核对不通过，见上面的差异；可用备份恢复：$dir/$DB.sql" >&2
  exit 1
fi
