# 交易开发清单 · B端

> 生成：`python3 backend/scripts/trade-dev-inventory.py`。方案编号见 [README](../README.md)。每个入口列：端点 → 直接依赖的服务/端口实现（行数、方案、该类直接读写的表与句柄）→ 4 层内可达的交易域表。

共 192 个 Controller、1011 个端点。

### `ai.neargo.commerce.starter.http.CommerceBuyerMallHttpController`（11 个端点；零售）

端点：`POST /biz/stores/{storeNo}/mall/quotes`；`POST /biz/stores/{storeNo}/mall/upgrade-quotes`；`POST /biz/stores/{storeNo}/mall/orders`；`GET /biz/stores/{storeNo}/mall/orders`；`GET /biz/stores/{storeNo}/mall/orders/{orderNo}`；`GET /biz/stores/{storeNo}/mall/orders/{orderNo}/payments`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/payments/refresh`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/cancel`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/payments`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/refund-previews`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/refunds`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PaymentFacade` → `CommerceFulfillmentService` | 1109 | T8 |  |
| 服务 | `MallFacade` → `DefaultMallFacade` | 658 | T8 |  |
| 服务 | `MallQueryFacade` → `DefaultMallQueryFacade` | 222 | T8 |  |
| 服务 | `RefundFacade` → `CommerceRefundService` | 891 | T8 |  |
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 39 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `ai.neargo.commerce.starter.http.CommerceOfflineBuyerHttpController`（10 个端点；零售）

端点：`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/cash-refunds`；`POST /biz/stores/{storeNo}/mall/offline/quotes`；`POST /biz/stores/{storeNo}/mall/offline/upgrade-quotes`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/url`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OfflinePurchaseFacade` → `DefaultOfflinePurchaseFacade` | 522 | T8 |  |
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 39 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `ai.neargo.commerce.starter.http.CommerceStorefrontHttpController`（1 个端点；零售）

端点：`GET /biz/stores/{storeNo}/mall/products`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StorefrontFacade` → `DefaultStorefrontFacade` | 221 | T8 |  |
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 39 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `beauty.api.biz.BizAppointmentController`（9 个端点；美业）

端点：`POST /biz/x/beauty/appointments/previews`；`POST /biz/x/beauty/appointments`；`GET /biz/x/beauty/appointments`；`GET /biz/x/beauty/appointments/{appointmentNo}`；`POST /biz/x/beauty/appointments/{appointmentNo}/changes/previews`；`POST /biz/x/beauty/appointments/{appointmentNo}/changes`；`POST /biz/x/beauty/appointments/{appointmentNo}/cancellations`；`POST /biz/x/beauty/appointments/{appointmentNo}/no-shows`；`POST /biz/x/beauty/appointments/{appointmentNo}/work-orders`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizAvailabilityController`（1 个端点；美业）

端点：`POST /biz/x/beauty/availability/queries`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizGuestRegistrationController`（2 个端点；美业）

端点：`POST /biz/x/beauty/guest-registrations`；`POST /biz/x/beauty/guest-registrations/{guestNo}/claims`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizReceptionController`（3 个端点；美业）

端点：`POST /biz/x/beauty/arrivals`；`POST /biz/x/beauty/walk-ins`；`POST /biz/x/beauty/reception-exceptions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizSchedulingReportController`（1 个端点；美业）

端点：`GET /biz/x/beauty/reports/scheduling`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizServiceController`（1 个端点；美业）

端点：`GET /biz/x/beauty/services/{skuNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizServiceDefinitionController`（2 个端点；美业）

端点：`GET /biz/x/beauty/service-definitions`；`POST /biz/x/beauty/service-definitions/versions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizStorePolicyController`（2 个端点；美业）

端点：`GET /biz/x/beauty/store-policies`；`POST /biz/x/beauty/store-policies/versions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `commerce.api.biz.BizAccountOperationController`（4 个端点；零售）

端点：`GET /biz/x/commerce/account-operations`；`GET /biz/x/commerce/account-operations/{operationNo}/attempts`；`POST /biz/x/commerce/account-operations/{operationNo}:refresh`；`POST /biz/x/commerce/account-operations/{operationNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R2c,R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, ord_checkout_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizCatalogPreviewController`（1 个端点；零售）

端点：`POST /biz/x/commerce/catalog-scopes/{scopeNo}:preview`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `CatalogPublicationService` → `CatalogPublicationServiceImpl` | 126 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizCatalogScopeController`（4 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/catalog-scopes`；`GET /biz/x/commerce/stores/{storeNo}/catalog-scopes`；`GET /biz/x/commerce/catalog-scopes/{scopeNo}`；`PUT /biz/x/commerce/catalog-scopes/{scopeNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `CatalogScopeService` → `CatalogScopeServiceImpl` | 172 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizChannelAccountController`（3 个端点；零售）

端点：`POST /biz/x/commerce/accounts`；`GET /biz/x/commerce/accounts`；`GET /biz/x/commerce/accounts/{accountNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAccountService` → `ChannelAccountServiceImpl` | 125 | R6 | chn_account, cim_product_profile（main,trade） |

可达交易域表（4 层内）：chn_account

### `commerce.api.biz.BizChannelAfterSaleController`（3 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/after-sales`；`GET /biz/x/commerce/after-sales/{caseNo}`；`POST /biz/x/commerce/after-sales/{caseNo}:apply-decision`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAfterSaleService` → `ChannelAfterSaleServiceImpl` | 1158 | R2c,R3,T8 | cim_after_sale_link, ivc_invoice_application_revision, ord_checkout_line, ord_points_refund_execution, ord_refund_execution（invoice,main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_line, ord_checkout_operation, ord_points_refund_execution, ord_refund_execution

### `commerce.api.biz.BizChannelAuthorizationController`（3 个端点；零售）

端点：`POST /biz/x/commerce/accounts/{accountNo}:authorize`；`POST /biz/x/commerce/accounts/{accountNo}:revoke`；`GET /biz/x/commerce/accounts/{accountNo}/authorization-revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAuthorizationService` → `ChannelAuthorizationServiceImpl` | 1016 | R2c,R6,T8 | chn_account, cim_authorization_revision, cim_operation_attempt, cim_product_profile, cim_provider, ord_checkout_operation（main,trade） |

可达交易域表（4 层内）：chn_account, ord_checkout_operation

### `commerce.api.biz.BizChannelAvailabilityController`（2 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/store-publications`；`POST /biz/x/commerce/stores/{storeNo}/stock-publications`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAvailabilityService` → `ChannelAvailabilityServiceImpl` | 1057 | R6,T8 | chn_resource_mapping, cim_availability_publication（trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizChannelConnectionController`（6 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/connections`；`GET /biz/x/commerce/stores/{storeNo}/connections`；`PUT /biz/x/commerce/connections/{connectionNo}`；`POST /biz/x/commerce/connections/{connectionNo}:verify`；`POST /biz/x/commerce/connections/{connectionNo}:set-status`；`GET /biz/x/commerce/connections/{connectionNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelConnectionService` → `ChannelConnectionServiceImpl` | 769 | R2c,R6,T8 | chn_account, cim_account, cim_authorization_revision, cim_connection_revision, cim_operation_attempt, cim_product_profile, cim_provider, cim_store_connection, ord_checkout_operation（main,trade） |

可达交易域表（4 层内）：chn_account, ord_checkout_operation

### `commerce.api.biz.BizChannelFulfillmentController`（2 个端点；零售）

端点：`GET /biz/x/commerce/orders/{channelOrderNo}/fulfillments`；`POST /biz/x/commerce/stores/{storeNo}/fulfillment-publications`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelFulfillmentService` → `ChannelFulfillmentServiceImpl` | 761 | T8 | cim_fulfillment_line_link, cim_fulfillment_link（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizChannelOperationController`（1 个端点；零售）

端点：`GET /biz/x/commerce/operations/{operationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R2c,R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, ord_checkout_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizChannelOrderController`（8 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/orders`；`GET /biz/x/commerce/orders/{channelOrderNo}`；`GET /biz/x/commerce/orders/{channelOrderNo}/revisions`；`GET /biz/x/commerce/orders/{channelOrderNo}/lines`；`POST /biz/x/commerce/orders/{channelOrderNo}:refresh`；`POST /biz/x/commerce/orders/{channelOrderNo}:recover-import`；`POST /biz/x/commerce/orders/{channelOrderNo}:accept`；`POST /biz/x/commerce/orders/{channelOrderNo}:reject`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOrderService` → `ChannelOrderServiceImpl` | 763 | T8 | cim_inbound_event, cim_order_line_link, cim_order_link, cim_order_revision（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizChannelRedemptionController`（4 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/redemption-previews`；`POST /biz/x/commerce/stores/{storeNo}/redemptions`；`GET /biz/x/commerce/redemptions/{redemptionNo}`；`POST /biz/x/commerce/redemptions/{redemptionNo}:reverse`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelRedemptionService` → `ChannelRedemptionServiceImpl` | 1392 | R6,T8 | chn_resource_mapping, cim_redemption_item, cim_redemption_link, cim_redemption_preview, cim_redemption_reversal（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizChannelStatementController`（3 个端点；零售）

端点：`POST /biz/x/commerce/accounts/{accountNo}/statement-imports`；`GET /biz/x/commerce/accounts/{accountNo}/statements`；`GET /biz/x/commerce/stores/{storeNo}/statement-lines`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelReconciliationService` → `ChannelReconciliationServiceImpl` | 617 | T8 | cim_statement, cim_statement_line（main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizInboundEventController`（3 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/inbound-events`；`GET /biz/x/commerce/inbound-events/{eventNo}/receipts`；`POST /biz/x/commerce/inbound-events/{eventNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelInboundService` → `ChannelInboundServiceImpl` | 668 | T8 | cim_inbound_event, cim_inbound_receipt, cim_provider（main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizResourceMappingController`（4 个端点；零售）

端点：`POST /biz/x/commerce/resource-mappings`；`PUT /biz/x/commerce/resource-mappings/{mappingNo}`；`GET /biz/x/commerce/stores/{storeNo}/resource-mappings`；`GET /biz/x/commerce/resource-mappings/{mappingNo}/revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ResourceMappingService` → `ResourceMappingServiceImpl` | 270 | T8 |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizStoreOperationController`（4 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/operations`；`GET /biz/x/commerce/operations/{operationNo}/attempts`；`POST /biz/x/commerce/operations/{operationNo}:refresh`；`POST /biz/x/commerce/operations/{operationNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R2c,R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, ord_checkout_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, ord_checkout_operation

### `commerce.api.biz.BizSyncPolicyController`（2 个端点；零售）

端点：`GET /biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy`；`PUT /biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `SyncPolicyService` → `SyncPolicyServiceImpl` | 90 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `commerce.api.biz.BizSyncRunController`（5 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/sync-runs`；`GET /biz/x/commerce/stores/{storeNo}/sync-runs`；`GET /biz/x/commerce/sync-runs/{runNo}`；`GET /biz/x/commerce/sync-runs/{runNo}/items`；`POST /biz/x/commerce/sync-runs/{runNo}:cancel-queued`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `SyncRunService` → `SyncRunServiceImpl` | 227 | T8 |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, ord_checkout_operation

### `food.api.biz.BizBottleCustodyController`（5 个端点；餐饮）

端点：`POST /biz/x/food/bottle-custody`；`POST /biz/x/food/bottle-custody/{custodyNo}/withdrawals`；`GET /biz/x/food/bottle-custody/{custodyNo}`；`GET /biz/x/food/bottle-custody`；`GET /biz/x/food/bottle-custody/{custodyNo}/movements`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BottleCustodyService` → `RemoteBottleCustodyService`（远程） | 127 |  |  |
| 服务 | `BottleCustodyService` → `BottleCustodyServiceImpl` | 471 | T8 | fnb_custody, fnb_custody_movement（industry） |

可达交易域表（4 层内）：fnb_custody, fnb_custody_movement, fnb_stock_balance, fnb_stock_item, ord_item, prd_goods, prd_sku, usr_address

### `food.api.biz.BizBundleController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/bundles`；`PUT /biz/x/food/bundles/{skuNo}/definition`；`GET /biz/x/food/stores/{storeNo}/bundles/{configNo}`；`GET /biz/x/food/stores/{storeNo}/bundles`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BundleService` → `RemoteBundleService`（远程） | 129 |  |  |
| 服务 | `BundleService` → `BundleServiceImpl` | 276 | F1,P1,T8 | fnb_action_log, fnb_bundle, prd_bundle_choice, prd_bundle_group（main,product,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, prd_bundle_choice, prd_bundle_group, prd_goods, prd_sku

### `food.api.biz.BizBusinessCloseController`（9 个端点；餐饮）

端点：`POST /biz/x/food/business-days/{date}:open`；`GET /biz/x/food/reports/business-day`；`POST /biz/x/food/closes:preview`；`GET /biz/x/food/closes/{closeNo}`；`POST /biz/x/food/closes:sign`；`POST /biz/x/food/closes:adjust`；`GET /biz/x/food/closes/{closeNo}/exceptions`；`POST /biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:propose-carry`；`POST /biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:approve-carry`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessCloseService` → `RemoteBusinessCloseService`（远程） | 80 |  |  |
| 服务 | `BusinessCloseService` → `BusinessCloseServiceImpl` | 1317 | F4,F5,T1,T8 | fnb_close_adjustment, fnb_close_balance, fnb_close_exception, fnb_close_run, fnb_core_order_binding, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_line, fnb_return, fnb_settlement, fnb_settlement_item, ind_config_revision, ind_store_policy, ord_business_day（industry,main,trade） |

可达交易域表（4 层内）：fnb_close_adjustment, fnb_close_balance, fnb_close_exception, fnb_close_run, fnb_core_order_binding, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_line, fnb_return, fnb_settlement, fnb_settlement_item, ind_config_revision, ind_store_policy, ord_business_day

### `food.api.biz.BizBusinessOperationsController`（43 个端点；餐饮）

端点：`POST /biz/x/food/business-operations/serviceForm/registerOrganization`；`POST /biz/x/food/business-operations/serviceForm/book`；`POST /biz/x/food/business-operations/serviceForm/get`；`POST /biz/x/food/business-operations/serviceForm/revise`；`POST /biz/x/food/business-operations/serviceForm/enter`；`POST /biz/x/food/business-operations/serviceForm/leave`；`POST /biz/x/food/business-operations/serviceForm/cancel`；`POST /biz/x/food/business-operations/serviceForm/noShow`；`POST /biz/x/food/business-operations/serviceForm/bindBatch`；`POST /biz/x/food/business-operations/serviceForm/attendees`；`POST /biz/x/food/business-operations/serviceForm/admit`；`POST /biz/x/food/business-operations/serviceForm/exit` … 共 43 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessOperationsService` → `RemoteBusinessOperationsService`（远程） | 158 |  |  |
| 服务 | `BusinessOperationsService` → `BusinessOperationsServiceImpl` | 496 | T8 |  |
| 服务 | `CheckCollaborationService` → `RemoteCheckCollaborationService`（远程） | 147 |  |  |
| 服务 | `CheckCollaborationService` → `CheckCollaborationServiceImpl` | 636 | F2,T8 |  |
| 服务 | `FoodFeeSourceService` → `RemoteFoodFeeSourceService`（远程） | 62 |  |  |
| 服务 | `FoodFeeSourceService` → `FoodFeeSourceServiceImpl` | 310 | T8 |  |
| 服务 | `QueueNotificationService` → `RemoteQueueNotificationService`（远程） | 57 |  |  |
| 服务 | `QueueNotificationService` → `QueueNotificationServiceImpl` | 150 |  |  |
| 服务 | `ReservationPreorderService` → `RemoteReservationPreorderService`（远程） | 133 |  |  |
| 服务 | `ReservationPreorderService` → `ReservationPreorderServiceImpl` | 335 | T8 |  |
| 服务 | `ServiceFormService` → `RemoteServiceFormService`（远程） | 208 | T8 |  |
| 服务 | `ServiceFormService` → `ServiceFormServiceImpl` | 884 | T8 |  |
| 服务 | `ServiceSlotService` → `RemoteServiceSlotService`（远程） | 99 |  |  |
| 服务 | `ServiceSlotService` → `ServiceSlotServiceImpl` | 468 | T8 |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_guest_session, fnb_identity_authorization, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, fnb_queue_ticket, fnb_reservation, fnb_reservation_table, fnb_return, fnb_return_item, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_config_revision, ind_store_policy, ord_checkout_operation

### `food.api.biz.BizBusinessReturnApprovalController`（3 个端点；餐饮）

端点：`POST /biz/x/food/business-returns/{returnNo}:approve`；`GET /biz/x/food/business-returns/{returnNo}/approval`；`POST /biz/x/food/business-returns/{returnNo}:link-replacement`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessReturnApprovalService` → `RemoteBusinessReturnApprovalService`（远程） | 46 |  |  |
| 服务 | `BusinessReturnApprovalService` → `BusinessReturnApprovalServiceImpl` | 499 | F2,T8 | fnb_check_cart, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_return_amendment（trade） |

可达交易域表（4 层内）：fnb_check_cart, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_return_amendment, fnb_return_item

### `food.api.biz.BizBusinessReturnController`（3 个端点；餐饮）

端点：`POST /biz/x/food/batches/{batchNo}/business-returns`；`GET /biz/x/food/business-returns/{returnNo}`；`POST /biz/x/food/business-returns/{returnNo}:cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessReturnService` → `RemoteBusinessReturnService`（远程） | 44 |  |  |
| 服务 | `BusinessReturnService` → `BusinessReturnServiceImpl` | 880 | F4,F5,T8 | fnb_action_log, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item

### `food.api.biz.BizBusinessShareController`（4 个端点；餐饮）

端点：`POST /biz/x/food/checks/{checkNo}/business-share-plans`；`GET /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}`；`POST /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:confirm`；`POST /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessShareService` → `RemoteBusinessShareService`（远程） | 51 |  |  |
| 服务 | `BusinessShareService` → `BusinessShareServiceImpl` | 917 | F2,F4,F5,T8 | fnb_business_share_plan, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item（trade） |

可达交易域表（4 层内）：fnb_business_share_plan, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item

### `food.api.biz.BizCartController`（6 个端点；餐饮）

端点：`GET /biz/x/food/carts/{cartNo}`；`POST /biz/x/food/stores/{storeNo}/carts`；`PUT /biz/x/food/carts/{cartNo}/lines/{sourceLineRef}`；`POST /biz/x/food/carts/{cartNo}/lines/{sourceLineRef}:archive`；`POST /biz/x/food/carts/{cartNo}:archive`；`POST /biz/x/food/checks/{checkNo}/cart-sessions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckCartService` → `RemoteCheckCartService`（远程） | 155 |  |  |
| 服务 | `CheckCartService` → `CheckCartServiceImpl` | 1195 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_guest_session, fnb_order_batch, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_return, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, ord_checkout_operation, prd_goods, prd_sku

### `food.api.biz.BizCatalogController`（1 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/catalog`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CatalogService` → `RemoteCatalogService`（远程） | 56 |  |  |
| 服务 | `CatalogService` → `CatalogServiceImpl` | 798 | F1,F2,T8 | fnb_check_cart, fnb_core_order_binding, fnb_guest_session, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_service_calendar（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_check_cart, fnb_core_order_binding, fnb_dish, fnb_dish_option_group, fnb_guest_session, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_sales_restriction, fnb_service_calendar, fnb_sku_station, fnb_station, fnb_stock_balance, fnb_stock_item, ind_config_revision, ind_store_policy, prd_bundle_choice, prd_bundle_group, prd_catalog_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value, prd_store_sku

### `food.api.biz.BizCheckActionController`（1 个端点；餐饮）

端点：`GET /biz/x/food/checks/{checkNo}/actions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 77 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1693 | F2,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_occupancy, fnb_table_operation（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizCheckController`（6 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/checks`；`GET /biz/x/food/checks/{checkNo}`；`POST /biz/x/food/stores/{storeNo}/checks`；`POST /biz/x/food/checks/{checkNo}:clear`；`POST /biz/x/food/checks/{checkNo}:transfer`；`POST /biz/x/food/checks/{checkNo}:combine-tables`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 77 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1693 | F2,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_occupancy, fnb_table_operation（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizCheckSeatController`（1 个端点；餐饮）

端点：`PUT /biz/x/food/checks/{checkNo}/seats`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 77 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1693 | F2,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_occupancy, fnb_table_operation（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizConfigRevisionController`（8 个端点；餐饮）

端点：`POST /biz/x/food/config-revisions/{revisionNo}:republish`；`POST /biz/x/food/recipes/{recipeNo}:publish`；`POST /biz/x/food/stores/{storeNo}/bundles/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/menus/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/stations/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/option-groups/{configNo}:publish`；`POST /biz/x/food/modifiers/{modifierNo}:publish`；`GET /biz/x/food/config-revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ConfigRevisionService` → `RemoteConfigRevisionService`（远程） | 191 |  |  |
| 服务 | `ConfigRevisionService` → `ConfigRevisionServiceImpl` | 1045 | F1,T8 | fnb_action_log, fnb_menu_channel_binding, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, ind_config_revision（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_dish, fnb_dish_option_group, fnb_menu, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_schedule, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_sku_station, fnb_station, fnb_stock_balance, fnb_stock_item, ind_config_revision, ind_store_policy, ord_item, prd_bundle_choice, prd_bundle_group, prd_goods, prd_sku, prd_spec_dim, prd_spec_value

### `food.api.biz.BizCourseController`（4 个端点；餐饮）

端点：`POST /biz/x/food/checks/{checkNo}/courses`；`GET /biz/x/food/checks/{checkNo}/courses`；`POST /biz/x/food/courses/{courseNo}:act`；`POST /biz/x/food/courses/{courseNo}:fire`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1851 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningBatchQueryController`（1 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/batches`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningBatchQueryService` → `RemoteDiningBatchQueryService`（远程） | 44 |  |  |
| 服务 | `DiningBatchQueryService` → `DiningBatchQueryServiceImpl` | 84 | F2,F4 | fnb_check, fnb_check_batch_membership, fnb_check_line_membership, fnb_core_order_binding, fnb_order_batch, fnb_order_line（trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_line_membership, fnb_core_order_binding, fnb_order_batch, fnb_order_line

### `food.api.biz.BizDiningDeliveryController`（2 个端点；餐饮）

端点：`GET /biz/x/food/carts/{cartNo}/delivery`；`PUT /biz/x/food/carts/{cartNo}/delivery`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningDeliveryService` → `RemoteDiningDeliveryService`（远程） | 131 |  |  |
| 服务 | `DiningDeliveryService` → `DiningDeliveryServiceImpl` | 334 | F2,T8 | fnb_cart_delivery, fnb_check_cart, fnb_core_order_binding, fnb_order_batch（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_cart_delivery, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ord_checkout_operation

### `food.api.biz.BizDiningHandoverController`（3 个端点；餐饮）

端点：`POST /biz/x/food/batches/{batchNo}:handover`；`POST /biz/x/food/batches/{batchNo}:confirm-packing`；`GET /biz/x/food/batches/{batchNo}/custody-receipts`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1851 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningIdentityController`（6 个端点；餐饮）

端点：`POST /biz/x/food/dining-devices`；`GET /biz/x/food/dining-devices/{deviceNo}`；`POST /biz/x/food/dining-devices/{deviceNo}:revoke`；`POST /biz/x/food/parties`；`GET /biz/x/food/parties/{sessionNo}`；`POST /biz/x/food/parties/{sessionNo}:revoke`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningIdentityService` → `RemoteDiningIdentityService`（远程） | 232 | T8 |  |
| 服务 | `DiningIdentityService` → `DiningIdentityServiceImpl` | 685 | F2,F5,R2c,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_identity_authorization, fnb_order_batch, fnb_return, fnb_service_form, fnb_settlement_item, ord_checkout_operation, prn_device（main,print,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_identity_authorization, fnb_order_batch, fnb_return, fnb_service_form, fnb_settlement_item, ord_checkout_operation

### `food.api.biz.BizDiningPickupVerificationController`（2 个端点；餐饮）

端点：`GET /biz/x/food/batches/{batchNo}/pickup-verification`；`POST /biz/x/food/batches/{batchNo}:verify-pickup`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningPickupVerificationService` → `RemoteDiningPickupVerificationService`（远程） | 45 |  |  |
| 服务 | `DiningPickupVerificationService` → `DiningPickupVerificationServiceImpl` | 315 | F4,T8 | fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line（trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningPricingController`（3 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/quotes`；`GET /biz/x/food/quotes/{quoteNo}`；`POST /biz/x/food/quotes/{quoteNo}:confirm`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningPricingService` → `RemoteDiningPricingService`（远程） | 69 |  |  |
| 服务 | `DiningPricingService` → `DiningPricingServiceImpl` | 102 |  |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ord_checkout_operation

### `food.api.biz.BizDiningReturnController`（1 个端点；餐饮）

端点：`GET /biz/x/food/returns/{returnNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningReturnService` → `RemoteDiningReturnService`（远程） | 62 |  |  |
| 服务 | `DiningReturnService` → `DiningReturnServiceImpl` | 862 | F4,F5,T8 | fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_line_allocation, fnb_core_order_binding, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ord_checkout_operation

### `food.api.biz.BizDishController`（3 个端点；餐饮）

端点：`PUT /biz/x/food/stores/{storeNo}/dishes/{goodsNo}`；`GET /biz/x/food/stores/{storeNo}/dishes`；`GET /biz/x/food/stores/{storeNo}/dishes/{goodsNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DishService` → `RemoteDishService`（远程） | 80 |  |  |
| 服务 | `DishService` → `DishServiceImpl` | 353 | F1,T8 | fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_option_group, fnb_option_group_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_option_group, fnb_option_group_item, prd_goods, prd_sku

### `food.api.biz.BizFoodStockReservationController`（1 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/stock-reservations/{reservationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `FoodLocalStockPort` → `RemoteFoodLocalStockPort`（远程） | 25 |  |  |
| 服务 | `FoodLocalStockPort` → `FoodLocalStockPortImpl` | 317 | T8 | fnb_stock_balance, fnb_stock_command, fnb_stock_item, fnb_stock_movement, fnb_stock_reservation, fnb_stock_reservation_item（main） |

可达交易域表（4 层内）：fnb_stock_balance, fnb_stock_command, fnb_stock_item, fnb_stock_movement, fnb_stock_reservation, fnb_stock_reservation_item, fnb_stock_sync_config, fnb_stock_sync_delivery, fnb_stock_sync_item_state, fnb_stock_sync_mapping

### `food.api.biz.BizKitchenReturnController`（2 个端点；餐饮）

端点：`GET /biz/x/food/returns/{returnNo}/kitchen`；`POST /biz/x/food/returns/{returnNo}/kitchen`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenReturnService` → `RemoteKitchenReturnService`（远程） | 40 |  |  |
| 服务 | `KitchenReturnService` → `KitchenReturnServiceImpl` | 483 | F4,F5,T8 | fnb_action_log, fnb_core_line_allocation, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizKitchenTaskController`（11 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/kitchen/tasks`；`POST /biz/x/food/tasks/{taskNo}:start`；`POST /biz/x/food/tasks/{taskNo}:ready`；`POST /biz/x/food/tasks/{taskNo}:serve`；`POST /biz/x/food/tasks/{taskNo}:hold`；`POST /biz/x/food/tasks/{taskNo}:fire`；`POST /biz/x/food/tasks/{taskNo}:urge`；`POST /biz/x/food/tasks/{taskNo}:void`；`POST /biz/x/food/tasks/{taskNo}:loss`；`POST /biz/x/food/tasks/{taskNo}:remake`；`GET /biz/x/food/tasks/{taskNo}/events`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1851 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizMenuChannelBindingController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/menu-channel-bindings`；`GET /biz/x/food/stores/{storeNo}/menu-channel-bindings`；`GET /biz/x/food/menu-channel-bindings/{bindingNo}`；`PUT /biz/x/food/menu-channel-bindings/{bindingNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `MenuChannelBindingService` → `RemoteMenuChannelBindingService`（远程） | 78 |  |  |
| 服务 | `MenuChannelBindingService` → `MenuChannelBindingServiceImpl` | 190 | F1 | fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_store（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_store

### `food.api.biz.BizMenuController`（6 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/menus`；`PUT /biz/x/food/menus/{menuNo}`；`PUT /biz/x/food/menus/{menuNo}/definition`；`POST /biz/x/food/menus/{menuNo}:disable`；`GET /biz/x/food/stores/{storeNo}/menus/{configNo}`；`GET /biz/x/food/stores/{storeNo}/menus`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `MenuService` → `RemoteMenuService`（远程） | 235 | T8 |  |
| 服务 | `MenuService` → `MenuServiceImpl` | 590 | F1,T8 | fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_schedule, fnb_menu_store, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_menu, fnb_menu_category, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_item, fnb_menu_item_option_group, fnb_menu_item_sku, fnb_menu_schedule, fnb_menu_store, fnb_option_group, fnb_recipe, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizModifierController`（3 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/modifiers`；`PUT /biz/x/food/modifiers/{modifierNo}`；`GET /biz/x/food/stores/{storeNo}/modifiers`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ModifierService` → `RemoteModifierService`（远程） | 111 |  |  |
| 服务 | `ModifierService` → `ModifierServiceImpl` | 297 | F1,T8 | fnb_action_log, fnb_modifier, fnb_modifier_component（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_modifier, fnb_modifier_component, prd_goods, prd_sku

### `food.api.biz.BizOptionGroupController`（4 个端点；餐饮）

端点：`PUT /biz/x/food/option-groups/{groupNo}/items`；`POST /biz/x/food/stores/{storeNo}/option-groups`；`GET /biz/x/food/stores/{storeNo}/option-groups`；`GET /biz/x/food/stores/{storeNo}/option-groups/{configNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `OptionGroupService` → `RemoteOptionGroupService`（远程） | 106 |  |  |
| 服务 | `OptionGroupService` → `OptionGroupServiceImpl` | 383 | F1,T8 | fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_modifier, fnb_option_group, fnb_option_group_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_modifier, fnb_option_group, fnb_option_group_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value

### `food.api.biz.BizOrderBatchController`（3 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/batches`；`POST /biz/x/food/batches/{batchNo}:cancel`；`GET /biz/x/food/batches/{batchNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningOrderService` → `RemoteDiningOrderService`（远程） | 96 |  |  |
| 服务 | `DiningOrderService` → `DiningOrderServiceImpl` | 1732 | F2,F3,F4,F5,T8 | fnb_action_log, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_cart_delivery, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_guest_session, fnb_identity_authorization, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, fnb_return, fnb_return_item, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, ord_checkout_operation, prd_goods, prd_sku

### `food.api.biz.BizPrintJobController`（5 个端点；餐饮）

端点：`POST /biz/x/food/print-jobs`；`GET /biz/x/food/print-jobs`；`GET /biz/x/food/print-jobs/{jobNo}`；`POST /biz/x/food/print-jobs/{jobNo}:retry`；`POST /biz/x/food/print-jobs/{jobNo}:reprint`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `FoodPrintService` → `RemoteFoodPrintService`（远程） | 40 |  |  |
| 服务 | `FoodPrintService` → `FoodPrintServiceImpl` | 51 |  |  |
| 服务 | `PrintPort` → `CorePrintPortImpl`（远程） | 306 |  |  |
| 服务 | `PrintPort` → `PrintPortImpl` | 84 |  |  |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizProductionConsumptionController`（6 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/production-consumptions`；`GET /biz/x/food/stores/{storeNo}/production-pending`；`POST /biz/x/food/production-events/{eventNo}:consume`；`POST /biz/x/food/production-tasks/{taskNo}:adjust`；`POST /biz/x/food/production-events/{eventNo}:reverse`；`GET /biz/x/food/production-events/{eventNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ProductionConsumptionService` → `RemoteProductionConsumptionService`（远程） | 97 |  |  |
| 服务 | `ProductionConsumptionService` → `ProductionConsumptionServiceImpl` | 1343 | F4,T8 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_production_consumption, fnb_production_consumption_line, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_production_consumption, fnb_production_consumption_line, fnb_stock_balance, fnb_stock_item, ind_config_revision, ord_item

### `food.api.biz.BizQueueController`（9 个端点；餐饮）

端点：`POST /biz/x/food/queue-tickets`；`GET /biz/x/food/queue-tickets`；`GET /biz/x/food/queue-tickets/{ticketNo}`；`POST /biz/x/food/queue-tickets:call-next`；`POST /biz/x/food/queue-tickets/{ticketNo}:call`；`POST /biz/x/food/queue-tickets/{ticketNo}:cancel`；`POST /biz/x/food/queue-tickets/{ticketNo}:no-show`；`POST /biz/x/food/queue-tickets/{ticketNo}:seat`；`POST /biz/x/food/queue-tickets/{ticketNo}:recover-seating`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `QueueService` → `RemoteQueueService`（远程） | 66 |  |  |
| 服务 | `QueueService` → `QueueServiceImpl` | 630 | T8 | fnb_action_log, fnb_queue_ticket, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_queue_ticket, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizRecipeController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/recipes`；`PUT /biz/x/food/recipes/{recipeNo}/definition`；`GET /biz/x/food/recipes/{recipeNo}`；`GET /biz/x/food/stores/{storeNo}/recipes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `RecipeService` → `RemoteRecipeService`（远程） | 168 |  |  |
| 服务 | `RecipeService` → `RecipeServiceImpl` | 579 | F1,T8 | fnb_action_log, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_stock_balance, fnb_stock_item, ord_item, prd_goods, prd_sku

### `food.api.biz.BizReservationController`（7 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/reservations`；`GET /biz/x/food/reservations/{reservationNo}`；`POST /biz/x/food/stores/{storeNo}/reservations`；`POST /biz/x/food/reservations/{reservationNo}:change`；`POST /biz/x/food/reservations/{reservationNo}:cancel`；`POST /biz/x/food/reservations/{reservationNo}:no-show`；`POST /biz/x/food/reservations/{reservationNo}:arrive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `ReservationService` → `ReservationServiceImpl` | 1138 | T8 | inv_reservation, inv_reservation_line, inv_stock_balance（inventory） |
| 服务 | `ReservationService` → `RemoteReservationService`（远程） | 62 |  |  |
| 服务 | `ReservationService` → `ReservationServiceImpl` | 682 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy, inv_reservation, inv_reservation_line（industry,inventory,main） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, ord_item, prd_execution_retention

### `food.api.biz.BizSalesRestrictionController`（2 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/sales-restrictions`；`GET /biz/x/food/stores/{storeNo}/sales-restrictions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `SalesRestrictionService` → `RemoteSalesRestrictionService`（远程） | 114 |  |  |
| 服务 | `SalesRestrictionService` → `SalesRestrictionServiceImpl` | 273 | F1,T8 | fnb_action_log, fnb_sales_restriction, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_sales_restriction, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizServiceCalendarController`（1 个端点；餐饮）

端点：`PUT /biz/x/food/stores/{storeNo}/calendar/{localDate}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StoreOperationService` → `RemoteStoreOperationService`（远程） | 70 |  |  |
| 服务 | `StoreOperationService` → `StoreOperationServiceImpl` | 296 | T8 | fnb_action_log, fnb_service_calendar, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_service_calendar, ind_store_policy

### `food.api.biz.BizServiceEntitlementController`（6 个端点；餐饮）

端点：`POST /biz/x/food/service-entitlements/grant`；`POST /biz/x/food/service-entitlements/consume`；`POST /biz/x/food/service-entitlements/extend`；`POST /biz/x/food/service-entitlements/banquet-plan`；`POST /biz/x/food/service-entitlements/confirm-attendance`；`POST /biz/x/food/service-entitlements/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ServiceEntitlementService` → `RemoteServiceEntitlementService`（远程） | 179 |  |  |
| 服务 | `ServiceEntitlementService` → `ServiceEntitlementServiceImpl` | 930 | T8 |  |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_dish, fnb_dish_option_group, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_sku_station, fnb_station, fnb_stock_balance, fnb_stock_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, ord_checkout_operation, ord_item, prd_bundle_choice, prd_bundle_group, prd_catalog_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value, prd_store_sku

### `food.api.biz.BizSettlementController`（1 个端点；餐饮）

端点：`GET /biz/x/food/settlements/{settlementNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningCheckoutService` → `RemoteDiningCheckoutService`（远程） | 65 |  |  |
| 服务 | `DiningCheckoutService` → `DiningCheckoutServiceImpl` | 877 | F5,T2,T8 | fnb_charge_intent, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_settlement, fnb_settlement_item（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_charge_intent, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_core_order_binding, fnb_guest_session, fnb_identity_authorization, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_return, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_store_policy, ord_checkout_operation

### `food.api.biz.BizStationController`（6 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/stations`；`PUT /biz/x/food/stores/{storeNo}/stations/{configNo}`；`GET /biz/x/food/stores/{storeNo}/stations/{configNo}`；`GET /biz/x/food/stores/{storeNo}/stations`；`PUT /biz/x/food/stores/{storeNo}/sku-routes/{skuNo}`；`GET /biz/x/food/stores/{storeNo}/sku-routes/{skuNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StationService` → `RemoteStationService`（远程） | 98 |  |  |
| 服务 | `StationService` → `StationServiceImpl` | 245 | F1,T8 | fnb_action_log, fnb_sku_station, fnb_station, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_sku_station, fnb_station, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizStoreOperationPolicyController`（2 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/policy`；`POST /biz/x/food/stores/{storeNo}/policies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StoreOperationService` → `RemoteStoreOperationService`（远程） | 70 |  |  |
| 服务 | `StoreOperationService` → `StoreOperationServiceImpl` | 296 | T8 | fnb_action_log, fnb_service_calendar, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_service_calendar, ind_store_policy

### `food.api.biz.BizTableAreaController`（4 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/table-areas`；`POST /biz/x/food/stores/{storeNo}/table-areas`；`PUT /biz/x/food/table-areas/{areaNo}`；`POST /biz/x/food/table-areas/{areaNo}:set-status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `TableService` → `RemoteTableService`（远程） | 100 |  |  |
| 服务 | `TableService` → `TableServiceImpl` | 499 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizTableController`（6 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/tables`；`GET /biz/x/food/tables/{tableNo}`；`POST /biz/x/food/stores/{storeNo}/tables`；`PUT /biz/x/food/tables/{tableNo}`；`POST /biz/x/food/tables/{tableNo}:set-status`；`POST /biz/x/food/tables/{tableNo}:archive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `TableService` → `RemoteTableService`（远程） | 100 |  |  |
| 服务 | `TableService` → `TableServiceImpl` | 499 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizTableOperationController`（1 个端点；餐饮）

端点：`GET /biz/x/food/table-operations/{operationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 77 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1693 | F2,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_occupancy, fnb_table_operation（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizTableSharingController`（1 个端点；餐饮）

端点：`POST /biz/x/food/tables/{tableNo}:share`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 30 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 77 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1693 | F2,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_occupancy, fnb_table_operation（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_guest_session, fnb_order_batch, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy

### `food.api.biz.BizTableTokenController`（2 个端点；餐饮）

端点：`POST /biz/x/food/tables/{tableNo}:rotate-token`；`POST /biz/x/food/tables/{tableNo}:revoke-token`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningSessionService` → `RemoteDiningSessionService`（远程） | 54 |  |  |
| 服务 | `DiningSessionService` → `DiningSessionServiceImpl` | 274 | T8 | fnb_action_log, fnb_guest_session, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_token（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_guest_session, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_token

### `fulfillment.api.biz.BizCarrierController`（1 个端点；零售）

端点：`GET /biz/fulfillment/carriers`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LogisticsService` → `LogisticsServiceImpl` | 641 | R2e,R4,T8 | ful_freight_template, lgs_carrier, lgs_waybill_node, ord_shipment（main） |

可达交易域表（4 层内）：ful_freight_template, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_shipment, ord_status_log, ord_sub_order

### `inventory.api.biz.BizInventoryValuationController`（2 个端点；零售）

端点：`GET /biz/inventory/items/{item}/valuation`；`POST /biz/inventory/items/{item}/valuation`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `InventoryValuationService` → `InventoryValuationServiceImpl` | 107 |  | inv_item, inv_ledger, inv_stock_balance, inv_stock_lot（inventory） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item

### `inventory.api.biz.BizLocationController`（3 个端点；零售）

端点：`GET /biz/inventory/locations`；`POST /biz/inventory/locations`；`PUT /biz/inventory/locations/{id}/source`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `LocationService` → `LocationServiceImpl` | 185 |  | inv_location（inventory） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item

### `inventory.api.biz.BizStockController`（10 个端点；零售）

端点：`GET /biz/inventory/summary`；`GET /biz/inventory/balances`；`GET /biz/inventory/cross-store`；`GET /biz/inventory/pickable`；`GET /biz/inventory/items/by-barcode`；`GET /biz/inventory/item-by-sku`；`GET /biz/inventory/items/{itemId}`；`GET /biz/inventory/ledger`；`POST /biz/inventory/adjust`；`PUT /biz/inventory/safety-stock`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `ItemService` → `ItemServiceImpl` | 71 | T1 | inv_stock_balance, ord_item（inventory,trade） |
| 服务 | `LocationService` → `LocationServiceImpl` | 185 |  | inv_location（inventory） |
| 服务 | `StockCountService` → `StockCountServiceImpl` | 372 | T1,T8 | inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_stock_count_operation, ord_item（inventory,trade） |
| 服务 | `StockQueryService` → `StockQueryServiceImpl` | 575 | T1,T8 | inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_order, inv_stock_balance, inv_stock_count, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item, prd_execution_retention

### `inventory.api.biz.BizStockDocController`（17 个端点；零售）

端点：`POST /biz/inventory/inbounds`；`PUT /biz/inventory/inbounds/{no}`；`POST /biz/inventory/inbounds/{no}/post`；`POST /biz/inventory/inbounds/{no}/void`；`POST /biz/inventory/outbounds`；`POST /biz/inventory/outbounds/{no}/post`；`POST /biz/inventory/outbounds/{no}/void`；`POST /biz/inventory/counts`；`GET /biz/inventory/counts/{no}`；`PUT /biz/inventory/counts/{no}/lines`；`POST /biz/inventory/counts/{no}/post`；`POST /biz/inventory/transfers` … 共 17 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InboundService` → `InboundServiceImpl` | 270 | T1,T8 | inv_inbound_line, inv_inbound_order, ord_item（inventory,trade） |
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `LocationService` → `LocationServiceImpl` | 185 |  | inv_location（inventory） |
| 服务 | `OutboundService` → `OutboundServiceImpl` | 290 | T1,T8 | inv_outbound_line, inv_outbound_order, inv_supplier, ord_item（inventory,trade） |
| 服务 | `StockCountService` → `StockCountServiceImpl` | 372 | T1,T8 | inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_stock_count_operation, ord_item（inventory,trade） |
| 服务 | `TransferService` → `TransferServiceImpl` | 254 | T1,T8 | inv_outbound_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item, prd_execution_retention

### `inventory.api.biz.BizStockReportController`（4 个端点；零售）

端点：`GET /biz/inventory/documents`；`GET /biz/inventory/report/monthly`；`GET /biz/inventory/report/ranking`；`GET /biz/inventory/export`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `InventoryReportService` → `InventoryReportServiceImpl` | 228 | T1,T8 | inv_ledger, inv_stock_balance, ord_item（inventory,trade） |
| 服务 | `LocationService` → `LocationServiceImpl` | 185 |  | inv_location（inventory） |
| 服务 | `StockQueryService` → `StockQueryServiceImpl` | 575 | T1,T8 | inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_order, inv_stock_balance, inv_stock_count, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item

### `inventory.api.biz.BizSupplierController`（4 个端点；零售）

端点：`GET /biz/inventory/suppliers`；`POST /biz/inventory/suppliers`；`PUT /biz/inventory/suppliers/{no}`；`POST /biz/inventory/suppliers/{no}/active`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryAclService` → `InventoryAclServiceImpl` | 1028 | T1,T8 | inv_inbound_line, inv_inbound_order, inv_item_ref, inv_ledger, inv_location, inv_outbound_line, inv_outbound_order, inv_owner, inv_reservation, inv_reservation_line, inv_stock_balance, inv_stock_count, inv_stock_count_line, inv_transfer_order, ord_item（inventory,trade） |
| 服务 | `SupplierService` → `SupplierServiceImpl` | 129 |  | inv_supplier（inventory） |
| 服务 | `InventoryConsoleRoute` | 115 |  |  |

可达交易域表（4 层内）：ord_item

### `invoice.api.biz.BizInvoiceApplicationController`（9 个端点；零售）

端点：`POST /biz/invoice-applications`；`GET /biz/invoice-applications`；`GET /biz/invoice-applications/{applicationNo}`；`GET /biz/invoice-applications/{applicationNo}/revisions`；`GET /biz/invoice-applications/{applicationNo}/events`；`POST /biz/invoice-applications/{applicationNo}/revisions`；`POST /biz/invoice-applications/{applicationNo}/rejections`；`POST /biz/invoice-applications/{applicationNo}/cancellations`；`POST /biz/invoice-applications/{applicationNo}/issuances`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceApplicationService` → `InvoiceApplicationServiceImpl` | 359 | T8 | ivc_invoice_application, ivc_invoice_application_event, ivc_invoice_application_revision（invoice,main） |
| 服务 | `InvoiceService` → `InvoiceServiceImpl` | 824 | T8 | ivc_allowance, ivc_buyer_preference, ivc_invoice, ivc_invoice_line, ivc_number_range, ivc_regime_profile, ivc_transmission（invoice） |
| 服务 | `InvoiceTransmissionService` → `InvoiceTransmissionServiceImpl` | 499 | T8 | ivc_allowance, ivc_invoice, ivc_regime_profile, ivc_transmission（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceChannelController`（6 个端点；零售）

端点：`POST /biz/invoice-channel-applications`；`GET /biz/invoice-channel-applications`；`GET /biz/invoice-channel-applications/{applicationNo}`；`POST /biz/invoice-channel-applications/{applicationNo}/revisions`；`GET /biz/invoice-channel-accounts`；`GET /biz/invoice-channel-routes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceChannelService` → `InvoiceChannelServiceImpl` | 558 | T8 | ivc_regime_profile（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceController`（13 个端点；零售）

端点：`POST /biz/invoices`；`PUT /biz/invoices/buyer-preferences`；`GET /biz/invoices`；`GET /biz/invoices/upload-backlog`；`GET /biz/invoices/{invoiceNo}`；`GET /biz/invoices/{invoiceNo}/print-facts`；`POST /biz/invoices/{invoiceNo}/void`；`POST /biz/invoices/{invoiceNo}/revocation`；`POST /biz/invoices/{invoiceNo}/reissue`；`POST /biz/invoices/{invoiceNo}/allowances`；`POST /biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void`；`POST /biz/invoices/{invoiceNo}/provider-checks` … 共 13 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceService` → `InvoiceServiceImpl` | 824 | T8 | ivc_allowance, ivc_buyer_preference, ivc_invoice, ivc_invoice_line, ivc_number_range, ivc_regime_profile, ivc_transmission（invoice） |
| 服务 | `InvoiceTransmissionService` → `InvoiceTransmissionServiceImpl` | 499 | T8 | ivc_allowance, ivc_invoice, ivc_regime_profile, ivc_transmission（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceDocumentController`（2 个端点；零售）

端点：`GET /biz/invoices/{invoiceNo}/documents`；`POST /biz/invoices/{invoiceNo}/documents`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceDocumentService` → `InvoiceDocumentServiceImpl` | 98 |  | ivc_invoice（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceSetupController`（9 个端点；零售）

端点：`GET /biz/invoice-setup/profile`；`PUT /biz/invoice-setup/profile`；`GET /biz/invoice-setup/providers`；`GET /biz/invoice-setup/ranges`；`POST /biz/invoice-setup/ranges`；`POST /biz/invoice-setup/provider-verification`；`GET /biz/invoice-setup/provider-tracks`；`POST /biz/invoice-setup/provider-tracks`；`POST /biz/invoice-setup/provider-ranges`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceSetupService` → `InvoiceSetupServiceImpl` | 644 | T8 | ivc_invoice, ivc_number_range, ivc_regime_profile（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceStoreSetupController`（6 个端点；零售）

端点：`GET /biz/invoice-setup/store-settings`；`PUT /biz/invoice-setup/store-settings`；`GET /biz/invoice-setup/store-items`；`POST /biz/invoice-setup/store-items`；`PUT /biz/invoice-setup/store-items/{storeItemNo}`；`DELETE /biz/invoice-setup/store-items/{storeItemNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceStoreSetupService` → `InvoiceStoreSetupServiceImpl` | 152 |  | ivc_store_item, ivc_store_setting（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceTimelineController`（1 个端点；零售）

端点：`GET /biz/invoices/{invoiceNo}/timeline`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceLifecycleTimeline` → `InvoiceLifecycleTimelineImpl` | 102 |  | ivc_invoice（invoice） |

可达交易域表（4 层内）：—

### `marketing.api.biz.BizCampaignController`（7 个端点；零售）

端点：`GET /biz/campaign`；`POST /biz/campaign`；`POST /biz/campaign/{campaignNo}/toggle`；`GET /biz/groups`；`GET /biz/group/{groupNo}`；`POST /biz/group/{groupNo}/dissolve`；`POST /biz/groups`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CampaignService` → `CampaignServiceImpl` | 378 | T8 | mkt_campaign, pmt_coupon（main） |
| 服务 | `GroupService` → `GroupServiceImpl` | 1245 | R6,T8 | mkt_group_buy, mkt_group_member, mkt_quote_revision, rfq_quote, rfq_request, rfq_request_interest（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_order, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `marketing.api.biz.BizQuoteController`（3 个端点；零售）

端点：`GET /biz/group-request/pool`；`POST /biz/group-request/{requestNo}/quote`；`POST /biz/quote/{quoteNo}/revise`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1245 | R6,T8 | mkt_group_buy, mkt_group_member, mkt_quote_revision, rfq_quote, rfq_request, rfq_request_interest（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_status_log, ord_sub_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `merchant.api.biz.BizPersonnelController`（5 个端点；零售）

端点：`GET /biz/personnel`；`POST /biz/personnel`；`POST /biz/personnel/{personnelNo}/assignments`；`POST /biz/personnel/{personnelNo}/account-links`；`POST /biz/personnel/{personnelNo}/status-changes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `PersonnelService` → `PersonnelServiceImpl` | 554 | R5,T8 | mch_account, mch_booking_hold_unit, mch_entity, mch_personnel, mch_personnel_position, mch_personnel_store, mch_resource_bucket, mch_resource_command, mch_store（platform） |

可达交易域表（4 层内）：mch_booking_hold, mch_booking_hold_unit, mch_booking_owner, mch_personnel, mch_personnel_position, mch_personnel_store, mch_resource, mch_resource_bucket, mch_resource_command, mch_resource_occupation, mch_resource_occupation_bucket, mch_resource_occupation_segment, mch_resource_occupation_unit, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `merchant.api.biz.BizResourceController`（2 个端点；零售）

端点：`GET /biz/resources`；`POST /biz/resources`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `ResourceService` → `ResourceServiceImpl` | 248 | R5,T8 | mch_booking_hold_unit, mch_entity, mch_personnel, mch_personnel_store, mch_resource_bucket, mch_resource_command, mch_store（platform） |

可达交易域表（4 层内）：mch_booking_hold, mch_booking_hold_unit, mch_booking_owner, mch_personnel, mch_personnel_store, mch_resource, mch_resource_bucket, mch_resource_command, mch_resource_occupation, mch_resource_occupation_bucket, mch_resource_occupation_segment, mch_resource_occupation_unit

### `merchant.api.biz.BizScheduleController`（2 个端点；零售）

端点：`GET /biz/schedules`；`POST /biz/schedule-rules`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `ScheduleService` → `ScheduleServiceImpl` | 358 | R5,T8 | mch_booking_hold_unit, mch_entity, mch_personnel, mch_personnel_store, mch_resource_bucket, mch_resource_command, mch_store（platform） |

可达交易域表（4 层内）：mch_booking_hold, mch_booking_hold_unit, mch_booking_owner, mch_personnel, mch_personnel_store, mch_resource, mch_resource_bucket, mch_resource_command, mch_resource_occupation, mch_resource_occupation_bucket, mch_resource_occupation_segment, mch_resource_occupation_unit, rsv_schedule_rule

### `message.api.biz.BizMessageController`（5 个端点；零售）

端点：`GET /biz/message`；`GET /biz/message/unread-count`；`POST /biz/message/{messageNo}/read`；`POST /biz/message/read-all`；`POST /biz/message/subscribe`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 467 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `MessageService` → `MessageServiceImpl` | 798 | T8 | msg_faq, notify_message, notify_subscribe, notify_ticket, prn_template, sys_notify_log（notification,print） |
| 服务 | `AfterSalePendingQueryPort` → `AfterSalePendingQueryPortImpl` | 17 |  |  |

可达交易域表（4 层内）：cmt_pickup_point, ord_after_sale, ord_after_sale_item, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_order, ord_payment, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_status_log, ord_sub_order, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `pay.api.biz.BizPayCollectionController`（1 个端点；零售）

端点：`POST /biz/pay/collection`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizPayContext` | 37 |  |  |
| 服务 | `CheckoutService` → `CheckoutServiceImpl` | 367 | R2c,T0,T2,T8 | ord_payment, pay_app, pay_checkout_session, pay_order, pay_qr_code（pay,trade） |
| 服务 | `CheckoutService` → `CheckoutServiceImpl` | 2047 | R2c,R3,T0,T1,T4,T8 | ord_after_sale, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_item, ord_order, ord_points_refund_execution, ord_refund_execution, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mbr_guest_registration, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `pay.api.biz.BizPayRefundController`（2 个端点；零售）

端点：`POST /biz/pay/refund`；`GET /biz/pay/refund`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `RefundService` → `RefundServiceImpl` | 311 | T2,T8 | ord_payment, pay_order, pay_refund, pay_refund_review_rule（pay,trade） |
| 服务 | `BizPayContext` | 37 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_item, ord_order, ord_payment, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_sub_order

### `pay.api.biz.BizPayStatementController`（1 个端点；零售）

端点：`GET /biz/pay/statement`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PayStatementService` → `PayStatementServiceImpl` | 89 |  | pay_order, pay_refund（pay） |
| 服务 | `BizPayContext` | 37 |  |  |
| 服务 | `PayMerchantBindingService` → `PayMerchantBindingServiceImpl` | 109 |  | pay_merchant, pay_merchant_binding（payMerchant） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `pay.svc.InternalPayBizEndpoint`（20 个端点；零售）

端点：`GET /{PayBizInternalApi.PREFIX}/app-grants`；`POST /{PayBizInternalApi.PREFIX}/app-grants`；`DELETE /{PayBizInternalApi.PREFIX}/app-grants/{id}`；`POST /{PayBizInternalApi.PREFIX}/collections`；`GET /{PayBizInternalApi.PREFIX}/qr-codes`；`POST /{PayBizInternalApi.PREFIX}/qr-codes`；`PUT /{PayBizInternalApi.PREFIX}/qr-codes/{qrCode}/disabled`；`POST /{PayBizInternalApi.PREFIX}/refunds`；`GET /{PayBizInternalApi.PREFIX}/refunds`；`GET /{PayBizInternalApi.PREFIX}/statement`；`POST /{PayBizInternalApi.PREFIX}/payment-orders/search`；`GET /{PayBizInternalApi.PREFIX}/payment-orders/summary` … 共 20 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PayBizFacade` | 334 | T8 |  |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_cart_item, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_status_log, ord_sub_order, pmt_user_coupon

### `portal.biz.BizAccountController`（5 个端点；零售）

端点：`GET /biz/auth/account`；`POST /biz/auth/phone/change`；`POST /biz/auth/email/bind`；`GET /biz/auth/deregister/precheck`；`POST /biz/auth/deregister`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantAccountService` → `MerchantAccountServiceImpl` | 148 |  | mch_account（platform） |

可达交易域表（4 层内）：cmt_pickup_point, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_sub_order

### `portal.biz.BizActivityController`（5 个端点；零售）

端点：`GET /biz/activities`；`GET /biz/activities/{activityNo}`；`POST /biz/activities`；`PUT /biz/activities/{activityNo}/status`；`POST /biz/activity-conflicts`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityService` → `ActivityServiceImpl` | 741 | T8 | pmt_activity, pmt_activity_audience, pmt_activity_goods（main） |
| 服务 | `PlatformSwitchPort` → `PlatformSwitchPortImpl` | 57 |  |  |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizActivityMarketingSummaryController`（2 个端点；零售）

端点：`GET /biz/activities/{activityNo}/effect`；`GET /biz/marketing-summary`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityMarketingSummaryService` → `ActivityMarketingSummaryServiceImpl` | 51 |  | pmt_apply, pmt_effect_projection（main） |
| 服务 | `PosActivityEffectService` → `PosActivityEffectServiceImpl` | 109 | R2d,R3,T0,T1,T2,T4 | ord_after_sale, ord_after_sale_item, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_sub_order（trade） |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_sub_order

### `portal.biz.BizAuthController`（8 个端点；零售）

端点：`POST /biz/auth/login`；`POST /biz/auth/logout`；`POST /biz/auth/otp/send`；`POST /biz/auth/email-otp/send`；`POST /biz/auth/password`；`GET /biz/auth/password`；`POST /biz/auth/staff-login`；`GET /biz/communities`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LoginAuditor` | 80 |  |  |
| 服务 | `TokenStore` → `RealmRoutingTokenStore` | 79 |  |  |
| 服务 | `TokenStore` → `DbTokenStore` | 382 | T8 |  |
| 服务 | `TokenStore` → `EhcacheTokenStore` | 260 |  |  |
| 服务 | `TokenStore` → `MemoryTokenStore` | 113 |  |  |
| 服务 | `TokenStore` → `RedisTokenStore` | 143 |  |  |
| 服务 | `OtpSendService` → `OtpSendServiceImpl` | 54 |  |  |
| 服务 | `CommunityService` → `CommunityServiceImpl` | 822 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 799 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `BizMerchantController` | 1385 | T8 |  |
| 服务 | `AuthService` → `AuthServiceImpl` | 887 | T8 | usr_account, usr_identity（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_sub_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizBrandStoredValueActivityController`（11 个端点；零售）

端点：`GET /biz/management/brands/{brandNo}/stored-value/activity-context`；`GET /biz/management/brands/{brandNo}/stored-value/activity-presets`；`GET /biz/management/brands/{brandNo}/stored-value/activity-schedules`；`GET /biz/management/brands/{brandNo}/stored-value/activities`；`POST /biz/management/brands/{brandNo}/stored-value/activities`；`GET /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}`；`PUT /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/draft`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/checks`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/submissions`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/stop-issuance`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/copies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BrandStoredValueActivityAuthority` | 32 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |
| 服务 | `BrandStoredValueActivityContextService` | 20 |  |  |
| 服务 | `ActivityPresetService` → `ActivityPresetServiceImpl` | 82 |  | pmt_preset_template（main） |
| 服务 | `StoredValueActivityService` → `StoredValueActivityServiceImpl` | 98 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizCaptchaController`（2 个端点；零售）

端点：`POST /biz/auth/captcha/challenge`；`POST /biz/auth/captcha/verify`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizCaptchaService` → `BizCaptchaServiceImpl` | 86 |  |  |
| 服务 | `OtpScenePolicies` | 75 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizCardProductBindingController`（1 个端点；零售）

端点：`POST /biz/card-product-bindings`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CardProductBindingService` → `CardProductBindingServiceImpl` | 63 | P1 | prd_goods, prd_sku（product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_goods, prd_sku

### `portal.biz.BizChainDispatchController`（6 个端点；零售）

端点：`GET /biz/chain/dispatches`；`POST /biz/chain/dispatches`；`POST /biz/chain/dispatches/preview`；`GET /biz/chain/dispatch-progress`；`POST /biz/chain/dispatches/nudge`；`POST /biz/chain/dispatches/withdraw`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ChainDispatchService` → `ChainDispatchServiceImpl` | 440 | T8 |  |
| 服务 | `ChainScopeResolver` | 80 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizChainStoreSideController`（6 个端点；零售）

端点：`GET /biz/chain/overview`；`GET /biz/chain/peer`；`POST /biz/chain/peer-stock`；`GET /biz/chain/store-dispatches`；`GET /biz/chain/store-dispatch`；`POST /biz/chain/store-dispatches/apply`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ChainDispatchService` → `ChainDispatchServiceImpl` | 440 | T8 |  |
| 服务 | `ChainPeerService` → `ChainPeerServiceImpl` | 197 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_sub_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizChannelAccountClaimController`（9 个端点；零售）

端点：`GET /biz/pay/v2/channel-account-claims`；`GET /biz/pay/v2/channel-account-claims/by-request/{requestNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/files`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/files/{fileNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/commands/{requestNo}`；`POST /biz/pay/v2/channel-account-claims`；`POST /biz/pay/v2/channel-account-claims/{claimNo}/files`；`POST /biz/pay/v2/channel-account-claims/{claimNo}/submit`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `PayChannelAccountClaimForwarder` | 54 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizChannelAfterSaleDecisionController`（2 个端点；零售）

端点：`POST /biz/stores/{storeNo}/channel-after-sale-decisions`；`POST /biz/stores/{storeNo}/channel-after-sale-decisions/release-unissued`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `IndustryChannelAfterSalePort` → `IndustryChannelAfterSalePortImpl` | 28 |  |  |

可达交易域表（4 层内）：ord_channel_admission_guard, ord_channel_after_sale, ord_channel_funding_history, ord_channel_import, ord_channel_policy, ord_channel_preparation, ord_channel_quote, ord_checkout_line, ord_points_refund_execution, ord_refund_execution

### `portal.biz.BizChannelOrderPolicyController`（4 个端点；零售）

端点：`GET /biz/stores/{storeNo}/channel-order-policies`；`GET /biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}`；`POST /biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}`；`POST /biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}/enabled`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `IndustryChannelOrderPolicyService` → `IndustryChannelOrderPolicyServiceImpl` | 364 | R6,T8 | ord_channel_policy（trade） |

可达交易域表（4 层内）：ord_channel_policy

### `portal.biz.BizCommunityApplyController`（3 个端点；零售）

端点：`POST /biz/communities/apply`；`POST /biz/communities/from-map`；`GET /biz/communities/applies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommunityAdminService` → `CommunityAdminServiceImpl` | 1601 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `CommunityService` → `CommunityServiceImpl` | 822 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizCouponController`（8 个端点；零售）

端点：`GET /biz/coupons`；`GET /biz/coupons/{couponNo}`；`POST /biz/coupons`；`PUT /biz/coupons/{couponNo}/status`；`POST /biz/coupons/{couponNo}/issue`；`GET /biz/coupon-issues`；`GET /biz/coupon-redeem/{code}`；`POST /biz/coupon-redeem`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CouponRedeemService` → `CouponRedeemServiceImpl` | 221 | R2f,T8 | pmt_apply, pmt_coupon, pmt_user_coupon（main） |
| 服务 | `CouponService` → `CouponServiceImpl` | 654 | R2f,T8 | mkt_coupon_issue, pmt_coupon, pmt_user_coupon（main） |
| 服务 | `CouponService` → `LegacyCouponCompatibilityServiceImpl` | 200 |  |  |
| 服务 | `CouponService` → `MktCouponCompatibilityServiceImpl` | 215 | T8 |  |
| 服务 | `CouponService` → `PmtCouponServiceImpl` | 1067 | R2f,T8 | pmt_coupon, pmt_coupon_issue, pmt_coupon_scope, pmt_user_coupon（main） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_order, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, usr_address

### `portal.biz.BizCrossStoreController`（2 个端点；零售）

端点：`GET /biz/cross-store/overview`；`GET /biz/cross-store/compare`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantPlanService` → `MerchantPlanServiceImpl` | 654 | T8 | mch_account, mch_entity, mch_entity_plan, mch_store, sys_merchant_plan_def（main,platform） |
| 服务 | `StoreAdminService` → `StoreAdminServiceImpl` | 463 | T8 | mch_entity, mch_store, mch_store_service_area（platform） |
| 服务 | `MerchantShelfQueryService` → `MerchantShelfQueryServiceImpl` | 94 | P1 | prd_catalog_item, prd_goods, prd_store_sku（product） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_stock_lock, prd_store_category, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.BizDashboardController`（7 个端点；零售）

端点：`GET /biz/dashboard/todo`；`GET /biz/dashboard/stats`；`GET /biz/customers`；`GET /biz/delivery/rule`；`POST /biz/delivery/rule`；`GET /biz/store/share-kit`；`GET /biz/store/poster`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1245 | R6,T8 | mkt_group_buy, mkt_group_member, mkt_quote_revision, rfq_quote, rfq_request, rfq_request_interest（main,trade） |
| 服务 | `StoreVisitService` → `StoreVisitServiceImpl` | 310 | T8 | mkt_attribution_log, mkt_store_visit（main） |
| 服务 | `MerchantStoreService` → `MerchantStoreServiceImpl` | 939 | T8 | mch_entity, mch_store, mch_store_audit, mch_store_service_area（main,platform） |
| 服务 | `PosterService` → `PosterServiceImpl` | 327 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreCodeService` → `StoreCodeServiceImpl` | 228 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreLinkService` → `StoreLinkServiceImpl` | 35 |  |  |
| 服务 | `ReviewService` → `ReviewServiceImpl` | 775 | P1,T8 | prd_goods, rvw_appeal, rvw_review, rvw_review_like（main,product） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `AfterSaleService` → `AfterSaleServiceImpl` | 2038 | R3,R4,T1,T4,T8 | ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_status_log, ord_sub_order（main,trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy, ful_freight_template, ful_group_pickup, mch_appointment_slot, mkt_quote_revision, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_category, prd_execution_retention, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, trd_shipping_upload, usr_address

### `portal.biz.BizDeviceController`（2 个端点；零售）

端点：`POST /biz/devices/current/store`；`DELETE /biz/devices/current`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 467 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `DeviceBindingService` → `DeviceBindingServiceImpl` | 90 |  | mch_device_binding, mch_entity, mch_store（platform） |
| 服务 | `BizFoundationController` | 305 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizEntitlementIssueController`（2 个端点；零售）

端点：`POST /biz/entitlement-issue-batches`；`GET /biz/entitlement-issue-batches/{batchNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `EntitlementBatchAppService` → `EntitlementBatchAppServiceImpl` | 26 |  |  |
| 服务 | `EntitlementBatchAppService` → `RemoteEntitlementBatchAppService`（远程） | 30 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizEntitlementTemplateController`（6 个端点；零售）

端点：`GET /biz/entitlement-templates`；`POST /biz/entitlement-templates`；`PUT /biz/entitlement-templates/{templateNo}/draft`；`POST /biz/entitlement-templates/{templateNo}/publish`；`PUT /biz/entitlement-templates/{templateNo}/status`；`PUT /biz/entitlement-templates/{templateNo}/issue-policy`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `EntitlementManagementAppService` → `EntitlementManagementAppServiceImpl` | 49 |  |  |
| 服务 | `EntitlementManagementAppService` → `RemoteEntitlementManagementAppService`（远程） | 56 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizEntitlementUseController`（4 个端点；零售）

端点：`POST /biz/entitlement-uses/preview`；`POST /biz/entitlement-uses`；`GET /biz/entitlement-uses/{operationNo}`；`POST /biz/entitlement-uses/{operationNo}/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementServiceUseCoordinator` → `EntitlementServiceUseCoordinatorImpl` | 179 |  |  |
| 服务 | `EntitlementCodeAppService` → `EntitlementCodeAppServiceImpl` | 29 |  |  |
| 服务 | `EntitlementCodeAppService` → `RemoteEntitlementCodeAppService`（远程） | 40 |  |  |
| 服务 | `EntitlementUsePort` → `EntitlementUsePortImpl` | 44 |  |  |
| 服务 | `EntitlementUsePort` → `RemoteEntitlementUsePort`（远程） | 42 |  |  |
| 服务 | `EntitlementOrderUseService` → `EntitlementOrderUseServiceImpl` | 292 | R2d,R3,T1,T8 | ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_item, ord_order, ord_sub_order（trade） |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_order, ord_sub_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizEntityController`（7 个端点；零售）

端点：`POST /biz/entities`；`GET /biz/entity/create-result`；`GET /biz/entities/create-results/{requestNo}`；`GET /biz/stores/mine`；`GET /biz/stores/mine`；`GET /biz/entities`；`GET /biz/entity`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntityCreationService` → `EntityCreationServiceImpl` | 97 |  |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `EntityReviewAssembler` | 73 |  | mch_qualification（platform） |
| 服务 | `CollectingAccountPort` → `LocalCollectingAccountPort` | 34 |  |  |
| 服务 | `CollectingAccountPort` → `RemoteCollectingAccountPort`（远程） | 55 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizEntityProfileController`（22 个端点；零售）

端点：`POST /biz/entity/contact`；`POST /biz/entities/{entity}/contact`；`POST /biz/entity/revision-discards`；`POST /biz/entities/{entity}/revision-discards`；`GET /biz/entity/file/preview`；`GET /biz/entities/{entity}/files/{file}/preview`；`GET /biz/entity/profile-template`；`GET /biz/entities/{entity}/profile-template`；`GET /biz/entity/profile-draft`；`GET /biz/entities/{entity}/profile-draft`；`POST /biz/entity/profile-draft`；`POST /biz/entities/{entity}/profile-draft` … 共 22 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntityRegistrationProjection` → `EntityRegistrationProjectionImpl` | 234 | T8 |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `PayEntityProfileApi` | 89 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizFoundationController`（8 个端点；零售）

端点：`GET /biz/merchant/store-setup`；`GET /biz/business-types`；`GET /biz/business-types/{typeCode}/plans`；`GET /biz/store/context`；`GET /biz/stores/{storeNo}/context`；`GET /biz/stores/{storeNo}/subscription`；`GET /biz/store/plan-status`；`GET /biz/stores/{storeNo}/entitlements`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationQueryFacade` → `FoundationQueryService` | 381 | T8 |  |

可达交易域表（4 层内）：—

### `portal.biz.BizGroupPickupController`（1 个端点；零售）

端点：`GET /biz/group/pickups`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreFulfillmentService` → `StoreFulfillmentServiceImpl` | 501 | T8 | mch_entity, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizIdentityController`（3 个端点；零售）

端点：`POST /biz/auth/identities`；`GET /biz/auth/identities/mine`；`POST /biz/auth/identities/enter`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LoginIdentityService` → `LoginIdentityServiceImpl` | 406 | T8 | mch_account, mch_entity, mch_store, usr_account, usr_identity（platform） |
| 服务 | `BizMerchantController` | 1385 | T8 |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_sub_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizInvManagedController`（4 个端点；零售）

端点：`GET /biz/inventory/category-setting`；`PUT /biz/inventory/category-setting/{categoryNo}`；`GET /biz/goods/inv-mode`；`PUT /biz/goods/{goodsNo}/inv-mode`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvManagedAppService` | 180 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, prd_sku, prd_stock_lock, prd_store_category

### `portal.biz.BizMemberController`（26 个端点；零售）

端点：`GET /biz/members`；`GET /biz/members/stats`；`GET /biz/members/{memberNo}`；`POST /biz/members`；`PUT /biz/members/{memberNo}`；`POST /biz/members/tags`；`GET /biz/member-tags`；`POST /biz/member-tags`；`PUT /biz/member-tags/{tagNo}`；`POST /biz/member-tags/{tagNo}/merge`；`POST /biz/member-reach/plan`；`POST /biz/member-reach/send` … 共 26 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MemberQueryScopeAuthority` | 41 |  |  |
| 服务 | `MemberAudienceService` → `MemberAudienceServiceImpl` | 140 |  | mbr_member_tag（main） |
| 服务 | `MemberReachService` → `MemberReachServiceImpl` | 273 | T8 | mbr_member, mbr_reach_log, mbr_reach_task, mbr_store_profile（main） |
| 服务 | `MemberSegmentService` → `MemberSegmentServiceImpl` | 261 | T8 | mbr_segment（main） |
| 服务 | `MemberService` → `MemberServiceImpl` | 911 | T8 | mbr_member, mbr_member_source, mbr_member_tag, mbr_reach_log, mbr_store_profile, sys_setting（common,main） |
| 服务 | `MemberTagService` → `MemberTagServiceImpl` | 393 | T8 | mbr_member, mbr_member_tag, mbr_store_profile, mbr_tag, mbr_tag_merge_log（main） |
| 服务 | `ScheduledReachService` → `ScheduledReachServiceImpl` | 209 | T8 | mbr_reach_log, mbr_reach_recipient, mbr_reach_task（main） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizMemberScopeController`（3 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/customer-candidates`；`POST /biz/stores/{storeNo}/stored-value/customer-selections`；`POST /biz/stores/{storeNo}/members`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MemberScopeQueryService` → `MemberScopeQueryServiceImpl` | 57 |  |  |
| 服务 | `MemberScopeService` → `MemberScopeServiceImpl` | 76 |  |  |
| 服务 | `MemberService` → `MemberServiceImpl` | 911 | T8 | mbr_member, mbr_member_source, mbr_member_tag, mbr_reach_log, mbr_store_profile, sys_setting（common,main） |
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `ScopedStoredValueMemberService` | 66 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods

### `portal.biz.BizMerchantController`（33 个端点；零售）

端点：`GET /biz/merchant/profile`；`POST /biz/merchant/display-name`；`GET /biz/merchant/apply`；`POST /biz/merchant/agreement/accept`；`POST /biz/merchant/apply`；`POST /biz/merchant/quick-start`；`POST /biz/merchant/store-openings`；`GET /biz/merchant/store-opening`；`GET /biz/merchant/store-openings/{requestNo}`；`GET /biz/qualifications`；`POST /biz/qualifications/save`；`GET /biz/store` … 共 33 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 467 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `LoginIdentityService` → `LoginIdentityServiceImpl` | 406 | T8 | mch_account, mch_entity, mch_store, usr_account, usr_identity（platform） |
| 服务 | `MerchantPaymentService` → `MerchantPaymentServiceImpl` | 591 | T8 | mch_entity, mch_payment_merchant（main,platform） |
| 服务 | `MerchantService` → `MerchantServiceImpl` | 250 | T8 | mch_entity, mch_store（platform） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 799 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantStoreService` → `MerchantStoreServiceImpl` | 939 | T8 | mch_entity, mch_store, mch_store_audit, mch_store_service_area（main,platform） |
| 服务 | `StoreAdminService` → `StoreAdminServiceImpl` | 463 | T8 | mch_entity, mch_store, mch_store_service_area（platform） |
| 服务 | `StoreCategoryService` → `StoreCategoryServiceImpl` | 180 |  | mch_entity, mch_store（platform） |
| 服务 | `StoreOpeningService` → `StoreOpeningServiceImpl` | 82 |  |  |
| 服务 | `MerchantChannelListing` | 38 |  |  |
| 服务 | `OpsService` → `OpsServiceImpl` | 1663 | T8 | mch_entity_apply, ops_staff（main,platform） |
| 服务 | `DictionaryPort` → `DictionaryPortImpl` | 37 |  |  |
| 服务 | `CommunityQueryPort` → `CommunityQueryPortImpl` | 250 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `MerchantAdminPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `UserService` → `UserServiceImpl` | 474 | T8 | usr_account, usr_identity（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_sub_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizMerchantOnboardingController`（1 个端点；零售）

端点：`POST /biz/merchant/onboarding`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `MediaStore` → `CosMediaStore` | 188 |  |  |
| 服务 | `MediaStore` → `LocalDiskMediaStore` | 196 |  |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `OpsService` → `OpsServiceImpl` | 1663 | T8 | mch_entity_apply, ops_staff（main,platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizOfflineSaleController`（3 个端点；零售）

端点：`GET /biz/store/{storeNo}/offline-sale`；`POST /biz/store/{storeNo}/offline-sale`；`POST /biz/store/{storeNo}/offline-sale/{docNo}/revoke`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OfflineSaleService` | 261 | T1,T8 | inv_inbound_order, inv_item_ref, inv_outbound_line, inv_outbound_order, ord_item（inventory,trade） |
| 服务 | `StockSyncAppService` | 184 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_item, prd_category, prd_execution_retention, prd_goods, prd_sellable_rule, prd_sku, prd_stock_lock, prd_stock_sync_log, prd_store_category, prd_store_sku, prd_store_stock_sync

### `portal.biz.BizOrderInventoryTraceController`（1 个端点；零售）

端点：`GET /biz/order/{subOrderNo}/inventory-trace`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryTraceSyncProjection` | 98 |  | sys_outbox（common） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.BizPayServiceController`（2 个端点；零售）

端点：`GET /biz/merchant/pay-service`；`POST /biz/merchant/pay-service/apply`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `StoreSnapshotReader` | 118 |  |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizPaySessionController`（1 个端点；零售）

端点：`GET /biz/auth/session`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 467 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizPaymentEventsController`（1 个端点；零售）

端点：`GET /biz/payment/events`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PaymentCollectionStream` | 432 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizPeriodController`（6 个端点；零售）

端点：`GET /biz/marketing/summary`；`GET /biz/period`；`GET /biz/period/{periodNo}`；`POST /biz/period/{periodNo}/cutoff`；`POST /biz/period/{periodNo}/decision`；`GET /biz/period/{periodNo}/purchase-lines`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1245 | R6,T8 | mkt_group_buy, mkt_group_member, mkt_quote_revision, rfq_quote, rfq_request, rfq_request_interest（main,trade） |
| 服务 | `MarketingSummaryService` → `MarketingSummaryServiceImpl` | 89 |  | pmt_activity, pmt_apply, pmt_coupon（main） |
| 服务 | `PeriodService` → `PeriodServiceImpl` | 301 | R6,T8 | cmt_period, pmt_activity（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_period, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_status_log, ord_sub_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `portal.biz.BizPickupController`（10 个端点；零售）

端点：`GET /biz/context`；`GET /biz/pickup/overview`；`POST /biz/pickup/verify`；`POST /biz/pickup/verify/batch`；`GET /biz/pickup/verify/search`；`GET /biz/pickup/orders`；`GET /biz/pickup/picking`；`GET /biz/store/qrcode`；`POST /biz/pickup/arrived`；`POST /biz/pickup/{orderNo}/report`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PickupService` → `PickupServiceImpl` | 396 | R3,R4,T8 | ful_shortage_report, ful_verify_log（main,trade） |
| 服务 | `StoreCodeService` → `StoreCodeServiceImpl` | 228 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreLinkService` → `StoreLinkServiceImpl` | 35 |  |  |
| 服务 | `PlatformSwitchPort` → `PlatformSwitchPortImpl` | 57 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_shortage_report, ful_verify_log, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_status_log, ord_sub_order, prd_category, prd_goods, usr_address

### `portal.biz.BizPickupPointController`（2 个端点；零售）

端点：`GET /biz/pickup-points/candidates`；`POST /biz/pickup-points`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommunityService` → `CommunityServiceImpl` | 822 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `PickupQueryPort` → `PickupQueryPortImpl` | 92 | R6 | cmt_pickup_point（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizPlatformActivityController`（4 个端点；零售）

端点：`GET /biz/platform-activity`；`GET /biz/platform-activity/{activityNo}`；`POST /biz/platform-activity/{activityNo}/enrollment`；`POST /biz/platform-activity/{activityNo}/withdraw`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PlatformActivityService` → `PlatformActivityServiceImpl` | 560 | T8 | pmt_activity, pmt_activity_scope, pmt_enrollment, pmt_enrollment_goods（main） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizPosStaffPinController`（8 个端点；零售）

端点：`GET /biz/auth/pos-pin`；`PUT /biz/auth/pos-pin/policy`；`PUT /biz/auth/pos-pin`；`POST /biz/auth/pos-pin/verify`；`GET /biz/auth/pos-pin/recovery/methods`；`POST /biz/auth/pos-pin/recovery/challenges`；`POST /biz/auth/pos-pin/recovery/challenges/{challengeId}/verify`；`PUT /biz/auth/pos-pin/recovery`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PosStaffPinService` → `PosStaffPinServiceImpl` | 174 |  |  |
| 服务 | `PosPinRecoveryService` | 215 | T8 |  |
| 服务 | `AuditLogPort` → `AuditLogPortImpl` | 155 |  | sys_audit_log（common） |

可达交易域表（4 层内）：—

### `portal.biz.BizPricingFeeScopeController`（2 个端点；零售）

端点：`GET /biz/pricing/fee-scopes/{scopeNo}/adjustments`；`POST /biz/pricing/fee-scopes/{scopeNo}/adjustments/{applicationNo}:apply`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `IndustryOrderAmendmentPort` → `CoreIndustryOrderAmendmentPortImpl`（远程） | 75 |  |  |
| 服务 | `IndustryOrderAmendmentPort` → `IndustryOrderAmendmentPortImpl` | 29 |  |  |
| 服务 | `PricingFeeScopePort` → `PricingFeePortImpl` | 41 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order

### `portal.biz.BizPrintExportController`（4 个端点；零售）

端点：`POST /biz/print/exports`；`GET /biz/print/exports`；`GET /biz/print/exports/{exportNo}`；`POST /biz/print/exports/{exportNo}/download-grants`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintExportFacade` → `DefaultPrintExportFacade` | 362 | T8 | prn_batch, prn_export_task, prn_job, prn_printer_runtime, prn_simulation_run（print） |
| 服务 | `PrintActorFactory` | 98 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：—

### `portal.biz.BizPrintJobCommandController`（9 个端点；零售）

端点：`POST /biz/print/jobs/{jobNo}/reprints`；`POST /biz/print/reprints`；`POST /biz/print/jobs/{jobNo}/extra-copies`；`POST /biz/print/jobs/{jobNo}/retries`；`POST /biz/print/jobs/{jobNo}/cancellations`；`POST /biz/print/jobs/{jobNo}/result-queries`；`POST /biz/print/jobs/{jobNo}/manual-confirmations`；`POST /biz/print/jobs/{jobNo}/stale-releases`；`POST /biz/print/printers/{printerNo}/uncertainty-resolutions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintJobCommandService` → `PrintJobCommandServiceImpl` | 389 | T8 | prn_attempt, prn_job, prn_printer, prn_printer_runtime, prn_request（print） |
| 服务 | `PrintReprintService` → `PrintReprintServiceImpl` | 313 | T8 | prn_batch, prn_job, prn_printer, prn_printer_runtime, prn_request（print） |
| 服务 | `PrintActorFactory` | 98 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：—

### `portal.biz.BizPrintJobQueryController`（9 个端点；零售）

端点：`GET /biz/print/batches/{batchNo}`；`GET /biz/print/jobs`；`GET /biz/print/invoices/{invoiceNo}/proof-history`；`GET /biz/print/jobs/{jobNo}`；`GET /biz/print/jobs/{jobNo}/attempts`；`GET /biz/print/jobs/{jobNo}/receipts`；`GET /biz/print/jobs/{jobNo}/document`；`GET /biz/print/orders/{orderNo}/summary`；`GET /biz/print/operations/{operationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintQueryService` → `PrintQueryServiceImpl` | 385 | T8 | prn_attempt, prn_batch, prn_export_task, prn_job, prn_operation, prn_printer_runtime, prn_receipt, prn_request（print） |
| 服务 | `PrintActorFactory` | 98 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：—

### `portal.biz.BizPrintRequestController`（4 个端点；零售）

端点：`GET /biz/print/requests`；`GET /biz/print/requests/{requestNo}`；`POST /biz/print/requests`；`POST /biz/print/requests/{requestNo}/generation-retries`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintFacade` → `DefaultPrintFacade` | 486 | T8 | prn_batch, prn_job, prn_policy_version, prn_printer, prn_printer_runtime, prn_request, prn_route, prn_route_version, prn_scene_policy（print） |
| 服务 | `PrintRequestService` → `PrintRequestServiceImpl` | 95 |  | prn_batch, prn_request（print） |
| 服务 | `PrintActorFactory` | 98 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：—

### `portal.biz.BizPrintSimulationController`（3 个端点；零售）

端点：`POST /biz/print/simulations`；`GET /biz/print/simulations`；`GET /biz/print/simulations/{simulationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintSimulationFacade` → `DefaultPrintSimulationFacade` | 282 | T8 | prn_job, prn_printer_runtime, prn_simulation_run（print） |
| 服务 | `PrintActorFactory` | 98 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：—

### `portal.biz.BizRegionController`（5 个端点；零售）

端点：`GET /biz/regions/search`；`POST /biz/regions/parse`；`GET /biz/regions/path`；`GET /biz/regions`；`GET /biz/regions/villages`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommunityService` → `CommunityServiceImpl` | 822 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `GeoService` → `GeoServiceImpl` | 267 | T8 |  |
| 服务 | `RegionService` → `RegionServiceImpl` | 785 | T8 | sys_region（main） |
| 服务 | `GoodsVisionPort` → `GoodsVisionGateway` | 984 | T8 |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizReportController`（3 个端点；零售）

端点：`GET /biz/report/daily`；`GET /biz/report/monthly`；`GET /biz/report/goods`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `DailyReportService` | 227 | T8 |  |

可达交易域表（4 层内）：ord_after_sale, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_shipment, ord_status_log, ord_sub_order, usr_address

### `portal.biz.BizStaffController`（15 个端点；零售）

端点：`GET /biz/staff`；`POST /biz/staff`；`POST /biz/staff/status`；`POST /biz/staff/{mchAccountNo}/status`；`POST /biz/staff/login`；`POST /biz/staff/store`；`POST /biz/staff/{mchAccountNo}/store`；`GET /biz/staff/logs`；`GET /biz/roles`；`GET /biz/role-perms`；`POST /biz/roles`；`POST /biz/role` … 共 15 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantRoleService` → `MerchantRoleServiceImpl` | 265 | T8 | mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 799 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `PermConfigService` → `PermConfigServiceImpl` | 566 | T8 | sys_function, sys_function_point, sys_role, sys_role_member, sys_role_point（common） |

可达交易域表（4 层内）：—

### `portal.biz.BizStockSyncController`（14 个端点；零售）

端点：`GET /biz/store/{storeNo}/stock-sync`；`PUT /biz/store/{storeNo}/stock-sync`；`GET /biz/store/{storeNo}/stock-alignment`；`POST /biz/store/{storeNo}/stock-alignment/confirm`；`POST /biz/store/{storeNo}/stock-alignment/preview`；`POST /biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm`；`GET /biz/store/{storeNo}/stock-alignment/batch/{batchNo}`；`GET /biz/store/{storeNo}/sell-rules`；`PUT /biz/store/{storeNo}/sell-rules`；`GET /biz/store/{storeNo}/stock-overview`；`POST /biz/store/{storeNo}/stock-overview/batch`；`POST /biz/store/{storeNo}/stock-reconcile` … 共 14 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryOverviewQuery` | 95 |  |  |
| 服务 | `StockAlignmentService` | 293 | T8 |  |
| 服务 | `StockReconcileService` | 242 | T8 |  |
| 服务 | `StockSyncAppService` | 184 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_item, prd_category, prd_goods, prd_sellable_rule, prd_sku, prd_stock_lock, prd_stock_sync_log, prd_store_category, prd_store_sku, prd_store_stock_sync

### `portal.biz.BizStoreCreationAccessController`（1 个端点；零售）

端点：`GET /biz/merchant/store-creation-context`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreCreationAccessService` → `StoreCreationAccessServiceImpl` | 42 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizStoreFeatureController`（2 个端点；零售）

端点：`GET /biz/business-types/{typeCode}/feature-matrix`；`GET /biz/stores/{storeNo}/features`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationQueryFacade` → `FoundationQueryService` | 381 | T8 |  |
| 服务 | `BizPaymentAppService` → `BizPaymentAppServiceImpl` | 215 | T8 |  |
| 服务 | `BizPaymentAppService` → `RemoteBizPaymentAppService`（远程） | 263 | T8 |  |

可达交易域表（4 层内）：ord_after_sale, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_item, ord_order, ord_payment, ord_points_refund_execution, ord_refund_execution, ord_sub_order

### `portal.biz.BizStoreFulfillmentController`（5 个端点；零售）

端点：`GET /biz/store/fulfillment`；`PUT /biz/store/fulfillment`；`GET /biz/stores/{storeNo}/appointment-slots`；`POST /biz/stores/{storeNo}/appointment-slots`；`POST /biz/appointment-slots/{slotNo}/close`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `AppointmentSlotService` → `AppointmentSlotServiceImpl` | 122 |  | mch_appointment_slot, mch_entity, mch_store（main,platform） |
| 服务 | `StoreFulfillmentService` → `StoreFulfillmentServiceImpl` | 501 | T8 | mch_entity, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, mch_appointment_slot, prd_category, prd_goods, usr_address

### `portal.biz.BizStoreSettingsController`（4 个端点；零售）

端点：`GET /biz/store/settings`；`POST /biz/store/settings/basic`；`POST /biz/store/settings/contact`；`POST /biz/store/settings/hours`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PermChecker` | 165 |  |  |
| 服务 | `StoreSettingsService` → `StoreSettingsServiceImpl` | 73 |  | mch_entity, mch_store（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizStoreSyncController`（5 个端点；美业、零售）

端点：`GET /biz/store/staff-roster`；`GET /biz/store/snapshots/members`；`GET /biz/store/snapshots/beauty-services`；`GET /biz/store/snapshots/beauty-products`；`GET /biz/store/snapshots/dine-menu`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreStaffRoster` | 87 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizStoredValueActivityController`（14 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/activity-context`；`GET /biz/stores/{storeNo}/stored-value/activity-presets`；`GET /biz/stores/{storeNo}/stored-value/activity-schedules`；`GET /biz/stores/{storeNo}/stored-value/activities`；`POST /biz/stores/{storeNo}/stored-value/activities`；`GET /biz/stores/{storeNo}/stored-value/activities/{activityNo}`；`PUT /biz/stores/{storeNo}/stored-value/activities/{activityNo}/draft`；`POST /biz/stores/{storeNo}/stored-value/activities/{activityNo}/checks`；`POST /biz/stores/{storeNo}/stored-value/activities/{activityNo}/submissions`；`POST /biz/stores/{storeNo}/stored-value/activities/{activityNo}/stop-issuance`；`POST /biz/stores/{storeNo}/stored-value/activities/{activityNo}/copies`；`GET /biz/management/stored-value/activity-approvals` … 共 14 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BrandStoredValueActivityAuthority` | 32 |  |  |
| 服务 | `StoredValuePolicyAuthorityService` → `StoredValuePolicyAuthorityServiceImpl` | 127 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |
| 服务 | `BrandStoredValueActivityContextService` | 20 |  |  |
| 服务 | `StoredValueActivityScheduleService` | 22 |  |  |
| 服务 | `ActivityPresetService` → `ActivityPresetServiceImpl` | 82 |  | pmt_preset_template（main） |
| 服务 | `StoredValueActivityJournal` | 124 |  |  |
| 服务 | `StoredValueActivityService` → `StoredValueActivityServiceImpl` | 98 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods

### `portal.biz.BizStoredValueController`（12 个端点；零售）

端点：`POST /biz/stored-value/recharges`；`POST /biz/stored-value/recharges/{rechargeNo}/submit`；`POST /biz/stored-value/recharges/{rechargeNo}/receive`；`POST /biz/stored-value/recharges/{rechargeNo}/cancel`；`GET /biz/stored-value/recharges/{rechargeNo}`；`GET /biz/stored-value/accounts`；`POST /biz/stored-value/consumptions/preview`；`POST /biz/stored-value/consumptions`；`GET /biz/stored-value/consumptions/orders/{orderNo}`；`POST /biz/stored-value/consumptions/orders/{orderNo}/cancel`；`POST /biz/stored-value/consumptions/order/{orderNo}/refund`；`POST /biz/stored-value/consumptions/resolve`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementServiceUseCoordinator` → `EntitlementServiceUseCoordinatorImpl` | 179 |  |  |
| 服务 | `StoredValueRechargeCoordinator` → `StoredValueRechargeCoordinatorImpl` | 89 |  |  |
| 服务 | `StoredValueRechargeAppService` → `RemoteStoredValueRechargeAppService`（远程） | 63 |  |  |
| 服务 | `StoredValueRechargeAppService` → `StoredValueRechargeAppServiceImpl` | 61 |  |  |
| 服务 | `RechargeIntentService` → `RechargeIntentServiceImpl` | 153 |  | pmt_activity_version, pmt_recharge_intent（main） |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |
| 服务 | `StoredValueExecutionScopePort` → `StoredValueExecutionScopePortImpl` | 22 |  |  |
| 服务 | `StoredValueUseQuotePort` → `StoredValueUseQuotePortImpl` | 15 |  |  |
| 服务 | `StoredValueUseQuotePort` → `RemoteStoredValueUseQuotePort`（远程） | 30 |  |  |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_order, ord_sub_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizStoredValueCustomerController`（2 个端点；零售）

端点：`GET /biz/stored-value/customer-candidates`；`POST /biz/stored-value/customer-selections`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueMemberSelectionService` | 81 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizStoredValueIssuerOperationsController`（9 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/issuers`；`GET /biz/stores/{storeNo}/stored-value/recharge-options`；`POST /biz/stores/{storeNo}/stored-value/issuer-recharges/confirm-offline`；`GET /biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}`；`POST /biz/stores/{storeNo}/stored-value/issuer-recharges/resolve`；`POST /biz/stores/{storeNo}/stored-value/issuer-recharges/cancel-create`；`POST /biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}/cancel`；`GET /biz/stores/{storeNo}/stored-value/issuer-records`；`GET /biz/stores/{storeNo}/stored-value/issuer-records/{recordNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueIssuerAppService` → `RemoteStoredValueIssuerAppService`（远程） | 20 |  |  |
| 服务 | `StoredValueIssuerAppService` → `StoredValueIssuerAppServiceImpl` | 20 |  |  |
| 服务 | `BizStoredValueMerchantQueryController` | 127 |  |  |
| 服务 | `BizStoredValuePlanController` | 100 |  |  |
| 服务 | `BizStoredValuePlanRechargeController` | 151 |  |  |
| 服务 | `BrandStoredValueRechargeSupport` | 66 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_order, ord_sub_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizStoredValueMerchantQueryController`（4 个端点；零售）

端点：`GET /biz/stored-value/account-directory`；`GET /biz/stored-value/accounts/{accountRef}`；`GET /biz/stored-value/records`；`GET /biz/stored-value/records/{recordNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueMerchantQueryAppService` → `RemoteStoredValueMerchantQueryAppService`（远程） | 27 |  |  |
| 服务 | `StoredValueMerchantQueryAppService` → `StoredValueMerchantQueryAppServiceImpl` | 27 |  |  |
| 服务 | `MarketPort` → `MarketPortImpl` | 40 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `StoredValueCustomerProfilePort` → `StoredValueCustomerProfilePortImpl` | 62 |  | usr_account（platform） |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_order, ord_sub_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku, usr_address

### `portal.biz.BizStoredValuePlanController`（5 个端点；零售）

端点：`GET /biz/stored-value/context`；`GET /biz/stored-value/plans`；`POST /biz/stored-value/plans`；`GET /biz/stored-value/plans/{planNo}`；`PUT /biz/stored-value/plans/{planNo}/status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValuePlanAppService` → `RemoteStoredValuePlanAppService`（远程） | 26 |  |  |
| 服务 | `StoredValuePlanAppService` → `StoredValuePlanAppServiceImpl` | 26 |  |  |
| 服务 | `MarketPort` → `MarketPortImpl` | 40 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizStoredValuePlanRechargeController`（8 个端点；零售）

端点：`POST /biz/stored-value/plan-recharges/confirm-offline`；`POST /biz/stored-value/plan-recharges`；`GET /biz/stored-value/plan-recharges/{rechargeNo}`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/submit`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/receive`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/cancel`；`POST /biz/stored-value/plan-recharges/resolve`；`POST /biz/stored-value/plan-recharges/cancel-create`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueRequestFingerprint` | 24 |  |  |
| 服务 | `StoredValuePlanRechargeAppService` → `RemoteStoredValuePlanRechargeAppService`（远程） | 29 |  |  |
| 服务 | `StoredValuePlanRechargeAppService` → `StoredValuePlanRechargeAppServiceImpl` | 29 |  |  |
| 服务 | `StoredValueRechargeAppService` → `RemoteStoredValueRechargeAppService`（远程） | 63 |  |  |
| 服务 | `StoredValueRechargeAppService` → `StoredValueRechargeAppServiceImpl` | 61 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizStoredValueWalletController`（2 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts`；`GET /biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueWalletAppService` → `RemoteStoredValueWalletAppService`（远程） | 19 |  |  |
| 服务 | `StoredValueWalletAppService` → `StoredValueWalletAppServiceImpl` | 27 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |
| 服务 | `MarketPort` → `MarketPortImpl` | 40 |  |  |
| 服务 | `StoredValueExecutionScopePort` → `StoredValueExecutionScopePortImpl` | 22 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `StoredValueCustomerProfilePort` → `StoredValueCustomerProfilePortImpl` | 62 |  | usr_account（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizVersionedActivityController`（5 个端点；零售）

端点：`GET /biz/activities`；`GET /biz/activities/{activityNo}`；`POST /biz/activities`；`POST /biz/activities/{activityNo}/publish`；`PUT /biz/activities/{activityNo}/status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityVersionService` → `ActivityVersionServiceImpl` | 414 | T8 | pmt_activity, pmt_activity_scope, pmt_activity_version, pmt_enrollment_goods, pmt_preset_template, pmt_quota, pmt_recharge_tier（main） |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizWaybillCorrectionController`（1 个端点；零售）

端点：`POST /biz/order/{subOrderNo}/waybill`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreMarkets` | 43 |  |  |
| 服务 | `LogisticsAdminPort` → `LogisticsAdminPortImpl` | 427 | T8 | lgs_carrier_code, lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 440 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.CommerceEndController`（3 个端点；零售）

端点：`POST /biz/stores/{storeNo}/end-sessions`；`GET /biz/stores/{storeNo}/end-access`；`GET /biz/stores/{storeNo}/pos/access`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EndAccessFacade` → `EndAccessService` | 239 | T8 |  |
| 服务 | `ShopCommerceEndContextAdapter` | 266 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.pay.BizPaymentController`（23 个端点；零售）

端点：`GET /biz/payment/app-grant`；`POST /biz/payment/app-grant`；`DELETE /biz/payment/app-grant/{id}`；`POST /biz/payment/collection`；`GET /biz/payment/store-method`；`PUT /biz/payment/store-method`；`GET /biz/payment/store-method-preference`；`PUT /biz/payment/store-method-preference`；`GET /biz/payment/qr-code`；`POST /biz/payment/qr-code`；`PUT /biz/payment/qr-code/disabled`；`POST /biz/payment/refund` … 共 23 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizPaymentAppService` → `BizPaymentAppServiceImpl` | 215 | T8 |  |
| 服务 | `BizPaymentAppService` → `RemoteBizPaymentAppService`（远程） | 263 | T8 |  |
| 服务 | `PaymentReadRouter` | 141 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_item, ord_order, ord_payment, ord_points_refund_execution, ord_refund_execution, ord_sub_order

### `portal.biz.pay.BizReceivableController`（1 个端点；零售）

端点：`GET /biz/stores/{storeNo}/receivables/{bizNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ReceivableSummaryService` → `ReceivableSummaryServiceImpl` | 89 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_collection, ord_sub_order, usr_address

### `portal.biz.pay.BizSettleController`（11 个端点；零售）

端点：`GET /biz/settle/bills`；`GET /biz/settle/income`；`GET /biz/settle/daily-flow`；`GET /biz/settle/batch`；`GET /biz/settle/bills/{settleNo}`；`GET /biz/settle/rate-card`；`GET /biz/settle/invoice-title`；`POST /biz/settle/invoices`；`GET /biz/settle/invoice-pending`；`GET /biz/settle/invoices`；`GET /biz/settle/statement`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizSettleAppService` → `BizSettleAppServiceImpl` | 113 |  |  |

可达交易域表（4 层内）：cmt_pickup_point, ord_after_sale, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_payment, ord_status_log, ord_sub_order

### `portal.biz.pay.BizStorePointsAgreementController`（4 个端点；零售）

端点：`GET /biz/points/store-terms`；`GET /biz/points/store-agreement`；`POST /biz/points/store-agreement/sign`；`POST /biz/points/store-agreement/terminate`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PointsAdministrationService` → `PointsAdministrationServiceImpl` | 339 | T8 |  |
| 服务 | `AgreementService` → `AgreementServiceImpl` | 117 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.pay.BizStorePointsController`（8 个端点；零售）

端点：`GET /biz/points/store-types`；`GET /biz/points/store-account`；`GET /biz/points/store-entries`；`GET /biz/points/store-statements`；`POST /biz/points/store-statement-confirm`；`POST /biz/points/store-statement-dispute`；`GET /biz/points/store-statement`；`GET /biz/points/store-statement-lines`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PointsAdministrationService` → `PointsAdministrationServiceImpl` | 339 | T8 |  |
| 服务 | `PointsInspectionService` → `PointsInspectionServiceImpl` | 410 | T8 |  |
| 服务 | `BizPointsStatementService` → `BizPointsStatementServiceImpl` | 66 |  |  |
| 服务 | `PointsOrderLinkService` | 19 |  |  |

可达交易域表（4 层内）：ord_points_binding, ord_points_command, ord_points_integration_policy

### `portal.mp.pay.OrderPointsEarningController`（2 个端点；零售）

端点：`GET /mp/order/{orderNo}/points-earning`；`GET /biz/order/{orderNo}/points-earning`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OrderPointsEarningViewService` | 108 | R3,T1 | ord_points_refund_binding, ord_sub_order（trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |
| 服务 | `OrderService` → `OrderServiceImpl` | 5802 | R2c,R3,R4,T1,T2,T4,T8 | ord_after_sale, ord_cart_item, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_ent_source_decision, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_points_source_counter, ord_points_source_fact, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_category, prd_execution_retention, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku, trd_shipping_upload, usr_address

### `product.api.biz.BizGoodsAssistController`（4 个端点；零售）

端点：`POST /biz/goods/recognize`；`POST /biz/goods/describe`；`POST /biz/goods/zip-plan`；`POST /biz/goods/parse-text`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CategoryTreeService` → `CategoryTreeServiceImpl` | 86 | P1 | prd_category（product） |
| 服务 | `SpecLibraryService` → `SpecLibraryServiceImpl` | 1538 | P1,T8 | prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value（product） |
| 服务 | `GoodsVisionPort` → `GoodsVisionGateway` | 984 | T8 |  |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category

### `product.api.biz.BizGoodsEditController`（8 个端点；零售）

端点：`POST /biz/goods/save`；`GET /biz/goods/{goodsNo}/publish-preview`；`GET /biz/goods/{goodsNo}/revisions`；`GET /biz/goods/{goodsNo}/revisions/{revisionNo}`；`POST /biz/goods/{goodsNo}/revisions/{revisionNo}/fork`；`POST /biz/goods/{goodsNo}/publish`；`POST /biz/goods/{goodsNo}/draft/discard`；`POST /biz/goods/{goodsNo}/submit`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GoodsRevisionService` → `GoodsRevisionServiceImpl` | 193 |  |  |
| 服务 | `MerchantGoodsEditService` → `MerchantGoodsEditServiceImpl` | 166 |  |  |

可达交易域表（4 层内）：prd_catalog_item, prd_category, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category, prd_store_sku

### `product.api.biz.BizGoodsPricingPolicyController`（2 个端点；零售）

端点：`GET /biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy`；`PUT /biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GoodsPricingPolicyAccessPolicy` | 31 |  |  |
| 服务 | `GoodsPricingPolicyService` → `GoodsPricingPolicyServiceImpl` | 193 | P1 | prd_goods, prd_sku（product） |

可达交易域表（4 层内）：prd_goods, prd_sku

### `product.api.biz.BizGoodsQueryController`（5 个端点；零售）

端点：`GET /biz/category/tree`；`GET /biz/goods`；`GET /biz/goods/{goodsNo}`；`GET /biz/goods/{goodsNo}/draft`；`GET /biz/spu-std`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CategoryTreeService` → `CategoryTreeServiceImpl` | 86 | P1 | prd_category（product） |
| 服务 | `MerchantGoodsListService` → `MerchantGoodsListServiceImpl` | 110 | P1 | prd_goods（product） |
| 服务 | `MerchantGoodsQueryService` → `MerchantGoodsQueryServiceImpl` | 64 | P1 | prd_goods（product） |
| 服务 | `StandardGoodsService` → `StandardGoodsServiceImpl` | 81 | P1 | prd_standard_goods（product） |

可达交易域表（4 层内）：prd_catalog_item, prd_category, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_standard_goods, prd_store_sku

### `product.api.biz.BizGoodsShelfController`（7 个端点；零售）

端点：`POST /biz/goods/{goodsNo}/toggle`；`GET /biz/goods/{goodsNo}/pay-mode`；`PUT /biz/goods/{goodsNo}/pay-mode`；`POST /biz/goods/{goodsNo}/stock`；`POST /biz/goods/{goodsNo}/store-stock`；`POST /biz/goods/{goodsNo}/presale`；`POST /biz/goods/{goodsNo}/store-price`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantGoodsSettingsService` → `MerchantGoodsSettingsServiceImpl` | 99 | P1 | prd_goods（product） |
| 服务 | `MerchantGoodsStoreService` → `MerchantGoodsStoreServiceImpl` | 140 | P1 | prd_sku（product） |
| 服务 | `MerchantGoodsToggleService` → `MerchantGoodsToggleServiceImpl` | 70 |  |  |
| 服务 | `MerchantShelfQueryService` → `MerchantShelfQueryServiceImpl` | 94 | P1 | prd_catalog_item, prd_goods, prd_store_sku（product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy, ord_after_sale, ord_item, prd_catalog_item, prd_category, prd_execution_retention, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_stock_lock, prd_stock_restore, prd_store_category, prd_store_sku

### `product.api.biz.BizMySpecDimController`（4 个端点；零售）

端点：`GET /biz/my-spec-dims`；`POST /biz/spec-override/{categoryNo}`；`POST /biz/my-spec-dims/{dimNo}/rename`；`POST /biz/my-spec-dims/{dimNo}/archive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantSpecDimService` → `MerchantSpecDimServiceImpl` | 177 | P1 | prd_spec_dim, prd_spec_value（product） |
| 服务 | `SpecLibraryService` → `SpecLibraryServiceImpl` | 1538 | P1,T8 | prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category

### `product.api.biz.BizReviewController`（5 个端点；零售）

端点：`GET /biz/review`；`GET /biz/review/appeals`；`GET /biz/review/{reviewNo}`；`POST /biz/review/{reviewNo}/reply`；`POST /biz/review/{reviewNo}/appeal`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ReviewService` → `ReviewServiceImpl` | 775 | P1,T8 | prd_goods, rvw_appeal, rvw_review, rvw_review_like（main,product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_sub_order, prd_goods, usr_address

### `product.api.biz.BizSkuIdentityController`（4 个端点；零售）

端点：`GET /biz/sku-identity/export`；`POST /biz/sku-identity/import/plan`；`POST /biz/sku-identity/import`；`POST /biz/sku-identity/barcode`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `SkuIdentityService` → `SkuIdentityServiceImpl` | 479 | P1,T8 | prd_goods, prd_sku（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_store_category

### `product.api.biz.BizSpecDimController`（5 个端点；零售）

端点：`POST /biz/spec-values`；`GET /biz/spec-dims`；`GET /biz/store-spec-dims`；`GET /biz/spec-dims/{dimNo}/values`；`POST /biz/spec-dims`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantSpecDimService` → `MerchantSpecDimServiceImpl` | 177 | P1 | prd_spec_dim, prd_spec_value（product） |
| 服务 | `MerchantSpecValueService` → `MerchantSpecValueServiceImpl` | 100 | P1 | prd_spec_dim, prd_spec_value（product） |
| 服务 | `SpecLibraryService` → `SpecLibraryServiceImpl` | 1538 | P1,T8 | prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category

### `product.api.biz.BizSpecTemplateController`（4 个端点；零售）

端点：`GET /biz/spec-templates`；`GET /biz/pickable-props`；`GET /biz/spec-props`；`POST /biz/spec-templates`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantSpecTemplateService` → `MerchantSpecTemplateServiceImpl` | 48 |  |  |
| 服务 | `SpecLibraryService` → `SpecLibraryServiceImpl` | 1538 | P1,T8 | prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category

### `product.api.biz.BizStoreSalesCatalogController`（2 个端点；零售）

端点：`GET /biz/store-sales-catalog`；`POST /biz/store-sales-catalog/versions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 261 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreSalesCatalogService` → `StoreSalesCatalogServiceImpl` | 287 | T8 |  |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `trade.api.biz.BizAfterSaleController`（8 个端点；零售）

端点：`GET /biz/after-sale/worklist`；`GET /biz/after-sale/{afterSaleNo}`；`GET /biz/after-sale/by-order/{subOrderNo}`；`GET /biz/after-sale`；`POST /biz/after-sale/{afterSaleNo}/approve`；`POST /biz/after-sale/{afterSaleNo}/reject`；`POST /biz/after-sale/{afterSaleNo}/receive`；`POST /biz/after-sale/{afterSaleNo}/confirm-refund`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `AfterSaleService` → `AfterSaleServiceImpl` | 2038 | R3,R4,T1,T4,T8 | ord_after_sale, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_status_log, ord_sub_order（main,trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_execution_retention, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku, trd_shipping_upload, usr_address

### `trade.api.biz.BizExpressCompanyController`（1 个端点；零售）

端点：`GET /biz/express/companies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreMarkets` | 43 |  |  |
| 服务 | `ExpressPickupPort` → `Kuaidi100PickupGateway` | 323 | T8 |  |
| 服务 | `ExpressPickupPort` → `StubExpressPickupGateway` | 52 |  |  |
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 440 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |

可达交易域表（4 层内）：ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_order, ord_payment, ord_shipment, ord_sub_order, trd_shipping_upload

### `trade.api.biz.BizExpressController`（6 个端点；零售）

端点：`GET /biz/order/{subOrderNo}/express/quotes`；`POST /biz/order/{subOrderNo}/express`；`GET /biz/order/{subOrderNo}/express`；`POST /biz/order/{subOrderNo}/express/cancel`；`GET /biz/store/{storeNo}/freight-template`；`GET /biz/freight-template/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FreightPort` → `FreightPortImpl` | 174 | R2e | ful_freight_template（main） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2203 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `ExpressPickupService` → `ExpressPickupServiceImpl` | 525 | R3,R4,T1,T8 | ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, ord_after_sale, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_shipment, ord_status_log, ord_sub_order, prd_category, prd_goods, usr_address

### `trade.api.biz.BizManualServiceAdmissionController`（9 个端点；美业）

端点：`POST /biz/service-orders/counter-quotes`；`GET /biz/service-orders/counter-quotes/{operationNo}`；`GET /biz/service-orders/counter-quotes/{operationNo}/state`；`POST /biz/service-orders/counter-quotes/{operationNo}/acceptances`；`POST /biz/service-orders/counter-quotes/{operationNo}/orders`；`POST /biz/service-orders/manual-quotes`；`POST /biz/service-orders/{orderNo}/manual-receipts`；`GET /biz/service-orders/{orderNo}/manual-admission`；`GET /biz/service-orders/{orderNo}/manual-source`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ManualServiceAdmissionService` → `ManualServiceAdmissionServiceImpl` | 1203 | R2c,R3,R4,T0,T1,T4,T8 | ord_after_sale, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_item, ord_manual_service_admission, ord_manual_service_admission_action, ord_order, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：ord_after_sale, ord_cart_item, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_manual_service_admission, ord_manual_service_admission_action, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_service_execution, ord_service_execution_action, ord_service_execution_unit, ord_status_log, ord_sub_order, pmt_user_coupon, prd_sku, prd_stock_lock

### `trade.api.biz.BizOfflineReceiptController`（3 个端点；零售）

端点：`POST /biz/checkout/{operationNo}/offline-receipts`；`GET /biz/checkout/{operationNo}/offline-receipts/{paymentOperationNo}`；`POST /biz/checkout/{operationNo}/offline-receipts/lookup`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OfflineReceiptService` → `OfflineReceiptServiceImpl` | 450 | R2c,T1,T2,T8 | ord_checkout_confirmation, ord_checkout_operation, ord_checkout_payment_request, ord_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `trade.api.biz.BizOfflineRecordController`（6 个端点；零售）

端点：`POST /biz/payment/offline-records`；`GET /biz/payment/offline-records`；`GET /biz/payment/offline-records/summary`；`POST /biz/payment/offline-records/{recordNo}/correct`；`POST /biz/payment/offline-records/{recordNo}/void`；`POST /biz/payment/offline-records/{recordNo}/refund`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OfflineRecordService` → `OfflineRecordServiceImpl` | 636 | R3,T1,T2,T8 | ord_offline_record, ord_offline_record_event, ord_payment, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, ord_after_sale_item, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_collection, ord_sub_order, usr_address

### `trade.api.biz.BizOrderController`（13 个端点；零售）

端点：`GET /biz/order`；`GET /biz/order/worklist`；`GET /biz/order/{subOrderNo}`；`GET /biz/order/{subOrderNo}/full`；`GET /biz/order/{subOrderNo}/fulfillment-options`；`POST /biz/order/{subOrderNo}/fulfillment-change`；`GET /biz/order/{subOrderNo}/trace`；`GET /biz/order/{subOrderNo}/logistics-updates`；`POST /biz/order/{subOrderNo}/ship`；`POST /biz/order/{subOrderNo}/ship/precheck`；`POST /biz/order/{subOrderNo}/prepare`；`POST /biz/order/{subOrderNo}/delivered` … 共 13 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 440 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `FulfillmentChangeService` → `FulfillmentChangeServiceImpl` | 238 | R3,R4,R6,T1,T4,T8 | ord_after_sale, ord_channel_import, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_order, ord_shipment, ord_status_log, ord_sub_order（main,trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1678 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_order, ord_payment, ord_shipment, ord_status_log, ord_sub_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_checkout_confirmation, ord_checkout_line, ord_checkout_operation, ord_checkout_payment_request, ord_checkout_quote, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_order, ord_payment, ord_payment_resolution, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_shipment, ord_status_log, ord_sub_order, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

### `trade.api.biz.BizPricingConfigController`（9 个端点；零售）

端点：`POST /biz/pricing-configs/initialize`；`GET /biz/pricing-configs/{no}/draft`；`PUT /biz/pricing-configs/{no}/draft`；`POST /biz/pricing-configs/{no}/preview`；`POST /biz/pricing-configs/{no}/publish`；`POST /biz/pricing-configs/{no}/rollback`；`GET /biz/pricing-configs/{no}/revisions/{revisionNo}`；`POST /biz/pricing-configs/{no}/reset`；`POST /biz/pricing-configs/{no}/upgrade`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PricingAccessPolicy` | 99 |  |  |
| 服务 | `StorePricingConfigService` → `StorePricingConfigServiceImpl` | 86 |  |  |

可达交易域表（4 层内）：ord_pricing_template, ord_pricing_template_revision, ord_store_pricing_config, ord_store_pricing_revision

### `trade.api.biz.BizPricingManualAdjustmentController`（6 个端点；零售）

端点：`GET /biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}`；`PUT /biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}`；`POST /biz/pricing-manual-adjustments`；`GET /biz/pricing-manual-adjustments/{no}`；`POST /biz/pricing-manual-adjustments/{no}:approve`；`POST /biz/pricing-manual-adjustments/{no}:quote`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PricingManualAdjustmentService` → `PricingManualAdjustmentServiceImpl` | 408 | R2d,R2e,T8 | ord_manual_price_adjustment, ord_manual_price_policy（main,trade） |

可达交易域表（4 层内）：cmt_pickup_point, ord_manual_price_adjustment, ord_manual_price_policy, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_pricing_template_revision, ord_store_pricing_config, ord_store_pricing_revision

### `trade.api.biz.BizStoreOrderController`（4 个端点；零售）

端点：`POST /biz/store-orders`；`GET /biz/store-orders/{orderNo}`；`PUT /biz/store-orders/{orderNo}/invoice-data`；`POST /biz/store-orders/{orderNo}/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreOrderService` → `StoreOrderServiceImpl` | 607 | R2d,R3,T0,T1,T2,T4,T8 | ord_after_sale, ord_after_sale_item, ord_invoice_data_fill, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_sub_order（main,trade） |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_invoice_data_fill, ord_item, ord_offline_record, ord_offline_record_event, ord_order, ord_payment, ord_pos_activity_line, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_collection, ord_sub_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

