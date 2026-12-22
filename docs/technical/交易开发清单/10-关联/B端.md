# 交易开发清单 · B端

> 生成：`python3 backend/scripts/trade-dev-inventory.py`。方案编号见 [README](../README.md)。每个入口列：端点 → 直接依赖的服务/端口实现（行数、方案、该类直接读写的表与句柄）→ 4 层内可达的交易域表。

共 205 个 Controller、1077 个端点。

### `ai.neargo.commerce.starter.http.CommerceBuyerMallHttpController`（11 个端点；零售）

端点：`POST /biz/stores/{storeNo}/mall/quotes`；`POST /biz/stores/{storeNo}/mall/upgrade-quotes`；`POST /biz/stores/{storeNo}/mall/orders`；`GET /biz/stores/{storeNo}/mall/orders`；`GET /biz/stores/{storeNo}/mall/orders/{orderNo}`；`GET /biz/stores/{storeNo}/mall/orders/{orderNo}/payments`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/payments/refresh`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/cancel`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/payments`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/refund-previews`；`POST /biz/stores/{storeNo}/mall/orders/{orderNo}/refunds`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpDispatchPort` → `MallForwarder` | 99 |  |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 40 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `ai.neargo.commerce.starter.http.CommerceOfflineBuyerHttpController`（10 个端点；零售）

端点：`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/cash-refunds`；`POST /biz/stores/{storeNo}/mall/offline/quotes`；`POST /biz/stores/{storeNo}/mall/offline/upgrade-quotes`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/url`；`POST /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`；`GET /biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpDispatchPort` → `MallForwarder` | 99 |  |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 40 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `ai.neargo.commerce.starter.http.CommerceStorefrontHttpController`（1 个端点；零售）

端点：`GET /biz/stores/{storeNo}/mall/products`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MallHttpContextPort` → `ShopMallAuthority` | 225 | T8 |  |
| 服务 | `MallHttpDispatchPort` → `MallForwarder` | 99 |  |  |
| 服务 | `MallHttpEnvelopePort` → `ShopMallEnvelope` | 40 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `beauty.api.biz.BizAppointmentController`（9 个端点；美业）

端点：`POST /biz/x/beauty/appointments/previews`；`POST /biz/x/beauty/appointments`；`GET /biz/x/beauty/appointments`；`GET /biz/x/beauty/appointment`；`POST /biz/x/beauty/appointment/changes/previews`；`POST /biz/x/beauty/appointment/changes`；`POST /biz/x/beauty/appointment/cancellations`；`POST /biz/x/beauty/appointment/no-shows`；`POST /biz/x/beauty/appointment/work-orders`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizAvailabilityController`（1 个端点；美业）

端点：`POST /biz/x/beauty/availability/queries`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `beauty.api.biz.BizGuestRegistrationController`（2 个端点；美业）

端点：`POST /biz/x/beauty/guest-registrations`；`POST /biz/x/beauty/guest-registration/claims`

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

端点：`GET /biz/x/beauty/service`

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

### `beauty.api.biz.BizWorkOrderController`（10 个端点；美业）

端点：`POST /biz/x/beauty/work-orders`；`GET /biz/x/beauty/work-order`；`POST /biz/x/beauty/work-order/service-submissions`；`GET /biz/x/beauty/work-order/my-tasks`；`POST /biz/x/beauty/work-order/task-starts`；`POST /biz/x/beauty/work-order/task-pauses`；`POST /biz/x/beauty/work-order/step-completions`；`POST /biz/x/beauty/work-order/task-completions`；`POST /biz/x/beauty/work-order/closures`；`GET /biz/x/beauty/work-order/bill`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|

可达交易域表（4 层内）：—

### `commerce.api.biz.BizAccountOperationController`（4 个端点；零售）

端点：`GET /biz/x/commerce/account-operations`；`GET /biz/x/commerce/account-operations/{operationNo}/attempts`；`POST /biz/x/commerce/account-operations/{operationNo}:refresh`；`POST /biz/x/commerce/account-operations/{operationNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, fnb_identity_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizCatalogPreviewController`（1 个端点；零售）

端点：`POST /biz/x/commerce/catalog-scopes/{scopeNo}:preview`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `CatalogPublicationService` → `CatalogPublicationServiceImpl` | 126 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizCatalogScopeController`（4 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/catalog-scopes`；`GET /biz/x/commerce/stores/{storeNo}/catalog-scopes`；`GET /biz/x/commerce/catalog-scopes/{scopeNo}`；`PUT /biz/x/commerce/catalog-scopes/{scopeNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `CatalogScopeService` → `CatalogScopeServiceImpl` | 172 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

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
| 服务 | `ChannelAfterSaleService` → `ChannelAfterSaleServiceImpl` | 1158 | R3,T8 | cim_after_sale_link, ivc_invoice_application_revision, ord_channel_after_sale_line（invoice,main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation, ord_channel_after_sale_line

### `commerce.api.biz.BizChannelAuthorizationController`（3 个端点；零售）

端点：`POST /biz/x/commerce/accounts/{accountNo}:authorize`；`POST /biz/x/commerce/accounts/{accountNo}:revoke`；`GET /biz/x/commerce/accounts/{accountNo}/authorization-revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAuthorizationService` → `ChannelAuthorizationServiceImpl` | 1016 | R6,T8 | chn_account, cim_authorization_revision, cim_operation_attempt, cim_product_profile, cim_provider, fnb_identity_operation（main,trade） |

可达交易域表（4 层内）：chn_account, fnb_identity_operation

### `commerce.api.biz.BizChannelAvailabilityController`（2 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/store-publications`；`POST /biz/x/commerce/stores/{storeNo}/stock-publications`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelAvailabilityService` → `ChannelAvailabilityServiceImpl` | 1057 | R6,T8 | chn_resource_mapping, cim_availability_publication（trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizChannelConnectionController`（6 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/connections`；`GET /biz/x/commerce/stores/{storeNo}/connections`；`PUT /biz/x/commerce/connections/{connectionNo}`；`POST /biz/x/commerce/connections/{connectionNo}:verify`；`POST /biz/x/commerce/connections/{connectionNo}:set-status`；`GET /biz/x/commerce/connections/{connectionNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelConnectionService` → `ChannelConnectionServiceImpl` | 769 | R6,T8 | chn_account, cim_account, cim_authorization_revision, cim_connection_revision, cim_operation_attempt, cim_product_profile, cim_provider, cim_store_connection, fnb_identity_operation（main,trade） |

可达交易域表（4 层内）：chn_account, fnb_identity_operation

### `commerce.api.biz.BizChannelFulfillmentController`（2 个端点；零售）

端点：`GET /biz/x/commerce/orders/{channelOrderNo}/fulfillments`；`POST /biz/x/commerce/stores/{storeNo}/fulfillment-publications`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelFulfillmentService` → `ChannelFulfillmentServiceImpl` | 761 | T8 | cim_fulfillment_line_link, cim_fulfillment_link（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizChannelOperationController`（1 个端点；零售）

端点：`GET /biz/x/commerce/operations/{operationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, fnb_identity_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizChannelOrderController`（8 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/orders`；`GET /biz/x/commerce/orders/{channelOrderNo}`；`GET /biz/x/commerce/orders/{channelOrderNo}/revisions`；`GET /biz/x/commerce/orders/{channelOrderNo}/lines`；`POST /biz/x/commerce/orders/{channelOrderNo}:refresh`；`POST /biz/x/commerce/orders/{channelOrderNo}:recover-import`；`POST /biz/x/commerce/orders/{channelOrderNo}:accept`；`POST /biz/x/commerce/orders/{channelOrderNo}:reject`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOrderService` → `ChannelOrderServiceImpl` | 763 | T8 | cim_inbound_event, cim_order_line_link, cim_order_link, cim_order_revision（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizChannelRedemptionController`（4 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/redemption-previews`；`POST /biz/x/commerce/stores/{storeNo}/redemptions`；`GET /biz/x/commerce/redemptions/{redemptionNo}`；`POST /biz/x/commerce/redemptions/{redemptionNo}:reverse`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelRedemptionService` → `ChannelRedemptionServiceImpl` | 1392 | R6,T8 | chn_resource_mapping, cim_redemption_item, cim_redemption_link, cim_redemption_preview, cim_redemption_reversal（main,trade） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizChannelStatementController`（3 个端点；零售）

端点：`POST /biz/x/commerce/accounts/{accountNo}/statement-imports`；`GET /biz/x/commerce/accounts/{accountNo}/statements`；`GET /biz/x/commerce/stores/{storeNo}/statement-lines`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelReconciliationService` → `ChannelReconciliationServiceImpl` | 617 | T8 | cim_statement, cim_statement_line（main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizInboundEventController`（3 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/inbound-events`；`GET /biz/x/commerce/inbound-events/{eventNo}/receipts`；`POST /biz/x/commerce/inbound-events/{eventNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelInboundService` → `ChannelInboundServiceImpl` | 668 | T8 | cim_inbound_event, cim_inbound_receipt, cim_provider（main） |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizResourceMappingController`（4 个端点；零售）

端点：`POST /biz/x/commerce/resource-mappings`；`PUT /biz/x/commerce/resource-mappings/{mappingNo}`；`GET /biz/x/commerce/stores/{storeNo}/resource-mappings`；`GET /biz/x/commerce/resource-mappings/{mappingNo}/revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ResourceMappingService` → `ResourceMappingServiceImpl` | 270 | T8 |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizStoreOperationController`（4 个端点；零售）

端点：`GET /biz/x/commerce/stores/{storeNo}/operations`；`GET /biz/x/commerce/operations/{operationNo}/attempts`；`POST /biz/x/commerce/operations/{operationNo}:refresh`；`POST /biz/x/commerce/operations/{operationNo}:recover`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `ChannelOperationService` → `ChannelOperationServiceImpl` | 297 | R6,T8 | chn_resource_mapping, cim_operation_attempt, cim_sync_run, fnb_identity_operation（main,trade） |

可达交易域表（4 层内）：chn_resource_mapping, fnb_identity_operation

### `commerce.api.biz.BizSyncPolicyController`（2 个端点；零售）

端点：`GET /biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy`；`PUT /biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `SyncPolicyService` → `SyncPolicyServiceImpl` | 90 |  |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `commerce.api.biz.BizSyncRunController`（5 个端点；零售）

端点：`POST /biz/x/commerce/stores/{storeNo}/sync-runs`；`GET /biz/x/commerce/stores/{storeNo}/sync-runs`；`GET /biz/x/commerce/sync-runs/{runNo}`；`GET /biz/x/commerce/sync-runs/{runNo}/items`；`POST /biz/x/commerce/sync-runs/{runNo}:cancel-queued`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommerceRequestScope` | 53 |  |  |
| 服务 | `SyncRunService` → `SyncRunServiceImpl` | 227 | T8 |  |

可达交易域表（4 层内）：chn_account, chn_catalog_scope, fnb_identity_operation

### `food.api.biz.BizBottleCustodyController`（5 个端点；餐饮）

端点：`POST /biz/x/food/bottle-custody`；`POST /biz/x/food/bottle-custody/{custodyNo}/withdrawals`；`GET /biz/x/food/bottle-custody/{custodyNo}`；`GET /biz/x/food/bottle-custody`；`GET /biz/x/food/bottle-custody/{custodyNo}/movements`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BottleCustodyService` → `RemoteBottleCustodyService`（远程） | 127 |  |  |
| 服务 | `BottleCustodyService` → `BottleCustodyServiceImpl` | 471 | T8 | fnb_custody, fnb_custody_movement（industry） |

可达交易域表（4 层内）：fnb_custody, fnb_custody_movement, prd_goods, prd_sku, usr_address

### `food.api.biz.BizBundleController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/bundles`；`PUT /biz/x/food/bundles/{skuNo}/definition`；`GET /biz/x/food/stores/{storeNo}/bundles/{configNo}`；`GET /biz/x/food/stores/{storeNo}/bundles`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BundleService` → `RemoteBundleService`（远程） | 129 |  |  |
| 服务 | `BundleService` → `BundleServiceImpl` | 276 | F1,P1,T8 | fnb_action_log, fnb_bundle, prd_bundle_choice, prd_bundle_group（main,product,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, prd_bundle_choice, prd_bundle_group, prd_goods, prd_sku

### `food.api.biz.BizBusinessCloseController`（9 个端点；餐饮）

端点：`POST /biz/x/food/business-days/{date}:open`；`GET /biz/x/food/reports/business-day`；`POST /biz/x/food/closes:preview`；`GET /biz/x/food/closes/{closeNo}`；`POST /biz/x/food/closes:sign`；`POST /biz/x/food/closes:adjust`；`GET /biz/x/food/closes/{closeNo}/exceptions`；`POST /biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:propose-carry`；`POST /biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:approve-carry`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessCloseService` → `RemoteBusinessCloseService`（远程） | 80 |  |  |
| 服务 | `BusinessCloseService` → `BusinessCloseServiceImpl` | 1448 | F4,F5,T1,T8 | fnb_close_adjustment, fnb_close_balance, fnb_close_exception, fnb_close_run, fnb_core_order_binding, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_line, fnb_return, fnb_settlement, fnb_settlement_item, ind_config_revision, ind_store_policy, ord_business_day（industry,main,trade） |

可达交易域表（4 层内）：fnb_close_adjustment, fnb_close_balance, fnb_close_exception, fnb_close_run, fnb_core_order_binding, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_line, fnb_return, fnb_settlement, fnb_settlement_item, ind_config_revision, ind_store_policy, ord_business_day

### `food.api.biz.BizBusinessOperationsController`（43 个端点；餐饮）

端点：`POST /biz/x/food/business-operations/serviceForm/registerOrganization`；`POST /biz/x/food/business-operations/serviceForm/book`；`POST /biz/x/food/business-operations/serviceForm/get`；`POST /biz/x/food/business-operations/serviceForm/revise`；`POST /biz/x/food/business-operations/serviceForm/enter`；`POST /biz/x/food/business-operations/serviceForm/leave`；`POST /biz/x/food/business-operations/serviceForm/cancel`；`POST /biz/x/food/business-operations/serviceForm/noShow`；`POST /biz/x/food/business-operations/serviceForm/bindBatch`；`POST /biz/x/food/business-operations/serviceForm/attendees`；`POST /biz/x/food/business-operations/serviceForm/admit`；`POST /biz/x/food/business-operations/serviceForm/exit` … 共 43 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessOperationsService` → `RemoteBusinessOperationsService`（远程） | 158 |  |  |
| 服务 | `BusinessOperationsService` → `BusinessOperationsServiceImpl` | 501 | T8 |  |
| 服务 | `CheckCollaborationService` → `RemoteCheckCollaborationService`（远程） | 147 |  |  |
| 服务 | `CheckCollaborationService` → `CheckCollaborationServiceImpl` | 743 | F2,F4,T8 | fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item（trade） |
| 服务 | `FoodFeeSourceService` → `RemoteFoodFeeSourceService`（远程） | 62 |  |  |
| 服务 | `FoodFeeSourceService` → `FoodFeeSourceServiceImpl` | 309 | T8 |  |
| 服务 | `QueueNotificationService` → `RemoteQueueNotificationService`（远程） | 57 |  |  |
| 服务 | `QueueNotificationService` → `QueueNotificationServiceImpl` | 150 |  |  |
| 服务 | `ReservationPreorderService` → `RemoteReservationPreorderService`（远程） | 133 |  |  |
| 服务 | `ReservationPreorderService` → `ReservationPreorderServiceImpl` | 335 | T8 |  |
| 服务 | `ServiceFormService` → `RemoteServiceFormService`（远程） | 208 | T8 |  |
| 服务 | `ServiceFormService` → `ServiceFormServiceImpl` | 884 | T8 |  |
| 服务 | `ServiceSlotService` → `RemoteServiceSlotService`（远程） | 99 |  |  |
| 服务 | `ServiceSlotService` → `ServiceSlotServiceImpl` | 573 | T8 |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, fnb_queue_ticket, fnb_reservation, fnb_reservation_table, fnb_return, fnb_return_item, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy

### `food.api.biz.BizBusinessReturnApprovalController`（3 个端点；餐饮）

端点：`POST /biz/x/food/business-returns/{returnNo}:approve`；`GET /biz/x/food/business-returns/{returnNo}/approval`；`POST /biz/x/food/business-returns/{returnNo}:link-replacement`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessReturnApprovalService` → `RemoteBusinessReturnApprovalService`（远程） | 46 |  |  |
| 服务 | `BusinessReturnApprovalService` → `BusinessReturnApprovalServiceImpl` | 544 | F2,T8 | fnb_check_cart, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_return_amendment（trade） |

可达交易域表（4 层内）：fnb_check_cart, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_return_amendment, fnb_return_item

### `food.api.biz.BizBusinessReturnController`（5 个端点；餐饮）

端点：`POST /biz/x/food/batches/{batchNo}/business-returns`；`GET /biz/x/food/business-returns/{returnNo}`；`POST /biz/x/food/business-returns/{returnNo}:cancel`；`POST /biz/x/food/return/list`；`POST /biz/x/food/return/reject`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessReturnService` → `RemoteBusinessReturnService`（远程） | 58 |  |  |
| 服务 | `BusinessReturnService` → `BusinessReturnServiceImpl` | 1109 | F4,F5,T8 | fnb_action_log, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item

### `food.api.biz.BizBusinessShareController`（4 个端点；餐饮）

端点：`POST /biz/x/food/checks/{checkNo}/business-share-plans`；`GET /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}`；`POST /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:confirm`；`POST /biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `BusinessShareService` → `RemoteBusinessShareService`（远程） | 51 |  |  |
| 服务 | `BusinessShareService` → `BusinessShareServiceImpl` | 920 | F2,F4,F5,T8 | fnb_business_share_plan, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item（trade） |

可达交易域表（4 层内）：fnb_business_share_plan, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item

### `food.api.biz.BizCartController`（8 个端点；餐饮）

端点：`POST /biz/x/food/cart/get`；`POST /biz/x/food/cart/create`；`POST /biz/x/food/cart/replace-line`；`POST /biz/x/food/cart/archive-line`；`POST /biz/x/food/cart/archive`；`POST /biz/x/food/stores/{storeNo}/carts`；`PUT /biz/x/food/carts/{cartNo}/lines/{sourceLineRef}`；`POST /biz/x/food/carts/{cartNo}:archive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckCartService` → `RemoteCheckCartService`（远程） | 144 |  |  |
| 服务 | `CheckCartService` → `CheckCartServiceImpl` | 1301 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_guest_session, fnb_order_batch, fnb_order_line, fnb_return, fnb_seat, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_order_line, fnb_return, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizCatalogController`（1 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/catalog`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CatalogService` → `RemoteCatalogService`（远程） | 56 |  |  |
| 服务 | `CatalogService` → `CatalogServiceImpl` | 837 | F1,F2,T8 | fnb_check_cart, fnb_core_order_binding, fnb_guest_session, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_service_calendar（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_check_cart, fnb_core_order_binding, fnb_dish, fnb_dish_option_group, fnb_guest_session, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_sales_restriction, fnb_service_calendar, fnb_sku_station, fnb_station, ind_config_revision, ind_store_policy, prd_bundle_choice, prd_bundle_group, prd_catalog_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value, prd_store_sku

### `food.api.biz.BizCheckActionController`（1 个端点；餐饮）

端点：`POST /biz/x/food/check/action/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 81 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1562 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement, fnb_settlement_item（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizCheckController`（13 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/checks`；`GET /biz/x/food/checks/{checkNo}`；`GET /biz/x/food/checks/{checkNo}/lines`；`POST /biz/x/food/stores/{storeNo}/checks`；`POST /biz/x/food/checks/{checkNo}:clear`；`POST /biz/x/food/checks/{checkNo}:transfer`；`POST /biz/x/food/check/list`；`POST /biz/x/food/check/get`；`POST /biz/x/food/check/line/list`；`POST /biz/x/food/check/open`；`POST /biz/x/food/check/clear`；`POST /biz/x/food/check/transfer` … 共 13 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 81 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1562 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement, fnb_settlement_item（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizCheckPrintController`（1 个端点；餐饮）

端点：`POST /biz/x/food/check/print`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |

可达交易域表（4 层内）：—

### `food.api.biz.BizCheckSeatController`（2 个端点；餐饮）

端点：`PUT /biz/x/food/checks/{checkNo}/seats`；`POST /biz/x/food/check/seat/update`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 81 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1562 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement, fnb_settlement_item（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizCheckStreamController`（1 个端点；餐饮）

端点：`POST /biz/x/food/check/stream`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `FoodTableStreamTransport` → `FoodTableStreamTransportImpl` | 163 |  |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_guest_session, fnb_order_batch, fnb_order_line, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_store_policy

### `food.api.biz.BizConfigRevisionController`（8 个端点；餐饮）

端点：`POST /biz/x/food/config-revisions/{revisionNo}:republish`；`POST /biz/x/food/recipes/{recipeNo}:publish`；`POST /biz/x/food/stores/{storeNo}/bundles/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/menus/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/stations/{configNo}:publish`；`POST /biz/x/food/stores/{storeNo}/option-groups/{configNo}:publish`；`POST /biz/x/food/modifiers/{modifierNo}:publish`；`GET /biz/x/food/config-revisions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ConfigRevisionService` → `RemoteConfigRevisionService`（远程） | 191 |  |  |
| 服务 | `ConfigRevisionService` → `ConfigRevisionServiceImpl` | 1045 | F1,T8 | fnb_action_log, fnb_menu_channel_binding, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, ind_config_revision（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_dish, fnb_dish_option_group, fnb_menu, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_schedule, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_sku_station, fnb_station, ind_config_revision, ind_store_policy, prd_bundle_choice, prd_bundle_group, prd_goods, prd_sku, prd_spec_dim, prd_spec_value

### `food.api.biz.BizCourseController`（4 个端点；餐饮）

端点：`POST /biz/x/food/checks/{checkNo}/courses`；`GET /biz/x/food/checks/{checkNo}/courses`；`POST /biz/x/food/courses/{courseNo}:act`；`POST /biz/x/food/courses/{courseNo}:fire`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1876 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningBatchQueryController`（2 个端点；餐饮）

端点：`POST /biz/x/food/batch/list`；`GET /biz/x/food/stores/{storeNo}/batches`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningBatchQueryService` → `RemoteDiningBatchQueryService`（远程） | 44 |  |  |
| 服务 | `DiningBatchQueryService` → `DiningBatchQueryServiceImpl` | 83 | F2,F4 | fnb_check, fnb_check_batch_membership, fnb_check_line_membership, fnb_core_order_binding, fnb_order_batch, fnb_order_line（trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_line_membership, fnb_core_order_binding, fnb_order_batch, fnb_order_line

### `food.api.biz.BizDiningDeliveryController`（2 个端点；餐饮）

端点：`POST /biz/x/food/cart-delivery/get`；`POST /biz/x/food/cart-delivery/save`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningDeliveryService` → `RemoteDiningDeliveryService`（远程） | 131 |  |  |
| 服务 | `DiningDeliveryService` → `DiningDeliveryServiceImpl` | 334 | F2,T8 | fnb_cart_delivery, fnb_check_cart, fnb_core_order_binding, fnb_order_batch（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_cart_delivery, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_line, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizDiningHandoverController`（5 个端点；餐饮）

端点：`POST /biz/x/food/batch/handover`；`POST /biz/x/food/batches/{batchNo}:handover`；`POST /biz/x/food/batch/confirm-packing`；`POST /biz/x/food/batch/custody-receipt/list`；`GET /biz/x/food/batches/{batchNo}/custody-receipts`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1876 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningIdentityController`（6 个端点；餐饮）

端点：`POST /biz/x/food/dining-device/register`；`POST /biz/x/food/dining-device/get`；`POST /biz/x/food/dining-device/revoke`；`POST /biz/x/food/party/create`；`POST /biz/x/food/party/get`；`POST /biz/x/food/party/revoke`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningIdentityService` → `RemoteDiningIdentityService`（远程） | 232 | T8 |  |
| 服务 | `DiningIdentityService` → `DiningIdentityServiceImpl` | 684 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_order_batch, fnb_order_line, fnb_return, fnb_service_form, fnb_settlement_item（main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_order_batch, fnb_order_line, fnb_return, fnb_service_form, fnb_settlement_item

### `food.api.biz.BizDiningPickupVerificationController`（2 个端点；餐饮）

端点：`POST /biz/x/food/batch/pickup-verification/get`；`POST /biz/x/food/batch/verify-pickup`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningPickupVerificationService` → `RemoteDiningPickupVerificationService`（远程） | 45 |  |  |
| 服务 | `DiningPickupVerificationService` → `DiningPickupVerificationServiceImpl` | 315 | F4,T8 | fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line（trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizDiningPricingController`（3 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/quotes`；`GET /biz/x/food/quotes/{quoteNo}`；`POST /biz/x/food/quotes/{quoteNo}:confirm`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningPricingService` → `RemoteDiningPricingService`（远程） | 69 |  |  |
| 服务 | `DiningPricingService` → `DiningPricingServiceImpl` | 102 |  |  |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_line, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizDiningReturnController`（1 个端点；餐饮）

端点：`GET /biz/x/food/returns/{returnNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningReturnService` → `RemoteDiningReturnService`（远程） | 62 |  |  |
| 服务 | `DiningReturnService` → `DiningReturnServiceImpl` | 878 | F4,F5,T8 | fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_line, fnb_return, fnb_return_item, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizDishController`（3 个端点；餐饮）

端点：`PUT /biz/x/food/stores/{storeNo}/dishes/{goodsNo}`；`GET /biz/x/food/stores/{storeNo}/dishes`；`GET /biz/x/food/stores/{storeNo}/dishes/{goodsNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DishService` → `RemoteDishService`（远程） | 80 |  |  |
| 服务 | `DishService` → `DishServiceImpl` | 353 | F1,T8 | fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_option_group, fnb_option_group_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_option_group, fnb_option_group_item, prd_goods, prd_sku

### `food.api.biz.BizFoodKdsController`（5 个端点；餐饮）

端点：`POST /biz/x/food/devices`；`GET /biz/x/food/devices`；`POST /biz/x/food/devices/{deviceNo}:status`；`PUT /biz/x/food/devices/{deviceNo}/stations`；`GET /biz/x/food/kitchen-stream`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `FoodKdsStreamTransport` → `FoodKdsStreamTransportImpl` | 157 |  |  |
| 服务 | `FoodKdsService` → `RemoteFoodKdsService`（远程） | 101 |  |  |
| 服务 | `FoodKdsService` → `FoodKdsServiceImpl` | 252 |  |  |

可达交易域表（4 层内）：—

### `food.api.biz.BizFoodNoticeController`（4 个端点；餐饮）

端点：`POST /biz/x/food/notice-rule/get`；`POST /biz/x/food/notice-rule/save`；`POST /biz/x/food/notice/claim`；`POST /biz/x/food/notice/acknowledge`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |

可达交易域表（4 层内）：—

### `food.api.biz.BizKitchenReturnController`（2 个端点；餐饮）

端点：`GET /biz/x/food/returns/{returnNo}/kitchen`；`POST /biz/x/food/returns/{returnNo}/kitchen`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenReturnService` → `RemoteKitchenReturnService`（远程） | 40 |  |  |
| 服务 | `KitchenReturnService` → `KitchenReturnServiceImpl` | 480 | F4,F5,T8 | fnb_action_log, fnb_core_line_allocation, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizKitchenTaskController`（11 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/kitchen/tasks`；`POST /biz/x/food/tasks/{taskNo}:start`；`POST /biz/x/food/tasks/{taskNo}:ready`；`POST /biz/x/food/tasks/{taskNo}:serve`；`POST /biz/x/food/tasks/{taskNo}:hold`；`POST /biz/x/food/tasks/{taskNo}:fire`；`POST /biz/x/food/tasks/{taskNo}:urge`；`POST /biz/x/food/tasks/{taskNo}:void`；`POST /biz/x/food/tasks/{taskNo}:loss`；`POST /biz/x/food/tasks/{taskNo}:remake`；`GET /biz/x/food/tasks/{taskNo}/events`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `KitchenTaskService` → `RemoteKitchenTaskService`（远程） | 83 |  |  |
| 服务 | `KitchenTaskService` → `KitchenTaskServiceImpl` | 1876 | F2,F4,F5,T8 | fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_service_form, fnb_settlement_item, ind_config_revision

### `food.api.biz.BizMenuChannelBindingController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/menu-channel-bindings`；`GET /biz/x/food/stores/{storeNo}/menu-channel-bindings`；`GET /biz/x/food/menu-channel-bindings/{bindingNo}`；`PUT /biz/x/food/menu-channel-bindings/{bindingNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `MenuChannelBindingService` → `RemoteMenuChannelBindingService`（远程） | 78 |  |  |
| 服务 | `MenuChannelBindingService` → `MenuChannelBindingServiceImpl` | 190 | F1 | fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_store（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_store

### `food.api.biz.BizMenuController`（6 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/menus`；`PUT /biz/x/food/menus/{menuNo}`；`PUT /biz/x/food/menus/{menuNo}/definition`；`POST /biz/x/food/menus/{menuNo}:disable`；`GET /biz/x/food/stores/{storeNo}/menus/{configNo}`；`GET /biz/x/food/stores/{storeNo}/menus`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `MenuService` → `RemoteMenuService`（远程） | 235 | T8 |  |
| 服务 | `MenuService` → `MenuServiceImpl` | 591 | F1,T8 | fnb_action_log, fnb_menu, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_schedule, fnb_menu_store, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_menu, fnb_menu_category, fnb_menu_channel_binding, fnb_menu_context, fnb_menu_exception, fnb_menu_item, fnb_menu_item_option_group, fnb_menu_item_sku, fnb_menu_schedule, fnb_menu_store, fnb_option_group, fnb_recipe, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizModifierController`（3 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/modifiers`；`PUT /biz/x/food/modifiers/{modifierNo}`；`GET /biz/x/food/stores/{storeNo}/modifiers`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ModifierService` → `RemoteModifierService`（远程） | 111 |  |  |
| 服务 | `ModifierService` → `ModifierServiceImpl` | 297 | F1,T8 | fnb_action_log, fnb_modifier, fnb_modifier_component（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_modifier, fnb_modifier_component, prd_goods, prd_sku

### `food.api.biz.BizOptionGroupController`（4 个端点；餐饮）

端点：`PUT /biz/x/food/option-groups/{groupNo}/items`；`POST /biz/x/food/stores/{storeNo}/option-groups`；`GET /biz/x/food/stores/{storeNo}/option-groups`；`GET /biz/x/food/stores/{storeNo}/option-groups/{configNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `OptionGroupService` → `RemoteOptionGroupService`（远程） | 106 |  |  |
| 服务 | `OptionGroupService` → `OptionGroupServiceImpl` | 383 | F1,T8 | fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_modifier, fnb_option_group, fnb_option_group_item（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_dish, fnb_dish_option_group, fnb_modifier, fnb_option_group, fnb_option_group_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value

### `food.api.biz.BizOrderBatchController`（5 个端点；餐饮）

端点：`POST /biz/x/food/batch/place`；`POST /biz/x/food/stores/{storeNo}/batches`；`POST /biz/x/food/batch/cancel`；`POST /biz/x/food/batch/get`；`GET /biz/x/food/batches/{batchNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningOrderService` → `RemoteDiningOrderService`（远程） | 96 |  |  |
| 服务 | `DiningOrderService` → `DiningOrderServiceImpl` | 2048 | F2,F3,F4,F5,T8 | fnb_action_log, fnb_check_cart, fnb_core_line_allocation, fnb_core_order_binding, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, fnb_return, fnb_settlement, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_cart_delivery, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_line_allocation, fnb_core_order_binding, fnb_course, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_order_modifier, fnb_return, fnb_return_item, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizProductionConsumptionController`（6 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/production-consumptions`；`GET /biz/x/food/stores/{storeNo}/production-pending`；`POST /biz/x/food/production-events/{eventNo}:consume`；`POST /biz/x/food/production-tasks/{taskNo}:adjust`；`POST /biz/x/food/production-events/{eventNo}:reverse`；`GET /biz/x/food/production-events/{eventNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ProductionConsumptionService` → `RemoteProductionConsumptionService`（远程） | 97 |  |  |
| 服务 | `ProductionConsumptionService` → `ProductionConsumptionServiceImpl` | 1336 | F4,T8 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_production_consumption, fnb_production_consumption_line, ind_config_revision（industry,main,trade） |

可达交易域表（4 层内）：fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_production_consumption, fnb_production_consumption_line, ind_config_revision

### `food.api.biz.BizQueueController`（9 个端点；餐饮）

端点：`POST /biz/x/food/queue-tickets`；`GET /biz/x/food/queue-tickets`；`GET /biz/x/food/queue-tickets/{ticketNo}`；`POST /biz/x/food/queue-tickets:call-next`；`POST /biz/x/food/queue-tickets/{ticketNo}:call`；`POST /biz/x/food/queue-tickets/{ticketNo}:cancel`；`POST /biz/x/food/queue-tickets/{ticketNo}:no-show`；`POST /biz/x/food/queue-tickets/{ticketNo}:seat`；`POST /biz/x/food/queue-tickets/{ticketNo}:recover-seating`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `QueueService` → `RemoteQueueService`（远程） | 66 |  |  |
| 服务 | `QueueService` → `QueueServiceImpl` | 692 | T8 | fnb_action_log, fnb_queue_ticket, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_queue_ticket, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizRecipeController`（4 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/recipes`；`PUT /biz/x/food/recipes/{recipeNo}/definition`；`GET /biz/x/food/recipes/{recipeNo}`；`GET /biz/x/food/stores/{storeNo}/recipes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `RecipeService` → `RemoteRecipeService`（远程） | 168 |  |  |
| 服务 | `RecipeService` → `RecipeServiceImpl` | 579 | F1,T8 | fnb_action_log, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line（main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_option_group, fnb_option_group_item, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, prd_goods, prd_sku

### `food.api.biz.BizReservationController`（7 个端点；餐饮）

端点：`GET /biz/x/food/stores/{storeNo}/reservations`；`GET /biz/x/food/reservations/{reservationNo}`；`POST /biz/x/food/stores/{storeNo}/reservations`；`POST /biz/x/food/reservations/{reservationNo}:change`；`POST /biz/x/food/reservations/{reservationNo}:cancel`；`POST /biz/x/food/reservations/{reservationNo}:no-show`；`POST /biz/x/food/reservations/{reservationNo}:arrive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ReservationService` → `RemoteReservationService`（远程） | 62 |  |  |
| 服务 | `ReservationService` → `ReservationServiceImpl` | 839 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table_occupancy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizSalesRestrictionController`（2 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/sales-restrictions`；`GET /biz/x/food/stores/{storeNo}/sales-restrictions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `SalesRestrictionService` → `RemoteSalesRestrictionService`（远程） | 114 |  |  |
| 服务 | `SalesRestrictionService` → `SalesRestrictionServiceImpl` | 273 | F1,T8 | fnb_action_log, fnb_sales_restriction, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_sales_restriction, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizServiceCalendarController`（1 个端点；餐饮）

端点：`PUT /biz/x/food/stores/{storeNo}/calendar/{localDate}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StoreOperationService` → `RemoteStoreOperationService`（远程） | 70 |  |  |
| 服务 | `StoreOperationService` → `StoreOperationServiceImpl` | 300 | T8 | fnb_action_log, fnb_service_calendar, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_service_calendar, ind_store_policy

### `food.api.biz.BizServiceEntitlementController`（6 个端点；餐饮）

端点：`POST /biz/x/food/service-entitlements/grant`；`POST /biz/x/food/service-entitlements/consume`；`POST /biz/x/food/service-entitlements/extend`；`POST /biz/x/food/service-entitlements/banquet-plan`；`POST /biz/x/food/service-entitlements/confirm-attendance`；`POST /biz/x/food/service-entitlements/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `ServiceEntitlementService` → `RemoteServiceEntitlementService`（远程） | 179 |  |  |
| 服务 | `ServiceEntitlementService` → `ServiceEntitlementServiceImpl` | 930 | T8 |  |

可达交易域表（4 层内）：fnb_action_log, fnb_bundle, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_dining_device, fnb_dish, fnb_dish_option_group, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_channel_binding, fnb_menu_store, fnb_modifier, fnb_modifier_component, fnb_option_group, fnb_option_group_item, fnb_order_batch, fnb_order_line, fnb_recipe, fnb_recipe_adjustment, fnb_recipe_line, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement_item, fnb_sku_station, fnb_station, fnb_table, fnb_table_area, fnb_table_occupancy, ind_config_revision, ind_store_policy, prd_bundle_choice, prd_bundle_group, prd_catalog_item, prd_goods, prd_sku, prd_spec_dim, prd_spec_value, prd_store_sku

### `food.api.biz.BizSettlementController`（2 个端点；餐饮）

端点：`GET /biz/x/food/settlements/{settlementNo}`；`POST /biz/x/food/checks/checkout`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningCheckoutService` → `RemoteDiningCheckoutService`（远程） | 74 |  |  |
| 服务 | `DiningCheckoutService` → `DiningCheckoutServiceImpl` | 976 | F5,T2,T8 | fnb_charge_intent, fnb_core_order_binding, fnb_order_batch, fnb_return, fnb_settlement, fnb_settlement_item（trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_charge_intent, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_cart_item, fnb_check_line_membership, fnb_core_order_binding, fnb_dining_device, fnb_guest_session, fnb_identity_authorization, fnb_identity_operation, fnb_menu, fnb_menu_store, fnb_order_batch, fnb_order_component, fnb_order_line, fnb_return, fnb_return_item, fnb_sales_quota_claim, fnb_sales_restriction, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, ind_store_policy

### `food.api.biz.BizStationController`（6 个端点；餐饮）

端点：`POST /biz/x/food/stores/{storeNo}/stations`；`PUT /biz/x/food/stores/{storeNo}/stations/{configNo}`；`GET /biz/x/food/stores/{storeNo}/stations/{configNo}`；`GET /biz/x/food/stores/{storeNo}/stations`；`PUT /biz/x/food/stores/{storeNo}/sku-routes/{skuNo}`；`GET /biz/x/food/stores/{storeNo}/sku-routes/{skuNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StationService` → `RemoteStationService`（远程） | 98 |  |  |
| 服务 | `StationService` → `StationServiceImpl` | 245 | F1,T8 | fnb_action_log, fnb_sku_station, fnb_station, ind_store_policy（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_sku_station, fnb_station, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizStoreOperationPolicyController`（3 个端点；餐饮）

端点：`POST /biz/x/food/store-policy/get`；`GET /biz/x/food/stores/{storeNo}/policy`；`POST /biz/x/food/store-policy/create`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `StoreOperationService` → `RemoteStoreOperationService`（远程） | 70 |  |  |
| 服务 | `StoreOperationService` → `StoreOperationServiceImpl` | 300 | T8 | fnb_action_log, fnb_service_calendar, ind_store_policy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_service_calendar, ind_store_policy

### `food.api.biz.BizTableAreaController`（5 个端点；餐饮）

端点：`POST /biz/x/food/table-area/list`；`POST /biz/x/food/table-area/create`；`POST /biz/x/food/table-area/update`；`POST /biz/x/food/table-area/set-status`；`GET /biz/x/food/stores/{storeNo}/table-areas`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `TableService` → `RemoteTableService`（远程） | 100 |  |  |
| 服务 | `TableService` → `TableServiceImpl` | 499 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizTableController`（8 个端点；餐饮）

端点：`POST /biz/x/food/table/list`；`POST /biz/x/food/table/get`；`POST /biz/x/food/table/create`；`POST /biz/x/food/table/update`；`POST /biz/x/food/table/set-status`；`POST /biz/x/food/table/archive`；`GET /biz/x/food/stores/{storeNo}/tables`；`POST /biz/x/food/stores/{storeNo}/tables`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `TableService` → `RemoteTableService`（远程） | 100 |  |  |
| 服务 | `TableService` → `TableServiceImpl` | 499 | T8 | fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy（industry,main） |

可达交易域表（4 层内）：fnb_action_log, fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area, fnb_table_occupancy

### `food.api.biz.BizTableOperationController`（1 个端点；餐饮）

端点：`POST /biz/x/food/table-operation/get`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 81 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1562 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement, fnb_settlement_item（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizTableSharingController`（1 个端点；餐饮）

端点：`POST /biz/x/food/table/share`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `CheckService` → `RemoteCheckService`（远程） | 81 |  |  |
| 服务 | `CheckService` → `CheckServiceImpl` | 1562 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_form, fnb_settlement, fnb_settlement_item（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_order_batch, fnb_order_line, fnb_reservation, fnb_reservation_table, fnb_return, fnb_seat, fnb_service_calendar, fnb_service_form, fnb_settlement, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_operation, ind_store_policy, prd_goods, prd_sku

### `food.api.biz.BizTableTokenController`（5 个端点；餐饮）

端点：`POST /biz/x/food/table-token/rotate`；`POST /biz/x/food/table-token/revoke`；`POST /biz/x/food/session/authorize`；`POST /biz/x/food/session/waiting/list`；`POST /biz/x/food/session/reject`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningSessionService` → `RemoteDiningSessionService`（远程） | 92 |  |  |
| 服务 | `DiningSessionService` → `DiningSessionServiceImpl` | 599 | F2,F4,F5,T8 | fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_guest_session, fnb_order_batch, fnb_order_line, fnb_return, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_token（industry,main,trade） |

可达交易域表（4 层内）：fnb_action_log, fnb_check, fnb_check_batch_membership, fnb_check_cart, fnb_check_line_membership, fnb_guest_session, fnb_order_batch, fnb_order_line, fnb_return, fnb_service_form, fnb_settlement_item, fnb_table, fnb_table_area, fnb_table_occupancy, fnb_table_token

### `food.api.biz.BizTenderController`（1 个端点；餐饮）

端点：`GET /biz/x/food/checks/{checkNo}/tender`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `FoodBizStoreScope` | 37 |  |  |
| 服务 | `FoodRequestScopeValidator` | 15 |  |  |
| 服务 | `DiningTenderService` → `RemoteDiningTenderService`（远程） | 40 |  |  |
| 服务 | `DiningTenderService` → `DiningTenderServiceImpl` | 125 |  | fnb_core_order_binding, fnb_order_batch（trade） |

可达交易域表（4 层内）：fnb_core_order_binding, fnb_order_batch

### `fulfillment.api.biz.BizCarrierController`（1 个端点；零售）

端点：`GET /biz/fulfillment/carriers`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LogisticsService` → `LogisticsServiceImpl` | 641 | R2e,T8 | ful_freight_template, lgs_carrier, lgs_waybill, lgs_waybill_node（main） |

可达交易域表（4 层内）：ful_freight_template, ord_item, ord_status_log, ord_store_order

### `inventory.api.biz.BizLocationController`（3 个端点；零售）

端点：`GET /biz/inventory/locations`；`POST /biz/inventory/locations`；`PUT /biz/inventory/locations/{id}/source`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryGateway` | 122 |  |  |

可达交易域表（4 层内）：—

### `inventory.api.biz.BizStockController`（11 个端点；零售）

端点：`GET /biz/inventory/summary`；`GET /biz/inventory/balances`；`GET /biz/inventory/cross-store`；`GET /biz/inventory/pickable`；`GET /biz/inventory/items/by-barcode`；`GET /biz/inventory/item-by-sku`；`GET /biz/inventory/items/{itemId}`；`GET /biz/inventory/ledger`；`POST /biz/inventory/adjust`；`POST /biz/inventory/safety-stock/update`；`PUT /biz/inventory/safety-stock`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryGateway` | 122 |  |  |

可达交易域表（4 层内）：—

### `inventory.api.biz.BizStockReportController`（4 个端点；零售）

端点：`GET /biz/inventory/documents`；`GET /biz/inventory/report/monthly`；`GET /biz/inventory/report/ranking`；`GET /biz/inventory/export`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryGateway` | 122 |  |  |

可达交易域表（4 层内）：—

### `inventory.api.biz.BizSupplierController`（4 个端点；零售）

端点：`GET /biz/inventory/suppliers`；`POST /biz/inventory/suppliers`；`PUT /biz/inventory/suppliers/{no}`；`POST /biz/inventory/suppliers/{no}/active`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryGateway` | 122 |  |  |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceApplicationController`（9 个端点；零售）

端点：`POST /biz/invoice-applications`；`GET /biz/invoice-applications`；`GET /biz/invoice-applications/{applicationNo}`；`GET /biz/invoice-applications/{applicationNo}/revisions`；`GET /biz/invoice-applications/{applicationNo}/events`；`POST /biz/invoice-applications/{applicationNo}/revisions`；`POST /biz/invoice-applications/{applicationNo}/rejections`；`POST /biz/invoice-applications/{applicationNo}/cancellations`；`POST /biz/invoice-applications/{applicationNo}/issuances`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceApplicationService` → `InvoiceApplicationServiceImpl` | 387 | T8 | ivc_invoice_application, ivc_invoice_application_revision（invoice） |
| 服务 | `InvoiceService` → `InvoiceServiceImpl` | 818 | T8 | ivc_allowance, ivc_buyer_preference, ivc_invoice, ivc_invoice_line, ivc_number_range, ivc_regime_profile, ivc_transmission（invoice） |
| 服务 | `InvoiceTransmissionService` → `InvoiceTransmissionServiceImpl` | 591 | T8 | ivc_allowance, ivc_invoice, ivc_regime_profile, ivc_transmission（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceChannelController`（7 个端点；零售）

端点：`POST /biz/invoice-channel-accounts`；`POST /biz/invoice-channel-accounts/{accountNo}/credentials`；`POST /biz/invoice-channel-accounts/{accountNo}/verification`；`POST /biz/invoice-channel-routes/activations`；`GET /biz/invoice-channel-routes/activations/check`；`GET /biz/invoice-channel-accounts`；`GET /biz/invoice-channel-routes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceChannelRequestService` → `InvoiceChannelRequestServiceImpl` | 320 | T8 |  |
| 服务 | `InvoiceChannelService` → `InvoiceChannelServiceImpl` | 528 | T8 | ivc_regime_profile（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceChannelRequestController`（3 个端点；零售）

端点：`POST /biz/invoice-channel-requests`；`GET /biz/invoice-channel-requests`；`POST /biz/invoice-channel-requests/{requestNo}/cancellation`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceChannelRequestService` → `InvoiceChannelRequestServiceImpl` | 320 | T8 |  |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceController`（14 个端点；零售）

端点：`POST /biz/invoices`；`POST /biz/invoices/buyer-preferences/update`；`PUT /biz/invoices/buyer-preferences`；`GET /biz/invoices`；`GET /biz/invoices/upload-backlog`；`GET /biz/invoices/{invoiceNo}`；`GET /biz/invoices/{invoiceNo}/print-facts`；`POST /biz/invoices/{invoiceNo}/void`；`POST /biz/invoices/{invoiceNo}/revocation`；`POST /biz/invoices/{invoiceNo}/reissue`；`POST /biz/invoices/{invoiceNo}/allowances`；`POST /biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void` … 共 14 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceService` → `InvoiceServiceImpl` | 818 | T8 | ivc_allowance, ivc_buyer_preference, ivc_invoice, ivc_invoice_line, ivc_number_range, ivc_regime_profile, ivc_transmission（invoice） |
| 服务 | `InvoiceTransmissionService` → `InvoiceTransmissionServiceImpl` | 591 | T8 | ivc_allowance, ivc_invoice, ivc_regime_profile, ivc_transmission（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceDeliveryController`（3 个端点；零售）

端点：`GET /biz/invoices/{invoiceNo}/deliveries`；`POST /biz/invoices/{invoiceNo}/deliveries`；`POST /biz/invoices/{invoiceNo}/deliveries/{deliveryNo}/resends`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceDeliveryService` → `InvoiceDeliveryServiceImpl` | 392 | T8 | ivc_invoice（invoice） |

可达交易域表（4 层内）：rfq_request

### `invoice.api.biz.BizInvoiceDocumentController`（2 个端点；零售）

端点：`GET /biz/invoices/{invoiceNo}/documents`；`POST /biz/invoices/{invoiceNo}/documents`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceDocumentService` → `InvoiceDocumentServiceImpl` | 98 |  | ivc_invoice（invoice） |

可达交易域表（4 层内）：rfq_request

### `invoice.api.biz.BizInvoiceSetupController`（10 个端点；零售）

端点：`GET /biz/invoice-setup/profile`；`POST /biz/invoice-setup/profile/update`；`PUT /biz/invoice-setup/profile`；`GET /biz/invoice-setup/providers`；`GET /biz/invoice-setup/ranges`；`POST /biz/invoice-setup/ranges`；`POST /biz/invoice-setup/provider-verification`；`GET /biz/invoice-setup/provider-tracks`；`POST /biz/invoice-setup/provider-tracks`；`POST /biz/invoice-setup/provider-ranges`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceSetupService` → `InvoiceSetupServiceImpl` | 924 | T8 | ivc_invoice, ivc_number_range, ivc_regime_profile（invoice） |

可达交易域表（4 层内）：—

### `invoice.api.biz.BizInvoiceStoreSetupController`（7 个端点；零售）

端点：`GET /biz/invoice-setup/store-settings`；`POST /biz/invoice-setup/store-settings/update`；`PUT /biz/invoice-setup/store-settings`；`GET /biz/invoice-setup/store-items`；`POST /biz/invoice-setup/store-items`；`PUT /biz/invoice-setup/store-items/{storeItemNo}`；`DELETE /biz/invoice-setup/store-items/{storeItemNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvoiceStoreSetupService` → `InvoiceStoreSetupServiceImpl` | 206 | T8 | ivc_regime_profile, ivc_store_item, ivc_store_setting, next_range_alert_key, range_alert_key（invoice） |

可达交易域表（4 层内）：—

### `marketing.api.biz.BizCampaignController`（4 个端点；零售）

端点：`GET /biz/groups`；`GET /biz/group/{groupNo}`；`POST /biz/group/{groupNo}/dissolve`；`POST /biz/groups`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1248 | R6,T8 | mkt_quote_revision, pmt_group, pmt_group_member, rfq_quote, rfq_request, rfq_request_interest（main,memberMarketing,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_item, ord_status_log, ord_store_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `marketing.api.biz.BizQuoteController`（3 个端点；零售）

端点：`GET /biz/group-request/pool`；`POST /biz/group-request/{requestNo}/quote`；`POST /biz/quote/{quoteNo}/revise`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1248 | R6,T8 | mkt_quote_revision, pmt_group, pmt_group_member, rfq_quote, rfq_request, rfq_request_interest（main,memberMarketing,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_item, ord_status_log, ord_store_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `merchant.api.biz.BizPersonnelController`（8 个端点；零售）

端点：`GET /biz/personnel`；`POST /biz/personnel`；`POST /biz/personnel/assignments`；`POST /biz/personnel/account-links`；`POST /biz/personnel/status-changes`；`POST /biz/personnel/{personnelNo}/assignments`；`POST /biz/personnel/{personnelNo}/account-links`；`POST /biz/personnel/{personnelNo}/status-changes`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `PersonnelService` → `PersonnelServiceImpl` | 381 | T8 | mch_account, mch_entity, mch_personnel, mch_personnel_position, mch_personnel_store, mch_store（platform） |

可达交易域表（4 层内）：mch_personnel, mch_personnel_position, mch_personnel_store

### `message.api.biz.BizMessageController`（5 个端点；零售）

端点：`GET /biz/message`；`GET /biz/message/unread-count`；`POST /biz/message/{messageNo}/read`；`POST /biz/message/read-all`；`POST /biz/message/subscribe`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 452 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `MessageService` → `MessageServiceImpl` | 810 | T8 | msg_faq, notify_message, notify_subscribe, notify_template, notify_ticket, sys_notify_log（notification） |
| 服务 | `AfterSalePendingQueryPort` → `AfterSalePendingQueryPortImpl` | 17 |  |  |

可达交易域表（4 层内）：cmt_pickup_point, ord_after_sale, ord_after_sale_item, ord_create_intent, ord_item, ord_pay_group, ord_payment, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_refund_execution, ord_refund_obligation, ord_status_log, ord_store_order, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `numbering.core.api.BizNumberSegmentController`（1 个端点；零售）

端点：`POST /biz/number/segment/allocate`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `SequenceNumbers` → `PrefixSequences` | 97 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizAccountController`（5 个端点；零售）

端点：`GET /biz/auth/account`；`POST /biz/auth/phone/change`；`POST /biz/auth/email/bind`；`GET /biz/auth/deregister/precheck`；`POST /biz/auth/deregister`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantAccountService` → `MerchantAccountServiceImpl` | 290 | T8 | mch_account（platform） |

可达交易域表（4 层内）：ord_after_sale, ord_store_order

### `portal.biz.BizActivityController`（5 个端点；零售）

端点：`GET /biz/activities`；`GET /biz/activities/{activityNo}`；`POST /biz/activities`；`PUT /biz/activities/{activityNo}/status`；`POST /biz/activity-conflicts`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityService` → `ActivityServiceImpl` | 719 | T8 | pmt_activity（memberMarketing） |
| 服务 | `PlatformSwitchPort` → `PlatformSwitchPortImpl` | 57 |  |  |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizActivityMarketingSummaryController`（2 个端点；零售）

端点：`GET /biz/activities/{activityNo}/effect`；`GET /biz/marketing-summary`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityMarketingSummaryService` → `ActivityMarketingSummaryServiceImpl` | 51 |  | pmt_apply, pmt_effect_projection（main） |
| 服务 | `PosActivityEffectService` → `PosActivityEffectServiceImpl` | 104 | T0,T1,T2,T4 | ord_after_sale, ord_after_sale_item, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order（trade） |

可达交易域表（4 层内）：ord_after_sale, ord_after_sale_item, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order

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
| 服务 | `MchLogin` | 46 |  |  |
| 服务 | `MerchantLoginService` → `MerchantLoginServiceImpl` | 244 | T8 | mch_login, mch_login_credential（platform） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 1151 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantSignupMarkets` | 37 |  |  |
| 服务 | `MerchantCredentialVerifier` | 144 |  |  |
| 服务 | `BizMerchantController` | 1426 | T8 |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_store_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizBrandStoredValueActivityController`（11 个端点；零售）

端点：`GET /biz/management/brands/{brandNo}/stored-value/activity-context`；`GET /biz/management/brands/{brandNo}/stored-value/activity-presets`；`GET /biz/management/brands/{brandNo}/stored-value/activity-schedules`；`GET /biz/management/brands/{brandNo}/stored-value/activities`；`POST /biz/management/brands/{brandNo}/stored-value/activities`；`GET /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}`；`PUT /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/draft`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/checks`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/submissions`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/stop-issuance`；`POST /biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/copies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BrandStoredValueActivityAuthority` | 32 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |
| 服务 | `BrandStoredValueActivityContextService` | 20 |  |  |
| 服务 | `ActivityPresetService` → `ActivityPresetServiceImpl` | 82 |  | pmt_preset_template（memberMarketing） |
| 服务 | `StoredValueActivityService` → `StoredValueActivityServiceImpl` | 98 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizCaptchaController`（2 个端点；零售）

端点：`POST /biz/auth/captcha/challenge`；`POST /biz/auth/captcha/verify`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizCaptchaService` → `BizCaptchaServiceImpl` | 86 |  |  |
| 服务 | `OtpScenePolicies` | 77 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizCardProductBindingController`（1 个端点；零售）

端点：`POST /biz/card-product-bindings`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CardProductBindingService` → `CardProductBindingServiceImpl` | 64 | P1 | prd_goods, prd_sku（product） |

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
| 服务 | `ChainPeerService` → `ChainPeerServiceImpl` | 198 |  |  |
| 服务 | `ManagementAccess` | 11 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_store_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizChannelAccountClaimController`（9 个端点；零售）

端点：`GET /biz/pay/v2/channel-account-claims`；`GET /biz/pay/v2/channel-account-claims/by-request/{requestNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/files`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/files/{fileNo}`；`GET /biz/pay/v2/channel-account-claims/{claimNo}/commands/{requestNo}`；`POST /biz/pay/v2/channel-account-claims`；`POST /biz/pay/v2/channel-account-claims/{claimNo}/files`；`POST /biz/pay/v2/channel-account-claims/{claimNo}/submit`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `PayChannelAccountClaimForwarder` | 59 |  |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizChannelAfterSaleDecisionController`（2 个端点；零售）

端点：`POST /biz/stores/{storeNo}/channel-after-sale-decisions`；`POST /biz/stores/{storeNo}/channel-after-sale-decisions/release-unissued`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `IndustryChannelAfterSalePort` → `IndustryChannelAfterSalePortImpl` | 28 |  |  |

可达交易域表（4 层内）：ord_channel_admission_guard, ord_channel_after_sale, ord_channel_after_sale_line, ord_channel_funding_history, ord_channel_import, ord_channel_policy, ord_channel_preparation, ord_channel_quote

### `portal.biz.BizChannelCatalogController`（1 个端点；零售）

端点：`GET /biz/pay/v2/channel-catalog`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PayStoreOnboardingApi` | 65 |  |  |

可达交易域表（4 层内）：—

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
| 服务 | `CouponGrantService` → `CouponGrantServiceImpl` | 541 | T8 | ent_grant, ent_instance, ent_issue_batch, ent_ledger, ent_template, ent_usage, pmt_activity, pmt_activity_scope, pmt_enrollment_goods, pmt_quota（memberMarketing） |
| 服务 | `CouponRedeemService` → `CouponUseServiceImpl` | 480 | T8 | ent_grant, ent_instance, ent_ledger, ent_template, ent_usage, ent_use_intent（memberMarketing） |
| 服务 | `CouponTemplateService` → `CouponTemplateServiceImpl` | 430 | T8 | ent_grant, ent_instance, ent_template, ent_usage, pmt_activity, pmt_activity_scope, pmt_enrollment_goods, pmt_quota（memberMarketing） |

可达交易域表（4 层内）：ord_item, ord_store_order

### `portal.biz.BizCrossStoreController`（2 个端点；零售）

端点：`GET /biz/cross-store/overview`；`GET /biz/cross-store/compare`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantPlanService` → `MerchantPlanServiceImpl` | 654 | T8 | mch_account, mch_entity, mch_entity_plan, mch_store, sys_merchant_plan_def（main,platform） |
| 服务 | `StoreAdminService` → `StoreAdminServiceImpl` | 471 | T8 | mch_entity, mch_store, mch_store_service_area（platform） |
| 服务 | `MerchantShelfQueryService` → `MerchantShelfQueryServiceImpl` | 94 | P1 | prd_catalog_item, prd_goods, prd_store_sku（product） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_price_quote, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_stock_lock, prd_store_category, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.BizDashboardController`（7 个端点；零售）

端点：`GET /biz/dashboard/todo`；`GET /biz/dashboard/stats`；`GET /biz/customers`；`GET /biz/delivery/rule`；`POST /biz/delivery/rule`；`GET /biz/store/share-kit`；`GET /biz/store/poster`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1248 | R6,T8 | mkt_quote_revision, pmt_group, pmt_group_member, rfq_quote, rfq_request, rfq_request_interest（main,memberMarketing,trade） |
| 服务 | `StoreVisitService` → `StoreVisitServiceImpl` | 310 | T8 | mkt_attribution_log, mkt_store_visit（main,memberMarketing） |
| 服务 | `MerchantStoreService` → `MerchantStoreServiceImpl` | 950 | T8 | mch_entity, mch_store, mch_store_audit, mch_store_service_area（main,platform） |
| 服务 | `PosterService` → `PosterServiceImpl` | 327 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreCodeService` → `StoreCodeServiceImpl` | 228 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreLinkService` → `StoreLinkServiceImpl` | 35 |  |  |
| 服务 | `ReviewService` → `ReviewServiceImpl` | 777 | P1,T8 | prd_goods, rvw_appeal, rvw_review, rvw_review_like（memberMarketing,product） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `AfterSaleService` → `AfterSaleServiceImpl` | 2038 | T1,T4,T8 | ord_after_sale, ord_item, ord_status_log, ord_store_order（trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, ful_group_pickup, mch_appointment_slot, mkt_quote_revision, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_price_quote, ord_refund_execution, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, trd_shipping_upload, usr_address

### `portal.biz.BizDeviceController`（3 个端点；零售）

端点：`POST /biz/devices/current/store`；`POST /biz/devices/current/delete`；`DELETE /biz/devices/current`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 452 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `DeviceBindingService` → `DeviceBindingServiceImpl` | 190 |  | mch_device_binding, mch_entity, mch_store（platform） |
| 服务 | `StoreLoginCodes` → `StoreLoginCodeAllocator` | 90 |  | mch_entity, mch_store（platform） |
| 服务 | `BizFoundationController` | 333 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizEntitlementIssueController`（2 个端点；零售）

端点：`POST /biz/entitlement-issue-batches`；`GET /biz/entitlement-issue-batches/{batchNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `EntitlementBatchAppService` → `RemoteEntitlementBatchAppService`（远程） | 28 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizEntitlementTemplateController`（6 个端点；零售）

端点：`GET /biz/entitlement-templates`；`POST /biz/entitlement-templates`；`PUT /biz/entitlement-templates/{templateNo}/draft`；`POST /biz/entitlement-templates/{templateNo}/publish`；`PUT /biz/entitlement-templates/{templateNo}/status`；`PUT /biz/entitlement-templates/{templateNo}/issue-policy`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `EntitlementManagementAppService` → `RemoteEntitlementManagementAppService`（远程） | 54 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizEntitlementUseController`（4 个端点；零售）

端点：`POST /biz/entitlement-uses/preview`；`POST /biz/entitlement-uses`；`GET /biz/entitlement-uses/{operationNo}`；`POST /biz/entitlement-uses/{operationNo}/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementServiceUseCoordinator` → `EntitlementServiceUseCoordinatorImpl` | 179 |  |  |
| 服务 | `EntitlementCodeAppService` → `RemoteEntitlementCodeAppService`（远程） | 38 |  |  |
| 服务 | `EntitlementUsePort` → `RemoteEntitlementUsePort`（远程） | 40 |  |  |
| 服务 | `EntitlementOrderUseService` → `EntitlementOrderUseServiceImpl` | 292 | R2d,R3,R6,T1,T8 | chn_order, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_item, ord_store_order（trade） |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_store_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizEntityController`（7 个端点；零售）

端点：`POST /biz/entities`；`GET /biz/entity/create-result`；`GET /biz/entities/create-results/{requestNo}`；`GET /biz/stores/mine`；`GET /biz/stores/mine`；`GET /biz/entities`；`GET /biz/entity`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntityCreationService` → `EntityCreationServiceImpl` | 98 |  |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `EntityReviewAssembler` | 73 |  | mch_qualification（platform） |
| 服务 | `CollectingAccountPort` → `RemoteCollectingAccountPort`（远程） | 44 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point

### `portal.biz.BizEntityProfileController`（22 个端点；零售）

端点：`POST /biz/entity/contact`；`POST /biz/entities/{entity}/contact`；`POST /biz/entity/revision-discards`；`POST /biz/entities/{entity}/revision-discards`；`GET /biz/entity/file/preview`；`GET /biz/entities/{entity}/files/{file}/preview`；`GET /biz/entity/profile-template`；`GET /biz/entities/{entity}/profile-template`；`GET /biz/entity/profile-draft`；`GET /biz/entities/{entity}/profile-draft`；`POST /biz/entity/profile-draft`；`POST /biz/entities/{entity}/profile-draft` … 共 22 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreSnapshotReader` | 118 |  |  |
| 服务 | `EntityRegistrationProjection` → `EntityRegistrationProjectionImpl` | 289 | T8 |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `PayEntityProfileApi` | 89 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizFoundationController`（8 个端点；零售）

端点：`GET /biz/merchant/store-setup`；`GET /biz/business-types`；`GET /biz/business-types/{typeCode}/plans`；`GET /biz/store/context`；`GET /biz/stores/{storeNo}/context`；`GET /biz/stores/{storeNo}/subscription`；`GET /biz/store/plan-status`；`GET /biz/stores/{storeNo}/entitlements`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationQueryFacade` → `PlatstoreFoundation` | 235 | T8 |  |

可达交易域表（4 层内）：—

### `portal.biz.BizGroupPickupController`（1 个端点；零售）

端点：`GET /biz/group/pickups`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreFulfillmentService` → `StoreFulfillmentServiceImpl` | 501 | T8 | mch_entity, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizIdentityController`（4 个端点；零售）

端点：`POST /biz/auth/identities`；`GET /biz/auth/identities/mine`；`POST /biz/auth/verify-password`；`POST /biz/auth/identities/enter`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LoginIdentityService` → `LoginIdentityServiceImpl` | 581 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `BizMerchantController` | 1426 | T8 |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_store_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizInvManagedController`（4 个端点；零售）

端点：`GET /biz/inventory/category-setting`；`PUT /biz/inventory/category-setting/{categoryNo}`；`GET /biz/goods/inv-mode`；`PUT /biz/goods/{goodsNo}/inv-mode`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InvManagedAppService` | 144 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, prd_sku, prd_spec_usage, prd_stock_lock, prd_store_category

### `portal.biz.BizManagerGrantController`（2 个端点；零售）

端点：`POST /biz/auth/manager-grants`；`POST /biz/auth/manager-grants/offline`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ManagerGrantService` | 277 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizMemberController`（27 个端点；零售）

端点：`GET /biz/members`；`GET /biz/members/stats`；`GET /biz/members/{memberNo}`；`POST /biz/members`；`PUT /biz/members/{memberNo}`；`POST /biz/members/tags`；`GET /biz/member-tags`；`POST /biz/member-tags`；`PUT /biz/member-tags/{tagNo}`；`POST /biz/member-tags/{tagNo}/merge`；`POST /biz/member-reach/plan`；`POST /biz/member-reach/send` … 共 27 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MemberQueryScopeAuthority` | 41 |  |  |
| 服务 | `MemberAudienceService` → `MemberAudienceServiceImpl` | 140 |  | mbr_member_tag（memberMarketing） |
| 服务 | `MemberReachService` → `MemberReachServiceImpl` | 289 | T8 | mbr_member, mbr_reach_log, mbr_reach_task, mbr_store_profile（memberMarketing） |
| 服务 | `MemberSegmentService` → `MemberSegmentServiceImpl` | 325 | T8 | mbr_segment（memberMarketing） |
| 服务 | `MemberService` → `MemberServiceImpl` | 915 | T8 | mbr_member, mbr_member_source, mbr_member_tag, mbr_reach_log, mbr_store_profile, sys_setting（common,memberMarketing） |
| 服务 | `MemberTagService` → `MemberTagServiceImpl` | 387 | T8 | mbr_member, mbr_member_tag, mbr_store_profile, mbr_tag（memberMarketing） |
| 服务 | `ScheduledReachService` → `ScheduledReachServiceImpl` | 206 | T8 | mbr_reach_log, mbr_reach_task（main,memberMarketing） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizMemberScopeController`（3 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/customer-candidates`；`POST /biz/stores/{storeNo}/stored-value/customer-selections`；`POST /biz/stores/{storeNo}/members`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MemberScopeQueryService` → `MemberScopeQueryServiceImpl` | 57 |  |  |
| 服务 | `MemberScopeService` → `MemberScopeServiceImpl` | 77 |  |  |
| 服务 | `MemberService` → `MemberServiceImpl` | 915 | T8 | mbr_member, mbr_member_source, mbr_member_tag, mbr_reach_log, mbr_store_profile, sys_setting（common,memberMarketing） |
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `ScopedStoredValueMemberService` | 66 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods

### `portal.biz.BizMerchantController`（33 个端点；零售）

端点：`GET /biz/merchant/profile`；`POST /biz/merchant/display-name`；`GET /biz/merchant/apply`；`POST /biz/merchant/agreement/accept`；`POST /biz/merchant/apply`；`POST /biz/merchant/quick-start`；`POST /biz/merchant/store-openings`；`GET /biz/merchant/store-opening`；`GET /biz/merchant/store-openings/{requestNo}`；`GET /biz/qualifications`；`POST /biz/qualifications/save`；`GET /biz/store` … 共 33 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 452 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `FoundationPaymentAccess` | 45 |  |  |
| 服务 | `LoginIdentityService` → `LoginIdentityServiceImpl` | 581 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `MerchantPaymentService` → `MerchantPaymentServiceImpl` | 574 | T8 | mch_entity, mch_payment_merchant（main,platform） |
| 服务 | `MerchantService` → `MerchantServiceImpl` | 250 | T8 | mch_entity, mch_store（platform） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 1151 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantStoreService` → `MerchantStoreServiceImpl` | 950 | T8 | mch_entity, mch_store, mch_store_audit, mch_store_service_area（main,platform） |
| 服务 | `StoreAdminService` → `StoreAdminServiceImpl` | 471 | T8 | mch_entity, mch_store, mch_store_service_area（platform） |
| 服务 | `StoreCategoryService` → `StoreCategoryServiceImpl` | 180 |  | mch_entity, mch_store（platform） |
| 服务 | `StoreOpeningService` → `StoreOpeningServiceImpl` | 103 |  |  |
| 服务 | `MerchantChannelListing` | 39 |  |  |
| 服务 | `LegacyApplyGuard` | 40 |  |  |
| 服务 | `OpsService` → `OpsServiceImpl` | 1609 | T8 | mch_entity_apply, ops_staff（main,platform） |
| 服务 | `DictionaryPort` → `DictionaryPortImpl` | 37 |  |  |
| 服务 | `CommunityQueryPort` → `CommunityQueryPortImpl` | 250 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `MerchantAdminPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_store_order, prd_category, prd_goods, prd_store_category, usr_address

### `portal.biz.BizOfflineSaleController`（3 个端点；零售）

端点：`GET /biz/store/{storeNo}/offline-sale`；`POST /biz/store/{storeNo}/offline-sale`；`POST /biz/store/{storeNo}/offline-sale/{docNo}/revoke`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `BusinessCalendar` | 135 |  |  |
| 服务 | `OfflineSaleRemote` | 93 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizOnboardingStatusController`（3 个端点；零售）

端点：`GET /biz/entity/onboarding-status`；`POST /biz/entity/onboarding-status/refresh`；`POST /biz/entity/onboarding-status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreSnapshotReader` | 118 |  |  |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |
| 服务 | `PayEntityProfileApi` | 89 |  |  |
| 服务 | `PayStoreOnboardingApi` | 65 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizOrderInventoryTraceController`（1 个端点；零售）

端点：`GET /biz/order/{subOrderNo}/inventory-trace`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryGateway` | 122 |  |  |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_price_quote, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.BizPasswordResetController`（2 个端点；零售）

端点：`POST /biz/auth/password/reset/otp`；`POST /biz/auth/password/reset`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PasswordResetService` → `PasswordResetServiceImpl` | 141 |  | mch_account（platform） |

可达交易域表（4 层内）：—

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
| 服务 | `BizIdentityResolver` → `BizIdentityResolverImpl` | 452 | T8 | mch_account, mch_entity, mch_store（platform） |
| 服务 | `MerchantEntityService` → `MerchantEntityServiceImpl` | 248 | T8 | mch_account, mch_entity（platform） |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizPaymentEventsController`（1 个端点；零售）

端点：`GET /biz/payment/events`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PaymentCollectionStream` | 462 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.BizPeriodController`（6 个端点；零售）

端点：`GET /biz/marketing/summary`；`GET /biz/period`；`GET /biz/period/{periodNo}`；`POST /biz/period/{periodNo}/cutoff`；`POST /biz/period/{periodNo}/decision`；`GET /biz/period/{periodNo}/purchase-lines`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `GroupService` → `GroupServiceImpl` | 1248 | R6,T8 | mkt_quote_revision, pmt_group, pmt_group_member, rfq_quote, rfq_request, rfq_request_interest（main,memberMarketing,trade） |
| 服务 | `MarketingSummaryService` → `MarketingSummaryServiceImpl` | 107 |  | ent_grant, ent_instance, ent_template, ent_usage, pmt_activity, pmt_apply（main,memberMarketing） |
| 服务 | `PeriodService` → `PeriodServiceImpl` | 301 | R6,T8 | cmt_period, pmt_activity（memberMarketing,trade） |

可达交易域表（4 层内）：cmt_community, cmt_period, cmt_pickup_point, ful_group_pickup, mkt_quote_revision, ord_after_sale, ord_item, ord_status_log, ord_store_order, prd_catalog_item, prd_goods, prd_sku, prd_store_sku, rfq_quote, rfq_request, rfq_request_interest, usr_address

### `portal.biz.BizPickupController`（10 个端点；零售）

端点：`GET /biz/context`；`GET /biz/pickup/overview`；`POST /biz/pickup/verify`；`POST /biz/pickup/verify/batch`；`GET /biz/pickup/verify/search`；`GET /biz/pickup/orders`；`GET /biz/pickup/picking`；`GET /biz/store/qrcode`；`POST /biz/pickup/arrived`；`POST /biz/pickup/{orderNo}/report`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PickupService` → `PickupServiceImpl` | 396 | R3,R4,T8 | ful_shortage_report, ful_verify_log（main,trade） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 1151 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `StoreCodeService` → `StoreCodeServiceImpl` | 228 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreLinkService` → `StoreLinkServiceImpl` | 35 |  |  |
| 服务 | `StoreLoginCodes` → `StoreLoginCodeAllocator` | 90 |  | mch_entity, mch_store（platform） |
| 服务 | `PlatformSwitchPort` → `PlatformSwitchPortImpl` | 57 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_shortage_report, ful_verify_log, ord_item, ord_status_log, ord_store_order, prd_category, prd_goods, usr_address

### `portal.biz.BizPickupPointController`（2 个端点；零售）

端点：`GET /biz/pickup-points/candidates`；`POST /biz/pickup-points`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CommunityService` → `CommunityServiceImpl` | 822 | R6,T8 | cmt_community, cmt_pickup_point（main,trade） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `PickupQueryPort` → `PickupQueryPortImpl` | 92 | R6 | cmt_pickup_point（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizPlatformActivityController`（4 个端点；零售）

端点：`GET /biz/platform-activity`；`GET /biz/platform-activity/{activityNo}`；`POST /biz/platform-activity/{activityNo}/enrollment`；`POST /biz/platform-activity/{activityNo}/withdraw`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PlatformActivityService` → `PlatformActivityServiceImpl` | 572 | T8 | pmt_activity, pmt_activity_scope, pmt_enrollment, pmt_enrollment_goods（main,memberMarketing） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizPosStaffPinController`（8 个端点；零售）

端点：`GET /biz/auth/pos-pin`；`PUT /biz/auth/pos-pin/policy`；`PUT /biz/auth/pos-pin`；`POST /biz/auth/pos-pin/verify`；`GET /biz/auth/pos-pin/recovery/methods`；`POST /biz/auth/pos-pin/recovery/challenges`；`POST /biz/auth/pos-pin/recovery/challenges/{challengeId}/verify`；`PUT /biz/auth/pos-pin/recovery`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PosStaffPinService` → `PosStaffPinServiceImpl` | 234 | T8 |  |
| 服务 | `PosPinRecoveryService` | 214 | T8 |  |
| 服务 | `AuditLogPort` → `AuditLogPortImpl` | 295 | T8 | sys_audit_log（common） |

可达交易域表（4 层内）：—

### `portal.biz.BizPricingFeeScopeController`（2 个端点；零售）

端点：`GET /biz/pricing/fee-scopes/{scopeNo}/adjustments`；`POST /biz/pricing/fee-scopes/{scopeNo}/adjustments/{applicationNo}:apply`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `IndustryOrderAmendmentPort` → `CoreIndustryOrderAmendmentPortImpl`（远程） | 75 |  |  |
| 服务 | `IndustryOrderAmendmentPort` → `IndustryOrderAmendmentPortImpl` | 29 |  |  |
| 服务 | `PricingFeeScopePort` → `PricingFeePortImpl` | 41 |  |  |

可达交易域表（4 层内）：ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order

### `portal.biz.BizPrintDeviceController`（10 个端点；零售）

端点：`GET /biz/print/adapters`；`GET /biz/print/printers`；`POST /biz/print/printers`；`GET /biz/print/printers/{printerNo}`；`PUT /biz/print/printers/{printerNo}`；`POST /biz/print/printers/{printerNo}/connection-changes`；`POST /biz/print/printers/{printerNo}/status-changes`；`POST /biz/print/printers/{printerNo}/credential-rotations`；`POST /biz/print/printers/{printerNo}/probes`；`POST /biz/print/printers/{printerNo}/test-jobs`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintDeviceService` → `PrintDeviceServiceImpl` | 441 | T8 | prn_agent, prn_job, prn_printer, prn_route_catalog（main） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintExportController`（4 个端点；零售）

端点：`POST /biz/print/exports`；`GET /biz/print/exports`；`GET /biz/print/exports/{exportNo}`；`POST /biz/print/exports/{exportNo}/download-grants`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintExportFacade` → `DefaultPrintExportFacade` | 378 | R6,T8 | file_export, prn_batch, prn_job, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintJobCommandController`（9 个端点；零售）

端点：`POST /biz/print/jobs/{jobNo}/reprints`；`POST /biz/print/reprints`；`POST /biz/print/jobs/{jobNo}/extra-copies`；`POST /biz/print/jobs/{jobNo}/retries`；`POST /biz/print/jobs/{jobNo}/cancellations`；`POST /biz/print/jobs/{jobNo}/result-queries`；`POST /biz/print/jobs/{jobNo}/manual-confirmations`；`POST /biz/print/jobs/{jobNo}/stale-releases`；`POST /biz/print/printers/{printerNo}/uncertainty-resolutions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintJobCommandService` → `PrintJobCommandServiceImpl` | 355 | R6,T8 | prn_attempt, prn_job, prn_printer, rfq_request（main,trade） |
| 服务 | `PrintReprintService` → `PrintReprintServiceImpl` | 306 | R6,T8 | prn_batch, prn_job, prn_printer, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintJobQueryController`（8 个端点；零售）

端点：`GET /biz/print/batches/{batchNo}`；`GET /biz/print/jobs`；`GET /biz/print/invoices/{invoiceNo}/proof-history`；`GET /biz/print/jobs/{jobNo}`；`GET /biz/print/jobs/{jobNo}/attempts`；`GET /biz/print/jobs/{jobNo}/receipts`；`GET /biz/print/jobs/{jobNo}/document`；`GET /biz/print/orders/{orderNo}/summary`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintQueryService` → `PrintQueryServiceImpl` | 368 | R6,T8 | file_export, prn_attempt, prn_batch, prn_job, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintMonitorController`（3 个端点；零售）

端点：`GET /biz/print/health`；`GET /biz/print/monitor/alerts`；`POST /biz/print/monitor/alerts/{alertKey}/ack`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintMonitorService` → `PrintMonitorServiceImpl` | 235 | R6,T8 | prn_job, prn_printer, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintRequestController`（4 个端点；零售）

端点：`GET /biz/print/requests`；`GET /biz/print/requests/{requestNo}`；`POST /biz/print/requests`；`POST /biz/print/requests/{requestNo}/generation-retries`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintFacade` → `DefaultPrintFacade` | 471 | R6,T8 | prn_batch, prn_job, prn_printer, prn_route_catalog, prn_scene_policy, rfq_request（main,trade） |
| 服务 | `PrintRequestService` → `PrintRequestServiceImpl` | 101 | R6 | prn_batch, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintSimulationController`（3 个端点；零售）

端点：`POST /biz/print/simulations`；`GET /biz/print/simulations`；`GET /biz/print/simulations/{simulationNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintSimulationFacade` → `DefaultPrintSimulationFacade` | 294 | R6,T8 | prn_job, rfq_request（main,trade） |

可达交易域表（4 层内）：rfq_request

### `portal.biz.BizPrintTicketController`（4 个端点；零售）

端点：`GET /biz/print/ticket/list`；`POST /biz/print/ticket/print`；`POST /biz/print/ticket/reprint`；`POST /biz/print/ticket/local/report`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PrintActorResolver` → `PrintActorFactory` | 102 |  | mch_entity, mch_store（platform） |
| 服务 | `PrintTicketService` → `PrintTicketServiceImpl` | 328 | R6,T8 | ful_batch, prn_attempt, prn_job, rfq_request（main,trade） |

可达交易域表（4 层内）：ful_batch, rfq_request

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
| 服务 | `DailyReportService` | 228 | T8 |  |

可达交易域表（4 层内）：ord_after_sale, ord_cart_item, ord_channel_import, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_status_log, ord_store_order, ord_terminal_payment, usr_address

### `portal.biz.BizRoleTemplateController`（4 个端点；零售）

端点：`GET /biz/role-templates`；`POST /biz/role-template/adopt`；`GET /biz/role-template/diff`；`POST /biz/role-template/apply`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `RoleCatalog` → `RoleCatalogImpl` | 348 | T8 |  |
| 服务 | `RoleTemplatePolicy` | 66 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizStaffController`（22 个端点；零售）

端点：`GET /biz/staff`；`POST /biz/staff`；`POST /biz/staff/password`；`POST /biz/staff/me/password`；`POST /biz/staff/me/contact`；`POST /biz/staff/temp-password`；`POST /biz/staff/password-target`；`POST /biz/staff/contact`；`POST /biz/staff/next-employee-code`；`POST /biz/staff/status`；`POST /biz/staff/{mchAccountNo}/status`；`POST /biz/staff/login` … 共 22 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantRoleService` → `MerchantRoleServiceImpl` | 279 | T8 | mch_entity, mch_role, mch_store（platform） |
| 服务 | `MerchantStaffService` → `MerchantStaffServiceImpl` | 1151 | T8 | mch_account, mch_entity, mch_role, mch_store（platform） |
| 服务 | `PermConfigService` → `PermConfigServiceImpl` | 566 | T8 | sys_function, sys_function_point, sys_role, sys_role_member, sys_role_point（common） |
| 服务 | `RoleTemplatePolicy` | 66 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizStockSyncController`（14 个端点；零售）

端点：`GET /biz/store/{storeNo}/stock-sync`；`PUT /biz/store/{storeNo}/stock-sync`；`GET /biz/store/{storeNo}/stock-alignment`；`POST /biz/store/{storeNo}/stock-alignment/confirm`；`POST /biz/store/{storeNo}/stock-alignment/preview`；`POST /biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm`；`GET /biz/store/{storeNo}/stock-alignment/batch/{batchNo}`；`GET /biz/store/{storeNo}/sell-rules`；`PUT /biz/store/{storeNo}/sell-rules`；`GET /biz/store/{storeNo}/stock-overview`；`POST /biz/store/{storeNo}/stock-overview/batch`；`POST /biz/store/{storeNo}/stock-reconcile` … 共 14 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `InventoryOverviewQuery` | 97 |  |  |
| 服务 | `StockAlignmentService` | 283 | T8 |  |
| 服务 | `StockReconcileService` | 233 | T8 |  |
| 服务 | `StockSyncAppService` | 180 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, prd_sellable_rule, prd_sku, prd_spec_usage, prd_stock_lock, prd_stock_sync_log, prd_store_category, prd_store_sku, prd_store_stock_sync

### `portal.biz.BizStoreCreationAccessController`（1 个端点；零售）

端点：`GET /biz/merchant/store-creation-context`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreCreationAccessService` → `StoreCreationAccessServiceImpl` | 42 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizStoreEntityController`（4 个端点；零售）

端点：`GET /biz/store/entity/relink-check`；`GET /biz/store/{storeNo}/entity/relink-check`；`POST /biz/store/entity`；`POST /biz/store/{storeNo}/entity`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreEntityClaimService` → `StoreEntityClaimServiceImpl` | 240 | T8 |  |
| 服务 | `StoreRelinkPrecheck` | 80 |  |  |

可达交易域表（4 层内）：—

### `portal.biz.BizStoreFeatureController`（2 个端点；零售）

端点：`GET /biz/business-types/{typeCode}/feature-matrix`；`GET /biz/stores/{storeNo}/features`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FoundationQueryFacade` → `PlatstoreFoundation` | 235 | T8 |  |
| 服务 | `BizPaymentAppService` → `RemoteBizPaymentAppService`（远程） | 390 | T8 |  |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order, ord_terminal_payment, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

### `portal.biz.BizStoreFulfillmentController`（6 个端点；零售）

端点：`GET /biz/store/fulfillment`；`POST /biz/store/fulfillment/update`；`PUT /biz/store/fulfillment`；`GET /biz/stores/{storeNo}/appointment-slots`；`POST /biz/stores/{storeNo}/appointment-slots`；`POST /biz/appointment-slots/{slotNo}/close`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `AppointmentSlotService` → `AppointmentSlotServiceImpl` | 122 |  | mch_appointment_slot, mch_entity, mch_store（main,platform） |
| 服务 | `StoreFulfillmentService` → `StoreFulfillmentServiceImpl` | 501 | T8 | mch_entity, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, mch_appointment_slot, prd_category, prd_goods, usr_address

### `portal.biz.BizStorePhotoController`（3 个端点；零售）

端点：`POST /biz/store/photos`；`GET /biz/store/photos`；`GET /biz/store/photo/preview`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PayStoreOnboardingApi` | 65 |  |  |

可达交易域表（4 层内）：—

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
| 服务 | `StoreStaffRoster` | 132 |  |  |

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
| 服务 | `ActivityPresetService` → `ActivityPresetServiceImpl` | 82 |  | pmt_preset_template（memberMarketing） |
| 服务 | `StoredValueActivityJournal` | 124 |  |  |
| 服务 | `StoredValueActivityService` → `StoredValueActivityServiceImpl` | 98 |  |  |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods

### `portal.biz.BizStoredValueController`（12 个端点；零售）

端点：`POST /biz/stored-value/recharges`；`POST /biz/stored-value/recharges/{rechargeNo}/submit`；`POST /biz/stored-value/recharges/{rechargeNo}/receive`；`POST /biz/stored-value/recharges/{rechargeNo}/cancel`；`GET /biz/stored-value/recharges/{rechargeNo}`；`GET /biz/stored-value/accounts`；`POST /biz/stored-value/consumptions/preview`；`POST /biz/stored-value/consumptions`；`GET /biz/stored-value/consumptions/orders/{orderNo}`；`POST /biz/stored-value/consumptions/orders/{orderNo}/cancel`；`POST /biz/stored-value/consumptions/order/{orderNo}/refund`；`POST /biz/stored-value/consumptions/resolve`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementServiceUseCoordinator` → `EntitlementServiceUseCoordinatorImpl` | 179 |  |  |
| 服务 | `StoredValueRechargeCoordinator` → `StoredValueRechargeCoordinatorImpl` | 89 |  |  |
| 服务 | `StoredValueRechargeAppService` → `RemoteStoredValueRechargeAppService`（远程） | 61 |  |  |
| 服务 | `RechargeIntentService` → `RechargeIntentServiceImpl` | 153 |  | pmt_activity, pmt_activity_version, pmt_recharge_intent（main,memberMarketing） |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |
| 服务 | `StaffOperatorPort` → `StaffOperatorPortImpl` | 28 |  |  |
| 服务 | `StoredValueExecutionScopePort` → `StoredValueExecutionScopePortImpl` | 22 |  |  |
| 服务 | `StoredValueUseQuotePort` → `RemoteStoredValueUseQuotePort`（远程） | 28 |  |  |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_store_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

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
| 服务 | `StoredValueIssuerAppService` → `RemoteStoredValueIssuerAppService`（远程） | 18 |  |  |
| 服务 | `BizStoredValueMerchantQueryController` | 127 |  |  |
| 服务 | `BizStoredValuePlanController` | 100 |  |  |
| 服务 | `BizStoredValuePlanRechargeController` | 151 |  |  |
| 服务 | `BrandStoredValueRechargeSupport` | 66 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_store_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku

### `portal.biz.BizStoredValueMerchantQueryController`（4 个端点；零售）

端点：`GET /biz/stored-value/account-directory`；`GET /biz/stored-value/accounts/{accountRef}`；`GET /biz/stored-value/records`；`GET /biz/stored-value/records/{recordNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueMerchantQueryAppService` → `RemoteStoredValueMerchantQueryAppService`（远程） | 24 |  |  |
| 服务 | `MarketPort` → `TaiwanMarketPort` | 38 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `StoredValueCustomerProfilePort` → `StoredValueCustomerProfilePortImpl` | 62 |  | usr_account（platform） |
| 服务 | `EntitlementServiceOrderService` → `EntitlementServiceOrderServiceImpl` | 431 | R2d,R3,T8 | ord_ent_authorization, ord_ent_service_order（trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_ent_authorization, ord_ent_service_order, ord_ent_source_decision, ord_item, ord_store_order, prd_catalog_item, prd_category, prd_goods, prd_sku, prd_store_sku, usr_address

### `portal.biz.BizStoredValuePlanController`（5 个端点；零售）

端点：`GET /biz/stored-value/context`；`GET /biz/stored-value/plans`；`POST /biz/stored-value/plans`；`GET /biz/stored-value/plans/{planNo}`；`PUT /biz/stored-value/plans/{planNo}/status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValuePlanAppService` → `RemoteStoredValuePlanAppService`（远程） | 23 |  |  |
| 服务 | `MarketPort` → `TaiwanMarketPort` | 38 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizStoredValuePlanRechargeController`（8 个端点；零售）

端点：`POST /biz/stored-value/plan-recharges/confirm-offline`；`POST /biz/stored-value/plan-recharges`；`GET /biz/stored-value/plan-recharges/{rechargeNo}`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/submit`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/receive`；`POST /biz/stored-value/plan-recharges/{rechargeNo}/cancel`；`POST /biz/stored-value/plan-recharges/resolve`；`POST /biz/stored-value/plan-recharges/cancel-create`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreDirectoryPort` → `ShopCommerceStoreAdapter` | 209 |  |  |
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueRequestFingerprint` | 24 |  |  |
| 服务 | `StoredValuePlanRechargeAppService` → `RemoteStoredValuePlanRechargeAppService`（远程） | 26 |  |  |
| 服务 | `StoredValueRechargeAppService` → `RemoteStoredValueRechargeAppService`（远程） | 61 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizStoredValueWalletController`（2 个端点；零售）

端点：`GET /biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts`；`GET /biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EntitlementScopeResolver` | 52 |  |  |
| 服务 | `StoredValueWalletAppService` → `RemoteStoredValueWalletAppService`（远程） | 18 |  |  |
| 服务 | `CustomerIdentityPort` → `RemoteCustomerIdentityPort`（远程） | 103 |  |  |
| 服务 | `CustomerIdentityPort` → `MemberCustomerIdentityPortImpl` | 151 |  |  |
| 服务 | `MarketPort` → `TaiwanMarketPort` | 38 |  |  |
| 服务 | `StoredValueExecutionScopePort` → `StoredValueExecutionScopePortImpl` | 22 |  |  |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `StoredValueCustomerProfilePort` → `StoredValueCustomerProfilePortImpl` | 62 |  | usr_account（platform） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_category, prd_goods, usr_address

### `portal.biz.BizVersionedActivityController`（10 个端点；零售）

端点：`GET /biz/unified-activity/list`；`GET /biz/unified-activity/get`；`POST /biz/unified-activity/update`；`POST /biz/unified-activity/status/update`；`POST /biz/unified-activity/publish`；`GET /biz/activities`；`GET /biz/activities/{activityNo}`；`POST /biz/activities`；`POST /biz/activities/{activityNo}/publish`；`PUT /biz/activities/{activityNo}/status`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ActivityVersionService` → `ActivityVersionServiceImpl` | 420 | T8 | pmt_activity, pmt_activity_scope, pmt_activity_version, pmt_enrollment_goods, pmt_preset_template, pmt_quota, pmt_recharge_tier（main,memberMarketing） |

可达交易域表（4 层内）：prd_category, prd_goods

### `portal.biz.BizWaybillCorrectionController`（1 个端点；零售）

端点：`POST /biz/order/{subOrderNo}/waybill`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreMarkets` | 43 |  |  |
| 服务 | `LogisticsAdminPort` → `LogisticsAdminPortImpl` | 428 | T8 | lgs_carrier_code, lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 447 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_price_quote, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

### `portal.biz.CommerceEndController`（3 个端点；零售）

端点：`POST /biz/stores/{storeNo}/end-sessions`；`GET /biz/stores/{storeNo}/end-access`；`GET /biz/stores/{storeNo}/pos/access`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `EndAccessFacade` → `EndAccessService` | 239 | T8 |  |
| 服务 | `ShopCommerceEndContextAdapter` | 267 | T8 |  |

可达交易域表（4 层内）：cmt_pickup_point

### `portal.biz.pay.BizPaymentController`（27 个端点；零售）

端点：`GET /biz/payment/app-grant`；`POST /biz/payment/app-grant`；`DELETE /biz/payment/app-grant/{appNo}`；`POST /biz/payment/terminal-profile`；`POST /biz/payment/collection`；`GET /biz/payment/store-method`；`POST /biz/payment/store-method/update`；`PUT /biz/payment/store-method`；`GET /biz/payment/store-method-preference`；`PUT /biz/payment/store-method-preference`；`POST /biz/payment/store-method-preference/update`；`GET /biz/payment/qr-code` … 共 27 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreOrderCollectionService` | 266 | T8 | ord_store_order（trade） |
| 服务 | `BizPaymentAppService` → `RemoteBizPaymentAppService`（远程） | 390 | T8 |  |
| 服务 | `PaymentReadRouter` | 130 |  |  |
| 服务 | `StoreOrderSettlementService` → `StoreOrderSettlementServiceImpl` | 776 | R6,T0,T1,T2,T4,T8 | chn_order, ord_after_sale, ord_after_sale_item, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order, ord_terminal_payment（trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_points_refund_binding, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku

### `portal.biz.pay.BizReceivableController`（1 个端点；零售）

端点：`GET /biz/stores/{storeNo}/receivables/{bizNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ReceivableSummaryService` → `ReceivableSummaryServiceImpl` | 89 |  |  |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order, ord_terminal_payment, usr_address

### `portal.biz.pay.BizStoreOrderCollectionController`（1 个端点；零售）

端点：`POST /biz/store-orders/collections`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreOrderCollectionService` | 266 | T8 | ord_store_order（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

### `portal.biz.pay.BizStoreOrderSplitController`（4 个端点；零售）

端点：`POST /biz/store-orders/split-plans/create`；`GET /biz/store-orders/split-plan`；`POST /biz/store-orders/split-plans/get`；`POST /biz/store-orders/split-plans/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreOrderSplitService` → `StoreOrderSplitServiceImpl` | 429 | T1,T2,T8 | ord_item, ord_payment, ord_split_plan, ord_split_share, ord_store_order, ord_terminal_payment（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_split_plan, ord_split_share, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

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
| 服务 | `GoodsPricingPolicyAccessPolicy` | 34 |  |  |
| 服务 | `GoodsPricingPolicyService` → `GoodsPricingPolicyServiceImpl` | 193 | P1 | prd_goods, prd_sku（product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, prd_goods, prd_sku

### `product.api.biz.BizGoodsQueryController`（5 个端点；零售）

端点：`GET /biz/category/tree`；`GET /biz/goods`；`GET /biz/goods/{goodsNo}`；`GET /biz/goods/{goodsNo}/draft`；`GET /biz/spu-std`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CategoryTreeService` → `CategoryTreeServiceImpl` | 86 | P1 | prd_category（product） |
| 服务 | `MerchantGoodsListService` → `MerchantGoodsListServiceImpl` | 110 | P1 | prd_goods（product） |
| 服务 | `MerchantGoodsQueryService` → `MerchantGoodsQueryServiceImpl` | 64 | P1 | prd_goods（product） |
| 服务 | `StandardGoodsService` → `StandardGoodsServiceImpl` | 81 | P1 | prd_standard_goods（product） |

可达交易域表（4 层内）：prd_catalog_item, prd_category, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_spec_usage, prd_standard_goods, prd_store_sku

### `product.api.biz.BizGoodsShelfController`（7 个端点；零售）

端点：`POST /biz/goods/{goodsNo}/toggle`；`GET /biz/goods/{goodsNo}/pay-mode`；`PUT /biz/goods/{goodsNo}/pay-mode`；`POST /biz/goods/{goodsNo}/stock`；`POST /biz/goods/{goodsNo}/store-stock`；`POST /biz/goods/{goodsNo}/presale`；`POST /biz/goods/{goodsNo}/store-price`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantGoodsSettingsService` → `MerchantGoodsSettingsServiceImpl` | 99 | P1 | prd_goods（product） |
| 服务 | `MerchantGoodsStoreService` → `MerchantGoodsStoreServiceImpl` | 140 | P1 | prd_sku（product） |
| 服务 | `MerchantGoodsToggleService` → `MerchantGoodsToggleServiceImpl` | 70 |  |  |
| 服务 | `MerchantShelfQueryService` → `MerchantShelfQueryServiceImpl` | 94 | P1 | prd_catalog_item, prd_goods, prd_store_sku（product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_after_sale, prd_catalog_item, prd_category, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_stock_lock, prd_stock_restore, prd_store_category, prd_store_sku

### `product.api.biz.BizMySpecDimController`（4 个端点；零售）

端点：`GET /biz/my-spec-dims`；`POST /biz/spec-override/{categoryNo}`；`POST /biz/my-spec-dims/{dimNo}/rename`；`POST /biz/my-spec-dims/{dimNo}/archive`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantSpecDimService` → `MerchantSpecDimServiceImpl` | 177 | P1 | prd_spec_dim, prd_spec_value（product） |
| 服务 | `SpecLibraryService` → `SpecLibraryServiceImpl` | 1538 | P1,T8 | prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_category

### `product.api.biz.BizRegisterController`（1 个端点；零售）

端点：`GET /biz/register/products`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `MerchantGoodsListService` → `MerchantGoodsListServiceImpl` | 110 | P1 | prd_goods（product） |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku

### `product.api.biz.BizReviewController`（6 个端点；零售）

端点：`GET /biz/review`；`GET /biz/review/appeals`；`GET /biz/review/{reviewNo}`；`POST /biz/review/{reviewNo}/reply`；`POST /biz/review/{reviewNo}/appeal`；`POST /biz/review/replies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `ReviewService` → `ReviewServiceImpl` | 777 | P1,T8 | prd_goods, rvw_appeal, rvw_review, rvw_review_like（memberMarketing,product） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_item, ord_store_order, prd_goods, usr_address

### `product.api.biz.BizSkuIdentityController`（4 个端点；零售）

端点：`GET /biz/sku-identity/export`；`POST /biz/sku-identity/import/plan`；`POST /biz/sku-identity/import`；`POST /biz/sku-identity/barcode`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `SkuIdentityService` → `SkuIdentityServiceImpl` | 496 | P1,T8 | prd_goods, prd_sku（product） |

可达交易域表（4 层内）：prd_category, prd_goods, prd_sku, prd_spec_usage, prd_store_category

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
| 服务 | `StoreDirectoryPort` → `StoreDirectoryPortImpl` | 233 | T8 | mch_entity, mch_store（platform） |
| 服务 | `StoreSalesCatalogService` → `StoreSalesCatalogServiceImpl` | 228 | T8 |  |

可达交易域表（4 层内）：prd_catalog_item, prd_goods, prd_sku, prd_store_sku

### `realtime.core.api.biz.BizRealtimeController`（2 个端点；零售）

端点：`POST /biz/realtime/stream`；`POST /biz/realtime/ack`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `RealtimeAccess` | 125 |  |  |
| 服务 | `RealtimeHub` | 256 | T8 |  |
| 服务 | `RealtimeProperties` | 31 |  |  |
| 服务 | `RealtimeInbox` | 149 |  | rt_inbox（main） |

可达交易域表（4 层内）：cmt_pickup_point

### `trade.api.biz.BizAbnormalPaymentController`（2 个端点；零售）

端点：`GET /biz/store-orders/abnormal-payments`；`POST /biz/store-orders/abnormal-payments/return`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StaffOperatorPort` → `StaffOperatorPortImpl` | 28 |  |  |
| 服务 | `AbnormalPaymentService` → `AbnormalPaymentServiceImpl` | 94 | T1,T2,T4 | ord_item, ord_payment, ord_refund_obligation, ord_store_order, ord_terminal_payment, ord_terminal_refund（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

### `trade.api.biz.BizAfterSaleController`（8 个端点；零售）

端点：`GET /biz/after-sale/worklist`；`GET /biz/after-sale/{afterSaleNo}`；`GET /biz/after-sale/by-order/{subOrderNo}`；`GET /biz/after-sale`；`POST /biz/after-sale/{afterSaleNo}/approve`；`POST /biz/after-sale/{afterSaleNo}/reject`；`POST /biz/after-sale/{afterSaleNo}/receive`；`POST /biz/after-sale/{afterSaleNo}/confirm-refund`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `AfterSaleService` → `AfterSaleServiceImpl` | 2038 | T1,T4,T8 | ord_after_sale, ord_item, ord_status_log, ord_store_order（trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_points_binding, ord_points_command, ord_points_integration_policy, ord_points_refund_binding, ord_points_refund_execution, ord_price_quote, ord_refund_execution, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku, trd_shipping_upload, usr_address

### `trade.api.biz.BizCashShiftController`（8 个端点；零售）

端点：`POST /biz/cash-shift/open`；`POST /biz/cash-shift/close`；`GET /biz/cash-shift/current`；`GET /biz/cash-shift/get`；`GET /biz/cash-shift/list`；`POST /biz/cash-entry/create`；`GET /biz/cash-entry/list`；`POST /biz/cash-count/create`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CashShiftService` → `CashShiftServiceImpl` | 271 | T1,T2,T8 | ord_business_day, ord_cash_count, ord_cash_entry, ord_cash_shift, ord_day_close, ord_payment（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_business_day, ord_cash_count, ord_cash_entry, ord_cash_shift, ord_day_close, ord_payment

### `trade.api.biz.BizCourierController`（2 个端点；零售）

端点：`GET /biz/order/delivery-tasks`；`POST /biz/order/delivery-completions`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `CourierTaskService` → `CourierTaskServiceImpl` | 48 | T3 | ord_fulfillment, ord_store_order（trade） |

可达交易域表（4 层内）：ord_after_sale, ord_cart_item, ord_channel_import, ord_create_intent, ord_fulfillment, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_status_log, ord_store_order, ord_terminal_payment, usr_address

### `trade.api.biz.BizDayCloseController`（3 个端点；零售）

端点：`POST /biz/day-close/create`；`GET /biz/day-close/get`；`GET /biz/day-close/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `DayCloseService` → `DayCloseServiceImpl` | 146 | T1,T2 | ord_business_day, ord_cash_count, ord_cash_entry, ord_cash_shift, ord_day_close, ord_payment（trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ord_business_day, ord_cash_count, ord_cash_entry, ord_cash_shift, ord_day_close, ord_payment

### `trade.api.biz.BizExpressCompanyController`（1 个端点；零售）

端点：`GET /biz/express/companies`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreMarkets` | 43 |  |  |
| 服务 | `ExpressPickupPort` → `Kuaidi100PickupGateway` | 323 | T8 |  |
| 服务 | `ExpressPickupPort` → `StubExpressPickupGateway` | 52 |  |  |
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 447 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |

可达交易域表（4 层内）：ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_store_order, trd_shipping_upload

### `trade.api.biz.BizExpressController`（6 个端点；零售）

端点：`GET /biz/order/{subOrderNo}/express/quotes`；`POST /biz/order/{subOrderNo}/express`；`GET /biz/order/{subOrderNo}/express`；`POST /biz/order/{subOrderNo}/express/cancel`；`GET /biz/store/{storeNo}/freight-template`；`GET /biz/freight-template/list`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `FreightPort` → `FreightPortImpl` | 174 | R2e | ful_freight_template（main） |
| 服务 | `MerchantQueryPort` → `MerchantPortImpl` | 2258 | T8 | mch_account, mch_entity, mch_qualification, mch_store, mch_store_fulfillment, mch_store_service_area（platform） |
| 服务 | `ExpressPickupService` → `ExpressPickupServiceImpl` | 525 | R4,T1,T8 | ord_express_pickup, ord_item, ord_store_order（main,trade） |

可达交易域表（4 层内）：cmt_community, cmt_pickup_point, ful_freight_template, ord_after_sale, ord_cart_item, ord_channel_import, ord_create_intent, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_status_log, ord_store_order, ord_terminal_payment, prd_category, prd_goods, usr_address

### `trade.api.biz.BizHoldController`（5 个端点；零售）

端点：`POST /biz/register/holds`；`GET /biz/register/holds`；`POST /biz/register/hold-claims`；`POST /biz/register/hold-releases`；`POST /biz/register/hold-payments`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `PosHoldService` → `PosHoldServiceImpl` | 143 |  | ord_pos_hold（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_data_fill, ord_item, ord_pay_group, ord_payment, ord_pos_hold, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_status_log, ord_store_order, ord_terminal_payment, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `trade.api.biz.BizOfflineRecordController`（7 个端点；零售）

端点：`POST /biz/payment/offline-records`；`GET /biz/payment/offline-records`；`GET /biz/payment/offline-records/summary`；`POST /biz/payment/offline-records/{recordNo}/correct`；`POST /biz/payment/offline-records/{recordNo}/void`；`POST /biz/payment/offline-records/{recordNo}/refund`；`GET /biz/payment/shift-cash`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `OfflineRecordService` → `OfflineRecordServiceImpl` | 645 | T2,T8 | ord_payment, ord_store_order, ord_terminal_payment（trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, usr_address

### `trade.api.biz.BizOrderController`（15 个端点；零售）

端点：`GET /biz/order`；`GET /biz/order/summary`；`GET /biz/order/money-summary`；`GET /biz/order/worklist`；`GET /biz/order/{subOrderNo}`；`GET /biz/order/{subOrderNo}/full`；`GET /biz/order/{subOrderNo}/fulfillment-options`；`POST /biz/order/{subOrderNo}/fulfillment-change`；`GET /biz/order/{subOrderNo}/trace`；`GET /biz/order/{subOrderNo}/logistics-updates`；`POST /biz/order/{subOrderNo}/ship`；`POST /biz/order/{subOrderNo}/ship/precheck` … 共 15 个

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `LogisticsPort` → `LogisticsPortImpl` | 447 | T8 | lgs_channel_subscription, lgs_waybill, lgs_waybill_node（logistics） |
| 服务 | `FulfillmentChangeService` → `FulfillmentChangeServiceImpl` | 231 | R3,R4,R6,T1,T4,T8 | ord_after_sale, ord_channel_import, ord_express_pickup, ord_industry_fulfillment, ord_industry_order_source, ord_item, ord_pay_group, ord_status_log, ord_store_order（main,trade） |
| 服务 | `MerchantOrderService` → `MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 | ord_after_sale, ord_channel_import, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_pay_group, ord_payment, ord_status_log, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, cmt_community, cmt_pickup_point, ful_freight_template, mch_appointment_slot, ord_after_sale, ord_after_sale_item, ord_cart_item, ord_channel_import, ord_create_intent, ord_ent_authorization, ord_ent_order_use, ord_ent_payment_seal, ord_express_pickup, ord_fulfillment_unit, ord_industry_fulfillment, ord_industry_order_source, ord_invoice_request, ord_item, ord_legacy_coupon_checkout, ord_manual_service_admission, ord_pay_group, ord_payment, ord_payment_resolution, ord_price_quote, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, pmt_user_coupon, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_store_sku, trd_shipping_upload, usr_address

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
| 服务 | `PricingManualAdjustmentService` → `PricingManualAdjustmentServiceImpl` | 419 | R2d,R2e,T8 | ord_manual_price_adjustment, ord_manual_price_policy（main,trade） |

可达交易域表（4 层内）：cmt_pickup_point, ord_manual_price_adjustment, ord_manual_price_policy, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_pricing_template_revision, ord_store_pricing_config, ord_store_pricing_revision

### `trade.api.biz.BizStoreOrderController`（5 个端点；零售）

端点：`POST /biz/store-orders`；`POST /biz/store-orders/offline-import`；`GET /biz/store-orders/{storeOrderNo}`；`PUT /biz/store-orders/{storeOrderNo}/invoice-data`；`POST /biz/store-orders/{storeOrderNo}/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StoreOrderService` → `StoreOrderServiceImpl` | 991 | R6,T0,T1,T2,T4,T8 | chn_order, ord_after_sale, ord_after_sale_item, ord_invoice_data_fill, ord_item, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_store_order（main,trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_invoice_data_fill, ord_item, ord_pay_group, ord_payment, ord_points_refund_binding, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_catalog_item, prd_goods, prd_sku, prd_stock_lock, prd_stock_restore, prd_store_sku

### `trade.api.biz.BizStoreOrderRefundController`（4 个端点；零售）

端点：`POST /biz/store-orders/refunds`；`POST /biz/store-orders/refunds/preview`；`GET /biz/store-orders/refund`；`POST /biz/store-orders/refunds/get`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StaffOperatorPort` → `StaffOperatorPortImpl` | 28 |  |  |
| 服务 | `StoreOrderRefundService` → `StoreOrderRefundServiceImpl` | 451 | T1,T2,T4,T8 | ord_item, ord_payment, ord_refund_obligation, ord_store_order, ord_terminal_payment, ord_terminal_refund（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

### `trade.api.biz.BizStoreOrderTerminalPaymentController`（4 个端点；零售）

端点：`POST /biz/store-orders/{storeOrderNo}/terminal-payments`；`GET /biz/store-orders/{storeOrderNo}/terminal-payments`；`GET /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}`；`POST /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StaffOperatorPort` → `StaffOperatorPortImpl` | 28 |  |  |
| 服务 | `StoreTerminalPaymentService` → `StoreTerminalPaymentServiceImpl` | 804 | R6,T2,T8 | chn_order, ord_payment, ord_store_order, ord_terminal_payment（trade） |

可达交易域表（4 层内）：chn_order, ord_after_sale, ord_after_sale_item, ord_channel_import, ord_create_intent, ord_industry_amendment, ord_industry_amendment_line, ord_industry_fulfillment, ord_industry_fulfillment_progress, ord_industry_order_source, ord_item, ord_pay_group, ord_payment, ord_price_quote, ord_price_quote_allocation, ord_price_quote_line, ord_refund_obligation, ord_status_log, ord_store_order, ord_terminal_payment, ord_terminal_refund, prd_goods, prd_sku, prd_stock_lock, prd_store_sku

### `trade.api.biz.BizStoreOrderTerminalRefundController`（3 个端点；零售）

端点：`POST /biz/store-orders/{storeOrderNo}/terminal-refunds`；`POST /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return`；`GET /biz/store-orders/{storeOrderNo}/terminal-refunds/{refundAttemptNo}`

| 层 | 类 | 行数 | 方案 | 读写表（句柄） |
|---|---|---:|---|---|
| 服务 | `StaffOperatorPort` → `StaffOperatorPortImpl` | 28 |  |  |
| 服务 | `StoreTerminalRefundService` → `StoreTerminalRefundServiceImpl` | 624 | R6,T8 | chn_order, ord_terminal_payment, ord_terminal_refund（trade） |

可达交易域表（4 层内）：chn_order, ord_terminal_payment, ord_terminal_refund

