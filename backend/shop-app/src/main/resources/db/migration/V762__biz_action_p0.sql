-- 依赖 V761。仅补缺失的 BIZ 功能点，已有的禁用、失效与人工配置不得重置。
INSERT INTO sys_function_point
(point_code,function_code,name,perm_code,backend_status,ui_ready,ui_kind,point_type,sort,tenant_no,created_at,updated_at)
SELECT v.code,'BIZ_ROLE_PERMS',v.caption,v.code,'IMPLEMENTED',CASE WHEN v.ready='1' THEN 1 ELSE 0 END,
       CASE WHEN v.ready='1' THEN 'INLINE' ELSE 'NONE' END,'ACTION',900,'MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
FROM (
    SELECT 'biz:order:create' code,'门店收银建单' caption,'0' ready
    UNION ALL SELECT 'biz:order:view' code,'看订单与金额' caption,'1' ready
    UNION ALL SELECT 'biz:staff:pwd-reset' code,'重发本店员工临时密码' caption,'1' ready
    UNION ALL SELECT 'biz:store:admin' code,'建店、停用、挂收款号、管员工' caption,'1' ready
    UNION ALL SELECT 'mch:pay:cash:refund' code,'原现金单退款' caption,'1' ready
    UNION ALL SELECT 'mch:pay:collect' code,'代客收款（出动态收款码）' caption,'1' ready
    UNION ALL SELECT 'mch:pay:offline:manage' code,'更正与作废 App 外收款' caption,'0' ready
    UNION ALL SELECT 'mch:pay:order:view' code,'查看本店收款记录（列表与详情）' caption,'0' ready
    UNION ALL SELECT 'mch:pay:refund' code,'发起原路退款' caption,'1' ready
    UNION ALL SELECT 'mch:pay:statement' code,'看本店收款流水' caption,'1' ready
    UNION ALL SELECT 'pay:cash:receive' code,'确认线下实收' caption,'0' ready
) v WHERE NOT EXISTS (SELECT 1 FROM sys_function_point p WHERE p.point_code=v.code);

-- 启动扫描回填 rule_text 及 sys_api_resource_point，动作规则只按稳定的资源 ID 关联。
INSERT INTO sys_api_resource (end_code,method,pattern,source,location,access,handler,status,stale)
SELECT 'biz',v.verb,v.route,'SCAN','LOCAL',v.kind,v.target_handler,'ENABLED',0
FROM (
    SELECT 'GET' verb,'/biz/auth/pos-pin' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#status' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/auth/pos-pin/recovery/methods' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#methods' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/checkout/{operationNo}/offline-receipts/{paymentOperationNo}' route,'ai.neargo.shop.trade.api.biz.BizOfflineReceiptController#find' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order' route,'ai.neargo.shop.trade.api.biz.BizOrderController#orders' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/summary' route,'ai.neargo.shop.trade.api.biz.BizOrderController#summary' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/worklist' route,'ai.neargo.shop.trade.api.biz.BizOrderController#worklist' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}' route,'ai.neargo.shop.trade.api.biz.BizOrderController#detail' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/full' route,'ai.neargo.shop.trade.api.biz.BizOrderController#full' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/inventory-trace' route,'ai.neargo.shop.portal.biz.BizOrderInventoryTraceController#trace' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/logistics-updates' route,'ai.neargo.shop.trade.api.biz.BizOrderController#logisticsUpdates' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/trace' route,'ai.neargo.shop.trade.api.biz.BizOrderController#trace' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/collect-status' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#collectStatus' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/events' route,'ai.neargo.shop.portal.biz.BizPaymentEventsController#events' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/links' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#paymentLinks' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/offline-records' route,'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#list' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/offline-records/summary' route,'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#summary' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#paymentOrders' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders/lookup' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#paymentLookup' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders/{payOrderNo}' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#paymentDetail' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/payment/refund' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#refunds' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/personnel' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#listPersonnel' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/role-perms' route,'ai.neargo.shop.portal.biz.BizStaffController#rolePerms' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/roles' route,'ai.neargo.shop.portal.biz.BizStaffController#roles' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/service-orders/{orderNo}/manual-admission' route,'ai.neargo.shop.trade.api.biz.BizManualServiceAdmissionController#query' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/service-orders/{orderNo}/manual-source' route,'ai.neargo.shop.trade.api.biz.BizManualServiceAdmissionController#source' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/staff' route,'ai.neargo.shop.portal.biz.BizStaffController#staffList' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/staff/logs' route,'ai.neargo.shop.portal.biz.BizStaffController#staffLogs' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderController#get' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderTerminalPaymentController#list' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderTerminalPaymentController#get' target_handler,'POINT' kind
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/beauty-products' route,'ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot' target_handler,'DEFER' kind
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/beauty-services' route,'ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot' target_handler,'DEFER' kind
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/dine-menu' route,'ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot' target_handler,'DEFER' kind
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/members' route,'ai.neargo.shop.portal.biz.BizStoreSyncController#snapshot' target_handler,'DEFER' kind
    UNION ALL SELECT 'GET' verb,'/biz/stores/{storeNo}/receivables/{bizNo}' route,'ai.neargo.shop.portal.biz.pay.BizReceivableController#summary' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/recovery/challenges' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#challenge' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/recovery/challenges/{challengeId}/verify' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#proof' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/verify' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#verify' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/checkout/{operationNo}/offline-receipts' route,'ai.neargo.shop.trade.api.biz.BizOfflineReceiptController#confirm' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/checkout/{operationNo}/offline-receipts/lookup' route,'ai.neargo.shop.trade.api.biz.BizOfflineReceiptController#lookup' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/collection' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#collect' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/links/{payOrderNo}/reissue' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#reissueLink' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/links/{payOrderNo}/void' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#voidLink' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/correct' route,'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#correct' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/refund' route,'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#refundCash' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/void' route,'ai.neargo.shop.trade.api.biz.BizOfflineRecordController#voidRecord' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/orders/{payOrderNo}/query' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#paymentRefresh' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/payment/refund' route,'ai.neargo.shop.portal.biz.pay.BizPaymentController#requestRefund' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#createPersonnel' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/account-links' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#linkPersonnelAccount' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/assignments' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#assignPersonnel' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/status-changes' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#changePersonnelStatus' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/account-links' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#legacyLinkPersonnelAccount' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/assignments' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#legacyAssignPersonnel' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/status-changes' route,'ai.neargo.shop.merchant.api.biz.BizPersonnelController#legacyChangePersonnelStatus' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/role' route,'ai.neargo.shop.portal.biz.BizStaffController#updateRole' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/role/delete' route,'ai.neargo.shop.portal.biz.BizStaffController#deleteRole' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/role/{roleCode}' route,'ai.neargo.shop.portal.biz.BizStaffController#legacyUpdateRole' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/role/{roleCode}/delete' route,'ai.neargo.shop.portal.biz.BizStaffController#legacyDeleteRole' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/roles' route,'ai.neargo.shop.portal.biz.BizStaffController#createRole' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff' route,'ai.neargo.shop.portal.biz.BizStaffController#addStaff' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/contact' route,'ai.neargo.shop.portal.biz.BizStaffController#addContact' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/login' route,'ai.neargo.shop.portal.biz.BizStaffController#updateStaffLogin' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/next-employee-code' route,'ai.neargo.shop.portal.biz.BizStaffController#nextEmployeeCode' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/password' route,'ai.neargo.shop.portal.biz.BizStaffController#resetPassword' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/password-target' route,'ai.neargo.shop.portal.biz.BizStaffController#passwordTarget' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/status' route,'ai.neargo.shop.portal.biz.BizStaffController#setStaffStatus' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/store' route,'ai.neargo.shop.portal.biz.BizStaffController#grantStore' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/temp-password' route,'ai.neargo.shop.portal.biz.BizStaffController#reissueTempPassword' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/{mchAccountNo}/status' route,'ai.neargo.shop.portal.biz.BizStaffController#legacySetStaffStatus' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/staff/{mchAccountNo}/store' route,'ai.neargo.shop.portal.biz.BizStaffController#legacyGrantStore' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/store-orders' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderController#create' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/collections' route,'ai.neargo.shop.portal.biz.pay.BizStoreOrderCollectionController#create' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/cancel' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderController#cancel' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderTerminalPaymentController#create' target_handler,'POINT' kind
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel' route,'ai.neargo.shop.trade.api.biz.BizStoreOrderTerminalPaymentController#cancel' target_handler,'POINT' kind
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#save' target_handler,'POINT' kind
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin/policy' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#setPolicy' target_handler,'POINT' kind
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin/recovery' route,'ai.neargo.shop.portal.biz.BizPosStaffPinController#reset' target_handler,'POINT' kind
) v WHERE NOT EXISTS (SELECT 1 FROM sys_api_resource r
                      WHERE r.end_code='biz' AND r.method=v.verb AND r.pattern=v.route);

-- 每个固定动作只允许一项。组合规则按独立权限码存行，不把请求参数拼入可执行表达式。
INSERT INTO sys_api_action_rule (resource_id,selector,match_value,perm_code,created_by,updated_by)
SELECT r.id,v.mode_key,v.code,v.code,'SYS:V762','SYS:V762'
FROM sys_api_resource r
JOIN (
    SELECT 'GET' verb,'/biz/auth/pos-pin' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/auth/pos-pin/recovery/methods' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/checkout/{operationNo}/offline-receipts/{paymentOperationNo}' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/summary' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/worklist' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/full' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/inventory-trace' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/logistics-updates' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/order/{subOrderNo}/trace' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/collect-status' route,'ANY' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/collect-status' route,'ANY' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/events' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/links' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/offline-records' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/offline-records/summary' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders/lookup' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders/{payOrderNo}' route,'ANY' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/orders/{payOrderNo}' route,'ANY' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/refund' route,'ANY' mode_key,'mch:pay:refund' code
    UNION ALL SELECT 'GET' verb,'/biz/payment/refund' route,'ANY' mode_key,'mch:pay:statement' code
    UNION ALL SELECT 'GET' verb,'/biz/personnel' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'GET' verb,'/biz/role-perms' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'GET' verb,'/biz/roles' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'GET' verb,'/biz/service-orders/{orderNo}/manual-admission' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/service-orders/{orderNo}/manual-source' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/staff' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'GET' verb,'/biz/staff/logs' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'GET' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/beauty-products' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/beauty-services' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/dine-menu' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'GET' verb,'/biz/store/snapshots/members' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'GET' verb,'/biz/stores/{storeNo}/receivables/{bizNo}' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/recovery/challenges' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/recovery/challenges/{challengeId}/verify' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/auth/pos-pin/verify' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/checkout/{operationNo}/offline-receipts' route,'STATIC' mode_key,'pay:cash:receive' code
    UNION ALL SELECT 'POST' verb,'/biz/checkout/{operationNo}/offline-receipts/lookup' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/collection' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/links/{payOrderNo}/reissue' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/links/{payOrderNo}/void' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/correct' route,'STATIC' mode_key,'mch:pay:offline:manage' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/refund' route,'STATIC' mode_key,'mch:pay:cash:refund' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/offline-records/{recordNo}/void' route,'STATIC' mode_key,'mch:pay:offline:manage' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/orders/{payOrderNo}/query' route,'STATIC' mode_key,'mch:pay:order:view' code
    UNION ALL SELECT 'POST' verb,'/biz/payment/refund' route,'STATIC' mode_key,'mch:pay:refund' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/account-links' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/assignments' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/status-changes' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/account-links' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/assignments' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/personnel/{personnelNo}/status-changes' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/role' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/role/delete' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/role/{roleCode}' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/role/{roleCode}/delete' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/roles' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/contact' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/login' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/next-employee-code' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/password' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/password-target' route,'STATIC' mode_key,'biz:staff:pwd-reset' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/status' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/store' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/temp-password' route,'STATIC' mode_key,'biz:staff:pwd-reset' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/{mchAccountNo}/status' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/staff/{mchAccountNo}/store' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'POST' verb,'/biz/store-orders' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/collections' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/cancel' route,'STATIC' mode_key,'biz:order:create' code
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'POST' verb,'/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel' route,'STATIC' mode_key,'mch:pay:collect' code
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin' route,'STATIC' mode_key,'biz:order:view' code
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin/policy' route,'STATIC' mode_key,'biz:store:admin' code
    UNION ALL SELECT 'PUT' verb,'/biz/auth/pos-pin/recovery' route,'STATIC' mode_key,'biz:order:view' code
) v ON r.method=v.verb AND r.pattern=v.route
WHERE r.end_code IN ('biz') AND r.source='SCAN' AND r.location='LOCAL'
  AND NOT EXISTS (SELECT 1 FROM sys_api_action_rule a WHERE a.resource_id=r.id
                  AND a.selector=v.mode_key AND a.match_value=v.code);
