/*
 * 预约的钟点是门店当地的钟点，与手机时区无关。手机固定在纽约（UTC-5）。
 * 时刻固定在台北 2027-01-01 00:30：迪拜还是 2026-12-31 20:30，纽约 2026-12-31 11:30 —— 三地跨着日子。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { FULFILLMENT } from "@shared/utils/constants";

const h = vi.hoisted(() => ({ query: {} as Record<string, string>, api: {} as Record<string, (...a: unknown[]) => unknown> }));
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
vi.mock("@ai-shop/ui/prompt", () => ({ confirm: async () => true, prompt: vi.fn() }));

import AppointmentPicker from "@/components/biz/biz-appointment-picker.vue";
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
  const w = mount(page, { global: { components: { "biz-appointment-picker": AppointmentPicker }, mocks: { $t: (k: string, p?: { t?: string }) => (p?.t ? `${k} ${p.t}` : k) },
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
const texts = (w: Page, css: string) => w.findAll(css).map((x) => x.text());
async function openPanel(w: Page) {
  await slotCard(w).trigger("tap");
  await flushPromises();
}
async function choose(w: Page, day: string, time: string) {
  await openPanel(w);
  await pickTime(w, day, time);
}
async function pickTime(w: Page, day: string, time: string) {
  await w.findAll(".date").find((x) => x.text() === day)!.trigger("tap");
  await w.findAll(".time").find((x) => x.text().startsWith(time))!.trigger("tap");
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
  h.api = { appointmentSlots: vi.fn(async () => ({ scheduled: false, slots: [] })), addressList: async () => [ADDRESS], createOrder: vi.fn(async () => ({ orderNo: "O1" })), cartList: async () => [], goodsGroup: async () => null, goodsBatch: async () => null,
    couponBest: async () => ({ discountMinor: 0, usable: [], unusable: [] }),
    orderCapability: async () => ({ merchants: [], usablePayMethods: null, usablePayModes: ["ONLINE"] }) };
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); });

it("前提：手机真的在纽约", () => expect(new Date(NOW).getHours()).toBe(11));

describe("确认订单", () => {
  it.each([["Asia/Taipei", TAIPEI_9], ["Asia/Dubai", DUBAI_9]])("★★★ %s 的店选 9 点，提交与显示都是门店的 9 点", async (zone, want) => {
    h.api.orderPreview = preview(zone);
    const w = await checkout();
    await choose(w, "01-01", "09:00");
    expect(slotCard(w).text()).toContain("2027-01-01 09:00");
    await submit(w);
    expect(h.api.createOrder).toHaveBeenCalledWith(expect.objectContaining({ appointmentAt: want }));
  });

  it("★★★ 从门店的今天开始，过了的不给；页面放久了也不给", async () => {
    h.api.orderPreview = preview("Asia/Taipei");
    const w = await checkout();
    vi.setSystemTime(TAIPEI_9);
    await openPanel(w);
    expect(texts(w, ".date")).toEqual(["01-01", "01-02", "01-03", "01-04", "01-05", "01-06", "01-07"]);
    expect(texts(w, ".time")).toEqual(["11:00", "14:00", "16:00", "18:00"]);
  });

  it.each([["旧后端没给时区", preview(undefined)], ["不认识的时区", preview("America/New_York")],
    ["试算失败", async () => { throw new Error("x"); }]])("★★★ %s：不能选、不能提交，说明原因；点一下重试", async (_, answer) => {
    h.api.orderPreview = answer;
    const w = await checkout({ appointmentAt: String(TAIPEI_9) });
    await openPanel(w);
    expect(texts(w, ".date")).toEqual([]);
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
    const same = await checkout();
    await choose(same, "01-01", "09:00");
    expect(slotCard(same).text()).toContain("2027-01-01 09:00");

    h.api.orderPreview = preview("Asia/Taipei", "Asia/Dubai");
    const w = await checkout({ appointmentAt: String(TAIPEI_9) });
    expect(slotCard(w).text()).toContain("confirm.whyStoreTimeMixed");
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
  });
});

describe("商品详情", () => {
  const goods = (timeZone?: string) => async () => ({ goodsNo: "G1", title: "清洗", cover: "🧹", type: "SERVICE", price: 100, onSale: true,
    fulfillments: [FULFILLMENT.APPOINTMENT], specGroups: [], skus: [{ skuNo: "S1", optionValues: [], spec: "", price: 100, stock: 3 }],
    merchant: { merchantNo: "M1", name: "店" }, store: { storeNo: "ST1", storeName: "店", timeZone }, promotions: [], params: [] });
  async function buyAt(w: Page, day: string, time: string) {
    await pickTime(w, day, time);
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
    expect(texts(await open(GoodsPage, { goodsNo: "G1" }), ".date")[0]).toBe("01-01");
    // 迪拜是 12-31 20:30，当天几个整点都过了
    h.api.goodsDetail = goods("Asia/Dubai");
    const w = await open(GoodsPage, { goodsNo: "G1" });
    expect(texts(w, ".date")).toEqual(["01-01", "01-02", "01-03", "01-04", "01-05", "01-06"]);
    expect(texts(w, ".time__t")).toEqual(["09:00", "11:00", "14:00", "16:00", "18:00"]);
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

describe("门店开了排期", () => {
  const H = 3_600_000;
  /** 台北 01-01 09:00、01-01 14:00、01-07 09:00 */
  const slot = (slotNo: string, startAt: number, remaining = 2) => ({ slotNo, storeNo: "ST0", startAt, endAt: startAt + H,
    capacity: 3, booked: 3 - remaining, remaining, status: "OPEN" });
  const ALL = [slot("S1", TAIPEI_9), slot("S2", TAIPEI_9 + 5 * H, 1), slot("S3", TAIPEI_9 + 6 * 24 * H)];
  const scheduled = (...slots: object[]) => vi.fn(async () => ({ scheduled: true, slots }));
  const carried = { appointmentAt: String(TAIPEI_9), appointmentSlotNo: "S1" };
  const goodsOf = async () => ({ goodsNo: "G1", title: "清洗", cover: "🧹", type: "SERVICE", price: 100, onSale: true,
    fulfillments: [FULFILLMENT.APPOINTMENT], specGroups: [], skus: [{ skuNo: "S1", optionValues: [], spec: "", price: 100, stock: 3 }],
    merchant: { merchantNo: "M0", name: "店" }, store: { storeNo: "ST0", storeName: "店", timeZone: "Asia/Taipei" }, promotions: [], params: [] });
  beforeEach(() => {
    h.api.orderPreview = preview("Asia/Taipei");
    h.api.appointmentSlots = scheduled(...ALL);
    h.api.goodsDetail = goodsOf;
  });

  it("★★★ 确认订单：问的是门店今天起 7 天，只列门店的时段，按天分开，带时段号提交", async () => {
    const w = await checkout();
    // 台北 01-01 00:00 起第 7 天结束 = 01-08 00:00
    expect(h.api.appointmentSlots).toHaveBeenCalledWith("ST0", NOW, Date.UTC(2027, 0, 7, 16));
    await openPanel(w);
    expect(texts(w, ".date")).toEqual(["01-01", "01-07"]);
    expect(texts(w, ".time__t")).toEqual(["09:00–10:00", "14:00–15:00"]);
    await pickTime(w, "01-01", "14:00");
    await submit(w);
    expect(h.api.createOrder).toHaveBeenCalledWith(expect.objectContaining({ appointmentAt: TAIPEI_9 + 5 * H, appointmentSlotNo: "S2" }));
  });

  it("★★★ 商品详情：选了门店的时段才能买，时段号带到确认订单", async () => {
    const w = await open(GoodsPage, { goodsNo: "G1" });
    await w.find(".actionbar__buy").trigger("tap");
    expect(uni.navigateTo).not.toHaveBeenCalled();
    await pickTime(w, "01-07", "09:00");
    await w.find(".actionbar__buy").trigger("tap");
    await flushPromises();
    expect(uni.navigateTo).toHaveBeenCalledWith({ url: expect.stringContaining(`&appointmentAt=${TAIPEI_9 + 6 * 24 * H}&appointmentSlotNo=S3`) });
  });

  it("★★★ 都约满了：两页都说明原因，不退回整点", async () => {
    h.api.appointmentSlots = scheduled();
    const g = await open(GoodsPage, { goodsNo: "G1" });
    expect(g.text()).toContain("goods.whyNoOpenSlot");
    expect(texts(g, ".time")).toEqual([]);
    const w = await checkout();
    await openPanel(w);
    expect(slotCard(w).text()).toContain("confirm.whyNoOpenSlot");
    expect(texts(w, ".time")).toEqual([]);
  });

  it("★★★ 时段取不到：不当成没开排期，点一下重试", async () => {
    h.api.appointmentSlots = async () => { throw new Error("x"); };
    const g = await open(GoodsPage, { goodsNo: "G1" });
    expect(g.text()).toContain("goods.whyNoSchedule");
    expect(texts(g, ".time")).toEqual([]);
    const w = await checkout(carried);
    expect(slotCard(w).text()).toContain("confirm.whyNoSchedule");
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
    h.api.appointmentSlots = scheduled(...ALL);
    await openPanel(w);
    expect(slotCard(w).text()).toContain("2027-01-01 09:00");
  });

  it.each([["被抢完或停约", { appointmentAt: String(TAIPEI_9), appointmentSlotNo: "GONE" }],
    ["门店刚开排期，带来的是整点", { appointmentAt: String(TAIPEI_9) }]])("★★★ 进页时带来的时段不在了（%s）：清掉并提示重选", async (_, query) => {
    const w = await checkout(query as unknown as Record<string, string>);
    expect(slotCard(w).text()).toContain("confirm.failSlot");
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
  });

  it.each([[80014], [80015]])("★★★ 提交时后端回 %i：提示重选、刷新时段，备注与地址还在，重选后能提交", async (code) => {
    const w = await checkout(carried);
    await w.find("input").setValue("门口有狗");
    const { ApiError } = await import("@shared/net/http-client");
    h.api.createOrder = vi.fn(async () => { throw new ApiError(code, "x"); });
    h.api.appointmentSlots = scheduled(ALL[1]!);
    await submit(w);
    expect(uni.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: "confirm.failSlot" }));
    expect(slotCard(w).text()).toContain("confirm.failSlot");
    h.api.createOrder = vi.fn(async () => ({ orderNo: "O1" }));
    await choose(w, "01-01", "14:00");
    await submit(w);
    expect(h.api.createOrder).toHaveBeenCalledWith(expect.objectContaining({ appointmentSlotNo: "S2", remark: "门口有狗", addressId: "A1" }));
  });

  it("★★★ 页面放着时时段开始了：不提交，提示重选", async () => {
    const w = await checkout(carried);
    vi.setSystemTime(TAIPEI_9);
    await submit(w);
    expect(h.api.createOrder).not.toHaveBeenCalled();
    expect(slotCard(w).text()).toContain("confirm.failSlot");
  });

  it("★★★ 几家店一起结算、有店开了排期：提示分开下单", async () => {
    h.api.orderPreview = preview("Asia/Taipei", "Asia/Taipei");
    const w = await checkout();
    expect(slotCard(w).text()).toContain("confirm.whySlotSeparate");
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
