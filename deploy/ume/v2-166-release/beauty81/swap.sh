#!/bin/bash
# .81 美业实例换包。在 .81 上执行：swap.sh <新标签> <新包 sha256> <现标签>；包先传到 ~/shop-app-v2-<新标签>.jar。
# 例：bash swap.sh bfa3dd746-beauty 4d5e155b… 76886f7ab-beauty
# 只做：查前提 → 备份 → run.sh 补物流数据源参数（没有才补）→ 换 release-ref → 重启 → 等健康；120 秒起不来自动退回。
set -euo pipefail
NEW=$1; SHA=$2; OLD=$3; B=/data0/app/ai-shop-v2-beauty; N=ai-shop-v2-beauty; U=http://192.168.3.81:18190/actuator/health
P='--shop.modules.logistics.datasource=service61'; T=$(date -u +%Y%m%dT%H%M%SZ); K=$HOME/backup/$N-before-$NEW-$T
[ "$(cat $B/release-ref)" = "$OLD" ] || { echo "现标签不是 $OLD，有人换过包，停"; exit 2; }
sudo find $B -maxdepth 1 -name '.*lock' | grep . && { echo '有发布锁，停'; exit 2; }
echo "$SHA  $HOME/shop-app-v2-$NEW.jar" | sha256sum -c
umask 077; mkdir -p "$K"; sudo touch $B/.swap-$NEW.lock; trap 'sudo rm -f $B/.swap-$NEW.lock' EXIT
sudo cp -p $B/run.sh $B/release-ref $B/releases/shop-app-v2-$OLD.jar "$K/"; sudo cp -rp $B/conf "$K/conf"
sudo cmp $B/releases/shop-app-v2-$OLD.jar "$K/shop-app-v2-$OLD.jar"; sudo cmp $B/run.sh "$K/run.sh"; echo "备份 $K"
sudo install -m 644 -o root -g root "$HOME/shop-app-v2-$NEW.jar" $B/releases/shop-app-v2-$NEW.jar
grep -qF -- "$P" $B/run.sh || sudo sed -i "s#--shop.modules.print.datasource=service61#& $P#" $B/run.sh
[ "$(grep -cF -- "$P" $B/run.sh)" = 1 ] && sh -n $B/run.sh || { echo 'run.sh 没改对，退回'; sudo cp -p "$K/run.sh" $B/run.sh; exit 3; }
up() { for i in $(seq 1 60); do curl -fs -m 2 $U | grep -q '"UP"' && return 0; sleep 2; done; return 1; }
echo "$NEW" | sudo tee $B/release-ref >/dev/null; echo "重启 $(date -u +%T)"; sudo $B/run.sh restart
if up; then echo "已起 $(date -u +%T)"; sudo docker ps --filter name=$N --format '{{.Names}} {{.Status}} {{.Label "ai-shop.release"}}'
else sudo docker logs --tail 80 $N > "$K/failed.log" 2>&1 || true; echo '120 秒没起来，退回旧包'
  sudo cp -p "$K/run.sh" $B/run.sh; sudo cp -p "$K/release-ref" $B/release-ref; sudo $B/run.sh restart; up && echo '旧包已恢复' || echo '旧包也没起来，立即人工处理'; exit 4; fi
