// 覆盖范围：商家治理（P-11.1）。
import { client } from "../http-client";
import type { MerchantApi } from "../contracts/merchant";

export const merchantHttp: MerchantApi = {
  onBehalfStoreIndustries: () => client.get("/ops/merchants/store-industries"),
  entityCashReceipts: (entity,order) => client.get("/ops/merchant-plan-purchase/cash-receipts", { entityNo: entity, orderNo: order }),
  entityCashRefunds: (entity,order) => client.get("/ops/merchant-plan-purchase/cash-refunds", { entityNo: entity, orderNo: order }),
  requestEntityCashRefund: (entity,order,v) => client.post("/ops/merchant-plan-purchase/cash-refunds", { ...v, entityNo: entity, orderNo: order }),
  payoutEntityCashRefund: (entity,order,refund,v) => client.post("/ops/merchant-plan-purchase/cash-refund/payout", { ...v, entityNo: entity, orderNo: order, refundNo: refund }),
  recoverEntityCashRefund: (entity,order,refund) => client.post("/ops/merchant-plan-purchase/cash-refund/recover", { entityNo: entity, orderNo: order, refundNo: refund }),
  entityPlanAssistanceContext: (e) => client.get("/ops/merchant-plan-purchase/assistance-context", { entityNo: e }),
  assistedEntityPlanPurchase: (e,c) => client.post("/ops/merchant-plan-purchase/assisted", { ...c, entityNo: e }),

  entityPlanOffers: (e) => client.get("/ops/merchant-plan-purchase/offers", { entityNo: e }),
  saveEntityPlanOffer: (e,c) => client.post("/ops/merchant-plan-purchase/offers", { ...c, entityNo: e }),
  entityPlanPurchases: (e) => client.get("/ops/merchant-plan-purchase", { entityNo: e }),
  entityPlanPurchasePage: (e,q) => client.get("/ops/merchant-plan-purchase", { ...q, limit: q?.limit ?? 20, entityNo: e }),
  entityPlanPurchase: (e,o) => client.get("/ops/merchant-plan-purchase/detail", { entityNo: e, orderNo: o }),
  confirmEntityPlanPurchase: (e,o,c) => client.post("/ops/merchant-plan-purchase/confirm", { ...c, entityNo: e, orderNo: o }),
  declineEntityPlanPurchase: (e,o,claimNo,reason) => client.post("/ops/merchant-plan-purchase/decline", { entityNo: e, orderNo: o, claimNo, reason }),
  entityPlanRefundReview: (e,o) => client.get("/ops/merchant-plan-purchase/refund-review", { entityNo: e, orderNo: o }),
  closeEntityPlanRefundReview: (e,o,c) => client.post("/ops/merchant-plan-purchase/refund-review", { ...c, entityNo: e, orderNo: o }),
  recoverEntityPlanPurchase: (e,o) => client.post("/ops/merchant-plan-purchase/recover", { entityNo: e, orderNo: o }),
  cancelEntityPlanPurchase: (e,o,c) => client.post("/ops/merchant-plan-purchase/cancel", { ...c, entityNo: e, orderNo: o }),
  reserveEntityPlanEvidence: (e,o,purpose="PLATFORM_RECEIPT") => client.post("/ops/merchant-plan-purchase/evidence", { entityNo: e, orderNo: o }, {purpose}),
  uploadEntityPlanEvidence: (e,o,key,file) => client.post("/ops/merchant-plan-purchase/evidence/content", file, { entityNo: e, orderNo: o, assetKey:key }),
  entityPlanEvidenceUrl: (e,o,key) => client.get("/ops/merchant-plan-purchase/evidence/url", { entityNo: e, orderNo: o, assetKey:key }),

  storeModes: (merchantNo) => client.get("/ops/merchant/store-modes", { merchantNo }),
  merchantFulfillment: (merchantNo) => client.get("/ops/merchant/fulfillment", { merchantNo }),
  lockChannel: (storeNo, channel, reason) =>
    client.post("/ops/store/channel/lock", { storeNo, channel, reason }),
  unlockChannel: (storeNo, channel) =>
    client.post("/ops/store/channel/unlock", { storeNo, channel }),
  modeRisk: () => client.get("/ops/merchants/mode-risk"),
  setFundsMode: (v) => client.put("/ops/merchant/funds-mode", v),
  selfOperatedContext: () => client.get("/ops/merchants/self-operated/context"),
  createSelfOperated: (v) => client.post("/ops/merchants/self-operated", v),
  onBehalfContext: () => client.get("/ops/merchants/apply-on-behalf/context"),
  listOnBehalfApplies: (q) => client.get("/ops/merchants/apply-on-behalf/search", q),
  applyOnBehalf: (v) => client.post("/ops/merchants/apply-on-behalf", v),
  addSelfOperatedStore: (v) => client.post("/ops/merchant/stores", v),
  qualifications: (merchantNo) => client.get("/ops/merchant/qualifications", { merchantNo }),
  saveQualification: (v) => client.post("/ops/merchant/qualifications", v),
  revokeQualification: (qualNo) => client.post("/ops/qualification/revoke", { qualNo }),
  merchantStaff: (merchantNo) => client.get("/ops/merchant/staff", { merchantNo }),
  setStoreBusinessMode: (v) => client.put("/ops/store/business-mode", v),
  admissionPolicies: () => client.get("/ops/admission/policies"),
  updateAdmissionPolicy: (v) => client.post("/ops/admission/policy/update", v),
  merchantDeposit: (merchantNo) => client.get("/ops/admission/deposit", { merchantNo }),
  payQuotas: (merchantNo) => client.get("/ops/admission/pay-quota", { merchantNo }),
  setPayQuota: (v) => client.post("/ops/admission/pay-quota/update", v),
  depositTxns: (merchantNo) => client.get("/ops/admission/deposit/txns", { merchantNo }),
  addDepositTxn: (v) => client.post("/ops/admission/deposit/txns", v),

  /*
   * 入驻审核这三条是**真后端**（其余仍未实现，见 docs/technical/Ops契约对账.md）。
   * 路径用单数 `/ops/merchant/apply` —— 与 ADR-007 的资源单数规矩一致，
   * 也把「申请单」与「主体」两个资源分开：混用是之前模型对不上的根源。
   */
  listApplies: (q) => client.get("/ops/merchant/apply/search", q),
  listAdmissions: (q) => client.get("/ops/merchants/admissions", q),
  acceptApply: (applyNo) => client.post("/ops/merchant/apply/accept", { applyNo }),
  auditApply: (applyNo, approved, reason, serviceScope, communityNos, grantCodes) =>
    client.post("/ops/merchant/apply/audit", {
      applyNo,
      approved,
      reason,
      serviceScope,
      communityNos,
      grantCodes,
    }),

  listMerchants: (q) => client.get("/ops/merchants", q),
  nudgeMerchant: (v) => client.post("/ops/merchant/nudge", v),
  getMerchant: (merchantNo) => client.get("/ops/merchant", { merchantNo }),

  // 进件看板（WS-C）：只读 + 人工回查。不碰通道 —— 回查转调后端已有的 refresh。
  nearPayOnboardingBoard: (q) => client.get("/ops/payment-onboardings", q),
  onboardingBoard: (q) => client.get("/ops/onboarding", q),
  refreshOnboarding: (v) => client.post("/ops/onboarding/refresh", v),
  setMerchantStatus: (merchantNo, status, remark, communityNos) =>
    client.post("/ops/merchant/status", { merchantNo, status, remark, communityNos }),
  setMerchantVerified: (merchantNo, verified) =>
    client.post("/ops/merchant/verified", { merchantNo, verified }),
  applyPayService: (merchantNo, form) => client.post("/ops/merchant/pay-service/apply", { ...form, entityNo: merchantNo }),
  payServiceStatus: (merchantNo) => client.get("/ops/merchant/pay-service", { entityNo: merchantNo }),
  archiveMerchant: (merchantNo) => client.post("/ops/merchant/archive", { merchantNo }),
  unarchiveMerchant: (merchantNo) => client.post("/ops/merchant/unarchive", { merchantNo }),
  listAuthCodes: () => client.get("/ops/merchants/auth-codes"),
  setMerchantAuthCodes: (v) => client.put("/ops/merchant/auth-codes", v),
  listViolations: (q) => client.get("/ops/merchants/violations", q),
  recordViolation: (v) => client.post("/ops/merchant/violations", v),

  // 增值包（P-11.2.2~11.2.6）。**路径是 `/ops/merchant-plans` 而不是
  // `/ops/merchants/plans`**：后端 `/ops/merchants/{merchantNo}` 会把 `plans` 当成一个
  // 商家号吞掉，而那种冲突不报错 —— 只是返回一个「商家不存在」。
  merchantPlans: (q) => client.get("/ops/merchant-plans", q),
  planUpgradeSignals: () => client.get("/ops/merchant-plans/upgrade-signals"),
  grantPlan: (v) => client.post("/ops/merchant-plan/grant", v),
  overridePlanQuota: (v) => client.post("/ops/merchant-plan/quota", v),
  planDefs: () => client.get("/ops/plan-defs"),
  savePlanDef: (v) => client.post("/ops/plan-def/update", v),
};
