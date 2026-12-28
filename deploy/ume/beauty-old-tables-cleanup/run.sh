#!/bin/bash
# 美业旧表收尾，在 .61 上执行。步骤、前提与批准见 docs/technical/审查单-美业旧表收尾-2026-12-24.md。用法：
#   bash run.sh [check [orders|V9|V10|tables]]             只读；不带参数就是全部核对一遍
#   bash run.sh backup <orders|V9|V10|tables>              只读库，备份写在本目录；一次只备一份
#   bash run.sh apply  <orders|V9|V10|tables> --confirmed  改库。用户批准了这一步才加 --confirmed；断在半路就重跑同一条
#   bash run.sh verify <orders|V9|V10|tables>              只读
#   bash run.sh restore <orders|tables> --confirmed        把备份放回去；V9、V10 没有，见审查单
# 同目录要有 sql/（pack.sh 从仓库原文件拷来）。做没做过看库里的结构，不看标记文件。
# 连库命令可用 M、D 覆盖，等锁秒数可用 WAIT 覆盖（只给本机演练），默认走容器 mysql9 的 root。
set -euo pipefail; umask 077
cd "$(dirname "$0")"
DOCKER="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock"; I=n_industry; T=n_trade_full; WAIT=${WAIT:-10}
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@"; fi < /dev/null; }
sha() { if command -v sha256sum >/dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
stop() { echo "停：$*" >&2; exit 2; }
one() { local got; got=$(echo "$2" | my "$I"); [ "$got" = "$3" ] || stop "$1（应为 $3，得到 ${got:0:200}）"; echo "ok $1"; }

# 18 张：现在的代码不读不写。ord_manual_service_admission（订单详情、退款还读）、ord_create_intent（下单在用）不在里面，不能加进来。
OLD="rsv_resource rsv_schedule_rule rsv_personnel_skill rsv_resource_bucket rsv_booking rsv_booking_unit rsv_booking_segment
ord_appointment ord_appointment_item ord_appointment_revision ord_appointment_command bty_appointment_operation
ord_checkout_operation ord_checkout_quote ord_checkout_confirmation ord_checkout_line ord_checkout_payment_request
ord_manual_service_admission_action"
OLD=$(echo $OLD); IN=$(printf "'%s'," $OLD); IN=${IN%,}

common() {
  one 主库可写 "SELECT @@global.read_only" 0
  one 没有5秒以上事务 "SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_started<NOW()-INTERVAL 5 SECOND" 0
  [ -z "${M:-}" ] || { echo '（自定义客户端，未读取容器内存）'; return; }
  local m # 容器只有 2 GB，2026-12-22 并行备份撑爆重启过
  m=$($DOCKER stats --no-stream --format '{{.MemUsage}}' mysql9 | awk '{v=$1; if (v ~ /GiB/) printf "%d", v*1024; else printf "%d", v}')
  [[ $m =~ ^[0-9]+$ ]] || stop '读不到 mysql9 的内存'; [ "$m" -lt 1500 ] || stop "mysql9 已用 ${m}MB，等降到 1500MB 以下"; echo "ok 内存 ${m}MB"
}

# ---- V9、V10：逐句执行仓库原文件。每句删的第一列（或表）不在了，就是这句做过了
total() { case $1 in V9) echo 7;; V10) echo 3;; esac; }
stmt() { awk -v k="$2" '/^--/||/^[ \t]*$/||/^SET NAMES/{next} {s=s $0 "\n"} /;[ \t]*$/{n++; if(n==k) printf "%s", s; s=""}' "sql/$1.sql"; }
did() { stmt "$1" "$2" | awk -F'`' -v db=$I '
  /^DROP TABLE/ {print "SELECT COUNT(*)=0 FROM information_schema.tables WHERE table_schema=\047" db "\047 AND table_name=\047" $2 "\047"; exit}
  /^ALTER TABLE/ {t=$2} /DROP COLUMN/ {print "SELECT COUNT(*)=0 FROM information_schema.columns WHERE table_schema=\047" db "\047 AND table_name=\047" t "\047 AND column_name=\047" $2 "\047"; exit}' | my; }
progress() { local k n=0; for k in $(seq "$(total "$1")"); do [ "$(did "$1" "$k")" = 0 ] || n=$((n+1)); done; echo $n; }
files() { sha -c sql/SHA256SUMS >/dev/null || stop 'sql/ 和校验值对不上'
  local v; for v in V9 V10; do [ "$(awk '/^(ALTER|DROP) TABLE/' sql/$v.sql | wc -l | tr -d ' ')" = "$(total $v)" ] || stop "$v 的语句数不对"; done; }
rows() { echo "SELECT 'bty_appointment',COUNT(*) FROM bty_appointment UNION ALL SELECT 'bty_appointment_item',COUNT(*) FROM bty_appointment_item UNION ALL SELECT 'bty_work_order',COUNT(*) FROM bty_work_order UNION ALL SELECT 'bty_service_submission',COUNT(*) FROM bty_service_submission UNION ALL SELECT 'bty_trade_binding',COUNT(*) FROM bty_trade_binding UNION ALL SELECT 'bty_source_allocation_guard',COUNT(*) FROM bty_source_allocation_guard" | my $I; }
# V9 会丢掉的数据；nonzero 是把订金 0 元不算在内以后还剩几行
loss() { echo "SELECT 'appointment',COUNT(*) FROM bty_appointment WHERE COALESCE(contact_ref,deposit_minor,deposit_status,check_no) IS NOT NULL
UNION ALL SELECT 'appointment_nonzero',COUNT(*) FROM bty_appointment WHERE COALESCE(contact_ref,deposit_status,check_no) IS NOT NULL OR deposit_minor<>0
UNION ALL SELECT 'item',COUNT(*) FROM bty_appointment_item WHERE cutoff_at IS NOT NULL OR selection_snapshot IS NOT NULL OR sub_order_no IS NOT NULL
UNION ALL SELECT 'fence',COUNT(*) FROM bty_service_execution_fence UNION ALL SELECT 'stock_intent',COUNT(*) FROM bty_service_execution_stock_intent
UNION ALL SELECT 'observation',COUNT(*) FROM bty_source_observation" | my $I; }
gate() {
  one 行业库没有美业迁移历史表 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$I' AND table_name='bty_flyway_history'" 0
  one V8、V11、V12已执行 "SELECT CONCAT((SELECT is_nullable FROM information_schema.columns WHERE table_schema='$I' AND table_name='bty_appointment' AND column_name='start_at'),(SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$I' AND table_name='ind_guest_registration'),(SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$I' AND table_name='bty_service_aftersale' AND column_name='redo_appointment_no'))" NO11
  case $1 in
  V9)
    one 绑定里没有旧准入 "SELECT COUNT(*) FROM bty_trade_binding WHERE admission_kind<>'STORE_SALE' OR source_kind<>'STORE_ORDER'" 0
    one 占用里没有旧准入 "SELECT COUNT(*) FROM bty_source_allocation_guard WHERE admission_kind<>'STORE_SALE' OR source_kind<>'STORE_ORDER'" 0 ;;
  V10)
    [ "$(progress V9)" = 7 ] || stop "V9 还没做完（$(progress V9)/7）"; echo 'ok V9已做完'
    [ "$2" != 0 ] || { one 已收金额都补到新列 "SELECT COUNT(*) FROM bty_service_submission WHERE trade_paid_minor IS NOT NULL AND trade_paid_amount IS NULL" 0
    one 预约都是SERVICE "SELECT COUNT(*) FROM bty_appointment WHERE appointment_kind<>'SERVICE'" 0
    one 预约项目都是SERVICE "SELECT COUNT(*) FROM bty_appointment_item WHERE item_kind<>'SERVICE'" 0; } ;;
  esac
}
check_v() { files; local n; n=$(progress "$1"); echo "$1 做了 $n/$(total "$1") 句"; [ "$n" != "$(total "$1")" ] || return 0
  gate "$1" "$n"; if [ "$1$n" = V90 ]; then echo 'V9 会丢的数据：'; loss; fi; }
apply_v() { local v=$1 n k; files; n=$(progress "$v"); [ "$n" != "$(total "$v")" ] || { echo "$v 已经做完，什么都没改"; return; }
  saved "$v"; common; gate "$v" "$n"
  if [ "$v$n" = V90 ]; then loss | cmp -s - V9-loss.txt || stop '会丢的数据和备份时不一样，先看 check V9'; fi
  for k in $(seq "$(total "$v")"); do
    [ "$(did "$v" "$k")" = 0 ] || { echo "跳过第 $k 句，已做过"; continue; }
    { echo "SET NAMES utf8mb4; SET SESSION lock_wait_timeout=$WAIT;"; stmt "$v" "$k"; } | my $I || stop "$v 停在第 $k 句，前面的已生效，这一句没生效。看上面的报错，处理完重跑同一条"
    [ "$(did "$v" "$k")" = 1 ] || stop "$v 第 $k 句跑完了但结构没变"; echo "$(date -u +%TZ) $v 第 $k/$(total "$v") 句完成"
  done; verify_v "$v"; }
verify_v() { [ "$(progress "$1")" = "$(total "$1")" ] || stop "$1 做了 $(progress "$1")/$(total "$1") 句"; echo "ok $1 每一句都已生效"
  case $1 in
  V9) one 触发器已随表删 "SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema='$I' AND (trigger_name LIKE 'trg_bse%' OR trigger_name LIKE 'trg_bty_source_obs%')" 0
      one 新约束生效 "SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema='$I' AND enforced='YES' AND constraint_name IN ('ck_bty_trade_binding_admission','ck_bty_source_allocation_guard_admission')" 2
      one 注释没乱码 "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$I' AND column_name='admission_kind' AND column_comment='准入方式：STORE_SALE 零售门店订单'" 2 ;;
  V10) one 注释没乱码 "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$I' AND table_name='bty_service_submission' AND column_name='trade_paid_amount' AND column_comment LIKE '零售已收金额%不经零售订单的旧送审为空'" 1 ;;
  esac
  [ -f "$1-rows.txt" ] || return 0; if rows | diff "$1-rows.txt" -; then echo 'ok 行数与备份时一样'; else echo '行数有变化：看是不是备份之后的新业务，只应变多'; fi; }

# ---- 备份
saved() { [ -f "$1.sha256" ] || stop "没有 $1 的备份"; sha -c "$1.sha256" >/dev/null || stop "$1 的备份和校验值对不上"; }
save() { # 名字 应有的建表数 mysqldump 参数…
  local n=$1 want=$2; shift 2; [ ! -e "$n.sha256" ] || stop "已经备份过 $n；要重备，先把 $n 开头的文件移走"
  dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --triggers --default-character-set=utf8mb4 --hex-blob "$@" | gzip > "$n.sql.gz"
  gunzip -c "$n.sql.gz" | tail -1 | grep -q 'Dump completed' || stop "$n 备份不完整"
  [ "$(gunzip -c "$n.sql.gz" | awk '/^CREATE TABLE/{n++} END{print n+0}')" = "$want" ] || stop "$n 备份里的表数不是 $want"; }
backup_v() { check_v "$1"; common; [ "$(progress "$1")" = 0 ] || stop "$1 已经动过，不再备份"
  save "$1" "$(echo "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$I' AND table_type='BASE TABLE'" | my)" --databases $I
  rows > "$1-rows.txt"; [ "$1" != V9 ] || loss > V9-loss.txt; sha "$1.sql.gz" > "$1.sha256"; echo "备份好：$PWD/$1.sql.gz"; }

# ---- 交易库 18 张旧表
[ "$(echo "SELECT 1 FROM (SELECT 1) x WHERE 'rsv_resource' IN ($IN) AND 'ord_manual_service_admission_action' IN ($IN) AND 'ord_create_intent' NOT IN ($IN)" | my)" = 1 ] || stop '表名清单拼错了'
left() { echo "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$T' AND table_name IN ($IN)" | my; }
sums() { echo "CHECKSUM TABLE ${OLD// /, }" | my $T; }
# 已开单、预约不在行业库的服务单：App 里撤不了也关不了
STUCK="FROM bty_work_order w WHERE w.deleted=0 AND w.status IN ('OPEN','IN_SERVICE','FINISHED') AND w.appointment_no IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bty_appointment a WHERE a.tenant_no=w.tenant_no AND a.entity_no=w.entity_no AND a.appointment_no=w.appointment_no)"
gate_t() {
  one 不删的两张都在 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$T' AND table_name IN ('ord_manual_service_admission','ord_create_intent')" 2
  one 行业库的预约表都在 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$I' AND (table_name LIKE 'rsv\\_%' OR table_name IN ('bty_appointment','bty_appointment_item','bty_appointment_revision'))" 10
  one 没有外键指向它们 "SELECT COUNT(*) FROM information_schema.referential_constraints WHERE unique_constraint_schema='$T' AND referenced_table_name IN ($IN) AND NOT (constraint_schema='$T' AND table_name IN ($IN))" 0
  one 没有视图用到 "SELECT COUNT(*) FROM information_schema.view_table_usage WHERE table_schema='$T' AND table_name IN ($IN)" 0
  one 没有过程、触发器、事件写到 "SELECT COUNT(*) FROM (SELECT routine_schema s,routine_definition d FROM information_schema.routines UNION ALL SELECT trigger_schema,action_statement FROM information_schema.triggers WHERE NOT (event_object_schema='$T' AND event_object_table IN ($IN)) UNION ALL SELECT event_schema,event_definition FROM information_schema.events) x WHERE (s='$T' OR d LIKE '%$T%') AND s<>'sys' AND REGEXP_LIKE(d,'\\\\b(${OLD// /|})\\\\b')" 0
  local n; n=$(echo "SELECT COUNT(*) $STUCK" | my $I)
  if [ "$n" = 0 ]; then echo 'ok 没有预约留在旧表的开着的服务单'; elif [ "${KEEP_OLD_ORDERS:-}" = "$n" ]; then echo "ok 用户已定留着这 $n 张旧服务单"
  else stop "还有 $n 张开着的服务单，预约只在旧表里。先定怎么处理；用户定了留着不动，就在命令前加 KEEP_OLD_ORDERS=$n"; fi
}
check_t() { local n; n=$(left); echo "旧表还在 $n/18 张"; [ "$n" != 0 ] || return 0
  echo '正连着交易库的（应只有 .81）：'; echo "SELECT user,SUBSTRING_INDEX(host,':',1),COUNT(*) FROM information_schema.processlist WHERE db='$T' GROUP BY 1,2" | my
  echo 'MySQL 启动以来有写入的旧表（应没有）：'; echo "SELECT object_name,count_write FROM performance_schema.table_io_waits_summary_by_table WHERE object_schema='$T' AND object_name IN ($IN) AND count_write>0" | my
  [ "$n" = 18 ] || stop "只剩 $n 张，和预期不符，先查是谁删的"; echo '各表行数：'; local t q=''; for t in $OLD; do q="$q${q:+ UNION ALL }SELECT '$t',COUNT(*) FROM $t"; done; echo "$q" | my $T
  gate_t; }
backup_t() { check_t; [ "$(left)" = 18 ] || stop '旧表不全，不备份'; common; sums > tables-sums.txt; save tables 18 --skip-add-drop-table $T $OLD
  sums | cmp -s - tables-sums.txt || stop '备份时还有人在写旧表，停'; sha tables.sql.gz tables-sums.txt > tables.sha256; echo "备份好：$PWD/tables.sql.gz"; }
apply_t() { [ "$(left)" != 0 ] || { echo '18 张都已删，什么都没改'; return; }; [ "$(left)" = 18 ] || stop "只剩 $(left) 张，和预期不符"
  saved tables; common; gate_t; sums | cmp -s - tables-sums.txt || stop '旧表和备份时不一样，说明还有人在写'
  # 一条语句删 18 张：MySQL 要么全删要么一张不删
  echo "SET SESSION lock_wait_timeout=$WAIT; DROP TABLE ${OLD// /, };" | my $T || stop "没删成，还在 $(left)/18 张"; echo "$(date -u +%TZ) 已删"; verify_t; }
verify_t() { [ "$(left)" = 0 ] || stop "还在 $(left)/18 张"; echo 'ok 18 张都已删'
  one 不删的两张都在 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$T' AND table_name IN ('ord_manual_service_admission','ord_create_intent')" 2; }
restore_t() { saved tables; [ "$(left)" = 0 ] || stop "旧表还在 $(left) 张，不覆盖"; common; gunzip -c tables.sql.gz | my $T; sums | cmp - tables-sums.txt || stop '放回的和备份不一样'; echo 'ok 18 张都放回，校验值与备份时一样'; }

# ---- 预约只在旧表里的旧服务单（可选，用户定了作废才做）
list_o() { echo "SELECT w.work_order_no,w.status,DATE(w.created_at),(SELECT GROUP_CONCAT(CONCAT(t.status,'x',t.n)) FROM (SELECT entity_no,work_order_no,status,COUNT(*) n FROM bty_service_task WHERE deleted=0 GROUP BY 1,2,3) t WHERE t.entity_no=w.entity_no AND t.work_order_no=w.work_order_no),$BLOCKED $STUCK ORDER BY w.id" | my $I; }
# 能作废 = App「整单撤掉」的条件：没开工、没做、没绑付款、没有送审、没有随单商品。1 = 不能
BLOCKED="(w.status<>'OPEN' OR w.started_at IS NOT NULL OR w.scope_frozen<>0 OR COALESCE(JSON_LENGTH(w.goods),0)<>0
 OR EXISTS (SELECT 1 FROM bty_service_submission s WHERE s.tenant_no=w.tenant_no AND s.entity_no=w.entity_no AND s.work_order_no=w.work_order_no AND s.deleted=0 AND COALESCE(s.trade_state,'') NOT IN ('REJECTED','CANCELLED'))
 OR EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no=w.tenant_no AND t.entity_no=w.entity_no AND t.work_order_no=w.work_order_no AND t.deleted=0 AND t.status<>'VOIDED'
   AND (t.status<>'PENDING' OR t.started_at IS NOT NULL OR t.done_qty<>0 OR EXISTS (SELECT 1 FROM bty_trade_binding b WHERE b.tenant_no=t.tenant_no AND b.entity_no=t.entity_no AND b.task_no=t.task_no AND b.binding_revision=t.binding_revision AND b.deleted=0))))"
check_o() { echo '预约只在旧表里的服务单（单号、状态、开单日、项目、1=不能直接作废）：'; list_o; one 都能直接作废 "SELECT COUNT(*) $STUCK AND $BLOCKED" 0; }
backup_o() { check_o; common; local ids; ids=$(echo "SELECT GROUP_CONCAT(w.id ORDER BY w.id) $STUCK" | my $I); [ "$ids" != NULL ] || stop '没有这种服务单，不用做'
  local tasks; tasks=$(echo "SELECT COALESCE(GROUP_CONCAT(t.id ORDER BY t.id),0) FROM bty_service_task t JOIN bty_work_order w ON w.tenant_no=t.tenant_no AND w.entity_no=t.entity_no AND w.work_order_no=t.work_order_no WHERE w.id IN ($ids) AND t.deleted=0 AND t.status='PENDING'" | my $I)
  [ ! -e orders.sha256 ] || stop '已经备份过 orders；要重备，先把 orders 开头的文件移走'
  { dump --no-create-info --replace --skip-triggers --skip-extended-insert --complete-insert --single-transaction --set-gtid-purged=OFF --no-tablespaces --skip-dump-date --skip-add-locks --default-character-set=utf8mb4 --where="id IN ($ids)" $I bty_work_order
    dump --no-create-info --replace --skip-triggers --skip-extended-insert --complete-insert --single-transaction --set-gtid-purged=OFF --no-tablespaces --skip-dump-date --skip-add-locks --default-character-set=utf8mb4 --where="id IN ($tasks)" $I bty_service_task; } > orders.sql
  [ "$(grep -c 'Dump completed' orders.sql)" = 2 ] || stop '备份不完整'; echo "$ids $tasks" > orders-ids.txt; sha orders.sql orders-ids.txt > orders.sha256; echo "备份好：$PWD/orders.sql"; }
count() { echo "$1" | awk -F, '{print ($1=="0")?0:NF}'; }
assert() { echo "SELECT IF($1,'ok',(SELECT 1 UNION SELECT 2));"; } # 不成立就报错，连接断开、事务回滚
apply_o() { saved orders; common; local ids tasks; read -r ids tasks < orders-ids.txt
  [ "$(echo "SELECT COUNT(*) FROM bty_work_order WHERE id IN ($ids) AND status='VOIDED'" | my $I)" != "$(count "$ids")" ] || { echo '都已作废，什么都没改'; return; }
  one 名单和备份时一样 "SELECT GROUP_CONCAT(w.id ORDER BY w.id) $STUCK AND NOT $BLOCKED" "$ids"
  # 和 App 撤单写的一样：任务作废、数量记满，服务单作废并冻结范围，版本加一
  { echo 'START TRANSACTION;'; echo "SELECT id FROM bty_work_order WHERE id IN ($ids) FOR UPDATE;"
    echo "UPDATE bty_service_task SET status='VOIDED',voided_qty=qty,version=version+1,updated_by='DB_CLEANUP',updated_at=UTC_TIMESTAMP(3) WHERE id IN ($tasks) AND status='PENDING' AND started_at IS NULL AND done_qty=0;"; assert "ROW_COUNT()=$(count "$tasks")"
    echo "UPDATE bty_work_order w SET w.status='VOIDED',w.scope_frozen=1,w.version=w.version+1,w.updated_by='DB_CLEANUP',w.updated_at=UTC_TIMESTAMP(3) WHERE w.id IN ($ids) AND w.status='OPEN' AND w.scope_frozen=0 AND w.started_at IS NULL AND NOT EXISTS (SELECT 1 FROM bty_service_task t WHERE t.tenant_no=w.tenant_no AND t.entity_no=w.entity_no AND t.work_order_no=w.work_order_no AND t.deleted=0 AND t.status<>'VOIDED');"; assert "ROW_COUNT()=$(count "$ids")"
    echo 'COMMIT;'; } | my $I >/dev/null || stop '没作废，已整体回滚'; verify_o; }
verify_o() { saved orders; local ids tasks; read -r ids tasks < orders-ids.txt; one 服务单都已作废 "SELECT COUNT(*) FROM bty_work_order WHERE id IN ($ids) AND status='VOIDED' AND scope_frozen=1" "$(count "$ids")"
  one 没有预约只在旧表里的开着的服务单 "SELECT COUNT(*) $STUCK" 0; }
restore_o() { saved orders; common; local ids tasks; read -r ids tasks < orders-ids.txt; one 作废后没人再动过 "SELECT COUNT(*) FROM bty_work_order WHERE id IN ($ids) AND status='VOIDED' AND updated_by='DB_CLEANUP'" "$(count "$ids")"
  { echo 'SET NAMES utf8mb4; START TRANSACTION;'; grep '^REPLACE INTO' orders.sql; echo 'COMMIT;'; } | my $I; one 都放回 "SELECT COUNT(*) FROM bty_work_order WHERE id IN ($ids) AND status='OPEN'" "$(count "$ids")"; }

case "${2:-}" in ''|orders|V9|V10|tables) ;; *) echo "没有这一步：$2（只有 orders、V9、V10、tables）"; exit 1;; esac
case "${1:-check}" in backup|apply|verify|restore) [ -n "${2:-}" ] || { sed -n '3,9p' "$0"; exit 1; };; esac
case "${1:-check}" in apply|restore) [ "${3:-}" = --confirmed ] || { echo "$1 $2 会改正式库。用户批准这一步以后，在后面加 --confirmed"; exit 3; };; esac
# 当前批次须用名单生成的包。缺少名单时拒绝对部分退役的库使用旧流程。
case "${2:-}" in
  orders|tables)
    if [ -f current.sha256 ]; then
      sha -c current.sha256 >/dev/null || stop "执行包校验失败"
      source ./current.sh
      source ./instance.conf
      current_run "${1:-check}" "$2"
      exit
    fi
    if [ "$2" = orders ] && [ "$(left)" != 18 ]; then
      stop '旧批次不完整，请按 README 使用 current 包'
    fi
    if [ "$(left)" = 11 ]; then stop '七张已退役，请按 README 生成 current 执行包'; fi ;;
esac
case "${1:-check}:${2:-}" in
check:) for s in orders V9 V10 tables; do echo "== $s"; bash ./run.sh check $s || true; done ;;
check:orders) check_o ;; check:tables) check_t ;; check:*) check_v "$2" ;;
backup:orders) backup_o ;; backup:tables) backup_t ;; backup:*) backup_v "$2" ;;
apply:orders) apply_o ;; apply:tables) apply_t ;; apply:*) apply_v "$2" ;;
verify:orders) verify_o ;; verify:tables) verify_t ;; verify:*) verify_v "$2" ;;
restore:orders) restore_o ;; restore:tables) restore_t ;;
*) sed -n '3,9p' "$0"; exit 1 ;;
esac
