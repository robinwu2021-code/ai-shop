#!/bin/bash
# .81 换 7e271b7e8-beauty 之前，在 .61 补库脚本。用法：bash db-7e271b7e8.sh <check|backup|apply|verify>
# 与本脚本同目录要有 sql/（按 ORDER 里的名字）。连库命令用 M、D 两个变量覆盖，默认走容器 mysql9 的 root。
# 每一步都遇错即停；apply 前必须有 backup 产生的 BACKUP_OK。
set -euo pipefail
cd "$(dirname "$0")"
C="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock exec -i mysql9"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $C sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@" < /dev/null; fi; }
ORDER="n_industry:V5__service_aftersale n_industry:V6__work_order_goods n_industry:V7__service_aftersale_close
n_trade_full:V10__goods_platform_suspended n_trade_full:V11__period_rfq_topic n_trade_full:V12__stored_value_tender_comments
n_trade_full:V13__sku_barcode_per_sku n_trade_full:V14__ord_item_goods_kind_comment n_trade_full:V16__sale_restriction_keys
n_trade_full:V17__fulfillment_unit_open_index n_trade_full:V18__store_order_store_remark n_trade_full:V19__payment_exception_notice
n_member:V2__mbr_tag_auto_idle_days n_member:V3__coupon_expiry_reminder_progress n_member:V4__store_favorite_unique
n_member:V5__member_scope_merge n_member:V6__attribution_per_entity n_member:V7__invite_reward_and_store_visit
n_member:V8__platform_subsidy n_member:V9__times_card n_member:V10__member_birthday_and_auto_coupon
n_member:V11__stored_value_ledger n_member:V12__stored_value_use_intent
n_base:V781__delivery_task_actions n_base:V782__ops_order_menu_rename
n_service:66-service-notice-scenes n_service:V2__print_request_block_code_width"
one() { [ "$(my -e "$2")" = "$3" ] || { echo "核对不过：$1（得到 $(my -e "$2" | head -3)）"; exit 2; }; echo "ok $1"; }
case "${1:-}" in
check)
  for x in $ORDER; do [ -s "sql/${x#*:}.sql" ] || { echo "缺 sql/${x#*:}.sql"; exit 2; }; done
  sha256sum -c sql/SHA256SUMS >/dev/null && echo "ok 脚本校验值"
  one 主库可写 "select @@global.read_only" 0
  one 没有5秒以上事务 "select count(*) from information_schema.innodb_trx where trx_started<now()-interval 5 second" 0
  one 美业V5到V7都没执行 "select count(*) from information_schema.tables where table_schema='n_industry' and table_name='bty_service_aftersale'" 0
  one 交易库V10V18V19都没执行 "select (select count(*) from information_schema.columns where table_schema='n_trade_full' and ((table_name='prd_goods' and column_name='platform_suspended') or (table_name='ord_store_order' and column_name='store_remark')))+(select count(*) from information_schema.tables where table_schema='n_trade_full' and table_name='ord_payment_exception_notice')" 0
  one 会员库V2到V12都没执行 "select (select count(*) from information_schema.columns where table_schema='n_member' and column_name in ('auto_idle_days','expiry_reminded_days','sale_sku_no','birthday','reward_on'))+(select count(*) from information_schema.tables where table_schema='n_member' and table_name in ('pmt_platform_subsidy','sv_account','mkt_store_visit'))" 0
  one 会员没有空号或范围不符 "select count(*) from n_member.mbr_member where member_no is null or person_no is null or coalesce(scope_no,entity_no) is null or (scope_type='ENTITY' and scope_no<>entity_no) or scope_type<>'ENTITY'" 0
  one 会员号不重复 "select count(*) from (select 1 from n_member.mbr_member group by member_no having count(*)>1) t" 0
  one 同店同人不重复 "select count(*) from (select 1 from n_member.mbr_member group by tenant_no,entity_no,person_no having count(*)>1) t" 0
  one 收藏不重复 "select count(*) from (select 1 from n_member.mbr_favorite group by user_no,store_no having count(*)>1) t" 0 ;;
backup)
  umask 077; for d in n_industry n_trade_full n_member n_service n_base; do
    dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --databases $d | gzip > $d.sql.gz
    gunzip -c $d.sql.gz | tail -1 | grep -q 'Dump completed' || { echo "$d 备份不完整"; exit 3; }
    echo "$d 建表 $(gunzip -c $d.sql.gz | grep -c '^CREATE TABLE') 含数据的表 $(gunzip -c $d.sql.gz | grep -oE '^INSERT INTO `[^`]+`' | sort -u | wc -l)"
  done; sha256sum *.sql.gz > BACKUP.sha256; touch BACKUP_OK ;;
apply)
  [ -f BACKUP_OK ] && [ ! -f APPLIED ] || { echo '没有备份，或已经执行过'; exit 4; }
  for x in $ORDER; do db=${x%%:*}; f=sql/${x#*:}.sql
    { echo 'SET SESSION lock_wait_timeout=10;'; cat "$f"; } | my "$db" && echo "$(date -u +%T) ok $db ${x#*:}" || { echo "停在 $db ${x#*:}，后面的没有执行"; exit 5; }
  done; touch APPLIED ;;
verify)
  one 美业售后表含关闭原因 "select count(*) from information_schema.columns where table_schema='n_industry' and table_name='bty_service_aftersale' and column_name='close_reason'" 1
  one 工单含商品列 "select count(*) from information_schema.columns where table_schema='n_industry' and table_name='bty_work_order' and column_name='goods'" 1
  one 会员范围号必填 "select is_nullable from information_schema.columns where table_schema='n_member' and table_name='mbr_member' and column_name='scope_no'" NO
  one 服务通知场景十条 "select count(*) from n_service.notify_scene_channel where scene_code like 'SERVICE\\_%'" 10
  my -e "select 'mbr_member',count(*) from n_member.mbr_member union all select 'ord_store_order',count(*) from n_trade_full.ord_store_order union all select 'ord_payment',count(*) from n_trade_full.ord_payment union all select 'bty_work_order',count(*) from n_industry.bty_work_order" ;;
*) echo "用法：$0 <check|backup|apply|verify>"; exit 1 ;;
esac
