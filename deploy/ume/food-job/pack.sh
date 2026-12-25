#!/bin/bash
# 拷出要带到现场的东西并算校验值。用法：bash pack.sh <目标目录>
#   <目标>/db/   拿去 .61：db.sh、backlog.sql 与 sql/（V1、V2 从 job-store 原文件拷，job_cursor 从设计稿 14-n_job.sql 截出，都不另抄）
#   <目标>/app/  拿去 .81：调度进程的包、启动脚本、单任务试跑脚本、env 样例。包要先打好，命令见 README §3
set -euo pipefail
R=$(cd "$(dirname "$0")/../../.." && pwd); H=$R/deploy/ume/food-job; O=${1:?目标目录}
J=$R/backend/job/job-worker/target/job-worker-0.1.0-SNAPSHOT.jar; V=$R/backend/job/job-store/src/main/resources/db/job
[ -f "$J" ] || { echo "没有 $J，先打包"; exit 1; }
[ "$(ls "$V")" = "$(printf 'V1__job_baseline.sql\nV2__job_manual_trigger.sql')" ] || { echo "db/job 下不止 V1、V2，db.sh 要跟着加"; exit 1; }
mkdir -p "$O/db/sql" "$O/app/conf"
cp "$H/db.sh" "$H/backlog.sql" "$O/db/"; cp "$H"/sql/*.sql "$O/db/sql/"
cp "$V/V1__job_baseline.sql" "$O/db/sql/01-V1.sql"; cp "$V/V2__job_manual_trigger.sql" "$O/db/sql/02-V2.sql"
sed -n '/^CREATE TABLE `job_cursor`/,/;$/p' "$R/docs/technical/design/schema/ddl/14-n_job.sql" > "$O/db/sql/03-job_cursor.sql"
[ "$(grep -c 'CREATE TABLE\|uk_job_cursor_scope\|ENGINE=InnoDB' "$O/db/sql/03-job_cursor.sql")" = 3 ] || { echo '设计稿里的 job_cursor 截得不对'; exit 1; }
cp "$H/run.sh" "$H/try-job.sh" "$O/app/"; cp "$H/conf/food-job.env.example" "$O/app/conf/"
cp "$J" "$O/app/job-worker-$(git -C "$R" rev-parse --short=9 HEAD).jar"
(cd "$O/db" && sha256sum sql/*.sql > sql/SHA256SUMS); (cd "$O/app" && sha256sum ./*.jar ./*.sh > SHA256SUMS)
echo "已拷到 $O"
