// @vitest-environment happy-dom
/** 付款申报：结果没弄清之前只能原样再交同一份；换了操作员看不到 */
import { beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import "./component-setup";
import { ApiError } from "@shared/net/http-client";

const m = vi.hoisted(() => ({
  load: (_q: Record<string, string>) => {}, show: () => {}, actor: "U1", disk: new Map<string, unknown>(), full: false,
  claims: vi.fn(), submit: vi.fn(), reserve: vi.fn(),
}));
vi.mock("@dcloudio/uni-app", () => ({ onLoad: (f: typeof m.load) => { m.load = f; }, onShow: (f: () => void) => { m.show = f; }, onHide: vi.fn() }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({
  can: () => true, storeNo: "S1", profile: { merchantNo: "M1" }, ensureProfile: async () => {}, ensureStoreTimeZone: async () => {},
}) }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string) => k, te: (k: string) => k === "bizMall.err.OFFLINE_ALREADY_PAID" }) }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: async () => "12345" }));
vi.mock("@/shared/mall", async (real) => ({ ...await real<object>(), readImageBytes: async () => new ArrayBuffer(4), sniffImageType: () => "image/png" }));
vi.mock("@/api", () => ({ api: {
  mManagementContext: async () => ({ actorKey: m.actor }),
  mMallOrder: async () => ({ summary: { order: { status: "AWAITING_PAYMENT", store: { storeNo: "S1" } }, paymentStatus: "UNPAID" }, lines: [] }),
  mMallInstructions: async () => ({ orderNo: "O1", collectionMethod: "BANK_TRANSFER", payable: { currency: "TWD", minor: "100" }, instructions: {} }),
  mMallClaims: m.claims, mMallSubmitClaim: m.submit, mMallReserveEvidence: m.reserve, mMallUploadEvidence: async () => {},
} }));
import Page from "../src/pages/biz-mall-order/index.vue";

let page: VueWrapper;
const timeout = () => new ApiError(-1, "request:fail timeout");
async function enter() {
  page?.unmount();
  page = mount(Page, { global: { stubs: { "sh-scaffold": { template: "<div><slot/></div>" }, "sh-section": { template: "<div><slot/></div>" },
    "sh-uploader": { template: "<div class='add' @click=\"$emit('add')\"/>" }, "sh-go": { template: "<div class='go'/>" } } } });
  m.load({ orderNo: "O1" }); m.show(); await flushPromises();
}
async function press() { await page.get(".sh-btn").trigger("tap"); await flushPromises(); }
async function report() { await page.get(".add").trigger("click"); await page.get(".go").trigger("tap"); await flushPromises(); await press(); }
const sent = (n: number) => m.submit.mock.calls[n]![2];

beforeEach(() => {
  vi.clearAllMocks(); m.disk.clear(); m.full = false; m.actor = "U1";
  m.claims.mockResolvedValue([]); m.submit.mockReset(); m.reserve.mockResolvedValue({ assetKey: "E1" });
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: vi.fn(),
    chooseImage: (o: { success: (r: object) => void }) => o.success({ tempFilePaths: ["a.png"] }),
    getStorageSync: (k: string) => m.disk.get(k) ?? "",
    setStorageSync: (k: string, v: unknown) => { if (m.full) throw new Error("full"); m.disk.set(k, v); },
    removeStorageSync: (k: string) => { m.disk.delete(k); } });
});

it("离开再进来，原样再交同一份，不重传凭证", async () => {
  m.submit.mockRejectedValueOnce(timeout()).mockResolvedValue({});
  await enter(); await report();
  expect(page.text()).toContain("bizMall.claim.unknown");
  await enter(); await press();
  expect(sent(1)).toEqual(sent(0));
  expect(m.reserve).toHaveBeenCalledTimes(1);
  expect(m.disk.size).toBe(0);
});
it("申报列表里已经有这一份：直接了结", async () => {
  m.submit.mockRejectedValueOnce(timeout());
  await enter(); await report();
  m.claims.mockResolvedValue([{ claimNo: sent(0).claimNo, status: "SUBMITTED" }]);
  await enter();
  expect(page.text()).toContain("bizMall.claim.waiting");
  expect(m.disk.size).toBe(0);
});
it("明确被拒：表单还在，再交用新号", async () => {
  m.submit.mockRejectedValueOnce(new ApiError(10400, "OFFLINE_ALREADY_PAID")).mockResolvedValue({});
  await enter(); await report();
  expect(page.text()).toContain("bizMall.err.OFFLINE_ALREADY_PAID");
  expect(m.disk.size).toBe(0);
  await press();
  expect(sent(1).claimNo).not.toBe(sent(0).claimNo);
});
it("换了操作员不会接到别人的那一份", async () => {
  m.submit.mockRejectedValueOnce(timeout());
  await enter(); await report();
  m.actor = "U2"; await enter();
  expect(page.text()).not.toContain("bizMall.claim.unknown");
  expect(m.disk.size).toBe(1);
});
it("存不下就不提交", async () => {
  await enter(); m.full = true; await report();
  expect(m.submit).not.toHaveBeenCalled();
  expect(page.text()).toContain("bizMall.claim.notSaved");
});
