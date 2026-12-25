// @vitest-environment happy-dom
/*
 * 时间按当前门店所在市场，不按手机时区，也不按外观面板里选的市场。
 * 时刻固定在台北 2027-01-01 00:30（UTC 2026-12-31 16:30）：迪拜此刻还是 2026-12-31 20:30。
 */
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, defineStore, setActivePinia } from "pinia";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import "./component-setup";

const hooks = vi.hoisted(() => ({ show: [] as (() => unknown)[], load: [] as ((q: object) => unknown)[] }));
vi.mock("@dcloudio/uni-app", () => ({
  onShow: (f: () => unknown) => void hooks.show.push(f), onLoad: (f: (q: object) => unknown) => void hooks.load.push(f),
  onHide: () => {}, onUnload: () => {}, onPullDownRefresh: () => {}, onReachBottom: () => {},
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string, p?: { s?: string }) => (p?.s ? `${k} ${p.s}` : k), te: () => true }) }));
vi.mock("@shared/ports/push", () => ({ getPushDevice: async () => null }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: vi.fn(), confirm: async () => true, pick: vi.fn() }));
const api = vi.hoisted(() => ({ list: {} as Record<string, ReturnType<typeof import("vitest").vi.fn>> }));
vi.mock("@/api", () => ({ api: new Proxy({}, { get: (_, k: string) => (api.list[k] ??= vi.fn(async () => null)) }) }));

import { currentOffset, datetime, isoDate, setCurrentOffset, setStoreOffsetSource } from "@shared/utils/datetime";
import { useMerchantStore } from "@/stores/merchant";
import PayFlow from "@/pages/pay-flow/index.vue";
import Schedule from "@/pages/schedule/index.vue";
import StoreNotice from "@/pages/store-notice/index.vue";
import CouponEdit from "@/pages/coupon-edit/index.vue";
import ShTrace from "@ai-shop/ui/components/sh-trace.vue";
import { couponValidity } from "@/shared/coupon-text";
import { mallTime } from "@/shared/mall";

const NOW = Date.UTC(2026, 11, 31, 16, 30);
const store = (storeNo: string, timeZone?: string) => ({ storeNo, storeName: storeNo, status: "ACTIVE", isDefault: true, timeZone });
const zones: Record<string, string> = { TPE: "Asia/Taipei", DXB: "Asia/Dubai" };
const storage = new Map<string, unknown>();

function answer(k: string, v: unknown) { return (api.list[k] = vi.fn(async () => v)); }

/** 与 App 刷新后一样：本地只记着门店号，门店列表（不带时区）与证照分组（带时区）都要等接口 */
function start(storeNo: string) {
  setActivePinia(createPinia());
  const m = useMerchantStore();
  m.token = "tok";
  storage.clear();
  answer("mStoreList", [store(storeNo)]);
  answer("mMyStores", Object.entries(zones).map(([no, z]) => ({ entity: { entityNo: no }, stores: [store(no, z)] })));
  answer("mBizScope", { perms: ["*"] });
  setStoreOffsetSource(() => m.storeOffsetMinutes);
  return m;
}
async function open(page: object, q = {}) {
  hooks.show = []; hooks.load = [];
  const w = mount(page, { global: { mocks: { $t: (k: string) => k }, stubs: { "sh-scaffold": { template: "<main><slot/></main>" } } } });
  await Promise.all([...hooks.load.map((f) => f(q)), ...hooks.show.map((f) => f())]);
  await flushPromises();
  return w;
}

beforeEach(() => {
  api.list = {};
  vi.useFakeTimers({ now: NOW, toFake: ["Date"] });
  vi.stubGlobal("uni", { ...(globalThis as { uni?: object }).uni, showToast: vi.fn(), navigateBack: vi.fn(),
    getStorageSync: (k: string) => storage.get(k) ?? "", setStorageSync: (k: string, v: unknown) => void storage.set(k, v),
    removeStorageSync: (k: string) => void storage.delete(k) });
});
afterEach(() => { vi.useRealTimers(); setStoreOffsetSource(() => null); setCurrentOffset(480); });

describe("时区跟着当前门店", () => {
  it("★★★ 刷新后、换店后都取当前门店的，外观面板里选的市场不影响", async () => {
    const m = start("TPE");
    setCurrentOffset(-300);
    // getter 有缓存：换店后它要自己重算，页面渲染也是靠同一套跟踪
    const shown = defineStore("shown", { getters: { value: () => datetime(NOW) } })();
    await m.ensureStoreTimeZone();
    expect(shown.value).toBe("2027-01-01 00:30");
    answer("mStoreList", [store("DXB")]);
    await m.switchStore("DXB");
    expect(shown.value).toBe("2026-12-31 20:30");
  });

  it("★★ 时区拉不到时退回市场设置，不清空已有的证照分组", async () => {
    const m = start("NEW");
    api.list.mMyStores = vi.fn(async () => { throw new Error("offline"); });
    m.entityGroups = [{ entity: { entityNo: "E" }, stores: [store("TPE", "Asia/Taipei")] }] as never;
    await m.ensureStoreTimeZone();
    expect(m.entityGroups).toHaveLength(1);
    expect(currentOffset()).toBe(480);
  });
});

describe("跨零点", () => {
  it.each([["TPE", "2027-01-01"], ["DXB", "2026-12-31"]])("★★★ %s 收款流水打开就是门店的今天，往前翻一天", async (no, day) => {
    start(no);
    const got = answer("mPayStatement", { paidCount: 0, refundCount: 0, items: [], currency: "TWD" });
    answer("mPayRefunds", []);
    const w = await open(PayFlow);
    expect(got.mock.calls.map((c) => (c as unknown[])[0])).toEqual([day]);
    await w.findAll(".sh-link")[0]!.trigger("tap");
    await flushPromises();
    expect(got).toHaveBeenLastCalledWith(isoDate(NOW - 86_400_000));
  });

  it.each([["TPE", Date.UTC(2027, 0, 2, 1)], ["DXB", Date.UTC(2027, 0, 1, 5)]])("★★★ %s 开时段：明天 9 点是门店的明天 9 点", async (no, at) => {
    const m = start(no);
    await m.ensureStoreTimeZone();
    answer("mAppointmentSlots", []);
    const opened = answer("mOpenAppointmentSlot", null);
    const w = await open(Schedule);
    await (w.vm as unknown as { $: { setupState: { open(): Promise<void> } } }).$.setupState.open();
    expect(opened).toHaveBeenCalledWith(no, { startAt: at, endAt: at + 3_600_000, capacity: 1 });
  });

  it.each([["TPE", Date.UTC(2027, 0, 1, 16) - 1], ["DXB", Date.UTC(2026, 11, 31, 20) - 1]])("★★★ %s 公告「今天有效」到门店当天结束", async (no, end) => {
    start(no);
    answer("mStore", { announcement: "hi", announcementUntil: end });
    const w = await open(StoreNotice);
    const s = (w.vm as unknown as { $: { setupState: Record<string, never> } }).$.setupState as unknown as
      { endOfToday(): number; untilText: string; ttlKey: string };
    expect(s.endOfToday()).toBe(end);
    expect(s.ttlKey).toBe("today");
    expect(s.untilText).toBe("store.ttl.until store.ttl.todayAt 23:59");
  });

  it.each([["TPE", "2027-01-31", Date.UTC(2027, 0, 31, 15, 59, 59)], ["DXB", "2027-01-30", Date.UTC(2027, 0, 30, 19, 59, 59)]])(
    "★★★ %s 新券默认截止日与提交的截止时刻", async (no, day, end) => {
      start(no);
      const w = await open(CouponEdit);
      const s = (w.vm as unknown as { $: { setupState: unknown } }).$.setupState as
        { form: { endDay: string; validityMode: string }; draft: { endAt: number } };
      expect(s.form.endDay).toBe(day);
      s.form.validityMode = "ABSOLUTE";
      expect(s.draft.endAt).toBe(end);
      expect(isoDate(end)).toBe(day);
    });

  it("★★ 只显示的地方：券有效期、商城订单时间", async () => {
    const t = (_: string, p?: Record<string, unknown>) => String(p?.d);
    const m = start("TPE");
    await m.ensureStoreTimeZone();
    expect(couponValidity(t as never, { validityMode: "ABSOLUTE", endAt: NOW } as never)).toBe("01-01");
    expect(mallTime("2026-12-31T16:30:00Z")).toBe("2027-01-01 00:30");
  });

  it("★★★ 物流轨迹：给了门店偏移按门店，没给（顾客端）按设备", () => {
    const text = (utcOffset?: number) => mount(ShTrace, {
      props: { trace: { nodes: [{ at: NOW, text: "已揽收" }] } as never, showMap: false, utcOffset },
      global: { mocks: { $t: (_: string, p?: { t?: string }) => p?.t ?? "" } },
    }).text();
    const d = new Date(NOW);
    const p = (n: number) => String(n).padStart(2, "0");
    expect(text(480)).toContain("01-01 00:30");
    expect(text()).toContain(`${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`);
  });
});
