# 全量 API 清单（按业务模块 · 路径不放编号 · 对齐 pocket）

> 由 `python3 backend/scripts/gen-api-catalog.py` 生成，不要手改；`--check` 校验是否最新。
> 输入：[60-API到数据库/endpoints.tsv](../交易开发清单/60-API到数据库/endpoints.tsv)（`backend` 与 `backend-plugins` 全部端点）、[n_base 07 清单](../design/数据库设计/n_base/07-API清单.tsv)（四个基础域已定的新路径，以它为准）、pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（页面 ↔ 接口，pocket 生成）。

状态：新路径已全部可用（网关改写到现有端点，旧路径照常可用）；进度见 [TDD-接口路径不带参数-全量](../TDD-接口路径不带参数-全量.md)。

## 规则

1. **路径里不出现 `{编号}`**：查询用 GET，参数放 `?` 后面；写操作用 POST，参数放 JSON body（PUT → `…/update`，DELETE → `…/delete`）（[09-API设计 §0.6](../design/数据库设计/n_base/09-API设计.md)，2026-12-22 用户定）。
2. **编号前的集合名改单数**：`POST /ops/merchants/{merchantNo}/status` → `POST /ops/merchant/status {merchantNo}`；列表、新建仍用复数。不可数名词（goods、staff、inventory…）不变，撞名时详情加 `/detail`。
3. 去掉 `/biz/management` 前缀（`/biz/management/spaces/{managementNo}/grants` → `/biz/space/grants`）。
4. **作用域编号可省**：B 端 `storeNo` 不传取 `X-Store-No`，`entityNo` 取 `X-Entity-No`，`chainNo` 取 `X-Chain-No` 或当前门店所在连锁。
5. **外部契约不改**：回调、开放接口（`/open`、`/pay-ops`、`/checkout/v1`）、收银终端、设备打印、库存系统 API（`/api/inventory`）、内部接口（`/internal`）、短链（`/s/`、`/l/`）。
6. **过渡**：旧路径都保留为别名，运营端与 pocket 切换、旧路径没有流量后再删。

## 总数

| 项 | 数 |
|---|---:|
| 端点 | 2736 |
| 路径要改 | 998 |
| 其中沿用 n_base 07 已定 | 0 |
| 其中按规则推导 | 18 |
| 推导后撞名、已加后缀 | 1 |
| 仍撞名（要人工定） | 0 |
| 外部契约不改 | 602 |
| pocket 在调的接口 | 372（267 个后端有，105 个后端没有） |
| pocket 已关联接口的页面 | 191 |
| pocket 要换路径的接口 | 52 |
| 其中后端新路径已上线（旧路径留作别名） | 52 |

## 按模块

| 模块 | 端点 | 要改路径 | B端 | 运营端 | C端 | 其他 | pocket 在用 |
|---|---:|---:|---:|---:|---:|---:|---:|
| [餐饮](模块/餐饮.md) | 609 | 154 | 254 | 3 | 33 | 319 | 35 |
| [美业](模块/美业.md) | 99 | 3 | 38 | 0 | 13 | 48 | 26 |
| [渠道对接](模块/渠道对接.md) | 110 | 69 | 72 | 3 | 0 | 35 | 3 |
| [登录与身分](模块/登录与身分.md) | 51 | 6 | 33 | 15 | 0 | 3 | 22 |
| [储值](模块/储值.md) | 130 | 100 | 119 | 0 | 7 | 4 | 0 |
| [权益与卡](模块/权益与卡.md) | 61 | 27 | 17 | 13 | 14 | 17 | 0 |
| [积分](模块/积分.md) | 11 | 2 | 0 | 11 | 0 | 0 | 0 |
| [发票](模块/发票.md) | 90 | 45 | 55 | 22 | 9 | 4 | 26 |
| [结算与财务](模块/结算与财务.md) | 15 | 6 | 5 | 10 | 0 | 0 | 0 |
| [售后退款](模块/售后退款.md) | 54 | 36 | 22 | 20 | 7 | 5 | 4 |
| [收款支付](模块/收款支付.md) | 114 | 53 | 74 | 21 | 7 | 12 | 19 |
| [履约与物流](模块/履约与物流.md) | 64 | 24 | 29 | 28 | 1 | 6 | 6 |
| [订单](模块/订单.md) | 151 | 94 | 65 | 49 | 19 | 18 | 12 |
| [预约与排班](模块/预约与排班.md) | 48 | 16 | 12 | 11 | 1 | 24 | 3 |
| [库存](模块/库存.md) | 103 | 37 | 59 | 13 | 0 | 31 | 14 |
| [规格与类目](模块/规格与类目.md) | 79 | 30 | 26 | 44 | 1 | 8 | 8 |
| [商品](模块/商品.md) | 130 | 62 | 52 | 39 | 11 | 28 | 5 |
| [营销活动](模块/营销活动.md) | 106 | 49 | 38 | 33 | 28 | 7 | 5 |
| [会员](模块/会员.md) | 65 | 17 | 29 | 10 | 25 | 1 | 11 |
| [打印与设备](模块/打印与设备.md) | 76 | 42 | 64 | 4 | 0 | 8 | 3 |
| [消息通知](模块/消息通知.md) | 50 | 6 | 14 | 28 | 8 | 0 | 3 |
| [评价与客服](模块/评价与客服.md) | 36 | 16 | 10 | 18 | 8 | 0 | 3 |
| [内容与媒体](模块/内容与媒体.md) | 35 | 7 | 1 | 31 | 1 | 2 | 0 |
| [连锁与品牌](模块/连锁与品牌.md) | 42 | 0 | 38 | 4 | 0 | 0 | 0 |
| [套餐与计划](模块/套餐与计划.md) | 17 | 8 | 6 | 11 | 0 | 0 | 1 |
| [员工与角色](模块/员工与角色.md) | 61 | 12 | 38 | 23 | 0 | 0 | 20 |
| [主体](模块/主体.md) | 63 | 20 | 47 | 12 | 0 | 4 | 13 |
| [风控](模块/风控.md) | 9 | 3 | 0 | 8 | 1 | 0 | 0 |
| [门店](模块/门店.md) | 182 | 44 | 78 | 77 | 21 | 6 | 18 |
| [报表](模块/报表.md) | 15 | 0 | 6 | 3 | 0 | 6 | 0 |
| [AI](模块/AI.md) | 3 | 0 | 0 | 0 | 0 | 3 | 0 |
| [系统](模块/系统.md) | 34 | 10 | 0 | 23 | 5 | 6 | 1 |
| [其他](模块/其他.md) | 23 | 0 | 8 | 15 | 0 | 0 | 6 |

## pocket 对齐

逐页逐接口见 [pocket页面.md](pocket页面.md)（数据版 [pocket页面.tsv](pocket页面.tsv)：页面编号、页面名、pocket 现调用 → 后端现路径 → 新路径）。pocket 侧怎么改交给 pocket 会话；节奏同 [10-pocket接口对照表](../design/数据库设计/n_base/10-pocket接口对照表.md)：后端新路径上线并在 166 冒烟后再交付，旧路径保留别名到 pocket 发版。

### pocket 在调、后端没有的接口（105）

后端补这些时直接按建议路径做（同一规则），pocket 也直接接新路径，不再经过旧路径。

| 方法 | pocket 现调用 | 建议路径 | 编号参数 | 页面 |
|---|---|---|---|---|
| PUT | `/biz/activity/status` | `/biz/activity/status` |  | T02 活動詳情 |
| POST | `/biz/auth/pos-pin/recovery/challenge/verify` | `/biz/auth/pos-pin/recovery/challenge/verify` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/business-type/feature-matrix` | `/biz/business-type/feature-matrix` |  | H04 門店、H04p 純收款門店、L01 方案、L02 比較方案、L07 採購訂單詳情、Y02 門店詳情 |
| GET | `/biz/business-type/plans` | `/biz/business-type/plans` |  | B02 服務中、B03 服務單詳情、L01 方案、OpeningPlanRoute （路由，未標頁面編號） |
| POST | `/biz/coupon/issue` | `/biz/coupon/issue` |  | T02 活動詳情、V02 會員詳情 |
| PUT | `/biz/coupon/status` | `/biz/coupon/status` |  | T02 活動詳情 |
| GET | `/biz/goods/detail` | `/biz/goods/detail` |  | W02 編輯商品、W03 新增商品 |
| GET | `/biz/goods/draft` | `/biz/goods/draft` |  | W02 編輯商品、W03 新增商品 |
| GET | `/biz/goods/skus/pricing-policy` | `/biz/goods/skus/pricing-policy` |  | W02 編輯商品、W03 新增商品 |
| PUT | `/biz/goods/skus/pricing-policy` | `/biz/goods/skus/pricing-policy` |  | W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/store-price` | `/biz/goods/store-price` |  | W01 商品管理 |
| POST | `/biz/goods/submit` | `/biz/goods/submit` |  | W01 商品管理、W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/toggle` | `/biz/goods/toggle` |  | W01 商品管理 |
| GET | `/biz/inventory/count` | `/biz/inventory/count` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| PUT | `/biz/inventory/count/lines` | `/biz/inventory/count/lines` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/count/post` | `/biz/inventory/count/post` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/count/void` | `/biz/inventory/count/void` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/inbound/post` | `/biz/inventory/inbound/post` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/inbound/void` | `/biz/inventory/inbound/void` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/outbound/post` | `/biz/inventory/outbound/post` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/outbound/void` | `/biz/inventory/outbound/void` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| GET | `/biz/inventory/transfer` | `/biz/inventory/transfer` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/transfer/receive` | `/biz/inventory/transfer/receive` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/transfer/ship` | `/biz/inventory/transfer/ship` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| POST | `/biz/inventory/transfer/void` | `/biz/inventory/transfer/void` |  | J03 進貨收貨、J04 收貨、J05 盤點單、J07 調撥、J08 調撥單、J09 退貨給供應商 |
| GET | `/biz/invoice` | `/biz/invoice` |  | H10 收款結果、H11 訂單列表、H12 訂單詳情 |
| GET | `/biz/invoice-application` | `/biz/invoice-application` |  | I07 發票申請詳情 |
| GET | `/biz/invoice-application/events` | `/biz/invoice-application/events` |  | I07 發票申請詳情 |
| POST | `/biz/invoice-application/issuances` | `/biz/invoice-application/issuances` |  | H10 收款結果、I07 發票申請詳情 |
| GET | `/biz/invoice-application/revisions` | `/biz/invoice-application/revisions` |  | I07 發票申請詳情 |
| POST | `/biz/invoice-application/revisions` | `/biz/invoice-application/revisions` |  | I07 發票申請詳情 |
| POST | `/biz/invoice-channel-account/credentials` | `/biz/invoice-channel-account/credentials` |  | I01 發票設定、I09 新增廠商帳號 |
| POST | `/biz/invoice-channel-request/cancellation` | `/biz/invoice-channel-request/cancellation` |  | I01 發票設定 |
| POST | `/biz/invoice/allowance/cancel` | `/biz/invoice/allowance/cancel` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/allowances` | `/biz/invoice/allowances` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/invoice/documents` | `/biz/invoice/documents` |  | I03 發票詳情 |
| POST | `/biz/invoice/documents` | `/biz/invoice/documents` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| GET | `/biz/invoice/print-facts` | `/biz/invoice/print-facts` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/provider-checks` | `/biz/invoice/provider-checks` |  | H10 收款結果 |
| POST | `/biz/invoice/retransmissions` | `/biz/invoice/retransmissions` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/revocation` | `/biz/invoice/revocation` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/invoice/timeline` | `/biz/invoice/timeline` |  | I03 發票詳情 |
| POST | `/biz/invoice/void` | `/biz/invoice/void` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/member` | `/biz/member` |  | B01 預約、B02 服務中、B03 服務單詳情、B04 簽到、B05 結帳、B21 顧客檔案、B23 技師的今天、C03 會員識別、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值 |
| GET | `/biz/member-segment` | `/biz/member-segment` |  | V12 人群詳情 |
| POST | `/biz/member-segment/remove` | `/biz/member-segment/remove` |  | V12 人群詳情 |
| PUT | `/biz/member-tag` | `/biz/member-tag` |  | V05 標籤管理 |
| POST | `/biz/member-tag/merge` | `/biz/member-tag/merge` |  | V05 標籤管理 |
| POST | `/biz/merchant/payment/refresh` | `/biz/merchant/payment/refresh` |  | Y05 進件進度 |
| POST | `/biz/message/read` | `/biz/message/read` |  | M03 通知 |
| POST | `/biz/my-spec-dim/archive` | `/biz/my-spec-dim/archive` |  | W07 規格管理 |
| POST | `/biz/my-spec-dim/rename` | `/biz/my-spec-dim/rename` |  | W07 規格管理 |
| POST | `/biz/order/full` | `/biz/order/full` |  | H11 訂單列表、H12 訂單詳情、H12b 查詢交易狀態、H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、O01 無單據退貨、O03 退款單、O04 換貨、O06 線上訂單、O07 線上訂單詳情、P01 退款狀態查詢 |
| POST | `/biz/payment/link/reissue` | `/biz/payment/link/reissue` |  | H12 訂單詳情 |
| POST | `/biz/payment/link/void` | `/biz/payment/link/void` |  | H08b 顯示收款碼、H11 訂單列表、H12 訂單詳情 |
| POST | `/biz/payment/offline-record/refund` | `/biz/payment/offline-record/refund` |  | H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、P01 退款狀態查詢 |
| POST | `/biz/payment/order/get` | `/biz/payment/order/get` |  | H05 收銀・掃碼、H05b 收銀・快速收款、H08b 顯示收款碼、H08c 付款連結、H11 訂單列表、H12 訂單詳情、H12b 查詢交易狀態、H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、O01 無單據退貨、O03 退款單、O04 換貨、P01 退款狀態查詢 |
| POST | `/biz/payment/order/query` | `/biz/payment/order/query` |  | H12b 查詢交易狀態 |
| GET | `/biz/print/export` | `/biz/print/export` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| POST | `/biz/print/export/download-grants` | `/biz/print/export/download-grants` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| GET | `/biz/print/invoice/proof-history` | `/biz/print/invoice/proof-history` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| POST | `/biz/service-orders/counter-quote/acceptances` | `/biz/service-orders/counter-quote/acceptances` |  | B05 結帳 |
| POST | `/biz/service-orders/counter-quote/orders` | `/biz/service-orders/counter-quote/orders` |  | B05 結帳 |
| POST | `/biz/store-order/cancel` | `/biz/store-order/cancel` |  | F02 桌台點餐、F04 點菜 |
| POST | `/biz/store-order/get` | `/biz/store-order/get` |  | H07 刷卡、H08b 顯示收款碼、H08c 付款連結、H09 現金、H10 收款結果、H11 訂單列表、H12 訂單詳情、P05 補開票資料 |
| POST | `/biz/store-order/invoice-data/update` | `/biz/store-order/invoice-data/update` |  | P05 補開票資料 |
| POST | `/biz/store-order/terminal-payment/cancel` | `/biz/store-order/terminal-payment/cancel` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/create` | `/biz/store-order/terminal-payment/create` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/get` | `/biz/store-order/terminal-payment/get` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/list` | `/biz/store-order/terminal-payment/list` |  | H11 訂單列表、H12 訂單詳情 |
| POST | `/biz/store-order/terminal-payment/return` | `/biz/store-order/terminal-payment/return` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-refund/create` | `/biz/store-order/terminal-refund/create` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-refund/get` | `/biz/store-order/terminal-refund/get` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store/end-sessions` | `/biz/store/end-sessions` |  | C02 整單優惠、C03 會員識別、C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H04 門店、H04p 純收款門店、H05 收銀・掃碼、H05b 收銀・快速收款、H09 現金、H11 訂單列表、J01 庫存、J02 庫存調整、J03 進貨收貨、J04 收貨、J05 盤點單、J06 效期管理、J07 調撥、J08 調撥單、J09 退貨給供應商、J10 庫存同步設定、J11 同步紀錄與對帳、J12 庫存報表、J13 申請調貨、O01 無單據退貨、O04 換貨、O06 線上訂單、O07 線上訂單詳情、Q01 營業報表、Q02 商品排行、Q03 退款與折扣、Q05 收款報表、SYS-SESSION 登入後的門店上下文與行業端頭、T01 活動與優惠券、T02 活動詳情、T03 新增活動、T04 新增優惠券、T05 活動類型與常用活動、T06 自訂活動類型、T07 推送活動、T08 券核銷紀錄、T09 團購取貨、T10 活動成效、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值、V10 人群、V11 新增人群、V12 人群詳情、W00 商品、W01 商品管理、W02 編輯商品、W03 新增商品、W05 價籤列印、W06 商品分類、W07 規格管理、Z02 門店概況 |
| GET | `/biz/store/entitlements` | `/biz/store/entitlements` |  | C02 整單優惠、C03 會員識別、C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H04 門店、H04p 純收款門店、H05 收銀・掃碼、H05b 收銀・快速收款、H09 現金、H11 訂單列表、J01 庫存、J02 庫存調整、J03 進貨收貨、J04 收貨、J05 盤點單、J06 效期管理、J07 調撥、J08 調撥單、J09 退貨給供應商、J10 庫存同步設定、J11 同步紀錄與對帳、J12 庫存報表、J13 申請調貨、L01 方案、O01 無單據退貨、O04 換貨、O06 線上訂單、O07 線上訂單詳情、Q01 營業報表、Q02 商品排行、Q03 退款與折扣、Q05 收款報表、SYS-SESSION 登入後的門店上下文與行業端頭、T01 活動與優惠券、T02 活動詳情、T03 新增活動、T04 新增優惠券、T05 活動類型與常用活動、T06 自訂活動類型、T07 推送活動、T08 券核銷紀錄、T09 團購取貨、T10 活動成效、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值、V10 人群、V11 新增人群、V12 人群詳情、W00 商品、W01 商品管理、W02 編輯商品、W03 新增商品、W05 價籤列印、W06 商品分類、W07 規格管理、Z02 門店概況 |
| GET | `/biz/store/features` | `/biz/store/features` |  | H00a 啟動與版本檢查、H01f 選擇門店、H02 輸入 PIN、H02d 設定新 PIN、H03 開班 |
| POST | `/biz/store/mall/offline/order/instructions` | `/biz/store/mall/offline/order/instructions` |  | L05 確認訂單 |
| POST | `/biz/store/mall/offline/quotes` | `/biz/store/mall/offline/quotes` |  | L05 確認訂單 |
| GET | `/biz/store/mall/order` | `/biz/store/mall/order` |  | L05 確認訂單 |
| POST | `/biz/store/mall/orders` | `/biz/store/mall/orders` |  | L05 確認訂單 |
| POST | `/biz/store/offline-sale` | `/biz/store/offline-sale` |  | SYS-SYNC 背景補傳（離線單據、補開發票、沽清） |
| GET | `/biz/store/subscription` | `/biz/store/subscription` |  | H04 門店、H04p 純收款門店、L01 方案、L02 比較方案、L03 平台商城、L07 採購訂單詳情、W00 商品、Y02 門店詳情 |
| GET | `/biz/stores/:store/mall/:prefix/claims` | `/biz/store/mall/claims` | store、prefix | L07 採購訂單詳情 |
| POST | `/biz/stores/:store/mall/:prefix/claims` | `/biz/store/mall/claims` | store、prefix | L07 採購訂單詳情 |
| POST | `/biz/stores/:store/mall/:prefix/evidence` | `/biz/store/mall/evidence` | store、prefix | L07 採購訂單詳情 |
| POST | `/biz/stores/:store/mall/:prefix/evidence/content` | `/biz/store/mall/evidence/content` | store、prefix | L07 採購訂單詳情 |
| GET | `/biz/stores/:store/mall/:prefix/instructions` | `/biz/store/mall/instructions` | store、prefix | L07 採購訂單詳情 |
| POST | `/biz/stores/:store/mall/:prefix/instructions` | `/biz/store/mall/instructions` | store、prefix | L07 採購訂單詳情 |
| POST | `/biz/x/food/tasks/:taskNo::verb` | `/biz/x/food/tasks/:taskNo::verb` |  | F02 桌台點餐、F07 外送單、F15 出品看板 |
| POST | `/terminal/pay/v1/me` | `/terminal/pay/v1/me` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/orders/pending` | `/terminal/pay/v1/orders/pending` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/payment/card` | `/terminal/pay/v1/payment/card` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/payment/checkout` | `/terminal/pay/v1/payment/checkout` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/payment/code` | `/terminal/pay/v1/payment/code` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/payment/get` | `/terminal/pay/v1/payment/get` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/refund/card` | `/terminal/pay/v1/refund/card` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/refund/get` | `/terminal/pay/v1/refund/get` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/refund/void` | `/terminal/pay/v1/refund/void` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| POST | `/terminal/pay/v1/store/methods` | `/terminal/pay/v1/store/methods` |  | SYS-P3 P3 刷卡終端（NearPay 終端接口） |
| GET | `:c/orders/:channelOrderNo/lines` | `/:c/order/lines` | channelOrderNo | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
| GET | `:c/providers` | `/:c/providers` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
| GET | `:c/providers/:providerNo/profiles` | `/:c/provider/profiles` | providerNo | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
| GET | `:c/stores/:storeNo/connections` | `/:c/store/connections` | storeNo | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
| GET | `:c/stores/:storeNo/orders` | `/:c/store/orders` | storeNo | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
| GET | `:c/stores/:storeNo/resource-mappings` | `/:c/store/resource-mappings` | storeNo | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜單、F12 編輯菜品、F13 沽清、F14 桌台設定、F15 出品看板、F16 外送平台、F17 預訂、F18 新增預訂、F19 分開付、H05 收銀・掃碼、H05b 收銀・快速收款 |
