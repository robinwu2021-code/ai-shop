#!/bin/bash
# 会员营销库 V13–V16，在 .61 上执行，步骤见 README.md「再下一次换包」。用法：
#   bash member-db.sh <check|connections|backup V13|backup V14 old-stopped|verify>
#   bash member-db.sh <apply|resume> <V13|V14|V15|V16> [old-stopped]  V14 起要写 old-stopped：.81 的旧包已经停了
#   bash member-db.sh restore <V13|V14> lose-data-since-backup
# 同目录要有 sql/（pack.sh 从仓库原文件拷来）；sql/ 里没有的那份不能执行。连库命令可用 M、D 覆盖，库名可用 DB 覆盖（只给本机演练）。
# 做没做过看库里的结构，不看标记文件，所以断在半路也认得出来。check、connections、verify 只读。
set -euo pipefail; umask 077
cd "$(dirname "$0")"
DOCKER="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock"; DB=${DB:-n_member}
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
dump() { if [ -n "${D:-}" ]; then $D "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysqldump -uroot "$@"' _ "$@"; fi < /dev/null; }
stop() { echo "停：$*" >&2; exit 2; }
one() { local got; got=$(echo "$2" | my); [ "$got" = "$3" ] || stop "核对不过：$1（应为 $3，得到 ${got:0:200}）"; echo "ok $1"; }
STEPS=$(cd sql && ls V13.sql V14.sql V15.sql V16.sql 2>/dev/null | sed 's/\.sql//' | tr '\n' ' ') || true
total() { case $1 in V13) echo 35;; V14) echo 16;; V15) echo 39;; V16) echo 20;; esac; }   # 每份几条 ALTER
checks() { case $1 in V13) echo 35;; V15) echo 24;; V16) echo 3;; esac; }                  # 每份几条执行前核对
state() { echo "select 'c',table_name,column_name,data_type,coalesce(datetime_precision,''),is_nullable,coalesce(concat('=',column_default),'') from information_schema.columns where table_schema='$DB' union all select distinct 'i',table_name,index_name,'','','','' from information_schema.statistics where table_schema='$DB'" | my; }
# 逐句看脚本：已经生效的跳过。how=count 印「ALTER 总数 已做数」；how=rest 印还没做的原文
# V16 只补默认值，看列的默认值对不对；它的 UPDATE 可以重复跑，resume 时一律重跑
plan() { awk -F'`' -v how="$2" -v ver="$1" '
  FNR==NR { split($0,f,"\t"); if (f[1]=="c") { ty[f[2],f[3]]=f[4] f[5]; nul[f[2],f[3]]=f[6]; def[f[2],f[3]]=f[7] } next }
  /^--/ || /^[ \t]*$/ { next }
  { s=s $0 "\n" }
  /^(ALTER|UPDATE)/ { verb=substr($0,1,5); t=$2; did=-1; if (verb=="UPDAT") did=(ver!="V16" && ty[t,"updated_at"]=="datetime3") }
  ver=="V16" && /^ALTER.* MODIFY COLUMN `tenant_no`/ { did=(nul[t,"tenant_no"]=="NO" && def[t,"tenant_no"]=="=MAIN") }
  ver=="V16" && /^  ALTER COLUMN .* SET DEFAULT / { x=$3; sub(/^ SET DEFAULT /,"",x); sub(/[,;][ \t]*$/,"",x); gsub(/\047/,"",x); did=(did!=0 && def[t,$2]==("=" x)) }
  /^  (RENAME|CHANGE) COLUMN/ && did<0 { did=(((t,$4) in ty) || ty[t,$2] ~ /^datetime/) }
  /^  ADD COLUMN/ && did<0 { did=(ty[t,$2] ~ /^datetime/) }
  /^  DROP COLUMN/ && did<0 { b=$2; sub(/_ms$/,"",b); did=(!((t,$2) in ty) && ty[t,b] ~ /^datetime/) }
  /TIMESTAMPADD/ && !conv { conv=1; did=(!((t,$4) in ty) && ty[t,$2] ~ /^datetime/) }
  /MODIFY COLUMN `updated_at`/ && did<0 { did=(ty[t,"updated_at"]=="datetime3") }
  /;[ \t]*$/ { if (verb=="ALTER") { if (did<0) { print "认不出这一句：" s > "/dev/stderr"; exit 9 } n++; d+=did }
    if (how=="rest" && (verb=="" || !did)) printf "%s", s; s=""; verb=""; conv=0; did=0 }
  END { if (how=="count") print n+0, d+0 }' "$STATE" "sql/$1.sql"; }
progress() { local c; c=$(plan "$1" count); [ "${c% *}" = "$(total "$1")" ] || stop "$1 应有 $(total "$1") 条 ALTER，数到 ${c% *}"; echo "${c#* }"; }
refresh() { STATE=.state; state > $STATE; [ -s $STATE ] || stop "读不到 $DB 的结构"; }
undone() { [ "$(progress "$1")" = 0 ] || stop "$1 做过 $(progress "$1")/$(total "$1") 句，不能从头执行；没做完就用 resume"; }
done_() { [ "$(progress "$1")" = "$(total "$1")" ] || stop "$1 还没做完：$(progress "$1")/$(total "$1")"; }
# 把还没做的语句在结构上走一遍：列、索引该在的要在，不该在的不能在
rehearse() { local n; for n in $STEPS; do plan "$n" rest; done > .rest.sql; awk -F'`' '
  FNR==NR { split($0,f,"\t"); h[f[1],f[2],f[3]]=1; next }
  function need(k,x) { if (!((k,t,x) in h)) { print t "." x " 不在"; bad=1 } }
  function free(k,x) { if ((k,t,x) in h) { print t "." x " 已经有了"; bad=1 } h[k,t,x]=1 }
  /^(ALTER|UPDATE)/ { t=$2 } /^  (MODIFY|ALTER) COLUMN/ { need("c",$2) } /^ALTER.* MODIFY COLUMN/ { need("c",$4) }
  /^  (RENAME|CHANGE) COLUMN/ { need("c",$2); delete h["c",t,$2]; free("c",$4) }
  /^  ADD COLUMN/ { free("c",$2) } /^  DROP COLUMN/ { need("c",$2); delete h["c",t,$2] }
  /^  DROP KEY/ { need("i",$2); delete h["i",t,$2] } /^  ADD (UNIQUE )?KEY/ { free("i",$2) }
  END { exit bad }' "$STATE" .rest.sql || stop '结构和脚本预期的不一样，见上'; echo 'ok 要改的列和索引都对得上'; }
# MySQL 9.7 不许给被 CHECK、生成列、函数索引引用的列改名；视图、触发器、例程改名后会失效
blockers() {
  echo "select 'CHECK',t.table_name,c.constraint_name,regexp_replace(c.check_clause,'[[:space:]]+',' ') from information_schema.check_constraints c join information_schema.table_constraints t using (constraint_schema,constraint_name) where c.constraint_schema='$DB' and t.constraint_type='CHECK'
    union all select '生成列',table_name,column_name,regexp_replace(generation_expression,'[[:space:]]+',' ') from information_schema.columns where table_schema='$DB' and generation_expression<>''
    union all select '函数索引',table_name,index_name,regexp_replace(expression,'[[:space:]]+',' ') from information_schema.statistics where table_schema='$DB' and expression is not null
    union all select '视图','*',concat(table_schema,'.',table_name),regexp_replace(view_definition,'[[:space:]]+',' ') from information_schema.views where table_schema='$DB' or view_definition like '%$DB%'
    union all select '触发器','*',concat(trigger_schema,'.',trigger_name),regexp_replace(action_statement,'[[:space:]]+',' ') from information_schema.triggers where event_object_schema='$DB' or action_statement like '%$DB%'
    union all select '例程','*',concat(routine_schema,'.',routine_name),regexp_replace(coalesce(routine_definition,''),'[[:space:]]+',' ') from information_schema.routines where routine_schema='$DB' or routine_definition like '%$DB%'" | my > .refs
  awk -F'\t' 'FNR==NR { split($0,q,"`"); if ($0 ~ /^ALTER/) t=q[2]; if ($0 ~ /^  (RENAME|CHANGE) COLUMN/) { old[t,q[2]]=1; any[q[2]]=1 } next }
    { x=$4; gsub(/[^A-Za-z0-9_]+/," ",x); m=split(x,w," "); for (i=1;i<=m;i++) if ($2=="*" ? (w[i] in any) : (($2,w[i]) in old)) { print $1 " " $3 "（表 " $2 "）引用了要改名的 " w[i]; bad=1; break } }
    END { exit bad }' .rest.sql .refs || stop '先处理上面这些，再改名'; echo 'ok 没有东西挡着改名'; }
# 原文件里的「核对」逐条跑，都应当没有结果。只有 V16 第 1 条例外：它列出执行后会开始减钱的活动，给业务看，不挡
precheck() { sed -n 's/^-- 核对：//p' "sql/$1.sql" > .checks; [ "$(wc -l < .checks | tr -d ' ')" = "$(checks "$1")" ] || stop "$1 的核对语句不是 $(checks "$1") 条"
  awk '{ print "select \047#\047," NR ";"; print }' .checks | my "$DB" > .hits
  awk -F'\t' -v show="$([ "$1" != V16 ] || echo 1)" 'FNR==NR { q[FNR]=$0; next } $1=="#" { n=$2; next }
    n==show { if (!(n in s)) print "注意：下面这些进行中的活动现在没有生效，V16 执行后会开始真的减钱（活动号、主体、名称、起、止），先给业务看过："; s[n]=1; print "  " $0; next } { if (!(n in s)) print "有结果：" q[n]; s[n]=1; print "  " $0; bad=1 } END { exit bad }' .checks .hits || stop "$1 执行前的核对有结果，先处理数据"
  echo "ok $1 的 $(checks "$1") 条核对没有要先处理的"; }
gate() { local n; rehearse; blockers; for n in $STEPS; do case $n in V13) [ "$(progress V13)" = 35 ] || precheck V13;; V15) [ "$(progress V15)" != 0 ] || precheck V15;; V16) [ "$(progress V16)" = 20 ] || precheck V16;; esac; done; }
WHO="from information_schema.processlist where id<>connection_id() and user not in ('event_scheduler','system user') and (db='$DB' or user in (select user from mysql.db where '$DB' like db))"
connections() { echo "select user,substring_index(host,':',1),coalesce(db,'-'),count(*) $WHO group by 1,2,3" | my; }
stopped() { [ "${1:-}" = old-stopped ] || stop '先停掉 .81 的旧包（HOLD=1 swap.sh），再在命令最后写 old-stopped'
  local c; c=$(connections); [ -z "$c" ] || { echo "$c"; stop '还有程序能动这个库（帐号、来源、库、连接数），旧包没停干净'; }; echo 'ok 能动这个库的帐号都没有连接'; }
idle() { one 主库可写 "select @@global.read_only" 0; one 没有5秒以上的事务 "select count(*) from information_schema.innodb_trx where trx_started<now()-interval 5 second" 0; }
memory() { [ -n "${M:-}" ] || { local m; m=$($DOCKER stats --no-stream --format '{{.MemUsage}}' mysql9 | awk '{v=$1; if (v ~ /GiB/) printf "%d", v*1024; else printf "%d", v}'); echo "内存 ${m}MB"; [ "$m" -lt 1700 ] || { echo '数据库内存太高，等它降下来'; exit 3; }; }; }
snapshot() { dump --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces --triggers --routines --skip-dump-date --default-character-set=utf8mb4 "$DB"; }
save() { rm -f .part; snapshot | gzip -n > .part; gunzip -c .part | tail -1 | grep -q 'Dump completed' || { echo '备份不完整'; exit 3; }; mv .part "$1"
  echo "备份 $1：$(gunzip -c "$1" | grep -c '^CREATE TABLE') 张表，有数据的 $(gunzip -c "$1" | { grep -oE '^INSERT INTO `[^`]+`' || true; } | sort -u | wc -l | tr -d ' ') 张"; }
same_as() { [ "$(snapshot | sha256sum)" = "$(gunzip -c "$1" | sha256sum)" ]; }
# 每张表的行数，和 V14、V15 要动的每一列「按 id 逐行」的指纹：改名、换类型前后应当一模一样（时间都折成毫秒比）。
# 活动的已用预算空值按 0 算：V16 会把它补成 0
values() { local q; refresh; q=$( { cat "$STATE"; echo '#'; cat sql/V14.sql sql/V15.sql; } | awk -F'`' '
  /^#$/ { sql=1; next } !sql { split($0,f,"\t"); if (f[1]=="c") { ty[f[2],f[3]]=f[4]; if (!(f[2] in seen)) { seen[f[2]]=1; print "select \047" f[2] "\047,count(*),0 from `" f[2] "`" } } next }
  function row(t,name,e) { if (t=="pmt_activity" && name=="budget_used_amount") e="coalesce(" e ",0)"; print "select \047" t "." name "\047,count(" e "),bit_xor(crc32(concat(id,\047:\047," e "))) from `" t "`" }
  /^ALTER/ { t=$2 } /^UPDATE/ { if (ty[$2,"updated_at"]=="datetime") row($2,"updated_at","`updated_at`") }
  /^  (RENAME|CHANGE) COLUMN/ { if ($4 ~ /_ms$/) row(t,$2, ty[t,$2]=="bigint" ? "`" $2 "`" : "(timestampdiff(microsecond,\0471970-01-01\047,`" $2 "`) div 1000)"); else row(t,$4, "`" (((t,$2) in ty) ? $2 : $4) "`") }' )
  echo "$q" | sed '$!s/$/ union all/' | my "$DB" | sort; }
unchanged() { [ -f values-V14.txt ] || stop "没有 V14 执行前记下的 values-V14.txt，不在原来的目录里？"; values > .values-now; comm -3 values-V14.txt .values-now > .values-diff; [ ! -s .values-diff ] || { head -20 .values-diff; stop '数据和 V14 执行前不一样，见上'; }; echo "ok $(wc -l < values-V14.txt | tr -d ' ') 项行数与逐行指纹，和 V14 执行前一致"; }
pre() { sha256sum -c sql/SHA256SUMS >/dev/null; idle; one 会员营销库V12已执行 "select count(*) from information_schema.columns where table_schema='$DB' and table_name='ent_use_intent' and column_name='pay_amount'" 1; refresh; }
is_step() { case " $STEPS " in *" ${1:-没写} "*) ;; *) stop "这个目录里没有 ${1:-}（只有 $STEPS）";; esac; }
case "${1:-}" in
check)
  pre; memory; echo "select concat('时区 全局 ',@@global.time_zone,'，系统 ',@@system_time_zone)" | my
  for n in $STEPS; do c=$(progress "$n"); echo "$n 做了 $c/$(total "$n")"; done; gate
  echo "现在能动这个库的连接（帐号、来源、库、连接数）：旧包在跑时这里必须有它；没有，说明停机时也查不出它，先停下来问"; connections ;;
connections) connections ;;
backup)
  n=${2:-}; case $n in V13) is_step V13;; V14) is_step V14;; *) stop '只备 V13 或 V14（V15、V16 用 V14 那份）';; esac
  [ ! -f "before-$n.sql.gz" ] || { echo "$n 已经备份过"; exit 4; }
  pre; undone "$n"; if [ "$n" = V14 ]; then done_ V13; stopped "${3:-}"; fi; memory
  save "before-$n.sql.gz"; sha256sum "before-$n.sql.gz" | tee "before-$n.sha256" ;;
apply|resume)
  n=${2:-}; is_step "$n"; b=before-$n.sql.gz; case $n in V15|V16) b=before-V14.sql.gz;; esac; [ -f "$b" ] || { echo "没有备份 $b"; exit 4; }
  sha256sum -c "${b%.sql.gz}.sha256" >/dev/null; pre; case $n in V14) done_ V13;; V15) done_ V14;; V16) done_ V15;; esac
  if [ "$1" = apply ]; then undone "$n"; else c=$(progress "$n"); [ "$c" != 0 ] && [ "$c" != "$(total "$n")" ] || stop "$n 做了 $c/$(total "$n")，不用接着跑"; fi
  if [ "$n" != V13 ]; then stopped "${3:-}"; fi; memory; gate
  if [ "$1$n" = applyV14 ]; then same_as "$b" || stop '备份之后库里又有变化：旧包没停干净，或备份是旧的。确认停了以后把旧备份改名，重新 backup V14'; echo 'ok 和备份一字不差'; values > values-V14.txt; fi
  case $1$n in applyV15|applyV16) unchanged;; esac
  f=sql/$n.sql; if [ "$1" = resume ]; then f=rest-$n-$(date -u +%H%M%S).sql; plan "$n" rest > "$f"; echo "还剩 $(grep -cE '^(ALTER|UPDATE)' "$f") 句，见 $f"; fi
  start=$(date +%s); { echo 'SET NAMES utf8mb4; SET SESSION lock_wait_timeout=5; SET SESSION innodb_lock_wait_timeout=5;'; cat "$f"; } | my "$DB" > "out-$n.txt" 2>&1 || { cat "out-$n.txt"; refresh; echo "停在 $n，做了 $(progress "$n")/$(total "$n")。原因处理好以后用 resume $n 接着跑"; exit 5; }
  refresh; done_ "$n"; echo "$(date -u +%FT%TZ) $DB $n $1 做完 $(( $(date +%s)-start ))秒" | tee -a APPLIED
  if [ "$n" != V13 ]; then unchanged; fi ;;
verify)
  pre; at=; for n in $STEPS; do c=$(progress "$n"); case $c in 0) break;; "$(total "$n")") at=$n; echo "ok $n";; *) stop "$n 只做了 $c/$(total "$n")";; esac; done; [ -n "$at" ] || stop '一份都没做'
  if [ "$at" != V13 ]; then [ -z "$(sed -n 's/^-- 核对：//p' sql/V14.sql | my "$DB")" ] || stop '还有没改名的金额列'; echo 'ok 金额列都改了名'; unchanged; fi
  if [ "$at" = V16 ]; then one 活动都有租户和归属 "select count(*) from \`$DB\`.pmt_activity where tenant_no is null or owner is null" 0; fi
  echo "会员营销库已到 $at" ;;
restore)
  n=${2:-}; [ -f "before-$n.sql.gz" ] || { echo "没有备份 before-$n.sql.gz"; exit 4; }
  [ "${3:-}" = lose-data-since-backup ] || stop "恢复会丢掉这份备份之后写进 $DB 的全部会员、活动、券、储值数据（备份于 $(date -u -r "before-$n.sql.gz" +%FT%TZ)）。确认要丢，在最后写 lose-data-since-backup"
  sha256sum -c "before-$n.sha256" >/dev/null; idle; stopped old-stopped; memory
  t=$(date -u +%Y%m%dT%H%M%SZ); save "before-restore-$t.sql.gz"   # 恢复前的样子也留一份，丢掉的数据以后可以从这里找
  gunzip -c "before-$n.sql.gz" | my "$DB" > out-restore.txt 2>&1 || { cat out-restore.txt; echo '恢复没做完，原因处理好以后重跑这一条'; exit 5; }
  same_as "before-$n.sql.gz" || stop '恢复后和备份对不上'; echo 'ok 恢复后和备份一字不差'
  for f in "before-$n.sql.gz" "before-$n.sha256" values-V14.txt; do [ ! -f "$f" ] || mv "$f" "used-$t-$f"; done; echo "再执行要重新 backup $n" ;;
*) sed -n '2,5p' "$0"; exit 1 ;;
esac
