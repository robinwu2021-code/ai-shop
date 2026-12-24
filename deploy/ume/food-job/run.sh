#!/bin/bash
# 定时任务的调度进程（.81）。它不对外提供接口、不占端口，只做两件事：读写任务库 n_job，到点用 HTTP 叫商城去跑任务。
# 用法：run.sh <start|stop|restart|status|logs [行数]>
# 包名由 release-ref 决定：releases/job-worker-<release-ref>.jar。库连接与令牌用商城那份 conf/food-job.env，不另存一份。
set -eu
B=${JOB_B:-/data0/app/ai-shop-v2-job}; NAME=${JOB_NAME:-ai-shop-v2-job}
ENVF=${JOB_ENV:-/data0/app/ai-shop-v2-beauty/conf/food-job.env}
SHOP=${JOB_SHOP:-http://192.168.3.81:18190}      # 只走内网，不经域名
case "${1:-status}" in
  start|restart)
    REF=$(cat "$B/release-ref"); JAR=$B/releases/job-worker-$REF.jar
    [ -f "$JAR" ] || { echo "没有 $JAR"; exit 1; }
    [ -r "$ENVF" ] || { echo "读不到 $ENVF（要用 sudo）"; exit 1; }
    ! grep -q '<' "$ENVF" || { echo "$ENVF 里还有没填的占位"; exit 1; }
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    # 时区必须与商城一样是 UTC：「立即执行」靠比较两边写下的时刻。令牌用占位取，不出现在进程参数里
    docker run -d --name "$NAME" --network "${JOB_NET:-host}" --restart unless-stopped --memory 320m --user 65534:65534 \
      --log-opt max-size=20m --log-opt max-file=5 --label "ai-shop.release=job-$REF" \
      --env-file "$ENVF" -v "$JAR":/app/job-worker.jar:ro \
      eclipse-temurin:21-jre-alpine java -Xms32m -Xmx160m -Duser.timezone=UTC -jar /app/job-worker.jar \
      --shop.job.worker.token='${SHOP_JOB_INTERNAL_TOKEN}' --shop.job.worker.instance=job81 \
      --shop.job.worker.start-disabled=true --shop.job.worker.targets.PLATFORM="$SHOP" >/dev/null
    for _ in $(seq 1 60); do docker logs "$NAME" 2>&1 | grep -q '定时任务调度器已启动' && break; sleep 1; done
    docker logs "$NAME" 2>&1 | grep -q '定时任务调度器已启动' || { docker logs --tail 40 "$NAME"; docker rm -f "$NAME" >/dev/null; echo '没起来，已删掉'; exit 2; }
    sleep 5
    if docker logs "$NAME" 2>&1 | grep '取任务声明失败'; then echo '进程起来了，但问不到商城。跑 try-job.sh list 看是哪种：401 令牌不对，404 商城没开任务，连不上是商城没起'; exit 3; fi
    echo "$NAME 已启动，能问到商城" ;;
  # 给在跑的任务 40 秒收尾，再长就由 docker 停掉
  stop) docker stop -t 40 "$NAME" >/dev/null 2>&1 || true; docker rm -f "$NAME" >/dev/null 2>&1 || true; echo "$NAME 已停止" ;;
  logs) docker logs --tail "${2:-80}" "$NAME" ;;
  status) docker ps -a --filter "name=^$NAME\$" --format '{{.Names}} {{.Status}}'
    echo "最近 5 分钟的警告与错误："; docker logs --since 5m "$NAME" 2>&1 | grep -E ' (WARN|ERROR) ' | tail -5 || true ;;
  *) sed -n 2,5p "$0"; exit 1 ;;
esac
