#!/bin/bash
# 第 8 步（.81）：用商城現有商品在服務上建賬（2026-12-03 用戶定「改用現有商品建賬」；TDD-进销存独立服务与多业态 §2.27 T17.2）。
# 背景：切遠程（11:26Z）前建的商品沒投影到服務；06 腳本搬的是 n_trade_v2 的舊物料（3 個，保留不刪），而 81 商城讀 n_trade_full。
# 數據來源（只讀查得，2026-12-03）：n_trade_full，主體 MUME88600253990002308
#   QA-Goods-1 G261203NS9H3AD18M、QA-Goods-2 G261203WAK1S1CK19：分類 CAT220（STANDARD → NORMAL）、inv_mode INHERIT、店級分類行 inv_managed 空
#   → 生效為「記庫存」（平台默認），要建賬
#   數量：prd_store_sku.sellable_qty，門店 ST2611210W463ZZ12A
# 物料名稱 / attributes 與遠程投影（ServiceItemProjectionConsumer）同一規則：標題 · 規格；條碼、規格進 attributes；計量單位不傳（sale_unit 空）
# 用法：sudo env "PATH=$PATH" bash 07-goods-items-81.sh plan|apply
#   plan   只讀：打印要做的事，並查服務上這 3 個 SKU 現在有沒有賬
#   apply  建物料（upsert 冪等）+ 期初入庫（INIT）並過賬；入庫前任一 SKU 在庫非 0 就停（防重複入庫）
set -euo pipefail
B=/data0/app/inventory-shop; E=$B/shop-client.env; A=${1:-plan}
OWNER=MUME88600253990002308; ACTOR=OPS:migration-20261203; STORE=ST2611210W463ZZ12A
API=http://127.0.0.1:8086/api/inventory/v1
g() { grep -E "^$1=" $E | cut -d= -f2-; }
AUTH="Authorization: Bearer $(g INVENTORY_CLIENT_APP_KEY):$(g INVENTORY_CLIENT_APP_SECRET)"
call() { # method path [body] [key] → 打印 HTTP 碼與響應體
  local m=$1 p=$2 b=${3:-} k=${4:-K-$(cat /proc/sys/kernel/random/uuid)}
  curl -s -o /tmp/inv-resp -w "%{http_code}" -X "$m" "$API$p" -H "$AUTH" -H "X-Inventory-Owner-Ref: $OWNER" \
    -H "X-Inventory-Actor: $ACTOR" -H "Idempotency-Key: $k" -H "Content-Type: application/json" ${b:+--data "$b"}
  echo " $(head -c 300 /tmp/inv-resp 2>/dev/null)"; rm -f /tmp/inv-resp
}
# SKU|名稱|規格|條碼|門店期初
ITEMS=(
  "SK261203KVJFGTAXQZ|QA-Goods-1 · Red|Red|4710088412345|10"
  "SK261203CB31H4T25W|QA-Goods-1 · Blue|Blue|4710088412352|0"
  "SK2612032JMF50SWSR|QA-Goods-2||4710088412369|2"
)
itemid() { call GET "/console/stock/item-by-sku?skuNo=$1" | sed -E 's/.*"itemId":"([^"]+)".*/\1/'; }
onhand() { call GET "/console/stock/item-by-sku?skuNo=$1" | sed -E 's/.*"onHand":([0-9-]+).*/\1/'; }
attrs() { local spec=$1 bc=$2; if [ -n "$spec" ]; then echo "{\"specText\":\"$spec\",\"barcode\":\"$bc\"}"; else echo "{\"barcode\":\"$bc\"}"; fi; }

case "$A" in
plan)
  for i in "${ITEMS[@]}"; do IFS='|' read -r sku name spec bc q <<<"$i"
    echo "建物料 PUT /items/by-ref/$sku  name=$name trackingMode=QUANTITY attributes=$(attrs "$spec" "$bc")"
    echo -n "  服務上現狀: "; call GET "/console/stock/item-by-sku?skuNo=$sku"; done
  echo "期初入庫 INIT storeRef=$STORE：$(for i in "${ITEMS[@]}"; do IFS='|' read -r sku n s b q <<<"$i"; [ "$q" = 0 ] || echo -n "$sku×$q "; done)並過賬（數量 0 的不入）" ;;
apply)
  for i in "${ITEMS[@]}"; do IFS='|' read -r sku name spec bc q <<<"$i"
    a=$(attrs "$spec" "$bc"); a=${a//\"/\\\"}
    echo -n "物料 $sku: "; call PUT "/items/by-ref/$sku" "{\"name\":\"$name\",\"trackingMode\":\"QUANTITY\",\"attributes\":\"$a\"}" "goods-init-$sku"; done
  for i in "${ITEMS[@]}"; do sku=${i%%|*}; h=$(onhand $sku); [ "$h" = "0" ] || { echo "$sku 服務上已有在庫 $h，停止（防重複入庫）"; exit 1; }; done
  lines=""; for i in "${ITEMS[@]}"; do IFS='|' read -r sku n s b q <<<"$i"; [ "$q" = 0 ] && continue
    lines="$lines{\"itemId\":\"$(itemid $sku)\",\"qty\":$q},"; done
  body="{\"sourceType\":\"INIT\",\"remark\":\"期初：商城现有商品 2026-12-03\",\"lines\":[${lines%,}]}"
  echo -n "期初入庫 $STORE: "; r=$(call POST "/console/docs/inbounds?storeRef=$STORE" "$body"); echo "$r"
  no=$(echo "$r" | sed -E 's/.*"no":"([^"]+)".*/\1/'); echo -n "過賬 $no: "; call POST "/console/docs/inbounds/$no/post"
  for i in "${ITEMS[@]}"; do sku=${i%%|*}; echo "$sku 在庫 $(onhand $sku)"; done ;;
esac
