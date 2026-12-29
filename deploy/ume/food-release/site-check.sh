#!/bin/bash
# 核对 .81 的现场配置。只读，不改任何东西。在 .81 上执行：site-check.sh <现标签>
# 只输出键名、来源和认得的开关值；其他值一律只说「有值」，口令、地址、令牌不会显示。
# 哪个算数：run.sh 命令行 > docker 的 -e > env 文件（后面的压前面的）> properties 文件。
# 有一行 ✗ 就以 2 退出，不往下做。△ 是提醒，不影响换包。
set -euo pipefail
OLD=${1:-}; [ -n "$OLD" ] || { sed -n 2,5p "$0"; exit 1; }
B=${FOOD_B:-/data0/app/ai-shop-v2-beauty}; INV=${FOOD_INV:-/data0/app/inventory-shop}; INVREF=9b42c5a
bad=0; tip() { echo "△ $1"; }; ok() { echo "✓ $1"; }; no() { echo "✗ $1"; bad=$((bad + 1)); }
stop() { echo "✗ $1，没法核对"; exit 2; }
norm() { tr -d '._-' <<< "$1" | tr '[:lower:]' '[:upper:]'; }
RUN=$(sudo cat "$B/run.sh") || stop "读不到 $B/run.sh"
RUN=$(grep -v '^[[:space:]]*#' <<< "$RUN")

# 每行：来源<TAB>键=值，越靠后越算数。只留在内存里，不落盘
ALL=
add() { ALL+=$(sed "s|^|$1	|" <<< "$2")$'\n'; }
for f in $(grep -oE '\$B/conf/[A-Za-z0-9._-]+\.properties' <<< "$RUN" | sort -u) \
         $(grep -oE -- '--env-file[ =][^ ]+' <<< "$RUN" | sed -E 's/--env-file[ =]//'); do
  p=${f/'$B'/$B}; p=${p/'${B}'/$B}
  t=$(sudo cat "$p") || stop "读不到 $p"
  add "${p##*/}" "$(grep -E '^[[:space:]]*[A-Za-z][A-Za-z0-9._-]*[[:space:]]*=' <<< "$t" | sed -E 's/^[[:space:]]*//; s/[[:space:]]*=[[:space:]]*/=/' || true)"
done
add 'docker -e' "$(grep -oE -- '(-e|--env)[ =][A-Za-z][A-Za-z0-9_]*=[^[:space:]"\]*' <<< "$RUN" | sed -E 's/^(-e|--env)[ =]//' || true)"
add '命令行' "$(grep -oE -- '--[a-z][A-Za-z0-9.-]*\.[A-Za-z0-9.-]+=[^[:space:]"\]*' <<< "$RUN" | sed 's/^--//' || true)"

SRC=; VAL=; SET=
get() { # get 键：取算数的那个
  local want line; want=$(norm "$1"); SRC=; VAL=; SET=
  line=$(awk -F'\t' -v w="$want" '{ k=$2; sub(/=.*/,"",k); gsub(/[._-]/,"",k); if (toupper(k)==w) l=$0 } END { print l }' <<< "$ALL")
  [ -n "$line" ] || return 0
  SET=1; SRC=${line%%	*}; VAL=${line#*=}
}
show() { # 只有认得的开关值才原样显示
  if [ -z "$SET" ]; then echo '没设'
  elif [ -z "$VAL" ]; then echo "空（$SRC）"
  elif grep -qxE 'true|false|v2|unified|legacy|PLATFORM|INVENTORY|DUAL|sys_grant|sys_document_number|design|service|service61|risk_banned_word|embedded' <<< "$VAL"; then echo "$VAL（$SRC）"
  else echo "有值，不显示（$SRC）"; fi
}
must() { get "$1"; if [ "$VAL" = "$2" ]; then ok "$1 = $(show)"; else no "$1 = $(show)，要是 $2"; fi; }
mustnot() { get "$1"; if [ "$VAL" = "$2" ]; then no "$1 = $(show)，$3"; else ok "$1 = $(show)"; fi; }
filled() { get "$1"; if [ -n "$VAL" ]; then ok "$1 = $(show)"; else no "$1 = $(show)，要有值"; fi; }
# cred 名字 对不上时用谁报（no 或 tip） 补一句。收单凭证：键要一字不差（退款按大写取），并且写在 properties 文件里（环境变量绑不进去）。只说有没有，不显示内容
cred() {
  local key="shop.pay.internal-caller-credentials.$1" say=$2 more=${3:-} hit other
  hit=$(awk -F'\t' -v k="$key=" '$1 ~ /\.properties$/ && index($2, k) == 1 { l = $1 "\t" substr($0, length($1) + 2 + length(k)) } END { print l }' <<< "$ALL")
  if [ -n "${hit#*	}" ]; then ok "$key = 有值（${hit%%	*}）"; return; fi
  other=$(awk -F'\t' -v w="$(norm "$key")" '{ k = $2; sub(/=.*/, "", k); s = k; gsub(/[._-]/, "", s); if (toupper(s) == w) printf "%s%s（%s）", (n++ ? "、" : ""), k, $1 }' <<< "$ALL")
  if [ -n "$hit" ]; then "$say" "$key = 空（${hit%%	*}）$more"
  elif [ -n "$other" ]; then "$say" "$key 没有；只有 $other，写法或位置不对，不算$more"
  else "$say" "$key 没有$more"; fi
}
look() { get "$1"; echo "· $1 = $(show)"; }

echo '— 版本'
[ "$(sudo cat "$B/release-ref")" = "$OLD" ] && ok "商城 $OLD" || no "商城标签不是 $OLD，有人换过包"
r=$(sudo cat "$INV/release-ref" 2>/dev/null || true)
case "$r" in *"$INVREF"*) ok "库存服务 $INVREF" ;; '') no '库存服务的 release-ref 读不到' ;; *) no "库存服务不是 $INVREF" ;; esac

echo '— 消息投递'
must SHOP_OUTBOX_PLATFORM_MODE unified
mustnot SHOP_OUTBOX_ENABLED false '付款、厨房的消息都不会投'
mustnot SHOP_OUTBOX_MAINTENANCE true '投递停着'
mustnot SHOP_OUTBOX_LEGACY_SCAN true '应用起不来'
look SHOP_OUTBOX_PUMP

echo '— 库存'
filled SHOP_INVENTORY_SERVICE_BASE_URL; filled SHOP_INVENTORY_SERVICE_APP_KEY; filled SHOP_INVENTORY_SERVICE_APP_SECRET
mustnot SHOP_INVENTORY_REMOTE_STOCK_SYNC_ENABLED true '会读写正式库没有的表'
look SHOP_INVENTORY_STOCK_AUTHORITY

echo '— 新包要的'
must SHOP_PERM_ROLE_MEMBER_TABLE sys_grant
must SHOP_NUMBERING_REGISTER_TABLE sys_document_number
must SHOP_AUDIT_TABLE_SHAPE design
must SHOP_MASTER_DATA_COMMON_DICTIONARY_ENABLED true
filled SHOP_MODULES_RISK_DATASOURCE
must SHOP_RISK_BANNED_WORD_TABLE risk_banned_word
must SHOP_PAY_ENTITY_PROFILES_ENABLED true
must SHOP_PAY_ACQUIRING_MODE v2
must COMMERCE_ENABLED true
must COMMERCE_STORE_CREATION_ENABLED true

echo '— 收单调用方凭证（不显示内容）'
cred MALL no
cred FOOD tip '。首店不用，不挡换包；开放顾客线上付款前要配好'

echo '— 线上收款口径（打开后不要再关，关之前建的单会退不出去；没设就是关）'
look SHOP_ORDER_ONLINE_PAY_UNIFIED

echo '— 图片记账（新包启动时要读 n_service.file_media_asset）'
filled SHOP_SERVICE_DB_URL; filled SHOP_SERVICE_DB_USER; filled SHOP_SERVICE_DB_PASS
get SHOP_MODULES_MEDIA_DATASOURCE
if [ -z "$SET" ] || [ "$VAL" = service ]; then ok "SHOP_MODULES_MEDIA_DATASOURCE = $(show)，用的是 service"; else no "SHOP_MODULES_MEDIA_DATASOURCE = $(show)，要不设，或是 service"; fi

echo '— 餐饮与任务（现在都该没开）'
mustnot SHOP_FOOD_ENABLED true '餐饮已经开着'
mustnot SHOP_FOOD_MIGRATION_MODE migrate '启动时会自己改库，要不设'
get SHOP_JOB_ENABLED; job=$VAL; jobshow=$(show)
get SHOP_JOB_DATASOURCE_URL
if [ "$job" = true ] && [ -z "$VAL" ]; then no "SHOP_JOB_ENABLED = $jobshow，却没配任务库，应用起不来"; else ok "SHOP_JOB_ENABLED = $jobshow"; fi
look SHOP_PRINT_ENABLED
look SHOP_REALTIME_ENABLED

echo '— 现场设过的其他同类键（只列名字）'
awk -F'\t' '{ k=$2; sub(/=.*/,"",k); n=toupper(k); gsub(/[._-]/,"_",n); if (n ~ /^SHOP_(OUTBOX|JOB|PRINT|REALTIME|FOOD|INVENTORY)_/) print "  " k "（" $1 "）" }' <<< "$ALL" | sort -u

if [ "$bad" -gt 0 ]; then echo "有 $bad 项对不上：停，不要往下做"; exit 2; fi
echo '都对上了'
