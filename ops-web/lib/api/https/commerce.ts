// 覆盖范围：套餐商城（commerce）。端点逐字对应 docs/api/commerce-mall-openapi.json（task8-v1）。
//
// **不回落 mock**：接口没装配（开关关着 → 404）、没权限（403）、后端拒绝（10409 等）一律原样抛 ApiError，
// 页面显示错误态。这批接口管的是钱和权益，「看起来成功了」比报错坏得多。
import { client } from "../http-client";
import { ApiError } from "../error";
import type { CommerceApi } from "../contracts/commerce";
import type {
  MallBusinessEndView, MallBusinessTypeView, MallCatalogOverview, MallCategoryView, MallDeploymentOption, MallDraftSaveResult,
  MallOfflineActionView, MallOfflineClaimView, MallOfflineCollectionTerms, MallOfflineCollectionProfile, MallOfflineEvidenceTicket,
  MallOfflineEvidenceUploaded, MallOfflineInstructionsView, MallOfflinePendingClaim, MallOfflineSignedRead,
  MallOrderDetailView, MallOrderSummary, MallOrderView, MallPlanDefinitionView, MallProductView, MallPublicationResult,
  MallQuoteView, MallRefundReviewQuoteView, MallRefundView, MallSkuVersionView, MallSubscriptionView,
} from "@/lib/types";

/**
 * T9a / T9b 审批门禁：后端拦下时回 `{ approvalStatus }` 而不是业务结果。这表示**没有执行**，
 * 按错误抛出（原因码见 commerce-reason），表单保持原样；审批通过后用同样内容再点一次才执行。
 */
async function gated<T>(call: Promise<T>): Promise<T> {
  const r = await call;
  const held = r as { approvalStatus?: unknown } | null;
  if (held && typeof held === "object" && typeof held.approvalStatus === "string")
    throw new ApiError(10409, `APPROVAL_${held.approvalStatus}`);
  return r;
}

export const commerceHttp: CommerceApi = {
  platformMallOrders: (filter) => client.get("/ops/platform-mall/orders", filter),
  platformMallClaims: (filter) => client.get("/ops/platform-mall/claims", filter),
  platformMallCash: (filter) => client.get("/ops/platform-mall/cash", filter),
  offlineReceiptDocumentation:(store,order)=>client.get("/ops/biz-mall/offline/order/receipt-documentation", { orderNo: order, storeNo:store }),
  supplementOfflineReceipt:(store,order,v)=>client.post("/ops/biz-mall/offline/order/receipt-documentation", { ...v, orderNo: order }, {storeNo:store}),
  mallCashReceipts: (store,order) => client.get("/ops/biz-mall/offline/order/cash-receipts", { orderNo: order, storeNo:store }),
  mallCashRefunds: (store,order) => client.get("/ops/biz-mall/offline/order/cash-refunds", { orderNo: order, storeNo:store }),
  requestMallCashRefund: (store,order,v) => client.post("/ops/biz-mall/offline/order/cash-refunds", { ...v, orderNo: order }, {storeNo:store}),
  payoutMallCashRefund: (store,order,refund,v) => client.post("/ops/biz-mall/offline/order/cash-refund/payout", { ...v, orderNo: order, refundNo: refund }, {storeNo:store}),
  recoverMallCashRefund: (store,order,refund) => client.post("/ops/biz-mall/offline/order/cash-refund/recover", { orderNo: order, refundNo: refund }, {storeNo:store}),

  // ── 目录 ──
  mallCatalog: () => client.get<MallCatalogOverview>("/ops/biz-mall/catalog"),
  mallBusinessTypes: () => client.get<MallBusinessTypeView[]>("/ops/business-types"),
  createMallBusinessType: (v) => client.post<MallDraftSaveResult>("/ops/business-types", v),
  updateMallBusinessType: (typeCode, v) => client.post<MallDraftSaveResult>("/ops/business-type/update", { ...v, typeCode }),
  mallBusinessEnds: () => client.get<MallBusinessEndView[]>("/ops/business-ends"),
  mallDeploymentOptions: () => client.get<MallDeploymentOption[]>("/ops/business-ends/deployment-options"),
  saveMallBusinessEnd: (v) => client.post<MallDraftSaveResult>("/ops/business-ends", v),
  mallPlanDefinitions: () => client.get<MallPlanDefinitionView[]>("/ops/industry-plans"),
  saveMallPlanVersion: (planNo, v) => client.post<MallDraftSaveResult>("/ops/industry-plan/versions", { ...v, planNo }),
  publishMallIndustry: (typeCode, v) =>
    client.post<MallPublicationResult>("/ops/business-type/plan-publications", { ...v, typeCode }),
  mallCategories: () => client.get<MallCategoryView[]>("/ops/biz-mall/categories"),
  createMallCategory: (v) => client.post<MallDraftSaveResult>("/ops/biz-mall/categories", v),
  updateMallCategory: (code, v) => client.post<MallDraftSaveResult>("/ops/biz-mall/category/update", { ...v, categoryCode: code }),
  mallProducts: () => client.get<MallProductView[]>("/ops/biz-mall/products"),
  createMallProduct: (v) => client.post<MallDraftSaveResult>("/ops/biz-mall/products", v),
  updateMallProduct: (productNo, v) => client.post<MallDraftSaveResult>("/ops/biz-mall/product/update", { ...v, productNo }),
  saveMallSkuVersion: (productNo, v) => client.post<MallDraftSaveResult>("/ops/biz-mall/product/skus", { ...v, productNo }),
  mallSkuVersion: (versionNo) => client.get<MallSkuVersionView>("/ops/biz-mall/sku-version", { versionNo }),
  publishMallSkuVersion: (versionNo, v) =>
    client.post<MallPublicationResult>("/ops/biz-mall/sku-version/publish", { ...v, versionNo }),
  stopMallPlanSale: (planNo, v) => client.post<MallDraftSaveResult>("/ops/industry-plan/off-sale", { ...v, planNo }),
  stopMallSkuSale: (skuNo, v) => client.post<MallDraftSaveResult>("/ops/biz-mall/skus/off-sale", { ...v, skuNo }),

  // ── 订单 ──
  mallOrders: (storeNo, q) => client.get<MallOrderSummary[]>("/ops/biz-mall/orders", { storeNo, ...q }),
  mallOrder: (storeNo, orderNo) => client.get<MallOrderDetailView>("/ops/biz-mall/order", { orderNo, storeNo }),
  recoverMallOrder: (storeNo, orderNo) =>
    client.post<MallOrderDetailView>("/ops/biz-mall/order/recover", { orderNo }, { storeNo }),
  shipMallOrder: (storeNo, orderNo, v) =>
    client.post<MallOrderDetailView>("/ops/biz-mall/order/shipments", { ...v, orderNo }, { storeNo }),
  reviewMallRefund: (storeNo, orderNo, refundNo, v) =>
    client.post<MallRefundReviewQuoteView>("/ops/biz-mall/order/refund/review-quotes", { ...v, orderNo, refundNo }, { storeNo }),
  approveMallRefund: (storeNo, orderNo, refundNo, v) =>
    gated(client.post<MallRefundView>("/ops/biz-mall/order/refund/approve", { ...v, orderNo, refundNo }, { storeNo })),
  rejectMallRefund: (storeNo, orderNo, refundNo, v) =>
    client.post<MallRefundView>("/ops/biz-mall/order/refund/reject", { ...v, orderNo, refundNo }, { storeNo }),

  // ── 权益来源 ──
  mallSubscription: (storeNo, entitlementCode) =>
    client.get<MallSubscriptionView>("/ops/store/subscription", { storeNo, entitlementCode }),
  grantMallEnd: (storeNo, v) => client.post<MallSubscriptionView>("/ops/store/subscription/grants", { ...v, storeNo }),
  revokeMallSource: (storeNo, sourceNo, v) =>
    client.post<MallSubscriptionView>("/ops/store/subscription/source/revoke", { ...v, storeNo, sourceNo }),

  // ── 线下银行转账 ──
  offlineProfile: (currency, collectionMethod) => client.get<MallOfflineCollectionProfile | null>("/ops/biz-mall/offline/profile", { currency, collectionMethod }),
  offlineCollectors: (storeNo) => client.get<Array<{ collectorNo: string; displayName: string }>>("/ops/biz-mall/offline/collectors", { storeNo }),
  configureOfflineProfile: (v) => client.put<MallOfflineCollectionTerms>("/ops/biz-mall/offline/profile", v),
  offlinePendingClaims: (q) => client.get<MallOfflinePendingClaim[]>("/ops/biz-mall/offline/claims", q),
  offlineAssistedQuote: (storeNo, v) => client.post<MallQuoteView>("/ops/biz-mall/offline/quotes", v, { storeNo }),
  offlineAssistedPlace: (storeNo, v) => client.post<MallOrderView>("/ops/biz-mall/offline/orders", v, { storeNo }),
  issueOfflineInstructions: (storeNo, orderNo) =>
    client.post<MallOfflineInstructionsView>("/ops/biz-mall/offline/order/instructions", { orderNo }, { storeNo }),
  offlineInstructions: (storeNo, orderNo) =>
    client.get<MallOfflineInstructionsView>("/ops/biz-mall/offline/order/instructions", { orderNo, storeNo }),
  offlineClaims: (storeNo, orderNo) =>
    client.get<MallOfflineClaimView[]>("/ops/biz-mall/offline/order/claims", { orderNo, storeNo }),
  reserveOfflineEvidence: (storeNo, orderNo, purpose) =>
    client.post<MallOfflineEvidenceTicket>("/ops/biz-mall/offline/order/evidence", { orderNo, purpose }, { storeNo }),
  uploadOfflineEvidence: (storeNo, orderNo, assetKey, file) =>
    client.post<MallOfflineEvidenceUploaded>("/ops/biz-mall/offline/order/evidence/content", file, { orderNo, storeNo, assetKey }),
  offlineEvidenceUrl: (storeNo, orderNo, assetKey) =>
    client.get<MallOfflineSignedRead>("/ops/biz-mall/offline/order/evidence/url", { orderNo, storeNo, assetKey }),
  declineOfflineClaim: (storeNo, orderNo, claimNo, reason) =>
    client.post<MallOfflineClaimView>("/ops/biz-mall/offline/order/claim/decline", { orderNo, claimNo, reason }, { storeNo }),
  offlineAction: (storeNo, orderNo, actionNo) =>
    client.get<MallOfflineActionView | null>("/ops/biz-mall/offline/order/action", { orderNo, actionNo, storeNo }),
  confirmOfflinePayment: (storeNo, orderNo, v) =>
    gated(client.post<MallOfflineActionView>("/ops/biz-mall/offline/order/confirmations", { ...v, orderNo }, { storeNo })),
  voidOfflineOrder: (storeNo, orderNo, v) =>
    client.post<MallOfflineActionView>("/ops/biz-mall/offline/order/voids", { ...v, orderNo }, { storeNo }),
  recoverOfflineOrder: (storeNo, orderNo) =>
    client.post("/ops/biz-mall/offline/order/recover", { orderNo }, {storeNo}),
  confirmOfflineRefundPayout: (storeNo, orderNo, refundNo, v) =>
    client.post<MallRefundView>("/ops/biz-mall/offline/order/refund/payouts", { ...v, orderNo, refundNo }, { storeNo }),
};
