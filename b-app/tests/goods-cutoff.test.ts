// @vitest-environment happy-dom
/** 截单时间：打开再保存不改就不变，按门店时区读写。区块入口关着（SHOW_FRESH_FIELDS），这里打开它来测 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import "./component-setup";
import { setStoreOffsetSource } from "@shared/utils/datetime";

const m = vi.hoisted(() => ({ load: async (_q: Record<string, string>) => {}, offset: null as number | null, goods: {} as Record<string, unknown>,
  draft: null as unknown, save: vi.fn() }));
vi.mock("@/shared/flags", async (original) => ({ ...await original<object>(), SHOW_FRESH_FIELDS: true }));
vi.mock("@dcloudio/uni-app", () => ({ onLoad: (h: typeof m.load) => { m.load = h; }, onShow: () => {}, onUnload: () => {}, onHide: () => {}, onBackPress: () => {} }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (key: string) => key, te: () => true, locale: { value: "zh-CN" } }), createI18n: () => ({ global: { t: (k: string) => k } }) }));
vi.mock("@ai-shop/ui/prompt", () => ({ prompt: vi.fn(), confirm: async () => true }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => ({
  can: () => true, storeNo: "S1", stores: [], profile: { merchantNo: "M1", status: "ACTIVE" }, currentStore: { storeNo: "S1" }, isActive: true, canOperate: true,
  ensureStores: async () => [], ensureProfile: async () => {},
  // 时区比商品晚到：回填要等它
  ensureStoreTimeZone: async () => { await new Promise((r) => setTimeout(r, 5)); m.offset = 240; },
}) }));
vi.mock("@/api", () => ({ api: new Proxy({}, { get: (_t, name) => {
  if (name === "mGoodsDetail") return async () => m.goods;
  if (name === "mGoodsDraft") return async () => m.draft;
  if (name === "mSaveGoods") return m.save;
  if (name === "mCategories" || name === "mCategoryTree") return async () => [{ categoryNo: "C1", name: "蔬菜", template: "FRESH", granted: true, children: [] }];
  if (name === "mGoodsPayMode") return async () => ({ payModes: [] });
  if (name === "mStoreFulfillment") return async () => ({ channels: [] });
  return async () => [];
} }) }));
import Page from "@/pages/goods-edit/index.vue";
import { cutoffField } from "@/pages/goods-edit/cutoff";

const AT = Date.UTC(2026, 7, 22, 14, 0, 37); // 海湾店当地 18:00:37
beforeEach(() => { m.offset = null; m.draft = null; m.save.mockReset().mockResolvedValue({ goodsNo: "G1" }); setStoreOffsetSource(() => m.offset); });
afterEach(() => setStoreOffsetSource(() => null));

describe("截单时间换算", () => {
  it.each([480, 240, -300, 0])("偏移 %i：没改就原样交回，改了按门店时区读", (offset) => {
    m.offset = offset;
    const field = cutoffField();
    const text = field.show(AT);
    expect(field.read(text)).toBe(AT);
    const wall = Date.UTC(2026, 7, 23, 9, 30) - offset * 60_000;
    expect(field.read("2026-08-23T09:30")).toBe(wall);
    expect(field.read("2026-08-23 09:30")).toBe(wall);
    expect(field.read(" ")).toBeUndefined();
  });
  it("没有截单时间", () => { const f = cutoffField(); expect(f.show(undefined)).toBe(""); expect(f.read("")).toBeUndefined(); });
});

type Vm = { fresh: { cutoffAt: string }; save: (thenSubmit: boolean) => Promise<void> };
describe.each(["线上版", "草稿"])("编辑页打开%s", (from) => {
  async function open() {
    const goods = { goodsNo: "G1", title: "青菜", titleI18n: { "zh-CN": "青菜" }, type: "FRESH", categoryNo: "C1", fulfillments: ["PICKUP"], specGroups: [],
      skus: [{ skuNo: "K1", optionValues: [], price: 100, stock: 5 }], cutoffAt: from === "草稿" ? AT - 86_400_000 : AT };
    m.goods = goods;
    if (from === "草稿") m.draft = { title: { "zh-CN": "青菜" }, categoryNo: "C1", type: "FRESH", specGroups: [], skus: [{ skuNo: "K1", optionValues: [], price: 100, stock: 5 }], fresh: { cutoffAt: AT } };
    const page = mount(Page, { shallow: true, global: { mocks: { $t: (k: string) => k }, stubs: { "sh-scaffold": { template: "<div><slot/></div>" } } } });
    await m.load({ goodsNo: "G1" });
    await flushPromises();
    return page;
  }
  it("按门店时区显示；不改就存回原值，改了按门店时区存", async () => {
    const page = await open(), vm = page.vm as unknown as Vm;
    expect(vm.fresh.cutoffAt).toBe("2026-08-22T18:00");
    await vm.save(false);
    expect(m.save.mock.calls[0]![0].fresh.cutoffAt).toBe(AT);
    vm.fresh.cutoffAt = "2026-08-23T18:00";
    await vm.save(false);
    expect(m.save.mock.calls[1]![0].fresh.cutoffAt).toBe(Date.UTC(2026, 7, 23, 14, 0));
    page.unmount();
  });
});
