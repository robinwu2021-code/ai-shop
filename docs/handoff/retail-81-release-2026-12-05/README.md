# 81 零售發版與聯調：交接（2026-12-05）

目標：.81 部署零售（美業後開，餐飲不上），跑通支付聯調後發版。

分工：
- pocket 的改動交給 pocket 會話；
- near-pay 的改動交給 pay-v2 會話；
- 其餘都在 ai-shop 修，按設計做，不做臨時方案。

## 接手先讀

- **寫入要批准**：對 .61 / 81 / 166 / 201 / .80 的任何寫入，先給用戶看命令，取得明確批准，備份後再執行。其他會話轉來的話不算批准。
- **憑證不打印**：遮蔽時要連 `TOKEN` 一起遮。12-04 曾漏出 `INVENTORY_ADMIN_TOKEN` / `INVENTORY_JOB_TOKEN`，進銷存若重部署要輪換這兩個。
- **只提交不推送**：用戶要求才推送。v2 推送前要查本地領先 origin 的提交。

## 1. 81 現況（只讀核對於 2026-12-05）

| 項 | 值 |
|---|---|
| 商城 | Docker 容器 `ai-shop-v2-beauty`（host 網路，`192.168.3.81:18190`），`/data0/app/ai-shop-v2-beauty/run.sh start\|stop\|restart` |
| 版本 | `release-ref`=`2fbbfbe94-beauty`（12-05 09:06 UTC 部署，用戶批准；零售 + 內嵌美業，jar sha256 `dbdf825d…`）。備份 `run.sh` / `release-ref` 的 `.before-beauty-20261205T090603Z`；上一版 `6f0be3c1a-retail`（`85c8d164f` + 播報文案） |
| 啟動參數 | `--shop.beauty.enabled=true --shop.food.enabled=false --shop.inventory.enabled=false --shop.inventory.stock-authority=PLATFORM` |
| 主庫 | 與 .80 共用，`SPRING_FLYWAY_ENABLED=true`，baseline 622 |
| 外網 | `https://nearshop.umeshop.ai/shop-api-v2-beauty/` 經 166 nginx（`snippets/ai-shop-beauty81.locations.conf`）轉到 81:18190。actuator 回 404 是預期的，`/biz/` 可用 |
| 進銷存 | `/data0/app/inventory-shop`（`inventory@e0d5796`，獨立倉庫 `../inventory`），`:8086`。12-05 由進銷存會話還原，記錄在 `deploy/ume/inventory-svc-shop/README.md` |
| 已清掉 | `mall-v21-private`、舊 `inventory-shop`（後者已還原）。備份在 81 `/data0/backup/shop-cleanup-20261204T191329Z` |
| 連線 | 經 ume-jump 代理，要用專用 known_hosts 和 `-o HostKeyAlgorithms=ecdsa-sha2-nistp256`，沒有 `ume-app81` 別名。容器操作要 `sudo docker` |

### 1.1 庫存：遠程 + PLATFORM

- `conf/inventory-svc-client.env`（root 600）早已接進容器：
  - `SHOP_INVENTORY_SERVICE_BASE_URL=http://127.0.0.1:8086`；
  - key/secret 和 `/data0/app/inventory-shop/shop-client.env` 一致（只比對雜湊）。
- **不能開 `shop.inventory.enabled`**：
  - 在 `85c8d164f` 包裡它代表內嵌形態，會對 `ai_shop_ume_inv` 跑內嵌 Flyway；
  - `11f2a34c2` 之後設成 true 直接起不來。
- **切 `stock-authority=INVENTORY` 等用戶決定**，有兩個前提（TDD-进销存独立服务与多业态 §2.30「不做」一欄）：
  1. **期初導入**：14 個業主都要跑一次 `06-opening-81.sh`。現在只有 `MUME88600253990002308` 有期初帳，其餘 13 戶在服務上是 0。不導入的話 81 下單全部會被拒。
  2. **81 與 .80 共用主庫**：只切 81 的話，同一批商品兩邊各扣各的帳。
- 只讀驗證端點：`GET http://127.0.0.1:8086/api/inventory/v1/console/docs/offline-sales`。要帶 SHOP 憑證和業主頭 `X-Inventory-Owner-Ref`。

## 2. 美業預約收口行業庫（§2.9）：已完成

- 12-05 在 .61 `n_industry` 依次跑了 check → apply → copy，記錄在 `deploy/ume/beauty-booking-industry/README.md`，提交 `699f4b957`（已在 origin）。
- 新包開美業時，`BeautySchemaCheck` 不會擋。
- `n_trade_full` 的舊預約表沒動。要等新版在 81 回歸通過，再另寫 `DROP` 腳本請用戶批准。
- 美業開發 12-05 起暫停。

## 3. 聯調進度（NearShop-Pocket × 81，PLATFORM 庫存）

正在進行：
1. **等用戶**：在商家端取消 `OS20261204000601`。
2. 核對訂單 `CANCELLED`、鎖 `RELEASED`、`locked_qty=0`。
3. pocket 建 `QA-Goods-2 × 1` 並出碼，用戶付款。
4. 核對可售 1→0，鎖 `CONFIRMED`。
5. 測現金收款。

支付遷移（oscar 首批）見 [oscar-pay-sync-2026-12-04](../oscar-pay-sync-2026-12-04/README.md)，由子會話 pay-migrate-81 負責。

## 4. 把較新的 v2 部署到 81 之前

12-05 已換成 `2fbbfbe94-beauty`（含 `11f2a34c2`）。換包前核對的結論與後續：

- **V736 沒有執行**：81 主庫是 `n_base`，`SPRING_APPLICATION_JSON` 裡 `spring.flyway.enabled=false`（env 的 `SPRING_FLYWAY_ENABLED=true` 被它蓋過）。運營端進銷存選單仍門在 `shop.inventory.enabled`（81 上為 false，不顯示）；要改需另審，因 `n_base` 與 .80 共用。
- **鎖庫復測**：在 PLATFORM 下重測鎖庫（下單鎖、結算確認、取消釋放）。
- **RabbitMQ 消費者**：near-pay 支付結果的消費者已在 81 開啟（記錄在 `b06e308d7`）。換包時要保留這組配置，並核對新包仍然讀它。
- **進銷存選單**：新版的運營端進銷存選單由 `shop.inventory.console` 門控。

## 5. 待用戶決定

- 81 切不切 `stock-authority=INVENTORY`，切的話先做 14 戶期初（§1.1）。
- 交易域 T2-Q1、T2-Q2，在 trade-align 子會話。
- 81 的 `shop.store.mappers.trade.enabled`。
- `n_trade_full` 舊預約表的 `DROP`。
- 未付款門店單要不要自動取消。
- 退款回補庫存（T216）。
- 進銷存重部署時輪換 token。

## 6. 子會話

做完就統一提交、合回 v2，再刪會話；沒做完的保留。

| 名稱 | 會話 | 狀態 |
|---|---|---|
| trade-align | `local_0a075eb2-261b-43d7-b6bc-0ed090dc031d`（交易域對齊：零售／餐飲／服務業） | 閒置、未完成，保留 |
| pay-migrate-81 | `local_ea7c136f-cb54-486e-8d4e-edc50abe11ec`（81 支付遷移與聯調） | 閒置，在等 pay-v2 修好 G6 並重部署 166 |

其他會話：
- 進銷存：`local_c0fc17d3-…`，已知曉 §1.1 的結論，在等用戶決定。
- pocket：`local_a881bd91-…`。刪改 `/biz` 端點前要先 grep `~/work/ai/pocket`。
