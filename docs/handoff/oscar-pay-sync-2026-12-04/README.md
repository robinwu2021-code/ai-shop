# oscar@umeshop.ai 支付聯調：盤點與方案（2026-12-04 修訂，只讀，未執行）

目標：以 oscar 帳號名下的資料為首批，按「門店 → 商戶 → 渠道」的順序同步進 166 near-pay v2（收單庫 `n_pay_acquiring`），讓 81（ai-shop-v2-beauty）跑通「登入 → 下單 → 支付」。
## 交接現況（2026-12-04 晚，接手先讀這段）

- **路線**：用戶決定繞開運營端，**直接寫庫**（§1.5）。收單庫腳本 [oscar-acquiring.sql](oscar-acquiring.sql) 已寫好、**未執行**；用戶決定等 near-pay 修好 G6 並重部署 166 後再執行（執行前 mysqldump `n_pay_acquiring`、再取用戶批准）。
- **等 pay-v2（`local_325795da-…`）**：G1/G6/G7 合併修代碼並重部署 166；G8 補 `pay_app` MALL/FOOD；G5 接 LINE Pay 沙箱變量並開開關；G2 測試入口；G3 base-url 指 81（直接寫庫後只影響運營端，不擋下單）。pay-v2 修好後會通知。
- **執行完收單庫後還要**：取 `mer_channel_account.id`，起草主庫 `nearpay_v2_test` 的 ENV 憑據兩行（`pay_channel=LINEPAY_TEST`、alias `SB_LINE`、purpose `LINEPAY_ONLINE`、算法 `HMAC_SHA256_SECRET_PREFIX`、provider 1581000931、`material_refs_json={"channelSecret":"NEARPAY_LINEPAY_TEST_SANDBOX_SB_LINE_V1_CHANNEL_SECRET"}`；指紋在 166 本機算，見 §1.5）和 `pay_channel_qualification` 一行（依 G7 結論）。然後 81 端到端（§3 步驟 4），請 pocket（`local_a881bd91-…`）回歸。
- **接口腳本**（日後正式流程用）：`run-oscar-sync.sh` 支持 `OPS_TOKEN_FILE=<81 運營網頁令牌檔>` 或自動化私鑰；`PY=` 指帶 `cryptography` 的 python。81 上沒有部署運營端網頁。
- **運營身份**：本機曾生成 `~/work/env/ume/automation-ume-ed25519.pem`，公鑰**未**配到 81，現無作用。81 已有運營端公鑰（私鑰不在本機），支持逗號追加多把。
- **連 81**：預設 known_hosts 校驗會失敗；要用專用 known_hosts 並加 `-o HostKeyAlgorithms=ecdsa-sha2-nistp256`，經 ume-jump 代理（商品訂單域會話有 `r81.sh`）。
- **81 已清空重建（2026-12-04 晚，商品訂單域告知）**：現只剩 `ai-shop-v2-beauty`（85c8d164f 零售包），mall-v21 預覽與 inventory-shop 已刪，備份 `/data0/backup/shop-cleanup-20261204T191329Z`。本文中 81 的版本、env（如 §1.5「順帶發現」的重複開關）、運營公鑰都按重建前記錄，端到端前先只讀重核。
- **任何環境都還沒寫入。**

全庫遷移方案見 nearpay 倉庫 `docs/database/v2/商户数据同步方案-2026-12-04.md`（de10048b），本篇只講 oscar 這一戶。

## 1. 盤點

### 1.1 帳號（ai-shop，.61 `ai_shop_ume` / `n_platform`，兩庫一致）

| 項 | 值 |
|---|---|
| 身份 | `usr_identity` EMAIL `oscar@umeshop.ai` → user `UUMEU518897318557253632`（11-13 建） |
| 商戶帳號 | `mch_account`：兩個主體的 owner，皆 ACTIVE |

登入帳號歸 ai-shop，不遷。near-pay 只需要補「商戶成員」（`mer_membership`），見 §2.2。

### 1.2 門店（ai-shop `mch_store`，權威來源）

| 主體 | 門店 | 名稱 | 狀態 | `pay_merchant_no` |
|---|---|---|---|---|
| MUME88600253990002308（李昱達） | ST2611210W463ZZ12A | Oscar Retail QA 1121 | ACTIVE | 空 |
| 同上 | STUME12517541085359112192 | （UME 匯入店） | ACTIVE | 空 |
| 同上 | STUME12811472160039108608 | （UME 匯入店） | ACTIVE | 空 |
| MUME02380159443150569472（創科系統有限公司） | ST2611247EB2YDAA8E | Oscar Beauty QA 1124 | ACTIVE | 空 |

`pay_merchant_no` 全空，遷移後不用改（遷移方案 §10）。

### 1.3 舊支付資料（.61 `n_pay_merchant`，即已刪的 .80 正式 near-pay 所用；分區全是 PRODUCTION）

商戶（來源映射都已 VERIFIED）：

| 主體 | 舊平台商戶 | 來源映射 |
|---|---|---|
| MUME886… | `PM2026111707510001`（id 15） | SL96B723279D5F4F42 |
| MUME0238… | `PM0E0F6CC8F7454D75`（id 9） | SL167AEDA04EEE4BC3 |

門店投影：MUME886 的 3 家都有；**Oscar Beauty QA 1124 沒有投影**。

渠道帳戶（`pay_merchant`）與門店路由：

| 舊帳戶 | 渠道 | 渠道商戶號 | 憑據 | 狀態 | 綁定門店 | 處理 |
|---|---|---|---|---|---|---|
| 6 `PM7C90169391874975` | LINEPAY_TEST | 1581000931（LINE Pay 沙箱） | ENV 別名 `SB_LINE` | ACTIVE/VERIFIED | 1121、STUME1251… | **遷**，作 166 的 LINEPAY 測試帳戶 |
| 5 `PM5731C712FF9145B8` | NEWEBPAY_TEST | MS33843411（藍新沙箱） | ENV 別名 `SB_MPG` | ACTIVE/VERIFIED | 1121、STUME1251… | 不遷：166 目錄沒有 NEWEBPAY |
| 2、1 | LINEPAY / NEWEBPAY | 1626862643 / TRL00001898 | SEC | ACTIVE/VERIFIED | STUME1251…、STUME1281… | **不遷**：正式渠道號，不進測試環境 |
| 8、9 | LINEPAY / NEWEBPAY（MUME0238） | 1629714284 / MS354053380 | SEC | ACTIVE/VERIFIED | — | 不遷：正式渠道號 |
| 10–19 | GAMAPAY、FUBON_WECHAT、EZPAY、ALIPAY、PIPAY、ATOME | — | — | UNVERIFIED/PENDING | — | 不遷：沒核驗過，166 也不可付 |

LINE Pay 沙箱的憑據元數據在 `nearpay_prod.pay_channel_env_credential`（id 2，alias `SB_LINE`，provider 1581000931）；明文在舊 .80 進程的環境變量裡。`nearpay_test` 和 `nearpay_v2_test` 這兩張表都是 0 行。

### 1.4 166 新庫現況

`n_pay_acquiring` 只有目錄資料：oscar 的來源映射和門店都是 0 行。可付渠道只有 LINEPAY（TW）、PAYBY（AE）、MOCKPAY。

## 1.5 2026-12-04 修訂：改為直接寫庫（用戶決定）

運營端功能還不完整，先**繞開運營端、直接 SQL 寫庫**；支付測通後再補運營端流程。§2–§3 的接口流程保留作日後正式流程。

- 收單庫腳本：[oscar-acquiring.sql](oscar-acquiring.sql)（草稿，未執行）：2 商戶、2 來源映射（VERIFIED）、4 門店、4 歸屬、2 成員、1 LINE Pay 沙箱帳戶（照舊帳戶 6）、1 帳戶產品、2 綁定。欄位取值依 near-pay d9040aac 下單鏈路核實；81 的來源參數 `AI_SHOP / MAIN / TW / DIRECT`；門店 `source_revision=0`，以後 81 真同步會覆蓋。
- 收款入口、收款策略、帳戶設定：ai-shop 走 API 路徑，下單不讀，不寫。
- 主庫 `nearpay_v2_test` 還要補（待帳戶 id 與 G7 定下來再起草）：ENV 憑據 `pay_channel_env_credential` + `_version`（`pay_channel=LINEPAY_TEST`、alias `SB_LINE`、`pay_merchant_id`=新帳戶 id、`material_fingerprint` 要在 166 本機由密鑰算，不出機）、`pay_channel_qualification` 一行（entry=API）。
- 新發現的阻礙（已轉 pay-v2）：
  - **G6**：測試帳戶被拼成 `LINEPAY_TEST` 去比對目錄產品 `channel_code=LINEPAY`，選不出產品（`RouteSelectionPolicy:266`、`EffectiveCapabilityQuery:64`）。代碼問題。
  - **G7**：LINE Pay 資格要求請求帶執行環境；INTERNAL 請求要 `shop.pay.environment.isolation-enabled=true` 且主體有環境綁定。
  - **G8**：166 主庫 `pay_app` 0 行，沒有 MALL/FOOD 調用方，ai-shop 任何下單都會失敗。
  - G1 不改代碼的唯一旁路是收單庫與主庫合用（`NEARPAY_ACQUIRING_DB_URL` 留空），與分庫部署衝突，傾向修代碼。
  - G5 補充：166 要開 `shop.pay.channel.foundation.enabled`、`…linepay.online.configured-sandbox-enabled`、`…credentials.enabled`、`…qualification.enabled`；變量名 `NEARPAY_LINEPAY_TEST_SANDBOX_SB_LINE_V1_CHANNEL_SECRET` 要求實例執行環境是 SANDBOX。
- pay-v2 已確認 G1、G6、G7、G8 成立（12-04）。G1/G6/G7 合併修代碼（G6：比對前做 formalCode，test_mode 另傳；G7：開放模式下 INTERNAL 的執行環境來源要設計），修完再重部署 166，代碼與部署都待用戶批准；G8 補 `pay_app` MALL/FOOD 要寫 .61，待批准。pay-v2 建議本腳本等 G6 修好再執行。
- 81 順帶發現：容器裡 `SHOP_NEARPAY_STORE_SYNC_ENABLED` 同時有 true 和 false 兩個值，後者是 false，門店自動同步可能實際是關的。

## 2. 總體思路

一句話：**ai-shop 是門店和主體的權威來源，near-pay 是商戶和渠道的權威來源；舊庫（`n_pay_merchant`、`nearpay_prod`）只當「照抄的底稿」，不整行搬。**

- 門店、主體 → 由 81 的 ai-shop 經業務接口推給 166 near-pay，near-pay 自己發新的平台商戶號（`PM…`）。
- 渠道帳戶 → 照舊庫那一行的內容（渠道、渠道商戶號、測試模式、綁哪幾家店）在 near-pay 運營接口重建；憑據元數據照舊表那一行重登，只把指向的帳戶 id 換成新的。
- 為什麼不直接把舊行 INSERT 進新庫：
  1. 舊行全在 PRODUCTION 分區，帶著正式渠道號和正式憑據引用；
  2. 新舊表結構不同（舊 `pay_merchant` → 新 `mer_channel_account` 等），舊庫的 revision / profileHash 和 81 現在算的不一致，81 下次同步會 409；
  3. 走接口才有冪等（請求號）、審計和來源圍欄，回滾也只需停用或解綁。
- 一條支付在 v2 的實際路徑（決定了每一步為什麼要做）：
  `C 端下單（81）→ ai-shop 調 near-pay /internal/pay/v2/payments（按門店號查商戶、來源映射、綁定、渠道帳戶）→ 收銀台 H5 → LINE Pay 沙箱授權 → 回跳 near-pay confirm → near-pay 記已付並通知 81 → 訂單已付`。
  路上任何一環缺資料或不可達，就付不了。

## 3. 步驟

符號：〔81〕ai-shop 81；〔NP〕near-pay 166:18083；〔.61〕資料庫；**寫**＝寫操作，要用戶批准、先備份。

### 步驟 0：前置（不寫業務資料，但有配置改動）

| # | 做什麼 | 為什麼 | 誰 / 批准 |
|---|---|---|---|
| 0.1 | **運營身份**：本機跑 `scripts/automation/keygen.py` 生成一對 Ed25519 金鑰（私鑰只在本機 `~/work/env/ume/automation-ume-ed25519.pem`，0600），把**公鑰**配到 81 容器 `SHOP_AUTOMATION_PUBLIC_KEY`（必要時開 `SHOP_AUTOMATION_ENABLED`），重建 81 容器 | 後面所有「運營操作」（門店重推、建檔、核驗、補成員、開渠道帳戶）都要一個 81 運營會話。這把金鑰就是腳本登入運營端的方式（ADR-027），和支付渠道無關。81 若已配別人的公鑰，替換會讓那把失效，改前先只讀確認 | 本會話；**寫 81**，要批准 |
| 0.2 | **G3**：166 `near-pay.ops.ai-shop.base-url` 改指 `http://192.168.3.81:18190`，重建 nearpay-test（中斷約 40 秒） | near-pay 收到運營令牌後回 81 問「這是誰、有什麼權限」。現在指向的墊片轉去 .80 回 502，核驗、補成員、開帳戶都會 401 | pay-v2 / v2-deploy-166；**寫 166**，用戶在部署會話直接確認 |
| 0.3 | **G1**：near-pay 修 `ChannelAccountCredentialResolver`、`CredentialStore` 改用收單庫連接，補分庫集成測試，重部署 166 | 下單走到「凍結渠道憑據」時用主庫查 `mer_channel_account`，166 分庫後主庫沒有這張表，必報 SQL 錯 | pay-v2；**寫 166**，要批准 |
| 0.4 | **G5**（12-04 pay-v2 只讀核對：**缺**）：nearpay-test 的容器 env、`nearpay.env`、`cloud.properties` 都沒有 LINE Pay 憑據變量，憑據開關也沒配（缺省 `credentials.enabled=false`、mode=SEC；`shop.secret.env=SANDBOX`）。舊沙箱變量 `NEARPAY_LINEPAY_TEST_SANDBOX_SB_LINE_V1_{CHANNEL_ID,CHANNEL_SECRET}` 還在 166 舊正式的 `/data0/app/nearpay-prod/nearpay.env` 及 `/data0/app/nearpay-container-env-backup-20261204/`。要做：① 在 166 本機把這兩個變量接進 nearpay-test 的 env（不經人手、不打印值）；② 開 `shop.pay.channel.foundation.enabled`、`shop.pay.channel.linepay.online.enabled`（或 `…configured-sandbox-enabled`）、`shop.pay.channel.credentials.enabled=true`、`credentials.mode=ENV`；重建 nearpay-test。3.2 的元數據變量名要和 ① 一致 | LINE Pay 只認 ENV 憑據：Channel Secret 必須在 near-pay 進程環境變量裡，且憑據與 LINE Pay 適配器開關要打開才會加載 | pay-v2；**寫 166**，要批准；可和 0.2、0.3 一次重建 |
| 0.5 | **G2**：給 166 開測試入口：H5 收銀台、LINE Pay 回跳 `/linepay/(confirm|cancel)/`、運營端 `/oms-api/pay-ops/v2/`。形式二選一：新測試域名（公網，要 DNS+證書）或只開內網端口（測試瀏覽器要在內網/VPN） | 付款人的瀏覽器要能打開收銀台、LINE Pay 授權後要能跳回 near-pay；LINE Pay 是「回跳後由商戶調 Confirm」模式，不需要 LINE 主動回調公網。入口定了之後，再把 81 的 `SHOP_PAY_CHECKOUT_BASE_URL`、`SHOP_PAY_OPS_PUBLIC_BASE_URL` 從舊 `twpay.umeshop.ai` 改過來 | 用戶定形式；**寫 166/201 Nginx、寫 81 env**，要批准 |

依賴：步驟 1 只要 0.1；步驟 2 要 0.1+0.2；步驟 3 要 0.1–0.4；步驟 4 要全部。

### 步驟 1：門店（81 → 166 門店投影）

- 資料來源：ai-shop `mch_store`（權威），oscar 名下 4 家（§1.2）。
- 動作：〔81〕`POST /ops/stores/nearpay-sync`，`storeNos` 只帶這 4 家。81 用獨立事件號 `NPS:<門店號>:<修訂>:FULL:<請求號>` 經 outbox 調 near-pay `/internal/pay/v2/store-projections/sync`。
- 為什麼用「全量重推」而不是等增量：這些門店的增量事件以前推給舊正式時已發過，outbox 按事件號去重，不會再發；重置水位也沒用。
- 結果：166 `mer_store` 出現 4 行，門店號沿用 ai-shop 的號；此時還沒主體映射，狀態待關聯（UNLINKED_ENTITY），屬正常——步驟 2 建商戶時會自動補關聯。
- 核對：〔.61 只讀〕`n_pay_acquiring.mer_store` 4 行。
- 腳本：`run-oscar-sync.sh stores`。

### 步驟 2：商戶（主體 → 平台商戶 → 核驗 → 成員）

- 資料來源：ai-shop 主體 `MUME886…`（零售）、`MUME0238…`（美業）。舊庫 `n_pay_merchant` 的商戶（`PM2026111707510001`、`PM0E0F6CC8F7454D75`，都已 VERIFIED）只用來對照名稱和狀態，**不沿用舊號**。
- 動作（每個主體各一次）：
  1. 〔81〕`POST /ops/merchant/{entityNo}/pay-service/migrate`：ai-shop 把主體和名下全部門店組裝成 `source-links/apply` 發給 near-pay。near-pay 建 `mer_platform_merchant`（新 `PM…`，ACTIVE，TW）、`mer_source_link`（PENDING），並把步驟 1 的門店關聯上。事件號 `ais-migrate-<entityNo>-<revision>`，重放不重建。
  2. 〔NP〕`POST /pay-ops/v2/merchants/{PM}/source-links/{linkNo}/verify`，result=VERIFIED。為什麼：下單時 near-pay 要求來源映射已核驗，PENDING 會被拒。這一步等於舊系統裡「運營審核商戶」。
  3. 〔NP〕`POST /pay-ops/v2/merchant-members`：把 oscar（`UUMEU518897318557253632`）設為兩個商戶的成員。為什麼：運營代辦建檔不會自動建商戶管理員，不補的話 oscar 在 B App 看不到收款資料。
- ai-shop 不存 `PM…`，每次按主體查，所以新號對 81 透明，`mch_store.pay_merchant_no` 不用改。
- 核對：〔.61 只讀〕`mer_platform_merchant` 2 行、`mer_source_link` 2 行都 VERIFIED、`mer_store_association` 4 行各一條當前歸屬、成員 2 行。美業店 1124 在舊庫沒有投影，這次會一併建上。
- 腳本：`run-oscar-sync.sh merchants`，再 `members <上一步結果檔>`。

### 步驟 3：渠道（照舊庫的 LINE Pay 沙箱帳戶重建）

只遷舊帳戶 6 `PM7C90169391874975`：LINEPAY_TEST，渠道商戶號 1581000931（LINE Pay 沙箱），憑據 ENV 別名 `SB_LINE`，舊綁 1121、STUME1251…。正式渠道號（1626862643、TRL00001898、1629714284、MS354053380）不進測試環境；藍新沙箱（MS33843411）166 目錄沒有 NEWEBPAY，暫不遷；未核驗的 10–19 不遷。

| # | 動作 | 照抄舊資料的哪部分 | 為什麼 |
|---|---|---|---|
| 3.1 | 〔NP〕`POST /pay-ops/v2/channel-accounts`：零售商戶 `PM…`、`payChannel=LINEPAY`、`channelMerchantId=1581000931`、`accountMode=MERCHANT_OWN`、`fundsPath=DIRECT`、`testMode=true`、TW/TWD | 渠道、渠道商戶號、測試標記 | 建 `mer_channel_account`（UNVERIFIED），near-pay 發新帳戶號。`testMode=true` 決定走沙箱網關和沙箱憑據 |
| 3.2 | 〔.61 **寫** `nearpay_v2_test`〕在 `pay_channel_env_credential` / `_version` 補一組：照 `nearpay_prod.pay_channel_env_credential` id 2（只讀讀出元數據：別名 SB_LINE、provider 1581000931、purpose、變量名規則），`pay_merchant_id` 改為 3.1 新帳戶的 `mer_channel_account.id`，環境 SANDBOX，版本 ACTIVE | 憑據元數據 | near-pay 下單時按帳戶 id 找 ENV 綁定，再從環境變量取 Secret。這張表沒有運營寫口，只能 SQL；兩庫無外鍵，id 要手工對上 |
| 3.3 | 〔NP〕開產品 `LINEPAY_ONLINE` → 核驗 → 啟用 | 舊帳戶是 ACTIVE/VERIFIED | 下單要求帳戶 ACTIVE + VERIFIED，產品 OPEN |
| 3.4 | 〔NP〕`POST /pay-ops/v2/stores/{storeNo}/bindings`（scene=ONLINE），綁 1121 和 STUME1251… | 舊門店路由 | 下單按「門店 × 渠道 × 場景」找帳戶，沒綁就選不出 LINE Pay |
| 3.5 | 〔NP〕`PUT /pay-ops/v2/stores/{storeNo}/collection-policy`，兩家店開 LINEPAY | — | 收銀台按收款策略列出可選付款方式 |

- 美業主體 MUME0238 舊庫只有正式帳戶，沒有沙箱帳戶：這次只做門店和商戶，渠道等零售跑通再定（Q2）。
- 核對：〔.61 只讀〕`mer_channel_account` 1 行 ACTIVE/VERIFIED、`mer_account_product` LINEPAY_ONLINE OPEN、`mer_store_binding` 2 行、收款策略 2 家；`nearpay_v2_test.pay_channel_env_credential` 1 組指向新帳戶 id。
- 回滾：解綁、停帳戶、把 ENV 綁定版本置為停用；不刪行。

### 步驟 4：支付聯調（81 端到端）

1. oscar 登入 81 B App：看到兩個商戶的收款狀態、1121 的 LINE Pay 已開通（驗證步驟 2 成員、步驟 3 綁定）。
2. C 端在 1121 下一單小額 TWD → 選 LINE Pay（驗證收款策略與綁定）。
3. 81 調 near-pay 建支付 → 跳 166 收銀台 → 轉 LINE Pay 沙箱付款頁（驗證 G1、G5、G2）。
4. 用 LINE Pay 沙箱帳號授權 → 回跳 near-pay → near-pay 調 Confirm → 支付成功（驗證回跳入口）。
5. near-pay 通知 81 → 訂單變「已付」（驗證回調鏈路）；〔.61 只讀〕對 `pay_order` / `stl_payment` 與 81 訂單狀態。
6. 可選：同單退款一次。
7. 請 pocket 做 App 回歸。

## 4. 寫操作與批准清單

| 寫哪裡 | 內容 | 所屬步驟 | 狀態 |
|---|---|---|---|
| 本機 | 生成自動化金鑰對 | 0.1 | 待做（不需批准，但公鑰配 81 要批准） |
| 81 env + 重建 | `SHOP_AUTOMATION_PUBLIC_KEY`（及開關） | 0.1 | 待批准 |
| 166 配置 + 重建 | `near-pay.ops.ai-shop.base-url` → 81 | 0.2 | 待批准（v2-deploy-166） |
| 166 代碼 + 重部署 | 憑據解析改收單庫 | 0.3 | 待用戶決定 |
| 166 env | LINE Pay 沙箱 `SB_LINE` 變量（若缺） | 0.4 | 待核實 |
| 166/201 Nginx、81 env | 測試入口；81 收銀台/運營公網地址 | 0.5 | 待用戶定形式 |
| 166 業務資料（經接口） | 門店、商戶、核驗、成員 | 1、2 | 已批准（步驟 1、2） |
| 166 業務資料（經接口） | 渠道帳戶、綁定、收款策略 | 3 | 待批准 |
| .61 `nearpay_v2_test` | ENV 憑據元數據一組 | 3.2 | 待批准 |

不碰：`nearpay_prod`、`n_pay_rt34_*` 只讀；不打印憑據與令牌。

## 5. 待用戶決定

| # | 問題 | 建議 |
|---|---|---|
| Q1 | 渠道只遷 LINE Pay 沙箱（1581000931），正式渠道號不進測試環境？ | 是（已定） |
| Q2 | 美業主體 MUME0238 要不要也配測試渠道 | 先只做門店和商戶 |
| Q3 | 166 測試入口：新測試域名，還是只開內網端口 | 用戶定；只做 LINE Pay 沙箱的話內網端口即可，測試瀏覽器要在內網 |
| Q4 | 0.1 運營身份：生成新金鑰對並把公鑰配到 81 | 是；改前先只讀看 81 現有配置 |
| Q5 | 0.3 憑據解析器修復現在做 | 是，否則 LINE Pay 付不了 |
