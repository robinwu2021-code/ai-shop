// @vitest-environment happy-dom
/**
 * 列表只取一页，超出的悄悄看不到。
 * 假接口按真后端封顶（订单 / 商品 / 会员 / 评价 50，进销存 100），多要也不给。
 */
import { beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import "./component-setup";

const m = vi.hoisted(() => ({
  show: (() => {}) as () => unknown, bottom: (() => {}) as () => unknown,
  load: (() => {}) as (q: Record<string, string>) => unknown,
  api: {} as Record<string, unknown>,
}));
vi.mock("@dcloudio/uni-app", () => ({
  onShow: (cb: () => unknown) => { m.show = cb; },
  onReachBottom: (cb: () => unknown) => { m.bottom = cb; },
  onLoad: (cb: (q: Record<string, string>) => unknown) => { m.load = cb; },
  onHide: vi.fn(), onUnload: vi.fn(), onPullDownRefresh: vi.fn(),
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string) => k, te: () => true }) }));
vi.mock("@/stores/merchant", () => ({
  useMerchantStore: () => ({
    can: () => true, canOperate: true, storeNo: "S1", stores: [], multiStore: false,
    ensureScope: async () => null, ensureStores: async () => null, ensureProfile: async () => null,
  }),
}));
vi.mock("@/shared/mch-subscribe", () => ({ askMchSubscribe: vi.fn() }));
vi.mock("@shared/ports/scan", () => ({ scanCode: vi.fn() }));
vi.mock("@/api", () => ({
  api: new Proxy({}, { get: (_o, key: string) => m.api[key] ?? (async () => []) }),
}));
import { FULFILLMENT } from "@shared/utils/constants";
import Delivery from "@/pages/delivery/index.vue";
import Customers from "@/pages/customers/index.vue";
import ActivityApply from "@/pages/platform-activity-apply/index.vue";
import GroupOpen from "@/pages/group-open/index.vue";
import Reviews from "@/pages/reviews/index.vue";
import ReachTasks from "@/pages/reach-tasks/index.vue";
import SyncRecords from "@/pages/stock-sync-records/index.vue";
import StockCheck from "@/pages/stock-check/index.vue";
import StockCross from "@/pages/stock-cross/index.vue";
import StockDocs from "@/pages/stock-docs/index.vue";
import ItemPicker from "@/components/biz/biz-item-picker.vue";

interface Q { page?: number; size?: number; keyword?: string; status?: string; fulfillments?: string[] }
const range = (n: number) => Array.from({ length: n }, (_, i) => i + 1);
function slice<T>(all: T[], q: Q = {}, cap = 50) {
  const size = Math.min(q.size ?? 20, cap);
  const from = ((q.page ?? 1) - 1) * size;
  return { records: all.slice(from, from + size), total: all.length, page: q.page ?? 1, size };
}
async function open(page: Parameters<typeof mount>[0], query: Record<string, string> = {}, props = {}) {
  m.show = m.load = () => {};
  const w = mount(page, {
    props,
    global: {
      mocks: { $t: (k: string, p?: object) => (p ? `${k} ${JSON.stringify(p)}` : k) },
      stubs: {
        "sh-scaffold": { template: "<div><slot/></div>" }, "sh-actionbar": { template: "<div><slot/></div>" },
        "sh-sheet": { props: ["visible"], template: "<div v-if='visible'><slot/></div>" },
        "biz-store-tag": true, "biz-member-batch": true,
      },
    },
  });
  void m.load(query);
  void m.show();
  await flushPromises();
  return w;
}
const bottom = async () => { void m.bottom(); await flushPromises(); };
beforeEach(() => { m.api = {}; m.bottom = () => {}; });

describe("配送页", () => {
  const order = (i: number, fulfillment: string, status = "PAID") =>
    ({ orderNo: `O${i}.`, fulfillment, status, buyerNickname: "b" });

  it("最近 50 单都是自提时，更早的自送单照样列出来", async () => {
    const all = [...range(60).map((i) => order(i, FULFILLMENT.PICKUP)), order(99, FULFILLMENT.DELIVERY)];
    m.api.mOrderList = vi.fn(async (q: Q) => slice(all.filter((o) =>
      (!q.status || o.status === q.status) && (!q.fulfillments || q.fulfillments.includes(o.fulfillment))), q));
    const w = await open(Delivery);
    expect(w.text()).toContain("O99.");
  });

  it("超过一页：总数是真的，触底能翻到最后一单；失败后再触底仍是那一页", async () => {
    const all = range(70).map((i) => order(i, FULFILLMENT.DELIVERY));
    const list = vi.fn(async (q: Q) => slice(all, q));
    m.api.mOrderList = list;
    const w = await open(Delivery);
    expect(w.find(".list-head").text()).toContain("70");
    list.mockRejectedValueOnce(new Error("x"));
    await bottom();
    await bottom();
    expect(list.mock.calls.map(([q]) => q.page)).toEqual([1, 2, 2]);
    expect(w.text()).toContain("O70.");
    await bottom();
    expect(list).toHaveBeenCalledTimes(3);
  });
});

describe("会员页", () => {
  const member = (no: string) => ({ memberNo: no, nickname: no, tags: [], orderCount: 0, totalSpentMinor: 0 });
  it("触底翻到第 51 个人", async () => {
    m.api.mMemberStats = async () => null;
    m.api.mMembers = vi.fn(async (q: Q) => slice(range(60).map((i) => member(`M${i}.`)), q));
    const w = await open(Customers);
    await bottom();
    expect(w.findAll(".sh-card.sh-mt-sm")).toHaveLength(60);
  });
  it("加载中切筛选不被吞掉，旧结果也不盖回来", async () => {
    let first!: (v: unknown) => void;
    const list = vi.fn((q: Q & { level?: string }) => (q.level
      ? Promise.resolve(slice([member("SLEEP")], q)) : new Promise((r) => { first = r; })));
    m.api.mMemberStats = async () => null;
    m.api.mMembers = list;
    const w = await open(Customers);
    (w.vm as unknown as { pickLevel(v: string): void }).pickLevel("SLEEPING");
    await flushPromises();
    expect(list).toHaveBeenCalledTimes(2);
    first(slice([member("OLD"), member("OLD2")]));
    await flushPromises();
    expect(w.findAll(".sh-card.sh-mt-sm")).toHaveLength(1);
  });
});

describe("选货", () => {
  const goods = range(120).map((i) => ({ goodsNo: `G${i}`, title: `货${i}号`, onSale: true }));
  beforeEach(() => {
    m.api.mGoodsList = vi.fn(async (q: Q) => slice(goods.filter((g) => !q.keyword || g.title.includes(q.keyword)), q));
  });
  it("平台活动报名：第 111 件搜得到，换了词已选的不丢", async () => {
    vi.useFakeTimers();
    m.api.mPlatformActivity = async () => ({ activityNo: "A", status: "RUNNING", enrollDeadline: Date.now() + 9e6 });
    const w = mount(ActivityApply, { global: { mocks: { $t: (k: string) => k }, stubs: {
      "sh-scaffold": { template: "<div><slot/></div>" }, "sh-actionbar": true,
      "sh-sheet": { props: ["visible"], template: "<div v-if='visible'><slot/></div>" } } } });
    void m.load({ activityNo: "A" });
    await vi.advanceTimersByTimeAsync(0);
    const vm = w.vm as unknown as { showGoods: boolean; goodsKeyword: string; picked: string[] };
    vm.showGoods = true;
    await vi.advanceTimersByTimeAsync(0);
    await w.findAll(".sh-cell").find((c) => c.text() === "货1号")!.trigger("tap");
    await w.find(".pick__search").setValue("货111号");
    await vi.advanceTimersByTimeAsync(400);
    await w.findAll(".sh-cell").find((c) => c.text() === "货111号")!.trigger("tap");
    expect(vm.picked).toEqual(["G1", "G111"]);
    w.unmount();
    vi.useRealTimers();
  });
  it("开团：活动里的货排在第 111 位，也显示货名而不是货号", async () => {
    m.api.mActivities = async () => [{ activityNo: "A", name: "团", triggerType: "GROUP", status: "RUNNING", goodsNos: ["G111"] }];
    const w = await open(GroupOpen, { activityNo: "A" });
    (w.vm as unknown as { sheet: string }).sheet = "goods";
    await flushPromises();
    expect(w.text()).toContain("货111号");
  });
});

describe("评价与触达", () => {
  it("第 51 条没回复的评价算进待回复，并排到最前", async () => {
    const all = range(60).map((i) => ({
      reviewNo: `R${i}`, content: `评${i}。`, rating: 5, images: [], createdAt: 1000 - i, reply: i === 55 ? "" : "谢谢",
    }));
    m.api.mReviewList = async (q?: Q) => slice(all, { size: 50, ...q }).records;
    const w = await open(Reviews);
    expect((w.vm as unknown as { sorted: { reviewNo: string }[] }).sorted[0]!.reviewNo).toBe("R55");
    expect((w.vm as unknown as { sorted: unknown[] }).sorted).toHaveLength(60);
  });
  it("消息批次能翻；没翻完时，更早的券先不插在中间", async () => {
    const tasks = range(25).map((i) => ({ taskNo: `T${i}`, title: `消息${i}。`, scene: "X", sentAt: 1000 - i, sent: 1, opened: 0, ordered: 0 }));
    m.api.mReachTasks = async (page = 1) => slice(tasks, { page, size: 20 }).records;
    m.api.mCouponIssues = async () => [{ issueNo: "I1", couponNo: "早券", issuedAt: 1, issued: 1 }];
    const w = await open(ReachTasks);
    expect(w.text()).not.toContain("早券");
    await bottom();
    expect(w.text()).toContain("消息25。");
    expect(w.text()).toContain("早券");
  });
});

describe("库存", () => {
  const stock = range(150).map((i) => ({ itemId: `I${i}`, name: `料${i}号`, onHand: 1, available: 1, flags: [] }));
  const pickable = vi.fn(async (q?: { q?: string; size?: number }) =>
    stock.filter((b) => !q?.q || b.name.includes(q.q)).slice(0, Math.min(q?.size ?? 50, 100)));
  beforeEach(() => { pickable.mockClear(); m.api.mStockPickable = pickable; });

  it("盘点：第 101 件之后的搜得到、勾得上；没列全时说出来", async () => {
    vi.useFakeTimers();
    const w = mount(StockCheck, { global: { mocks: { $t: (k: string) => k }, stubs: {
      "sh-scaffold": { template: "<div><slot/></div>" }, "sh-actionbar": true, "biz-store-tag": true } } });
    void m.load({});
    await vi.advanceTimersByTimeAsync(0);
    expect(w.text()).toContain("stockPick.limitedSearch");
    await w.find("input").setValue("料140号");
    await vi.advanceTimersByTimeAsync(400);
    expect(w.text()).toContain("料140号");
    expect(w.text()).not.toContain("stockPick.limitedSearch");
    w.unmount();
    vi.useRealTimers();
  });

  it("挑货弹层：后端搜；先发后到的旧结果不盖新的", async () => {
    vi.useFakeTimers();
    let slow!: (v: unknown) => void;
    const search = vi.fn((q: string) => (q === "料1" ? new Promise((r) => { slow = r; })
      : Promise.resolve({ rows: stock.filter((b) => b.name.includes(q)), limited: false })));
    const w = mount(ItemPicker, {
      props: { visible: true, title: "t", items: stock.slice(0, 100), limited: true, search } as never,
      global: { mocks: { $t: (k: string) => k }, stubs: { "sh-sheet": { template: "<div><slot/></div>" } } },
    });
    expect(w.text()).toContain("stockPick.limitedSearch");
    await w.find("input").setValue("料1");
    await vi.advanceTimersByTimeAsync(400);
    await w.find("input").setValue("料140号");
    await vi.advanceTimersByTimeAsync(400);
    slow({ rows: [stock[0]], limited: false });
    await vi.advanceTimersByTimeAsync(0);
    expect(w.findAll(".pick").map((n) => n.text())).toEqual([expect.stringContaining("料140号")]);
    w.unmount();
    vi.useRealTimers();
  });

  it("跨店总览：给满 100 件时说明没列全", async () => {
    m.api.mStockCrossStore = async (q: Q) => stock.slice(0, Math.min(q.size!, 100)).map((b) => ({ ...b, shortageLocations: 0, byLocation: [] }));
    const w = await open(StockCross);
    expect(w.text()).toContain("stockPick.limited");
  });

  it("单据展开：动过 130 件货就列 130 件", async () => {
    m.api.mStockDocuments = async () => [{ docNo: "D1", kind: "IN", status: "POSTED", totalQty: 1, occurredAt: "2026-12-26T10:00:00" }];
    const rows = range(130).map((id) => ({ id, itemId: `I${id}`, itemName: `行${id}`, qtyDelta: 1 }));
    m.api.mStockLedger = async (q: { cursor?: number; size?: number }) => {
      const entries = rows.filter((r) => r.id > (q.cursor ?? 0)).slice(0, Math.min(q.size ?? 50, 100));
      return { entries, nextCursor: entries.at(-1)?.id ?? null };
    };
    const w = await open(StockDocs);
    await w.find(".row__top").trigger("tap");
    await flushPromises();
    expect(w.findAll(".line")).toHaveLength(130);
  });

  it("同步记录：触底接着取，页码从 0 起", async () => {
    const list = vi.fn(async (_s: string, q: { page: number; size: number }) =>
      range(70).map((i) => ({ operationNo: `P${i}`, skuNo: `K${i}`, status: "COMPLETED" })).slice(q.page * q.size, (q.page + 1) * q.size));
    m.api.mStockSyncRecords = list;
    const w = await open(SyncRecords);
    await bottom();
    expect(list.mock.calls.map(([, q]) => q.page)).toEqual([0, 1]);
    expect(w.text()).toContain("K70");
  });
});
