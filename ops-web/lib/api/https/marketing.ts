// 覆盖范围：券 / 活动 / 内容位（P-7）。
import { client } from "../http-client";
import type { MarketingApi } from "../contracts/marketing";

export const marketingHttp: MarketingApi = {
  listCoupons: (q) => client.get("/ops/coupons", q),
  // 字段名对齐后端 CouponSaveCmd：name→title、threshold→thresholdMinor、
  // budget→budgetMinor、validFrom/To→startAt/endAt
  saveCoupon: (v) =>
    client.post("/ops/coupons", {
      couponNo: v.couponNo, title: v.name, type: v.type,
      faceMinor: v.faceMinor, discountRate: v.discountRate, maxDiscountMinor: v.maxDiscountMinor,
      thresholdMinor: v.threshold, totalCount: v.totalCount, perUserLimit: v.perUserLimit,
      budgetMinor: v.budget, startAt: v.validFrom, endAt: v.validTo,
    }),
  setCouponStatus: (no, status, reason) =>
    client.post("/ops/coupon/status", { couponNo: no, status, reason }),
  setCouponBudget: (no, budget) => client.post("/ops/coupon/budget", { couponNo: no, budget }),
  issueCoupon: (v) =>
    client.post("/ops/coupon/issue", {
      couponNo: v.couponNo, target: v.target, targetDesc: v.targetDesc, userNo: v.userNo, count: v.count,
    }),
  listCouponIssues: (q) => client.get("/ops/coupon-issues", q),
  archiveCoupon: (no) => client.post("/ops/coupon/archive", { couponNo: no }),
  unarchiveCoupon: (no) => client.post("/ops/coupon/unarchive", { couponNo: no }),

  listCampaigns: (q) => client.get("/ops/campaigns", q),
  toggleCampaign: (no, running, reason) =>
    client.post("/ops/campaign/toggle", { campaignNo: no, running, reason }),
  archiveCampaign: (no) => client.post("/ops/campaign/archive", { campaignNo: no }),
  unarchiveCampaign: (no) => client.post("/ops/campaign/unarchive", { campaignNo: no }),

  listContentSlots: (q) => client.get("/ops/content-slots", q),
  saveContentSlot: (v) => client.post("/ops/content-slots", v),
  setSlotEnabled: (no, enabled) => client.post("/ops/content-slot/enabled", { slotNo: no, enabled }),
  setSlotSchedule: (no, onlineAt, offlineAt) => client.post("/ops/content-slot/schedule", { slotNo: no, onlineAt, offlineAt }),
  archiveSlot: (no) => client.post("/ops/content-slot/archive", { slotNo: no }),
  unarchiveSlot: (no) => client.post("/ops/content-slot/unarchive", { slotNo: no }),
  listMemberCards: (q) => client.get("/ops/marketing/member-cards", q),
  saveMemberCard: (v) => client.post("/ops/marketing/member-cards", v),
  setMemberCardStatus: (cardNo, status) => client.post(`/ops/marketing/member-cards/${cardNo}/status`, { status }),
  archiveMemberCard: (cardNo) => client.post(`/ops/marketing/member-cards/${cardNo}/archive`),
  unarchiveMemberCard: (cardNo) => client.post(`/ops/marketing/member-cards/${cardNo}/unarchive`),
};
