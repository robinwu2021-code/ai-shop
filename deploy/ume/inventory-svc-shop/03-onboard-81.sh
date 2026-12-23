#!/bin/bash
# 第 3 步（在 .81 上执行）：签 SHOP 系统凭证、给商家开业主。口令与凭证只在本机文件里流转，不打印。
#   bash 03-onboard-81.sh credential               # 签系统凭证 → $B/shop-client.env（600），交给商品订单域配 shop-app
#   bash 03-onboard-81.sh owner <商家号> <名称>     # 开一个业主（写入方即 SVC）并装 SHOP 档案
# 新商家开账 runbook：商家在平台建好后，运营执行一次 owner 子命令。商城建第一个商品时也会自己开（TDD-新商家库存开账与商品补投），已有的账本不动。
set -euo pipefail
B=/data0/app/inventory-shop; U=http://127.0.0.1:8086/api/inventory/admin/v1
TOKEN=$(grep '^INVENTORY_ADMIN_TOKEN=' $B/inventory.env | cut -d= -f2-)
ACTOR=${ACTOR:-ops-$(whoami)}
H=(-sS -H "X-Inventory-Admin-Token: $TOKEN" -H "X-Inventory-Actor: $ACTOR" -H 'Content-Type: application/json')
umask 077

case "${1:-}" in
  credential)
    [ -e $B/shop-client.env ] && { echo "$B/shop-client.env 已存在，停止（重签会多出一把有效凭证；要换先吊销旧的）"; exit 1; }
    R=$(curl "${H[@]}" -X POST $U/systems/SHOP/credentials -d '{"name":"shop-app-ume81","capabilities":["RESERVATION"]}')
    python3 -c '
import json,sys; d=json.loads(sys.argv[1])
print("INVENTORY_CLIENT_BASE_URL=http://127.0.0.1:8086")
print("INVENTORY_CLIENT_APP_KEY="+d["appKey"]); print("INVENTORY_CLIENT_APP_SECRET="+d["appSecret"])
print("# credentialId="+d["credentialId"])' "$R" > $B/shop-client.env
    chmod 600 $B/shop-client.env; unset R
    echo "已签发；凭证写在 $B/shop-client.env（600）。键名以 shop-app 远程适配器为准，由商品订单域改名接入。" ;;
  owner)
    REF=${2:?商家号}; NAME=${3:?名称}
    R=$(curl "${H[@]}" -X POST $U/owners -d "$(python3 -c 'import json,sys;print(json.dumps({"systemCode":"SHOP","externalRef":sys.argv[1],"name":sys.argv[2]}))' "$REF" "$NAME")")
    OID=$(python3 -c 'import json,sys;print(json.loads(sys.argv[1]).get("ownerId",""))' "$R")
    [ -n "$OID" ] || { echo "开业主失败：$R"; exit 1; }
    python3 -c 'import json,sys;print(json.dumps({"profile":json.load(open(sys.argv[1])),"reason":"SHOP 默认档案"}))' \
      "$(dirname "$0")/profile-shop.json" > /tmp/inv-profile.$$.json
    curl "${H[@]}" -o /dev/null -w "业主 $OID 档案 %{http_code}\n" -X PUT $U/owners/$OID/profile -d @/tmp/inv-profile.$$.json
    rm -f /tmp/inv-profile.$$.json ;;
  *) echo "用法：$0 credential | owner <商家号> <名称>"; exit 2 ;;
esac
