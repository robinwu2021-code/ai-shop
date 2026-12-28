# 仅由 run.sh 调用。处理已单独退役七张空表后的批次。
OLD="rsv_resource rsv_schedule_rule rsv_personnel_skill rsv_resource_bucket rsv_booking rsv_booking_unit rsv_booking_segment ord_appointment ord_appointment_item ord_appointment_revision ord_appointment_command"
IN=$(printf "'%s'," $OLD); IN=${IN%,}
industry_tables="bty_work_order bty_service_task bty_service_submission bty_reception_operation"
require_pack() {
  one 目标实例 "SELECT @@server_uuid='$INSTANCE' AND @@port=$PORT AND @@foreign_key_checks=1" 1
}
fingerprint() {
  { if [ "$1" = orders ]; then cat current/industry.sql; fi; cat current/trade.sql; } | my
}
snapshot() {
  local step=$1 dir=$1-backup
  common
  mkdir -m 700 "$dir"
  fingerprint "$step" > "$dir/before.tsv"
  local opts=(--single-transaction --quick --skip-add-drop-table --set-gtid-purged=OFF --no-tablespaces --skip-triggers --hex-blob --default-character-set=utf8mb4)
  if [ "$step" = orders ]; then
    dump "${opts[@]}" --where="$(cat current/where.txt)" "$I" $industry_tables > "$dir/industry.sql"
    grep -q 'Dump completed' "$dir/industry.sql"
    [ "$(grep -c '^CREATE TABLE' "$dir/industry.sql")" = 4 ] || stop '工单备份不全'
  fi
  dump "${opts[@]}" "$T" $OLD > "$dir/trade.sql"
  grep -q 'Dump completed' "$dir/trade.sql"
  [ "$(grep -c '^CREATE TABLE' "$dir/trade.sql")" = 11 ] || stop '旧表备份不全'
  fingerprint "$step" | cmp - "$dir/before.tsv" || stop '备份期间数据发生变化'
  sha "$dir/"* > "$step.sha256"
  saved "$step"
  echo "备份好：$dir"
}
# 把备份指纹转为同一事务或表锁内的断言，禁止两次比较之间插入数据。
compare_sql() {
  local step=$1
  { if [ "$step" = orders ]; then cat current/industry.sql; fi; cat current/trade.sql; } |
  awk 'NR==FNR { name[NR]=$1; n[NR]=$2; hash[NR]=$3; total=NR; next }
    /^SET / { print; next }
    /^SELECT / {
      ++i
      if(length(hash[i])!=64 || hash[i] !~ /^[a-f0-9]+$/ || !index($0,name[i])) exit 1
      sub(/;$/, " INTO @tbl,@n,@digest;"); print
      printf "SELECT IF(@n=%d AND @digest=\047%s\047,1,(SELECT 1 UNION SELECT 2));\n",n[i],hash[i]
    }
    END { if(i!=total || i==0) exit 1 }' "$step-backup/before.tsv" -
}
current_gate() {
  [ "$(left)" = 11 ] || stop '旧表清单不符'
  one 七张旧空表已退役 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$T' AND table_name IN ('ord_checkout_operation','ord_checkout_quote','ord_checkout_payment_request','ord_checkout_confirmation','ord_checkout_line','ord_manual_service_admission_action','bty_appointment_operation')" 0
  one 没有自定义触发器 "SELECT COUNT(*) FROM information_schema.triggers WHERE (event_object_schema='$T' AND event_object_table IN ($IN)) OR (event_object_schema='$I' AND event_object_table IN ('bty_service_task','bty_work_order','bty_service_submission','bty_reception_operation'))" 0
  one 全部支持事务 "SELECT COUNT(*) FROM information_schema.tables WHERE engine='InnoDB' AND ((table_schema='$T' AND table_name IN ($IN)) OR (table_schema='$I' AND table_name IN ('bty_service_task','bty_work_order','bty_service_submission','bty_reception_operation')))" 15
}
table_gate() {
  unset KEEP_OLD_ORDERS
  gate_t
  my < current/verify.sql >/dev/null
  my < current/dependencies.sql >/dev/null
}
current_run() {
  local action=$1 step=$2 guards locks
  require_pack
  if [ "$step" = tables ] && [ "$action" = verify ]; then
    [ "$(left)" = 0 ] || stop '旧表仍在'
    one 主表保留 "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$T' AND table_name IN ('ord_manual_service_admission','ord_create_intent')" 2
    return
  fi
  if [ "$action" = verify ] && [ "$step" = orders ] && [ "$(left)" = 0 ]; then
    saved orders
    one 工单均已作废 "SELECT COUNT(*) FROM bty_work_order WHERE $(cat current/where.txt) AND status='VOIDED' AND scope_frozen=1" 4
    one 任务均已作废 "SELECT COUNT(*) FROM bty_service_task WHERE $(cat current/where.txt) AND status='VOIDED' AND voided_qty=qty" 4
    return
  fi
  current_gate
  case "$action:$step" in
    check:orders) my < current/check.sql >/dev/null; echo '工单预检通过' ;;
    backup:orders) my < current/check.sql >/dev/null; snapshot orders ;;
    apply:orders)
      saved orders; common
      guards=$(compare_sql orders)
      { sed '/^-- compare backup/,$d' current/apply.sql; echo "$guards"; sed '1,/^-- compare backup/d' current/apply.sql; } | my >/dev/null
      my < current/verify.sql >/dev/null; echo '工单与资源已核对' ;;
    verify:orders) my < current/verify.sql >/dev/null; echo '工单与资源已核对' ;;
    check:tables) table_gate; echo '旧表预检通过' ;;
    backup:tables) table_gate; snapshot tables ;;
    apply:tables)
      saved tables; common; table_gate
      guards=$(compare_sql tables)
      locks=$(printf '%s WRITE,' $OLD)
      { echo "SET SESSION lock_wait_timeout=5; LOCK TABLES ${locks%,};"
        echo "$guards"
        echo "DROP TABLE ${OLD// /, }; UNLOCK TABLES;"
      } | my "$T" >/dev/null
      current_run verify tables ;;
    *) stop '本批只允许校验后人工恢复，禁止覆盖新数据' ;;
  esac
}
