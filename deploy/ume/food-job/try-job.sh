#!/bin/bash
# 不经调度进程，直接叫商城把一个任务跑一次（在 .81 上执行）。用在「启用之前先看它能不能跑成」。
# 用法：try-job.sh list          列出商城声明的任务、默认间隔
#       try-job.sh <任务名>      真的跑一次，与调度进程叫它是同一段代码、同一把锁
# 为什么要它：运营端的「立即执行」只对已启用的任务有效，停着的任务点了回 FORBIDDEN。
# 这样跑不记进 job_run、job_log，结果只在这里和商城日志里。令牌从标准输入给 curl，不进进程参数。
set -euo pipefail
ENVF=${JOB_ENV:-/data0/app/ai-shop-v2-beauty/conf/food-job.env}; SHOP=${JOB_SHOP:-http://192.168.3.81:18190}
[ -n "${1:-}" ] || { sed -n 2,6p "$0"; exit 1; }
[ -r "$ENVF" ] || { echo "读不到 $ENVF（要用 sudo）"; exit 1; }
call() { sed -n 's/^SHOP_JOB_INTERNAL_TOKEN=/X-Job-Token: /p' "$ENVF" | curl -sS -m 300 -H @- -H 'Content-Type: application/json' -w '\nHTTP %{http_code}\n' "$@"; }
if [ "$1" = list ]; then
  call "$SHOP/internal/job/declarations" | tr '{' '\n' | sed -nE 's/.*"handlerName":"([^"]*)".*"defaultCron":"([^"]*)".*/\1  \2/p;/^HTTP/p' | sort; exit
fi
[[ "$1" =~ ^[a-z0-9-]+$ ]] || { echo '任务名不对'; exit 1; }
out=$(call -d "{\"runId\":\"try-$(date -u +%Y%m%dT%H%M%SZ)\",\"triggerType\":\"MANUAL\"}" "$SHOP/internal/job/$1/run"); echo "$out"
case "$out" in
  *'"SUCCESS"'*'HTTP 200') echo '跑成了' ;;
  *'HTTP 409') echo '上一轮还在跑，没有重复跑；等一会再试'; exit 3 ;;
  *'HTTP 401') echo '令牌不对，或商城没配令牌'; exit 4 ;;
  *'HTTP 404') echo '商城里没有这个任务（功能没开，或名字写错）'; exit 5 ;;
  *) echo '没跑成，看上面的 error 与商城日志'; exit 6 ;;
esac
