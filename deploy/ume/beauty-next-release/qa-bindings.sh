#!/bin/bash
# 清掉挡住美业 V9 的两条测试绑定（12-17 造的 BDQA81L1217、BDQA81B1217）。用法：bash qa-bindings.sh <check|backup|clean|restore>
# 只动 n_industry.bty_trade_binding 的这两行，别的表一行不改。check 只读；clean 之前必须先 backup；restore 把这两行原样放回。
# restore 只在 V9 执行之前有用：V9 之后表里没有旧准入的列，约束也不再收这种行。连库命令可用 M、D 覆盖（本机演练用）。
set -euo pipefail
cd "$(dirname "$0")"
C="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock exec -i mysql9"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@" < /dev/null; fi; }
one() { local got; got=$(echo "$2" | my n_industry); [ "$got" = "$3" ] || { echo "核对不过：$1（应为 $3，得到 ${got:0:200}）"; exit 2; }; echo "ok $1"; }
W="tenant_no='MAIN' AND entity_no='ME261216CAB6A4231A' AND admission_kind='MANUAL_OFFLINE' AND ((id=1 AND binding_no='BDQA81L1217' AND created_by='QA81L1217') OR (id=3 AND binding_no='BDQA81B1217' AND created_by='QA81B1217'))"
F=qa-bindings-before.sql
export_rows() { dump --no-create-info --complete-insert --skip-extended-insert --skip-triggers --skip-add-locks --skip-dump-date --skip-tz-utc --single-transaction --set-gtid-purged=OFF --no-tablespaces --default-character-set=utf8mb4 --where="$W" n_industry bty_trade_binding; }
total() { echo 'SELECT COUNT(*) FROM bty_trade_binding' | my n_industry; }
case "${1:-}" in
check)
  one 两条测试绑定都在 "SELECT COUNT(*) FROM bty_trade_binding WHERE $W" 2
  one 没有别的旧准入绑定 "SELECT COUNT(*) FROM bty_trade_binding WHERE (admission_kind<>'STORE_SALE' OR source_kind<>'STORE_ORDER') AND NOT ($W)" 0
  one 占用表没有旧准入的行 "SELECT COUNT(*) FROM bty_source_allocation_guard WHERE admission_kind<>'STORE_SALE' OR source_kind<>'STORE_ORDER'" 0
  one 没有售后用到这两项任务 "SELECT COUNT(*) FROM bty_service_aftersale WHERE task_no IN ('TKQA81L1217','TKQA81B1217')" 0
  one 两项任务都已做完 "SELECT COUNT(*) FROM bty_service_task WHERE task_no IN ('TKQA81L1217','TKQA81B1217') AND status='DONE'" 2 ;;
backup)
  umask 077; [ ! -f $F ] || { echo '已经备份过'; exit 4; }
  bash ./qa-bindings.sh check; export_rows > $F.tmp
  grep -q 'Dump completed' $F.tmp && [ "$(grep -c '^INSERT INTO `bty_trade_binding`' $F.tmp)" = 2 ] || { echo '备份不完整'; exit 3; }
  mv $F.tmp $F; echo "备份好 2 行：$PWD/$F" ;;
clean)
  [ -f $F ] || { echo '没有备份'; exit 4; }; bash ./qa-bindings.sh check
  export_rows | cmp -s - $F || { echo '备份之后这两行被改过，停'; exit 3; }
  before=$(total); echo "DELETE FROM bty_trade_binding WHERE $W;" | my n_industry; after=$(total)
  [ $((before - after)) = 2 ] || echo "行数 $before → $after：同时有新业务写入，看下一行核对"
  one 两条都已删 "SELECT COUNT(*) FROM bty_trade_binding WHERE $W" 0; echo "绑定行数 $before → $after" ;;
restore)
  [ -f $F ] || { echo '没有备份'; exit 4; }
  one V9还没执行 "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='n_industry' AND table_name='bty_trade_binding' AND column_name='manual_source_hash'" 1
  one 两条现在不在 "SELECT COUNT(*) FROM bty_trade_binding WHERE $W" 0
  { echo 'SET NAMES utf8mb4; START TRANSACTION;'; grep '^INSERT INTO `bty_trade_binding`' $F; echo 'COMMIT;'; } | my n_industry
  export_rows | cmp - $F && echo 'ok 两行与备份逐字一致' ;;
*) echo "用法：$0 <check|backup|clean|restore>"; exit 1 ;;
esac
