/**
 * 列表只取一页，超出的悄悄看不到。假接口按真后端封顶 50，多要也不给。
 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import "./setup";

const m = vi.hoisted(() => ({
  show: (() => {}) as () => unknown, bottom: (() => {}) as () => unknown,
  load: (() => {}) as (q: Record<string, string>) => unknown,
  goodsList: vi.fn(), storeNearby: vi.fn(), reviewList: vi.fn(),
}));
vi.mock("@/api", () => ({
  api: new Proxy({
    goodsList: m.goodsList, storeNearby: m.storeNearby, reviewList: m.reviewList,
    merchantDetail: async () => ({
      merchantNo: "M", name: "店", tags: [], ratingCount: 0, salesCount: 0, goodsCount: 70, scores: {}, joinedAt: 0,
    }),
  } as Record<string, unknown>, { get: (own, key: string) => own[key] ?? (async () => []) }),
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string) => k }) }));
vi.mock("@dcloudio/uni-app", () => ({
  onLoad: (cb: (q: Record<string, string>) => unknown) => { m.load = cb; },
  onShow: (cb: () => unknown) => { m.show = cb; },
  onReachBottom: (cb: () => unknown) => { m.bottom = cb; },
  onHide: vi.fn(), onUnload: vi.fn(), onPullDownRefresh: vi.fn(), onShareAppMessage: vi.fn(),
  onShareTimeline: vi.fn(), onPageScroll: vi.fn(),
}));
import Category from "@/pages/category/index.vue";
import Search from "@/pages/search/index.vue";
import Merchants from "@/pages/merchants/index.vue";
import MerchantPage from "@/pages/merchant/index.vue";
import Groups from "@/pages/groups/index.vue";

interface Q { page?: number; size?: number; type?: string }
const range = (n: number) => Array.from({ length: n }, (_, i) => i + 1);
function slice<T>(all: T[], q: Q) {
  const size = Math.min(q.size ?? 20, 50);
  const from = ((q.page ?? 1) - 1) * size;
  return { records: all.slice(from, from + size), total: all.length, page: q.page ?? 1, size };
}
const goods = range(70).map((i) => ({ goodsNo: `G${i}`, title: `货${i}。`, skus: [], groupBuy: i === 65 ? {} : null }));
const stores = range(70).map((i) => ({ storeNo: `S${i}`, storeName: `店${i}。` }));
const tabs = { props: ["items"], template: "<div><i v-for='t in items' :key='t.key'>{{ t.label }}</i></div>" };
const row = (p: string, f: string) => ({ props: [p], template: `<div class="hit">{{ ${p}.${f} }}</div>` });
async function open(page: Parameters<typeof mount>[0], query: Record<string, string> = {}) {
  m.show = m.load = () => {};
  const w = mount(page, { global: {
    mocks: { $t: (k: string, p?: object) => (p ? `${k} ${JSON.stringify(p)}` : k) },
    stubs: {
      "sh-scaffold": { template: "<div><slot/></div>" }, "sh-tabs": tabs, "sh-actionbar": true,
      "biz-goods-card": row("goods", "title"), "biz-goods-tile": row("goods", "title"),
      "biz-store-row": row("store", "storeName"), "biz-review": row("review", "content"),
      "biz-cart-fab": true, "biz-single-page-tip": true, "biz-shop-avatar": true, "biz-share-act": true,
      "biz-coupon-strip": true, "biz-group-card": true,
    },
  } });
  void m.load(query);
  void m.show();
  await flushPromises();
  return w;
}
const toEnd = async () => { for (let i = 0; i < 6; i++) { void m.bottom(); await flushPromises(); } };
beforeEach(() => {
  setActivePinia(createPinia());
  m.bottom = () => {};
  m.goodsList.mockReset().mockImplementation(async (q: Q) => slice(goods, q));
  m.storeNearby.mockReset().mockImplementation(async (q: Q) => slice(stores, q));
  m.reviewList.mockReset().mockImplementation(async (q: Q) =>
    slice(range(45).map((i) => ({ reviewNo: `R${i}`, content: `评${i}。` })), q).records);
});

describe("分类页", () => {
  it("触底翻到最后一件", async () => {
    const w = await open(Category);
    await toEnd();
    expect(w.findAll(".hit")).toHaveLength(70);
  });
  it("切了品类，迟到的上一个品类不盖过来", async () => {
    let slow!: (v: unknown) => void;
    m.goodsList.mockImplementationOnce(() => new Promise((r) => { slow = r; }))
      .mockImplementation(async (q: Q) => slice([{ goodsNo: "N", title: "新品类", skus: [] }], q));
    const w = await open(Category);
    (w.vm as unknown as { switchTab(t: string): void }).switchTab("SERVICE");
    await flushPromises();
    slow(slice([{ goodsNo: "O", title: "旧品类", skus: [] }], {}));
    await flushPromises();
    expect(w.findAll(".hit").map((n) => n.text())).toEqual(["新品类"]);
  });
});

it("搜索页：页签写总数，两个域都能翻完", async () => {
  const w = await open(Search, { keyword: "x" });
  expect(w.text()).toContain('search.goodsTab {"n":70}');
  expect(w.text()).toContain('search.merchantTab {"n":70}');
  await toEnd();
  expect(w.findAll(".hit")).toHaveLength(70);
  (w.vm as unknown as { tab: string }).tab = "merchants";
  await toEnd();
  expect(w.text()).toContain("店70。");
});

it("店铺页：附近的店翻完；中间失败一次不跳页", async () => {
  const w = await open(Merchants);
  m.storeNearby.mockRejectedValueOnce(new Error("x"));
  await toEnd();
  expect(w.findAll(".hit").map((n) => n.text())).toEqual(stores.map((s) => s.storeName));
});

it("商家页：商品翻完、页签写总数；评价也翻得完", async () => {
  const w = await open(MerchantPage, { merchantNo: "M" });
  expect(w.text()).toContain('merchant.goodsTab {"n":70}');
  await toEnd();
  expect(w.findAll(".hit")).toHaveLength(70);
  (w.vm as unknown as { tab: string }).tab = "reviews";
  await flushPromises();
  await toEnd();
  expect(w.findAll(".hit")).toHaveLength(45);
});

it("发起团：能开团的货排在第 65 位，也选得到", async () => {
  const w = await open(Groups);
  await (w.vm as unknown as { openCreate(): Promise<void> }).openCreate();
  await flushPromises();
  expect(w.text()).toContain("货65。");
  w.unmount();
});
