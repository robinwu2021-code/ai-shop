// 覆盖范围：见 contracts/system.ts。
import { client } from "../http-client";
import type { SystemApi } from "../contracts/system";

export const systemHttp: SystemApi = {
  smsRoutes: () => client.get("/ops/sms/routes"),
  // ── App 版本策略 ──
  listAppVersions: () => client.get("/ops/app-versions"),
  saveAppVersion: (appCode, platform, v) => client.post("/ops/app-version/update", { ...v, appCode, platform }),

  // ── 测试号固定验证码白名单 ──
  listApiResources: (q) => client.get("/ops/api-resources", q),
  getApiResourceSummary: () => client.get("/ops/api-resources/summary"),
  setApiResourceStatus: (id, status) => client.post("/ops/api-resource/status", { id, status }),
  adjustApiResourceRule: (id, access, rule) => client.post("/ops/api-resource/rule", { id, access, rule: rule ?? null }),
  listTestPhones: () => client.get("/ops/test-phones"),
  saveTestPhone: (v) => client.post("/ops/test-phones", v),
  setTestPhoneEnabled: (id, enabled) => client.post("/ops/test-phone/enabled", { testPhoneId: id, enabled }),
  removeTestPhone: (id) => client.post("/ops/test-phone/remove", { testPhoneId: id }),

  // ── 测试身份白名单 ──
  listTestIdentities: () => client.get("/ops/test-identities"),
  saveTestIdentity: (v) => client.post("/ops/test-identities", v),
  setTestIdentityEnabled: (id, enabled) => client.post("/ops/test-identity/enabled", { testIdentityId: id, enabled }),
  removeTestIdentity: (id) => client.post("/ops/test-identity/remove", { testIdentityId: id }),

  listStoreIndustries: () => client.get("/ops/store-industries"),
  saveStoreIndustry: (v) => client.post("/ops/store-industries", v),

  // 支付行业主数据（与门店行业分开，保持已有通道准入规则）
  listIndustries: () => client.get("/ops/industries"),
  setIndustryMicroAllowed: (industry, payChannel, allowed, remark) =>
    client.post("/ops/industry/micro-allowed", { industry, payChannel, allowed, remark }),
  setIndustryEnabled: (industry, enabled) =>
    client.post("/ops/industry/enabled", { industry, enabled }),
  setIndustryPointsForced: (industry, forced) =>
    client.post("/ops/industry/points-forced", { industry, forced }),

  // 授权码字典与经营范围开关同样接了真后端（阶段二）
  listAuthCodeDict: () => client.get("/ops/auth-codes"),
  saveAuthCodeDict: (v) => client.post("/ops/auth-codes", v),
  setAuthCodeDictEnabled: (code, enabled, reason) =>
    client.post("/ops/auth-code/enabled", { code, enabled, reason }),
  listServiceScopes: () => client.get("/ops/service-scopes"),
  setServiceScopeEnabled: (scope, enabled, reason) =>
    client.post("/ops/service-scope/enabled", { scope, enabled, reason }),

  getAppearance: () => client.get("/ops/appearance"),
  saveAppearance: (v) => client.post("/ops/appearance", v),
  listMarkets: () => client.get("/ops/markets"),
  saveMarketRate: (code, rate, enabled) => client.post("/ops/market", { marketCode: code, rate, enabled }),
  getRuleTexts: () => client.get("/ops/rule-texts"),
  saveRuleTexts: (v) => client.post("/ops/rule-texts", v),
  listFeatureFlags: () => client.get("/ops/feature-flags"),
  saveFeatureFlag: (key, enabled, rolloutPercent) => client.post("/ops/feature-flag", { flagKey: key, enabled, rolloutPercent }),

  // ── 存储空间治理 ──
  getMediaOverview: () => client.get("/ops/media/overview"),
  listMediaStoreUsage: () => client.get("/ops/media/stores"),
  listMediaReclaimable: (q) => client.get("/ops/media/reclaimable", q),
  listMediaBatches: () => client.get("/ops/media/batches"),
  getMediaBatch: (batchNo) => client.get("/ops/media/batch", { batchNo }),
  scanMedia: () => client.post("/ops/media/scan", {}),
  backfillMedia: () => client.post("/ops/media/backfill", {}),
  previewMediaPurge: (q) => client.post("/ops/media/purge/preview", q),
  purgeMedia: (v) => client.post("/ops/media/purge", v),
};
