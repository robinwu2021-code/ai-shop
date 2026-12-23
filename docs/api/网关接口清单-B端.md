# 网关接口清单 · B 端

> 由 `python3 scripts/gen-gateway-api-inventory.py` 生成，**请勿手改**。来源是后端源码里实际声明的入口。
> 总览、分类规则与验证清单见 [网关接口清单](网关接口清单.md)。

共 **1378** 个入口：支付 243、零售 728、餐饮 259、服务业 56、库存 46、平台与通用 46。

## 支付（243）

网关判权：能提前判 125、只要求登录 99、留给入口判 19。构建：默认构建 243。生产：已入网关 179、未部署 64。

### deposit（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/deposit` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizDepositController |
| GET | `/biz/deposit/txns` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizDepositController |

### entitlement-issue-batches（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/entitlement-issue-batches` | `@perm.canBiz('pay:ent:issue')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementIssueController |
| GET | `/biz/entitlement-issue-batches/{batchNo}` | `@perm.canBiz('pay:ent:read')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementIssueController |

### entitlement-templates（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/entitlement-templates` | `@perm.canBiz('pay:ent:template:read')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |
| POST | `/biz/entitlement-templates` | `@perm.canBiz('pay:ent:template:write')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |
| PUT | `/biz/entitlement-templates/{templateNo}/draft` | `@perm.canBiz('pay:ent:template:write')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |
| PUT | `/biz/entitlement-templates/{templateNo}/issue-policy` | `@perm.canBiz('pay:ent:issue:manage')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |
| POST | `/biz/entitlement-templates/{templateNo}/publish` | `@perm.canBiz('pay:ent:template:publish')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |
| PUT | `/biz/entitlement-templates/{templateNo}/status` | `@perm.canBiz('pay:ent:template:publish')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementTemplateController |

### entitlement-usage（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/entitlement-usage` | `@perm.canBiz('pay:ent:read')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementQueryController |

### entitlement-uses（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/entitlement-uses` | `@perm.canBiz('pay:ent:use')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementUseController |
| POST | `/biz/entitlement-uses/preview` | `@perm.canBiz('pay:ent:use')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementUseController |
| GET | `/biz/entitlement-uses/{operationNo}` | `@perm.canBiz('pay:ent:read')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementUseController |
| POST | `/biz/entitlement-uses/{operationNo}/cancel` | `@perm.canBiz('pay:ent:use')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementUseController |

### entitlements（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/entitlements/{instanceNo}` | `@perm.canBiz('pay:ent:read')` | 能提前判 | 默认构建 | 已入网关 | BizEntitlementQueryController |

### entity（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/entity/stored-value/financial-permissions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueSettlementController |

### invoices（20）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoices` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| PUT | `/biz/invoices/buyer-preferences` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/buyer-preferences/update` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| GET | `/biz/invoices/upload-backlog` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| GET | `/biz/invoices/{invoiceNo}` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/allowances` | `@perm.canBiz('biz:invoice:void')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void` | `@perm.canBiz('biz:invoice:void')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| GET | `/biz/invoices/{invoiceNo}/deliveries` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceDeliveryController |
| POST | `/biz/invoices/{invoiceNo}/deliveries` | `@perm.canBiz('biz:invoice:issue') and @perm.canBiz('biz:invoice:read') and @perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceDeliveryController |
| POST | `/biz/invoices/{invoiceNo}/deliveries/{deliveryNo}/resends` | `@perm.canBiz('biz:invoice:issue') and @perm.canBiz('biz:invoice:read') and @perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceDeliveryController |
| GET | `/biz/invoices/{invoiceNo}/documents` | `@perm.canBiz('biz:invoice:read') and @perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceDocumentController |
| POST | `/biz/invoices/{invoiceNo}/documents` | `@perm.canBiz('biz:invoice:read') and @perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceDocumentController |
| GET | `/biz/invoices/{invoiceNo}/print-facts` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/provider-checks` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/reissue` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/retransmissions` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| POST | `/biz/invoices/{invoiceNo}/revocation` | `@perm.canBiz('biz:invoice:void')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |
| GET | `/biz/invoices/{invoiceNo}/timeline` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceTimelineController |
| POST | `/biz/invoices/{invoiceNo}/void` | `@perm.canBiz('biz:invoice:void')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceController |

### management（58）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/management/brands/{brandNo}/stored-value/activities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| POST | `/biz/management/brands/{brandNo}/stored-value/activities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| GET | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| POST | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/checks` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| POST | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/copies` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| PUT | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/draft` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| POST | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/stop-issuance` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| POST | `/biz/management/brands/{brandNo}/stored-value/activities/{activityNo}/submissions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| GET | `/biz/management/brands/{brandNo}/stored-value/activity-context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| GET | `/biz/management/brands/{brandNo}/stored-value/activity-presets` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| GET | `/biz/management/brands/{brandNo}/stored-value/activity-schedules` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandStoredValueActivityController |
| GET | `/biz/management/brands/{brandNo}/stored-value/issuer` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/brands/{brandNo}/stored-value/issuer` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/brands/{brandNo}/stored-value/issuer/activation` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueBrandActivationController |
| GET | `/biz/management/brands/{brandNo}/stored-value/store-breakdown` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueReportController |
| GET | `/biz/management/brands/{brandNo}/stored-value/summary` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueReportController |
| GET | `/biz/management/stored-value/activities/{activityNo}/summary` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueReportController |
| GET | `/biz/management/stored-value/activity-approvals` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/management/stored-value/activity-approvals/{approvalNo}` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/management/stored-value/activity-approvals/{approvalNo}/decisions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/management/stored-value/financial-brand-changes/{changeNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandFinancialChangeController |
| POST | `/biz/management/stored-value/financial-brand-changes/{changeNo}/resumptions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandFinancialChangeController |
| GET | `/biz/management/stored-value/financial-capability` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/financial-resources` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/issuers/{issuerNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| GET | `/biz/management/stored-value/issuers/{issuerNo}/collection-routes` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stored-value/issuers/{issuerNo}/configuration-checks` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stored-value/migration-manifests` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueMigrationController |
| POST | `/biz/management/stored-value/migration-manifests/{manifestNo}/map` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueMigrationController |
| POST | `/biz/management/stored-value/migration-manifests/{manifestNo}/pause` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueMigrationController |
| GET | `/biz/management/stored-value/policies` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| POST | `/biz/management/stored-value/policies` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| PUT | `/biz/management/stored-value/policies/{policyNo}` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| POST | `/biz/management/stored-value/policy-permissions/prepare` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| GET | `/biz/management/stored-value/policy-targets` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| GET | `/biz/management/stored-value/settlement-bills` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/generations` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}/actions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/{billNo}/adjustments` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/{billNo}/dispute-resolutions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/{billNo}/disputes` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}/events` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}/items` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}/payment-resolutions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-bills/{billNo}/payments` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/{billNo}/payments` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-bills/{billNo}/reconciliation-confirmations` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/settlement-entity-candidates` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stored-value/settlement-payments/{paymentNo}/receipt-confirmations` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| POST | `/biz/management/stored-value/settlement-payments/{paymentNo}/voids` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueSettlementController |
| GET | `/biz/management/stored-value/store-issuer-summary` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueReportController |
| GET | `/biz/management/stores/{storeNo}/stored-value/financial-brand-change-original` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandFinancialChangeController |
| POST | `/biz/management/stores/{storeNo}/stored-value/financial-brand-changes` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandFinancialChangeController |
| GET | `/biz/management/stores/{storeNo}/stored-value/issuer` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stores/{storeNo}/stored-value/issuer` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stores/{storeNo}/stored-value/issuer/access-refresh` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |
| POST | `/biz/management/stores/{storeNo}/stored-value/issuer/prepare` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueIssuerController |

### merchant（9）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/debt` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/onboarding` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantOnboardingController |
| GET | `/biz/merchant/pay-channel` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/pay-service` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPayServiceController |
| POST | `/biz/merchant/pay-service/apply` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPayServiceController |
| GET | `/biz/merchant/payment` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/payment` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/payment/store/{storeNo}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/payment/{payChannel}/refresh` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |

### order（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/money-summary` | `@perm.canBiz('mch:pay:statement')` | 能提前判 | 默认构建 | 未部署 | BizOrderController |

### pay（32）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/pay/v2/capability-progress` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/channel-account-claims` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| POST | `/biz/pay/v2/channel-account-claims` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-account-claims/by-request/{requestNo}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-account-claims/{claimNo}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-account-claims/{claimNo}/commands/{requestNo}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-account-claims/{claimNo}/files` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| POST | `/biz/pay/v2/channel-account-claims/{claimNo}/files` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-account-claims/{claimNo}/files/{fileNo}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| POST | `/biz/pay/v2/channel-account-claims/{claimNo}/submit` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizChannelAccountClaimController |
| GET | `/biz/pay/v2/channel-catalog` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChannelCatalogController |
| GET | `/biz/pay/v2/memberships` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/merchant-channels` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizPayMerchantChannelController |
| POST | `/biz/pay/v2/merchant-creations` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| GET | `/biz/pay/v2/merchant-creations/by-request/{requestNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| GET | `/biz/pay/v2/merchant-creations/context` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| GET | `/biz/pay/v2/merchant-profile-revisions` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| POST | `/biz/pay/v2/merchant-profile-revisions` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| GET | `/biz/pay/v2/merchant-profile-revisions/by-request/{requestNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayMerchantController |
| GET | `/biz/pay/v2/onboardings` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| POST | `/biz/pay/v2/onboardings` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| POST | `/biz/pay/v2/onboardings/{no}/cancel` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}/draft` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| PUT | `/biz/pay/v2/onboardings/{no}/draft` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}/draft/commands/{requestNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| POST | `/biz/pay/v2/onboardings/{no}/draft/confirm` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}/files` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| POST | `/biz/pay/v2/onboardings/{no}/files` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}/files/{fileNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| POST | `/biz/pay/v2/onboardings/{no}/newebpay-materials` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |
| GET | `/biz/pay/v2/onboardings/{no}/readiness` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPayOnboardingController |

### payment（35）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/payment/app-grant` | `@perm.canBiz('mch:pay:app-grant')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/app-grant` | `@perm.canBiz('mch:pay:app-grant')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| DELETE | `/biz/payment/app-grant/{appNo}` | `@perm.canBiz('mch:pay:app-grant')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| GET | `/biz/payment/collect-status` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/collection` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/events` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentEventsController |
| GET | `/biz/payment/links` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/links/{payOrderNo}/reissue` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/links/{payOrderNo}/void` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/offline-records` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOfflineRecordController |
| POST | `/biz/payment/offline-records` | `@apiActionGuard.check(#body)` | 留给入口判 | 默认构建 | 已入网关 | BizOfflineRecordController |
| GET | `/biz/payment/offline-records/summary` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOfflineRecordController |
| POST | `/biz/payment/offline-records/{recordNo}/correct` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOfflineRecordController |
| POST | `/biz/payment/offline-records/{recordNo}/refund` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizOfflineRecordController |
| POST | `/biz/payment/offline-records/{recordNo}/void` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOfflineRecordController |
| GET | `/biz/payment/orders` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/orders/lookup` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/orders/summary` | `@perm.canBiz('mch:pay:statement')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/orders/{payOrderNo}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/orders/{payOrderNo}/query` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/qr-code` | `@perm.canBiz('mch:pay:qr')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/qr-code` | `@perm.canBiz('mch:pay:qr')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| PUT | `/biz/payment/qr-code/disabled` | `@perm.canBiz('mch:pay:qr')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| POST | `/biz/payment/qr-code/disabled/update` | `@perm.canBiz('mch:pay:qr')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| GET | `/biz/payment/refund` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| POST | `/biz/payment/refund` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/shift-cash` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizOfflineRecordController |
| GET | `/biz/payment/statement` | `@perm.canBiz('mch:pay:statement')` | 能提前判 | 默认构建 | 已入网关 | BizPaymentController |
| GET | `/biz/payment/store-method` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| PUT | `/biz/payment/store-method` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| GET | `/biz/payment/store-method-preference` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| PUT | `/biz/payment/store-method-preference` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| POST | `/biz/payment/store-method-preference/update` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| POST | `/biz/payment/store-method/update` | `@perm.canBiz('mch:pay:store-method')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |
| POST | `/biz/payment/terminal-profile` | `@perm.canBiz('mch:pay:collect')` | 能提前判 | 默认构建 | 未部署 | BizPaymentController |

### payout-account（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/payout-account` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPayoutAccountController |
| POST | `/biz/payout-account` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPayoutAccountController |

### pricing-manual-adjustments（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/pricing-manual-adjustments/{no}:approve` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |

### pricing-manual-policies（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |
| PUT | `/biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}` | `@perm.canBiz('biz:finance')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |

### store-orders（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/store-orders/abnormal-payments` | `@perm.canBiz('mch:pay:refund')` | 能提前判 | 默认构建 | 未部署 | BizAbnormalPaymentController |
| POST | `/biz/store-orders/abnormal-payments/return` | `@perm.canBiz('mch:pay:refund')` | 能提前判 | 默认构建 | 未部署 | BizAbnormalPaymentController |
| GET | `/biz/store-orders/split-plan` | `@perm.canBiz('mch:pay:collect')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderSplitController |
| POST | `/biz/store-orders/split-plans/cancel` | `@perm.canBiz('mch:pay:collect')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderSplitController |
| POST | `/biz/store-orders/split-plans/create` | `@perm.canBiz('mch:pay:collect')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderSplitController |
| POST | `/biz/store-orders/split-plans/get` | `@perm.canBiz('mch:pay:collect')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderSplitController |

### stored-value（34）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/stored-value/account-directory` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueMerchantQueryController |
| GET | `/biz/stored-value/accounts` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| GET | `/biz/stored-value/accounts/{accountRef}` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueMerchantQueryController |
| GET | `/biz/stored-value/brand-capability` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueBrandActivationController |
| POST | `/biz/stored-value/consumptions` | `@perm.canBiz('pay:sv:consume:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/consumptions/order/{orderNo}/refund` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueController |
| GET | `/biz/stored-value/consumptions/orders/{orderNo}` | `@perm.canBiz('pay:sv:consume:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/consumptions/orders/{orderNo}/cancel` | `@perm.canBiz('pay:sv:consume:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/consumptions/preview` | `@perm.canBiz('pay:sv:consume:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/consumptions/resolve` | `@perm.canBiz('pay:sv:consume:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| GET | `/biz/stored-value/context` | `@perm.canAnyBiz('pay:sv:plan:read','pay:sv:plan:manage','pay:sv:account:read','pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanController |
| GET | `/biz/stored-value/customer-candidates` | `@perm.canBiz('biz:customer') and @perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueCustomerController |
| POST | `/biz/stored-value/customer-selections` | `@perm.canBiz('biz:customer') and @perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueCustomerController |
| GET | `/biz/stored-value/governance-capability` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueGovernanceCapabilityController |
| POST | `/biz/stored-value/issuer/configuration-versions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueIssuerController |
| POST | `/biz/stored-value/plan-recharges` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/cancel-create` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/confirm-offline` | `@perm.canBiz('pay:sv:recharge:create') and @perm.canBiz('pay:sv:recharge:receive')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/resolve` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| GET | `/biz/stored-value/plan-recharges/{rechargeNo}` | `@perm.canAnyBiz('pay:sv:recharge:read','pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/cancel` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/receive` | `@perm.canBiz('pay:sv:recharge:receive')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/submit` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanRechargeController |
| GET | `/biz/stored-value/plans` | `@perm.canAnyBiz('pay:sv:plan:read','pay:sv:plan:manage','pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanController |
| POST | `/biz/stored-value/plans` | `@perm.canBiz('pay:sv:plan:manage')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanController |
| GET | `/biz/stored-value/plans/{planNo}` | `@perm.canAnyBiz('pay:sv:plan:read','pay:sv:plan:manage','pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanController |
| PUT | `/biz/stored-value/plans/{planNo}/status` | `@perm.canBiz('pay:sv:plan:manage')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValuePlanController |
| POST | `/biz/stored-value/recharges` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| GET | `/biz/stored-value/recharges/{rechargeNo}` | `@perm.canBiz('pay:sv:recharge:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/recharges/{rechargeNo}/cancel` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/recharges/{rechargeNo}/receive` | `@perm.canBiz('pay:sv:recharge:receive')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| POST | `/biz/stored-value/recharges/{rechargeNo}/submit` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueController |
| GET | `/biz/stored-value/records` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueMerchantQueryController |
| GET | `/biz/stored-value/records/{recordNo}` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueMerchantQueryController |

### stores（26）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/stores/{storeNo}/stored-value/activities` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/stores/{storeNo}/stored-value/activities` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}/checks` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}/copies` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| PUT | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}/draft` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}/stop-issuance` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| POST | `/biz/stores/{storeNo}/stored-value/activities/{activityNo}/submissions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/stores/{storeNo}/stored-value/activity-context` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/stores/{storeNo}/stored-value/activity-presets` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/stores/{storeNo}/stored-value/activity-schedules` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValueActivityController |
| GET | `/biz/stores/{storeNo}/stored-value/customer-candidates` | `@perm.canBiz('biz:customer') and @perm.canAnyBiz('pay:sv:recharge:create','pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizMemberScopeController |
| POST | `/biz/stores/{storeNo}/stored-value/customer-selections` | `@perm.canBiz('biz:customer') and @perm.canAnyBiz('pay:sv:recharge:create','pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizMemberScopeController |
| GET | `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueWalletController |
| GET | `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueWalletController |
| GET | `/biz/stores/{storeNo}/stored-value/effective-policy` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoredValuePolicyController |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/cancel-create` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/confirm-offline` | `@perm.canBiz('pay:sv:recharge:create') and @perm.canBiz('pay:sv:recharge:receive')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/resolve` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}` | `@perm.canAnyBiz('pay:sv:recharge:read','pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}/cancel` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-records` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-records/{recordNo}` | `@perm.canBiz('pay:sv:account:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/issuers` | `@perm.canAnyBiz('pay:sv:account:read','pay:sv:recharge:create','pay:sv:plan:manage','pay:sv:plan:read')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/recharge-options` | `@perm.canBiz('pay:sv:recharge:create')` | 能提前判 | 默认构建 | 已入网关 | BizStoredValueIssuerOperationsController |
| GET | `/biz/stores/{storeNo}/stored-value/store-summary` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoredValueReportController |

## 零售（728）

网关判权：能提前判 457、只要求登录 183、留给入口判 88。构建：默认构建 660、插件 shop-commerce-integration 68。生产：已入网关 411、未部署 317。

### activities（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityController、BizVersionedActivityController |
| POST | `/biz/activities` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityController、BizVersionedActivityController |
| GET | `/biz/activities/{activityNo}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityController、BizVersionedActivityController |
| GET | `/biz/activities/{activityNo}/effect` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizActivityMarketingSummaryController |
| POST | `/biz/activities/{activityNo}/publish` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizVersionedActivityController |
| PUT | `/biz/activities/{activityNo}/status` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityController、BizVersionedActivityController |

### activity-conflicts（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/activity-conflicts` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityController |

### activity-presets（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/activity-presets` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityPresetController |

### after-sale（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/after-sale` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| GET | `/biz/after-sale/by-order/{subOrderNo}` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| GET | `/biz/after-sale/worklist` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| GET | `/biz/after-sale/{afterSaleNo}` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| POST | `/biz/after-sale/{afterSaleNo}/approve` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| POST | `/biz/after-sale/{afterSaleNo}/confirm-refund` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| POST | `/biz/after-sale/{afterSaleNo}/receive` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |
| POST | `/biz/after-sale/{afterSaleNo}/reject` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 已入网关 | BizAfterSaleController |

### app（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/app/legal-subjects` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| POST | `/biz/app/operating-entities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entities/context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entities/create-result` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entities/create-results/{key}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entities/{id}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizAppOperatingEntityController |
| GET | `/biz/app/operating-entity` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizAppOperatingEntityController |

### appointment-slots（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/appointment-slots/{slotNo}/close` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizStoreFulfillmentController |

### brand（10）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/brand` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| PUT | `/biz/brand` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| GET | `/biz/brand/audit-events` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| GET | `/biz/brand/commands` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| PUT | `/biz/brand/legal-entity` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| GET | `/biz/brand/legal-entity-candidates` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| GET | `/biz/brand/legal-entity/commands` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| POST | `/biz/brand/legal-entity/update` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| POST | `/biz/brand/status-changes` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| POST | `/biz/brand/update` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |

### brands（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/brands` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |
| POST | `/biz/brands` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizBrandController |

### business-types（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-types` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizFoundationController |
| GET | `/biz/business-types/{typeCode}/feature-matrix` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoreFeatureController |
| GET | `/biz/business-types/{typeCode}/plans` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizFoundationController |

### card-product-bindings（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/card-product-bindings` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizCardProductBindingController |

### card-product-presets（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/card-product-presets` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizActivityPresetController |

### cash-count（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/cash-count/create` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |

### cash-entry（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/cash-entry/create` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |
| GET | `/biz/cash-entry/list` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |

### cash-shift（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/cash-shift/close` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |
| GET | `/biz/cash-shift/current` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |
| GET | `/biz/cash-shift/get` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |
| GET | `/biz/cash-shift/list` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |
| POST | `/biz/cash-shift/open` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCashShiftController |

### category（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/category/tree` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGoodsQueryController |

### chain（29）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/chain` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| PUT | `/biz/chain` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| GET | `/biz/chain/dispatch-progress` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| GET | `/biz/chain/dispatches` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| POST | `/biz/chain/dispatches` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| POST | `/biz/chain/dispatches/nudge` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| POST | `/biz/chain/dispatches/preview` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| POST | `/biz/chain/dispatches/withdraw` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainDispatchController |
| GET | `/biz/chain/entity-candidates` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| GET | `/biz/chain/franchise` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainFranchiseController |
| PATCH | `/biz/chain/franchise` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainFranchiseController |
| POST | `/biz/chain/franchise-invitations` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainFranchiseController |
| POST | `/biz/chain/franchise/update` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainFranchiseController |
| GET | `/biz/chain/hq-roles` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainStoreGroupController |
| GET | `/biz/chain/overview` | `@perm.memberOfSelectedStore(#store)` | 留给入口判 | 默认构建 | 未部署 | BizChainStoreSideController |
| GET | `/biz/chain/peer` | `@perm.memberOfSelectedStore(#store)` | 留给入口判 | 默认构建 | 未部署 | BizChainStoreSideController |
| POST | `/biz/chain/peer-stock` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizChainStoreSideController |
| GET | `/biz/chain/settlement-designations` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/chain/settlement-designations` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/chain/settlement-designations/accept` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/chain/status-changes` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| GET | `/biz/chain/store-dispatch` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizChainStoreSideController |
| GET | `/biz/chain/store-dispatches` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizChainStoreSideController |
| POST | `/biz/chain/store-dispatches/apply` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizChainStoreSideController |
| GET | `/biz/chain/store-groups` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainStoreGroupController |
| PUT | `/biz/chain/store-groups` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainStoreGroupController |
| POST | `/biz/chain/store-groups/update` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainStoreGroupController |
| GET | `/biz/chain/stores` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/chain/update` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |

### chains（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/chains` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/chains` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |

### communities（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/communities` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAuthController |
| GET | `/biz/communities/applies` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizCommunityApplyController |
| POST | `/biz/communities/apply` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizCommunityApplyController |
| POST | `/biz/communities/from-map` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizCommunityApplyController |

### context（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/context` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPickupController |

### coupon（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupon/usage/list` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizCouponController |

### coupon-issues（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupon-issues` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |

### coupon-redeem（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/coupon-redeem` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |
| GET | `/biz/coupon-redeem/{code}` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |

### coupons（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupons` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |
| POST | `/biz/coupons` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |
| GET | `/biz/coupons/{couponNo}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |
| POST | `/biz/coupons/{couponNo}/issue` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |
| PUT | `/biz/coupons/{couponNo}/status` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCouponController |

### cross-store（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/cross-store/compare` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizCrossStoreController |
| GET | `/biz/cross-store/overview` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizCrossStoreController |

### customers（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/customers` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |

### day-close（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/day-close/create` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDayCloseController |
| GET | `/biz/day-close/get` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDayCloseController |
| GET | `/biz/day-close/list` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDayCloseController |

### delivery（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/delivery/rule` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |
| POST | `/biz/delivery/rule` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |

### devices（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| DELETE | `/biz/devices/current` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizDeviceController |
| POST | `/biz/devices/current/delete` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizDeviceController |
| POST | `/biz/devices/current/store` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizDeviceController |

### entities（15）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityController |
| POST | `/biz/entities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityController |
| GET | `/biz/entities/create-results/{requestNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityController |
| POST | `/biz/entities/{entity}/channel-requests` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| GET | `/biz/entities/{entity}/commands/{request}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/contact` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/files` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| GET | `/biz/entities/{entity}/files/{file}/preview` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| GET | `/biz/entities/{entity}/profile-draft` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/profile-draft` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| GET | `/biz/entities/{entity}/profile-template` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/recognitions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityRecognitionController |
| POST | `/biz/entities/{entity}/review-submissions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/revision-discards` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |
| POST | `/biz/entities/{entity}/revisions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityProfileController |

### entity（17）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/entity` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityController |
| POST | `/biz/entity/channel-requests` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| GET | `/biz/entity/command` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/contact` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| GET | `/biz/entity/create-result` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityController |
| GET | `/biz/entity/file/preview` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/files` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| GET | `/biz/entity/onboarding-status` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizOnboardingStatusController |
| POST | `/biz/entity/onboarding-status` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizOnboardingStatusController |
| POST | `/biz/entity/onboarding-status/refresh` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizOnboardingStatusController |
| GET | `/biz/entity/payment-merchants` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/entity/profile-draft` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/profile-draft` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| GET | `/biz/entity/profile-template` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/review-submissions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/revision-discards` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |
| POST | `/biz/entity/revisions` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizEntityProfileController |

### entity-recognitions（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/entity-recognitions` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizEntityRecognitionController |

### express（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/express/companies` | `@perm.canAnyBiz('biz:ship','biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizExpressCompanyController |

### feedback（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/feedback` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizFeedbackController |
| GET | `/biz/feedback/mine` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizFeedbackController |

### freight-template（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/freight-template/list` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizExpressController |

### fulfillment（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/fulfillment/carriers` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizCarrierController |

### geo（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/geo/estates` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGeoController |
| GET | `/biz/geo/estates/counts` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGeoController |
| POST | `/biz/geo/geocode` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGeoController |
| GET | `/biz/geo/reverse` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGeoController |
| GET | `/biz/geo/tips` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizGeoController |

### goods（27）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsQueryController |
| POST | `/biz/goods/describe` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsAssistController |
| GET | `/biz/goods/inv-mode` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizInvManagedController |
| POST | `/biz/goods/parse-text` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsAssistController |
| POST | `/biz/goods/recognize` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsAssistController |
| POST | `/biz/goods/save` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| POST | `/biz/goods/zip-import` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizZipImportController |
| POST | `/biz/goods/zip-plan` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsAssistController |
| GET | `/biz/goods/{goodsNo}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsQueryController |
| GET | `/biz/goods/{goodsNo}/draft` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsQueryController |
| POST | `/biz/goods/{goodsNo}/draft/discard` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| PUT | `/biz/goods/{goodsNo}/inv-mode` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizInvManagedController |
| GET | `/biz/goods/{goodsNo}/pay-mode` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| PUT | `/biz/goods/{goodsNo}/pay-mode` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| POST | `/biz/goods/{goodsNo}/presale` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| POST | `/biz/goods/{goodsNo}/publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| GET | `/biz/goods/{goodsNo}/publish-preview` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| GET | `/biz/goods/{goodsNo}/revisions` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| GET | `/biz/goods/{goodsNo}/revisions/{revisionNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| POST | `/biz/goods/{goodsNo}/revisions/{revisionNo}/fork` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| GET | `/biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsPricingPolicyController |
| PUT | `/biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy` | `@perm.canBiz('biz:pricing:tax:update')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsPricingPolicyController |
| POST | `/biz/goods/{goodsNo}/stock` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| POST | `/biz/goods/{goodsNo}/store-price` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| POST | `/biz/goods/{goodsNo}/store-stock` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| POST | `/biz/goods/{goodsNo}/submit` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsEditController |
| POST | `/biz/goods/{goodsNo}/toggle` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |

### group（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/group/pickups` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizGroupPickupController |
| GET | `/biz/group/{groupNo}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCampaignController |
| POST | `/biz/group/{groupNo}/dissolve` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCampaignController |

### group-request（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/group-request/pool` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizQuoteController |
| POST | `/biz/group-request/{requestNo}/quote` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizQuoteController |

### groups（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/groups` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCampaignController |
| POST | `/biz/groups` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizCampaignController |

### invoice-applications（9）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-applications` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| POST | `/biz/invoice-applications` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| GET | `/biz/invoice-applications/{applicationNo}` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| POST | `/biz/invoice-applications/{applicationNo}/cancellations` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| GET | `/biz/invoice-applications/{applicationNo}/events` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| POST | `/biz/invoice-applications/{applicationNo}/issuances` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| POST | `/biz/invoice-applications/{applicationNo}/rejections` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| GET | `/biz/invoice-applications/{applicationNo}/revisions` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |
| POST | `/biz/invoice-applications/{applicationNo}/revisions` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceApplicationController |

### invoice-channel-accounts（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |
| POST | `/biz/invoice-channel-accounts` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |
| POST | `/biz/invoice-channel-accounts/{accountNo}/credentials` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |
| POST | `/biz/invoice-channel-accounts/{accountNo}/verification` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |

### invoice-channel-requests（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-requests` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelRequestController |
| POST | `/biz/invoice-channel-requests` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelRequestController |
| POST | `/biz/invoice-channel-requests/{requestNo}/cancellation` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelRequestController |

### invoice-channel-routes（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-routes` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |
| POST | `/biz/invoice-channel-routes/activations` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |
| GET | `/biz/invoice-channel-routes/activations/check` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceChannelController |

### invoice-setup（17）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-setup/profile` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| PUT | `/biz/invoice-setup/profile` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| POST | `/biz/invoice-setup/profile/update` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| POST | `/biz/invoice-setup/provider-ranges` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| GET | `/biz/invoice-setup/provider-tracks` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| POST | `/biz/invoice-setup/provider-tracks` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| POST | `/biz/invoice-setup/provider-verification` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| GET | `/biz/invoice-setup/providers` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| GET | `/biz/invoice-setup/ranges` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| POST | `/biz/invoice-setup/ranges` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceSetupController |
| GET | `/biz/invoice-setup/store-items` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| POST | `/biz/invoice-setup/store-items` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| DELETE | `/biz/invoice-setup/store-items/{storeItemNo}` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| PUT | `/biz/invoice-setup/store-items/{storeItemNo}` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| GET | `/biz/invoice-setup/store-settings` | `@perm.canBiz('biz:invoice:read')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| PUT | `/biz/invoice-setup/store-settings` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |
| POST | `/biz/invoice-setup/store-settings/update` | `@perm.canBiz('biz:invoice:setup')` | 能提前判 | 默认构建 | 未部署 | BizInvoiceStoreSetupController |

### management（12）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/management/brands/{brandNo}/marketing/activities` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/commands` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| POST | `/biz/management/brands/{brandNo}/marketing/commands` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/cost-rules` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/cost-statements` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/coupon-issues` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/brands/{brandNo}/marketing/coupons` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizBrandMarketingController |
| GET | `/biz/management/context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizManagementController |
| POST | `/biz/management/spaces` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizManagementController |
| GET | `/biz/management/spaces/{managementNo}/grant-commands/{action}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizManagementController |
| GET | `/biz/management/spaces/{managementNo}/grant-options` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizManagementController |

### marketing（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/marketing/summary` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |

### marketing-summary（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/marketing-summary` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizActivityMarketingSummaryController |

### member-code（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/member-code/resolve` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberCodeController |

### member-grade（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-grade/get` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 未部署 | BizMemberGradeController |
| POST | `/biz/member-grade/publish` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMemberGradeController |
| POST | `/biz/member-grade/stop` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMemberGradeController |

### member-reach（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/member-reach/plan` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-reach/schedule` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizMemberController |
| POST | `/biz/member-reach/send` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/member-reach/task` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/member-reach/task/{taskNo}` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-reach/task/{taskNo}/cancel` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizMemberController |

### member-segments（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segments` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-segments` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-segments/preview` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/member-segments/{segmentNo}` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-segments/{segmentNo}/remove` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |

### member-settings（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-settings` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| PUT | `/biz/member-settings` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-settings/update` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMemberController |

### member-tags（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-tags` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-tags` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| PUT | `/biz/member-tags/{tagNo}` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/member-tags/{tagNo}/merge` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/member-tags/{tagNo}/usage` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |

### members（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/members` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/members` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/members/audience-preview` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/members/stats` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/members/tags` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| POST | `/biz/members/tags/batch` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| GET | `/biz/members/{memberNo}` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |
| PUT | `/biz/members/{memberNo}` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberController |

### merchant（14）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/merchant/agreement/accept` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/apply` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/apply` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/display-name` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/profile` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/merchant/quick-start` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/store-claims/by-request/{requestNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizStoreClaimRecoveryController |
| GET | `/biz/merchant/store-claims/{claimNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizStoreClaimRecoveryController |
| POST | `/biz/merchant/store-claims/{claimNo}/resume` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizStoreClaimRecoveryController |
| GET | `/biz/merchant/store-creation-context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoreCreationAccessController |
| GET | `/biz/merchant/store-opening` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizMerchantController |
| POST | `/biz/merchant/store-openings` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/store-openings/{requestNo}` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/merchant/store-setup` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizFoundationController |

### message（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/message` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMessageController |
| POST | `/biz/message/read-all` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMessageController |
| POST | `/biz/message/subscribe` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMessageController |
| GET | `/biz/message/unread-count` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMessageController |
| POST | `/biz/message/{messageNo}/read` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizMessageController |

### my-spec-dims（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/my-spec-dims` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizMySpecDimController |
| POST | `/biz/my-spec-dims/{dimNo}/archive` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizMySpecDimController |
| POST | `/biz/my-spec-dims/{dimNo}/rename` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizMySpecDimController |

### number（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/number/segment/allocate` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizNumberSegmentController |

### order（26）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/delivery-completions` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCourierController |
| POST | `/biz/order/delivery-task/assign` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDeliveryTaskController |
| POST | `/biz/order/delivery-task/cancel` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDeliveryTaskController |
| GET | `/biz/order/delivery-task/courier/list` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDeliveryTaskController |
| POST | `/biz/order/delivery-task/start` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCourierController |
| GET | `/biz/order/delivery-tasks` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizCourierController |
| GET | `/biz/order/store-delivery-task/list` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizDeliveryTaskController |
| GET | `/biz/order/summary` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizOrderController |
| GET | `/biz/order/worklist` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/confirm-offline-pay` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/delivered` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}/express` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizExpressController |
| POST | `/biz/order/{subOrderNo}/express` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizExpressController |
| POST | `/biz/order/{subOrderNo}/express/cancel` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizExpressController |
| GET | `/biz/order/{subOrderNo}/express/quotes` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizExpressController |
| POST | `/biz/order/{subOrderNo}/fulfillment-change` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}/fulfillment-options` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}/full` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}/logistics-updates` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/prepare` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/ship` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/ship/precheck` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizOrderController |
| GET | `/biz/order/{subOrderNo}/trace` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderController |
| POST | `/biz/order/{subOrderNo}/waybill` | `@perm.canBiz('biz:ship')` | 能提前判 | 默认构建 | 已入网关 | BizWaybillCorrectionController |

### period（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/period` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |
| GET | `/biz/period/{periodNo}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |
| POST | `/biz/period/{periodNo}/cutoff` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |
| POST | `/biz/period/{periodNo}/decision` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |
| GET | `/biz/period/{periodNo}/purchase-lines` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPeriodController |

### personnel（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/personnel` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPersonnelController |
| POST | `/biz/personnel` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPersonnelController |
| POST | `/biz/personnel/account-links` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPersonnelController |
| POST | `/biz/personnel/assignments` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPersonnelController |
| POST | `/biz/personnel/status-changes` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPersonnelController |
| POST | `/biz/personnel/{personnelNo}/account-links` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPersonnelController |
| POST | `/biz/personnel/{personnelNo}/assignments` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPersonnelController |
| POST | `/biz/personnel/{personnelNo}/status-changes` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizPersonnelController |

### pickable-props（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/pickable-props` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecTemplateController |

### pickup（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/pickup/arrived` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| GET | `/biz/pickup/orders` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| GET | `/biz/pickup/overview` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| GET | `/biz/pickup/picking` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| POST | `/biz/pickup/verify` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| POST | `/biz/pickup/verify/batch` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| GET | `/biz/pickup/verify/search` | `@perm.canBiz('biz:verify')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| POST | `/biz/pickup/{orderNo}/report` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |

### pickup-points（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/pickup-points` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizPickupPointController |
| GET | `/biz/pickup-points/candidates` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizPickupPointController |

### plan（12）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/plan` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanController |
| GET | `/biz/plan/purchases` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| POST | `/biz/plan/purchases` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| GET | `/biz/plan/purchases/offers` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| GET | `/biz/plan/purchases/{orderNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| POST | `/biz/plan/purchases/{orderNo}/cancel` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| GET | `/biz/plan/purchases/{orderNo}/cash-refunds` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizEntityPlanRefundController |
| POST | `/biz/plan/purchases/{orderNo}/claims` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| POST | `/biz/plan/purchases/{orderNo}/evidence` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| POST | `/biz/plan/purchases/{orderNo}/evidence/content` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| GET | `/biz/plan/purchases/{orderNo}/evidence/url` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanPurchaseController |
| POST | `/biz/plan/trial` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizPlanController |

### platform-activity（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/platform-activity` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPlatformActivityController |
| GET | `/biz/platform-activity/{activityNo}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPlatformActivityController |
| POST | `/biz/platform-activity/{activityNo}/enrollment` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPlatformActivityController |
| POST | `/biz/platform-activity/{activityNo}/withdraw` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPlatformActivityController |

### pricing（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/pricing/fee-rules/{ruleNo}` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingFeeRuleController |
| POST | `/biz/pricing/fee-rules/{ruleNo}` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 默认构建 | 已入网关 | BizPricingFeeRuleController |
| GET | `/biz/pricing/fee-scopes/{scopeNo}/adjustments` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingFeeScopeController |
| POST | `/biz/pricing/fee-scopes/{scopeNo}/adjustments/{applicationNo}:apply` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 默认构建 | 已入网关 | BizPricingFeeScopeController |

### pricing-configs（9）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/pricing-configs/initialize` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| GET | `/biz/pricing-configs/{no}/draft` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| PUT | `/biz/pricing-configs/{no}/draft` | `@perm.canBiz('biz:pricing:config:update')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| POST | `/biz/pricing-configs/{no}/preview` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| POST | `/biz/pricing-configs/{no}/publish` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| POST | `/biz/pricing-configs/{no}/reset` | `@perm.canBiz('biz:pricing:config:update')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| GET | `/biz/pricing-configs/{no}/revisions/{revisionNo}` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| POST | `/biz/pricing-configs/{no}/rollback` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |
| POST | `/biz/pricing-configs/{no}/upgrade` | `@perm.canBiz('biz:pricing:config:update')` | 能提前判 | 默认构建 | 已入网关 | BizPricingConfigController |

### pricing-manual-adjustments（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/pricing-manual-adjustments` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |
| GET | `/biz/pricing-manual-adjustments/{no}` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |
| POST | `/biz/pricing-manual-adjustments/{no}:quote` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizPricingManualAdjustmentController |

### pricing-tax-settings（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/pricing-tax-settings` | `@perm.canBiz('biz:pricing:tax:read')` | 能提前判 | 默认构建 | 已入网关 | BizPricingTaxSettingController |
| PUT | `/biz/pricing-tax-settings` | `@perm.canBiz('biz:pricing:tax:update')` | 能提前判 | 默认构建 | 已入网关 | BizPricingTaxSettingController |
| POST | `/biz/pricing-tax-settings/reset` | `@perm.canBiz('biz:pricing:tax:update')` | 能提前判 | 默认构建 | 已入网关 | BizPricingTaxSettingController |
| POST | `/biz/pricing-tax-settings/update` | `@perm.canBiz('biz:pricing:tax:update')` | 能提前判 | 默认构建 | 未部署 | BizPricingTaxSettingController |

### print（70）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/print/adapters` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| GET | `/biz/print/agents` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| POST | `/biz/print/agents` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| GET | `/biz/print/agents/{agentNo}` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| POST | `/biz/print/agents/{agentNo}/credential-rotations` | `@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| POST | `/biz/print/agents/{agentNo}/enrollments` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| POST | `/biz/print/agents/{agentNo}/revocations` | `@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintAgentController |
| GET | `/biz/print/batches/{batchNo}` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| GET | `/biz/print/exports` | `@perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 已入网关 | BizPrintExportController |
| POST | `/biz/print/exports` | `@perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 已入网关 | BizPrintExportController |
| GET | `/biz/print/exports/{exportNo}` | `@perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 已入网关 | BizPrintExportController |
| POST | `/biz/print/exports/{exportNo}/download-grants` | `@perm.canBiz('biz:print:export')` | 能提前判 | 默认构建 | 已入网关 | BizPrintExportController |
| GET | `/biz/print/health` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintMonitorController |
| GET | `/biz/print/invoices/{invoiceNo}/proof-history` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 未部署 | BizPrintJobQueryController |
| GET | `/biz/print/jobs` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| GET | `/biz/print/jobs/{jobNo}` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| GET | `/biz/print/jobs/{jobNo}/attempts` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| POST | `/biz/print/jobs/{jobNo}/cancellations` | `@perm.canBiz('biz:print:submit')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| GET | `/biz/print/jobs/{jobNo}/document` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| POST | `/biz/print/jobs/{jobNo}/extra-copies` | `@perm.canBiz('biz:print:extra')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| POST | `/biz/print/jobs/{jobNo}/manual-confirmations` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| GET | `/biz/print/jobs/{jobNo}/receipts` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| POST | `/biz/print/jobs/{jobNo}/reprints` | `@perm.canBiz('biz:print:reprint')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| POST | `/biz/print/jobs/{jobNo}/result-queries` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| POST | `/biz/print/jobs/{jobNo}/retries` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| POST | `/biz/print/jobs/{jobNo}/stale-releases` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| GET | `/biz/print/monitor/alerts` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 未部署 | BizPrintMonitorController |
| POST | `/biz/print/monitor/alerts/{alertKey}/ack` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 未部署 | BizPrintMonitorController |
| GET | `/biz/print/orders/{orderNo}/summary` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobQueryController |
| GET | `/biz/print/printers` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| GET | `/biz/print/printers/{printerNo}` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| PUT | `/biz/print/printers/{printerNo}` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/connection-changes` | `@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/credential-rotations` | `@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/probes` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/status-changes` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/test-jobs` | `@perm.canBiz('biz:print:device')` | 能提前判 | 默认构建 | 已入网关 | BizPrintDeviceController |
| POST | `/biz/print/printers/{printerNo}/uncertainty-resolutions` | `@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| POST | `/biz/print/reprints` | `@perm.canBiz('biz:print:reprint')` | 能提前判 | 默认构建 | 已入网关 | BizPrintJobCommandController |
| GET | `/biz/print/requests` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRequestController |
| POST | `/biz/print/requests` | `@perm.canBiz('biz:print:submit')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRequestController |
| GET | `/biz/print/requests/{requestNo}` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRequestController |
| POST | `/biz/print/requests/{requestNo}/generation-retries` | `@perm.canBiz('biz:print:resolve')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRequestController |
| GET | `/biz/print/routes` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRouteController |
| POST | `/biz/print/routes` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRouteController |
| GET | `/biz/print/routes/{routeNo}/versions` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRouteController |
| POST | `/biz/print/routes/{routeNo}/versions` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintRouteController |
| POST | `/biz/print/routes/{routeNo}/versions/{versionNo}/dry-run` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 未部署 | BizPrintRouteController |
| POST | `/biz/print/routes/{routeNo}/versions/{versionNo}/publish` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 未部署 | BizPrintRouteController |
| GET | `/biz/print/scene-policies` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSceneController |
| PUT | `/biz/print/scene-policies/{scene}` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSceneController |
| GET | `/biz/print/scenes` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSceneController |
| GET | `/biz/print/scenes/{scene}/examples` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSceneController |
| GET | `/biz/print/scenes/{scene}/fields` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSceneController |
| GET | `/biz/print/simulations` | `@perm.canBiz('biz:print:simulate')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSimulationController |
| POST | `/biz/print/simulations` | `@perm.canBiz('biz:print:simulate')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSimulationController |
| GET | `/biz/print/simulations/{simulationNo}` | `@perm.canBiz('biz:print:simulate')` | 能提前判 | 默认构建 | 已入网关 | BizPrintSimulationController |
| POST | `/biz/print/template-resolutions/preview` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintTemplateController |
| GET | `/biz/print/templates` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintTemplateController |
| POST | `/biz/print/templates` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintTemplateController |
| GET | `/biz/print/templates/{templateNo}/versions` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintTemplateController |
| POST | `/biz/print/templates/{templateNo}/versions` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 已入网关 | BizPrintTemplateController |
| PUT | `/biz/print/templates/{templateNo}/versions/{versionNo}` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 未部署 | BizPrintTemplateController |
| POST | `/biz/print/templates/{templateNo}/versions/{versionNo}/preview` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 未部署 | BizPrintTemplateController |
| POST | `/biz/print/templates/{templateNo}/versions/{versionNo}/publish` | `@perm.canBiz('biz:print:config')` | 能提前判 | 默认构建 | 未部署 | BizPrintTemplateController |
| GET | `/biz/print/ticket/list` | `@perm.canBiz('biz:print:read')` | 能提前判 | 默认构建 | 未部署 | BizPrintTicketController |
| POST | `/biz/print/ticket/local/report` | `@perm.canBiz('biz:print:submit')` | 能提前判 | 默认构建 | 未部署 | BizPrintTicketController |
| POST | `/biz/print/ticket/print` | `@perm.canBiz('biz:print:submit')` | 能提前判 | 默认构建 | 未部署 | BizPrintTicketController |
| POST | `/biz/print/ticket/reprint` | `@perm.canBiz('biz:print:reprint')` | 能提前判 | 默认构建 | 未部署 | BizPrintTicketController |

### push-token（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/push-token` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPushTokenController |
| POST | `/biz/push-token/unregister` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPushTokenController |

### qualifications（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/qualifications` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/qualifications/recognize` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizCertController |
| POST | `/biz/qualifications/save` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |

### quote（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/quote/{quoteNo}/revise` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizQuoteController |

### realtime（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/realtime/ack` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 未部署 | BizRealtimeController |
| POST | `/biz/realtime/stream` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 未部署 | BizRealtimeController |

### regions（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/regions` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizRegionController |
| POST | `/biz/regions/parse` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizRegionController |
| GET | `/biz/regions/path` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizRegionController |
| GET | `/biz/regions/search` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizRegionController |
| GET | `/biz/regions/villages` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizRegionController |

### register（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/register/hold-claims` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizHoldController |
| POST | `/biz/register/hold-payments` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizHoldController |
| POST | `/biz/register/hold-releases` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizHoldController |
| GET | `/biz/register/holds` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizHoldController |
| POST | `/biz/register/holds` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizHoldController |
| GET | `/biz/register/products` | `@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizRegisterController |

### report（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/report/daily` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 未部署 | BizReportController |
| GET | `/biz/report/goods` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 未部署 | BizReportController |
| GET | `/biz/report/monthly` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 未部署 | BizReportController |

### review（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/review` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizReviewController |
| GET | `/biz/review/appeals` | `@perm.canBiz('biz:review')` | 能提前判 | 默认构建 | 已入网关 | BizReviewController |
| POST | `/biz/review/replies` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizReviewController |
| GET | `/biz/review/{reviewNo}` | `@perm.canBiz('biz:review')` | 能提前判 | 默认构建 | 已入网关 | BizReviewController |
| POST | `/biz/review/{reviewNo}/appeal` | `@perm.canBiz('biz:review')` | 能提前判 | 默认构建 | 已入网关 | BizReviewController |
| POST | `/biz/review/{reviewNo}/reply` | `@perm.canBiz('biz:review')` | 能提前判 | 默认构建 | 已入网关 | BizReviewController |

### role（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/role` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/role/delete` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/role/{roleCode}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/role/{roleCode}/delete` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |

### role-perms（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/role-perms` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |

### role-template（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/role-template/adopt` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizRoleTemplateController |
| POST | `/biz/role-template/apply` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizRoleTemplateController |
| GET | `/biz/role-template/diff` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizRoleTemplateController |

### role-templates（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/role-templates` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizRoleTemplateController |

### sku-identity（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/sku-identity/barcode` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSkuIdentityController |
| POST | `/biz/sku-identity/barcode/delete` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizSkuBarcodeController |
| GET | `/biz/sku-identity/barcode/list` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizSkuBarcodeController |
| POST | `/biz/sku-identity/barcode/primary/update` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 未部署 | BizSkuBarcodeController |
| GET | `/biz/sku-identity/export` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSkuIdentityController |
| POST | `/biz/sku-identity/import` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSkuIdentityController |
| POST | `/biz/sku-identity/import/plan` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSkuIdentityController |
| GET | `/biz/sku-identity/lookup` | `@perm.memberOfSelectedStore(#store) and @perm.canAnyBiz('biz:order:create','biz:goods','biz:stock')` | 留给入口判 | 默认构建 | 未部署 | BizSkuBarcodeController |

### space（9）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/space/entities` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| DELETE | `/biz/space/grant` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/space/grant-command` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/space/grant-options` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| POST | `/biz/space/grant/delete` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| POST | `/biz/space/grants` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/space/recipients` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/space/resources` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |
| GET | `/biz/space/stores` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizManagementController |

### spec-dims（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/spec-dims` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecDimController |
| POST | `/biz/spec-dims` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecDimController |
| GET | `/biz/spec-dims/{dimNo}/values` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecDimController |

### spec-override（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/spec-override/{categoryNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizMySpecDimController |

### spec-props（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/spec-props` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecTemplateController |

### spec-templates（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/spec-templates` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecTemplateController |
| POST | `/biz/spec-templates` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecTemplateController |

### spec-values（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/spec-values` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecDimController |

### spu-std（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/spu-std` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsQueryController |

### staff（15）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/staff` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/staff` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/staff/contact` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/login` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| GET | `/biz/staff/logs` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/staff/me/contact` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/me/password` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/next-employee-code` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/password` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/password-target` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/status` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/store` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/temp-password` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStaffController |
| POST | `/biz/staff/{mchAccountNo}/status` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/staff/{mchAccountNo}/store` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |

### store（68）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/store` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store/announcement` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store/announcement/recent/remove` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/store/categories` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| POST | `/biz/store/categories` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| POST | `/biz/store/chain-changes` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/store/chain-changes/check` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizChainController |
| POST | `/biz/store/chain-invitations/accept` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreChainInvitationController |
| POST | `/biz/store/chain-invitations/decline` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreChainInvitationController |
| GET | `/biz/store/context` | `@perm.memberOfSelectedStore(#storeNo?:#selected)` | 留给入口判 | 默认构建 | 未部署 | BizFoundationController |
| POST | `/biz/store/create` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store/default` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| POST | `/biz/store/entity` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStoreEntityController |
| GET | `/biz/store/entity/relink-check` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStoreEntityController |
| GET | `/biz/store/fulfillment` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizStoreFulfillmentController |
| PUT | `/biz/store/fulfillment` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizStoreFulfillmentController |
| POST | `/biz/store/fulfillment/update` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizStoreFulfillmentController |
| GET | `/biz/store/list` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/store/pay-setting` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizStorePayController |
| PUT | `/biz/store/pay-setting` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStorePayController |
| POST | `/biz/store/pay-setting/update` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStorePayController |
| POST | `/biz/store/payment` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| GET | `/biz/store/photo/preview` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStorePhotoController |
| GET | `/biz/store/photos` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStorePhotoController |
| POST | `/biz/store/photos` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStorePhotoController |
| GET | `/biz/store/plan-status` | `@perm.memberOfSelectedStore(#store)` | 留给入口判 | 默认构建 | 未部署 | BizFoundationController |
| GET | `/biz/store/poster` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |
| GET | `/biz/store/qrcode` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizPickupController |
| POST | `/biz/store/rename` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| POST | `/biz/store/scope-preview` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| GET | `/biz/store/settings` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoreSettingsController |
| POST | `/biz/store/settings/basic` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStoreSettingsController |
| POST | `/biz/store/settings/contact` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStoreSettingsController |
| POST | `/biz/store/settings/hours` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizStoreSettingsController |
| GET | `/biz/store/share-kit` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |
| PUT | `/biz/store/ship-setting` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStoreShipController |
| POST | `/biz/store/ship-setting/update` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizStoreShipController |
| POST | `/biz/store/slug` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| GET | `/biz/store/snapshots/beauty-products` | `@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreSyncController |
| GET | `/biz/store/snapshots/beauty-services` | `@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreSyncController |
| GET | `/biz/store/snapshots/dine-menu` | `@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreSyncController |
| GET | `/biz/store/snapshots/members` | `@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreSyncController |
| GET | `/biz/store/staff-roster` | `@perm.memberOfSelectedStore(#store)` | 留给入口判 | 默认构建 | 未部署 | BizStoreSyncController |
| POST | `/biz/store/status` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizMerchantController |
| GET | `/biz/store/{storeNo}/categories` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store/{storeNo}/categories` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizMerchantController |
| POST | `/biz/store/{storeNo}/entity` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStoreEntityController |
| GET | `/biz/store/{storeNo}/entity/relink-check` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStoreEntityController |
| GET | `/biz/store/{storeNo}/freight-template` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizExpressController |
| GET | `/biz/store/{storeNo}/offline-sale` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizOfflineSaleController |
| POST | `/biz/store/{storeNo}/offline-sale` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizOfflineSaleController |
| POST | `/biz/store/{storeNo}/offline-sale/{docNo}/revoke` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizOfflineSaleController |
| GET | `/biz/store/{storeNo}/sell-rules` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| PUT | `/biz/store/{storeNo}/sell-rules` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/ship-setting` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizStoreShipController |
| GET | `/biz/store/{storeNo}/stock-alignment` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| POST | `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| POST | `/biz/store/{storeNo}/stock-alignment/confirm` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| POST | `/biz/store/{storeNo}/stock-alignment/preview` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/stock-overview` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| POST | `/biz/store/{storeNo}/stock-overview/batch` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| POST | `/biz/store/{storeNo}/stock-reconcile` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/stock-reconcile/records` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/stock-reconcile/{operationNo}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| GET | `/biz/store/{storeNo}/stock-sync` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |
| PUT | `/biz/store/{storeNo}/stock-sync` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizStockSyncController |

### store-order（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/store-order/quote/confirm` | `@perm.canBiz('biz:order:create')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderQuoteController |
| POST | `/biz/store-order/quote/create` | `@perm.canBiz('biz:order:create')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderQuoteController |
| GET | `/biz/store-order/quote/get` | `@perm.canBiz('biz:order:create')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderQuoteController |

### store-orders（17）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/store-orders` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderController |
| POST | `/biz/store-orders/collections` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderCollectionController |
| POST | `/biz/store-orders/offline-import` | `@perm.canBiz('biz:order:create')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderController |
| GET | `/biz/store-orders/refund` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderRefundController |
| POST | `/biz/store-orders/refunds` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderRefundController |
| POST | `/biz/store-orders/refunds/get` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderRefundController |
| POST | `/biz/store-orders/refunds/preview` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderRefundController |
| GET | `/biz/store-orders/{storeOrderNo}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderController |
| POST | `/biz/store-orders/{storeOrderNo}/cancel` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderController |
| PUT | `/biz/store-orders/{storeOrderNo}/invoice-data` | `@perm.canBiz('biz:invoice:issue')` | 能提前判 | 默认构建 | 未部署 | BizStoreOrderController |
| GET | `/biz/store-orders/{storeOrderNo}/terminal-payments` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderTerminalPaymentController |
| POST | `/biz/store-orders/{storeOrderNo}/terminal-payments` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderTerminalPaymentController |
| GET | `/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderTerminalPaymentController |
| POST | `/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizStoreOrderTerminalPaymentController |
| POST | `/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderTerminalRefundController |
| POST | `/biz/store-orders/{storeOrderNo}/terminal-refunds` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderTerminalRefundController |
| GET | `/biz/store-orders/{storeOrderNo}/terminal-refunds/{refundAttemptNo}` | 商家身份 | 只要求登录 | 默认构建 | 未部署 | BizStoreOrderTerminalRefundController |

### store-sales-catalog（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/store-sales-catalog` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizStoreSalesCatalogController |
| POST | `/biz/store-sales-catalog/versions` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizStoreSalesCatalogController |

### store-spec-dims（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/store-spec-dims` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizSpecDimController |

### stores（42）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/stores/mine` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizEntityController |
| GET | `/biz/stores/{storeNo}/appointment-slots` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizStoreFulfillmentController |
| POST | `/biz/stores/{storeNo}/appointment-slots` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizStoreFulfillmentController |
| POST | `/biz/stores/{storeNo}/channel-after-sale-decisions` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 未部署 | BizChannelAfterSaleDecisionController |
| POST | `/biz/stores/{storeNo}/channel-after-sale-decisions/release-unissued` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 默认构建 | 未部署 | BizChannelAfterSaleDecisionController |
| GET | `/biz/stores/{storeNo}/channel-order-policies` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizChannelOrderPolicyController |
| GET | `/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizChannelOrderPolicyController |
| POST | `/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 未部署 | BizChannelOrderPolicyController |
| POST | `/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}/enabled` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 未部署 | BizChannelOrderPolicyController |
| GET | `/biz/stores/{storeNo}/context` | `@perm.memberOfSelectedStore(#storeNo)` | 留给入口判 | 默认构建 | 已入网关 | BizFoundationController |
| GET | `/biz/stores/{storeNo}/end-access` | `@perm.canBiz(@commerceRoutePolicy.entryDuty(#endCode))` | 留给入口判 | 默认构建 | 已入网关 | CommerceEndController |
| POST | `/biz/stores/{storeNo}/end-sessions` | `@perm.canBiz(@commerceRoutePolicy.entryDuty(#body.endCode()))` | 留给入口判 | 默认构建 | 已入网关 | CommerceEndController |
| GET | `/biz/stores/{storeNo}/entitlements` | `@perm.memberOfSelectedStore(#storeNo)` | 留给入口判 | 默认构建 | 已入网关 | BizFoundationController |
| GET | `/biz/stores/{storeNo}/features` | `@perm.memberOfSelectedStore(#storeNo)` | 留给入口判 | 默认构建 | 已入网关 | BizStoreFeatureController |
| GET | `/biz/stores/{storeNo}/fulfillment/{channel}/impact` | `@perm.canBiz('biz:store')` | 能提前判 | 默认构建 | 已入网关 | BizGoodsShelfController |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/cash-refunds` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/url` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/quotes` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| POST | `/biz/stores/{storeNo}/mall/offline/upgrade-quotes` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceOfflineBuyerHttpController |
| GET | `/biz/stores/{storeNo}/mall/orders` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| GET | `/biz/stores/{storeNo}/mall/orders/{orderNo}` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/cancel` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| GET | `/biz/stores/{storeNo}/mall/orders/{orderNo}/payments` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/payments` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/payments/refresh` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/refund-previews` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/refunds` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| GET | `/biz/stores/{storeNo}/mall/products` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceStorefrontHttpController |
| POST | `/biz/stores/{storeNo}/mall/quotes` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/mall/upgrade-quotes` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | CommerceBuyerMallHttpController |
| POST | `/biz/stores/{storeNo}/members` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizMemberScopeController |
| GET | `/biz/stores/{storeNo}/operating-context` | 商家身份 | 只要求登录 | 默认构建 | 已入网关 | BizStoreOperatingContextController |
| GET | `/biz/stores/{storeNo}/pos/access` | `@perm.canBiz('biz:receive')` | 能提前判 | 默认构建 | 已入网关 | CommerceEndController |
| GET | `/biz/stores/{storeNo}/receivables/{bizNo}` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizReceivableController |
| GET | `/biz/stores/{storeNo}/subscription` | `@perm.memberOfSelectedStore(#storeNo)` | 留给入口判 | 默认构建 | 已入网关 | BizFoundationController |

### unified-activity（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/unified-activity/get` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizVersionedActivityController |
| GET | `/biz/unified-activity/list` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizVersionedActivityController |
| POST | `/biz/unified-activity/publish` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizVersionedActivityController |
| POST | `/biz/unified-activity/status/update` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizVersionedActivityController |
| POST | `/biz/unified-activity/update` | `@perm.canBiz('biz:campaign')` | 能提前判 | 默认构建 | 未部署 | BizVersionedActivityController |

### x/commerce/account-operations（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/account-operations` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizAccountOperationController |
| GET | `/biz/x/commerce/account-operations/{operationNo}/attempts` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizAccountOperationController |
| POST | `/biz/x/commerce/account-operations/{operationNo}:recover` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizAccountOperationController |
| POST | `/biz/x/commerce/account-operations/{operationNo}:refresh` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizAccountOperationController |

### x/commerce/accounts（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/accounts` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAccountController |
| POST | `/biz/x/commerce/accounts` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAccountController |
| GET | `/biz/x/commerce/accounts/{accountNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAccountController |
| GET | `/biz/x/commerce/accounts/{accountNo}/authorization-revisions` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAuthorizationController |
| POST | `/biz/x/commerce/accounts/{accountNo}/statement-imports` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatementController |
| GET | `/biz/x/commerce/accounts/{accountNo}/statements` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatementController |
| POST | `/biz/x/commerce/accounts/{accountNo}:authorize` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAuthorizationController |
| POST | `/biz/x/commerce/accounts/{accountNo}:revoke` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAuthorizationController |

### x/commerce/after-sales（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/after-sales/{caseNo}` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAfterSaleController |
| POST | `/biz/x/commerce/after-sales/{caseNo}:apply-decision` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAfterSaleController |

### x/commerce/catalog-scopes（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/catalog-scopes/{scopeNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizCatalogScopeController |
| PUT | `/biz/x/commerce/catalog-scopes/{scopeNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizCatalogScopeController |
| GET | `/biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncPolicyController |
| PUT | `/biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncPolicyController |
| POST | `/biz/x/commerce/catalog-scopes/{scopeNo}:preview` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizCatalogPreviewController |

### x/commerce/connections（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/connections/{connectionNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |
| PUT | `/biz/x/commerce/connections/{connectionNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |
| POST | `/biz/x/commerce/connections/{connectionNo}:set-status` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |
| POST | `/biz/x/commerce/connections/{connectionNo}:verify` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |

### x/commerce/inbound-events（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/inbound-events/{eventNo}/receipts` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizInboundEventController |
| POST | `/biz/x/commerce/inbound-events/{eventNo}:recover` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizInboundEventController |

### x/commerce/operations（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/operations/{operationNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOperationController |
| GET | `/biz/x/commerce/operations/{operationNo}/attempts` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizStoreOperationController |
| POST | `/biz/x/commerce/operations/{operationNo}:recover` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizStoreOperationController |
| POST | `/biz/x/commerce/operations/{operationNo}:refresh` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizStoreOperationController |

### x/commerce/orders（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/orders/{channelOrderNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| GET | `/biz/x/commerce/orders/{channelOrderNo}/fulfillments` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelFulfillmentController |
| GET | `/biz/x/commerce/orders/{channelOrderNo}/lines` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| GET | `/biz/x/commerce/orders/{channelOrderNo}/revisions` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| POST | `/biz/x/commerce/orders/{channelOrderNo}:accept` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| POST | `/biz/x/commerce/orders/{channelOrderNo}:recover-import` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| POST | `/biz/x/commerce/orders/{channelOrderNo}:refresh` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| POST | `/biz/x/commerce/orders/{channelOrderNo}:reject` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |

### x/commerce/providers（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/providers` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelProviderController |
| GET | `/biz/x/commerce/providers/{providerNo}/profiles` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelProviderController |

### x/commerce/redemptions（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/redemptions/{redemptionNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelRedemptionController |
| POST | `/biz/x/commerce/redemptions/{redemptionNo}:reverse` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelRedemptionController |

### x/commerce/resource-mappings（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/commerce/resource-mappings` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizResourceMappingController |
| PUT | `/biz/x/commerce/resource-mappings/{mappingNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizResourceMappingController |
| GET | `/biz/x/commerce/resource-mappings/{mappingNo}/revisions` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizResourceMappingController |

### x/commerce/stores（21）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/stores/{storeNo}/after-sales` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAfterSaleController |
| GET | `/biz/x/commerce/stores/{storeNo}/catalog-scopes` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizCatalogScopeController |
| POST | `/biz/x/commerce/stores/{storeNo}/catalog-scopes` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizCatalogScopeController |
| GET | `/biz/x/commerce/stores/{storeNo}/connections` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |
| POST | `/biz/x/commerce/stores/{storeNo}/connections` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelConnectionController |
| POST | `/biz/x/commerce/stores/{storeNo}/fulfillment-publications` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelFulfillmentController |
| GET | `/biz/x/commerce/stores/{storeNo}/inbound-events` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizInboundEventController |
| GET | `/biz/x/commerce/stores/{storeNo}/integration-health` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatisticsController |
| GET | `/biz/x/commerce/stores/{storeNo}/operations` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizStoreOperationController |
| GET | `/biz/x/commerce/stores/{storeNo}/orders` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelOrderController |
| POST | `/biz/x/commerce/stores/{storeNo}/redemption-previews` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelRedemptionController |
| POST | `/biz/x/commerce/stores/{storeNo}/redemptions` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelRedemptionController |
| GET | `/biz/x/commerce/stores/{storeNo}/resource-mappings` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizResourceMappingController |
| GET | `/biz/x/commerce/stores/{storeNo}/statement-lines` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatementController |
| GET | `/biz/x/commerce/stores/{storeNo}/statistics/order-imports` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatisticsController |
| GET | `/biz/x/commerce/stores/{storeNo}/statistics/providers` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatisticsController |
| GET | `/biz/x/commerce/stores/{storeNo}/statistics/sync` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelStatisticsController |
| POST | `/biz/x/commerce/stores/{storeNo}/stock-publications` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAvailabilityController |
| POST | `/biz/x/commerce/stores/{storeNo}/store-publications` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizChannelAvailabilityController |
| GET | `/biz/x/commerce/stores/{storeNo}/sync-runs` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncRunController |
| POST | `/biz/x/commerce/stores/{storeNo}/sync-runs` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncRunController |

### x/commerce/sync-runs（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/commerce/sync-runs/{runNo}` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncRunController |
| GET | `/biz/x/commerce/sync-runs/{runNo}/items` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncRunController |
| POST | `/biz/x/commerce/sync-runs/{runNo}:cancel-queued` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-commerce-integration | 未部署 | BizSyncRunController |

## 餐饮（259）

网关判权：能提前判 259。构建：插件 shop-industry-food 259。生产：未部署 259。

### x/food/batch（9）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/batch/cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOrderBatchController |
| POST | `/biz/x/food/batch/confirm-packing` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningHandoverController |
| POST | `/biz/x/food/batch/custody-receipt/list` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningHandoverController |
| POST | `/biz/x/food/batch/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOrderBatchController |
| POST | `/biz/x/food/batch/handover` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningHandoverController |
| POST | `/biz/x/food/batch/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningBatchQueryController |
| POST | `/biz/x/food/batch/pickup-verification/get` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningPickupVerificationController |
| POST | `/biz/x/food/batch/place` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOrderBatchController |
| POST | `/biz/x/food/batch/verify-pickup` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningPickupVerificationController |

### x/food/batches（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/batches/{batchNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOrderBatchController |
| POST | `/biz/x/food/batches/{batchNo}/business-returns` | `@perm.canAnyBiz('biz:aftersale','biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnController |
| GET | `/biz/x/food/batches/{batchNo}/custody-receipts` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningHandoverController |
| POST | `/biz/x/food/batches/{batchNo}:handover` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningHandoverController |

### x/food/bottle-custody（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/bottle-custody` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBottleCustodyController |
| POST | `/biz/x/food/bottle-custody` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBottleCustodyController |
| GET | `/biz/x/food/bottle-custody/{custodyNo}` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBottleCustodyController |
| GET | `/biz/x/food/bottle-custody/{custodyNo}/movements` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBottleCustodyController |
| POST | `/biz/x/food/bottle-custody/{custodyNo}/withdrawals` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBottleCustodyController |

### x/food/bundles（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/x/food/bundles/{skuNo}/definition` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBundleController |

### x/food/business-days（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/business-days/{date}:open` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/business-operations（43）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/business-operations/businessOperations/accept` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/cases` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/evidence` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/handover` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/openCase` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/propose` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/recoverCase` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/businessOperations/resolveCase` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/currentLineOwner` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/freeze` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/moveBatches` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/moveLines` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/previewReceivable` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/release` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/releaseService` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/checkCollaboration/sourceHash` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/foodFeeSource/bind` | `@perm.canBiz('biz:pricing:config:publish')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/foodFeeSource/bindings` | `@perm.canBiz('biz:pricing:config:read')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/queueNotification/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/queueNotification/recover` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/reservationPreorder/cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/reservationPreorder/convert` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/reservationPreorder/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/reservationPreorder/prepareCart` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/reservationPreorder/save` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/admit` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/attendees` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/bindBatch` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/book` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/enter` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/exit` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/leave` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/noShow` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/registerOrganization` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceForm/revise` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceSlot/create` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceSlot/dispatchDue` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceSlot/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceSlot/reserve` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |
| POST | `/biz/x/food/business-operations/serviceSlot/transition` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessOperationsController |

### x/food/business-returns（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/business-returns/{returnNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnController |
| GET | `/biz/x/food/business-returns/{returnNo}/approval` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnApprovalController |
| POST | `/biz/x/food/business-returns/{returnNo}:approve` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnApprovalController |
| POST | `/biz/x/food/business-returns/{returnNo}:cancel` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnController |
| POST | `/biz/x/food/business-returns/{returnNo}:link-replacement` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnApprovalController |

### x/food/cart（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/cart/archive` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| POST | `/biz/x/food/cart/archive-line` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| POST | `/biz/x/food/cart/create` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| POST | `/biz/x/food/cart/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| POST | `/biz/x/food/cart/replace-line` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |

### x/food/cart-delivery（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/cart-delivery/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningDeliveryController |
| POST | `/biz/x/food/cart-delivery/save` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningDeliveryController |

### x/food/carts（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/x/food/carts/{cartNo}/lines/{sourceLineRef}` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| POST | `/biz/x/food/carts/{cartNo}:archive` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |

### x/food/check（11）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/check/action/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckActionController |
| POST | `/biz/x/food/check/clear` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/combine-tables` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/line/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/open` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/check/print` | `@perm.canBiz('biz:print:submit')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckPrintController |
| POST | `/biz/x/food/check/seat/update` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckSeatController |
| POST | `/biz/x/food/check/stream` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckStreamController |
| POST | `/biz/x/food/check/transfer` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |

### x/food/checks（13）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/checks/checkout` | `@perm.canBiz('biz:order:create')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizSettlementController |
| GET | `/biz/x/food/checks/{checkNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/checks/{checkNo}/business-share-plans` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessShareController |
| GET | `/biz/x/food/checks/{checkNo}/business-share-plans/{planNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessShareController |
| POST | `/biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessShareController |
| POST | `/biz/x/food/checks/{checkNo}/business-share-plans/{planNo}:confirm` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessShareController |
| GET | `/biz/x/food/checks/{checkNo}/courses` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCourseController |
| POST | `/biz/x/food/checks/{checkNo}/courses` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCourseController |
| GET | `/biz/x/food/checks/{checkNo}/lines` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| PUT | `/biz/x/food/checks/{checkNo}/seats` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckSeatController |
| GET | `/biz/x/food/checks/{checkNo}/tender` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTenderController |
| POST | `/biz/x/food/checks/{checkNo}:clear` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/checks/{checkNo}:transfer` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |

### x/food/closes（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/closes/{closeNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |
| GET | `/biz/x/food/closes/{closeNo}/exceptions` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |
| POST | `/biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:approve-carry` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |
| POST | `/biz/x/food/closes/{closeNo}/exceptions/{exceptionNo}:propose-carry` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/closes:adjust（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/closes:adjust` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/closes:preview（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/closes:preview` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/closes:sign（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/closes:sign` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/config-revisions（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/config-revisions` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |
| POST | `/biz/x/food/config-revisions/{revisionNo}:republish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |

### x/food/courses（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/courses/{courseNo}:act` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCourseController |
| POST | `/biz/x/food/courses/{courseNo}:fire` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCourseController |

### x/food/devices（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/devices` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodKdsController |
| POST | `/biz/x/food/devices` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodKdsController |
| PUT | `/biz/x/food/devices/{deviceNo}/stations` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodKdsController |
| POST | `/biz/x/food/devices/{deviceNo}/voice:acknowledge` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodStationRuntimeController |
| POST | `/biz/x/food/devices/{deviceNo}/voice:claim` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodStationRuntimeController |
| POST | `/biz/x/food/devices/{deviceNo}:status` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodKdsController |

### x/food/dining-device（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/dining-device/get` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |
| POST | `/biz/x/food/dining-device/register` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |
| POST | `/biz/x/food/dining-device/revoke` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |

### x/food/kitchen-stream（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/kitchen-stream` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodKdsController |

### x/food/menu-channel-bindings（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/menu-channel-bindings/{bindingNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuChannelBindingController |
| PUT | `/biz/x/food/menu-channel-bindings/{bindingNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuChannelBindingController |

### x/food/menus（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/x/food/menus/{menuNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |
| PUT | `/biz/x/food/menus/{menuNo}/definition` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |
| POST | `/biz/x/food/menus/{menuNo}:disable` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |

### x/food/modifiers（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/x/food/modifiers/{modifierNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizModifierController |
| POST | `/biz/x/food/modifiers/{modifierNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |

### x/food/notice（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/notice/acknowledge` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodNoticeController |
| POST | `/biz/x/food/notice/claim` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodNoticeController |

### x/food/notice-rule（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/notice-rule/get` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodNoticeController |
| POST | `/biz/x/food/notice-rule/save` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodNoticeController |

### x/food/operating-reports（7）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/operating-reports/exports` | `@perm.canBiz('biz:finance') and @perm.canBiz('biz:report:export')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportExportController |
| GET | `/biz/x/food/operating-reports/exports/{exportNo}` | `@perm.canBiz('biz:finance') and @perm.canBiz('biz:report:export')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportExportController |
| GET | `/biz/x/food/operating-reports/exports/{exportNo}/download` | `@perm.canBiz('biz:finance') and @perm.canBiz('biz:report:export')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportExportController |
| GET | `/biz/x/food/operating-reports/inventory/realtime` | `@perm.canBiz('biz:finance') and @perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportController |
| GET | `/biz/x/food/operating-reports/metrics` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportController |
| GET | `/biz/x/food/operating-reports/realtime` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportController |
| GET | `/biz/x/food/operating-reports/{view:daily|period|trend|payments|discounts|refunds|profit|rankings|inventory|health}` | `@perm.canBiz('biz:finance')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReportController |

### x/food/option-groups（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/x/food/option-groups/{groupNo}/items` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOptionGroupController |

### x/food/party（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/party/create` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |
| POST | `/biz/x/food/party/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |
| POST | `/biz/x/food/party/revoke` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningIdentityController |

### x/food/production-events（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/production-events/{eventNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |
| POST | `/biz/x/food/production-events/{eventNo}:consume` | `@perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |
| POST | `/biz/x/food/production-events/{eventNo}:reverse` | `@perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |

### x/food/production-tasks（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/production-tasks/{taskNo}:adjust` | `@perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |

### x/food/queue-tickets（8）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/queue-tickets` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| GET | `/biz/x/food/queue-tickets/{ticketNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets/{ticketNo}:call` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets/{ticketNo}:cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets/{ticketNo}:no-show` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets/{ticketNo}:recover-seating` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |
| POST | `/biz/x/food/queue-tickets/{ticketNo}:seat` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |

### x/food/queue-tickets:call-next（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/queue-tickets:call-next` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizQueueController |

### x/food/quotes（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/quotes/{quoteNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningPricingController |
| POST | `/biz/x/food/quotes/{quoteNo}:confirm` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningPricingController |

### x/food/recipes（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/recipes/{recipeNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizRecipeController |
| PUT | `/biz/x/food/recipes/{recipeNo}/definition` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizRecipeController |
| POST | `/biz/x/food/recipes/{recipeNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |

### x/food/reports（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/reports/business-day` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessCloseController |

### x/food/reservations（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/reservations/{reservationNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| POST | `/biz/x/food/reservations/{reservationNo}:arrive` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| POST | `/biz/x/food/reservations/{reservationNo}:cancel` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| POST | `/biz/x/food/reservations/{reservationNo}:change` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| POST | `/biz/x/food/reservations/{reservationNo}:no-show` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |

### x/food/return（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/return/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnController |
| POST | `/biz/x/food/return/refund/retry` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnApprovalController |
| POST | `/biz/x/food/return/reject` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBusinessReturnController |

### x/food/returns（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/returns/{returnNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningReturnController |
| GET | `/biz/x/food/returns/{returnNo}/kitchen` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenReturnController |
| POST | `/biz/x/food/returns/{returnNo}/kitchen` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenReturnController |

### x/food/service-entitlements（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/service-entitlements/banquet-plan` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |
| POST | `/biz/x/food/service-entitlements/confirm-attendance` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |
| POST | `/biz/x/food/service-entitlements/consume` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |
| POST | `/biz/x/food/service-entitlements/extend` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |
| POST | `/biz/x/food/service-entitlements/grant` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |
| POST | `/biz/x/food/service-entitlements/list` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceEntitlementController |

### x/food/session（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/session/authorize` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableTokenController |
| POST | `/biz/x/food/session/reject` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableTokenController |
| POST | `/biz/x/food/session/waiting/list` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableTokenController |

### x/food/settlements（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/settlements/{settlementNo}` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizSettlementController |

### x/food/stations（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/stations/{stationNo}/runtime` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodStationRuntimeController |
| POST | `/biz/x/food/stations/{stationNo}/runtime` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizFoodStationRuntimeController |

### x/food/store-policy（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/store-policy/create` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStoreOperationPolicyController |
| POST | `/biz/x/food/store-policy/get` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStoreOperationPolicyController |

### x/food/stores（47）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/stores/{storeNo}/batches` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningBatchQueryController |
| POST | `/biz/x/food/stores/{storeNo}/batches` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOrderBatchController |
| GET | `/biz/x/food/stores/{storeNo}/bundles` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBundleController |
| POST | `/biz/x/food/stores/{storeNo}/bundles` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBundleController |
| GET | `/biz/x/food/stores/{storeNo}/bundles/{configNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizBundleController |
| POST | `/biz/x/food/stores/{storeNo}/bundles/{configNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |
| PUT | `/biz/x/food/stores/{storeNo}/calendar/{localDate}` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizServiceCalendarController |
| POST | `/biz/x/food/stores/{storeNo}/carts` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCartController |
| GET | `/biz/x/food/stores/{storeNo}/catalog` | `@perm.canAnyBiz('biz:goods','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCatalogController |
| GET | `/biz/x/food/stores/{storeNo}/checks` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| POST | `/biz/x/food/stores/{storeNo}/checks` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizCheckController |
| GET | `/biz/x/food/stores/{storeNo}/dishes` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDishController |
| GET | `/biz/x/food/stores/{storeNo}/dishes/{goodsNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDishController |
| PUT | `/biz/x/food/stores/{storeNo}/dishes/{goodsNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDishController |
| GET | `/biz/x/food/stores/{storeNo}/kitchen/tasks` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| GET | `/biz/x/food/stores/{storeNo}/menu-channel-bindings` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuChannelBindingController |
| POST | `/biz/x/food/stores/{storeNo}/menu-channel-bindings` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuChannelBindingController |
| GET | `/biz/x/food/stores/{storeNo}/menus` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |
| POST | `/biz/x/food/stores/{storeNo}/menus` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |
| GET | `/biz/x/food/stores/{storeNo}/menus/{configNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizMenuController |
| POST | `/biz/x/food/stores/{storeNo}/menus/{configNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |
| GET | `/biz/x/food/stores/{storeNo}/modifiers` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizModifierController |
| POST | `/biz/x/food/stores/{storeNo}/modifiers` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizModifierController |
| GET | `/biz/x/food/stores/{storeNo}/option-groups` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOptionGroupController |
| POST | `/biz/x/food/stores/{storeNo}/option-groups` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOptionGroupController |
| GET | `/biz/x/food/stores/{storeNo}/option-groups/{configNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizOptionGroupController |
| POST | `/biz/x/food/stores/{storeNo}/option-groups/{configNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |
| GET | `/biz/x/food/stores/{storeNo}/policy` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStoreOperationPolicyController |
| GET | `/biz/x/food/stores/{storeNo}/production-consumptions` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |
| GET | `/biz/x/food/stores/{storeNo}/production-pending` | `@perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizProductionConsumptionController |
| POST | `/biz/x/food/stores/{storeNo}/quotes` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizDiningPricingController |
| GET | `/biz/x/food/stores/{storeNo}/recipes` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizRecipeController |
| POST | `/biz/x/food/stores/{storeNo}/recipes` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizRecipeController |
| GET | `/biz/x/food/stores/{storeNo}/reservations` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| POST | `/biz/x/food/stores/{storeNo}/reservations` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizReservationController |
| GET | `/biz/x/food/stores/{storeNo}/sales-restrictions` | `@perm.canAnyBiz('biz:goods','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizSalesRestrictionController |
| POST | `/biz/x/food/stores/{storeNo}/sales-restrictions` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizSalesRestrictionController |
| GET | `/biz/x/food/stores/{storeNo}/sku-routes/{skuNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| PUT | `/biz/x/food/stores/{storeNo}/sku-routes/{skuNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| GET | `/biz/x/food/stores/{storeNo}/stations` | `@perm.canAnyBiz('biz:goods','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| POST | `/biz/x/food/stores/{storeNo}/stations` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| GET | `/biz/x/food/stores/{storeNo}/stations/{configNo}` | `@perm.canAnyBiz('biz:goods','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| PUT | `/biz/x/food/stores/{storeNo}/stations/{configNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizStationController |
| POST | `/biz/x/food/stores/{storeNo}/stations/{configNo}:publish` | `@perm.canBiz('biz:goods')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizConfigRevisionController |
| GET | `/biz/x/food/stores/{storeNo}/table-areas` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableAreaController |
| GET | `/biz/x/food/stores/{storeNo}/tables` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/stores/{storeNo}/tables` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |

### x/food/table（7）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/table/archive` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/table/create` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/table/get` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/table/list` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/table/set-status` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |
| POST | `/biz/x/food/table/share` | `@perm.canBiz('biz:verify')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableSharingController |
| POST | `/biz/x/food/table/update` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableController |

### x/food/table-area（4）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/table-area/create` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableAreaController |
| POST | `/biz/x/food/table-area/list` | `@perm.canAnyBiz('biz:store','biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableAreaController |
| POST | `/biz/x/food/table-area/set-status` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableAreaController |
| POST | `/biz/x/food/table-area/update` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableAreaController |

### x/food/table-operation（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/table-operation/get` | `@perm.canBiz('biz:order:view')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableOperationController |

### x/food/table-token（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/food/table-token/revoke` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableTokenController |
| POST | `/biz/x/food/table-token/rotate` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizTableTokenController |

### x/food/tasks（10）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/food/tasks/{taskNo}/events` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:fire` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:hold` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:loss` | `@perm.canBiz('biz:stock')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:ready` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:remake` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:serve` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:start` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:urge` | `@perm.canBiz('biz:receive')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |
| POST | `/biz/x/food/tasks/{taskNo}:void` | `@perm.canBiz('biz:aftersale')` | 能提前判 | 插件 shop-industry-food | 未部署 | BizKitchenTaskController |

## 服务业（56）

网关判权：只要求登录 41、能提前判 12、留给入口判 3。构建：插件 shop-industry-beauty 56。生产：未部署 56。

### x/beauty/affected-appointment（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/affected-appointment/list` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizScheduleExceptionController |

### x/beauty/appointment（6）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/appointment` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointment/cancellations` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointment/changes` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointment/changes/previews` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointment/no-shows` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointment/work-orders` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |

### x/beauty/appointments（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/appointments` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointments` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |
| POST | `/biz/x/beauty/appointments/previews` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAppointmentController |

### x/beauty/arrival-challenges（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/arrival-challenges` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizArrivalChallengeController |

### x/beauty/arrivals（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/arrivals` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizReceptionController |

### x/beauty/availability（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/availability/queries` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizAvailabilityController |

### x/beauty/guest-registration（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/guest-registration/claims` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizGuestRegistrationController |

### x/beauty/guest-registrations（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/guest-registrations` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizGuestRegistrationController |

### x/beauty/operation（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/operation` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizServiceOperationController |
| POST | `/biz/x/beauty/operation/recoveries` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizServiceOperationController |

### x/beauty/reception-exceptions（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/reception-exceptions` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizReceptionController |

### x/beauty/reports（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/reports/scheduling` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizSchedulingReportController |

### x/beauty/resource（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/resource/create` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |
| GET | `/biz/x/beauty/resource/list` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |
| POST | `/biz/x/beauty/resource/update` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |

### x/beauty/schedule（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/schedule/get` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |
| POST | `/biz/x/beauty/schedule/update` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |

### x/beauty/schedule-board（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/schedule-board/get` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizScheduleBoardController |

### x/beauty/schedule-exception（3）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/schedule-exception/cancel` | ?MANAGE | 留给入口判 | 插件 shop-industry-beauty | 未部署 | BizScheduleExceptionController |
| POST | `/biz/x/beauty/schedule-exception/create` | ?MANAGE | 留给入口判 | 插件 shop-industry-beauty | 未部署 | BizScheduleExceptionController |
| GET | `/biz/x/beauty/schedule-exception/list` | ?MANAGE | 留给入口判 | 插件 shop-industry-beauty | 未部署 | BizScheduleExceptionController |

### x/beauty/service（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/service` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizServiceController |

### x/beauty/service-definitions（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/service-definitions` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizServiceDefinitionController |
| POST | `/biz/x/beauty/service-definitions/versions` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizServiceDefinitionController |

### x/beauty/service-submission（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/service-submission` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizServiceSubmissionController |

### x/beauty/service-task（5）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/service-task/assign` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| GET | `/biz/x/beauty/service-task/assignee-candidate/list` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| GET | `/biz/x/beauty/service-task/extension/get` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/service-task/extension/update` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/service-task/stop` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |

### x/beauty/skill（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/skill/list` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |
| POST | `/biz/x/beauty/skill/update` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStoreResourceController |

### x/beauty/store-policies（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/store-policies` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStorePolicyController |
| POST | `/biz/x/beauty/store-policies/versions` | `@perm.canBiz('biz:store')` | 能提前判 | 插件 shop-industry-beauty | 未部署 | BizStorePolicyController |

### x/beauty/trace（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/trace` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizBusinessTraceController |

### x/beauty/trade-exception（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/trade-exception/list` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizTradeExceptionController |

### x/beauty/walk-ins（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/walk-ins` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizReceptionController |

### x/beauty/work-order（10）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/x/beauty/work-order` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| GET | `/biz/x/beauty/work-order/bill` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/cancel` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/closures` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| GET | `/biz/x/beauty/work-order/my-tasks` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/service-submissions` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/step-completions` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/task-completions` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/task-pauses` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |
| POST | `/biz/x/beauty/work-order/task-starts` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |

### x/beauty/work-order-item（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/work-order-item/create` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |

### x/beauty/work-orders（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/x/beauty/work-orders` | 登录即可 | 只要求登录 | 插件 shop-industry-beauty | 未部署 | BizWorkOrderController |

## 库存（46）

网关判权：能提前判 45、留给入口判 1。构建：默认构建 46。生产：已入网关 45、未部署 1。

### inventory（45）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/inventory/adjust` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/balances` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/category-setting` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizInvManagedController |
| PUT | `/biz/inventory/category-setting/{categoryNo}` | `@perm.canBiz('biz:goods')` | 能提前判 | 默认构建 | 已入网关 | BizInvManagedController |
| POST | `/biz/inventory/counts` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| GET | `/biz/inventory/counts/{no}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| PUT | `/biz/inventory/counts/{no}/lines` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/counts/{no}/post` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/counts/{no}/void` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| GET | `/biz/inventory/cross-store` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/documents` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockReportController |
| GET | `/biz/inventory/export` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizStockReportController |
| GET | `/biz/inventory/food-stock-projections` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizFoodStockProjectionController |
| GET | `/biz/inventory/food-stock-projections/{sourceItemNo}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizFoodStockProjectionController |
| POST | `/biz/inventory/inbounds` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| PUT | `/biz/inventory/inbounds/{no}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/inbounds/{no}/post` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/inbounds/{no}/void` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| GET | `/biz/inventory/item-by-sku` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/items/by-barcode` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/items/{itemId}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/items/{item}/valuation` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizInventoryValuationController |
| POST | `/biz/inventory/items/{item}/valuation` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizInventoryValuationController |
| GET | `/biz/inventory/ledger` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/locations` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizLocationController |
| POST | `/biz/inventory/locations` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizLocationController |
| PUT | `/biz/inventory/locations/{id}/source` | `@perm.canBiz('biz:store:admin')` | 能提前判 | 默认构建 | 已入网关 | BizLocationController |
| POST | `/biz/inventory/outbounds` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/outbounds/{no}/post` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/outbounds/{no}/void` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| GET | `/biz/inventory/pickable` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/report/monthly` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizStockReportController |
| GET | `/biz/inventory/report/ranking` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizStockReportController |
| PUT | `/biz/inventory/safety-stock` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| POST | `/biz/inventory/safety-stock/update` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 未部署 | BizStockController |
| GET | `/biz/inventory/summary` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockController |
| GET | `/biz/inventory/suppliers` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizSupplierController |
| POST | `/biz/inventory/suppliers` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizSupplierController |
| PUT | `/biz/inventory/suppliers/{no}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizSupplierController |
| POST | `/biz/inventory/suppliers/{no}/active` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizSupplierController |
| POST | `/biz/inventory/transfers` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| GET | `/biz/inventory/transfers/{no}` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/transfers/{no}/receive` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/transfers/{no}/ship` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |
| POST | `/biz/inventory/transfers/{no}/void` | `@perm.canBiz('biz:stock')` | 能提前判 | 默认构建 | 已入网关 | BizStockDocController |

### order（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/{subOrderNo}/inventory-trace` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizOrderInventoryTraceController |

## 平台与通用（46）

网关判权：只要求登录 22、留给入口判 12、公开 10、能提前判 2。构建：默认构建 46。生产：已入网关 29、未部署 17。

### auth（31）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/account` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAccountController |
| POST | `/biz/auth/captcha/challenge` | 公开 | 公开 | 默认构建 | 已入网关 | BizCaptchaController |
| POST | `/biz/auth/captcha/verify` | 公开 | 公开 | 默认构建 | 已入网关 | BizCaptchaController |
| POST | `/biz/auth/deregister` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAccountController |
| GET | `/biz/auth/deregister/precheck` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAccountController |
| POST | `/biz/auth/email-otp/send` | 公开 | 公开 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/email/bind` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAccountController |
| POST | `/biz/auth/identities` | 公开 | 公开 | 默认构建 | 已入网关 | BizIdentityController |
| POST | `/biz/auth/identities/enter` | 公开 | 公开 | 默认构建 | 已入网关 | BizIdentityController |
| GET | `/biz/auth/identities/mine` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizIdentityController |
| POST | `/biz/auth/login` | 公开 | 公开 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/logout` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/manager-grants` | `@perm.memberOfSelectedStore(#body.storeNo())` | 留给入口判 | 默认构建 | 未部署 | BizManagerGrantController |
| POST | `/biz/auth/manager-grants/offline` | `@perm.memberOfSelectedStore(#body.storeNo())` | 留给入口判 | 默认构建 | 未部署 | BizManagerGrantController |
| POST | `/biz/auth/otp/send` | 公开 | 公开 | 默认构建 | 已入网关 | BizAuthController |
| GET | `/biz/auth/password` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/password` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/password/reset` | 公开 | 公开 | 默认构建 | 未部署 | BizPasswordResetController |
| POST | `/biz/auth/password/reset/otp` | 公开 | 公开 | 默认构建 | 未部署 | BizPasswordResetController |
| POST | `/biz/auth/phone/change` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizAccountController |
| GET | `/biz/auth/pos-pin` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| PUT | `/biz/auth/pos-pin` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| PUT | `/biz/auth/pos-pin/policy` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| PUT | `/biz/auth/pos-pin/recovery` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| POST | `/biz/auth/pos-pin/recovery/challenges` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| POST | `/biz/auth/pos-pin/recovery/challenges/{challengeId}/verify` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| GET | `/biz/auth/pos-pin/recovery/methods` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| POST | `/biz/auth/pos-pin/verify` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 未部署 | BizPosStaffPinController |
| GET | `/biz/auth/session` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizPaySessionController |
| POST | `/biz/auth/staff-login` | 公开 | 公开 | 默认构建 | 已入网关 | BizAuthController |
| POST | `/biz/auth/verify-password` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizIdentityController |

### dashboard（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/dashboard/stats` | `@perm.canBiz('biz:customer')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |
| GET | `/biz/dashboard/todo` | `@perm.canAnyBiz('biz:order:view','biz:receive','biz:verify','biz:ship','biz:aftersale','biz:review','biz:campaign')` | 能提前判 | 默认构建 | 已入网关 | BizDashboardController |

### notify（10）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| PUT | `/biz/notify/email` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| POST | `/biz/notify/email/update` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizNotifySettingController |
| GET | `/biz/notify/setting` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| PUT | `/biz/notify/setting` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| POST | `/biz/notify/setting/update` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizNotifySettingController |
| PUT | `/biz/notify/sms-phones` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| POST | `/biz/notify/sms-phones/update` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizNotifySettingController |
| PUT | `/biz/notify/wecom` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| POST | `/biz/notify/wecom/test` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizNotifySettingController |
| POST | `/biz/notify/wecom/update` | 登录即可 | 只要求登录 | 默认构建 | 未部署 | BizNotifySettingController |

### roles（2）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| GET | `/biz/roles` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |
| POST | `/biz/roles` | `@apiActionGuard.check()` | 留给入口判 | 默认构建 | 已入网关 | BizStaffController |

### upload（1）

| 方法 | 地址 | 权限要求 | 网关判权 | 构建 | 生产 | 入口类 |
|---|---|---|---|---|---|---|
| POST | `/biz/upload/image` | 登录即可 | 只要求登录 | 默认构建 | 已入网关 | BizUploadController |
