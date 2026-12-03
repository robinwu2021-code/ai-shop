#!/usr/bin/env bash
# 本机美业联调种子（issue #68）：预约策略 / 一个房间 / 一个有资格的技师 / 班表 / 一个已发布服务。
#
# 只走商户端接口（权限码、Idempotency-Key、expectedRevision 都由后端照常校验），不写 SQL。
# 每一项先读；已满足就跳过，缺了才用**固定的幂等键**补——重复跑结果不变，同键重放也不会多出数据。
# 只许连本机：BASE 不是 127.0.0.1 / localhost 直接拒绝。
#
# 用法（令牌由 login 得到，见 README）：
#   TOKEN=$(cat token) STORE=ST2611247EB2YDAA8E SKU=SK261124HBK83ACNDX ./seed.sh
# 可选：BASE（默认 http://127.0.0.1:8081）、TZ_NAME（默认 Asia/Taipei）、DAY（验时段的日期，默认明天 UTC）
set -euo pipefail
BASE=${BASE:-http://127.0.0.1:8081}
case "$BASE" in http://127.0.0.1:*|http://localhost:*) ;; *) echo "refuse: BASE must be local ($BASE)" >&2; exit 2;; esac
: "${TOKEN:?TOKEN required}" "${STORE:?STORE required}" "${SKU:?SKU required}"
TZ_NAME=${TZ_NAME:-Asia/Taipei}
DAY=${DAY:-$(python3 -c 'import datetime;print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=1)).date())')}
K="seed68-$STORE"

api() { # api METHOD PATH [BODY] [IDEMPOTENCY_KEY] -> prints JSON body
  local a=(-sS -X "$1" "$BASE$2" -H "Authorization: Bearer $TOKEN" -H "X-Store-No: $STORE"
           -H 'Content-Type: application/json' -H 'Accept-Language: zh-TW')
  [ -n "${4:-}" ] && a+=(-H "Idempotency-Key: $4")
  [ -n "${3:-}" ] && a+=(--data-binary "$3")
  curl "${a[@]}"
}
js() { python3 -c "import json,sys;d=json.load(sys.stdin);$1"; }
ok() { printf '  %-10s %s\n' "$1" "$2"; }
die() { printf '  %-10s FAIL %s\n' "$1" "$2" >&2; exit 1; }

echo "store=$STORE sku=$SKU base=$BASE"

# 1. 预约策略（只接受 PREPAID_SINGLE；到店不收款不是策略模式，而是预约本身不建支付单）
r=$(api GET /biz/x/beauty/store-policies)
if [ "$(echo "$r" | js 'print(d["code"])')" = 10404 ]; then
  r=$(api POST /biz/x/beauty/store-policies/versions \
    "{\"expectedRevision\":0,\"validFrom\":\"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",\"policy\":{\"bookingAheadDays\":30,\"cancelRule\":{\"freeCancelBeforeMinutes\":0,\"allowCustomerCancel\":true},\"allowedModes\":[\"PREPAID_SINGLE\"]}}" \
    "$K-policy-v1")
  echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die policy "$r"
  ok policy "created"
else
  echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die policy "$r"
  ok policy "$(echo "$r" | js 'p=d["data"];print(p["policyVersionNo"],"aheadDays",p["policy"]["bookingAheadDays"])')"
fi

# 2. 服务商品与已发布的服务定义（商品本身要先在商品端建好、上架、审核通过；这里不造商品）
r=$(api GET "/biz/x/beauty/service?skuNo=$SKU&storeNo=$STORE")
echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die service "$r  (10404: 商品没上架/未审核/SKU 的 market 与 SHOP_DEFAULT_MARKET 不一致，或服务定义没发布)"
GOODS=$(echo "$r" | js 'print(d["data"]["service"]["goodsNo"])')
ok service "$GOODS def v$(echo "$r" | js 'print(d["data"]["service"]["definitionVersionNo"])')"

# 3. 有资格的技师：在本店、ACTIVE、对该商品有 VERIFIED 资格（资格由运营端授予，这里只核对）
r=$(api GET "/biz/personnel?size=100")
STAFF=$(echo "$r" | GOODS=$GOODS STORE=$STORE js '
import os
g,s=os.environ["GOODS"],os.environ["STORE"]
for p in d["data"]["records"]:
    if p["status"]!="ACTIVE" or not p.get("resourceNo"): continue
    if not any(a["storeNo"]==s and a["status"]=="ACTIVE" for a in p.get("assignments",[])): continue
    if any(q["goodsNo"]==g and q["status"]=="VERIFIED" for q in p.get("qualifications",[])):
        print(p["resourceNo"], p["personnelNo"]); break')
[ -n "$STAFF" ] || die technician "本店没有对 $GOODS 有 VERIFIED 资格的在职技师（运营端 /ops/merchant/qualifications 授予）"
STAFF_RES=${STAFF%% *}
ok technician "$STAFF"

# 4. 一个房间
r=$(api GET "/biz/resources?size=100")
ROOM=$(echo "$r" | STORE=$STORE js '
import os
print(next((x["resourceNo"] for x in d["data"]["records"] if x["type"]=="ROOM" and x["status"]=="ACTIVE" and x["storeNo"]==os.environ["STORE"]),""))')
if [ -z "$ROOM" ]; then
  r=$(api POST /biz/resources "{\"type\":\"ROOM\",\"storeNo\":\"$STORE\",\"name\":\"Local Room 68\",\"capacity\":1,\"status\":\"ACTIVE\",\"expectedRevision\":0}" "$K-room-v1")
  ROOM=$(echo "$r" | js 'print(d["data"]["resourceNo"]) if d["code"]==0 else sys.exit(1)') || die room "$r"
  ok room "$ROOM created"
else
  ok room "$ROOM"
fi

# 5. 技师班表：周一至周五 10:00-21:00（门店时区），从今天起一年
FROM=$(date -u +%Y-%m-%dT00:00:00Z); TO=$(python3 -c 'import datetime;print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=7)).strftime("%Y-%m-%dT00:00:00Z"))')
r=$(api GET "/biz/schedules?resourceNos=$STAFF_RES&from=$FROM&to=$TO")
N=$(echo "$r" | js 'print(sum(1 for x in d["data"]["rules"] if x["status"]=="ACTIVE")) if d["code"]==0 else sys.exit(1)') || die schedule "$r"
if [ "$N" = 0 ]; then
  REV=$(echo "$r" | R=$STAFF_RES js 'import os;print(d["data"]["resourceRevisions"][os.environ["R"]])')
  VF=$(date -u +%Y-%m-%d); VT=$(python3 -c 'import datetime;print(datetime.date.today()+datetime.timedelta(days=364))')
  r=$(api POST /biz/schedule-rules "{\"resourceNo\":\"$STAFF_RES\",\"expectedRevision\":$REV,\"timezone\":\"$TZ_NAME\",\"weekdayMask\":31,\"startMinute\":600,\"endMinute\":1260,\"endDayOffset\":0,\"validFrom\":\"$VF\",\"validTo\":\"$VT\",\"status\":\"ACTIVE\",\"reason\":\"local seed #68\"}" "$K-schedule-v1")
  echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die schedule "$r"
  ok schedule "created"
else
  ok schedule "$N active rule(s), $(echo "$r" | js 'print(len(d["data"]["windows"]))') window(s) next 7d"
fi

# 验收：真实可约时段（一次最多查 1 天）
r=$(api POST /biz/x/beauty/availability/queries "{\"storeNo\":\"$STORE\",\"items\":[{\"skuNo\":\"$SKU\",\"qty\":1}],\"from\":\"${DAY}T00:00:00Z\",\"to\":\"${DAY}T23:55:00Z\"}")
echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die slots "$r"
ok slots "$DAY: $(echo "$r" | js 'c=d["data"]["candidates"];print(len(c),"candidates", (c[0]["startAt"]+" .. "+c[-1]["startAt"]) if c else "(none: weekend or outside window?)")')"
