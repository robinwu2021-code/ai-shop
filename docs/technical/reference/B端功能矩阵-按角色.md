# B 端功能矩阵 · 按角色

> **本文是生成的**：`node scripts/gen-biz-role-matrix.mjs`。改了 `BizPerms` 或
> `BizEndpointPermTest.REQUIRED` 之后重跑一次，不要手改这份产物。

> 三份来源：权限点取自 `BizPerms`，角色→权限取自 `BizPerms.ROLE_PERMS`，
> 端点→权限取自 `BizEndpointPermTest.REQUIRED` —— 最后那份是唯一**被守卫强制对过账**的
> 清单（每个 `/biz` 端点都必须在里面有个说法，漏登记就红），所以比任何手写文档都可信。

统计：**6 个角色 × 58 个权限点 × 647 个受控端点**。

## 一、角色 × 权限

`OWNER` 是 `*` —— **不是「拥有全部权限点」，是「不走这张表」**。新增权限点时 OWNER 自动有，
其余角色需要显式加：老板不该因为上了个新功能就被锁在外面。

| 权限点 | 含义 | 端点数 | OWNER | MANAGER | CLERK | PICKER | COURIER | CS |
|---|---|---|---|---|---|---|---|---|
| `STORE_ADMIN` | 建店、改名、停用、设默认店、挂收款号 | 124 | ✅ | — | — | — | — | — |
| `STOCK` | 改库存（含门店库存） | 53 | ✅ | — | — | ✅ | — | — |
| `GOODS` | 建/改商品、上下架、规格模板、识图 | 47 | ✅ | — | — | — | — | — |
| `CAMPAIGN` | 营销活动、开团、报价 | 42 | ✅ | — | — | — | — | — |
| `CUSTOMER` | 顾客列表（含累计消费额）、经营数据 | 29 | ✅ | — | — | — | — | — |
| `STORE` | 门店经营面：装修、配送规则、店铺码、分享物料 | 28 | ✅ | — | — | — | — | — |
| `FINANCE` | 结算账单、费率卡、收款进件、积分开关 | 20 | ✅ | — | — | — | — | — |
| `VERIFY` | 核销、批量核销、按码搜索 | 17 | ✅ | — | — | — | — | — |
| `ORDER_VIEW` | 订单列表与详情、工作台待办 | 17 | ✅ | ✅ | — | — | — | — |
| `INVOICE_READ` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 17 | ✅ | — | — | — | — | — |
| `PRINT_READ` | 外部收款更正与作废，不含退款 | 16 | ✅ | — | — | — | — | — |
| `INVOICE_SETUP` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 15 | ✅ | — | — | — | — | — |
| `SHIP` | 发货、标记自送送达 | 14 | ✅ | — | — | — | — | — |
| `PRINT_CONFIG` | 外部收款更正与作废，不含退款 | 14 | ✅ | — | — | — | — | — |
| `AFTERSALE` | 售后同意/驳回/收货 | 13 | ✅ | — | — | — | — | — |
| `PRINT_RESOLVE` | 外部收款更正与作废，不含退款 | 12 | ✅ | — | — | — | — | — |
| `ORDER_CREATE` | 门店零售单（TDD-统一订单与开票资料）：店员在 POS 给散客建单 | 9 | ✅ | — | ✅ | — | — | — |
| `SV_RECHARGE_CREATE` | 查看主体级权益目录，不授予变更能力 | 9 | ✅ | — | — | — | — | — |
| `INVOICE_ISSUE` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 8 | ✅ | — | — | — | — | — |
| `RECEIVE` | 到货登记、分拣单、短少上报 | 7 | ✅ | — | — | ✅ | — | — |
| `SV_ACCOUNT_READ` | 查看主体级权益目录，不授予变更能力 | 7 | ✅ | — | — | — | — | — |
| `REVIEW` | 评价回复、差评申诉 | 6 | ✅ | — | — | — | — | ✅ |
| `PRINT_DEVICE` | 外部收款更正与作废，不含退款 | 6 | ✅ | — | — | — | — | — |
| `PRICING_CONFIG_PUBLISH` | Shared pricing configuration: read, draf | 5 | ✅ | — | — | — | — | — |
| `SV_CONSUME_CREATE` | 查看主体级权益目录，不授予变更能力 | 5 | ✅ | — | — | — | — | — |
| `PRICING_TAX_UPDATE` | 修改全主体所有门店的税配置，仅主体属主，不可按门店委派 | 4 | ✅ | — | — | — | — | — |
| `PRICING_CONFIG_READ` | Shared pricing configuration: read, draf | 4 | ✅ | — | — | — | — | — |
| `ENT_READ` | 查看主体级权益目录，不授予变更能力 | 4 | ✅ | — | — | — | — | — |
| `INVOICE_VOID` | 发票（ADR-063）：查、开、作废与折让、税制与号段设置 | 4 | ✅ | — | — | — | — | — |
| `CASH_RECEIVE` | 确认整笔线下实收；独立收款授权，旧到货登记与订单查看权限不能代替 | 3 | ✅ | — | ✅ | — | — | — |
| `ENT_USE` | 查看主体级权益目录，不授予变更能力 | 3 | ✅ | — | — | — | — | — |
| `PRINT_SUBMIT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `PRINT_REPRINT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `PRINT_EXPORT` | 外部收款更正与作废，不含退款 | 3 | ✅ | — | — | — | — | — |
| `DELIVERY_SELF` | 装置软件更新 | 3 | ✅ | — | — | — | ✅ | — |
| `PRICING_CONFIG_UPDATE` | Shared pricing configuration: read, draf | 2 | ✅ | — | — | — | — | — |
| `SV_PLAN_READ` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `SV_PLAN_MANAGE` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `SV_RECHARGE_RECEIVE` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `SV_RECHARGE_READ` | 查看主体级权益目录，不授予变更能力 | 2 | ✅ | — | — | — | — | — |
| `ENT_TEMPLATE_WRITE` | 编辑权益草稿，不能发布 | 2 | ✅ | — | — | — | — | — |
| `ENT_TEMPLATE_PUBLISH` | 发布与停发影响全主体，需单独授权 | 2 | ✅ | — | — | — | — | — |
| `PRINT_SIMULATE` | 外部收款更正与作废，不含退款 | 2 | ✅ | — | — | — | — | — |
| `ENT_ISSUE` | 查看主体级权益目录，不授予变更能力 | 1 | ✅ | — | — | — | — | — |
| `ENT_ISSUE_MANAGE` | 调整发行容量，不直接发放实例 | 1 | ✅ | — | — | — | — | — |
| `PRINT_EXTRA` | 外部收款更正与作废，不含退款 | 1 | ✅ | — | — | — | — | — |
| `PRICING_TAX_READ` | 查看当前授权商家的有效税配置 | 0 | ✅ | — | — | — | — | — |
| `ORDER_REPRICE` | 建门店零售单时按不同于商品价的成交价卖（改价） | 0 | ✅ | — | — | — | — | — |
| `REPORT_EXPORT` | 改库存（含门店库存） | 0 | ✅ | — | — | — | — | — |
| `ENT_TEMPLATE_READ` | 查看主体级权益目录，不授予变更能力 | 0 | ✅ | — | — | — | — | — |
| `BOOKING_VIEW` | Cross-industry appointment reading; gran | 0 | ✅ | — | — | — | — | — |
| `BOOKING_MANAGE` | Explicit appointment management, indepen | 0 | ✅ | — | — | — | — | — |
| `SERVICE_TASK_SELF` | 本人服务任务，预置给技师 | 0 | ✅ | — | — | — | — | — |
| `SERVICE_TASK_VIEW` | Independently assignable service action; | 0 | ✅ | — | — | — | — | — |
| `SERVICE_TASK_COORDINATE` | Independently assignable service action; | 0 | ✅ | — | — | — | — | — |
| `SERVICE_TASK_APPROVE` | Independently assignable service action; | 0 | ✅ | — | — | — | — | — |
| `SERVICE_TASK_CLOSE` | Independently assignable service action; | 0 | ✅ | — | — | — | — | — |
| `SV_REFUND` | 装置软件更新 | 0 | ✅ | — | — | — | — | — |

**只有 OWNER 能碰的 51 项**：`STORE_ADMIN`、`GOODS`、`CAMPAIGN`、`CUSTOMER`、`STORE`、`FINANCE`、`VERIFY`、`INVOICE_READ`、`PRINT_READ`、`INVOICE_SETUP`、`SHIP`、`PRINT_CONFIG`、`AFTERSALE`、`PRINT_RESOLVE`、`SV_RECHARGE_CREATE`、`INVOICE_ISSUE`、`SV_ACCOUNT_READ`、`PRINT_DEVICE`、`PRICING_CONFIG_PUBLISH`、`SV_CONSUME_CREATE`、`PRICING_TAX_UPDATE`、`PRICING_CONFIG_READ`、`ENT_READ`、`INVOICE_VOID`、`ENT_USE`、`PRINT_SUBMIT`、`PRINT_REPRINT`、`PRINT_EXPORT`、`PRICING_CONFIG_UPDATE`、`SV_PLAN_READ`、`SV_PLAN_MANAGE`、`SV_RECHARGE_RECEIVE`、`SV_RECHARGE_READ`、`ENT_TEMPLATE_WRITE`、`ENT_TEMPLATE_PUBLISH`、`PRINT_SIMULATE`、`ENT_ISSUE`、`ENT_ISSUE_MANAGE`、`PRINT_EXTRA`、`PRICING_TAX_READ`、`ORDER_REPRICE`、`REPORT_EXPORT`、`ENT_TEMPLATE_READ`、`BOOKING_VIEW`、`BOOKING_MANAGE`、`SERVICE_TASK_SELF`、`SERVICE_TASK_VIEW`、`SERVICE_TASK_COORDINATE`、`SERVICE_TASK_APPROVE`、`SERVICE_TASK_CLOSE`、`SV_REFUND`
—— 它们是「能把钱和人改掉」的那几组，连店长都不下放。

## 二、每个权限点覆盖的端点

### `STORE_ADMIN`　（OWNER）

- `/biz/auth/pos-pin/policy`
- `/biz/inventory/locations/{id}/source`
- `/biz/member-grade/publish`
- `/biz/member-grade/stop`
- `/biz/member-settings`
- `/biz/member-settings/update`
- `/biz/personnel`
- `/biz/personnel/account-links`
- `/biz/personnel/assignments`
- `/biz/personnel/status-changes`
- `/biz/personnel/{personnelNo}/account-links`
- `/biz/personnel/{personnelNo}/assignments`
- `/biz/personnel/{personnelNo}/status-changes`
- `/biz/plan`
- `/biz/plan/purchases`
- `/biz/plan/purchases/offers`
- `/biz/plan/purchases/{orderNo}`
- `/biz/plan/purchases/{orderNo}/cancel`
- `/biz/plan/purchases/{orderNo}/cash-refunds`
- `/biz/plan/purchases/{orderNo}/claims`
- `/biz/plan/purchases/{orderNo}/evidence`
- `/biz/plan/purchases/{orderNo}/evidence/content`
- `/biz/plan/purchases/{orderNo}/evidence/url`
- `/biz/plan/trial`
- `/biz/role`
- `/biz/role-perms`
- `/biz/role-template/adopt`
- `/biz/role-template/apply`
- `/biz/role-template/diff`
- `/biz/role-templates`
- `/biz/role/delete`
- `/biz/role/{roleCode}`
- `/biz/role/{roleCode}/delete`
- `/biz/roles`
- `/biz/staff`
- `/biz/staff/contact`
- `/biz/staff/login`
- `/biz/staff/logs`
- `/biz/staff/next-employee-code`
- `/biz/staff/password`
- `/biz/staff/status`
- `/biz/staff/store`
- `/biz/staff/{mchAccountNo}/status`
- `/biz/staff/{mchAccountNo}/store`
- `/biz/store/create`
- `/biz/store/default`
- `/biz/store/entity`
- `/biz/store/entity/relink-check`
- `/biz/store/pay-setting/update`
- `/biz/store/payment`
- `/biz/store/photo/preview`
- `/biz/store/photos`
- `/biz/store/rename`
- `/biz/store/settings/basic`
- `/biz/store/settings/contact`
- `/biz/store/ship-setting/update`
- `/biz/store/slug`
- `/biz/store/status`
- `/biz/store/{storeNo}/entity`
- `/biz/store/{storeNo}/entity/relink-check`
- `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm`
- `/biz/store/{storeNo}/stock-alignment/confirm`
- `/biz/store/{storeNo}/stock-alignment/preview`
- `/biz/store/{storeNo}/stock-reconcile`
- `/biz/stores/{storeNo}/channel-order-policies`
- `/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}`
- `/biz/x/commerce/account-operations`
- `/biz/x/commerce/account-operations/{operationNo}/attempts`
- `/biz/x/commerce/account-operations/{operationNo}:recover`
- `/biz/x/commerce/account-operations/{operationNo}:refresh`
- `/biz/x/commerce/accounts`
- `/biz/x/commerce/accounts/{accountNo}`
- `/biz/x/commerce/accounts/{accountNo}/authorization-revisions`
- `/biz/x/commerce/accounts/{accountNo}/statement-imports`
- `/biz/x/commerce/accounts/{accountNo}/statements`
- `/biz/x/commerce/accounts/{accountNo}:authorize`
- `/biz/x/commerce/accounts/{accountNo}:revoke`
- `/biz/x/commerce/catalog-scopes/{scopeNo}`
- `/biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy`
- `/biz/x/commerce/catalog-scopes/{scopeNo}:preview`
- `/biz/x/commerce/connections/{connectionNo}`
- `/biz/x/commerce/connections/{connectionNo}:set-status`
- `/biz/x/commerce/connections/{connectionNo}:verify`
- `/biz/x/commerce/inbound-events/{eventNo}/receipts`
- `/biz/x/commerce/inbound-events/{eventNo}:recover`
- `/biz/x/commerce/operations/{operationNo}`
- `/biz/x/commerce/operations/{operationNo}/attempts`
- `/biz/x/commerce/operations/{operationNo}:recover`
- `/biz/x/commerce/operations/{operationNo}:refresh`
- `/biz/x/commerce/orders/{channelOrderNo}`
- `/biz/x/commerce/orders/{channelOrderNo}/fulfillments`
- `/biz/x/commerce/orders/{channelOrderNo}/lines`
- `/biz/x/commerce/orders/{channelOrderNo}/revisions`
- `/biz/x/commerce/orders/{channelOrderNo}:accept`
- `/biz/x/commerce/orders/{channelOrderNo}:recover-import`
- `/biz/x/commerce/orders/{channelOrderNo}:refresh`
- `/biz/x/commerce/orders/{channelOrderNo}:reject`
- `/biz/x/commerce/providers`
- `/biz/x/commerce/providers/{providerNo}/profiles`
- `/biz/x/commerce/redemptions/{redemptionNo}`
- `/biz/x/commerce/redemptions/{redemptionNo}:reverse`
- `/biz/x/commerce/resource-mappings`
- `/biz/x/commerce/resource-mappings/{mappingNo}`
- `/biz/x/commerce/resource-mappings/{mappingNo}/revisions`
- `/biz/x/commerce/stores/{storeNo}/catalog-scopes`
- `/biz/x/commerce/stores/{storeNo}/connections`
- `/biz/x/commerce/stores/{storeNo}/fulfillment-publications`
- `/biz/x/commerce/stores/{storeNo}/inbound-events`
- `/biz/x/commerce/stores/{storeNo}/integration-health`
- `/biz/x/commerce/stores/{storeNo}/operations`
- `/biz/x/commerce/stores/{storeNo}/orders`
- `/biz/x/commerce/stores/{storeNo}/redemption-previews`
- `/biz/x/commerce/stores/{storeNo}/redemptions`
- `/biz/x/commerce/stores/{storeNo}/resource-mappings`
- `/biz/x/commerce/stores/{storeNo}/statement-lines`
- `/biz/x/commerce/stores/{storeNo}/statistics/order-imports`
- `/biz/x/commerce/stores/{storeNo}/statistics/providers`
- `/biz/x/commerce/stores/{storeNo}/statistics/sync`
- `/biz/x/commerce/stores/{storeNo}/stock-publications`
- `/biz/x/commerce/stores/{storeNo}/store-publications`
- `/biz/x/commerce/stores/{storeNo}/sync-runs`
- `/biz/x/commerce/sync-runs/{runNo}`
- `/biz/x/commerce/sync-runs/{runNo}/items`
- `/biz/x/commerce/sync-runs/{runNo}:cancel-queued`

### `STOCK`　（OWNER、PICKER）

- `/biz/fulfillment/carriers`
- `/biz/goods`
- `/biz/goods/inv-mode`
- `/biz/goods/{goodsNo}`
- `/biz/goods/{goodsNo}/stock`
- `/biz/goods/{goodsNo}/store-stock`
- `/biz/inventory/adjust`
- `/biz/inventory/balances`
- `/biz/inventory/category-setting`
- `/biz/inventory/counts`
- `/biz/inventory/counts/{no}`
- `/biz/inventory/counts/{no}/lines`
- `/biz/inventory/counts/{no}/post`
- `/biz/inventory/counts/{no}/void`
- `/biz/inventory/cross-store`
- `/biz/inventory/documents`
- `/biz/inventory/food-stock-projections`
- `/biz/inventory/food-stock-projections/{sourceItemNo}`
- `/biz/inventory/inbounds`
- `/biz/inventory/inbounds/{no}`
- `/biz/inventory/inbounds/{no}/post`
- `/biz/inventory/inbounds/{no}/void`
- `/biz/inventory/item-by-sku`
- `/biz/inventory/items/by-barcode`
- `/biz/inventory/items/{itemId}`
- `/biz/inventory/items/{item}/valuation`
- `/biz/inventory/ledger`
- `/biz/inventory/locations`
- `/biz/inventory/outbounds`
- `/biz/inventory/outbounds/{no}/post`
- `/biz/inventory/outbounds/{no}/void`
- `/biz/inventory/pickable`
- `/biz/inventory/safety-stock`
- `/biz/inventory/safety-stock/update`
- `/biz/inventory/summary`
- `/biz/inventory/suppliers`
- `/biz/inventory/suppliers/{no}`
- `/biz/inventory/suppliers/{no}/active`
- `/biz/inventory/transfers`
- `/biz/inventory/transfers/{no}`
- `/biz/inventory/transfers/{no}/receive`
- `/biz/inventory/transfers/{no}/ship`
- `/biz/inventory/transfers/{no}/void`
- `/biz/store/{storeNo}/offline-sale`
- `/biz/store/{storeNo}/offline-sale/{docNo}/revoke`
- `/biz/store/{storeNo}/sell-rules`
- `/biz/store/{storeNo}/stock-alignment`
- `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}`
- `/biz/store/{storeNo}/stock-overview`
- `/biz/store/{storeNo}/stock-overview/batch`
- `/biz/store/{storeNo}/stock-reconcile/records`
- `/biz/store/{storeNo}/stock-reconcile/{operationNo}`
- `/biz/store/{storeNo}/stock-sync`

### `GOODS`　（OWNER）

- `/biz/card-product-bindings`
- `/biz/card-product-presets`
- `/biz/chain/peer-stock`
- `/biz/chain/store-dispatch`
- `/biz/chain/store-dispatches`
- `/biz/chain/store-dispatches/apply`
- `/biz/goods/describe`
- `/biz/goods/parse-text`
- `/biz/goods/recognize`
- `/biz/goods/save`
- `/biz/goods/zip-import`
- `/biz/goods/zip-plan`
- `/biz/goods/{goodsNo}/draft`
- `/biz/goods/{goodsNo}/draft/discard`
- `/biz/goods/{goodsNo}/inv-mode`
- `/biz/goods/{goodsNo}/pay-mode`
- `/biz/goods/{goodsNo}/presale`
- `/biz/goods/{goodsNo}/publish`
- `/biz/goods/{goodsNo}/publish-preview`
- `/biz/goods/{goodsNo}/revisions`
- `/biz/goods/{goodsNo}/revisions/{revisionNo}`
- `/biz/goods/{goodsNo}/revisions/{revisionNo}/fork`
- `/biz/goods/{goodsNo}/store-price`
- `/biz/goods/{goodsNo}/submit`
- `/biz/goods/{goodsNo}/toggle`
- `/biz/inventory/category-setting/{categoryNo}`
- `/biz/my-spec-dims`
- `/biz/my-spec-dims/{dimNo}/archive`
- `/biz/my-spec-dims/{dimNo}/rename`
- `/biz/pickable-props`
- `/biz/sku-identity/barcode`
- `/biz/sku-identity/barcode/delete`
- `/biz/sku-identity/barcode/list`
- `/biz/sku-identity/barcode/primary/update`
- `/biz/sku-identity/export`
- `/biz/sku-identity/import`
- `/biz/sku-identity/import/plan`
- `/biz/spec-dims`
- `/biz/spec-dims/{dimNo}/values`
- `/biz/spec-override/{categoryNo}`
- `/biz/spec-props`
- `/biz/spec-templates`
- `/biz/spec-values`
- `/biz/spu-std`
- `/biz/store-sales-catalog`
- `/biz/store-sales-catalog/versions`
- `/biz/store-spec-dims`

### `CAMPAIGN`　（OWNER）

- `/biz/activities`
- `/biz/activities/{activityNo}`
- `/biz/activities/{activityNo}/effect`
- `/biz/activities/{activityNo}/publish`
- `/biz/activities/{activityNo}/status`
- `/biz/activity-conflicts`
- `/biz/activity-presets`
- `/biz/coupon-issues`
- `/biz/coupon/usage/list`
- `/biz/coupons`
- `/biz/coupons/{couponNo}`
- `/biz/coupons/{couponNo}/issue`
- `/biz/coupons/{couponNo}/status`
- `/biz/group-request/pool`
- `/biz/group-request/{requestNo}/quote`
- `/biz/group/pickups`
- `/biz/group/{groupNo}`
- `/biz/group/{groupNo}/dissolve`
- `/biz/groups`
- `/biz/marketing-summary`
- `/biz/marketing/summary`
- `/biz/member-reach/schedule`
- `/biz/member-reach/send`
- `/biz/member-reach/task/{taskNo}/cancel`
- `/biz/period`
- `/biz/period/{periodNo}`
- `/biz/period/{periodNo}/cutoff`
- `/biz/period/{periodNo}/decision`
- `/biz/period/{periodNo}/purchase-lines`
- `/biz/platform-activity`
- `/biz/platform-activity/{activityNo}`
- `/biz/platform-activity/{activityNo}/enrollment`
- `/biz/platform-activity/{activityNo}/withdraw`
- `/biz/pricing-manual-adjustments`
- `/biz/pricing-manual-adjustments/{no}`
- `/biz/pricing-manual-adjustments/{no}:quote`
- `/biz/quote/{quoteNo}/revise`
- `/biz/unified-activity/get`
- `/biz/unified-activity/list`
- `/biz/unified-activity/publish`
- `/biz/unified-activity/status/update`
- `/biz/unified-activity/update`

### `CUSTOMER`　（OWNER）

- `/biz/cross-store/compare`
- `/biz/cross-store/overview`
- `/biz/customers`
- `/biz/dashboard/stats`
- `/biz/inventory/export`
- `/biz/inventory/report/monthly`
- `/biz/inventory/report/ranking`
- `/biz/member-code/resolve`
- `/biz/member-grade/get`
- `/biz/member-reach/plan`
- `/biz/member-reach/task`
- `/biz/member-reach/task/{taskNo}`
- `/biz/member-segments`
- `/biz/member-segments/preview`
- `/biz/member-segments/{segmentNo}`
- `/biz/member-segments/{segmentNo}/remove`
- `/biz/member-tags`
- `/biz/member-tags/{tagNo}`
- `/biz/member-tags/{tagNo}/merge`
- `/biz/member-tags/{tagNo}/usage`
- `/biz/members`
- `/biz/members/audience-preview`
- `/biz/members/stats`
- `/biz/members/tags`
- `/biz/members/tags/batch`
- `/biz/members/{memberNo}`
- `/biz/report/daily`
- `/biz/report/goods`
- `/biz/report/monthly`

### `STORE`　（OWNER）

- `/biz/appointment-slots/{slotNo}/close`
- `/biz/communities/applies`
- `/biz/communities/apply`
- `/biz/communities/from-map`
- `/biz/delivery/rule`
- `/biz/pickup-points`
- `/biz/pickup-points/candidates`
- `/biz/qualifications`
- `/biz/qualifications/recognize`
- `/biz/qualifications/save`
- `/biz/store`
- `/biz/store/announcement`
- `/biz/store/announcement/recent/remove`
- `/biz/store/categories`
- `/biz/store/fulfillment`
- `/biz/store/fulfillment/update`
- `/biz/store/pay-setting`
- `/biz/store/poster`
- `/biz/store/qrcode`
- `/biz/store/scope-preview`
- `/biz/store/settings/hours`
- `/biz/store/share-kit`
- `/biz/store/ship-setting`
- `/biz/store/{storeNo}/categories`
- `/biz/store/{storeNo}/ship-setting`
- `/biz/stores/{storeNo}/appointment-slots`
- `/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}/enabled`
- `/biz/stores/{storeNo}/fulfillment/{channel}/impact`

### `FINANCE`　（OWNER）

- `/biz/deposit`
- `/biz/deposit/txns`
- `/biz/merchant/debt`
- `/biz/merchant/onboarding`
- `/biz/merchant/pay-channel`
- `/biz/merchant/pay-service`
- `/biz/merchant/pay-service/apply`
- `/biz/merchant/payment`
- `/biz/merchant/payment/store/{storeNo}`
- `/biz/merchant/payment/{payChannel}/refresh`
- `/biz/pay/v2/channel-account-claims`
- `/biz/pay/v2/channel-account-claims/by-request/{requestNo}`
- `/biz/pay/v2/channel-account-claims/{claimNo}`
- `/biz/pay/v2/channel-account-claims/{claimNo}/commands/{requestNo}`
- `/biz/pay/v2/channel-account-claims/{claimNo}/files`
- `/biz/pay/v2/channel-account-claims/{claimNo}/files/{fileNo}`
- `/biz/pay/v2/channel-account-claims/{claimNo}/submit`
- `/biz/payout-account`
- `/biz/pricing-manual-adjustments/{no}:approve`
- `/biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}`

### `VERIFY`　（OWNER）

- `/biz/coupon-redeem`
- `/biz/coupon-redeem/{code}`
- `/biz/pickup/orders`
- `/biz/pickup/overview`
- `/biz/pickup/verify`
- `/biz/pickup/verify/batch`
- `/biz/pickup/verify/search`
- `/biz/x/food/bottle-custody`
- `/biz/x/food/bottle-custody/{custodyNo}`
- `/biz/x/food/bottle-custody/{custodyNo}/movements`
- `/biz/x/food/bottle-custody/{custodyNo}/withdrawals`
- `/biz/x/food/service-entitlements/banquet-plan`
- `/biz/x/food/service-entitlements/confirm-attendance`
- `/biz/x/food/service-entitlements/consume`
- `/biz/x/food/service-entitlements/extend`
- `/biz/x/food/service-entitlements/grant`
- `/biz/x/food/service-entitlements/list`

### `ORDER_VIEW`　（OWNER、MANAGER）

- `/biz/auth/pos-pin`
- `/biz/auth/pos-pin/recovery`
- `/biz/auth/pos-pin/recovery/challenges`
- `/biz/auth/pos-pin/recovery/challenges/{challengeId}/verify`
- `/biz/auth/pos-pin/recovery/methods`
- `/biz/auth/pos-pin/verify`
- `/biz/order`
- `/biz/order/summary`
- `/biz/order/worklist`
- `/biz/order/{subOrderNo}`
- `/biz/order/{subOrderNo}/full`
- `/biz/order/{subOrderNo}/inventory-trace`
- `/biz/order/{subOrderNo}/logistics-updates`
- `/biz/order/{subOrderNo}/trace`
- `/biz/store-orders/{storeOrderNo}`
- `/biz/x/food/checks/{checkNo}/tender`
- `/biz/x/food/settlements/{settlementNo}`

### `INVOICE_READ`　（OWNER）

- `/biz/invoice-applications`
- `/biz/invoice-applications/{applicationNo}`
- `/biz/invoice-applications/{applicationNo}/events`
- `/biz/invoice-applications/{applicationNo}/revisions`
- `/biz/invoice-channel-accounts`
- `/biz/invoice-channel-routes`
- `/biz/invoice-setup/profile`
- `/biz/invoice-setup/providers`
- `/biz/invoice-setup/store-items`
- `/biz/invoice-setup/store-settings`
- `/biz/invoices`
- `/biz/invoices/upload-backlog`
- `/biz/invoices/{invoiceNo}`
- `/biz/invoices/{invoiceNo}/deliveries`
- `/biz/invoices/{invoiceNo}/documents`
- `/biz/invoices/{invoiceNo}/print-facts`
- `/biz/invoices/{invoiceNo}/timeline`

### `PRINT_READ`　（OWNER）

- `/biz/print/adapters`
- `/biz/print/batches/{batchNo}`
- `/biz/print/health`
- `/biz/print/invoices/{invoiceNo}/proof-history`
- `/biz/print/jobs`
- `/biz/print/jobs/{jobNo}`
- `/biz/print/jobs/{jobNo}/attempts`
- `/biz/print/jobs/{jobNo}/document`
- `/biz/print/monitor/alerts`
- `/biz/print/orders/{orderNo}/summary`
- `/biz/print/printers`
- `/biz/print/printers/{printerNo}`
- `/biz/print/requests`
- `/biz/print/requests/{requestNo}`
- `/biz/print/scenes`
- `/biz/print/ticket/list`

### `INVOICE_SETUP`　（OWNER）

- `/biz/invoice-applications/{applicationNo}/cancellations`
- `/biz/invoice-applications/{applicationNo}/rejections`
- `/biz/invoice-channel-accounts/{accountNo}/credentials`
- `/biz/invoice-channel-accounts/{accountNo}/verification`
- `/biz/invoice-channel-requests`
- `/biz/invoice-channel-requests/{requestNo}/cancellation`
- `/biz/invoice-channel-routes/activations`
- `/biz/invoice-channel-routes/activations/check`
- `/biz/invoice-setup/profile/update`
- `/biz/invoice-setup/provider-ranges`
- `/biz/invoice-setup/provider-tracks`
- `/biz/invoice-setup/provider-verification`
- `/biz/invoice-setup/ranges`
- `/biz/invoice-setup/store-items/{storeItemNo}`
- `/biz/invoice-setup/store-settings/update`

### `SHIP`　（OWNER）

- `/biz/order/delivery-task/assign`
- `/biz/order/delivery-task/cancel`
- `/biz/order/delivery-task/courier/list`
- `/biz/order/store-delivery-task/list`
- `/biz/order/{subOrderNo}/delivered`
- `/biz/order/{subOrderNo}/express`
- `/biz/order/{subOrderNo}/express/cancel`
- `/biz/order/{subOrderNo}/express/quotes`
- `/biz/order/{subOrderNo}/fulfillment-change`
- `/biz/order/{subOrderNo}/fulfillment-options`
- `/biz/order/{subOrderNo}/prepare`
- `/biz/order/{subOrderNo}/ship`
- `/biz/order/{subOrderNo}/ship/precheck`
- `/biz/order/{subOrderNo}/waybill`

### `PRINT_CONFIG`　（OWNER）

- `/biz/print/routes`
- `/biz/print/routes/{routeNo}/versions`
- `/biz/print/routes/{routeNo}/versions/{versionNo}/dry-run`
- `/biz/print/routes/{routeNo}/versions/{versionNo}/publish`
- `/biz/print/scene-policies`
- `/biz/print/scene-policies/{scene}`
- `/biz/print/scenes/{scene}/examples`
- `/biz/print/scenes/{scene}/fields`
- `/biz/print/template-resolutions/preview`
- `/biz/print/templates`
- `/biz/print/templates/{templateNo}/versions`
- `/biz/print/templates/{templateNo}/versions/{versionNo}`
- `/biz/print/templates/{templateNo}/versions/{versionNo}/preview`
- `/biz/print/templates/{templateNo}/versions/{versionNo}/publish`

### `AFTERSALE`　（OWNER）

- `/biz/after-sale`
- `/biz/after-sale/by-order/{subOrderNo}`
- `/biz/after-sale/worklist`
- `/biz/after-sale/{afterSaleNo}`
- `/biz/after-sale/{afterSaleNo}/approve`
- `/biz/after-sale/{afterSaleNo}/confirm-refund`
- `/biz/after-sale/{afterSaleNo}/receive`
- `/biz/after-sale/{afterSaleNo}/reject`
- `/biz/stores/{storeNo}/channel-after-sale-decisions`
- `/biz/stores/{storeNo}/channel-after-sale-decisions/release-unissued`
- `/biz/x/commerce/after-sales/{caseNo}`
- `/biz/x/commerce/after-sales/{caseNo}:apply-decision`
- `/biz/x/commerce/stores/{storeNo}/after-sales`

### `PRINT_RESOLVE`　（OWNER）

- `/biz/print/agents/{agentNo}/credential-rotations`
- `/biz/print/agents/{agentNo}/revocations`
- `/biz/print/jobs/{jobNo}/manual-confirmations`
- `/biz/print/jobs/{jobNo}/receipts`
- `/biz/print/jobs/{jobNo}/result-queries`
- `/biz/print/jobs/{jobNo}/retries`
- `/biz/print/jobs/{jobNo}/stale-releases`
- `/biz/print/monitor/alerts/{alertKey}/ack`
- `/biz/print/printers/{printerNo}/connection-changes`
- `/biz/print/printers/{printerNo}/credential-rotations`
- `/biz/print/printers/{printerNo}/uncertainty-resolutions`
- `/biz/print/requests/{requestNo}/generation-retries`

### `ORDER_CREATE`　（OWNER、CLERK）

- `/biz/register/products`
- `/biz/sku-identity/lookup`
- `/biz/store-order/quote/confirm`
- `/biz/store-order/quote/create`
- `/biz/store-order/quote/get`
- `/biz/store-orders`
- `/biz/store-orders/offline-import`
- `/biz/store-orders/{storeOrderNo}/cancel`
- `/biz/x/food/checks/checkout`

### `SV_RECHARGE_CREATE`　（OWNER）

- `/biz/stored-value/plan-recharges`
- `/biz/stored-value/plan-recharges/cancel-create`
- `/biz/stored-value/plan-recharges/confirm-offline`
- `/biz/stored-value/plan-recharges/resolve`
- `/biz/stored-value/plan-recharges/{rechargeNo}/cancel`
- `/biz/stored-value/plan-recharges/{rechargeNo}/submit`
- `/biz/stored-value/recharges`
- `/biz/stored-value/recharges/{rechargeNo}/cancel`
- `/biz/stored-value/recharges/{rechargeNo}/submit`

### `INVOICE_ISSUE`　（OWNER）

- `/biz/invoice-applications/{applicationNo}/issuances`
- `/biz/invoices/buyer-preferences`
- `/biz/invoices/buyer-preferences/update`
- `/biz/invoices/{invoiceNo}/deliveries/{deliveryNo}/resends`
- `/biz/invoices/{invoiceNo}/provider-checks`
- `/biz/invoices/{invoiceNo}/reissue`
- `/biz/invoices/{invoiceNo}/retransmissions`
- `/biz/store-orders/{storeOrderNo}/invoice-data`

### `RECEIVE`　（OWNER、PICKER）

- `/biz/order/{subOrderNo}/confirm-offline-pay`
- `/biz/pickup/arrived`
- `/biz/pickup/picking`
- `/biz/pickup/{orderNo}/report`
- `/biz/realtime/ack`
- `/biz/realtime/stream`
- `/biz/stores/{storeNo}/pos/access`

### `SV_ACCOUNT_READ`　（OWNER）

- `/biz/stored-value/account-directory`
- `/biz/stored-value/accounts`
- `/biz/stored-value/accounts/{accountRef}`
- `/biz/stored-value/records`
- `/biz/stored-value/records/{recordNo}`
- `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts`
- `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records`

### `REVIEW`　（OWNER、CS）

- `/biz/review`
- `/biz/review/appeals`
- `/biz/review/replies`
- `/biz/review/{reviewNo}`
- `/biz/review/{reviewNo}/appeal`
- `/biz/review/{reviewNo}/reply`

### `PRINT_DEVICE`　（OWNER）

- `/biz/print/agents`
- `/biz/print/agents/{agentNo}`
- `/biz/print/agents/{agentNo}/enrollments`
- `/biz/print/printers/{printerNo}/probes`
- `/biz/print/printers/{printerNo}/status-changes`
- `/biz/print/printers/{printerNo}/test-jobs`

### `PRICING_CONFIG_PUBLISH`　（OWNER）

- `/biz/pricing-configs/initialize`
- `/biz/pricing-configs/{no}/publish`
- `/biz/pricing-configs/{no}/rollback`
- `/biz/pricing/fee-rules/{ruleNo}`
- `/biz/pricing/fee-scopes/{scopeNo}/adjustments/{applicationNo}:apply`

### `SV_CONSUME_CREATE`　（OWNER）

- `/biz/stored-value/consumptions`
- `/biz/stored-value/consumptions/orders/{orderNo}`
- `/biz/stored-value/consumptions/orders/{orderNo}/cancel`
- `/biz/stored-value/consumptions/preview`
- `/biz/stored-value/consumptions/resolve`

### `PRICING_TAX_UPDATE`　（OWNER）

- `/biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy`
- `/biz/pricing-tax-settings`
- `/biz/pricing-tax-settings/reset`
- `/biz/pricing-tax-settings/update`

### `PRICING_CONFIG_READ`　（OWNER）

- `/biz/pricing-configs/{no}/draft`
- `/biz/pricing-configs/{no}/preview`
- `/biz/pricing-configs/{no}/revisions/{revisionNo}`
- `/biz/pricing/fee-scopes/{scopeNo}/adjustments`

### `ENT_READ`　（OWNER）

- `/biz/entitlement-issue-batches/{batchNo}`
- `/biz/entitlement-usage`
- `/biz/entitlement-uses/{operationNo}`
- `/biz/entitlements/{instanceNo}`

### `INVOICE_VOID`　（OWNER）

- `/biz/invoices/{invoiceNo}/allowances`
- `/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void`
- `/biz/invoices/{invoiceNo}/revocation`
- `/biz/invoices/{invoiceNo}/void`

### `CASH_RECEIVE`　（OWNER、CLERK）

- `/biz/register/hold-claims`
- `/biz/register/hold-payments`
- `/biz/register/hold-releases`

### `ENT_USE`　（OWNER）

- `/biz/entitlement-uses`
- `/biz/entitlement-uses/preview`
- `/biz/entitlement-uses/{operationNo}/cancel`

### `PRINT_SUBMIT`　（OWNER）

- `/biz/print/jobs/{jobNo}/cancellations`
- `/biz/print/ticket/local/report`
- `/biz/print/ticket/print`

### `PRINT_REPRINT`　（OWNER）

- `/biz/print/jobs/{jobNo}/reprints`
- `/biz/print/reprints`
- `/biz/print/ticket/reprint`

### `PRINT_EXPORT`　（OWNER）

- `/biz/print/exports`
- `/biz/print/exports/{exportNo}`
- `/biz/print/exports/{exportNo}/download-grants`

### `DELIVERY_SELF`　（OWNER、COURIER）

- `/biz/order/delivery-completions`
- `/biz/order/delivery-task/start`
- `/biz/order/delivery-tasks`

### `PRICING_CONFIG_UPDATE`　（OWNER）

- `/biz/pricing-configs/{no}/reset`
- `/biz/pricing-configs/{no}/upgrade`

### `SV_PLAN_READ`　（OWNER）

- `/biz/stored-value/context`
- `/biz/stored-value/plans/{planNo}`

### `SV_PLAN_MANAGE`　（OWNER）

- `/biz/stored-value/plans`
- `/biz/stored-value/plans/{planNo}/status`

### `SV_RECHARGE_RECEIVE`　（OWNER）

- `/biz/stored-value/plan-recharges/{rechargeNo}/receive`
- `/biz/stored-value/recharges/{rechargeNo}/receive`

### `SV_RECHARGE_READ`　（OWNER）

- `/biz/stored-value/plan-recharges/{rechargeNo}`
- `/biz/stored-value/recharges/{rechargeNo}`

### `ENT_TEMPLATE_WRITE`　（OWNER）

- `/biz/entitlement-templates`
- `/biz/entitlement-templates/{templateNo}/draft`

### `ENT_TEMPLATE_PUBLISH`　（OWNER）

- `/biz/entitlement-templates/{templateNo}/publish`
- `/biz/entitlement-templates/{templateNo}/status`

### `PRINT_SIMULATE`　（OWNER）

- `/biz/print/simulations`
- `/biz/print/simulations/{simulationNo}`

### `ENT_ISSUE`　（OWNER）

- `/biz/entitlement-issue-batches`

### `ENT_ISSUE_MANAGE`　（OWNER）

- `/biz/entitlement-templates/{templateNo}/issue-policy`

### `PRINT_EXTRA`　（OWNER）

- `/biz/print/jobs/{jobNo}/extra-copies`

> **空角色 = 零权限**，不是「零权限 = 全放行」——`BizPerms.can` 对空集合直接返回 false。

> ⚠️ **这里只有 6 个平台预置角色**。商家还能建自定义角色（V71 `mch_role`，
> 权限点在 `BizPerms.assignableCodes()` 里挑，**不含 `biz:store:admin`**）——
> 它们按主体存库，不在这份生成物里。判「某个人能做什么」要看他持有的角色，不是这张表。

