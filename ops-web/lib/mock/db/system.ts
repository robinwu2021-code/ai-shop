// 系统配置 mock（P-17.1）。
import type { Industry, AuthCodeAdmin, ServiceScopeConfig, AppearanceConfig, FeatureFlag, MarketConfig, OtpTestPhone, RuleTexts, TestIdentity, AppVersionPolicy, ApiResource } from "@/lib/types";

export const appearance: AppearanceConfig = {
  // 与 packages/shared/src/design/tokens.ts 的 SKINS 同名同色
  defaultSkin: "fresh",
  festivalSkin: "promo",
  festivalFrom: "2026-09-25T00:00:00Z",
  festivalTo: "2026-10-08T00:00:00Z",
  fallbackLang: "zh",
  updatedAt: "2026-07-20T02:00:00Z",
  updatedBy: "admin",
};

export const storeIndustries: import("@/lib/types").StoreIndustry[] = [
  { industryCode: "RETAIL", subIndustryCode: "", businessTypeCode: "RETAIL", nameZh: "零售", nameTw: "零售", nameEn: "Retail", sort: 10, enabled: true, version: 0 },
  { industryCode: "RETAIL", subIndustryCode: "RETAIL_CVS", businessTypeCode: "RETAIL", nameZh: "便利店", nameTw: "便利商店", nameEn: "Convenience", sort: 10, enabled: true, version: 0 },
];

export const markets: MarketConfig[] = [
  { code: "CN", name: "中国", currency: "CNY", timezone: "Asia/Shanghai", rate: 1, enabled: true },
  { code: "SG", name: "新加坡", currency: "SGD", timezone: "Asia/Singapore", rate: 5.32, enabled: true },
];

export const ruleTexts: RuleTexts = {
  refund: "商品签收前可随时取消并全额退款；签收后 24 小时内可申请售后，生鲜类支持坏果包赔。",
  pickup: "请在取货截止时间前到自提点出示取货码；逾期按平台规则顺延或作废退款。",
  weighDiff: "生鲜按约重下单、按实称结算，多退少补，差价在取货后 24 小时内自动处理。",
  updatedAt: "2026-07-10T02:00:00Z",
  updatedBy: "admin",
};

export const featureFlags: FeatureFlag[] = [
  { key: "neighbor_pickup", name: "邻里自提（ADR-005）", enabled: true, rolloutPercent: 100, updatedAt: "2026-08-01T02:00:00Z" },
  { key: "group_demand", name: "邻里求团", enabled: true, rolloutPercent: 60, updatedAt: "2026-08-03T02:00:00Z" },
  { key: "member_card", name: "付费会员（P1）", enabled: false, rolloutPercent: 0, updatedAt: "2026-07-20T02:00:00Z" },
  { key: "service_category", name: "服务品类", enabled: true, rolloutPercent: 20, updatedAt: "2026-08-05T02:00:00Z" },
];

/**
 * 行业（mock）。与后端 V2 种子同口径 ——
 * **带一个不允许小微的行业**（线上/虚拟），否则「行业决定能否小微」这条联动
 * 在 mock 下永远看不出效果，而它正是选错主体导致进件被拒的地方。
 */
export const industries: Industry[] = [
  { industry: "CATERING", name: "餐饮", sort: 10, enabled: false, wechatMicroAllowed: true, alipayMicroAllowed: true, pointsForced: false, remark: "一期停用：平台执照无餐饮服务与热食制售" },
  { industry: "RETAIL", name: "线下零售", sort: 20, enabled: true, wechatMicroAllowed: true, alipayMicroAllowed: true, pointsForced: false, remark: "一期启用：执照含日用品、水果、蔬菜、预包装食品、茶叶" },
  { industry: "LIFE_SERVICE", name: "居民生活服务", sort: 30, enabled: true, wechatMicroAllowed: true, alipayMicroAllowed: true, pointsForced: false, remark: "一期启用，但仅家政：执照无维修/洗衣" },
  { industry: "ONLINE", name: "线上/虚拟", sort: 60, enabled: false, wechatMicroAllowed: false, alipayMicroAllowed: false, pointsForced: false, remark: "一期停用：不上虚拟商品与卡券" },
  { industry: "OTHER", name: "其他", sort: 99, enabled: false, wechatMicroAllowed: false, alipayMicroAllowed: false, pointsForced: false, remark: "一期停用：自营下「其他」等于平台不清楚自己在卖什么" },
];

/**
 * 授权码字典（mock，运营视图）。**含停用的三个** ——
 * 少了它们，「停用不是删除、运营还能恢复」这条在 mock 上就演示不出来，
 * 而那正是一期收敛之所以可逆的全部依据。
 *
 * 与后端 V5 + V22 同口径。
 */
export const authCodeAdmins: AuthCodeAdmin[] = [
  { code: "FRESH_VEG", name: "蔬菜", requiredQualification: "营业执照（食用农产品）", sort: 10, enabled: true, merchantCount: 2, categoryCount: 2 },
  { code: "FRESH_FRUIT", name: "水果", requiredQualification: "营业执照（食用农产品）", sort: 20, enabled: true, merchantCount: 1, categoryCount: 2 },
  { code: "PACKAGED_FOOD", name: "预包装食品", requiredQualification: "仅销售预包装食品备案", sort: 25, enabled: true, merchantCount: 0, categoryCount: 3 },
  { code: "FRESH_DAIRY", name: "乳制品", requiredQualification: "食品经营许可证", sort: 30, enabled: false, merchantCount: 1, categoryCount: 0 },
  { code: "FOOD", name: "熟食加工", requiredQualification: "食品经营许可证", sort: 40, enabled: false, merchantCount: 1, categoryCount: 0 },
  { code: "DAILY", name: "日用百货", sort: 50, enabled: true, merchantCount: 1, categoryCount: 0 },
  { code: "SERVICE_REPAIR", name: "维修服务", requiredQualification: "家电维修资质", sort: 60, enabled: false, merchantCount: 1, categoryCount: 0 },
  { code: "HOUSEKEEPING", name: "家政服务", sort: 65, enabled: true, merchantCount: 0, categoryCount: 1 },
];

/**
 * 测试号固定验证码白名单（mock）。
 *
 * **两条，一开一关** —— 只放启用的那条，「停用即时生效」与「停用不是删除」
 * 这两件事在 mock 上就演示不出来，而那正是这一页最需要运营看懂的地方。
 *
 * 第一条与后端 V354 的种子同口径（13800000000 / 123456）。
 */
export const otpTestPhones: OtpTestPhone[] = [
  { id: 1, phone: "13800000000", code: "123456", enabled: true, remark: "苹果审核演示账号（App Store Connect 审核资料里填的就是它）" },
  { id: 2, phone: "13900000001", code: "654321", enabled: false, remark: "上一轮回归用完已停用，留着是为了记住它被用过" },
];

/** 测试身份白名单（mock）。与 166 第一批同口径 */
export const testIdentities: TestIdentity[] = [
  { id: 1, identityType: "PHONE", identityValue: "+886900000102", enabled: true, remark: "B 端联调测试号" },
  { id: 2, identityType: "EMAIL", identityValue: "robin@neargo.ai", enabled: true, remark: "联调期，上线运营前移除" },
];

/** 经营范围三档（mock）。一期 PLATFORM 是关的 —— 没有商品形态支撑它。 */
export const serviceScopes: ServiceScopeConfig[] = [
  { scope: "COMMUNITY", enabled: true, merchantCount: 5 },
  { scope: "CITY", enabled: true, merchantCount: 1 },
  { scope: "PLATFORM", enabled: false, merchantCount: 0 },
];

/** App 版本策略（mock）。iOS 没配过 —— 与首发状态一致 */
export const appVersions: AppVersionPolicy[] = [
  { appCode: "MERCHANT", platform: "ANDROID", latest: "0.2.0", minSupported: "0.1.0",
    notes: { "zh-Hant": ["收款通知可以語音播報", "修正退款偶爾轉圈的問題"] },
    storeUrl: "https://play.google.com/store/apps/details?id=ai.neargo.merchant",
    updatedBy: "admin", updatedAt: Date.parse("2026-11-08T09:00:00Z"), revision: 1 },
  { appCode: "MERCHANT", platform: "IOS", latest: "", minSupported: "", notes: {}, storeUrl: null,
    updatedBy: null, updatedAt: null, revision: 0 },
];

/** 网关接口资源（mock）：本进程入口、支付运营面、一条录入的微服务链接、一条过期、一条不可停用 */
const res = (id: number, method: string, pattern: string, over: Partial<ApiResource> = {}): ApiResource => ({
  id, endCode: "ops", method, pattern, source: "SCAN", location: "LOCAL", targetPath: null, access: "POINT",
  ruleText: null, handler: null, status: "ENABLED", stale: false, locked: false, appVersion: "1.0.0",
  updatedBy: null, updatedAt: "2026-11-18T09:00:00",
  adjustable: (over.source ?? "SCAN") === "SCAN" && !/\/(auth|login|logout|captcha|menu)(\/|$)|^\/ops\/api-resources/.test(pattern),
  ...over,
});
export const apiResources: ApiResource[] = [
  res(1, "POST", "/ops/auth/login", { access: "LOGIN", locked: true, handler: "OpsAuthController#login" }),
  res(2, "GET", "/ops/api-resources", { ruleText: "system:param:read", locked: true }),
  res(3, "GET", "/ops/app-versions", { ruleText: "system:param:read", handler: "OpsAppVersionController#list" }),
  res(4, "PUT", "/ops/app-versions/{appCode}/{platform}", { ruleText: "system:app-version:update" }),
  res(5, "POST", "/ops/payments/refunds/{payRefundNo}/review", { ruleText: "pay:refund:review" }),
  res(6, "GET", "/ops/legacy/report", { ruleText: "finance:report:read", stale: true }),
  res(7, "POST", "/pay-ops/v2/refunds/{refundNo}/approve", { endCode: "pay-ops", ruleText: "pay:refund:review" }),
  res(8, "POST", "/ops/x/workflow/tasks/{taskId}/approve", {
    source: "MANUAL", location: "WORKFLOW", targetPath: "/internal/workflow/v1/ops/tasks/{taskId}/approve",
    ruleText: "workflow:task:approve", appVersion: null,
  }),
];

export const smsRoutes: import("@/lib/types").SmsRoute[] = [
  { prefix: "+86", channel: "ali", ready: true },
  { prefix: "+886", channel: "mitake", ready: true },
];

export const marketPhonePolicies: import("@/lib/types").MarketPhonePolicy[] = [
  { market: "CN", callingPrefix: "+86", recordOnly: false, smsVerificationEnabled: true, smsChannelReady: true, marketEnabled: true },
  { market: "TW", callingPrefix: "+886", recordOnly: true, smsVerificationEnabled: false, smsChannelReady: false, marketEnabled: true },
];
