#!/bin/bash
# .81 打开或关掉餐饮。在 .81 上执行：food-switch.sh check|on|off <现标签>
#   check  只读：看 run.sh 会怎么改、前提齐不齐
#   on     备份 → 改 run.sh 的参数 → 重启 → 等健康并确认餐饮接口在了；120 秒不成自动退回原来的 run.sh
#   off    只把 --shop.food.enabled 改回 false，其余同上
# 为什么改参数：run.sh 把餐饮开关写在命令行上，命令行压过环境变量，设 SHOP_FOOD_ENABLED 没有用。
# 库存归谁管（stock-authority）不归本脚本改，只看有没有写明：首店用 PLATFORM，照执行单 §5 F0。
# conf/food-job.env 在就一起带上（任务开关与任务库，口令在里面，600）；不在就是不开任务。
set -euo pipefail
ACT=${1:-}; OLD=${2:-}
B=${FOOD_B:-/data0/app/ai-shop-v2-beauty}; N=ai-shop-v2-beauty; BASE=${FOOD_URL:-http://192.168.3.81:18190}
TRIES=${FOOD_TRIES:-60}; STEP=${FOOD_STEP:-2}
ON="shop.food.enabled=true
shop.food.business-close.enabled=true
shop.food.takeaway-postpay-enabled=true
shop.food.menu-publication-enabled=true
shop.food.station-publication-enabled=true
shop.food.recipe-publication-enabled=true
shop.print.enabled=true
shop.realtime.enabled=true"
case "$ACT" in check|on) SET=$ON ;; off) SET=shop.food.enabled=false ;; *) sed -n 2,8p "$0"; exit 1 ;; esac
[ -n "$OLD" ] || { echo '要写现标签'; exit 1; }
stop() { echo "停：$1"; exit 2; }
count() { grep -oE -- "(^|[[:space:]\"])$2([[:space:]\"\\]|\$)" "$1" | wc -l | tr -d ' '; }
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
sudo cat $B/run.sh > "$W/old"; cp "$W/old" "$W/new"
[ "$(sudo cat $B/release-ref)" = "$OLD" ] || stop "现标签不是 $OLD，有人换过包"
sudo find $B -maxdepth 1 -name '.*lock' | grep . && stop '有发布锁'

# 一个参数只能出现一次：写两遍 Spring 会把两个值连成一串，认不出 true
[ "$(count "$W/old" '--shop\.food\.enabled=[a-z]+')" = 1 ] || stop 'run.sh 里的 --shop.food.enabled 不是正好一处'
while IFS='=' read -r key value; do
  esc=${key//./\\.}
  case "$(count "$W/new" "--$esc=[^[:space:]\"]*")" in
    1) sed -E "s/--$esc=[^[:space:]\"]*/--$key=$value/" "$W/new" > "$W/t" ;;
    0) sed -E "s/--shop\.food\.enabled=[a-z]+/& --$key=$value/" "$W/new" > "$W/t" ;;
    *) stop "run.sh 里的 --$key 出现了不止一次" ;;
  esac
  mv "$W/t" "$W/new"
  [ "$(count "$W/new" "--$esc=$value")" = 1 ] || stop "--$key 没改对"
done <<< "$SET"

if [ "$ACT" != off ]; then
  case "$(grep -oE -- '--shop\.inventory\.stock-authority=[^[:space:]"\]*' "$W/old" | cut -d= -f2)" in
    PLATFORM) echo '库存：PLATFORM，不改。包里要有「放行不记库存的餐饮单」（执行单 §0），记库存的菜和有配方的菜先不能卖' ;;
    INVENTORY) echo '库存：INVENTORY，不改' ;;
    *) stop 'run.sh 里的 --shop.inventory.stock-authority 不是正好一处，或不是 PLATFORM、INVENTORY。照执行单 §5 F0' ;;
  esac
  grep -q -- 'SHOP_OUTBOX_PLATFORM_MODE=unified' "$W/old" || stop 'run.sh 没有 SHOP_OUTBOX_PLATFORM_MODE=unified，开台、下单会报错'
  for f in $(grep -oE -- '--env-file[ =][^ ]+' "$W/old" | sed -E 's/--env-file[ =]//; s#[$]B#'"$B"'#; s#[$][{]B[}]#'"$B"'#'); do
    sudo test -f "$f" || stop "找不到 $f"
    sudo grep -qE '^SHOP_OUTBOX_ENABLED=(false|0)' "$f" && stop "$f 关了 SHOP_OUTBOX_ENABLED，付款、厨房的消息都不会投"
  done
  if sudo test -f $B/conf/food-job.env; then
    for k in SHOP_JOB_ENABLED SHOP_JOB_INTERNAL_TOKEN SHOP_JOB_DATASOURCE_URL SHOP_JOB_DATASOURCE_USERNAME SHOP_JOB_DATASOURCE_PASSWORD \
        SHOP_MODULES_JOB_DATASOURCE SHOP_DATASOURCES_JOB61_URL SHOP_DATASOURCES_JOB61_USERNAME SHOP_DATASOURCES_JOB61_PASSWORD; do
      sudo grep -qE "^$k=.+" $B/conf/food-job.env || stop "food-job.env 少了 $k；开任务却没配齐任务库，应用起不来或任务跑不成"
    done
    sudo grep -qE '^[A-Z0-9_]+=.*<' $B/conf/food-job.env && stop 'food-job.env 里还有没填的占位'
    if ! grep -q 'conf/food-job\.env' "$W/new"; then
      # 接在最后一个 --env-file 后面，同名的键以后面的为准
      awk '{ if (match($0, /.*--env-file[ =][^ ]+/)) last=NR; line[NR]=$0 } END { for (i=1;i<=NR;i++) { if (i==last) { match(line[i], /.*--env-file[ =][^ ]+/); print substr(line[i],1,RLENGTH) " --env-file $B/conf/food-job.env" substr(line[i],RLENGTH+1) } else print line[i] } }' "$W/new" > "$W/t"
      mv "$W/t" "$W/new"
    fi
    [ "$(grep -o 'conf/food-job\.env' "$W/new" | wc -l | tr -d ' ')" = 1 ] || stop 'food-job.env 没加对'
    echo '任务：开（food-job.env 已带上；还要另起调度进程，任务才会自己跑）'
  else echo '任务：不开（没有 conf/food-job.env）。打印机每台只能打出一张，见执行单 §5'
  fi
fi
sh -n "$W/new" || stop '改完的 run.sh 语法不对'
CHANGED=$(diff <(tr -s ' ' '\n' < "$W/old") <(tr -s ' ' '\n' < "$W/new") | grep '^[<>]' | grep -v '^[<>] *$' || true)
echo "${CHANGED:-参数没有变化}"
[ "$ACT" = check ] && { echo '前提齐了，没有改任何东西'; exit 0; }

T=$(date -u +%Y%m%dT%H%M%SZ); K=$HOME/backup/$N-food-$ACT-$T
umask 077; mkdir -p "$K"; sudo cp -p $B/run.sh "$K/run.sh"; sudo cmp $B/run.sh "$K/run.sh"
sudo cmp -s $B/run.sh "$W/old" || stop 'run.sh 刚被别人改过'
sudo touch $B/.food-switch.lock; trap 'sudo rm -f $B/.food-switch.lock; rm -rf "$W"' EXIT
echo "备份 $K"
up() { for _ in $(seq 1 "$TRIES"); do curl -fs -m 2 $BASE/actuator/health | grep -q '"UP"' && return 0; sleep "$STEP"; done; return 1; }
# 餐饮在：没登录回 401；不在：404
food() { curl -s -o /dev/null -m 5 -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d '{}' $BASE/biz/x/food/check/get; }
back() {
  sudo docker logs --tail 200 $N > "$K/failed.log" 2>&1 || true
  echo "$1，退回原来的 run.sh（日志 $K/failed.log）"
  sudo cp -p "$K/run.sh" $B/run.sh; sudo $B/run.sh restart
  if up; then echo '已退回，服务正常'; else echo '退回后也没起来，立即人工处理'; fi
  exit 4
}
sudo sh -c "cat > $B/run.sh" < "$W/new"     # 写进原文件，属主与权限不变
echo "重启 $(date -u +%T)"; sudo $B/run.sh restart || back '重启命令失败'
up || back '没起来'
want=401; [ "$ACT" = off ] && want=404
got=$(food || true); [ "$got" = $want ] || back "餐饮接口回 $got，应当是 $want"
echo "已起 $(date -u +%T)，餐饮接口 $got"
sudo docker logs $N 2>&1 | grep -A 14 '\[餐饮\]' || true
sudo docker logs $N 2>&1 | grep -E "Unknown column|doesn't exist" | sort | uniq -c || true
echo "手工退回：sudo cp -p $K/run.sh $B/run.sh && sudo $B/run.sh restart"
