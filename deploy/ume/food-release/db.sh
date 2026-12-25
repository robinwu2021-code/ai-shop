#!/bin/bash
# 餐饮上线：.61 上的库脚本。用法：bash db.sh <list|check|backup|apply 名字|verify|rollback 名字|counts|outbox|outbox-archive 条数 批准人|late|media 应用帐号>
# 同目录要有 sql/（bash pack.sh 从仓库原文件拷来，不另抄）。连库命令可用 M、D 覆盖（本机演练用），默认走容器 mysql9 的 root。
# 一次一份，遇错即停；要照 list 的顺序，前一份没做不能做后一份。check、verify、counts、outbox、late、media 只读。说明见 README.md。
set -euo pipefail
cd "$(dirname "$0")"
DOCKER="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@"; fi < /dev/null; }
one() { local got; got=$(echo "$2" | my); [ "$got" = "$3" ] || { echo "核对不过：$1（应为 $3，得到 ${got:0:200}）"; exit 2; }; echo "ok $1"; }
tab() { echo "select count(*) from information_schema.tables where table_schema='$1' and table_name='$2'"; }
col() { echo "select count(*) from information_schema.columns where table_schema='$1' and table_name='$2' and column_name='$3'"; }
# 名字与先后；行业库 → 交易库 → 主库
STEPS="01 05 07 08 09 10 11 13 15 03 53 55 V8"
db() { case $1 in 03|53|55) echo n_trade_full;; V8) echo n_base;; *) echo n_industry;; esac; }
# 做过是 1，没做是 0
probe() { case $1 in
  01) tab n_industry fnb_order_batch;; 05) col n_industry fnb_table_occupancy source_kind;; 07) tab n_industry fnb_order_exception;;
  08) col n_industry fnb_order_batch stock_status;; 09) tab n_industry fnb_recipe_adjustment;; 10) tab n_industry fnb_close_adjustment;;
  11) col n_industry fnb_queue_ticket call_count;; 13) tab n_industry fnb_line_gift;; 15) tab n_industry fnb_reservation_preorder;;
  03) tab n_trade_full fnb_return_action;; 55) col n_trade_full ord_pricing_definition revision_no;;
  53) echo "select count(*) from information_schema.check_constraints where constraint_schema='n_trade_full' and constraint_name='ck_counter_intent_party' and check_clause like '%FOOD%'";;
  V8) echo "select count(*)=3 from n_base.mch_role_template where template_code in ('FNB_WAITER','FNB_CASHIER','FNB_MANAGER') and published_rev=1";;
  *) echo "没有这份：$1（只有 $STEPS）" >&2; exit 1;; esac; }
TOUCHED_n_industry="fnb_table_occupancy fnb_queue_ticket"
TOUCHED_n_trade_full="ord_create_intent ord_pricing_definition"
TOUCHED_n_base="mch_role mch_role_change_log mch_role_local mch_role_point mch_role_template mch_role_template_point mch_role_template_rev mch_role_template_scope"
counts() { local d t s="" v; for d in n_industry n_trade_full n_base; do v="TOUCHED_$d"; for t in ${!v}; do s="$s union all select '$d.$t',count(*) from $d.$t"; done; done; echo "${s# union all }" | my; }
idle() { one 主库可写 "select @@global.read_only" 0; one 没有5秒以上的事务 "select count(*) from information_schema.innodb_trx where trx_started<now()-interval 5 second" 0; }
memory() { [ -n "${M:-}" ] || { local m; m=$($DOCKER stats --no-stream --format '{{.MemUsage}}' mysql9 | awk '{v=$1; if (v ~ /GiB/) printf "%d", v*1024; else printf "%d", v}'); echo "内存 ${m}MB"; [ "$m" -lt 1700 ] || { echo '数据库内存太高，等它降下来'; exit 3; }; }; }
run() { { echo 'SET NAMES utf8mb4; SET SESSION lock_wait_timeout=5;'; cat "$2"; } | my "$1"; }
MEDIA_COLS="'id','asset_key','entity_no','store_no','biz_type','bytes','width','height','content_type','storage_provider_code','storage_location_ref','status','last_referenced_at','last_ref_desc','marked_at','uploaded_by','purge_batch_no','purged_at','created_at','created_by','updated_at','updated_by'"
BLOCKING="from n_base.sys_outbox where source_system is null and status in ('PENDING','FAILED')"
# 旧格式的待发行：有一行，后端下次启动就起不来（../outbox-legacy-rows）
outbox() { my -t --column-names n_base < sql/outbox-check.sql; one 没有挡启动的旧格式行 "select count(*) $BLOCKING" 0; }
case "${1:-}" in
list) for n in $STEPS; do echo "$n $(db $n) $([ "$(probe $n | my)" = 1 ] && echo 做过 || echo 没做)"; done ;;
counts) counts ;;
check)
  sha256sum -c sql/SHA256SUMS >/dev/null && echo "ok 脚本校验值"; idle; memory
  one 每张表独立文件 "select @@innodb_file_per_table" 1
  one 限量小数列V20已执行 "$(col n_trade_full prd_stock_lock claim_qty)" 1
  one 美业V12已执行 "$(col n_industry bty_service_aftersale redo_appointment_no)" 1
  one 交易库V21已执行 "$(col n_trade_full ord_price_quote_allocation benefit_name)" 1
  for n in $STEPS; do one "$n 没执行过" "$(probe $n)" 0; done
  one 角色编码没被占用 "select count(*) from n_base.mch_role_template where template_code like 'FNB\\_%'" 0
  one 计价定义是空表 "select count(*) from n_trade_full.ord_pricing_definition" 0
  counts ;;
backup)
  umask 077; [ ! -f BACKUP_OK ] || { echo '已经备份过'; exit 4; }; memory
  for d in n_industry n_trade_full n_base; do v="TOUCHED_$d"
    dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --triggers --default-character-set=utf8mb4 $d ${!v} > "$d.sql"
    tail -1 "$d.sql" | grep -q 'Dump completed' || { echo "$d 备份不完整"; exit 3; }
    echo "$d 备份 $(grep -c '^CREATE TABLE' "$d.sql") 张表"; done
  sha256sum n_*.sql > BACKUP.sha256; counts | tee rows-before.txt; touch BACKUP_OK ;;
apply)
  n="${2:-}"; [ -f BACKUP_OK ] || { echo '没有备份'; exit 4; }; probe "$n" >/dev/null; idle
  for p in $STEPS; do [ "$p" != "$n" ] || break; one "前一份 $p 已执行" "$(probe $p)" 1; done
  one "$n 没执行过" "$(probe "$n")" 0; sha256sum -c sql/SHA256SUMS >/dev/null
  start=$(date +%s); run "$(db "$n")" "sql/$n.sql" > "out-$n.txt" 2>&1 || { cat "out-$n.txt"; echo "停在 $n"; exit 5; }
  one "$n 执行完" "$(probe "$n")" 1; echo "$(date -u +%FT%TZ) $(db "$n") $n $(( $(date +%s)-start ))秒" | tee -a APPLIED ;;
outbox) sha256sum -c sql/SHA256SUMS >/dev/null; outbox ;;
outbox-archive) # 只归档打印控制事件；停了旧包再做，条数以停后那次为准
  n="${2:-}"; who="${3:-}"; [[ "$n" =~ ^[1-9][0-9]*$ && -n "$who" && "$who" != *[\'\\/\&]* ]] || { echo '要写条数和批准人（批准人不带引号、斜杠、&）'; exit 1; }
  sha256sum -c sql/SHA256SUMS >/dev/null; memory; umask 077; f="outbox-$(date -u +%Y%m%dT%H%M%SZ).sql"
  one 没有别的类型 "select count(*) $BLOCKING and event_type<>'ORDER_PRINT_CONTROL_CHANGED'" 0
  one "打印控制事件正好 $n 条" "select count(*) $BLOCKING" "$n"
  dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --default-character-set=utf8mb4 n_base sys_outbox sys_outbox_operation > "$f"
  tail -1 "$f" | grep -q 'Dump completed' && grep -q '^INSERT INTO `sys_outbox`' "$f" || { echo '备份不完整'; exit 3; }; echo "备份 $f"
  sed "s/^SET @approved_rows = -1;/SET @approved_rows = $n;/; s/^SET @approval = '';/SET @approval = '$who';/" sql/outbox-archive.sql | my n_base
  one 没有挡启动的旧格式行 "select count(*) $BLOCKING" 0 ;;
late) # 新包会自动退的晚到线上款，条件照 OfflinePaymentMapper.lateOnlinePayments；0 笔才往下
  w="from n_trade_full.ord_payment p where p.tenant_no='MAIN' and p.source='ONLINE' and p.purpose='PAY' and p.exception_reason='LATE' and p.pay_order_no is not null and p.deleted=0 and coalesce(json_length(p.offline_history),0)<3 and not exists (select 1 from n_trade_full.ord_payment r where r.tenant_no='MAIN' and r.corrects_record_no=p.record_no and r.purpose='REFUND' and r.deleted=0)"
  echo "select p.store_no,p.store_order_no,p.amount_minor,p.currency,p.received_at,p.note as biz_type $w order by p.id" | my -t --column-names; one 没有会被自动退的晚到线上款 "select count(*) $w" 0 ;;
media) # 新包启动时要读图片记账表，读不到就起不来
  u="${2:-}"; [[ "$u" =~ ^[A-Za-z0-9_.-]+$ ]] || { echo '要写应用帐号（.81 上 SHOP_SERVICE_DB_USER 的值）'; exit 1; }
  one 图片记账表在 "$(tab n_service file_media_asset)" 1
  one 22列齐 "select count(*) from information_schema.columns where table_schema='n_service' and table_name='file_media_asset' and column_name in ($MEDIA_COLS)" 22
  s=""; for p in Select Insert Update Delete; do s="$s,if(u.${p}_priv='Y' or exists(select 1 from mysql.db d where d.user=u.user and d.host=u.host and 'n_service' like d.db and d.${p}_priv='Y') or exists(select 1 from mysql.tables_priv t where t.user=u.user and t.host=u.host and t.db='n_service' and t.table_name='file_media_asset' and find_in_set('$p',t.table_priv)),'','$p ')"; done
  rows=$(echo "select concat('来自 ',convert(u.host using utf8mb4),' 缺：',concat(''$s)) from mysql.user u where u.user='$u'" | my)
  [ -n "$rows" ] || { echo '核对不过：没有这个帐号'; exit 2; }
  if grep -v '缺：$' <<< "$rows"; then echo "核对不过：权限不全。若权限是经角色给的，这里认不出，看 SHOW GRANTS"; exit 2; fi
  echo "ok 帐号有增删改查权限（$(wc -l <<< "$rows" | tr -d ' ') 个来源）" ;;
verify) for n in $STEPS; do one "$n" "$(probe $n)" 1; done; counts > rows-now.txt; diff rows-before.txt rows-now.txt && echo 'ok 行数与备份时一致' || echo '行数有变化：角色 5 张表因 V8 变多是正常的，其他表看是不是新业务' ;;
rollback)
  n="${2:-}"; probe "$n" >/dev/null; [ "$n" != V8 ] || { echo 'V8 没有回退脚本，见 README'; exit 1; }; idle
  after=0; for p in $STEPS; do [ "$after" = 0 ] || [ "$p" = V8 ] || one "后一份 $p 已退回" "$(probe $p)" 0; [ "$p" != "$n" ] || after=1; done
  one "$n 执行过" "$(probe "$n")" 1; sha256sum -c sql/SHA256SUMS >/dev/null
  # 01、03 的回退脚本是直接删表，有数据也会删，这里先数
  for t in $(grep -oE 'DROP TABLE (IF EXISTS )?`[^`]+`' "sql/$n-rollback.sql" | cut -d'`' -f2); do one "$t 是空表" "select count(*) from $(db "$n").$t" 0; done
  run "$(db "$n")" "sql/$n-rollback.sql"; one "$n 已退回" "$(probe "$n")" 0 ;;
*) echo "用法：$0 <list|check|backup|apply 名字|verify|rollback 名字|counts|outbox|outbox-archive 条数 批准人|late|media 应用帐号>"; exit 1 ;;
esac
