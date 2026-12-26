// @vitest-environment happy-dom
/** 发放结果没弄清之前，同一批人只能用原来的发放号再问；离开页面、重启都一样 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import "./component-setup";
import { ApiError } from "@shared/net/http-client";

const m = vi.hoisted(() => ({
  load: (_q: Record<string, string>) => {}, actor: "U1", merchantNo: "M1", disk: new Map<string, unknown>(), full: false,
  issue: vi.fn(), confirm: vi.fn(),
}));
vi.mock("@dcloudio/uni-app", () => ({ onLoad: (h: typeof m.load) => { m.load = h; } }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({
  can: () => true, profile: { merchantNo: m.merchantNo }, ensureProfile: async () => {},
}) }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (key: string) => key }) }));
vi.mock("@ai-shop/ui/prompt", () => ({ confirm: m.confirm }));
vi.mock("@/api", () => ({ api: {
  mManagementContext: async () => ({ actorKey: m.actor, spaces: [] }),
  mCoupon: async (couponNo: string) => ({ couponNo, title: "九折券", benefitValue: 100, benefitMode: "CASH" }),
  mAudiencePreview: async () => ({ matched: 3, reachable: 2, skips: [] }),
  mIssueCoupon: m.issue,
} }));
import Page from "@/pages/coupon-send/index.vue";

const toast = vi.fn(), redirect = vi.fn();
const timeout = () => new ApiError(-1, "request:fail timeout");
let page: VueWrapper;
/** 进页面；再调一次等于退出后重进 */
async function enter(couponNo = "C1") {
  page?.unmount();
  page = mount(Page, { global: { mocks: { $t: (key: string) => key },
    stubs: { "sh-scaffold": { template: "<main><slot/></main>" }, "biz-audience-picker": true } } });
  m.load({ couponNo });
  await flushPromises();
}
const submit = async () => { await page.get(".bar__main").trigger("tap"); await flushPromises(); };
const checks = () => page.findAll(".sh-link").filter((x) => x.text() === "couponSend.check");
const check = async () => { await checks()[0]!.trigger("tap"); await flushPromises(); };
const keys = () => m.issue.mock.calls.map((c) => c[3]);

beforeEach(() => {
  for (const f of [m.issue, m.confirm, toast, redirect]) f.mockReset();
  m.disk.clear(); m.full = false; m.actor = "U1"; m.merchantNo = "M1";
  m.confirm.mockResolvedValue(true);
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: toast, redirectTo: redirect,
    getStorageSync: (k: string) => m.disk.get(k) ?? "",
    setStorageSync: (k: string, v: unknown) => { if (m.full) throw new Error("storage full"); m.disk.set(k, v); },
    removeStorageSync: (k: string) => { m.disk.delete(k); } });
});

describe("coupon send with an unknown result", () => {
  it("asks again with the same request after leaving the page, then forgets it", async () => {
    m.issue.mockRejectedValueOnce(timeout()).mockResolvedValue({ issueNo: "B1" });
    await enter();
    await submit();
    expect(toast).toHaveBeenLastCalledWith(expect.objectContaining({ title: "couponSend.unknown" }));
    await enter();
    m.confirm.mockClear();
    await check();
    expect(m.issue.mock.calls[1]).toEqual(m.issue.mock.calls[0]);
    expect(m.confirm).not.toHaveBeenCalled();
    expect(m.disk.size).toBe(0);
    expect(redirect).toHaveBeenCalledWith({ url: expect.stringContaining("issueNo=B1") });
  });

  it("is saved before it is sent", async () => {
    m.issue.mockImplementation(() => { expect(m.disk.size).toBe(1); return new Promise(() => {}); });
    await enter();
    await submit();
    await enter();
    expect(checks()).toHaveLength(1);
  });

  it("does not send what it could not save", async () => {
    m.full = true;
    await enter();
    await submit();
    expect(m.issue).not.toHaveBeenCalled();
    expect(toast).toHaveBeenLastCalledWith(expect.objectContaining({ title: "couponSend.notSaved" }));
  });

  it("another audience is another send; going back to the first reuses its number", async () => {
    m.issue.mockRejectedValue(timeout());
    await enter();
    await submit();
    await page.get(".sw").trigger("tap");
    await flushPromises();
    await submit();
    await page.get(".sw").trigger("tap");
    await flushPromises();
    await submit();
    const [first, other, again] = keys();
    expect(other).not.toBe(first);
    expect(again).toBe(first);
    expect(checks().length).toBe(2);
  });

  it.each([-1, 10410, 10500, 10409, 401])("keeps it on %i", async (code) => {
    m.issue.mockRejectedValue(new ApiError(code, "x"));
    await enter();
    await submit();
    await submit();
    expect(keys()[1]).toBe(keys()[0]);
  });

  it("a permission refusal settles a first send, but not a repeat; out of stock settles both", async () => {
    m.issue.mockRejectedValueOnce(new ApiError(70006, "没有权限")).mockRejectedValueOnce(timeout())
      .mockRejectedValueOnce(new ApiError(70006, "没有权限")).mockRejectedValueOnce(new ApiError(40001, "已领完"));
    await enter();
    await submit();
    expect(m.disk.size).toBe(0);
    await submit();
    await submit();
    expect(m.disk.size).toBe(1);
    await submit();
    expect(m.disk.size).toBe(0);
    expect(toast).toHaveBeenLastCalledWith(expect.objectContaining({ title: "已领完" }));
    expect(new Set(keys()).size).toBe(2);
  });

  it("belongs to one operator, merchant and coupon", async () => {
    m.issue.mockRejectedValue(timeout());
    await enter();
    await submit();
    await enter("C2");
    expect(checks()).toHaveLength(0);
    m.actor = "U2";
    await enter();
    expect(checks()).toHaveLength(0);
    m.actor = "U1"; m.merchantNo = "M2";
    await enter();
    expect(checks()).toHaveLength(0);
    m.merchantNo = "M1";
    await enter();
    expect(checks()).toHaveLength(1);
  });
});
