#!/bin/bash
# .81 下一次换包：.61 上的库脚本。用法：bash db.sh <check|backup|apply V12|apply V21|verify|rollback-check>
# 同目录要有 sql/（pack.sh 从仓库原文件拷来，不另抄）。连库命令可用 M、D 覆盖（本机演练用），默认走容器 mysql9 的 root。
# 遇错即停；apply 之前必须有 backup 产生的 BACKUP_OK。每份只执行一次，执行过留 APPLIED-<名字>。check、verify、rollback-check 只读。
set -euo pipefail
cd "$(dirname "$0")"
C="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock exec -i mysql9"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@" < /dev/null; fi; }
one() { local got; got=$(echo "$2" | my); [ "$got" = "$3" ] || { echo "核对不过：$1（应为 $3，得到 ${got:0:200}）"; exit 2; }; echo "ok $1"; }
col() { echo "select count(*) from information_schema.columns where table_schema='$1' and table_name='$2' and column_name='$3'"; }
REDO="$(col n_industry bty_service_aftersale redo_appointment_no)"
NAME="$(col n_trade_full ord_price_quote_allocation benefit_name)"
KEY="select group_concat(column_name order by seq_in_index) from information_schema.statistics where table_schema='n_industry' and table_name='bty_service_aftersale' and index_name='uk_bty_service_aftersale_redo' and non_unique=0"
rows() { echo "select 'bty_appointment',count(*) from n_industry.bty_appointment union all select 'bty_work_order',count(*) from n_industry.bty_work_order union all select 'bty_service_submission',count(*) from n_industry.bty_service_submission union all select 'bty_service_aftersale',count(*) from n_industry.bty_service_aftersale union all select 'bty_trade_binding',count(*) from n_industry.bty_trade_binding union all select 'ord_store_order',count(*) from n_trade_full.ord_store_order union all select 'ord_payment',count(*) from n_trade_full.ord_payment union all select 'ord_price_quote_allocation',count(*) from n_trade_full.ord_price_quote_allocation" | my; }
case "${1:-}" in
check)
  sha256sum -c sql/SHA256SUMS >/dev/null && echo "ok 脚本校验值"
  one 主库可写 "select @@global.read_only" 0
  one 没有5秒以上事务 "select count(*) from information_schema.innodb_trx where trx_started<now()-interval 5 second" 0
  one 上一次的V11已执行 "select count(*) from information_schema.tables where table_schema='n_industry' and table_name='ind_guest_registration'" 1
  one 上一次的V20已执行 "$(col n_trade_full prd_stock_lock claim_qty)" 1
  one V12没执行 "$REDO" 0
  one V21没执行 "$NAME" 0 ;;
backup)
  umask 077; [ ! -f BACKUP_OK ] || { echo '已经备份过'; exit 4; }
  for d in n_industry n_trade_full; do
    dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --triggers --default-character-set=utf8mb4 --databases $d | gzip > $d.sql.gz
    gunzip -c $d.sql.gz | tail -1 | grep -q 'Dump completed' || { echo "$d 备份不完整"; exit 3; }
    n=$(gunzip -c $d.sql.gz | { grep -oE '^INSERT INTO `[^`]+`' || true; } | sort -u | wc -l); [ "$n" -gt 0 ] || { echo "$d 没有 INSERT 行"; exit 3; }
    echo "$d 建表 $(gunzip -c $d.sql.gz | grep -c '^CREATE TABLE') 含数据的表 $n"
  done
  sha256sum *.sql.gz | tee BACKUP.sha256; rows | tee rows-before.txt; touch BACKUP_OK ;;
apply)
  [ -f BACKUP_OK ] || { echo '没有备份'; exit 4; }; [ ! -f "APPLIED-${2:-}" ] || { echo "$2 已经执行过"; exit 4; }
  case "${2:-}" in V12) db=n_industry;; V21) db=n_trade_full;; *) echo "没有这份：${2:-}（只有 V12、V21）"; exit 1;; esac
  sha256sum -c sql/SHA256SUMS >/dev/null
  { echo 'SET NAMES utf8mb4; SET SESSION lock_wait_timeout=10;'; cat "sql/$2.sql"; } | my $db > "out-$2.txt" 2>&1 || { cat "out-$2.txt"; echo "停在 $2"; exit 5; }
  touch "APPLIED-$2"; echo "$(date -u +%T) 执行完 $db $2"
  case "$2" in
    V12) one 补做预约号列已加 "$REDO" 1; one 唯一键已建 "$KEY" tenant_no,entity_no,redo_appointment_no;;
    V21) one 优惠名称列已加 "$NAME" 1;; esac ;;
verify)
  one 补做预约号列 "$REDO" 1; one 唯一键 "$KEY" tenant_no,entity_no,redo_appointment_no; one 优惠名称列 "$NAME" 1
  [ -f rows-before.txt ] || { echo '没有备份时的行数'; exit 4; }
  rows > rows-now.txt; diff rows-before.txt rows-now.txt && echo 'ok 行数与备份时一致' || echo '行数有变化：看是不是备份之后的新业务，只应变多' ;;
rollback-check)
  # 退回旧包之前看：旧包认不得的数据有几行，说明见 README「换包后退回」
  echo "select '还没做完的免费补做',count(*) from n_industry.bty_service_aftersale a join n_industry.bty_appointment p on p.tenant_no=a.tenant_no and p.entity_no=a.entity_no and p.appointment_no=a.redo_appointment_no where a.deleted=0 and a.status='REDO_PENDING' and p.status not in ('CANCELLED','NO_SHOW') union all select '正在收场的结账',count(*) from n_industry.bty_service_submission where deleted=0 and trade_state in ('PLACING','UNKNOWN','CANCELLING') union all select '店主绑成技师的人员',count(*) from n_base.mch_personnel p join n_base.mch_account a on a.mch_account_no=p.mch_account_no and a.entity_no=p.entity_no where p.deleted=0 and a.deleted=0 and a.is_owner=1" | my ;;
*) echo "用法：$0 <check|backup|apply V12|apply V21|verify|rollback-check>"; exit 1 ;;
esac
