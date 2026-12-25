// 运营侧的会员与新模型营销（P8）种子。
//
// **手机号只种后四位**：mock 里也不放完整号 —— 演示数据里出现一串真号，
// 迟早会有人截图发出去，而那正是这一页最不该发生的事。
import type { MemberLevelPolicy, OpsCouponIssue, OpsMember, OpsPromoActivity, OpsPromoCoupon, ReachStat } from "@/lib/types";

export const opsMembers: OpsMember[] = [
  {
    memberNo: "MB-1001", personNo: "PS-1001", phoneTail: "1148",
    entityNo: "M0001", entityName: "张记生鲜", status: "ACTIVE", source: "ORDER",
    level: "LOYAL", orderCount: 6, totalSpentMinor: 27270, reachOptOut: false,
    joinedAt: Date.now() - 60 * 86400_000,
  },
  {
    // 同一个人档在两家店 —— 人档页要把这件事串起来
    memberNo: "MB-1002", personNo: "PS-1001", phoneTail: "1148",
    entityNo: "M0002", entityName: "老张粮油店", status: "ACTIVE", source: "SHARE",
    level: "NEW", orderCount: 1, totalSpentMinor: 1280, reachOptOut: true,
    joinedAt: Date.now() - 9 * 86400_000,
  },
  {
    // 线索：商家录进来的号，本人还没在平台出现 —— 不可触达
    memberNo: "MB-1003", personNo: "PS-1002", phoneTail: "1176",
    entityNo: "M0001", entityName: "张记生鲜", status: "LEAD", source: "MANUAL",
    level: "NEW", orderCount: 0, totalSpentMinor: 0, reachOptOut: false,
    joinedAt: Date.now() - 3 * 86400_000,
  },
];

/** 与后端 LevelPolicy.DEFAULT 同值；lastRun 演示「今天凌晨跑过、有人新变沉睡」 */
export const levelPolicy: MemberLevelPolicy = {
  sleepDays: 60, loyalD90Orders: 6, regularD90Orders: 2,
  lastRun: { at: new Date().setHours(3, 0, 0, 0), scanned: 141, changed: 9, newlySleeping: 4, tookMs: 380 },
};

export const reachStats: ReachStat[] = [
  // 按跳过率倒序、同率再按退订率 —— 发得多不是成绩
  { entityNo: "M0001", entityName: "张记生鲜", sent: 86, members: 52, optOut: 3, optOutRate: 5.77,
    tagCount: 6, segmentCount: 3, tasks: 7, skipped: 59, skipRate: 40.69 },
  { entityNo: "M0002", entityName: "老张粮油店", sent: 12, members: 4, optOut: 2, optOutRate: 50,
    tagCount: 0, segmentCount: 1, tasks: 3, skipped: 0, skipRate: 0 },
];

export const opsPromoCoupons: OpsPromoCoupon[] = [
  {
    couponNo: "PC-DEMO-1", entityNo: "M0001", entityName: "张记生鲜",
    title: "老客回归 · 满 30 减 5", benefitMode: "CASH", benefitValue: 500,
    benefitCapMinor: null, totalCount: 200, receivedCount: 37, budgetMinor: 100000,
    maxExposureMinor: 100000, status: "ACTIVE", flags: [],
  },
  {
    // 没设预算 + 不限量：两个标记都要亮起来，这正是这一页的用途
    couponNo: "PC-DEMO-9", entityNo: "M0002", entityName: "老张粮油店",
    title: "开业无门槛 10 元", benefitMode: "CASH", benefitValue: 1000,
    benefitCapMinor: null, totalCount: null, receivedCount: 128, budgetMinor: null,
    maxExposureMinor: null, status: "ACTIVE", flags: ["NO_BUDGET", "UNLIMITED", "HIGH_VALUE"],
  },
];

export const opsPromoActivities: OpsPromoActivity[] = [
  {
    activityNo: "PT-DEMO-1", entityNo: "M0001", entityName: "张记生鲜",
    name: "满 50 减 5", triggerType: "AMOUNT", benefitType: "CUT", scheduleType: "ALWAYS_ON",
    quota: 200, quotaUsed: 190, budgetMinor: null, budgetUsedMinor: 95000,
    audienceCount: 0, status: "RUNNING", endedReason: null, flags: ["QUOTA_NEARLY_OUT"], quotaReleased: 0,
    documentNo: "PT20260804000001", storeNo: null, startAt: null, endAt: null, goodsCount: 0, categoryCount: 0,
  },
  {
    activityNo: "PT-DEMO-7", entityNo: "M0002", entityName: "老张粮油店",
    name: "长期九折", triggerType: "AMOUNT", benefitType: "CUT", scheduleType: "ALWAYS_ON",
    quota: null, quotaUsed: 0, budgetMinor: null, budgetUsedMinor: 0,
    audienceCount: 0, status: "RUNNING", endedReason: null, flags: ["ALWAYS_ON_UNCAPPED"], quotaReleased: 0,
    documentNo: "PT20260806000002", storeNo: "S0002", startAt: null, endAt: null, goodsCount: 0, categoryCount: 2,
  },
  // 线上「abc」的样子（P7 / P4）：常驻、无门槛、每单减 10；已用 5 份里全是没付款关掉的单
  {
    activityNo: "PT-DEMO-9", entityNo: "M0001", entityName: "张记生鲜",
    name: "abc", triggerType: "NONE", benefitType: "CUT", scheduleType: "ALWAYS_ON",
    quota: 100, quotaUsed: 0, budgetMinor: null, budgetUsedMinor: 0,
    audienceCount: 0, status: "RUNNING", endedReason: null, flags: ["ALWAYS_ON_FREE_CUT"], quotaReleased: 5,
    documentNo: "PT20260901000009", storeNo: null, startAt: null, endAt: null, goodsCount: 0, categoryCount: 0,
  },
  // 下面三条给「活动」页用：有起止的短期活动、商家自己暂停的、已经结束的
  {
    activityNo: "PT-DEMO-11", entityNo: "M0001", entityName: "张记生鲜",
    name: "挂面尝鲜价", triggerType: "GOODS", benefitType: "PRICE", scheduleType: "ONE_OFF",
    quota: 50, quotaUsed: 12, budgetMinor: null, budgetUsedMinor: 0,
    audienceCount: 0, status: "RUNNING", endedReason: null, flags: [], quotaReleased: 0,
    documentNo: "PT20260806000011", storeNo: null,
    startAt: Date.parse("2026-08-06T00:00:00Z"), endAt: Date.parse("2026-08-13T16:00:00Z"), goodsCount: 2, categoryCount: 0,
  },
  {
    activityNo: "PT-DEMO-12", entityNo: "M0002", entityName: "老张粮油店",
    name: "买二送一（抽纸）", triggerType: "QTY", benefitType: "GIFT", scheduleType: "ONE_OFF",
    quota: 100, quotaUsed: 3, budgetMinor: null, budgetUsedMinor: 0,
    audienceCount: 0, status: "PAUSED", endedReason: null, flags: [], quotaReleased: 0,
    documentNo: "PT20260801000012", storeNo: null,
    startAt: Date.parse("2026-08-01T00:00:00Z"), endAt: Date.parse("2026-08-31T16:00:00Z"), goodsCount: 1, categoryCount: 0,
  },
  {
    activityNo: "PT-DEMO-13", entityNo: "M0002", entityName: "老张粮油店",
    name: "新客领券", triggerType: "NONE", benefitType: "COUPON", scheduleType: "ONE_OFF",
    quota: 200, quotaUsed: 200, budgetMinor: null, budgetUsedMinor: 0,
    audienceCount: 1, status: "ENDED", endedReason: "QUOTA", flags: ["ENDED_BY_QUOTA"], quotaReleased: 0,
    documentNo: "PT20260701000013", storeNo: null,
    startAt: Date.parse("2026-07-01T00:00:00Z"), endAt: Date.parse("2026-07-31T16:00:00Z"), goodsCount: 0, categoryCount: 0,
  },
];

/** 商家按人群批量发券的记录。平台发给个人的那几条在 marketing.ts 的 couponIssues */
export const merchantCouponIssues: OpsCouponIssue[] = [
  {
    issueNo: "PB-DEMO-2", documentNo: "CI2612220002", couponNo: "PC-DEMO-1", title: "老客回归 · 满 30 减 5",
    entityNo: "M0001", entityName: "张记生鲜", issueMode: "TARGETED", targetDesc: null, segmentNo: null,
    audiences: [{ type: "LEVEL", value: "SLEEPING" }, { type: "TAG", value: "TG-1001" }],
    planned: 60, issued: 37, skipped: 23,
    skipReasons: [{ reason: "UNREACHABLE", count: 15 }, { reason: "ALREADY_HAS", count: 8 }],
    maxExposureAmount: 18500, currency: "TWD", operatorNo: "B-1001", issuedAt: Date.now() - 86400_000,
  },
  {
    issueNo: "PB-DEMO-1", documentNo: "CI2612200001", couponNo: "PC-DEMO-9", title: "开业无门槛 10 元",
    entityNo: "M0002", entityName: "老张粮油店", issueMode: "TARGETED", targetDesc: null, segmentNo: null,
    audiences: [{ type: "ALL", value: null }],
    planned: 128, issued: 128, skipped: 0, skipReasons: [],
    maxExposureAmount: 128000, currency: "TWD", operatorNo: "B-2001", issuedAt: Date.now() - 3 * 86400_000,
  },
];
