// @vitest-environment happy-dom
/** 商城下单：结果没弄清之前沿用原报价、原下单号；上次已经下成就去那一单 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createI18n } from "vue-i18n";
import "./component-setup";
import zh from "../src/i18n/locale/zh-CN";
import { ApiError } from "@shared/net/http-client";

const m = vi.hoisted(() => ({
  load: (_q: Record<string, string>) => {}, actor: "U1", storeNo: "S1", disk: new Map<string, unknown>(), full: false,
  quote: vi.fn(), place: vi.fn(), orders: vi.fn(), order: vi.fn(), instructions: vi.fn(), prompt: vi.fn(),
}));
vi.mock("@dcloudio/uni-app", () => ({ onLoad: (h: typeof m.load) => { m.load = h; } }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({
  can: () => true, storeNo: m.storeNo, profile: { merchantNo: "M1" }, ensureProfile: async () => {},
}) }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: m.prompt }));
vi.mock("@/api", () => ({ api: {
  mManagementContext: async () => ({ actorKey: m.actor, spaces: [] }),
  mMallOfflineQuote: m.quote, mMallPlaceOrder: m.place, mMallOrders: m.orders, mMallOrder: m.order, mMallIssueInstructions: m.instructions,
} }));
import Page from "../src/pages/biz-mall-checkout/index.vue";

const toast = vi.fn(), redirect = vi.fn();
const timeout = () => new ApiError(-1, "request:fail timeout");
const EXPIRES = "2026-12-26T04:15:00Z";
let page: VueWrapper, kind = "PLAN";
async function enter(query: Record<string, string> = {}) {
  page?.unmount();
  page = mount(Page, { global: { plugins: [createI18n({ legacy: false, locale: "zh-CN", messages: { "zh-CN": zh } })],
    stubs: { "sh-scaffold": { template: "<div><slot /></div>" }, "biz-store-tag": true,
      "sh-empty": { props: ["text"], template: "<div class='empty' @click=\"$emit('retry')\">{{ text }}</div>" },
      "sh-section": { template: "<div><slot /></div>" }, "sh-kv": { template: "<div><slot /></div>" },
      "sh-go": { props: ["text"], template: "<div class='go'>{{ text }}</div>" } } } });
  m.load({ sku: "K1", store: "S1", currency: "TWD", name: "PRO", methods: "BANK_TRANSFER,SALES_COLLECTION", ...query });
  await flushPromises();
}
const submit = async () => { await page.get(".sh-btn").trigger("tap"); await flushPromises(); };
const fill = async (line = "地址一") => {
  m.prompt.mockImplementation(async (o: { title: string }) => (o.title.includes("电话") || o.title.includes("手机") ? "0912345678" : line));
  for (const go of page.findAll(".go")) { await go.trigger("tap"); await flushPromises(); }
};
const sent = (n: number) => m.place.mock.calls[n]![1];
const summary = (orderNo: string, over = {}) => ({ order: { orderNo, payable: { currency: "TWD", minor: "100" }, createdAt: "2026-12-26T04:01:00Z", ...over } });

beforeEach(() => {
  for (const f of [m.quote, m.place, m.orders, m.order, m.instructions, m.prompt, toast, redirect]) f.mockReset();
  m.disk.clear(); m.full = false; m.actor = "U1"; m.storeNo = "S1"; kind = "PLAN";
  let n = 0;
  m.quote.mockImplementation(async () => ({ quoteNo: `Q${++n}`, payable: { currency: "TWD", minor: "100" }, components: [{ kind }], expiresAt: EXPIRES }));
  m.orders.mockResolvedValue([]);
  m.instructions.mockResolvedValue({});
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: toast, redirectTo: redirect,
    getStorageSync: (k: string) => m.disk.get(k) ?? "",
    setStorageSync: (k: string, v: unknown) => { if (m.full) throw new Error("storage full"); m.disk.set(k, v); },
    removeStorageSync: (k: string) => { m.disk.delete(k); } });
});

describe("mall checkout with an unknown result", () => {
  it("reuses the quote and number after leaving the page", async () => {
    m.place.mockRejectedValueOnce(timeout()).mockResolvedValue({ orderNo: "MO1" });
    await enter();
    await submit();
    expect(page.text()).toContain("不会重复下单");
    await enter();
    expect(m.quote).toHaveBeenCalledTimes(1);
    await submit();
    expect(sent(1)).toEqual(sent(0));
    expect(m.disk.size).toBe(0);
    expect(redirect).toHaveBeenCalledWith({ url: expect.stringContaining("orderNo=MO1") });
  });

  it("opens the order the lost submission created, wherever it sits in the list", async () => {
    m.place.mockRejectedValue(timeout());
    await enter();
    await submit();
    const full = Array.from({ length: 100 }, (_, i) => summary(`A${i}`, { payable: { currency: "TWD", minor: "999" } }));
    m.orders.mockResolvedValueOnce(full).mockResolvedValueOnce([summary("MO7"), summary("MO8")]);
    m.order.mockImplementation(async (_s: string, no: string) => ({ quote: { quoteNo: no === "MO7" ? "Q1" : "QX" } }));
    await enter();
    expect(m.orders).toHaveBeenLastCalledWith("S1", { limit: 100, afterOrderNo: "A99" });
    expect(m.place).toHaveBeenCalledTimes(1);
    expect(m.quote).toHaveBeenCalledTimes(1);
    expect(redirect).toHaveBeenCalledWith({ url: expect.stringContaining("orderNo=MO7") });
    expect(m.disk.size).toBe(0);
  });

  it("does not quote again while it cannot tell", async () => {
    m.place.mockRejectedValue(timeout());
    await enter();
    await submit();
    m.orders.mockRejectedValueOnce(timeout());
    await enter();
    expect(page.find(".sh-btn").exists()).toBe(false);
    expect(m.disk.size).toBe(1);
    await page.get(".empty").trigger("click");
    await flushPromises();
    expect(m.quote).toHaveBeenCalledTimes(1);
    await page.get('[data-method="SALES_COLLECTION"]').trigger("tap");
    await flushPromises();
    expect(m.quote).toHaveBeenCalledTimes(1);
  });

  it("never stores the address, and finds the order when it was typed differently the second time", async () => {
    kind = "HARDWARE";
    m.place.mockRejectedValueOnce(timeout()).mockRejectedValueOnce(new ApiError(10409, "IDEMPOTENCY_CONFLICT"));
    await enter();
    await fill("王小明路一号");
    await submit();
    expect(m.place).toHaveBeenCalledTimes(1);
    const disk = JSON.stringify([...m.disk]);
    expect(disk).not.toContain("王小明");
    expect(disk).not.toContain("0912345678");
    await enter();
    await fill("另一条路");
    m.orders.mockResolvedValue([summary("MO1")]);
    m.order.mockResolvedValue({ quote: { quoteNo: "Q1" } });
    await submit();
    expect(sent(1).idempotencyKey).toBe(sent(0).idempotencyKey);
    expect(redirect).toHaveBeenCalledWith({ url: expect.stringContaining("orderNo=MO1") });
  });

  it("takes a new number with the new quote once the old one has expired unused", async () => {
    m.place.mockRejectedValueOnce(timeout()).mockRejectedValueOnce(new ApiError(10409, "QUOTE_EXPIRED")).mockResolvedValue({ orderNo: "MO2" });
    await enter();
    await submit();
    await submit();
    await submit();
    expect(sent(1)).toEqual(sent(0));
    expect(sent(2).quoteNo).toBe("Q2");
    expect(sent(2).idempotencyKey).not.toBe(sent(0).idempotencyKey);
  });

  it("a repeat refused for another reason starts over only after the orders show nothing", async () => {
    m.place.mockRejectedValueOnce(timeout()).mockRejectedValue(new ApiError(10403, "STORE_UNAVAILABLE"));
    await enter();
    await submit();
    m.orders.mockRejectedValueOnce(timeout());
    await submit();
    expect(m.disk.size).toBe(1);
    await submit();
    expect(m.disk.size).toBe(0);
    expect(m.quote).toHaveBeenCalledTimes(2);
  });

  it.each([-1, 10410, 10500, 401])("keeps it on %i", async (code) => {
    m.place.mockRejectedValue(new ApiError(code, "x"));
    await enter();
    await submit();
    await submit();
    expect(sent(1)).toEqual(sent(0));
  });

  it("saves before sending, and does not send what it could not save", async () => {
    m.place.mockImplementation(() => { expect(m.disk.size).toBe(1); return new Promise(() => {}); });
    await enter();
    await submit();
    expect(m.place).toHaveBeenCalledTimes(1);
    m.disk.clear(); m.full = true; m.place.mockClear();
    await enter();
    await submit();
    expect(m.place).not.toHaveBeenCalled();
    expect(page.text()).toContain("没有提交");
  });

  it("belongs to one operator, store and item", async () => {
    m.place.mockRejectedValue(timeout());
    await enter();
    await submit();
    m.actor = "U2";
    await enter();
    m.actor = "U1"; m.storeNo = "S2";
    await enter({ store: "S2" });
    m.storeNo = "S1";
    await enter({ quantity: "2" });
    expect(m.quote).toHaveBeenCalledTimes(4);
    await enter();
    expect(m.quote).toHaveBeenCalledTimes(4);
  });
});
