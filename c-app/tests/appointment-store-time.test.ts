/*
 * 预约的钟点是门店当地的钟点，与手机时区无关。手机固定在纽约（UTC-5）。
 * 时刻固定在台北 2027-01-01 00:30：迪拜还是 2026-12-31 20:30，纽约 2026-12-31 11:30 —— 三地跨着日子。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { FULFILLMENT } from "@shared/utils/constants";

const h = vi.hoisted(() => ({ query: {} as Record<string, string>, api: {} as Record<string, (...a: unknown[]) => unknown>,
  picked: "", labels: [] as string[] }));
vi.mock("@dcloudio/uni-app", () => {
  const run = (cb: (q: Record<string, string>) => unknown) => void cb(h.query);
  return { onLoad: run, onShow: run, onHide: vi.fn(), onUnload: vi.fn(), onPullDownRefresh: vi.fn(), onReachBottom: vi.fn(),
    onShareAppMessage: vi.fn(), onShareTimeline: vi.fn(), onPageScroll: vi.fn() };
});
vi.mock("@/api", () => ({ api: new Proxy({}, { get: (_, k: string) => h.api[k] ?? (async () => []) }), idempotencyKey: () => "k1" }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string, p?: { t?: string }) => (p?.t ? `${k} ${p.t}` : k), te: () => true }) }));
vi.mock("@/ports/phone-login", () => ({ nativePhoneAuthorization: true }));
vi.mock("@/shared/fly", () => ({ flyToCart: vi.fn(), tapPoint: () => ({ x: 0, y: 0 }), setCartAnchor: vi.fn(),
  clearCartAnchor: vi.fn(), registerCartAnchor: vi.fn(), flyState: { visible: false } }));
vi.mock("@ai-shop/ui/prompt", () => ({ confirm: async () => true, prompt: vi.fn(),
  pick: async (o: { items: string[] }) => { h.labels = o.items; const i = o.items.indexOf(h.picked); return i < 0 ? null : i; } }));

import ConfirmPage from "@/pages/order-confirm/index.vue";
import GoodsPage from "@/pages/goods/index.vue";
import OrderPage from "@/pages/order/index.vue";
import OrdersPage from "@/pages/orders/index.vue";
import { useCartStore } from "@/stores/cart";
import { useUserStore } from "@/stores/user";

const NOW = Date.UTC(2026, 11, 31, 16, 30);
const TAIPEI_9 = Date.UTC(2027, 0, 1, 1);
const DUBAI_9 = Date.UTC(2027, 0, 1, 5);
const ADDRESS = { addressId: "A1", name: "王", phone: "0912345678", region: "台北", detail: "路 1 号", isDefault: true };
const AMOUNT = { goodsMinor: 100, freightMinor: 0, discountMinor: 0, pointsUsed: 0, pointsDeductMinor: 0, payableMinor: 100 };
const preview = (...zones: (string | null | undefined)[]) => async () => ({ amount: AMOUNT, items: [],
  subOrders: zones.map((timeZone, i) => ({ merchantNo: `M${i}`, store: { storeNo: `ST${i}`, storeName: "店", timeZone } })) });

async function open(page: object, query: Record<string, string> = {}) {
  h.query = query;
  const w = mount(page, { global: { mocks: { $t: (k: string, p?: { t?: string }) => (p?.t ? `${k} ${p.t}` : k) },
    stubs: { "sh-scaffold": { template: "<main><slot/></main>" }, "sh-actionbar": { template: "<div><slot/></div>" },
      "biz-sku-row": { template: "<div><slot/><slot name='right'/></div>" }, "sh-tabs": true, "biz-merchant-bar": true, "biz-review": true } } });
  await flushPromises();
  return w;
}
type Page = Awaited<ReturnType<typeof open>>;

/** 打开确认订单 */
async function checkout(query: Record<string, string> = {}) {
  useCartStore().items = [{ goodsNo: "G1", skuNo: "S1", title: "清洗", cover: "🧹", spec: "", price: 100, qty: 1, type: "SERVICE",
    fulfillment: FULFILLMENT.APPOINTMENT, merchantNo: "M0", merchantName: "店" }] as never;
  return open(ConfirmPage, { fulfillment: FULFILLMENT.APPOINTMENT, ...query });
}
const slotCard = (w: Page) => w.findAll(".recv").find((x) => x.text().includes("confirm.appointmentSlot"))!;
async function choose(w: Page, label: string) {
  h.picked = label;
  await slotCard(w).trigger("tap");
  await flushPromises();
}
async function submit(w: Page) {
  await w.findComponent({ name: "biz-phone-login-button" }).vm.$emit("ready", { userChanged: false });
  await flushPromises();
}

beforeEach(() => {
  vi.stubEnv("TZ", "America/New_York");
  vi.useFakeTimers({ now: NOW, toFake: ["Date"] });
  setActivePinia(createPinia());
  useUserStore().token = "tok";
  useUserStore().user = { userNo: "U1", phone: "0912345678" } as never;
  Object.assign(uni, { redirectTo: vi.fn(), navigateTo: vi.fn() });
  h.labels = [];
  h.api = { addressList: async () => [ADDRESS], createOrder: vi.fn(async () => ({ orderNo: "O1" })), cartList: async () => [], goodsGroup: async () => null, goodsBatch: async () => null,
    couponBest: async () => ({ discountMinor: 0, usable: [], unusable: [] }),
    orderCapability: async () => ({ merchants: [], usablePayMethods: null, usablePayModes: ["ONLINE"] }) };
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); });

it("前提：手机真的在纽约", () => expect(new Date(NOW).getHours()).toBe(11));

describe("确认订单", () => {
  it.each([["Asia/Taipei", TAIPEI_9], ["Asia/Dubai", DUBAI_9]])("★★★ %s 的店选 9 点，提交与显示都是门店的 9 点", async (zone, want) => {
    h.api.orderPreview = preview(zone);
    const w = await checkout();
    await choose(w, "2027-01-01 09:00");
    expect(slotCard(w).text()).toContain("2027-01-01 09:00");
    await submit(w);
    expect(h.api.createOrder).toHaveBeenCalledWith(expect.objectContaining({ appointmentAt: want }));
  });

  it("★★★ 从门店的今天开始，过了的不给；页面放久了也不给", async () => {
    h.api.orderPreview = preview("Asia/Taipei");
    const w = await checkout();
    vi.setSystemTime(TAIPEI_9);
    await choose(w, "");
    expect(h.labels.slice(0, 5)).toEqual(["2027-01-01 11:00", "2027-01-01 14:00", "2027-01-01 16:00", "2027-01-01 18:00", "2027-01-02 09:00"]);
  });

  it.each([["旧后端没给时区", preview(undefined)], ["不认识的时区", preview("America/New_York")],
    ["试算失败", async () => { throw new Error("x"); }]])("★★★ %s：不能选、不能提交，说明原因；点一下重试", async (_, answer) => {
    h.api.orderPreview = answer;
    const w = await checkout({ appointmentAt: String(TAIPEI_9) });
    await choose(w, "");
    expect(h.labels).toEqual([]);
    expect(slotCard(w).text()).toContain("confirm.whyNoStoreTime");
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
    // 后端恢复后，点卡片重新试算，带过来的时刻还在
    h.api.orderPreview = preview("Asia/Taipei");
    await slotCard(w).trigger("tap");
    await flushPromises();
    expect(slotCard(w).text()).toContain("2027-01-01 09:00");
  });

  it("★★★ 两家店时区相同照常；不同就不能提交", async () => {
    h.api.orderPreview = preview("Asia/Taipei", "Asia/Shanghai");
    await choose(await checkout(), "2027-01-01 09:00");
    expect(h.labels[0]).toBe("2027-01-01 09:00");

    h.api.orderPreview = preview("Asia/Taipei", "Asia/Dubai");
    const w = await checkout({ appointmentAt: String(TAIPEI_9) });
    expect(slotCard(w).text()).toContain("confirm.whyStoreTimeMixed");
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
  });
});

describe("商品详情", () => {
  const slots = ["2026-12-31", "2027-01-01"].map((date) => ({ date, times: [{ time: "09:00", left: 2 }, { time: "21:00", left: 2 }] }));
  const goods = (timeZone?: string) => async () => ({ goodsNo: "G1", title: "清洗", cover: "🧹", type: "SERVICE", price: 100, onSale: true,
    fulfillments: [FULFILLMENT.APPOINTMENT], specGroups: [], skus: [{ skuNo: "S1", optionValues: [], spec: "", price: 100, stock: 3 }],
    merchant: { merchantNo: "M1", name: "店" }, store: { storeNo: "ST1", storeName: "店", timeZone }, promotions: [], params: [], slots });
  const texts = (w: Page, css: string) => w.findAll(css).map((x) => x.text());
  async function buyAt(w: Page, day: string, time: string) {
    await w.findAll(".date").find((x) => x.text() === day)!.trigger("tap");
    await w.findAll(".time").find((x) => x.text().startsWith(time))!.trigger("tap");
    await w.find(".actionbar__buy").trigger("tap");
    await flushPromises();
  }

  it.each([["Asia/Taipei", TAIPEI_9], ["Asia/Dubai", DUBAI_9]])("★★★ %s 的店选 01-01 09:00，带走的是门店的 9 点", async (zone, want) => {
    h.api.goodsDetail = goods(zone);
    await buyAt(await open(GoodsPage, { goodsNo: "G1" }), "01-01", "09:00");
    expect(uni.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining(`&appointmentAt=${want}`) }));
  });

  it("★★★ 已过的日期与时段按门店时区去掉", async () => {
    h.api.goodsDetail = goods("Asia/Taipei");
    expect(texts(await open(GoodsPage, { goodsNo: "G1" }), ".date")).toEqual(["01-01"]);
    h.api.goodsDetail = goods("Asia/Dubai");
    const w = await open(GoodsPage, { goodsNo: "G1" });
    expect(texts(w, ".date")).toEqual(["12-31", "01-01"]);
    expect(texts(w, ".time__t")).toEqual(["21:00"]);
  });

  it("★★★ 没有门店时区：不给选，也买不了，说明原因", async () => {
    h.api.goodsDetail = goods();
    const w = await open(GoodsPage, { goodsNo: "G1" });
    expect(texts(w, ".date")).toEqual([]);
    expect(w.text()).toContain("goods.whyNoStoreTime");
    await w.find(".actionbar__buy").trigger("tap");
    await flushPromises();
    expect(uni.navigateTo).not.toHaveBeenCalled();
  });
});

describe("订单里的预约时间", () => {
  const order = (over: object) => ({ orderNo: "O1", status: "PAID", fulfillment: FULFILLMENT.APPOINTMENT, items: [], amount: AMOUNT,
    timeline: [], createdAt: NOW, appointmentAt: DUBAI_9, ...over });
  const store = { storeNo: "ST1", storeName: "店", timeZone: "Asia/Dubai" };

  it.each([["子单", { store }], ["主单号打开的单店单", { store: null, subOrders: [{ store }] }]])("★★★ 详情（%s）按门店时区", async (_, over) => {
    h.api.orderDetail = async () => order(over);
    const text = (await open(OrderPage, { orderNo: "O1" })).text();
    expect(text).toContain("2027-01-01 09:00");
    expect(text).not.toContain("13:00");
  });

  it("★★★ 列表按各自门店的时区；没有时区的标注偏移", async () => {
    h.api.orderList = async () => ({ records: [order({ status: "FULFILLING", store }), order({ orderNo: "O2", status: "FULFILLING", store: null })], total: 2 });
    const text = (await open(OrdersPage)).text();
    expect(text).toContain("2027-01-01 09:00");
    expect(text).toContain("2027-01-01 13:00 (UTC+08:00)");
  });
});
