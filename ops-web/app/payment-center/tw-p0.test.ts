// 台湾 P0（M2）运营端：O1 退回三类勾选、O2 渠道资料模板预检与命令体、O3 草稿渠道资料 / 照片键与确认条件、O6 卡单与重新进件，
// 以及新接口的 HTTP 路径。规则在 _api/tw-onboarding.ts。
import { describe, expect, it, vi } from "vitest";
import { createPayOpsClient } from "./_api/client";
import { createHttpPayCenterApi } from "./_api/api";
import { createMockPayCenterApi } from "./_api/mock";
import {
  buildEntityRequestMore, canConfirmPrefill, canRestart, catalogForm, catalogSave, channelMaterialChanges, channelMaterialOptions, draftStorePhotos,
  canRetryPrefill, invoiceUsageOf, manualResultError, otherChannelDraft, parseMaterialSchema, prefillStuck,
} from "./_api/tw-onboarding";
import { materialFieldDefs } from "./onboarding-workspace";
import type { OnboardingRow } from "./_api/types";
import { activationStep, handoverStage, isAutoBound, missingSecrets, needsManualBind } from "./_api/account-activation";

const SCHEMA = [
  { key: "businessCategory", label: "經營類別", type: "ENUM", required: true, options: [{ value: "5812", label: "餐飲" }] },
  { key: "website", label: "網站", type: "URL" },
  { key: "shop", label: "門市地址", type: "ADDRESS", visibleWhen: { field: "businessCategory", equals: "5812" } },
];

const row = (o: Partial<OnboardingRow> = {}): OnboardingRow => ({
  onboardingNo: "OB1", merchantNo: "PM1", merchantName: null, payChannel: "LINEPAY", submitMode: "MANUAL", materialVersion: 0, reviewStatus: "NONE", status: "DRAFT",
  channelApplyNo: null, signUrl: null, rejectReason: null, payMerchantNo: null, updatedAt: 0, version: 1, ...o,
});

describe("O2 渠道资料模板", () => {
  it("合格模板解析出字段；空串 = 没有字段", () => {
    const p = parseMaterialSchema(JSON.stringify(SCHEMA));
    expect(p.ok && p.fields.map((f) => f.key)).toEqual(["businessCategory", "website", "shop"]);
    expect(parseMaterialSchema("")).toEqual({ ok: true, fields: [] });
  });

  it.each([
    ["{}", "not a JSON array"],
    ['[{"key":"1a","label":"x","type":"TEXT"}]', "key must start"],
    ['[{"key":"a","label":"x","type":"FOO"}]', "unknown type"],
    ['[{"key":"a","label":"x","type":"ENUM"}]', "ENUM needs options"],
    ['[{"key":"shopCity","label":"x","type":"TEXT"},{"key":"shop","label":"y","type":"ADDRESS"}]', "duplicate key shopCity"],
    ['[{"key":"a","label":"x","type":"TEXT","visibleWhen":{"field":"b","equals":"1"}}]', "unknown field b"],
    ['[{"key":"a","label":"x","type":"TEXT","color":"red"}]', "unknown property color"],
  ])("不合格模板指出哪一项：%s", (text, msg) => {
    const p = parseMaterialSchema(text);
    expect(p.ok).toBe(false);
    expect(!p.ok && p.error).toContain(msg);
  });

  it("表单 → 命令：系统送件代送天数归 0；行业 / 套餐原值带回；模板规范化；天数区间校验", () => {
    const keep = { apiOnboarding: false, legalForms: [], industryCodes: ["X"], planCodes: ["P"], agentExtraDays: 3, reviewDaysMin: 7, reviewDaysMax: 14, payMethods: [], materialSchema: SCHEMA as never, materialSchemaVersion: 2, storePhotos: [], logoUrl: null };
    const form = { ...catalogForm(keep), apiOnboarding: "true", legalForms: "ENTERPRISE,INDIVIDUAL", reason: "上线" };
    const out = catalogSave(form, 5, keep);
    expect(out.ok && out.body).toMatchObject({ expectedVersion: 5, apiOnboarding: true, agentExtraDays: 0, legalForms: ["ENTERPRISE", "INDIVIDUAL"], industryCodes: ["X"], planCodes: ["P"], reviewDaysMin: 7, reviewDaysMax: 14 });
    expect(out.ok && JSON.parse(out.body.materialSchema!)).toHaveLength(3);
    expect(catalogSave({ ...form, materialSchema: "" }, 5, keep)).toMatchObject({ ok: true, body: { materialSchema: null } });
    expect(catalogSave({ ...form, reviewDaysMin: 9, reviewDaysMax: 3 }, 5, keep)).toEqual({ ok: false, error: "days" });
    expect(catalogSave({ ...form, materialSchema: "[1]" }, 5, keep)).toMatchObject({ ok: false, error: "schema" });
  });
});

describe("O1 主体退回三类一起", () => {
  it("渠道资料按渠道分组；四类都没勾不发命令", () => {
    expect(channelMaterialOptions({ channelMaterials: { LINEPAY: { businessCategory: "5812" } } }).map((o) => o.value)).toEqual(["LINEPAY:businessCategory"]);
    expect(buildEntityRequestMore({ fields: ["companyName"], documents: [], channelMaterials: ["LINEPAY:businessCategory", "LINEPAY:website", "JKOPAY:businessCategory"], photos: ["STORE_FRONT"] }, 3, "请补"))
      .toEqual({ expectedVersion: 3, reason: "请补", fields: ["companyName"], documents: [], channelMaterials: { LINEPAY: ["businessCategory", "website"], JKOPAY: ["businessCategory"] }, photos: ["STORE_FRONT"] });
    expect(buildEntityRequestMore({ fields: [], documents: [], channelMaterials: [], photos: [] }, 3, "只写理由")).toBeNull();
  });
});

describe("O3 预填草稿", () => {
  it("渠道资料写进草稿 CM_ 键、只发变化；照片从 PHOTO_ 键读", () => {
    const p = parseMaterialSchema(SCHEMA as never);
    const fields = p.ok ? p.fields : [];
    const d = { fields: { CM_businessCategory: "5812", CM_website: "https://a.example", PHOTO_STORE_FRONT: "SP1", PHOTO_STORE_SIGN: "" } };
    expect(channelMaterialChanges(d, fields, { businessCategory: "5812", website: "", shopCity: "台北市" })).toEqual({ CM_website: null, CM_shopCity: "台北市" });
    expect(draftStorePhotos(d)).toEqual([["STORE_FRONT", "SP1"]]);
  });

  it("模板渲染成表单字段：ENUM 下拉、ADDRESS 拆三格、条件显示改为联动禁用", () => {
    const p = parseMaterialSchema(SCHEMA as never);
    const defs = materialFieldDefs(p.ok ? p.fields : []);
    expect(defs.map((f) => f.key)).toEqual(["businessCategory", "website", "shopCity", "shopArea", "shopAddress"]);
    expect(defs[0]).toMatchObject({ type: "select", required: true });
    expect(defs[2].disabledWhen?.({ businessCategory: "5411" })).toBe(true);
    expect(defs[2].disabledWhen?.({ businessCategory: "5812" })).toBe(false);
  });

  it("非蓝新渠道都有协作草稿，由运营确认（A1 §4）；草稿不可改时不能确认；蓝新走原来的确认", () => {
    expect(otherChannelDraft(row())).toBe(true);
    expect(canConfirmPrefill(row())).toBe(true);
    expect(canConfirmPrefill(row({ status: "SUBMITTED", reviewStatus: "PENDING" }))).toBe(false);
    expect(canConfirmPrefill(row({ channelRequest: { state: "PREFILL_PENDING", lastError: "PREFILL_FAILED:X" } }))).toBe(false);
    expect(canConfirmPrefill(row({ channelRequest: { state: "SUPPLEMENT_REQUIRED", blockedBy: "ENTITY" } }))).toBe(false);
    expect(canConfirmPrefill(row({ channelRequest: { state: "SUPPLEMENT_REQUIRED" } }))).toBe(true);
    expect(otherChannelDraft(row({ payChannel: "NEWEBPAY" }))).toBe(false);
    expect(canConfirmPrefill(row({ payChannel: "NEWEBPAY" }))).toBe(false);
  });

  it("代送渠道登记驳回必须写给商户看的说明", () => {
    expect(manualResultError("REJECTED", "  ")).toBe("needMerchantReason");
    expect(manualResultError("REJECTED", "经营类别不符")).toBeNull();
    expect(manualResultError("APPROVED", "")).toBeNull();
  });
});

describe("O6 卡单与重新进件", () => {
  it("开单 / 预填没成功显示卡单；只有 PREFILL_PENDING 出「重试预填」（A1 §8.5）", () => {
    for (const st of ["WAITING_PLATFORM", "RETRY", "PREFILL_PENDING"]) expect(prefillStuck(row({ channelRequest: { state: st } }))).toBe(true);
    expect(prefillStuck(row({ channelRequest: { state: "SUPPLEMENT_REQUIRED" } }))).toBe(false);
    expect(prefillStuck(row())).toBe(false);
    expect(["WAITING_PLATFORM", "RETRY", "PREFILL_PENDING"].map((st) => canRetryPrefill(row({ channelRequest: { state: st } })))).toEqual([false, false, true]);
  });

  it("mock：重试预填回到待补齐 / 确认，非 PREFILL_PENDING 拒绝", async () => {
    const api = createMockPayCenterApi();
    const d = await api.onboardings.retryPrefill("OB4102");
    expect(d.record.onboarding.channelRequest).toMatchObject({ state: "SUPPLEMENT_REQUIRED", lastError: null });
    await expect(api.onboardings.retryPrefill("OB4102")).rejects.toThrow();
  });

  it("被驳回或已取消才出「重新进件」", () => {
    expect(canRestart(row({ status: "REJECTED" }))).toBe(true);
    expect(canRestart(row({ status: "CANCELLED" }))).toBe(true);
    expect(canRestart(row({ status: "APPROVED" }))).toBe(false);
  });

  it("mock：重新进件开新单带上次草稿，同一单重放返回同一张新单", async () => {
    const api = createMockPayCenterApi();
    const rejected = (await api.onboardings.detail("OB4103")).record.onboarding;
    const fresh = await api.onboardings.restart("OB4103");
    expect(fresh.record.onboarding).toMatchObject({ status: "DRAFT", payChannel: "JKOPAY", merchantNo: rejected.merchantNo, storeNo: "ST2002" });
    expect((await api.onboardings.restart("OB4103")).record.onboarding.onboardingNo).toBe(fresh.record.onboarding.onboardingNo);
  });
});

describe("新接口的 HTTP 路径", () => {
  function httpApi() {
    const f = vi.fn(async (_u: string, _i?: RequestInit) => new Response(JSON.stringify({ code: 0, message: "OK", data: { resourceNo: "x", status: "OK", version: 2, record: { onboarding: {} } }, requestId: "r" }), { status: 200 }));
    return { f, api: createHttpPayCenterApi(createPayOpsClient({ baseUrl: "/pay", fetcher: f as unknown as typeof fetch })) };
  }
  const call = (f: ReturnType<typeof vi.fn>, i = 0) => { const [url, init] = f.mock.calls[i] as [string, RequestInit]; return { url, method: init.method, body: init.body ? JSON.parse(String(init.body)) : undefined }; };

  it("进件配置 PUT、退回三类、重新进件带幂等号", async () => {
    const { f, api } = httpApi();
    await api.channels.saveOnboarding("LINEPAY", { expectedVersion: 3, apiOnboarding: false, legalForms: [], industryCodes: [], planCodes: [], agentExtraDays: 3, reviewDaysMin: 7, reviewDaysMax: 14, payMethods: [], materialSchema: "[]", storePhotos: [], logoUrl: null, reason: "x" });
    await api.merchants.entityRequestMore("PM1", "R1", { expectedVersion: 2, reason: "补", fields: [], documents: [], channelMaterials: { LINEPAY: ["website"] }, photos: ["STORE_FRONT"] });
    await api.onboardings.restart("OB1");
    expect(call(f, 0)).toMatchObject({ url: "/pay/channels/LINEPAY/onboarding-profile", method: "PUT", body: { materialSchema: "[]" } });
    expect(call(f, 1)).toMatchObject({ url: "/pay/merchants/PM1/profile-revisions/R1/entity-materials/request-more", body: { channelMaterials: { LINEPAY: ["website"] }, photos: ["STORE_FRONT"] } });
    expect(call(f, 2)).toMatchObject({ url: "/pay/onboardings/OB1/restart", body: { requestNo: expect.stringMatching(/^ops-/) } });
    expect(Object.keys(call(f, 2).body)).toEqual(["requestNo"]);
    await api.onboardings.manualResult("OB1", { expectedVersion: 1, result: "REJECTED", reason: "内审", merchantReason: "经营类别不符" });
    expect(call(f, 3)).toMatchObject({ url: "/pay/onboardings/OB1/manual-result", body: { result: "REJECTED", reason: "内审", merchantReason: "经营类别不符" } });
    await api.onboardings.retryPrefill("OB1");
    expect(call(f, 4)).toMatchObject({ url: "/pay/onboardings/OB1/retry", method: "POST", body: {} });
    for (const i of [0, 1, 2]) expect(call(f, i).body.requestNo).toMatch(/^ops-/);
  });
});

describe("O4 渠道账户待导入密钥", () => {
  it("启用进度 → 下一步；缺哪几个密钥；已激活没绑门店要手工绑", () => {
    expect(["PENDING_VERIFICATION", "PENDING_PRODUCTS", "PENDING_CREDENTIAL", "PENDING_ACTIVATION", "ACTIVE", "SUSPENDED", null].map(activationStep))
      .toEqual(["verify", "products", "credential", "activate", "bind", null, null]);
    expect(missingSecrets({ secrets: [{ name: "API_KEY", present: true, masked: "****ab" }, { name: "SECRET_KEY", present: false, masked: null }] })).toEqual(["SECRET_KEY"]);
    expect(missingSecrets({})).toEqual([]);
    expect(needsManualBind({ activationState: "ACTIVE", status: "ACTIVE", boundStoreCount: 0 })).toBe(true);
    expect(needsManualBind({ activationState: "ACTIVE", status: "ACTIVE", boundStoreCount: 1 })).toBe(false);
    expect(needsManualBind({ activationState: "PENDING_CREDENTIAL", status: "UNVERIFIED", boundStoreCount: 0 })).toBe(false);
    expect(isAutoBound({ boundBy: "system:onboarding" })).toBe(true);
    expect(isAutoBound({ boundBy: "ops01" })).toBe(false);
  });

  it("mock：已核验、已开产品、缺密钥 = PENDING_CREDENTIAL，列出三项街口密钥，不出激活", async () => {
    const api = createMockPayCenterApi();
    const d = await api.channelAccounts.detail("JKP7003");
    expect(d.record.account.activationState).toBe("PENDING_CREDENTIAL");
    expect(d.record.secrets?.map((s) => [s.name, s.present])).toEqual([["API_KEY", false], ["SECRET_KEY", false], ["MERCHANT_KEY", false]]);
    expect(d.allowedActions).not.toContain("activate");
    const row = (await api.channelAccounts.list({ size: 50 })).records.find((r) => r.payMerchantNo === "NWP7000");
    expect(row?.activationState).toBe("ACTIVE");
  });
});

describe("O5 核准后交接", () => {
  it("启用进度映射到三步：核验（含开产品）→ 导入密钥 → 激活 → 完成", () => {
    expect(["PENDING_VERIFICATION", "PENDING_PRODUCTS", "PENDING_CREDENTIAL", "PENDING_ACTIVATION", "ACTIVE", "SUSPENDED", undefined].map(handoverStage))
      .toEqual([0, 0, 1, 2, 3, null, null]);
  });
});

describe("台湾发票 P1 I-O1：主体审核的发票使用类型", () => {
  it("公司、行号按申报值；没填或非法值算未申报", () => {
    expect(invoiceUsageOf({ legalForm: "COMPANY", invoiceUsage: "EXEMPT_SMALL" })).toEqual({ usage: "EXEMPT_SMALL", person: false });
    expect(invoiceUsageOf({ legalForm: "ENTERPRISE", invoiceUsage: "UNIFORM_INVOICE" })).toEqual({ usage: "UNIFORM_INVOICE", person: false });
    expect(invoiceUsageOf({ legalForm: "COMPANY" })).toEqual({ usage: null, person: false });
    expect(invoiceUsageOf({ legalForm: "COMPANY", invoiceUsage: "NONE_NATURAL_PERSON" }).usage).toBeNull();
    expect(invoiceUsageOf(null)).toEqual({ usage: null, person: false });
  });
  it("个人固定未办税籍，即便旧修订没有这个键", () => {
    expect(invoiceUsageOf({ legalForm: "NATURAL_PERSON" })).toEqual({ usage: "NONE_NATURAL_PERSON", person: true });
  });
});
