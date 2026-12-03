#!/bin/sh
# 进销存独立服务 · 电商套（SHOP），ume .81。与 shop-app（192.168.3.81:18190）同机、Docker host 网络，
# 只绑 127.0.0.1:8086，shop-app 回环直连，不对外、不进 nginx。库 .61 n_inventory_svc（方案甲，首启自建 V1–V27）。
# 目录：/data0/app/inventory-shop/{inventory-svc.jar, inventory.env(600), release-ref, logs/}
# 用法：run.sh <start|stop|restart|logs|status|health>
set -eu
B=/data0/app/inventory-shop; NAME=inventory-shop; A="${1:-status}"
case "$A" in
  start|restart) docker rm -f $NAME >/dev/null 2>&1 || true
    docker run -d --name $NAME --network host --restart unless-stopped --memory 640m --user 65534:65534 \
      --label "neargo.inventory.release=$(cat $B/release-ref 2>/dev/null || echo unknown)" \
      --env-file $B/inventory.env \
      -e LOGGING_FILE_NAME=/logs/inventory.log -e LOGGING_LOGBACK_ROLLINGPOLICY_MAX_FILE_SIZE=10MB \
      -e LOGGING_LOGBACK_ROLLINGPOLICY_MAX_HISTORY=30 -e LOGGING_LOGBACK_ROLLINGPOLICY_TOTAL_SIZE_CAP=50MB \
      -v $B/inventory-svc.jar:/app/inventory-svc.jar:ro -v $B/logs:/logs \
      eclipse-temurin:21-jre-alpine java -Xms128m -Xmx384m -Duser.timezone=UTC -jar /app/inventory-svc.jar >/dev/null
    echo "$NAME 启动中" ;;
  stop) docker rm -f $NAME >/dev/null 2>&1 || true; echo "$NAME 已停止" ;;
  logs) docker logs --tail "${2:-80}" $NAME ;;
  status) docker ps --filter name=$NAME --format "{{.Names}} {{.Status}}" ;;
  health) curl -s 127.0.0.1:8086/actuator/health; echo; curl -s 127.0.0.1:8086/actuator/info; echo ;;
esac
