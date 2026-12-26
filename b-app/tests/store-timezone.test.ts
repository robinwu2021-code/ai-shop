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
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string, p?: { s?: string; when?: string; zone?: string }) => (p?.when ? `${k} ${p.when} ${p.zone}` : p?.s ? `${k} ${p.s}` : k), te: () => true }) }));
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

/** 与真的 sh-scaffold 同一套规则：没取到、还不知道时，页面正文都不出来 */
const scaffold = {
  props: ["pending", "failed", "failedText"], emits: ["retry"],
  template: `<main><p v-if="failed" class="why" @click="$emit('retry')">{{ failedText }}</p><slot v-else-if="!pending"/></main>`,
};
const T9 = { TPE: Date.UTC(2027, 0, 2, 1), DXB: Date.UTC(2027, 0, 1, 5) };
const slot = (slotNo: string, startAt: number) =>
  ({ slotNo, startAt, endAt: startAt + 3_600_000, capacity: 1, booked: 0, remaining: 1, status: "OPEN" });
function later<T>() {
  let done!: (v: T) => void;
  return { wait: new Promise<T>((r) => { done = r; }), done };
}
const mine = (...nos: string[]) => nos.map((no) => ({ entity: { entityNo: no }, stores: [store(no, zones[no])] }));

describe("排期页：不知道门店时区就不许开", () => {
  /** 不替页面等时区，直接打开。返回「点开时段」：按钮在就点按钮，不在就直接调，两条路都不许开错 */
  async function visit() {
    // App.vue 冷启动做的事：都发出去，都不等
    const m = useMerchantStore();
    void m.ensureScope(); void m.ensureStores(); void m.ensureStoreTimeZone();
    await flushPromises();
    hooks.show = []; hooks.load = [];
    const w = mount(Schedule, { global: { mocks: { $t: (k: string) => k }, stubs: { "sh-scaffold": scaffold } } });
    hooks.show.forEach((f) => f());
    await flushPromises();
    const page = (w.vm as unknown as { $: { setupState: Record<string, unknown> } }).$.setupState as
      { form: { dayOffset: number; hour: number; hours: number; capacity: number }; open(): Promise<void> };
    const tap = async () => {
      const btn = w.findAll(".sh-btn").find((b) => b.text() === "schedule.open");
      await (btn ? btn.trigger("tap") : page.open());
      await flushPromises();
    };
    return { w, page, tap };
  }

  it("★★★ 时区接口慢：到之前不许开、不显示时刻，到了按门店时间开", async () => {
    start("DXB");
    const zone = later<unknown>();
    api.list.mMyStores = vi.fn(() => zone.wait) as never;
    answer("mAppointmentSlots", [slot("S1", T9.DXB)]);
    const opened = answer("mOpenAppointmentSlot", null);
    const { w, tap } = await visit();
    await tap();
    expect(opened).not.toHaveBeenCalled();
    expect(w.text()).not.toMatch(/\d\d:\d\d/);

    zone.done(mine("DXB"));
    await flushPromises();
    expect(w.find(".starts").text()).toBe("schedule.startsAt 2027-01-01 09:00 Asia/Dubai");
    expect(w.find(".slot__when").text()).toBe("2027-01-01 09:00");
    await tap();
    expect(opened).toHaveBeenCalledExactlyOnceWith("DXB", { startAt: T9.DXB, endAt: T9.DXB + 3_600_000, capacity: 1 });
  });

  it("★★★ 时区取不到：说明原因、不许开，重试成功后能开", async () => {
    start("DXB");
    const ok = api.list.mMyStores!;
    api.list.mMyStores = vi.fn(async () => { throw new Error("offline"); }) as never;
    answer("mAppointmentSlots", [slot("S1", T9.DXB)]);
    const opened = answer("mOpenAppointmentSlot", null);
    const { w, tap } = await visit();
    await tap();
    expect(opened).not.toHaveBeenCalled();
    expect(w.text()).toBe("schedule.whyNoStoreTime");

    api.list.mMyStores = ok;
    await w.find(".why").trigger("click");
    await flushPromises();
    await tap();
    expect(opened).toHaveBeenCalledExactlyOnceWith("DXB", expect.objectContaining({ startAt: T9.DXB }));
  });

  it("★★★ 换店后新店时区还没到：不许开，上一家的时段也不留在页面上", async () => {
    const m = start("TPE");
    answer("mMyStores", mine("TPE"));
    answer("mAppointmentSlots", [slot("S1", T9.TPE)]);
    const opened = answer("mOpenAppointmentSlot", null);
    const { w, tap } = await visit();
    expect(w.find(".slot__when").text()).toBe("2027-01-02 09:00");

    const zone = later<unknown>();
    api.list.mMyStores = vi.fn(() => zone.wait) as never;
    answer("mStoreList", [store("DXB")]);
    answer("mAppointmentSlots", []);
    void m.switchStore("DXB");
    await flushPromises();
    await tap();
    expect(opened).not.toHaveBeenCalled();
    expect(w.text()).not.toMatch(/\d\d:\d\d/);

    zone.done(mine("TPE", "DXB"));
    await flushPromises();
    expect(w.find(".slot").exists()).toBe(false);
    await tap();
    expect(opened).toHaveBeenCalledExactlyOnceWith("DXB", expect.objectContaining({ startAt: T9.DXB }));
  });

  it("★★★ 提交途中换店：A 店的时刻只开给 A 店，A 店晚到的列表不盖住 B 店", async () => {
    const m = start("TPE");
    const oldList = later<unknown>();
    api.list.mAppointmentSlots = vi.fn((no: string) => (no === "TPE" ? oldList.wait : Promise.resolve([slot("B", T9.DXB)]))) as never;
    const sent = later<unknown>();
    const opened = (api.list.mOpenAppointmentSlot = vi.fn(() => sent.wait) as never) as ReturnType<typeof vi.fn>;
    const { w, tap } = await visit();
    await tap();
    answer("mStoreList", [store("DXB")]);
    await m.switchStore("DXB");
    sent.done(null);
    await flushPromises();
    oldList.done([slot("A", T9.TPE)]);
    await flushPromises();
    expect(opened).toHaveBeenCalledExactlyOnceWith("TPE", expect.objectContaining({ startAt: T9.TPE }));
    expect(w.findAll(".slot__when").map((x) => x.text())).toEqual(["2027-01-01 09:00"]);
  });

  it.each([{ hour: 25 }, { hour: "" }, { hours: 0 }, { dayOffset: -1 }, { capacity: 0 }])(
    "★★ 填得不对就不提交，也不显示时刻：%o", async (bad) => {
      start("DXB");
      answer("mAppointmentSlots", []);
      const opened = answer("mOpenAppointmentSlot", null);
      const { w, page, tap } = await visit();
      Object.assign(page.form, bad);
      await tap();
      expect(opened).not.toHaveBeenCalled();
      expect(w.find(".starts").text()).toBe("schedule.badInput");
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
