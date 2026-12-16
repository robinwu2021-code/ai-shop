# ai-shop 移除內嵌商城、改用 platstore

狀態：經兩輪獨立審查並按意見修改；等用戶定 §9。可作為 S1–S4 的依據，S5 要等回退演練通過。2026-12-16。只在本地分支 `claude/v2-1-mall-port-23f620`，沒有部署，沒有碰伺服器和資料庫。

**要求（用戶，2026-12-16）：** 「所有需要platstore，都通過nacos的到platstore的接口，清理掉那內置的商城，然後打包上線」。因此不保留內嵌模式，也不再按門店選擇執行方；下方案單、套餐購買與退款、商城頁面都改走 platstore，不是停用。

核對對象是 platstore 倉庫 `v2-1`（`5288883`）與 `codex/platstore-ops-gateway`（`0cd46b0`）。結論來自讀代碼，寫明「實測」的除外。

## §1 結論

- **方向可行，但現在不能打包上線。** 新店選 0 元方案開業這條主路在 platstore 上跑不通（G10），另外還缺建店送免費訂閱、套餐與訂閱查詢、主體套餐讀取等接口（§3）。直接刪會讓新店開不了業、套餐頁和運營頁打不開。
- **有一處跨服務契約必須改。** platstore 的寫請求要帶 ai-shop 從本地表讀出的寫入代數，本地表一刪，所有寫操作都會被拒絕（§4）。
- **Nacos 裡沒有能用的正式實例。** 2026-12-16 另一會話經用戶批准只讀查過 `.80:8848` 的 public 命名空間：只有 `PLATSTORE_80_TEST`（`192.168.3.80:18380`）和 `PLATSTORE_CATALOG_UAT`（`127.0.0.1:18381`，.81 連不到）。按 platstore 文件，前者只有查單、後者只有目錄測試；沒有連上去確認版本。需要新部署一個交易實例，登記到 `DEFAULT_GROUP`。
- **付費方案本來就沒開。** 現在只受理 0 元單，換成 platstore 也一樣，付費要另等 near-pay 的平台收款接口。
- 訂單、刷卡、登入不依賴商城。門店授權與端准入留在 ai-shop，platstore 停機不影響已開通的門店。

## §2 刪、留、改

### 不是商城，不動

`backend-plugins/shop-commerce-integration`（外部渠道接入，餐飲與零售插件在用）和 `shop-retail-commerce`，不依賴 `backend/commerce`。

### 刪除

| 範圍 | 內容 |
|---|---|
| `backend/commerce` | 目錄、訂單、訂閱、線下付款、退款、履約、恢復的領域、持久化與自動裝配，以及商城遷移腳本和 `CommerceMigrationRunner`。主代碼共 2.3 萬行，扣除端准入約 2,000 行和對外介面類型，預計刪 2 萬行左右，另有約 2 萬行測試 |
| 商城 HTTP 控制器 | 78 個接口的內嵌實現。**網址由這些控制器提供，刪除前要先有新的轉發控制器**，承接權限、審批、參數校驗和錯誤格式；`MallHttpContextPort`、`OpsApprovalGatePort`、`MallHttpEnvelopePort` 等介面移出 starter |
| 網關 `commercebridge` | `CommerceStoreCreationConfiguration`、`HostStoreCreationAuthority`（防重改寫平台庫新表）、`ShopMallRecoveryJob`、`ShopMallFoundationAvailability`、`MallRoutingProperties` 的按店選擇、`MallProviderRouter` 與 `EntityPlanMallRoute` 的內嵌分支和本地表讀取 |
| 門店交接 | **先移到 platstore 再刪**（G13）：`InternalMallProviderController`、`MallStoreWriter`、`JdbcMallStoreWriter`。`V2__mall_store_writer` 不再由 ai-shop 執行 |
| 主體套餐的商城 SQL | `EntityPlanOfferCatalog`、`EntityPlanMallReceipts`，`ShopEntityPlanCheckout`、`ShopEntityPlanOfflineRecords` 裡的 `mall_*` 讀寫 |

庫裡的表全部保留，不刪、不改名：上一個包回退後還要讀。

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

- 端准入不拆成獨立模組：`commerce-api`、`commerce-core` 是具名模組，同名包拆不開（實測編譯失敗），改包名又會讓兩個倉庫更難對齊。在原模組就地刪除。
- **端准入有一個隱藏前提。** 只有配了 `shop.modules.mall.datasource` 才查平台庫，否則讀訂閱表（`CommerceEndAccessConfiguration`）。刪商城配置前要先固定為查平台庫，否則 POS、KDS 一起失效。
- **`FoundationQueryService` 要拆。** 它先讀訂閱和目錄再讀授權，任一步失敗就整個失敗。門店上下文裡的權益要改由平台庫直接組裝，§5 的停機行為才成立。
- `InternalPlatstoreHostController` 現在讀本地訂單表核對「訂單屬於這家店」。刪除後改為核對簽名裡的門店。platstore 的恢復任務回調時目前不帶門店，必須改為簽入該訂單的門店與主體；ai-shop 對缺門店的訂單類回調一律拒絕（§9 D5）。
- 要同步改的守衛與工具：`known-platform-table-access.txt`、`known-common-table-access.txt`、`PlatformTableAccessTest`、`FoodCommerceMigrationIsolationTest`、`StoreEntityClaimCoordinatorMysqlTest`、`EntityPlanPurchaseMysqlTest`、`ArchitectureTest`、`BizEndpointPermTest`、`MediaRefCoverageTest`、`MallProviderHandoverTest`、`PlatstoreHostContractTest`、`gen-glossary.mjs`、`module-db-reconcile.py`、`seed-mall-catalog-tw.py`、`reconcile-mall-v2.py`、`application.yml` 的 `provider` 與 `mall-recovery`，以及 `scripts/` 下三個本機聯測腳本。

## §3 入口對照表

### 已有對應接口

有接口不等於能用：第一行要等 G10 補齊。

| 入口 | platstore 接口 |
|---|---|
| Pocket、B App：商品、報價、下單、訂單、退款（`/biz/stores/{storeNo}/mall/**`） | 同一網址 |
| 線下付款指引、申報、憑證（`/biz/stores/{storeNo}/mall/offline/**`） | 同一網址；收款能力受 §1 限制 |
| 運營端訂單、發貨、退款審批、代購、核款、收款配置（`/ops/biz-mall/orders/**`、`/ops/biz-mall/offline/**`） | 同一網址，缺 `orders/{orderNo}/recover` |
| 運營端增授與撤回權益（`/ops/stores/{storeNo}/subscription/**`） | 同一網址 |
| 主體套餐的 16 個寫操作（報價、下單、核款、退款等） | `POST /internal/platform-mall/v1/stores/{store}/entity-plan/{operation}` |
| 付款、退款結果通知 | `…/orders/{order}/payment-result`、`refund-result` |
| 恢復任務 `ShopMallRecoveryJob` | 不需調用，platstore 自己每 30 秒恢復 |
| 權益開通 | platstore 回調 ai-shop 寫平台庫 |

### 沒有對應接口

| # | 入口與 ai-shop 的類 | platstore 要補 |
|---|---|---|
| G1 | 快速開店、開分店、運營審核建店：`MerchantStoreCreation`、`StoreProvisioningFacade` | `POST …/stores/{store}/provision`，以門店號冪等 |
| G2 | 門店換主體：`StoreEntityClaimServiceImpl`、`StoreRelinkLocalPolicy`、`ShopStoreRelinkAuthority` | `…/relink/inspect`、`…/relink/apply`，已屬目標主體算成功 |
| G3 | `GET /biz/business-types`、`…/{typeCode}/plans`、`…/{typeCode}/feature-matrix`、`/biz/stores/{storeNo}/{subscription,entitlements,features,context}`、手持收銀機的 `GET /biz/store/plan-status`、建店選項、運營建店選項：`BizFoundationController`、`BizStoreFeatureController`、`OpsStoreSetupQuery` | 經營類型、套餐、訂閱、權益查詢；一次返回功能矩陣所需資料。`plan-status` 取不到時要報錯，不能返回空方案，否則付費店會顯示成 `BASE` |
| G4 | 主體套餐讀取與報價版本：`BizPlanPurchaseController`、`OpsPlanPurchaseController` 背後的 4 個 SQL 類 | 報價版本與權益、訂單所屬門店、付款快照、確認收據、憑證歸屬、已退款待回收名單；另有一組寫操作：沒有商城報價的舊主體單登記收款（`EntityPlanMallReceipts` 寫 `mall_payment_ref`），或先確認舊單已全部結束 |
| G5 | `/ops/platform-mall/orders`、`claims`、`cash`：`PlatformMallReporting`；按單號找門店 | 跨店搜尋、按單號定位 |
| G6 | 核款與退款審批：`MallOfflinePaymentApprovalSubject`、`MallRefundApprovalSubject` | 訂單版本、付款狀態、申報與退款快照 |
| G7 | 主體註銷：`MerchantDeregisterChecks` | 按門店查付費到期時間 |
| G8 | 媒體清理：`ShopMallEvidenceMediaRefs` | 仍被引用的憑證鍵；查不到就不清理 |
| G9 | 運營端商品、分類、套餐發布（`/ops/biz-mall/{catalog,products,categories,skus}/**`、`/ops/business-types`、`/ops/business-ends`、`/ops/industry-plans`） | 已在 `codex/platstore-ops-gateway`，要合併到 `v2-1`，兩個文件衝突。合併後仍不通：交易過濾器要求帶門店，目錄接口要求不帶門店。要定租戶級簽名格式，並涵蓋新增修改經營類型、`offline/profile`、`offline/claims`；ai-shop 這些接口現在也不經路由。交易模式的主數據源是只讀的，目錄必須改用商城寫庫，並另設可寫 `sys_dict_item` 的連接 |
| G10 | main 後加的規則 | **0 元開業：** 未開業門店可報價（platstore 只認 `ACTIVE`，返回 `STORE_UNAVAILABLE`）；下單接受 `requestNo`（Pocket 在用，platstore 遇未知欄位就拒絕）；0 元單下單即結算與補結算；`?orderNo=` 輪詢；報價的 `paymentRequired`、`periodDays`。**其他：** 待付款方案狀態、`PLAN_ALREADY_CONFIRMED`、未開業門店可讀、訂單狀態映射、舊模型授權讀法（ai-shop 回調接口也要加 `legacySegments`）、授權版本防重放 |
| G11 | 商城建表 | platstore 成為唯一遷移方。它的交易模式關了 Flyway，目前沒有執行入口 |
| G12 | 建店待辦補做（§5） | ai-shop 提供領取、完成接口，platstore 定時處理，兩邊都冪等 |
| G13 | 門店交接操作 | 暫停、查在途、清理滯留票據、交接，獨立憑證，支持批量。platstore 現在沒有入口 |
| G14 | 預覽店商品 `StorePreviewController` | 現在走固定地址、不經 Nacos。改用正式商品接口，並刪掉預覽 |

**新店開通依賴 G1、G3、G10。** .81 打開了方案確認，新店停在 `PENDING_OPEN`，選了 0 元方案並由 platstore 回調 `paid-store/activate` 才開通。這條路要在聯測裡走通。備選是關掉方案確認、建店即開通，但建店送免費訂閱仍要 G1。

## §4 寫入代數契約

現狀：`TradeRequestFilter` 要求每個非 GET 請求在簽名裡帶 `MALL_WRITER_EPOCH_n`，並與 `mall_store_writer` 當前行一致、執行方為 `PLATSTORE`。這一行只由 ai-shop 建立，不帶代數返回 `FORBIDDEN`，找不到行返回 `VERSION_CONFLICT`。

建議改 platstore：請求不帶代數時，由它自己讀取或建立該店的歸屬行，執行方固定為 `PLATSTORE`（現在的共用代碼缺省建成 `EMBEDDED`，新店會把自己擋住）；暫停中仍拒絕寫入。帶了代數的舊請求照舊校驗。三條限制：已是 `EMBEDDED` 的門店一律拒絕，不自動改；只有通過門店核對的請求能建行；恢復任務遇到沒有歸屬的訂單跳過並告警。過濾器要涵蓋 `/internal/platform-mall/v1/stores/**` 的全部寫請求，包括新增的 `provision`、`relink`。ai-shop 切換後不再發送代數（§9 D2）。

切換時要把現有門店的歸屬從 `EMBEDDED` 改為 `PLATSTORE`，這是改庫，另行批准。`n_base` 現在沒有歸屬表，要先建 3 張；`V2` 腳本會把所有有訂單的門店登記為 `EMBEDDED`，之後再切換。

## §5 platstore 不可用時

| 場景 | 行為 |
|---|---|
| POS、KDS 等已開通的端 | 不受影響，只查平台庫 |
| 新開門店 | 先建店並提交，同事務寫一條待辦；提交後調 G1，失敗由重試補做，前端顯示「開通準備中」 |
| 門店換主體 | 停在中間狀態，可續做；期間禁止購買套餐 |
| 套餐、訂閱、下單、核款、退款 | 503，不返回空列表。沒有實例或沒配密鑰為 `DEPLOYMENT_UNAVAILABLE`，網路錯誤為 `CHECK_UNAVAILABLE` |
| 門店上下文與功能入口 | 宿主欄位與權益照常，訂閱部分為空（§9 D4） |
| 寫請求超時 | 結果未知，用原操作號查詢，不換號重試 |
| 主體註銷、憑證清理 | 查不到就停止 |

- .81 不跑定時任務，補做由 platstore 的恢復任務向 ai-shop 拉取待辦執行；讀訂閱、下單時也順帶補做。
- 待辦與開分店防重記錄需要平台庫新表，另出審查單。

## §6 .81 配置清單（只列鍵名）

| 位置 | 鍵 | 說明 |
|---|---|---|
| ai-shop | `shop.nacos.enabled`、`shop.nacos.discovery.services.PLATSTORE` | 值填 `platstore`，即它的 `spring.application.name` |
| ai-shop | `shop.nacos.group` | **全部服務共用一個分組。** .81 用 `DEFAULT_GROUP`（PAY、INVENTORY、OPSKIT 都在），不能為 platstore 改掉。建議 platstore 登記到 `DEFAULT_GROUP`，不改代碼；備選是讓 ai-shop 支持按服務指定分組（§9 D6） |
| ai-shop | `shop.commerce.mall.gateway-signing-key` | 與 platstore 的 `platstore.gateway.signing-key` 一致 |
| ai-shop | `shop.commerce.mall.host-signing-key` | 與 platstore 的 `platstore.trade.host-signing-key` 一致，且不同於上一把 |
| ai-shop | `shop.services.targets.PLATSTORE` | 不配。Nacos 找不到時會回落到這個地址，配了就繞過 Nacos |
| ai-shop | 保留 `accepted-deployments` | 登記哪些端的版本可用，platstore 授權時經 `deployment/verified` 回調查詢。它不是端准入（端准入查授權表） |
| platstore | `platstore.catalog.required-ends`、`platstore.catalog.accepted-deployments` | `required-ends` 只在發布套餐時使用，隨目錄管理移到 platstore，從 ai-shop 刪除 |
| ai-shop | 移除 `commerce.mall.*`、`commerce.catalog.enabled` 中只供內嵌使用的項 | `commerce.enabled`、`commerce.mall.{enabled,http.enabled,payment.enabled,offline.enabled}` 先保留：留下的路由、主體套餐、審批都以它們為裝配條件 |
| platstore | `shop.nacos.enabled`、`shop.nacos.server-addr`、`shop.nacos.namespace`、`shop.nacos.group` | 缺一就起不來或不登記 |
| platstore | `commerce.mall.payment.platform-merchant-no`、`commerce.mall.payment.routes` | `routes` 只填 `INTERNAL:ZERO`，不能含 `OFFLINE:*` |
| platstore | `platstore.catalog.{enabled,foundation-url,foundation-username,foundation-password}` | 目錄管理用，帳號要能寫 `sys_dict_item` |
| platstore | `shop.nacos.register.ip` | 必須是 .81 能連到的地址。目錄測試實例登記的是 `127.0.0.1` |
| platstore | `SPRING_PROFILES_ACTIVE=store-trade`、`platstore.trade.mall.*`、`platstore.trade.foundation.*`、`spring.datasource.*` | 商城寫庫、交易用的目錄只讀帳號、報表只讀帳號 |
| platstore | `platstore.trade.host-url` | 回調 ai-shop 的內網地址。.81 不登記 Nacos，要填固定地址 |

同一個 `platstore` 服務名下不能混著只讀實例與交易實例，否則請求會落到不支持的實例。

.81 現有的 `SHOP_NACOS_ENABLED=true`，但 `discovery.services` 沒有 `PLATSTORE`，也沒看到兩把簽名密鑰。

## §7 資料與回退

- **.81 的資料不搬。** platstore 直接用 .81 現在的商城庫：`n_base` 裡的 30 張表（[tables.tsv](../../deploy/ume/n-mall-split/tables.tsv) 的 `move` 行），加 3 張歸屬表和行業目錄用的 `sys_dict_item`，用只能存取這些表的帳號。
- **.80 與 .81 共用 `n_base`。** 歸屬檢查只擋得住認得歸屬表的程序。切換前要確認 .80、166 上的 ai-shop 沒有在寫這些表，否則兩邊同時寫。
- 沒配商城數據源的環境（本機、測試）用的是另一套舊表結構，platstore 讀不了，要另外建庫。
- 空的 platstore 庫不能用：現有訂閱、訂單會全部不見。
- [n_base → n_mall 搬庫](审查单-商城从n_base搬到n_mall-2026-12-15.md)暫停。切換後再搬，ai-shop 不用改，但現有腳本要重寫：它遇到歸屬表會停，`V2` 的回填也會丟掉已切換的歸屬。搬庫之後上一個包不能直接回退，所以放在觀察期結束後。`n_mall` 現有的表不歸檔，先查清 `uat-v2-1-init` 是否屬於 platstore 測試。
- **切換順序**（有停機窗口）：部署 platstore，關閉恢復任務、不放流量 → 停 .81 舊包 → 跑 `V2` 建表並回填 → 全部門店切為 `PLATSTORE` → 起新包 → 驗證 → 開恢復任務。.81 現在的包沒有歸屬檢查，先切歸屬再停包會兩邊同時寫。
- **回退順序**：清零建店待辦 → 暫停門店、關恢復任務 → 等在途結束並清理滯留票據 → 切回 `EMBEDDED` → 停新包 → 停 platstore → 起上一個包。
- 觀察期內，開分店防重記錄同時寫舊的 `commerce_event_inbox`，否則回退後重試會多建一家店；切換時把舊記錄帶到新表。
- 觀察期內 platstore 的建表變更只能新增可空或有預設值的欄位，不寫入上一個包不認得的狀態值。
- platstore 期間產生的訂單、訂閱，上一個包要能讀，列入聯測。

## §8 步驟

| 步 | 倉庫 | 內容 | 完成標準 |
|---|---|---|---|
| S1 | ai-shop | 發布 `svc-client:0.1.1-SNAPSHOT` | platstore 在乾淨環境能編譯 |
| S2 | platstore | 合併兩條分支並統一 `svc-client` 版本，補 G10、G11、G13，改 §4 契約 | 未開業門店能完成 0 元方案開業 |
| S3 | platstore | 補 G1–G8、G12 | 每個接口有冪等、越權、跨店測試 |
| S4 | ai-shop | 先固定端准入查平台庫、拆 `FoundationQueryService`、建轉發控制器；再把全部入口改走 platstore，並刪除 §2 的代碼 | 相關測試與兩個服務的聯測通過 |
| S5 | 部署 | 按 §7 的順序切換 | 逐項批准；交接與回退先在測試環境演練過 |

platstore 目前依賴的 `svc-client:0.1.1-SNAPSHOT` 在 Nexus 取不到。本機從 ai-shop 源碼建出這個包後，platstore 交易相關的 9 個測試全部通過（2026-12-16 實測）。

測試只跑受影響的部分：三種開店入口、0 元方案開通、套餐頁、主體套餐、審批、換主體、註銷，以及 platstore 無地址、超時、返回錯誤三種故障。

## §9 要用戶定的事

| # | 問題 | 建議 |
|---|---|---|
| D1 | 缺口在 platstore 倉庫，是否由本會話在它的本地分支上補 | 是，只本地提交，推送另批 |
| D2 | 寫入代數改由 platstore 自己管（§4） | 同意 |
| D3 | 開店時 platstore 停機：先建店、稍後開通，還是拒絕開店 | 先建店，自動補做 |
| D4 | 停機時門店上下文返回空訂閱，還是整個報錯 | 返回空訂閱；Pocket 與 B App 要先確認能處理空值 |
| D5 | 回調時「訂單屬於這家店」改由 platstore 保證 | 接受，保留簽名、權限與金額核對 |
| D6 | platstore 正式實例登記到 `DEFAULT_GROUP`，還是 ai-shop 改為支持按服務指定分組 | 登記到 `DEFAULT_GROUP` |

## §10 這次上線

S2、S3 沒完成前，這次上線不能包含清理。要先上線，就用現有的包，清理放下一次。
