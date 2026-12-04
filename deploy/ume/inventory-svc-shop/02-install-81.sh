#!/bin/bash
# 第 2 步（在 .81 上执行）：装电商套并启动。前提：第 1 步已做，密码文件已拷到 .81 的 $PWFILE（600）。
# 程序包：本机 ../inventory（独立仓库，TDD §2.37）下 mvn -pl inventory-svc -am package -DskipTests，
#   取 inventory-svc-*-exec.jar 拷到 .81 的 $B/inventory-svc.jar（不带 -exec 的那个不能运行）。
# 运维口令在本机生成写进 env，不打印。
# 用法（.81 上 docker 与 /data0/app 要 root）：sudo env "PATH=$PATH" bash 02-install-81.sh <release-ref>
set -euo pipefail
B=/data0/app/inventory-shop; PWFILE=${PWFILE:-$B/inv_shop_svc.pw}; REF=${1:?release-ref}
mkdir -p $B/logs && chown 65534:65534 $B/logs
test -s $B/inventory-svc.jar || { echo "缺 $B/inventory-svc.jar"; exit 1; }; chmod 644 $B/inventory-svc.jar
test -s "$PWFILE" || { echo "缺密码文件 $PWFILE"; exit 1; }
if docker ps -q --filter name=^inventory-shop$ | grep -q .; then :;   # 重装：本服务自己占着 8086
elif (echo > /dev/tcp/127.0.0.1/8086) 2>/dev/null; then echo "8086 已被占用，停止"; exit 1; fi   # .81 没有 ss
if [ -e $B/inventory.env ]; then cp -p $B/inventory.env $B/inventory.env.bak-$(date -u +%Y%m%dT%H%M%SZ); fi

umask 077
DB='jdbc:mysql://192.168.3.61:3307'; Q='?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC'
{
  echo "INVENTORY_INSTANCE_CODE=SHOP"
  echo "INVENTORY_INSTANCE_ALLOWED_SYSTEMS=SHOP"
  echo "INVENTORY_DATASOURCE_URL=$DB/n_inventory_svc$Q"
  echo "INVENTORY_DATASOURCE_USERNAME=inv_shop_svc"
  echo "INVENTORY_DATASOURCE_PASSWORD=$(cat "$PWFILE")"
  echo "INVENTORY_SECRET_DATASOURCE_URL=$DB/n_secret$Q"
  echo "INVENTORY_SECRET_DATASOURCE_USERNAME=inv_shop_svc"
  echo "INVENTORY_SECRET_DATASOURCE_PASSWORD=$(cat "$PWFILE")"
  echo "INVENTORY_SECRET_ENV=PRODUCTION"
  echo "INVENTORY_ADMIN_TOKEN=$(openssl rand -hex 24)"
  echo "INVENTORY_JOBS_ENABLED=false"
  echo "INVENTORY_JOB_TOKEN=$(openssl rand -hex 24)"
  echo "SERVER_ADDRESS=127.0.0.1"
  echo "SERVER_PORT=8086"
} > $B/inventory.env
chmod 600 $B/inventory.env && rm -f "$PWFILE"
echo "$REF" > $B/release-ref
sh $B/run.sh start
for i in $(seq 1 45); do curl -sf 127.0.0.1:8086/actuator/health >/dev/null && break; sleep 2; done
sh $B/run.sh health
grep -E "Successfully applied|ERROR" $B/logs/inventory.log | tail -5 || true
