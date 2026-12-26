// @vitest-environment happy-dom
/**
 * 三张列表页「看到的内容不对」：
 *   售后 —— 加载中切页签，load() 直接返回，页签变了列表没变；
 *   商品 —— 没有请求序号，先发后到的旧搜索盖掉新搜索；
 *   发票 —— 先加页码再请求，失败一次就永远跳过那一页。
 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import "./component-setup";

const m = vi.hoisted(() => ({
  show: (() => {}) as () => unknown,
  sales: vi.fn(), goods: vi.fn(), invoices: vi.fn(),
}));
vi.mock("@dcloudio/uni-app", () => ({
  onShow: (cb: () => unknown) => { m.show = cb; },
  onLoad: vi.fn(), onHide: vi.fn(), onReachBottom: vi.fn(), onPullDownRefresh: vi.fn(),
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string) => k }) }));
vi.mock("@/stores/merchant", () => ({
  useMerchantStore: () => ({
    can: () => true, canOperate: true, storeNo: "S1", categoryCodes: [], multiStore: false,
    ensureScope: async () => null, ensureProfile: async () => null, ensureStores: async () => null,
  }),
}));
vi.mock("@/shared/mch-subscribe", () => ({ askMchSubscribe: vi.fn() }));
vi.mock("@/api", () => ({
  api: new Proxy({ mAfterSaleWorklist: m.sales, mGoodsList: m.goods, mSiList: m.invoices } as Record<string, unknown>, {
    get: (own, key: string) => own[key] ?? (async () => []),
  }),
}));
import AfterSale from "@/pages/after-sale/index.vue";
import GoodsList from "@/pages/goods-list/index.vue";
import Invoices from "@/pages/sales-invoices/index.vue";

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: Error) => void;
  const promise = new Promise<T>((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}
async function open(page: Parameters<typeof mount>[0]) {
  const w = mount(page, {
    global: {
      mocks: { $t: (k: string) => k },
      stubs: { "sh-scaffold": { template: "<div><slot/></div>" }, "biz-store-tag": true },
    },
  });
  void m.show();
  await flushPromises();
  return w;
}
beforeEach(() => { m.sales.mockReset(); m.goods.mockReset(); m.invoices.mockReset(); });

describe("售后页切页签", () => {
  const rows = (...nos: string[]) => ({
    records: nos.map((no) => ({ afterSale: { afterSaleNo: no, subOrderNo: no, status: "REFUNDED", type: "REFUND_ONLY", refundMinor: 1 } })),
    total: nos.length,
  });
  const tab = (w: Awaited<ReturnType<typeof open>>, key: string) =>
    w.findAll("text").find((n) => n.text().startsWith(key))!.trigger("tap");

  it("加载中切过去，列表跟着换；迟到的旧页签结果不算数", async () => {
    const slow = deferred<ReturnType<typeof rows>>();
    m.sales.mockImplementation((q: { pending: boolean; size: number }) =>
      q.pending && q.size > 1 ? slow.promise : Promise.resolve(q.pending ? rows("P1") : rows("A1", "A2")));
    const w = await open(AfterSale);
    await tab(w, "afterSale.allTab");
    await flushPromises();
    expect(w.text()).toContain("A2");
    slow.resolve(rows("P1"));
    await flushPromises();
    expect(w.text()).toContain("A2");
    expect(w.text()).not.toContain("P1");
    w.unmount();
  });

  it("新页签还没回来时，不摆着上一个页签的单子，也不说「没有」", async () => {
    m.sales.mockResolvedValueOnce(rows("P1"));
    const w = await open(AfterSale);
    expect(w.text()).toContain("P1");
    m.sales.mockReturnValue(new Promise(() => {}));
    await tab(w, "afterSale.allTab");
    await flushPromises();
    expect(w.text()).not.toContain("P1");
    expect(w.text()).not.toContain("afterSale.empty");
    w.unmount();
  });
});

describe("商品列表搜索", () => {
  const page = (title: string) => ({
    records: [{ goodsNo: title, title, skus: [], status: "ON_SALE", onSale: true, price: 1, stock: 1 }], total: 1,
  });
  it("先发的搜索后到，不盖掉后一次的结果", async () => {
    vi.useFakeTimers();
    const first = deferred<ReturnType<typeof page>>();
    m.goods.mockImplementation((q: { keyword?: string }) =>
      q.keyword === "米" ? first.promise : Promise.resolve(page(q.keyword ? "米粉" : "全部")));
    const w = mount(GoodsList, {
      global: { mocks: { $t: (k: string) => k }, stubs: { "sh-scaffold": { template: "<div><slot/></div>" } } },
    });
    void m.show();
    await vi.advanceTimersByTimeAsync(0);
    const search = (v: string) => { (w.vm as unknown as { onSearch(v: string): void }).onSearch(v); return vi.advanceTimersByTimeAsync(300); };
    await search("米");
    await search("米粉");
    first.resolve(page("旧结果"));
    await vi.advanceTimersByTimeAsync(0);
    expect(w.text()).toContain("米粉");
    expect(w.text()).not.toContain("旧结果");
    w.unmount();
    vi.useRealTimers();
  });
});

describe("销售发票加载更多", () => {
  it("第 2 页失败后再点，要的还是第 2 页", async () => {
    const page = (no: string) => ({ records: [{ invoiceNo: no, fiscalNumber: no, status: "ISSUED", currency: "TWD", totalMinor: 1 }], total: 3 });
    m.invoices.mockResolvedValueOnce(page("F1")).mockRejectedValueOnce(new Error("x")).mockResolvedValue(page("F2"));
    const w = await open(Invoices);
    const more = () => w.findAll(".sh-btn").find((b) => b.text() === "salesInvoice.more")!.trigger("tap");
    await more();
    await flushPromises();
    await more();
    await flushPromises();
    expect(m.invoices.mock.calls.map(([q]) => q.page)).toEqual([1, 2, 2]);
    expect(w.text()).toContain("F1");
    expect(w.text()).toContain("F2");
    w.unmount();
  });
});
