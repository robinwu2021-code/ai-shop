# ai-shop 移除內嵌商城、改用 platstore

狀態：2026-12-16 兩邊代碼已改完並合入各自的 `main`（ai-shop `72c3b97e2`，platstore `daa4f7f`）。`svc-client:0.1.1-SNAPSHOT` 已發布，.80 有一個測試實例。**.81 沒有切換**，生產庫與它的 Nacos 配置都沒有動。驗證結果見 §10，切換與回退的演練見[演練方案](./演練方案-商城切換與回退.md)。

> **.81 的修補包從 `v2` 打，不要從 `main` 打。** 2026-12-16 用戶要求把本文的替換合入 `main`，所以 `main` 打出的包已沒有內嵌商城；.81 還沒切到 platstore，用了它商城與收款方式設置會不可用。`v2`（`f2c4f2a82` 或更新）仍含內嵌商城，並已有三個收款修補和狀態日誌修復 `b4833d33b`，切換 .81 之前不要把 `main` 合進 `v2`；`main` 上的修補逐個揀過去。`main` 最後一個含內嵌商城的提交是 `e35d861d1`。建表、配置、部署、切換 .81 仍要用戶另行批准。

**要求（用戶，2026-12-16）：** 「所有需要platstore，都通過nacos的到platstore的接口，清理掉那內置的商城，然後打包上線」。因此不保留內嵌模式，也不再按門店選擇執行方；下方案單、套餐購買與退款、商城頁面都改走 platstore，不是停用。

核對對象是 platstore 倉庫 `v2-1`（`5288883`）與 `codex/platstore-ops-gateway`（`0cd46b0`）。結論來自讀代碼，寫明「實測」的除外。

## §1 結論

- **內嵌商城已從 ai-shop 移除。** 凡是要用商城的地方都改調 platstore，地址經 Nacos 服務名取得，服務名可配。缺的接口已在 platstore 補齊（§3）。
- **platstore 停機不影響已開通的門店。** 門店授權與端准入留在 ai-shop 的平台庫；訂單、刷卡、登入不依賴商城（§5）。
- **不新增 ai-shop 的表，不刪任何表。**
- **正式 platstore 已於 2026-12-17 部署在 .80**（`192.168.3.80:18388`，Nacos `DEFAULT_GROUP`，連 `n_mall`），資料是當天從 `n_base` 複製的快照，.81 還沒有用它。
- **.81 還不能切換：** 切換與回退步驟要按 `n_mall` 重寫並演練；.81 要配兩把簽名密鑰；切換時要停機再複製一次資料（§7）。
- **Nacos 現況**（用戶提供，2026-12-16）：服務名 `platstore`，namespace `public`，`PLATSTORE_80_TEST`（18380，只有查單）與 `PLATSTORE_CATALOG_UAT`（18381，只有目錄）。兩個都不是完整的交易實例，不能直接拿來用。
- **付費方案仍然沒開。** 與移除前一樣只受理 0 元單，付費要另等 near-pay 的平台收款接口。

## §2 刪、留、改

### 不是商城，不動

`backend-plugins/shop-commerce-integration`（外部渠道接入，餐飲與零售插件在用）和 `shop-retail-commerce`，不依賴 `backend/commerce`。

### 已刪除

| 範圍 | 內容 |
|---|---|
| `backend/commerce` | 目錄、訂單、訂閱、線下付款、退款、履約、恢復的領域與持久化，全部商城遷移腳本、`CommerceMigrationRunner`、80 個不再用到的對外類型及其測試 |
| 商城 HTTP 控制器的內嵌實現 | 網址、權限碼、審批不變，控制器驗完權限後原樣轉發（`MallHttpSupport`） |
| 網關 | 按門店選執行方的路由、`ShopMallRecoveryJob`、`ShopMallCheckoutReadiness`、`ShopMallEvidenceMediaRefs`、`ShopStoreRelinkAuthority` |
| `GET /biz/stores/{預覽店}/mall/products` | 試點用的預覽接口；Pocket、B App 都沒有調用。正式商品接口不變 |
| 配置 | `shop.commerce.mall.provider.*`、`shop.job.mall-recovery.cron` |

庫裡的表全部保留：上一個包回退後還要讀。

### 留下

| 能力 | 原因 |
|---|---|
| 端准入：`EndAccessService`、`CommerceEndContextService`、`CommerceRoutePolicy`、`JdbcPlatformEndAccessRepository`、`JdbcPlatformEndGrantStore` 及其依賴，共 40 個類 | 只讀寫平台庫，停機時必須可用。**V4 的 `mch_store_end_grant_revision` 仍要**，授權落庫時用它防止舊版本覆蓋新版本 |
| `InternalPlatstoreHostController`、`PlatstoreHostGuard` | platstore 回調收款、庫存、憑證、授權 |
| `ShopMallConfiguration` 裡的付款、收款、庫存、憑證、部署登記端口 | 回調的實際執行者 |
| `commerce-api` 裡留下的類用到的類型 | `shop-merchant` 等直接依賴。兩個倉庫用同一個 Maven 坐標，ai-shop 這份改名發布，避免互相覆蓋 |
| `ShopMallAuthority`、`ShopCommerceActorAdapter`、`ShopCommerceStoreAdapter`、審批 | 登入、權限、審批屬於宿主 |
| `PlatstoreMallClient`、路由 | 唯一出口 |
| `EntityPlanPurchaseServiceImpl` 的主體部分、`mch_entity_plan` | 主體額度在平台庫 |

- 端准入不拆成獨立模組：`commerce-api`、`commerce-core` 是具名模組，同名包拆不開（實測編譯失敗）。
- **端准入固定查平台庫。** 以前要配了 `shop.modules.mall.datasource` 才查平台庫，否則讀訂閱表；後一條路已刪。
- 回調時不再讀本地訂單表核對「訂單屬於這家店」，改為核對簽名裡的門店；缺門店的訂單類回調一律拒絕（§9 D5）。
- 商城憑證（`MALLPAY`）永不被媒體清理刪掉：哪些憑證在用只有 platstore 知道。
- `commerce_event_inbox` 繼續用作建分店防重，表名與內容不變，回退後舊包照樣認得。

## §3 入口對照表

ai-shop 側所有內部調用用 `SERVICE` 身份簽名，路徑都在 `/internal/platform-mall/v1` 下。

| # | ai-shop 入口 | platstore 接口 |
|---|---|---|
| 1 | Pocket、B App：商品、報價、下單、訂單、退款、線下付款（`/biz/stores/{storeNo}/mall/**`） | 同一網址轉發 |
| 2 | 運營端訂單、發貨、退款、核款、收款配置、目錄與方案發布（`/ops/biz-mall/**`、`/ops/business-types`、`/ops/business-ends`、`/ops/industry-plans`）、增授與撤回（`/ops/stores/{storeNo}/subscription/**`） | 同一網址轉發；不屬於某家店的請求門店位置填 `_TENANT` |
| 3 | 快速開店、開分店、運營審核建店 | `stores/{store}/provision`，按門店號冪等 |
| 4 | 門店換主體 | `queries/subscription-facts`、`stores/{store}/relink` |
| 5 | 經營類型、套餐、功能矩陣、建店選項 | `queries/business-types`、`plans`、`store-setup-types` |
| 6 | 門店上下文、訂閱、權益、功能入口、`/biz/store/plan-status` | `queries/store-context` |
| 7 | 主體套餐：報價、下單、核款、退款 | `stores/{store}/entity-plan/{operation}` |
| 8 | 主體套餐：讀取 | `queries/entity-plan/{order,offer,receipt,refunded,reversal-delivered,records,cash-refunds,states}` |
| 9 | 運營報表 `/ops/platform-mall/orders`、按單號找門店 | `queries/orders/{search,locate}` |
| 10 | 核款與退款審批的內容 | `queries/approval/{offline,refund}` |
| 11 | 主體註銷前查付費門店 | `queries/paid-stores` |
| 12 | 交接操作 `/internal/…/provider` | `writers/{store}` |
| 13 | 收款、庫存、憑證、授權、開業 | platstore 回調 ai-shop 的 `InternalPlatstoreHostController` |

恢復任務與商城建表都歸 platstore：前者由它定時執行，後者用 `--migrate-mall` 啟動參數執行後退出。

## §4 寫入代數契約

platstore 自己管理每家店的寫入歸屬，ai-shop 不再發送代數。規則：

- 沒有歸屬行的新店由 platstore 建立，執行方固定為 `PLATSTORE`。
- 已是 `EMBEDDED` 的門店一律拒絕寫入，不自動改；暫停中的門店返回 `MALL_WRITER_DRAINING`。
- 交接（查看、暫停、恢復、切換、查在途）經 `writers/{store}`，ai-shop 的交接入口只做獨立憑證校驗後轉發。

所以現有門店在切換前都要先交接，這是改庫，另行批准（§7）。

## §5 platstore 不可用時

| 場景 | 行為 |
|---|---|
| POS、KDS 等已開通的端 | 不受影響，只查平台庫 |
| 新開門店 | 先建店並提交，提交後再通知 platstore；失敗不影響建店。之後第一次讀門店上下文，或未開業的店第一次進商城時，自動補開通，只補一次 |
| 門店換主體 | 查不到付費情況就不開始；本地已換、商城還沒換時停在 `LOCAL_COMMITTED` / `MALL_RESULT_UNKNOWN`，**不通知收款服務完成**，恢復後續做 |
| 經營類型 | 返回上次讀到的內容；從沒讀到過則 503 |
| 套餐、訂閱、下單、核款、退款、報表 | 503，不返回空列表。沒有實例或沒配密鑰為 `DEPLOYMENT_UNAVAILABLE`，網路錯誤為 `CHECK_UNAVAILABLE` |
| 門店上下文與功能入口 | 宿主欄位照常，權益取平台庫已落地的授權，`subscription` 為空（§9 D4） |
| 寫請求超時 | 結果未知，用原操作號查詢，不換號重試 |
| 主體註銷 | 查不到就停止 |

Pocket 與 B App 對空訂閱的處理已讀代碼確認：Pocket 用可空讀取，B App 的商城頁把訂閱當可缺資料；都不會崩潰。手機上沒有實測。

## §6 .81 配置清單（只列鍵名）

| 位置 | 鍵 | 說明 |
|---|---|---|
| ai-shop | `shop.nacos.enabled`、`shop.nacos.discovery.services.PLATSTORE` | 只需開 `enabled`。服務名預設就是 `platstore`（2026-12-17 起寫在 `application.yml`），改名才用環境變量 `SHOP_NACOS_DISCOVERY_SERVICES_PLATSTORE` 覆蓋 |
| ai-shop | `shop.nacos.group` | **全部服務共用一個分組。** .81 用 `DEFAULT_GROUP`（PAY、INVENTORY、OPSKIT 都在），不能為 platstore 改掉。建議 platstore 登記到 `DEFAULT_GROUP`，不改代碼；備選是讓 ai-shop 支持按服務指定分組（§9 D6） |
| ai-shop | `shop.commerce.mall.gateway-signing-key` | 與 platstore 的 `platstore.gateway.signing-key` 一致 |
| ai-shop | `shop.commerce.mall.host-signing-key` | 與 platstore 的 `platstore.trade.host-signing-key` 一致，且不同於上一把 |
| ai-shop | `shop.services.targets.PLATSTORE` | 不配。Nacos 找不到時會回落到這個地址，配了就繞過 Nacos |
| ai-shop | 保留 `accepted-deployments` | 登記哪些端的版本可用，platstore 授權時經 `deployment/verified` 回調查詢。它不是端准入（端准入查授權表） |
| platstore | `platstore.catalog.required-ends`、`platstore.catalog.accepted-deployments` | `required-ends` 只在發布套餐時使用，隨目錄管理移到 platstore。ai-shop 的 `shop.commerce.mall.required-ends` 已於 2026-12-17 刪除，舊配置留著不影響啟動 |
| ai-shop | 可刪：`shop.commerce.mall.provider.*`、`shop.commerce.preview.*`、`shop.job.mall-recovery.cron`、`shop.modules.mall.datasource` 及其數據源 | 已沒有代碼讀取。**觀察期內先留著，回退時舊包要用** |
| ai-shop | 保留 `commerce.store-creation.enabled`、`commerce.catalog.enabled`（運營端「門店行業」頁的開關）、`commerce.access.*` | `commerce.enabled`、`commerce.mall.{enabled,http.enabled,payment.enabled,offline.enabled}` 先保留：留下的路由、主體套餐、審批都以它們為裝配條件 |
| platstore | `shop.nacos.enabled`、`shop.nacos.server-addr`、`shop.nacos.namespace`、`shop.nacos.group` | 缺一就起不來或不登記 |
| platstore | `commerce.mall.payment.platform-merchant-no`、`commerce.mall.payment.routes` | `routes` 只填 `INTERNAL:ZERO`，不能含 `OFFLINE:*` |
| platstore | `commerce.mall.offline.profile-no` | 即使只受理 0 元單也要填，缺了起不來（聯測發現） |
| platstore | `platstore.catalog.{enabled,foundation-url,foundation-username,foundation-password}` | 目錄管理用，帳號要能寫 `sys_dict_item` |
| platstore | `shop.nacos.register.ip` | 必須是 .81 能連到的地址。目錄測試實例登記的是 `127.0.0.1` |
| platstore | `SPRING_PROFILES_ACTIVE=store-trade`、`platstore.trade.mall.*`、`platstore.trade.foundation.*`、`spring.datasource.*` | 商城寫庫、交易用的目錄只讀帳號、報表只讀帳號 |
| platstore | `platstore.trade.host-url` | 回調 ai-shop 的內網地址。.81 不登記 Nacos，要填固定地址 |
| platstore | `PLATSTORE_MIGRATE_URL`、`PLATSTORE_MIGRATE_USERNAME`、`PLATSTORE_MIGRATE_PASSWORD` | 只在執行 `--migrate-mall` 時用，要有建表權限 |
| platstore | `platstore.trade.recovery.enabled`、`platstore.trade.recovery.delay-ms` | 切換期間先關，驗證後再開 |

同一個 `platstore` 服務名在 ai-shop 使用的分組下不能混著只讀實例與交易實例，否則請求會落到不支持的實例。

## §7 資料與回退

> **2026-12-17 用戶改定：platstore 直接連 `n_mall`，不先連 `n_base`。** 商城資料從 `n_base` 複製過去，`n_base` 保持不動；另外只讀 `n_base.sys_dict_item`。腳本與順序在 platstore 倉庫 `deploy/formal/`。本節下面寫的「資料不搬」「切換後再搬」以及按店切歸屬的切換順序，都以兩邊共用 `n_base` 為前提，**已不適用**，要在第二輪演練前重寫。

- **.81 的資料不搬。** platstore 直接用 .81 現在的商城庫：`n_base` 裡的 30 張表（[tables.tsv](../../deploy/ume/n-mall-split/tables.tsv) 的 `move` 行），加 3 張歸屬表和行業目錄用的 `sys_dict_item`，用只能存取這些表的帳號。
- **.80 與 .81 共用 `n_base`。** 歸屬檢查只擋得住認得歸屬表的程序。切換前要確認 .80、166 上的 ai-shop 沒有在寫這些表，否則兩邊同時寫。
- 沒配商城數據源的環境（本機、測試）用的是另一套舊表結構，platstore 讀不了，要另外建庫。
- 空的 platstore 庫不能用：現有訂閱、訂單會全部不見。
- [n_base → n_mall 搬庫](审查单-商城从n_base搬到n_mall-2026-12-15.md)暫停。切換後再搬，ai-shop 不用改，但現有腳本要重寫：它遇到歸屬表會停，`V2` 的回填也會丟掉已切換的歸屬。搬庫之後上一個包不能直接回退，所以放在觀察期結束後。`n_mall` 現有的表不歸檔，先查清 `uat-v2-1-init` 是否屬於 platstore 測試。
- **切換與回退順序**以[演練方案](./演練方案-商城切換與回退.md)為準：舊包運行中逐店切到 `PLATSTORE`，換成新包，補切中間新開的店；回退時先停新包與 platstore，起舊包，由舊包切回 `EMBEDDED`。這裡原來寫要先停舊包，是因為當時 .81 的包沒有歸屬檢查；`v2` 的包已有。3 張歸屬表 12-16 已在 .61 的 `n_base` 建好，不要重建。
- **回退目標**是從 `v2` 打的包。.81 已用新訂單結構建單，退不回 12-16 之前的包。
- **開分店防重仍用平台庫裡的 `commerce_event_inbox`（.81 是 `n_base`）**，與移除前同一張表、同一個連接；商城庫之後若搬走，這張表要留在 `n_base`（現有搬庫腳本把它列為搬走，要改）。
- 觀察期內 platstore 的建表變更只能新增可空或有預設值的欄位，不寫入上一個包不認得的狀態值。
- platstore 期間產生的訂單、訂閱，上一個包要能讀，切換前在測試環境演練。
- **切換前檢查：** 沒有商城報價的舊主體套餐單不能還有未結束的，否則它的收款記錄（`mall_payment_ref`）platstore 認不得。

## §8 步驟

| 步 | 內容 | 狀態 |
|---|---|---|
| S1 | platstore：合併目錄與交易兩條分支、補齊接口、改寫入契約 | 已完成，已合入 `main` |
| S2 | ai-shop：入口全部改走 platstore，刪除內嵌商城 | 已完成，已合入 `main` |
| S3 | 發布 `svc-client:0.1.1-SNAPSHOT`（Nexus 上取不到，platstore 編譯要用） | 已完成 |
| S4 | 部署完整的 platstore 實例並登記到 Nacos；測試環境演練交接與回退 | 測試實例已部署並驗證；[演練](./演練方案-商城切換與回退.md)第一輪（造的資料）已通過，第二輪（.61 副本）待批准 |
| S5 | 按 §7 的順序切換 .81 | 待批准 |

## §9 決定

用戶 2026-12-16 同意方向與本地改代碼，以下按建議執行。

| # | 問題 | 採用 |
|---|---|---|
| D1 | 缺口在 platstore 倉庫，是否由本會話在它的本地分支上補 | 是，只本地提交，推送另批 |
| D2 | 寫入代數改由 platstore 自己管（§4） | 同意 |
| D3 | 開店時 platstore 停機：先建店、稍後開通，還是拒絕開店 | 先建店，自動補做 |
| D4 | 停機時門店上下文返回空訂閱，還是整個報錯 | 返回空訂閱；Pocket 與 B App 要先確認能處理空值 |
| D5 | 回調時「訂單屬於這家店」改由 platstore 保證 | 接受，保留簽名、權限與金額核對 |
| D6 | platstore 正式實例登記到 `DEFAULT_GROUP`，還是 ai-shop 改為支持按服務指定分組 | 登記到 `DEFAULT_GROUP` |

## §10 驗證

2026-12-16，本機，真實 MySQL。按約定只跑相關測試，沒有跑 ai-shop 全套。

**兩個服務聯測：通過。** 真實的 ai-shop 與 platstore 兩個進程互相走 HTTP，用直連地址代替 Nacos。先起 platstore 的 `JointServerTest`，再跑 ai-shop 的 `PlatstoreJointFlowTest`：

- 開店 → 商城回調寫入免費權益 → 看商品、報價、下 0 元單 → 門店開業；同一請求重發得到同一張單。
- 運營端的訂單、待核款、經營類型、目錄分類、訂單詳情、門店訂閱都能讀。
- 停掉 platstore 後：商城頁、訂閱頁、運營訂單回 503；門店上下文仍有權益；經營類型用快取；仍能開第二家店，商城那一步延後。

**測試實例：通過。** 2026-12-16 在 .80 部署了完整的交易測試實例（Nacos 分組 `PLATSTORE_TRADE_TEST`，只有合成資料，說明在 platstore 倉庫 `deploy/trade-test/README.md`）。本機 ai-shop 經 Nacos 找到它，跑通同一個測試，包括中途真的停掉容器。

**platstore：** 全套 443 項通過（跳過 5 項）。

**ai-shop 相關測試：** 改動涉及的都通過。下面這些仍失敗，在移除前的 `d70233830` 上跑也一樣失敗：

| 測試 | 失敗數 |
|---|---|
| `ArchitectureTest` | 4 |
| `BizEndpointPermTest`（打印端點） | 2 |
| `CommonTableAccessTest`、`PlatformTableAccessTest`、`FunctionPointPermAlignmentTest` | 各 1 |
| `BizFoundationAccessMysqlTest`、`EntityPlanPurchaseMysqlTest`、`OpsMerchantChainFlowTest` | 各 3 |
| `BizFoundationJourneyFlowTest`、`CommerceAccessSecurityFlowTest`、`StoreFeatureMatrixTest`、`StoreRelinkPrecheckFlowTest`、`StoreSyncFlowTest` | 各 1 |

**聯測發現：**

- platstore 缺 `commerce.mall.offline.profile-no` 就啟動失敗，已列入 §6。
- ai-shop 的市場固定為台灣（`TaiwanMarketPort`），所以門店都按 TWD 開通。**platstore 必須發布 TWD 的套餐與商品**，否則商品列表是空的。
- 既有問題，未改：打開 `shop.capabilities.plan-confirmation`（預設關）後，待開業門店讀 `/biz/store/context` 被拒（`STORE_DISABLED`），只放行 `/mall/` 下的路徑。

**沒有驗證：** .81 的真實資料、切換與回退演練、付費單、硬體發貨，以及 Pocket 與 B App 真機上遇到空訂閱的表現（只讀過代碼）。
