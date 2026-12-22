// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { can } from "./permissions";
const state = vi.hoisted(() => ({ tab: "market", perms: ["system:param:read"] as string[], list: vi.fn(), save: vi.fn(), types: vi.fn(), rate: vi.fn(), flag: vi.fn(), micro: vi.fn(), industryEnabled: vi.fn(), authEnabled: vi.fn(), scopeEnabled: vi.fn(), phoneEnabled: vi.fn(), phoneRemove: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: {
  smsRoutes: async () => [{prefix:"+886",channel:"mitake",ready:true}],
  listMarkets: async () => [{ code: "TW", name: "台湾", currency: "TWD", timezone: "Asia/Taipei", rate: 4.4, enabled: true }],
  saveMarketRate: state.rate, saveFeatureFlag: state.flag, setIndustryMicroAllowed: state.micro, setIndustryEnabled: state.industryEnabled,
  setAuthCodeDictEnabled: state.authEnabled, setServiceScopeEnabled: state.scopeEnabled,
  setTestPhoneEnabled: state.phoneEnabled, removeTestPhone: state.phoneRemove,
  listFeatureFlags: async () => [{ key: "NEW_HOME", name: "新首页", enabled: false, rolloutPercent: 20, updatedAt: "2026-01-01T00:00:00Z" }],
  listAuthCodeDict: async () => [{ code: "FRESH", name: "生鲜", sort: 1, enabled: true, merchantCount: 2, categoryCount: 0 }],
  listServiceScopes: async () => [{ scope: "CITY", enabled: true, merchantCount: 3 }],
  listTestPhones: async () => [{ id: 9, phone: "13800000000", code: "246810", enabled: true }],
  listTestIdentities: async () => ({ switchOn: true, items: [] }),
  listIndustries: async () => [{ industry: "RETAIL", name: "零售", sort: 1, enabled: true, wechatMicroAllowed: true, alipayMicroAllowed: true, pointsForced: false, remark: "原有依据" }],
  listStoreIndustries: state.list, saveStoreIndustry: state.save, mallBusinessTypes: state.types,
} }));
vi.mock("@/lib/use-can", () => ({ useCan: () => (code: string) => can(state.perms, code) }));
vi.mock("@/lib/use-page-tab", () => ({ usePageTab: () => [state.tab, vi.fn()], useNavTabs: () => [] }));
vi.mock("@/lib/i18n", () => ({ useT: () => (k: string) => k, useI18n: () => ({ locale: "zh", t: (k: string) => k }) }));
vi.mock("@/components/ui/tab-header", () => ({ TabHeader: () => null }));
vi.mock("@/components/ui/drawer", () => ({ Drawer: ({ open, children, footer }: { open: boolean; children: unknown; footer: unknown }) => open ? h("aside", {}, children as never, footer as never) : null, FieldGrid: ({ children }: { children: unknown }) => h("div", {}, children as never), DrawerSection: ({ children }: { children: unknown }) => h("div", {}, children as never), Field: ({ children }: { children: unknown }) => h("div", {}, children as never) }));
import SystemPage from "@/app/system/page";
let host: HTMLDivElement, root: Root, query: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  for (const f of [state.save, state.rate, state.flag, state.micro, state.industryEnabled, state.authEnabled, state.scopeEnabled, state.phoneEnabled, state.phoneRemove]) f.mockReset().mockResolvedValue(undefined);
  state.tab = "market"; state.perms = ["system:param:read"];
  state.list.mockResolvedValue([{ industryCode: "RETAIL", subIndustryCode: "", businessTypeCode: "RETAIL", nameZh: "零售", nameTw: "零售", nameEn: "Retail", sort: 1, enabled: false, version: 7 }]);
  state.save.mockImplementation(async (v) => ({ ...v, version: 8 }));
  state.types.mockResolvedValue([{ draft: { typeCode: "RETAIL", name: "零售" }, version: 1, catalogVersion: 1 }]);
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });
const hostButton = (text: string) => [...host.querySelectorAll("button")].find((b) => b.textContent === text);
const dialogButton = (text: string) =>
  [...document.querySelectorAll('[role="dialog"] button')].find((b) => b.textContent === text) as HTMLButtonElement;
async function type(input: HTMLInputElement | HTMLTextAreaElement, value: string) {
  await act(async () => {
    const proto = input instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(input, value);
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
/** 打开第一行的「更多」菜单并点其中一项 */
async function pickFromMore(item: string) {
  await act(async () => host.querySelector('[aria-haspopup="menu"]')!
    .dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  await act(async () => ([...document.querySelectorAll('[role="menuitem"]')].find((x) => x.textContent === item) as HTMLElement).click());
}
async function mount() {
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(SystemPage))));
  await act(async () => { await new Promise((r) => setTimeout(r, 30)); });
}
it("market readers cannot edit rates or enable a market", async () => {
  await mount();
  // 表格照常可读，但没有任何写入口
  expect(host.textContent).toContain("4.4");
  expect(host.querySelector('input, [role="switch"], [aria-haspopup="menu"]')).toBeNull();
  expect(hostButton("改汇率")).toBeUndefined();
});
it("market writers can maintain rates", async () => {
  state.perms = ["system:param:read", "system:param:update"];
  await mount();
  await act(async () => hostButton("改汇率")!.click());
  await type(document.querySelector("#mk-rate") as HTMLInputElement, "0");
  expect(dialogButton("保存汇率").disabled).toBe(true);
  await type(document.querySelector("#mk-rate") as HTMLInputElement, "4.6");
  expect(state.rate).not.toHaveBeenCalled();
  await act(async () => dialogButton("保存汇率").click());
  expect(state.rate).toHaveBeenCalledWith("TW", 4.6, true);
});
it("disabling a market asks first and leaves the stored rate alone", async () => {
  state.perms = ["system:param:read", "system:param:update"];
  await mount(); await pickFromMore("停用");
  expect(state.rate).not.toHaveBeenCalled();
  await act(async () => dialogButton("confirm.ok").click());
  expect(state.rate).toHaveBeenCalledWith("TW", 4.4, false);
});
it("parameter writers do not acquire payment industry authority", async () => {
  state.tab = "industry"; state.perms = ["system:param:read", "system:param:update"];
  await mount();
  expect(host.textContent).toContain("零售");
  expect(host.querySelector('[aria-haspopup="menu"]')).toBeNull();
  expect(document.body.textContent).not.toContain("关闭微信小微");
});
it("catalog readers see disabled industries without edit controls", async () => {
  state.tab = "storeIndustry"; state.perms = ["commerce:catalog:read"];
  await mount();
  expect(host.textContent).toContain("停用");
  expect([...host.querySelectorAll("button")].some((b) => ["新增子行业", "编辑"].includes(b.textContent!.trim()))).toBe(false);
});
it("catalog editors keep the original key and version when reopening a disabled row", async () => {
  state.tab = "storeIndustry"; state.perms = ["commerce:catalog:read", "commerce:catalog:edit"];
  // 顶层经营类型在套餐管理维护，这里只编辑子行业：拿一条停用的子行业来重开
  state.list.mockResolvedValue([
    { industryCode: "RETAIL", subIndustryCode: "", businessTypeCode: "RETAIL", nameZh: "零售", nameTw: "零售", nameEn: "Retail", sort: 1, enabled: true, version: 3 },
    { industryCode: "RETAIL", subIndustryCode: "CVS", businessTypeCode: "RETAIL", nameZh: "便利店", nameTw: "便利商店", nameEn: "CVS", sort: 2, enabled: false, version: 7 },
  ]);
  await mount(); await act(async () => [...host.querySelectorAll("button")].find((b) => b.textContent === "编辑")!.click());
  expect((host.querySelector("#si-industry") as HTMLSelectElement).value).toBe("RETAIL");
  expect((host.querySelector("#si-industry") as HTMLSelectElement).disabled).toBe(true);
  expect((host.querySelector("#si-sub") as HTMLInputElement).value).toBe("CVS");
  expect((host.querySelector("#si-reason") as HTMLInputElement).value).toBe("");
  // 编辑表单不带启停：保存不会顺手把停用的行打开
  expect(host.querySelector("#si-enabled")).toBeNull();
  await act(async () => {
    const reason = host.querySelector("#si-reason") as HTMLInputElement;
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(reason, "恢复配置");
    reason.dispatchEvent(new Event("input", { bubbles: true }));
  });
  await act(async () => [...host.querySelectorAll("button")].find((b) => b.textContent === "保存")!.click());
  expect(state.save).toHaveBeenCalledWith(expect.objectContaining({ industryCode: "RETAIL", subIndustryCode: "CVS", expectedVersion: 7, enabled: false, reason: "恢复配置" }));
});
it("toggles a store industry separately, with a reason and the current version", async () => {
  state.tab = "storeIndustry"; state.perms = ["commerce:catalog:read", "commerce:catalog:edit"];
  state.list.mockResolvedValue([
    { industryCode: "RETAIL", subIndustryCode: "CVS", businessTypeCode: "RETAIL", nameZh: "便利店", nameTw: "便利商店", nameEn: "CVS", sort: 2, enabled: false, version: 7 },
  ]);
  await mount(); await pickFromMore("启用");
  expect(dialogButton("confirm.ok").disabled).toBe(true);
  await type(document.querySelector('[role="dialog"] input') as HTMLInputElement, "恢复开放");
  await act(async () => dialogButton("confirm.ok").click());
  expect(state.save).toHaveBeenCalledWith(expect.objectContaining({ subIndustryCode: "CVS", nameZh: "便利店", sort: 2, enabled: true, expectedVersion: 7, reason: "恢复开放" }));
});
it("changes one payment channel at a time and keeps the existing note", async () => {
  state.tab = "industry"; state.perms = ["system:param:read", "system:industry:update"];
  await mount(); await pickFromMore("关闭支付宝小微");
  expect((document.querySelector("#ind-remark") as HTMLTextAreaElement).value).toBe("原有依据");
  expect(state.micro).not.toHaveBeenCalled();
  await act(async () => dialogButton("关闭支付宝小微").click());
  expect(state.micro).toHaveBeenCalledWith("RETAIL", "ALIPAY", false, "原有依据");
});
it("disabling an industry says that onboarded merchants are unaffected before it submits", async () => {
  state.tab = "industry"; state.perms = ["system:param:read", "system:industry:update"];
  await mount(); await pickFromMore("停用该行业");
  expect(document.querySelector('[role="dialog"]')!.textContent).toContain("不影响已入驻的商家");
  expect(state.industryEnabled).not.toHaveBeenCalled();
  await act(async () => dialogButton("confirm.ok").click());
  expect(state.industryEnabled).toHaveBeenCalledWith("RETAIL", false);
});
it("toggling a feature flag keeps the stored rollout percentage", async () => {
  state.tab = "flags"; state.perms = ["system:param:read", "system:param:update"];
  await mount(); await pickFromMore("启用");
  expect(state.flag).not.toHaveBeenCalled();
  await act(async () => dialogButton("confirm.ok").click());
  expect(state.flag).toHaveBeenCalledWith("NEW_HOME", true, 20);
});
it.each([
  ["authCode", "product:category:update", "停用", state.authEnabled, ["FRESH", false, "依据"]],
  ["scope", "system:industry:update", "关闭这一档", state.scopeEnabled, ["CITY", false, "依据"]],
] as const)("%s cannot be switched off without a reason", async (tab, perm, item, call, args) => {
  state.tab = tab; state.perms = ["system:param:read", perm];
  await mount(); await pickFromMore(item);
  expect(dialogButton("confirm.ok").disabled).toBe(true);
  await type(document.querySelector('[role="dialog"] input') as HTMLInputElement, "依据");
  await act(async () => dialogButton("confirm.ok").click());
  expect(call).toHaveBeenCalledWith(...args);
});
it.each([
  ["停用", "confirm.ok", state.phoneEnabled, [9, false]],
  ["删除", "删除", state.phoneRemove, [9]],
] as const)("test phone: %s waits for its confirmation", async (item, ok, call, args) => {
  state.tab = "testPhone"; state.perms = ["system:param:read", "system:testphone:update"];
  await mount(); await pickFromMore(item);
  expect(call).not.toHaveBeenCalled();
  await act(async () => dialogButton(ok).click());
  expect(call.mock.calls[0]).toEqual(args);
});
