/**
 * 订单详情的剩余时间要真的走，到点后状态要跟上。
 *
 * 此前两个倒计时都直接读 Date.now()，而它不是响应式的：停在页面上看，数字一直不动；
 * 过了付款时限，页面仍写「待付款」、仍给「去支付」，要手动下拉才变。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import "./setup";
import type { Order } from "@shared/types";

const m = vi.hoisted(() => ({
  orderDetail: vi.fn(), groupBuyDetail: vi.fn(),
  show: (() => {}) as () => unknown, hide: (() => {}) as () => unknown,
}));
vi.mock("@/api", () => ({
  api: {
    orderDetail: m.orderDetail, groupBuyDetail: m.groupBuyDetail,
    invoiceOfOrder: async () => null, orderPointsEarning: async () => [],
  },
}));
vi.mock("vue-i18n", () => ({
  useI18n: () => ({ t: (k: string, p?: { t?: string }) => (p?.t ? `${k} ${p.t}` : k) }),
}));
vi.mock("@dcloudio/uni-app", () => ({
  onLoad: (cb: (q: Record<string, string>) => unknown) => cb({ orderNo: "O1" }),
  onShow: (cb: () => unknown) => { m.show = cb; },
  onHide: (cb: () => unknown) => { m.hide = cb; },
  onPullDownRefresh: vi.fn(), onReachBottom: vi.fn(), onShareAppMessage: vi.fn(),
  onShareTimeline: vi.fn(), onPageScroll: vi.fn(),
}));
import OrderPage from "@/pages/order/index.vue";

const T0 = new Date("2026-12-26T10:00:00+08:00").getTime();
const order = (over: Partial<Order> = {}) => ({
  orderNo: "O1", status: "WAIT_PAY", fulfillment: "STORE_PICKUP", merchantName: "店",
  items: [{ goodsNo: "G1", skuNo: "S1", title: "米", cover: "", spec: "", price: 1, qty: 1, type: "GOODS" }],
  amount: { goodsMinor: 1, freightMinor: 0, discountMinor: 0, payableMinor: 1, paidMinor: 0 },
  timeline: [], createdAt: T0, payDeadlineAt: T0 + 90_000, ...over,
}) as unknown as Order;

async function open() {
  const w = mount(OrderPage, {
    global: {
      stubs: { "sh-scaffold": { template: "<div><slot /></div>" }, "sh-chip": true, "biz-sku-row": true },
      mocks: { $t: (k: string, p?: { t?: string }) => (p?.t ? `${k} ${p.t}` : k) },
    },
  });
  void m.show();
  await vi.advanceTimersByTimeAsync(0);
  return w;
}
let w: Awaited<ReturnType<typeof open>>;

beforeEach(() => {
  vi.useFakeTimers({ now: T0 });
  setActivePinia(createPinia());
  m.orderDetail.mockReset();
  m.groupBuyDetail.mockReset();
});
afterEach(() => {
  w.unmount();
  vi.useRealTimers();
});

describe("订单详情的剩余时间", () => {
  it("待付款倒计时每秒走", async () => {
    m.orderDetail.mockResolvedValue(order());
    w = await open();
    expect(w.text()).toContain("00:01:30");
    await vi.advanceTimersByTimeAsync(5_000);
    expect(w.text()).toContain("00:01:25");
  });

  it("拼团剩余时间每秒走", async () => {
    m.orderDetail.mockResolvedValue(order({ status: "PAID", groupNo: "GB1" }));
    m.groupBuyDetail.mockResolvedValue({ groupNo: "GB1", status: "OPEN", need: 1, joinedCount: 1, minCount: 2, expireAt: T0 + 60_000 });
    w = await open();
    expect(w.text()).toContain("00:01:00");
    await vi.advanceTimersByTimeAsync(3_000);
    expect(w.text()).toContain("00:00:57");
  });

  it("到点自动重拉；后端还没关单就隔一会儿再问，关了就停", async () => {
    m.orderDetail.mockResolvedValue(order());
    w = await open();
    expect(m.orderDetail).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(90_000);
    expect(m.orderDetail).toHaveBeenCalledTimes(2);
    m.orderDetail.mockResolvedValue(order({ status: "CANCELLED" }));
    await vi.advanceTimersByTimeAsync(10_000);
    expect(w.text()).toContain("orderStatus.CANCELLED".slice(-9));
    const calls = m.orderDetail.mock.calls.length;
    await vi.advanceTimersByTimeAsync(300_000);
    expect(m.orderDetail).toHaveBeenCalledTimes(calls);
  });

  it("后端一直不关也不会没完没了地问", async () => {
    m.orderDetail.mockResolvedValue(order());
    w = await open();
    await vi.advanceTimersByTimeAsync(3_600_000);
    expect(m.orderDetail.mock.calls.length).toBeLessThanOrEqual(10);
  });

  it("切后台就停，回来立刻是准的", async () => {
    m.orderDetail.mockResolvedValue(order());
    w = await open();
    void m.hide();
    expect(vi.getTimerCount()).toBe(0);
    vi.setSystemTime(T0 + 40_000);
    void m.show();
    await vi.advanceTimersByTimeAsync(0);
    expect(w.text()).toContain("00:00:50");
  });

  it("离开页面后没有残留的计时器", async () => {
    m.orderDetail.mockResolvedValue(order());
    w = await open();
    w.unmount();
    expect(vi.getTimerCount()).toBe(0);
  });
});
