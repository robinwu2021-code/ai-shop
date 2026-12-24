#!/bin/bash
# 任务库 n_job：.61 上的库脚本。用法：bash db.sh <check|create|account|verify|runs|rollback>
# 先 bash pack.sh 拷出 sql/。执行人是容器 mysql9 的 root；应用帐号 job_app 只有读写权，不拿来建表。
#   check    只读：库、帐号都还没有，内存够
#   create   建库，依次执行 V1、V2、job_cursor，再核对
#   account  建应用帐号，口令现场生成到 job_app.pw（600），不打印
#   verify   只读：表、列、字符集、帐号权限
#   runs     只读：开着哪些任务、最近跑的结果（平时看健康也用它）
#   rollback 删帐号与库。任务库里没有业务数据，只有任务开关与运行记录；要先停调度进程、商城关任务
# 连库命令可用 M 覆盖（本机演练用）；应用帐号的来源地址可用 APP_HOST 覆盖。
set -euo pipefail
cd "$(dirname "$0")"
DOCKER="sudo /opt/mysql9-runtime/docker -H unix:///run/mysql9-docker.sock"
my() { if [ -n "${M:-}" ]; then $M -N --default-character-set=utf8mb4 "$@"; else $DOCKER exec -i mysql9 sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD exec mysql -uroot -N --default-character-set=utf8mb4 "$@"' _ "$@"; fi; }
one() { local got; got=$(echo "$2" | my); [ "$got" = "$3" ] || { echo "核对不过：$1（应为 $3，得到 ${got:0:200}）"; exit 2; }; echo "ok $1"; }
APP_HOST=${APP_HOST:-192.168.3.81}
HAS_DB="select count(*) from information_schema.schemata where schema_name='n_job'"
HAS_USER="select count(*) from mysql.user where user='job_app'"
memory() { [ -n "${M:-}" ] || { local m; m=$($DOCKER stats --no-stream --format '{{.MemUsage}}' mysql9 | awk '{v=$1; if (v ~ /GiB/) printf "%d", v*1024; else printf "%d", v}'); echo "内存 ${m}MB"; [ "$m" -lt 1700 ] || { echo '数据库内存太高，等它降下来'; exit 3; }; }; }
tables() {
  one 四张表 "select group_concat(table_name order by table_name) from information_schema.tables where table_schema='n_job'" job_cursor,job_definition,job_log,job_run
  one 字符集 "select count(*) from information_schema.tables where table_schema='n_job' and (table_collation<>'utf8mb4_0900_ai_ci' or engine<>'InnoDB')" 0
  one V2两列 "select count(*) from information_schema.columns where table_schema='n_job' and table_name='job_definition' and column_name in ('trigger_requested_at','last_triggered_at')" 2
  one 唯一键 "select group_concat(distinct index_name order by index_name) from information_schema.statistics where table_schema='n_job' and non_unique=0 and index_name<>'PRIMARY'" uk_job_cursor_scope,uk_job_def_name,uk_job_log_run,uk_job_run_name
}
case "${1:-}" in
check)
  sha256sum -c sql/SHA256SUMS >/dev/null; echo 'ok 脚本校验值'; memory
  one 主库可写 "select @@global.read_only" 0; one 还没有n_job "$HAS_DB" 0; one 还没有job_app "$HAS_USER" 0 ;;
create)
  sha256sum -c sql/SHA256SUMS >/dev/null; memory; one 还没有n_job "$HAS_DB" 0
  my < sql/00-create-database.sql
  for f in 01-V1 02-V2 03-job_cursor; do my n_job < "sql/$f.sql"; echo "已执行 $f"; done
  tables; echo '把 n_job 加进 .61 的每日备份清单' ;;
account)
  sha256sum -c sql/SHA256SUMS >/dev/null; one 有n_job "$HAS_DB" 1; one 还没有job_app "$HAS_USER" 0
  [ ! -e job_app.pw ] || { echo 'job_app.pw 已经在，先弄清是哪次留下的'; exit 4; }
  (umask 077; openssl rand -hex 24 > job_app.pw)
  sed "s/__JOB_APP_PASSWORD__/$(cat job_app.pw)/; s/192\.168\.3\.81/$APP_HOST/" sql/90-app-account.sql | my
  one 帐号已建 "$HAS_USER" 1; echo "口令在 $PWD/job_app.pw（600）。写进 .81 的 conf/food-job.env 之后删掉" ;;
verify)
  tables
  one 只对n_job有读写权 "select concat(table_schema,':',group_concat(privilege_type order by privilege_type)) from information_schema.schema_privileges where grantee like \"'job_app'@%\" group by table_schema" n_job:DELETE,INSERT,SELECT,UPDATE
  one 没有全局权限 "select group_concat(privilege_type) from information_schema.user_privileges where grantee like \"'job_app'@%\"" USAGE
  one 来源地址 "select group_concat(host) from mysql.user where user='job_app'" "$APP_HOST" ;;
runs)
  echo "select concat(d.job_name,' 开=',d.enabled,' ',d.cron,' | 上次 ',ifnull(timestampdiff(second,r.last_run_at,utc_timestamp()),'-'),' 秒前 ',ifnull(r.last_status,'没跑过'),' 连续失败 ',ifnull(r.consecutive_failures,0),' 共 ',ifnull(r.run_count,0),' 次 ',ifnull(r.error,'')) from n_job.job_definition d left join n_job.job_run r on r.job_name=d.job_name where d.enabled=1 or r.job_name is not null order by d.job_name" | my
  echo "select concat('任务 ',count(*),' 个，开着 ',ifnull(sum(enabled),0),' 个') from n_job.job_definition" | my ;;
rollback)
  one 调度进程与商城都没连着 "select count(*) from information_schema.processlist where user='job_app'" 0
  one 没有多出别的表 "select count(*) from information_schema.tables where table_schema='n_job' and table_name not in ('job_definition','job_run','job_log','job_cursor')" 0
  echo "DROP USER IF EXISTS 'job_app'@'$APP_HOST'; DROP DATABASE IF EXISTS n_job;" | my
  one 库已删 "$HAS_DB" 0; one 帐号已删 "$HAS_USER" 0; rm -f job_app.pw ;;
*) sed -n 2,11p "$0"; exit 1 ;;
esac
