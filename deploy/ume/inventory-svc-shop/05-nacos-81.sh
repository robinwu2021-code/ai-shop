#!/bin/bash
# 第 6 步（.81）：进销存服务登记进 Nacos（TDD §2.25）。2026-12-03 用户批准。
# Nacos 地址与账号从同机 shop-app 的 env 复制（服务器内复制，不打印）；命名空间与 .80 共用，服务名按环境取。
# 监听改 0.0.0.0：回环（健康检查、shop-app 的 base-url 兜底）与内网 192.168.3.81 都能连；.81 没有公网网卡。
# 登记地址单独设 INVENTORY_NACOS_IP，回环地址服务不会登记。
# 用法：sudo env "PATH=$PATH" bash 05-nacos-81.sh <新程序包路径> <release-ref>
#   回滚：把 inventory.env.bak-<时间> 与 inventory-svc.jar.bak-<时间> 拷回去，run.sh restart
set -euo pipefail
B=/data0/app/inventory-shop; SHOP_ENV=/data0/app/ai-shop-v2-beauty/conf/ai-shop-all-v2.env
JAR=${1:?新程序包}; REF=${2:?release-ref}; NAME=inventory-shop-ume81; TS=$(date -u +%Y%m%dT%H%M%SZ)
get() { grep -E "^$1=" "$SHOP_ENV" | tail -1 | cut -d= -f2-; }
for k in SHOP_NACOS_SERVER_ADDR SHOP_NACOS_USERNAME SHOP_NACOS_PASSWORD; do
  test -n "$(get $k)" || { echo "shop-app env 缺 $k，停止"; exit 1; }
done
cp -p $B/inventory.env $B/inventory.env.bak-$TS
cp -p $B/inventory-svc.jar $B/inventory-svc.jar.bak-$TS
cp -p $B/release-ref $B/release-ref.bak-$TS
umask 077
grep -vE '^(SERVER_ADDRESS|INVENTORY_NACOS_[A-Z_]+)=' $B/inventory.env.bak-$TS > $B/inventory.env.new
{
  echo "SERVER_ADDRESS=0.0.0.0"
  echo "INVENTORY_NACOS_ENABLED=true"
  echo "INVENTORY_NACOS_SERVER_ADDR=$(get SHOP_NACOS_SERVER_ADDR)"
  echo "INVENTORY_NACOS_USERNAME=$(get SHOP_NACOS_USERNAME)"
  echo "INVENTORY_NACOS_PASSWORD=$(get SHOP_NACOS_PASSWORD)"
  echo "INVENTORY_NACOS_SERVICE_NAME=$NAME"
  echo "INVENTORY_NACOS_IP=192.168.3.81"
} >> $B/inventory.env.new
chmod 600 $B/inventory.env.new && mv $B/inventory.env.new $B/inventory.env
install -m 644 "$JAR" $B/inventory-svc.jar && rm -f "$JAR"
echo "$REF" > $B/release-ref
sh $B/run.sh restart
for i in $(seq 1 45); do curl -sf 127.0.0.1:8086/actuator/health >/dev/null && break; sleep 2; done
sh $B/run.sh health
curl -s -o /dev/null -w "内网 192.168.3.81:8086 health %{http_code}\n" 192.168.3.81:8086/actuator/health
grep -E "Nacos|ERROR" $B/logs/inventory.log | tail -5 || true
echo "环境键：$(sed -n 's/=.*//p' $B/inventory.env | tr '\n' ' ')"
