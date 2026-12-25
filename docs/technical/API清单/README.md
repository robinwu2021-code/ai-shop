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
| 端点 | 2811 |
| 路径要改 | 843 |
| 其中沿用 n_base 07 已定 | 0 |
| 其中按规则推导 | 3 |
| 推导后撞名、已加后缀 | 1 |
| 仍撞名（要人工定） | 0 |
| 外部契约不改 | 622 |
| pocket 在调的接口 | 680（457 个后端有，223 个后端没有） |
| pocket 已关联接口的页面 | 260 |
| pocket 要换路径的接口 | 4 |
| 其中后端新路径已上线（旧路径留作别名） | 3 |

## 按模块

| 模块 | 端点 | 要改路径 | B端 | 运营端 | C端 | 其他 | pocket 在用 |
|---|---:|---:|---:|---:|---:|---:|---:|
| [餐饮](模块/餐饮.md) | 717 | 151 | 296 | 8 | 39 | 374 | 90 |
| [美业](模块/美业.md) | 150 | 0 | 87 | 0 | 21 | 42 | 87 |
| [渠道对接](模块/渠道对接.md) | 110 | 69 | 72 | 3 | 0 | 35 | 1 |
| [登录与身分](模块/登录与身分.md) | 51 | 9 | 33 | 15 | 0 | 3 | 22 |
| [储值](模块/储值.md) | 25 | 0 | 18 | 0 | 7 | 0 | 11 |
| [权益与卡](模块/权益与卡.md) | 13 | 3 | 2 | 0 | 3 | 8 | 0 |
| [积分](模块/积分.md) | 11 | 2 | 0 | 11 | 0 | 0 | 0 |
| [发票](模块/发票.md) | 93 | 45 | 58 | 22 | 9 | 4 | 24 |
| [结算与财务](模块/结算与财务.md) | 16 | 6 | 6 | 10 | 0 | 0 | 0 |
| [售后退款](模块/售后退款.md) | 62 | 36 | 24 | 20 | 7 | 11 | 6 |
| [收款支付](模块/收款支付.md) | 99 | 44 | 74 | 21 | 1 | 3 | 15 |
| [履约与物流](模块/履约与物流.md) | 70 | 24 | 35 | 28 | 1 | 6 | 11 |
| [订单](模块/订单.md) | 156 | 87 | 64 | 49 | 19 | 24 | 17 |
| [预约与排班](模块/预约与排班.md) | 26 | 16 | 12 | 11 | 1 | 2 | 5 |
| [库存](模块/库存.md) | 104 | 37 | 60 | 13 | 0 | 31 | 15 |
| [规格与类目](模块/规格与类目.md) | 84 | 30 | 30 | 44 | 1 | 9 | 9 |
| [商品](模块/商品.md) | 133 | 62 | 53 | 39 | 11 | 30 | 5 |
| [营销活动](模块/营销活动.md) | 123 | 37 | 56 | 32 | 28 | 7 | 10 |
| [会员](模块/会员.md) | 73 | 17 | 35 | 10 | 27 | 1 | 21 |
| [打印与设备](模块/打印与设备.md) | 80 | 42 | 68 | 4 | 0 | 8 | 17 |
| [消息通知](模块/消息通知.md) | 54 | 6 | 18 | 28 | 8 | 0 | 3 |
| [评价与客服](模块/评价与客服.md) | 36 | 16 | 10 | 18 | 8 | 0 | 3 |
| [内容与媒体](模块/内容与媒体.md) | 35 | 7 | 1 | 31 | 1 | 2 | 1 |
| [连锁与品牌](模块/连锁与品牌.md) | 47 | 0 | 43 | 4 | 0 | 0 | 0 |
| [套餐与计划](模块/套餐与计划.md) | 17 | 8 | 6 | 11 | 0 | 0 | 1 |
| [员工与角色](模块/员工与角色.md) | 62 | 12 | 39 | 23 | 0 | 0 | 20 |
| [主体](模块/主体.md) | 63 | 20 | 47 | 12 | 0 | 4 | 13 |
| [风控](模块/风控.md) | 9 | 3 | 0 | 8 | 1 | 0 | 0 |
| [门店](模块/门店.md) | 185 | 44 | 81 | 77 | 21 | 6 | 19 |
| [报表](模块/报表.md) | 15 | 0 | 6 | 3 | 0 | 6 | 1 |
| [AI](模块/AI.md) | 3 | 0 | 0 | 0 | 0 | 3 | 0 |
| [系统](模块/系统.md) | 34 | 10 | 0 | 23 | 5 | 6 | 1 |
| [其他](模块/其他.md) | 55 | 0 | 40 | 15 | 0 | 0 | 29 |

## pocket 对齐

逐页逐接口见 [pocket页面.md](pocket页面.md)（数据版 [pocket页面.tsv](pocket页面.tsv)：页面编号、页面名、pocket 现调用 → 后端现路径 → 新路径）。pocket 侧怎么改交给 pocket 会话；节奏同 [10-pocket接口对照表](../design/数据库设计/n_base/10-pocket接口对照表.md)：后端新路径上线并在 166 冒烟后再交付，旧路径保留别名到 pocket 发版。

### pocket 在调、后端没有的接口（223）

后端补这些时直接按建议路径做（同一规则），pocket 也直接接新路径，不再经过旧路径。

| 方法 | pocket 现调用 | 建议路径 | 编号参数 | 页面 |
|---|---|---|---|---|
| GET | `/biz/activity/effect` | `/biz/activity/effect` |  | T10 活動成效 |
| PUT | `/biz/activity/status` | `/biz/activity/status` |  | T02 活動詳情 |
| POST | `/biz/after-sale/approve` | `/biz/after-sale/approve` |  | O07 線上訂單詳情 |
| GET | `/biz/after-sale/by-order` | `/biz/after-sale/by-order` |  | O07 線上訂單詳情 |
| POST | `/biz/after-sale/confirm-refund` | `/biz/after-sale/confirm-refund` |  | O07 線上訂單詳情 |
| POST | `/biz/after-sale/receive` | `/biz/after-sale/receive` |  | O07 線上訂單詳情 |
| POST | `/biz/after-sale/reject` | `/biz/after-sale/reject` |  | O07 線上訂單詳情 |
| POST | `/biz/auth/pos-pin/recovery/challenge/verify` | `/biz/auth/pos-pin/recovery/challenge/verify` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/business-type/feature-matrix` | `/biz/business-type/feature-matrix` |  | H04 門店、H04p 純收款門店、L01 方案、L02 比較方案、L07 採購訂單詳情、Y02 門店詳情 |
| GET | `/biz/business-type/plans` | `/biz/business-type/plans` |  | B02 服務中、B03 服務單詳情、L01 方案、OpeningPlanRoute （路由，未標頁面編號） |
| GET | `/biz/coupon-redeem` | `/biz/coupon-redeem` |  | T11 核銷兌換券 |
| POST | `/biz/coupon/issue` | `/biz/coupon/issue` |  | T02 活動詳情、V02 會員詳情 |
| PUT | `/biz/coupon/status` | `/biz/coupon/status` |  | T02 活動詳情 |
| GET | `/biz/goods/detail` | `/biz/goods/detail` |  | F42 加料、W02 編輯商品、W03 新增商品 |
| GET | `/biz/goods/draft` | `/biz/goods/draft` |  | F42 加料、W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/inv-mode` | `/biz/goods/inv-mode` |  | F42 加料 |
| POST | `/biz/goods/publish` | `/biz/goods/publish` |  | F42 加料 |
| GET | `/biz/goods/skus/pricing-policy` | `/biz/goods/skus/pricing-policy` |  | F42 加料、W02 編輯商品、W03 新增商品 |
| PUT | `/biz/goods/skus/pricing-policy` | `/biz/goods/skus/pricing-policy` |  | W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/skus/pricing-policy/update` | `/biz/goods/skus/pricing-policy/update` |  | F42 加料 |
| POST | `/biz/goods/store-price` | `/biz/goods/store-price` |  | F42 加料、W01 商品管理、W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/store-stock` | `/biz/goods/store-stock` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/goods/submit` | `/biz/goods/submit` |  | F42 加料、W01 商品管理、W02 編輯商品、W03 新增商品 |
| POST | `/biz/goods/toggle` | `/biz/goods/toggle` |  | F42 加料、W01 商品管理、W02 編輯商品、W03 新增商品 |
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
| POST | `/biz/invoice-channel-account/verification` | `/biz/invoice-channel-account/verification` |  | I05 廠商帳號 |
| POST | `/biz/invoice-channel-request/cancellation` | `/biz/invoice-channel-request/cancellation` |  | I01 發票設定 |
| POST | `/biz/invoice/allowance/cancel` | `/biz/invoice/allowance/cancel` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/allowances` | `/biz/invoice/allowances` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/invoice/documents` | `/biz/invoice/documents` |  | I03 發票詳情 |
| POST | `/biz/invoice/documents` | `/biz/invoice/documents` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| GET | `/biz/invoice/print-facts` | `/biz/invoice/print-facts` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/provider-checks` | `/biz/invoice/provider-checks` |  | H10 收款結果 |
| POST | `/biz/invoice/reissue` | `/biz/invoice/reissue` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/retransmissions` | `/biz/invoice/retransmissions` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/invoice/revocation` | `/biz/invoice/revocation` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/invoice/timeline` | `/biz/invoice/timeline` |  | I03 發票詳情 |
| POST | `/biz/invoice/void` | `/biz/invoice/void` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/member` | `/biz/member` |  | B01 預約、B02 服務中、B03 服務單詳情、B04 簽到、B05 結帳、B10 美業門店、B12 代客預約、B13 服務項目、B14 編輯服務項目、B15 技師、B18 業績與提成、B20 療程卡、B21 顧客檔案、B22 線上預約設定、B23 技師的今天、B24 現場開單、B25 顧客、B26 待處理、B34 操作紀錄、C03 會員識別、F21 帳單、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值、V12 人群詳情 |
| POST | `/biz/member-reach/task/cancel` | `/biz/member-reach/task/cancel` |  | T13 推送詳情 |
| GET | `/biz/member-reach/task/detail` | `/biz/member-reach/task/detail` |  | T13 推送詳情 |
| GET | `/biz/member-segment` | `/biz/member-segment` |  | V12 人群詳情 |
| POST | `/biz/member-segment/remove` | `/biz/member-segment/remove` |  | V12 人群詳情 |
| PUT | `/biz/member-tag` | `/biz/member-tag` |  | V05 標籤管理 |
| POST | `/biz/member-tag/merge` | `/biz/member-tag/merge` |  | V05 標籤管理 |
| GET | `/biz/member-tag/usage` | `/biz/member-tag/usage` |  | V05 標籤管理 |
| POST | `/biz/member/update` | `/biz/member/update` |  | V02 會員詳情 |
| POST | `/biz/merchant/payment/refresh` | `/biz/merchant/payment/refresh` |  | Y05 進件進度 |
| POST | `/biz/message/read` | `/biz/message/read` |  | M03 通知 |
| POST | `/biz/my-spec-dim/archive` | `/biz/my-spec-dim/archive` |  | W07 規格管理 |
| POST | `/biz/my-spec-dim/rename` | `/biz/my-spec-dim/rename` |  | W07 規格管理 |
| POST | `/biz/order/delivered` | `/biz/order/delivered` |  | O07 線上訂單詳情 |
| GET | `/biz/order/full` | `/biz/order/full` |  | H11 訂單列表、H12 訂單詳情、H12b 查詢交易狀態、H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、O01 無單據退貨、O03 退款單、O04 換貨、O06 線上訂單、O07 線上訂單詳情、P01 退款狀態查詢 |
| POST | `/biz/order/full` | `/biz/order/full` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/order/prepare` | `/biz/order/prepare` |  | O07 線上訂單詳情 |
| POST | `/biz/order/ship` | `/biz/order/ship` |  | O07 線上訂單詳情 |
| GET | `/biz/pay/v2/onboarding/draft` | `/biz/pay/v2/onboarding/draft` |  | Y04 門店進件 |
| POST | `/biz/pay/v2/onboarding/draft` | `/biz/pay/v2/onboarding/draft` |  | Y04 門店進件 |
| GET | `/biz/pay/v2/onboarding/draft/command` | `/biz/pay/v2/onboarding/draft/command` |  | Y04 門店進件 |
| POST | `/biz/pay/v2/onboarding/draft/confirm` | `/biz/pay/v2/onboarding/draft/confirm` |  | Y04 門店進件 |
| POST | `/biz/payment/link/reissue` | `/biz/payment/link/reissue` |  | H12 訂單詳情 |
| POST | `/biz/payment/link/void` | `/biz/payment/link/void` |  | H08b 顯示收款碼、H08c 付款連結、H11 訂單列表、H12 訂單詳情 |
| POST | `/biz/payment/offline-record/refund` | `/biz/payment/offline-record/refund` |  | H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、P01 退款狀態查詢 |
| POST | `/biz/payment/offline-record/void` | `/biz/payment/offline-record/void` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/payment/order` | `/biz/payment/order` |  | H05 收銀・掃碼、H05b 收銀・快速收款、H08b 顯示收款碼、H08c 付款連結、H11 訂單列表、H12 訂單詳情、H12b 查詢交易狀態、H13 退單・選商品、H14 退款確認、H15 店長授權、H16 退款結果、O01 無單據退貨、O03 退款單、O04 換貨、P01 退款狀態查詢 |
| POST | `/biz/payment/order/query` | `/biz/payment/order/query` |  | H12b 查詢交易狀態 |
| GET | `/biz/pricing/fee-rule` | `/biz/pricing/fee-rule` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/pricing/fee-rule` | `/biz/pricing/fee-rule` |  | F45 費用 |
| GET | `/biz/print/agent` | `/biz/print/agent` |  | K07 設為列印主機、K08 列印主機狀態、K09 沒印出來的單 |
| POST | `/biz/print/agent/enrollments` | `/biz/print/agent/enrollments` |  | K07 設為列印主機 |
| GET | `/biz/print/export` | `/biz/print/export` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| POST | `/biz/print/export/download-grants` | `/biz/print/export/download-grants` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| GET | `/biz/print/invoice/proof-history` | `/biz/print/invoice/proof-history` |  | H07 刷卡、H10 收款結果、I03 發票詳情 |
| POST | `/biz/print/job/cancellations` | `/biz/print/job/cancellations` |  | K09 沒印出來的單 |
| GET | `/biz/print/job/document` | `/biz/print/job/document` |  | K08 列印主機狀態、K09 沒印出來的單 |
| POST | `/biz/print/job/manual-confirmations` | `/biz/print/job/manual-confirmations` |  | K09 沒印出來的單 |
| POST | `/biz/print/job/reprints` | `/biz/print/job/reprints` |  | K09 沒印出來的單 |
| POST | `/biz/print/job/stale-releases` | `/biz/print/job/stale-releases` |  | K09 沒印出來的單 |
| GET | `/biz/print/printer` | `/biz/print/printer` |  | K07 設為列印主機、K08 列印主機狀態 |
| POST | `/biz/print/printer/connection-changes` | `/biz/print/printer/connection-changes` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/print/printer/probes` | `/biz/print/printer/probes` |  | K07 設為列印主機、K08 列印主機狀態 |
| POST | `/biz/print/printer/status-changes` | `/biz/print/printer/status-changes` |  | K07 設為列印主機 |
| POST | `/biz/print/printer/test-jobs` | `/biz/print/printer/test-jobs` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/print/printer/update` | `/biz/print/printer/update` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/print/route/version/publish` | `/biz/print/route/version/publish` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/print/route/versions` | `/biz/print/route/versions` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/print/route/versions` | `/biz/print/route/versions` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/print/scene-policy/update` | `/biz/print/scene-policy/update` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| GET | `/biz/store-order` | `/biz/store-order` |  | H05 收銀・掃碼、H05b 收銀・快速收款、H06 選付款方式、H07 刷卡、H08b 顯示收款碼、H08c 付款連結、H09 現金、H10 收款結果、H11 訂單列表、H12 訂單詳情、P05 補開票資料 |
| POST | `/biz/store-order/cancel` | `/biz/store-order/cancel` |  | B05 結帳、F21 帳單、F23 先付單、F40 訂單異常、H12 訂單詳情 |
| POST | `/biz/store-order/get` | `/biz/store-order/get` |  | F01 點餐、F04 點菜、F10 餐飲門店、F19 分開付、F21 帳單、F23 先付單、F40 訂單異常、F41 餐飲訂單 |
| POST | `/biz/store-order/invoice-data/update` | `/biz/store-order/invoice-data/update` |  | P05 補開票資料 |
| POST | `/biz/store-order/terminal-payment/cancel` | `/biz/store-order/terminal-payment/cancel` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/create` | `/biz/store-order/terminal-payment/create` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/get` | `/biz/store-order/terminal-payment/get` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-payment/list` | `/biz/store-order/terminal-payment/list` |  | H11 訂單列表、H12 訂單詳情 |
| POST | `/biz/store-order/terminal-payment/return` | `/biz/store-order/terminal-payment/return` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-refund/create` | `/biz/store-order/terminal-refund/create` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store-order/terminal-refund/get` | `/biz/store-order/terminal-refund/get` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store/end-sessions` | `/biz/store/end-sessions` |  | B01 預約、B02 服務中、B03 服務單詳情、B04 簽到、B05 結帳、B10 美業門店、B12 代客預約、B13 服務項目、B14 編輯服務項目、B15 技師、B18 業績與提成、B20 療程卡、B21 顧客檔案、B22 線上預約設定、B23 技師的今天、B24 現場開單、B25 顧客、B26 待處理、B34 操作紀錄、C02 整單優惠、C03 會員識別、C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜品、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F30 點餐設定、F31 供應菜單、F33 口味、F34 編輯口味、F35 套餐內容、F36 出品站、F37 編輯出品站、F40 訂單異常、F41 餐飲訂單、F42 加料、F43 套餐、F45 費用、F47 餐飲設定、F48 營業時間、F49 餐飲日結、F50 桌台使用紀錄、F51 餐飲日報、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H04 門店、H04p 純收款門店、H05 收銀・掃碼、H05b 收銀・快速收款、H06 選付款方式、H09 現金、H10 收款結果、H11 訂單列表、J01 庫存、J02 庫存調整、J03 進貨收貨、J04 收貨、J05 盤點單、J06 效期管理、J07 調撥、J08 調撥單、J09 退貨給供應商、J10 庫存同步設定、J11 同步紀錄與對帳、J12 庫存報表、J13 申請調貨、J14 可售量、J15 可售量對齊、O01 無單據退貨、O04 換貨、O06 線上訂單、O07 線上訂單詳情、Q01 營業報表、Q02 商品排行、Q03 退款與折扣、Q05 收款報表、SYS-SESSION 登入後的門店上下文與行業端頭、T01 活動與優惠券、T02 活動詳情、T03 新增活動、T04 新增優惠券、T05 活動類型與常用活動、T06 自訂活動類型、T07 推送活動、T08 券核銷紀錄、T09 團購取貨、T10 活動成效、T11 核銷兌換券、T12 推送紀錄、T13 推送詳情、T14 次卡、T15 次卡詳情、T16 新增與修改次卡、T17 自動發券、T18 設定自動發券、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值、V10 人群、V11 新增人群、V12 人群詳情、V13 會員設定、V14 會員等級規則、V15 儲值方案、V16 儲值單、W00 商品、W01 商品管理、W02 編輯商品、W03 新增商品、W05 價籤列印、W06 商品分類、W07 規格管理、Z02 門店概況 |
| GET | `/biz/store/entitlements` | `/biz/store/entitlements` |  | B01 預約、B02 服務中、B03 服務單詳情、B04 簽到、B05 結帳、B10 美業門店、B12 代客預約、B13 服務項目、B14 編輯服務項目、B15 技師、B18 業績與提成、B20 療程卡、B21 顧客檔案、B22 線上預約設定、B23 技師的今天、B24 現場開單、B25 顧客、B26 待處理、B34 操作紀錄、C02 整單優惠、C03 會員識別、C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜品、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F30 點餐設定、F31 供應菜單、F33 口味、F34 編輯口味、F35 套餐內容、F36 出品站、F37 編輯出品站、F40 訂單異常、F41 餐飲訂單、F42 加料、F43 套餐、F45 費用、F47 餐飲設定、F48 營業時間、F49 餐飲日結、F50 桌台使用紀錄、F51 餐飲日報、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H04 門店、H04p 純收款門店、H05 收銀・掃碼、H05b 收銀・快速收款、H06 選付款方式、H09 現金、H10 收款結果、H11 訂單列表、J01 庫存、J02 庫存調整、J03 進貨收貨、J04 收貨、J05 盤點單、J06 效期管理、J07 調撥、J08 調撥單、J09 退貨給供應商、J10 庫存同步設定、J11 同步紀錄與對帳、J12 庫存報表、J13 申請調貨、J14 可售量、J15 可售量對齊、L01 方案、O01 無單據退貨、O04 換貨、O06 線上訂單、O07 線上訂單詳情、Q01 營業報表、Q02 商品排行、Q03 退款與折扣、Q05 收款報表、SYS-SESSION 登入後的門店上下文與行業端頭、T01 活動與優惠券、T02 活動詳情、T03 新增活動、T04 新增優惠券、T05 活動類型與常用活動、T06 自訂活動類型、T07 推送活動、T08 券核銷紀錄、T09 團購取貨、T10 活動成效、T11 核銷兌換券、T12 推送紀錄、T13 推送詳情、T14 次卡、T15 次卡詳情、T16 新增與修改次卡、T17 自動發券、T18 設定自動發券、V01 會員列表、V02 會員詳情、V03 新增會員、V04 積分明細、V05 標籤管理、V06 會員消費紀錄、V07 儲值紀錄、V08 等級與積分規則、V09 儲值加值、V10 人群、V11 新增人群、V12 人群詳情、V13 會員設定、V14 會員等級規則、V15 儲值方案、V16 儲值單、W00 商品、W01 商品管理、W02 編輯商品、W03 新增商品、W05 價籤列印、W06 商品分類、W07 規格管理、Z02 門店概況 |
| GET | `/biz/store/features` | `/biz/store/features` |  | H00a 啟動與版本檢查、H01f 選擇門店、H02 輸入 PIN、H02d 設定新 PIN、H03 開班 |
| GET | `/biz/store/mall/offline/order/claims` | `/biz/store/mall/offline/order/claims` |  | L07 採購訂單詳情 |
| POST | `/biz/store/mall/offline/order/claims` | `/biz/store/mall/offline/order/claims` |  | L07 採購訂單詳情 |
| POST | `/biz/store/mall/offline/order/evidence` | `/biz/store/mall/offline/order/evidence` |  | L07 採購訂單詳情 |
| POST | `/biz/store/mall/offline/order/evidence/content` | `/biz/store/mall/offline/order/evidence/content` |  | L07 採購訂單詳情 |
| GET | `/biz/store/mall/offline/order/instructions` | `/biz/store/mall/offline/order/instructions` |  | L07 採購訂單詳情 |
| POST | `/biz/store/mall/offline/order/instructions` | `/biz/store/mall/offline/order/instructions` |  | L05 確認訂單、L07 採購訂單詳情 |
| POST | `/biz/store/mall/offline/quotes` | `/biz/store/mall/offline/quotes` |  | L05 確認訂單 |
| POST | `/biz/store/mall/offline/upgrade-quotes` | `/biz/store/mall/offline/upgrade-quotes` |  | L05 確認訂單 |
| GET | `/biz/store/mall/order` | `/biz/store/mall/order` |  | L05 確認訂單、L07 採購訂單詳情 |
| GET | `/biz/store/mall/orders` | `/biz/store/mall/orders` |  | H11 訂單列表、L05 確認訂單、L06 採購訂單 |
| POST | `/biz/store/mall/orders` | `/biz/store/mall/orders` |  | L05 確認訂單 |
| GET | `/biz/store/mall/products` | `/biz/store/mall/products` |  | L03 平台商城、L04 商品詳情、L05 確認訂單 |
| POST | `/biz/store/mall/quotes` | `/biz/store/mall/quotes` |  | L05 確認訂單 |
| POST | `/biz/store/offline-sale` | `/biz/store/offline-sale` |  | SYS-SYNC 背景補傳（離線單據、補開發票、沽清） |
| GET | `/biz/store/stock-alignment` | `/biz/store/stock-alignment` |  | J15 可售量對齊 |
| GET | `/biz/store/stock-alignment/batch` | `/biz/store/stock-alignment/batch` |  | J15 可售量對齊 |
| POST | `/biz/store/stock-alignment/batch/confirm` | `/biz/store/stock-alignment/batch/confirm` |  | J15 可售量對齊 |
| POST | `/biz/store/stock-alignment/preview` | `/biz/store/stock-alignment/preview` |  | J15 可售量對齊 |
| GET | `/biz/store/stock-overview` | `/biz/store/stock-overview` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/store/stock-overview/batch` | `/biz/store/stock-overview/batch` |  | J15 可售量對齊 |
| GET | `/biz/store/stock-sync` | `/biz/store/stock-sync` |  | J15 可售量對齊 |
| GET | `/biz/store/subscription` | `/biz/store/subscription` |  | H04 門店、H04p 純收款門店、L01 方案、L02 比較方案、L03 平台商城、L05 確認訂單、L07 採購訂單詳情、W00 商品、Y02 門店詳情 |
| GET | `/biz/x/commerce/operation` | `/biz/x/commerce/operation` |  | F07 外送單 |
| POST | `/biz/x/commerce/order/accept` | `/biz/x/commerce/order/accept` |  | F07 外送單 |
| GET | `/biz/x/commerce/order/lines` | `/biz/x/commerce/order/lines` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/commerce/order/reject` | `/biz/x/commerce/order/reject` |  | F07 外送單 |
| GET | `/biz/x/commerce/provider/profiles` | `/biz/x/commerce/provider/profiles` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| GET | `/biz/x/commerce/store/connections` | `/biz/x/commerce/store/connections` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| GET | `/biz/x/commerce/store/orders` | `/biz/x/commerce/store/orders` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| GET | `/biz/x/commerce/store/resource-mappings` | `/biz/x/commerce/store/resource-mappings` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/bundle/create` | `/biz/x/food/bundle/create` |  | F35 套餐內容 |
| POST | `/biz/x/food/bundle/definition/update` | `/biz/x/food/bundle/definition/update` |  | F35 套餐內容 |
| POST | `/biz/x/food/bundle/list` | `/biz/x/food/bundle/list` |  | F11 菜品、F47 餐飲設定 |
| POST | `/biz/x/food/bundle/publish` | `/biz/x/food/bundle/publish` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/catalog/get` | `/biz/x/food/catalog/get` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜品、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/config-revision/list` | `/biz/x/food/config-revision/list` |  | F47 餐飲設定 |
| POST | `/biz/x/food/device/list` | `/biz/x/food/device/list` |  | F25 提醒規則 |
| POST | `/biz/x/food/dish/get` | `/biz/x/food/dish/get` |  | F33 口味、F42 加料、F43 套餐 |
| POST | `/biz/x/food/dish/list` | `/biz/x/food/dish/list` |  | F11 菜品、F33 口味、F42 加料、F47 餐飲設定 |
| POST | `/biz/x/food/dish/update` | `/biz/x/food/dish/update` |  | F42 加料、F43 套餐 |
| POST | `/biz/x/food/menu/create` | `/biz/x/food/menu/create` |  | F31 供應菜單 |
| POST | `/biz/x/food/menu/definition/update` | `/biz/x/food/menu/definition/update` |  | F31 供應菜單 |
| POST | `/biz/x/food/menu/get` | `/biz/x/food/menu/get` |  | F11 菜品、F31 供應菜單、F47 餐飲設定 |
| POST | `/biz/x/food/menu/list` | `/biz/x/food/menu/list` |  | F11 菜品、F31 供應菜單、F47 餐飲設定 |
| POST | `/biz/x/food/menu/publish` | `/biz/x/food/menu/publish` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/menu/update` | `/biz/x/food/menu/update` |  | F31 供應菜單 |
| POST | `/biz/x/food/menus/disable` | `/biz/x/food/menus/disable` |  | F31 供應菜單 |
| POST | `/biz/x/food/modifier/create` | `/biz/x/food/modifier/create` |  | F42 加料 |
| POST | `/biz/x/food/modifier/list` | `/biz/x/food/modifier/list` |  | F33 口味、F42 加料、F47 餐飲設定 |
| POST | `/biz/x/food/modifier/publish` | `/biz/x/food/modifier/publish` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/modifier/update` | `/biz/x/food/modifier/update` |  | F42 加料 |
| POST | `/biz/x/food/option-group/create` | `/biz/x/food/option-group/create` |  | F34 編輯口味、F42 加料 |
| POST | `/biz/x/food/option-group/get` | `/biz/x/food/option-group/get` |  | F34 編輯口味、F42 加料 |
| POST | `/biz/x/food/option-group/item/update` | `/biz/x/food/option-group/item/update` |  | F34 編輯口味、F42 加料 |
| POST | `/biz/x/food/option-group/list` | `/biz/x/food/option-group/list` |  | F33 口味、F42 加料、F47 餐飲設定 |
| POST | `/biz/x/food/option-group/publish` | `/biz/x/food/option-group/publish` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/queue-ticket/call` | `/biz/x/food/queue-ticket/call` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/cancel` | `/biz/x/food/queue-ticket/cancel` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/get` | `/biz/x/food/queue-ticket/get` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/list` | `/biz/x/food/queue-ticket/list` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/no-show/create` | `/biz/x/food/queue-ticket/no-show/create` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/seat` | `/biz/x/food/queue-ticket/seat` |  | F26 候位 |
| POST | `/biz/x/food/queue-ticket/seating/resume` | `/biz/x/food/queue-ticket/seating/resume` |  | F26 候位 |
| POST | `/biz/x/food/quote/confirm` | `/biz/x/food/quote/confirm` |  | F02 桌台點餐、F04 點菜、F52 贈送、F53 併台、F54 拆單 |
| POST | `/biz/x/food/quote/create` | `/biz/x/food/quote/create` |  | F02 桌台點餐、F04 點菜、F52 贈送、F53 併台、F54 拆單 |
| POST | `/biz/x/food/recipe/list` | `/biz/x/food/recipe/list` |  | F11 菜品、F42 加料 |
| POST | `/biz/x/food/reservation/arrive` | `/biz/x/food/reservation/arrive` |  | F01 點餐、F17 預訂 |
| POST | `/biz/x/food/reservation/cancel` | `/biz/x/food/reservation/cancel` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/reservation/create` | `/biz/x/food/reservation/create` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/reservation/get` | `/biz/x/food/reservation/get` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/reservation/list` | `/biz/x/food/reservation/list` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/reservation/no-show/create` | `/biz/x/food/reservation/no-show/create` |  | F01 點餐、F17 預訂 |
| POST | `/biz/x/food/reservation/update` | `/biz/x/food/reservation/update` |  | SYS-OTHER 未歸屬（沒有頁面或系統資源追到） |
| POST | `/biz/x/food/return/approval/get` | `/biz/x/food/return/approval/get` |  | F02 桌台點餐、F22 退菜申請 |
| POST | `/biz/x/food/return/create` | `/biz/x/food/return/create` |  | F02 桌台點餐、F22 退菜申請 |
| POST | `/biz/x/food/return/get` | `/biz/x/food/return/get` |  | F02 桌台點餐、F04 點菜、F19 分開付、F21 帳單、F22 退菜申請、F23 先付單、F40 訂單異常 |
| POST | `/biz/x/food/return/kitchen/decide` | `/biz/x/food/return/kitchen/decide` |  | F02 桌台點餐、F22 退菜申請 |
| POST | `/biz/x/food/sales-restriction/list` | `/biz/x/food/sales-restriction/list` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜品、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/sales-restriction/update` | `/biz/x/food/sales-restriction/update` |  | F13 沽清、F15 出品看板、SYS-SYNC 背景補傳（離線單據、補開發票、沽清） |
| POST | `/biz/x/food/settlement/get` | `/biz/x/food/settlement/get` |  | F19 分開付、F21 帳單、F23 先付單、F40 訂單異常、H10 收款結果 |
| POST | `/biz/x/food/sku-route/update` | `/biz/x/food/sku-route/update` |  | F36 出品站、F37 編輯出品站、F42 加料 |
| POST | `/biz/x/food/station/create` | `/biz/x/food/station/create` |  | F37 編輯出品站 |
| POST | `/biz/x/food/station/get` | `/biz/x/food/station/get` |  | F36 出品站、F37 編輯出品站、F42 加料 |
| POST | `/biz/x/food/station/list` | `/biz/x/food/station/list` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F11 菜品、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F36 出品站、F40 訂單異常、F41 餐飲訂單、F42 加料、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/station/publish` | `/biz/x/food/station/publish` |  | F36 出品站、F37 編輯出品站、F42 加料 |
| POST | `/biz/x/food/station/update` | `/biz/x/food/station/update` |  | F37 編輯出品站 |
| POST | `/biz/x/food/task/cancel` | `/biz/x/food/task/cancel` |  | F02 桌台點餐、F07 外送單、F15 出品看板、F22 退菜申請、F23 先付單、F24 服務提醒、F28 待上菜、F40 訂單異常 |
| POST | `/biz/x/food/task/hold` | `/biz/x/food/task/hold` |  | F02 桌台點餐、F07 外送單、F15 出品看板、F22 退菜申請、F23 先付單、F24 服務提醒、F28 待上菜 |
| POST | `/biz/x/food/task/list` | `/biz/x/food/task/list` |  | C07 查價與庫存、F01 點餐、F02 桌台點餐、F04 點菜、F07 外送單、F10 餐飲門店、F13 沽清、F14 桌區與桌台、F15 出品看板、F16 外送平台、F17 預訂、F19 分開付、F20 掃碼點餐、F21 帳單、F22 退菜申請、F23 先付單、F24 服務提醒、F25 提醒規則、F26 候位、F27 桌台操作紀錄、F28 待上菜、F40 訂單異常、F41 餐飲訂單、F49 餐飲日結、F50 桌台使用紀錄、F52 贈送、F53 併台、F54 拆單、F55 贈菜紀錄、H05 收銀・掃碼、H05b 收銀・快速收款、H10 收款結果 |
| POST | `/biz/x/food/task/loss/create` | `/biz/x/food/task/loss/create` |  | F40 訂單異常 |
| POST | `/biz/x/food/task/ready` | `/biz/x/food/task/ready` |  | F01 點餐、F02 桌台點餐、F07 外送單、F15 出品看板、F22 退菜申請、F23 先付單、F24 服務提醒、F28 待上菜、F41 餐飲訂單 |
| POST | `/biz/x/food/task/start` | `/biz/x/food/task/start` |  | F01 點餐、F02 桌台點餐、F07 外送單、F15 出品看板、F22 退菜申請、F23 先付單、F24 服務提醒、F28 待上菜、F41 餐飲訂單 |
| POST | `/biz/x/food/task/urge` | `/biz/x/food/task/urge` |  | F02 桌台點餐、F07 外送單、F15 出品看板、F22 退菜申請、F23 先付單、F24 服務提醒、F28 待上菜 |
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
