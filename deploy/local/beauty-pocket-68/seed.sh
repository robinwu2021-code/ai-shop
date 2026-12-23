#!/usr/bin/env bash
# 本机美业联调种子（issue #68）：预约策略 / 一个房间 / 一个有资格的技师 / 班表 / 一个已发布服务。
#
# 只走商户端接口（权限码、Idempotency-Key、expectedRevision 都由后端照常校验），不写 SQL。
# 每一项先读；已满足就跳过，缺了才用**固定的幂等键**补——重复跑结果不变，同键重放也不会多出数据。
# 只许连本机：BASE 不是 127.0.0.1 / localhost 直接拒绝。
#
# 用法（令牌由 login 得到，见 README）：
#   TOKEN=$(cat token) STORE=ST2611247EB2YDAA8E SKU=SK261124HBK83ACNDX ./seed.sh
# 可选：BASE（默认 http://127.0.0.1:8081）、TECH（技师的人员号，默认本店第一位在职技师）、DAY（验时段的日期，默认明天 UTC）
set -euo pipefail
BASE=${BASE:-http://127.0.0.1:8081}
case "$BASE" in http://127.0.0.1:*|http://localhost:*) ;; *) echo "refuse: BASE must be local ($BASE)" >&2; exit 2;; esac
: "${TOKEN:?TOKEN required}" "${STORE:?STORE required}" "${SKU:?SKU required}"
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

# 3. 技师：本店在职的第一位（TECH 可指定人员号）；会做这个商品，没有就补上（整组替换，先读再带上原有的）
TECH=${TECH:-$(api GET "/biz/personnel?size=100" | STORE=$STORE js '
import os
s=os.environ["STORE"]
print(next((p["personnelNo"] for p in d["data"]["records"] if p["status"]=="ACTIVE" and any(
    a["storeNo"]==s and a["status"]=="ACTIVE" and "TECHNICIAN" in a.get("positions",[]) for a in p.get("assignments",[]))),""))')}
[ -n "$TECH" ] || die technician "本店没有在职技师（先在 /biz/personnel 建一位）"
r=$(api GET "/biz/x/beauty/skill/list?personnelNo=$TECH")
BODY=$(echo "$r" | GOODS=$GOODS TECH=$TECH js '
import os
v=d["data"]; g=os.environ["GOODS"]; held=sorted({x["goodsNo"] for x in v["skills"]})
print("" if g in held else json.dumps({"personnelNo":os.environ["TECH"],"expectedRevision":v["revision"],"goodsNos":held+[g]}))') || die skill "$r"
if [ -n "$BODY" ]; then
  r=$(api POST /biz/x/beauty/skill/update "$BODY")
  echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die skill "$r"
fi
ok technician "$TECH can do $GOODS"

# 4. 一个房间（新建就全周全天可用）
r=$(api GET /biz/x/beauty/resource/list)
ROOM=$(echo "$r" | js 'print(next((x["resourceNo"] for x in d["data"] if x["type"]=="ROOM" and x["status"]=="ACTIVE"),""))') || die room "$r"
if [ -z "$ROOM" ]; then
  r=$(api POST /biz/x/beauty/resource/create '{"type":"ROOM","name":"Local Room 68","capacity":1}' "$K-room-v2")
  ROOM=$(echo "$r" | js 'print(d["data"]["resourceNo"]) if d["code"]==0 else sys.exit(1)') || die room "$r"
  ok room "$ROOM created"
else
  ok room "$ROOM"
fi

# 5. 技师班表：周一至周五 10:00-21:00（门店时区）
r=$(api GET "/biz/x/beauty/schedule/get?personnelNo=$TECH")
N=$(echo "$r" | js 'print(len(d["data"]["rules"])) if d["code"]==0 else sys.exit(1)') || die schedule "$r"
if [ "$N" = 0 ]; then
  REV=$(echo "$r" | js 'print(d["data"]["revision"])')
  r=$(api POST /biz/x/beauty/schedule/update "{\"personnelNo\":\"$TECH\",\"expectedRevision\":$REV,\"rules\":[{\"weekdays\":[1,2,3,4,5],\"start\":\"10:00\",\"end\":\"21:00\"}]}")
  echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die schedule "$r"
  ok schedule "created"
else
  ok schedule "$N rule(s)"
fi

# 验收：真实可约时段（一次最多查 1 天）
r=$(api POST /biz/x/beauty/availability/queries "{\"storeNo\":\"$STORE\",\"items\":[{\"skuNo\":\"$SKU\",\"qty\":1}],\"from\":\"${DAY}T00:00:00Z\",\"to\":\"${DAY}T23:55:00Z\"}")
echo "$r" | js 'sys.exit(0 if d["code"]==0 else 1)' || die slots "$r"
ok slots "$DAY: $(echo "$r" | js 'c=d["data"]["candidates"];print(len(c),"candidates", (c[0]["startAt"]+" .. "+c[-1]["startAt"]) if c else "(none: weekend or outside window?)")')"
