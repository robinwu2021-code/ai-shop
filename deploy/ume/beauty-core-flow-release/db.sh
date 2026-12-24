#!/bin/bash
# .81 换 9da5a6bfc-beauty：.61 上的库脚本。用法：bash db.sh <check|backup|apply 名字|copy|verify|rollback-copy>
# 同目录要有 sql/（pack.sh 从仓库原文件拷来，不另抄）。连库命令可用 M、D 覆盖（本机演练用），默认走容器 mysql9 的 root。
# 遇错即停；apply、copy 之前必须有 backup 产生的 BACKUP_OK。每份脚本只执行一次，执行过留 APPLIED-<名字>。
set -euo pipefail
cd "$(dirname "$0")"
C="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock exec -i mysql9"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@" < /dev/null; fi; }
one() { local got; got=$(echo "$2" | my); [ "$got" = "$3" ] || { echo "核对不过：$1（应为 $3，得到 ${got:0:200}）"; exit 2; }; echo "ok $1"; }
col() { echo "select count(*) from information_schema.columns where table_schema='$1' and table_name='$2' and column_name='$3'"; }
nulls() { echo "select count(*) from information_schema.columns where table_schema='n_industry' and is_nullable='YES' and ((table_name='bty_appointment' and column_name in ('entity_no','appointment_no','store_no','status','start_at','end_at')) or (table_name='rsv_booking' and column_name in ('hold_no','source_no','status')))"; }
RECEP="select count(*) from n_base.mch_role_template_point where tenant_no='MAIN' and template_code='RECEPTIONIST' and rev=1"
EXT="select count(*) from n_base.sys_function_point where point_code='mch:pay:external:refund'"
GUEST="select count(*) from information_schema.tables where table_schema='n_industry' and table_name='ind_guest_registration'"
rows() { echo "select 'bty_work_order',count(*) from n_industry.bty_work_order union all select 'bty_service_submission',count(*) from n_industry.bty_service_submission union all select 'bty_trade_binding',count(*) from n_industry.bty_trade_binding union all select 'prd_stock_lock',count(*) from n_trade_full.prd_stock_lock union all select 'ord_store_order',count(*) from n_trade_full.ord_store_order union all select 'mbr_guest_registration',count(*) from n_member.mbr_guest_registration union all select 'mch_role_template_point',count(*) from n_base.mch_role_template_point union all select 'sys_function_point',count(*) from n_base.sys_function_point" | my; }
case "${1:-}" in
check)
  sha256sum -c sql/SHA256SUMS >/dev/null && echo "ok 脚本校验值"
  one 主库可写 "select @@global.read_only" 0
  one 没有5秒以上事务 "select count(*) from information_schema.innodb_trx where trx_started<now()-interval 5 second" 0
  one V20没执行 "$(col n_trade_full prd_stock_lock claim_qty)" 0
  one V8没执行 "$(nulls)" 9
  one V11没执行 "$GUEST" 0
  one V9没执行 "$(col n_industry bty_trade_binding source_revision)" 1
  one V10没执行 "$(col n_industry bty_service_submission trade_paid_minor)" 1
  one 已收金额新旧列没有写岔 "select count(*) from n_industry.bty_service_submission where trade_paid_minor is not null and trade_paid_amount is not null and trade_paid_minor<>trade_paid_amount" 0
  one 前台接待仍是未发布草稿两项权限 "$RECEP" 2
  one 线下非现金退款功能点没登记 "$EXT" 0
  one 散客号不重复 "select count(*) from (select 1 from n_member.mbr_guest_registration group by coalesce(nullif(tenant_no,''),'MAIN'),guest_no having count(*)>1) t" 0
  one 没有搬过去会违反约束的散客 "select count(*) from n_member.mbr_guest_registration where deleted<>0 or guest_no is null or entity_no is null or store_no is null or actor_no is null or actor_kind is null or created_at is null or updated_at is null or claim_token_hash is null or char_length(claim_token_hash)<>64 or coalesce(actor_realm,'')<>'MERCHANT' or not coalesce((state='REGISTERED' and version=1 and claimed_user_no is null and claimed_at is null and claim_actor_no is null and claim_actor_kind is null) or (state='CLAIMED' and version=2 and claimed_user_no is not null and claimed_at is not null and claim_actor_no is not null and claim_actor_kind is not null and claim_actor_realm='MERCHANT'),false)" 0
  echo "V8 空值核对（每行都应为 0）："; sed -n '/^SELECT .bty_appointment. AS tbl/,/;/p' sql/V8.sql | my n_industry | tee V8-nulls.txt
  ! awk '$2!=0{x=1} END{exit !x}' V8-nulls.txt || { echo '有空值，V8 会停下'; exit 2; } ;;
backup)
  umask 077; [ ! -f BACKUP_OK ] || { echo '已经备份过'; exit 4; }
  for d in n_industry n_trade_full n_member n_base; do
    dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --triggers --default-character-set=utf8mb4 --databases $d | gzip > $d.sql.gz
    gunzip -c $d.sql.gz | tail -1 | grep -q 'Dump completed' || { echo "$d 备份不完整"; exit 3; }
    n=$(gunzip -c $d.sql.gz | { grep -oE '^INSERT INTO `[^`]+`' || true; } | sort -u | wc -l); [ "$n" -gt 0 ] || { echo "$d 没有 INSERT 行"; exit 3; }
    echo "$d 建表 $(gunzip -c $d.sql.gz | grep -c '^CREATE TABLE') 含数据的表 $n"
  done
  [ "$(gunzip -c n_member.sql.gz | grep -c '^INSERT INTO `mbr_guest_registration`')" -gt 0 ] || { echo '备份里没有散客登记的数据'; exit 3; }
  sha256sum *.sql.gz | tee BACKUP.sha256; rows | tee rows-before.txt; touch BACKUP_OK ;;
apply)
  [ -f BACKUP_OK ] || { echo '没有备份'; exit 4; }; [ ! -f "APPLIED-$2" ] || { echo "$2 已经执行过"; exit 4; }
  case "$2" in V20) db=n_trade_full;; V8|V11) db=n_industry;; base-V9|base-V786) db=n_base;; *) echo "没有这份：$2（V9、V10 这次不执行，也不在包里）"; exit 1;; esac
  { echo 'SET NAMES utf8mb4; SET SESSION lock_wait_timeout=10;'; cat "sql/$2.sql"; } | my $db > "out-$2.txt" 2>&1 || { cat "out-$2.txt"; echo "停在 $2"; exit 5; }
  touch "APPLIED-$2"; echo "$(date -u +%T) 执行完 $db $2"
  case "$2" in
    V20) one 限量占用有小数列 "$(col n_trade_full prd_stock_lock claim_qty)" 1;;
    V8) one 必填列都补齐 "$(nulls)" 0; one 已收金额都补到新列 "select count(*) from n_industry.bty_service_submission where trade_paid_minor is not null and trade_paid_amount is null" 0;;
    V11) one 散客登记表已建 "$GUEST" 1;;
    base-V9) one 前台接待八项权限 "$RECEP" 8; one 模板仍未发布 "select count(*) from n_base.mch_role_template where template_code='RECEPTIONIST' and published_rev is null and availability='CLOSED'" 1;;
    base-V786) one 线下非现金退款功能点 "$EXT" 1;; esac ;;
copy)
  [ -f APPLIED-V11 ] || { echo '先执行 V11'; exit 4; }; my < sql/02-copy.sql; echo "$(date -u +%T) 搬完"; bash ./db.sh verify-guest ;;
verify-guest)
  my < sql/03-verify.sql > guest-verify.txt; cat guest-verify.txt
  [ "$(head -2 guest-verify.txt | tr '\n' ' ')" = "0 0 " ] && echo 'ok 散客两表一致' || { echo '散客两表不一致，不要换包'; exit 6; } ;;
verify) [ -f rows-before.txt ] || { echo '没有备份时的行数'; exit 4; }; rows > rows-now.txt; diff rows-before.txt rows-now.txt && echo 'ok 行数与备份时一致' || echo '行数有变化：base-V9 应使 mch_role_template_point 加 6，base-V786 应使 sys_function_point 加 1；其余看是不是换包后的新业务' ;;
rollback-copy)
  # 退回旧包用：先停新包。把新包登记、认领的散客补回旧表，再把新包写的已收金额补回旧列
  my < sql/04-rollback-copy-back.sql
  echo 'UPDATE bty_service_submission SET trade_paid_minor=trade_paid_amount, updated_at=updated_at WHERE NOT (trade_paid_minor <=> trade_paid_amount);' | my n_industry
  bash ./db.sh verify-guest; one 旧列已补齐 "select count(*) from n_industry.bty_service_submission where not (trade_paid_minor <=> trade_paid_amount)" 0 ;;
*) echo "用法：$0 <check|backup|apply V20|V8|V11|base-V9|base-V786|copy|verify-guest|verify|rollback-copy>"; exit 1 ;;
esac
