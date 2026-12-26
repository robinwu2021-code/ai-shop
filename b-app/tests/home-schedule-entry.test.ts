// @vitest-environment happy-dom
/* 工作台的「预约排期」入口：本店有上门服务商品，或开过时段，才显示。 */
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { uniMock } from "./component-setup";

const hooks = vi.hoisted(() => ({ show: [] as (() => unknown)[] }));
vi.mock("@dcloudio/uni-app", () => ({ onShow: (f: () => unknown) => void hooks.show.push(f) }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (k: string) => k, te: () => true }) }));
vi.mock("@shared/ports/push", () => ({ getPushDevice: async () => null }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: vi.fn(), confirm: vi.fn(), pick: vi.fn() }));
const api = vi.hoisted(() => ({ list: {} as Record<string, ReturnType<typeof import("vitest").vi.fn>> }));
vi.mock("@/api", () => ({ api: new Proxy({}, { get: (_, k: string) => (api.list[k] ??= vi.fn(async () => null)) }) }));

import { useMerchantStore } from "@/stores/merchant";
import Home from "@/pages/home/index.vue";

type Entry = { hasAppointmentGoods: boolean; hasSlots: boolean };
const NONE: Entry = { hasAppointmentGoods: false, hasSlots: false };
const GOODS: Entry = { hasAppointmentGoods: true, hasSlots: false };
const storage = new Map<string, unknown>();

const answer = (k: string, f: (...a: never[]) => unknown) => (api.list[k] = vi.fn(f as never));

async function home(entry: (storeNo: string) => Promise<Entry>, perms = ["biz:store"]) {
  const m = useMerchantStore();
  m.token = "tok";
  m.storeNo = "A";
  answer("mProfile", async () => ({ status: "ACTIVE" }));
  answer("mStoreList", async () => ["A", "B"].map((no) => ({ storeNo: no, name: no, status: "ACTIVE", isDefault: no === "A" })));
  answer("mMyStores", async () => []);
  answer("mBizScope", async () => ({ perms }));
  answer("mPayments", async () => []);
  const asked = answer("mAppointmentEntry", entry);
  m.profile = { status: "ACTIVE" } as never;
  const w = mount(Home, { global: { mocks: { $t: (k: string) => k }, stubs: { "sh-scaffold": { template: "<main><slot/></main>" } } } });
  const show = async () => { hooks.show.forEach((f) => f()); await flushPromises(); };
  await show();
  const labels = () => w.findAll(".entry__t").map((x) => x.text());
  return { m, w, show, labels, asked };
}

beforeEach(() => {
  api.list = {}; hooks.show = []; storage.clear();
  setActivePinia(createPinia());
  uniMock.navigateTo.mockClear();
  Object.assign(uniMock, {
    getStorageSync: (k: string) => storage.get(k) ?? "", setStorageSync: (k: string, v: unknown) => void storage.set(k, v),
    removeStorageSync: (k: string) => void storage.delete(k),
  });
});

describe("工作台「预约排期」入口", () => {
  it("★★★ 有上门服务商品：紧跟在发货设置后面，点了进排期页", async () => {
    const { w, labels, asked } = await home(async () => GOODS);
    expect(asked).toHaveBeenCalledWith("A");
    expect(labels()[labels().indexOf("shipSetting.title") + 1]).toBe("schedule.title");
    await w.findAll(".entry").find((x) => x.text().includes("schedule.title"))!.trigger("tap");
    expect(uniMock.navigateTo).toHaveBeenCalledWith({ url: "/pages/schedule/index" });
  });

  it("★★★ 没有上门服务商品但开过时段：照样显示", async () => {
    const { labels } = await home(async () => ({ hasAppointmentGoods: false, hasSlots: true }));
    expect(labels()).toContain("schedule.title");
  });

  it("★★★ 两样都没有：不显示，其余入口照常", async () => {
    const { labels } = await home(async () => NONE);
    expect(labels()).toContain("shipSetting.title");
    expect(labels()).not.toContain("schedule.title");
  });

  it("★★★ 没有 biz:store 权限：不显示，也不发请求", async () => {
    const { labels, asked } = await home(async () => GOODS, ["biz:goods"]);
    expect(labels()).toContain("mySpecs.title");
    expect(labels()).not.toContain("schedule.title");
    expect(asked).not.toHaveBeenCalled();
  });

  it("★★★ 换店：上一家的结果马上撤掉，按新店重新判断；上一家迟到的结果不算数", async () => {
    let lateA!: (v: Entry) => void;
    const { m, labels, show } = await home(async (no) => (no === "A" ? GOODS : NONE));
    expect(labels()).toContain("schedule.title");

    api.list.mAppointmentEntry = vi.fn((no: string) => (no === "A" ? new Promise<Entry>((r) => { lateA = r; }) : Promise.resolve(NONE))) as never;
    await show();
    await m.switchStore("B");
    await flushPromises();
    expect(labels()).not.toContain("schedule.title");
    await show();
    lateA(GOODS);
    await flushPromises();
    expect(api.list.mAppointmentEntry).toHaveBeenLastCalledWith("B");
    expect(labels()).not.toContain("schedule.title");
  });

  it("★★★ 查询失败或一直没回来：不挡其他内容；同一家店已经显示的不撤", async () => {
    const { labels, show } = await home(async () => { throw new Error("offline"); });
    expect(labels()).toContain("shipSetting.title");
    expect(labels()).not.toContain("schedule.title");

    api.list.mAppointmentEntry = vi.fn(async () => GOODS);
    await show();
    expect(labels()).toContain("schedule.title");

    api.list.mAppointmentEntry = vi.fn(() => new Promise(() => {})) as never;
    await show();
    expect(labels()).toContain("schedule.title");
    api.list.mAppointmentEntry = vi.fn(async () => { throw new Error("offline"); });
    await show();
    expect(labels()).toContain("schedule.title");
  });
});
