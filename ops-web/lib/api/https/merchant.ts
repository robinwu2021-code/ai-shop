// 覆盖范围：商家治理（P-11.1）。
import { client } from "../http-client";
import type { MerchantApi } from "../contracts/merchant";

export const merchantHttp: MerchantApi = {
  onBehalfStoreIndustries: () => client.get("/ops/merchants/store-industries"),
  entityCashReceipts: (entity,order) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(entity)}/${encodeURIComponent(order)}/cash-receipts`),
  entityCashRefunds: (entity,order) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(entity)}/${encodeURIComponent(order)}/cash-refunds`),
  requestEntityCashRefund: (entity,order,v) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(entity)}/${encodeURIComponent(order)}/cash-refunds`,v),
  payoutEntityCashRefund: (entity,order,refund,v) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(entity)}/${encodeURIComponent(order)}/cash-refunds/${encodeURIComponent(refund)}/payout`,v),
  recoverEntityCashRefund: (entity,order,refund) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(entity)}/${encodeURIComponent(order)}/cash-refunds/${encodeURIComponent(refund)}/recover`,{}),
  entityPlanAssistanceContext: (e) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/assistance-context`),
  assistedEntityPlanPurchase: (e,c) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/assisted`,c),

  entityPlanOffers: (e) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/offers`),
  saveEntityPlanOffer: (e,c) => client.put(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/offers`,c),
  entityPlanPurchases: (e) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}`),
  entityPlanPurchasePage: (e,q) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}`, {...q,limit:q?.limit??20}),
  entityPlanPurchase: (e,o) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}`),
  confirmEntityPlanPurchase: (e,o,c) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/confirm`,c),
  declineEntityPlanPurchase: (e,o,claimNo,reason) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/decline`,{claimNo,reason}),
  entityPlanRefundReview: (e,o) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/refund-review`),
  closeEntityPlanRefundReview: (e,o,c) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/refund-review`,c),
  recoverEntityPlanPurchase: (e,o) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/recover`),
  cancelEntityPlanPurchase: (e,o,c) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/cancel`,c),
  reserveEntityPlanEvidence: (e,o,purpose="PLATFORM_RECEIPT") => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/evidence`,{},{purpose}),
  uploadEntityPlanEvidence: (e,o,key,file) => client.post(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/evidence/content`,file,{assetKey:key}),
  entityPlanEvidenceUrl: (e,o,key) => client.get(`/ops/merchant-plan-purchases/${encodeURIComponent(e)}/${encodeURIComponent(o)}/evidence/url`,{assetKey:key}),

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
  updateAdmissionPolicy: (v) => client.put(`/ops/admission/policies/${v.legalForm}`, v),
  merchantDeposit: (merchantNo) => client.get(`/ops/admission/deposits/${merchantNo}`),
  payQuotas: (merchantNo) => client.get(`/ops/admission/pay-quotas/${merchantNo}`),
  setPayQuota: (v) => client.put(`/ops/admission/pay-quotas/${v.merchantNo}`, v),
  depositTxns: (merchantNo) => client.get(`/ops/admission/deposits/${merchantNo}/txns`),
  addDepositTxn: (v) => client.post(`/ops/admission/deposits/${v.merchantNo}/txns`, v),

  /*
   * 入驻审核这三条是**真后端**（其余仍未实现，见 docs/technical/Ops契约对账.md）。
   * 路径用单数 `/ops/merchant/apply` —— 与 ADR-007 的资源单数规矩一致，
   * 也把「申请单」与「主体」两个资源分开：混用是之前模型对不上的根源。
   */
  listApplies: (q) => client.get("/ops/merchant/apply/search", q),
  listAdmissions: (q) => client.get("/ops/merchants/admissions", q),
  acceptApply: (applyNo) => client.post(`/ops/merchant/apply/${applyNo}/accept`),
  auditApply: (applyNo, approved, reason, serviceScope, communityNos, grantCodes) =>
    client.post(`/ops/merchant/apply/${applyNo}/audit`, {
      approved,
      reason,
      serviceScope,
      communityNos,
      grantCodes,
    }),

  listMerchants: (q) => client.get("/ops/merchants", q),
  merchantChain: (q = {}) => client.get("/ops/merchant/chain", q),
  nudgeMerchant: ({ entityNo, ...body }) =>
    client.post(`/ops/merchant/${encodeURIComponent(entityNo)}/nudge`, body),
  getMerchant: (merchantNo) => client.get("/ops/merchant", { merchantNo }),

  // 进件看板（WS-C）：只读 + 人工回查。不碰通道 —— 回查转调后端已有的 refresh。
  nearPayOnboardingBoard: (q) => client.get("/ops/payment-onboardings", q),
  onboardingBoard: (q) => client.get("/ops/onboarding", q),
  refreshOnboarding: (v) => client.post("/ops/onboarding/refresh", v),
  setMerchantStatus: (merchantNo, status, remark, communityNos) =>
    client.post("/ops/merchant/status", { merchantNo, status, remark, communityNos }),
  setMerchantVerified: (merchantNo, verified) =>
    client.post("/ops/merchant/verified", { merchantNo, verified }),
  applyPayService: (merchantNo, form) => client.post(`/ops/merchant/${encodeURIComponent(merchantNo)}/pay-service/apply`, form),
  payServiceStatus: (merchantNo) => client.get(`/ops/merchant/${encodeURIComponent(merchantNo)}/pay-service`),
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
  grantPlan: (v) => client.post(`/ops/merchant-plans/${v.merchantNo}/grant`, v),
  overridePlanQuota: (v) => client.put(`/ops/merchant-plans/${v.merchantNo}/quota`, v),
  planDefs: () => client.get("/ops/plan-defs"),
  savePlanDef: (v) => client.put(`/ops/plan-defs/${v.planCode}`, v),
};
