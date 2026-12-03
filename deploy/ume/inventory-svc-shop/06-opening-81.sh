#!/bin/bash
# 第 7 步（.81）：把舊內嵌庫裡唯一有數據的商家搬到服務上（2026-12-03 用戶定：期初數量用商城現庫存）。
# 數據來源（只讀查得，2026-12-03 15:3xZ）：
#   物料：ai_shop_ume_inv 業主 MUME88600253990002308 的 3 個物料（SKU 映射 AISHOP）
#   數量：n_trade_v2.prd_store_sku.sellable_qty（store_no 空 = 商家級 → 服務默認庫位；有店號 → 該店庫位）
# 走服務的正常接口（與商城投影、商家後台同一條路）：PUT items/by-ref 建物料；console 期初入庫（INIT）過賬。
# 用法：sudo env "PATH=$PATH" bash 06-opening-81.sh plan|apply|verify
#   plan   只打印要做的事，不調接口
#   apply  建物料 + 期初入庫並過賬（物料 upsert 冪等；入庫重跑會再入一次，所以先查服務上已有沒有在庫，非 0 就停）
#   verify 後端驗證線下賣出：賣 1 → 列表 → 撤銷 → 重複撤銷 400 → 同鍵重發只扣一次 → 再撤銷；淨變化 0，留 4 張單據
set -euo pipefail
B=/data0/app/inventory-shop; E=$B/shop-client.env; A=${1:-plan}
OWNER=MUME88600253990002308; ACTOR=OPS:migration-20261203
API=http://127.0.0.1:8086/api/inventory/v1
g() { grep -E "^$1=" $E | cut -d= -f2-; }
AUTH="Authorization: Bearer $(g INVENTORY_CLIENT_APP_KEY):$(g INVENTORY_CLIENT_APP_SECRET)"
call() { # method path [body] [key] → 打印 HTTP 碼與響應體
  local m=$1 p=$2 b=${3:-} k=${4:-K-$(cat /proc/sys/kernel/random/uuid)}
  curl -s -o /tmp/inv-resp -w "%{http_code}" -X "$m" "$API$p" -H "$AUTH" -H "X-Inventory-Owner-Ref: $OWNER" \
    -H "X-Inventory-Actor: $ACTOR" -H "Idempotency-Key: $k" -H "Content-Type: application/json" ${b:+--data "$b"}
  echo " $(head -c 300 /tmp/inv-resp)"; rm -f /tmp/inv-resp
}
ITEMS=(
  "SK261121KBHWDAE4R5|QA Storage Box 1121"
  "SK2611234V0J24JKN4|Test Tissue"
  "SK2611245JN6X8R8H8|QA-Var"
)
# 門店號|SKU|數量（門店號空 = 商家級）
STOCK=(
  "|SK261121KBHWDAE4R5|8"
  "|SK2611234V0J24JKN4|20"
  "|SK2611245JN6X8R8H8|5"
  "STUME12517541085359112192|SK2611234V0J24JKN4|18"
)
itemid() { call GET "/console/stock/item-by-sku?skuNo=$1" | sed -E 's/.*"itemId":"([^"]+)".*/\1/'; }
onhand() { call GET "/console/stock/item-by-sku?skuNo=$1" | sed -E 's/.*"onHand":([0-9-]+).*/\1/'; }

case "$A" in
plan)
  for i in "${ITEMS[@]}"; do echo "建物料 PUT /items/by-ref/${i%%|*}  name=${i#*|} baseUom=PIECE QUANTITY"; done
  for s in "${STOCK[@]}"; do IFS='|' read -r st sku q <<<"$s"; echo "期初入庫 INIT storeRef=${st:-（商家級/默認庫位）} $sku × $q 並過賬"; done ;;
apply)
  for i in "${ITEMS[@]}"; do sku=${i%%|*}; name=${i#*|}
    echo -n "物料 $sku: "; call PUT "/items/by-ref/$sku" "{\"name\":\"$name\",\"baseUom\":\"PIECE\",\"trackingMode\":\"QUANTITY\"}" "item-init-$sku"; done
  for i in "${ITEMS[@]}"; do sku=${i%%|*}; h=$(onhand $sku); [ "$h" = "0" ] || { echo "$sku 服務上已有在庫 $h，停止（防重複入庫）"; exit 1; }; done
  for st in "" STUME12517541085359112192; do
    lines=""; for s in "${STOCK[@]}"; do IFS='|' read -r s2 sku q <<<"$s"; [ "$s2" = "$st" ] || continue
      lines="$lines{\"itemId\":\"$(itemid $sku)\",\"qty\":$q},"; done
    body="{\"sourceType\":\"INIT\",\"remark\":\"期初：商城现库存 2026-12-03\",\"lines\":[${lines%,}]}"
    echo -n "期初入庫 ${st:-商家級}: "; r=$(call POST "/console/docs/inbounds${st:+?storeRef=$st}" "$body"); echo "$r"
    no=$(echo "$r" | sed -E 's/.*"no":"([^"]+)".*/\1/'); echo -n "過賬 $no: "; call POST "/console/docs/inbounds/$no/post"
  done
  for i in "${ITEMS[@]}"; do sku=${i%%|*}; echo "$sku 在庫 $(onhand $sku)"; done ;;
verify)
  ST=STUME12517541085359112192; SKU=SK2611234V0J24JKN4; K=verify-$(date -u +%Y%m%dT%H%M%SZ)
  echo "賣出前在庫 $(onhand $SKU)"
  body="{\"lines\":[{\"skuNo\":\"$SKU\",\"qty\":1}],\"remark\":\"后端验证 §2.26\"}"
  echo -n "1 賣出: "; r=$(call POST "/console/docs/offline-sales?storeRef=$ST" "$body" "$K"); echo "$r"
  doc=$(echo "$r" | sed -E 's/.*"no":"([^"]+)".*/\1/'); echo "賣出後在庫 $(onhand $SKU)"
  echo -n "2 同鍵重發: "; call POST "/console/docs/offline-sales?storeRef=$ST" "$body" "$K"; echo "重發後在庫 $(onhand $SKU)"
  echo -n "3 同鍵換內容: "; call POST "/console/docs/offline-sales?storeRef=$ST" "{\"lines\":[{\"skuNo\":\"$SKU\",\"qty\":2}]}" "$K"
  echo -n "4 當天列表: "; call GET "/console/docs/offline-sales?storeRef=$ST"
  echo -n "5 撤銷: "; call POST "/console/docs/offline-sales/$doc/revoke?storeRef=$ST"; echo "撤銷後在庫 $(onhand $SKU)"
  echo -n "6 重複撤銷: "; call POST "/console/docs/offline-sales/$doc/revoke?storeRef=$ST" ;;
esac
