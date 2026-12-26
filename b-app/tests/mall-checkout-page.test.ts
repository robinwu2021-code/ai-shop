// @vitest-environment happy-dom
import { expect, it, vi } from "vitest";
import { reactive } from "vue";
import { flushPromises, mount } from "@vue/test-utils";
import "./component-setup";

const api = vi.hoisted(() => ({ mMallOfflineQuote: vi.fn(), mMallPlaceOrder: vi.fn(),
  mMallStorefront: vi.fn(), mMallSubscriptionVersion: vi.fn(), mMallOfflineUpgradeQuote: vi.fn(),
  mManagementContext: async () => ({ actorKey: "U1", spaces: [] }) }));
const merchant = reactive({ storeNo: "", profile: { merchantNo: "M1" }, ensureProfile: async () => {}, can: () => true });
let load: (query: Record<string, string>) => void;
vi.mock("@/api", () => ({ api }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => merchant }));
vi.mock("@dcloudio/uni-app", () => ({ onLoad: (callback: typeof load) => { load = callback; } }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (key: string) => key, te: () => true }) }));
import Checkout from "@/pages/biz-mall-checkout/index.vue";

it("等待门店恢复再按链接报价，切店后迟到的报价不能用于下单", async () => {
  let finish!: (result: { quoteNo: string }) => void;
  api.mMallOfflineQuote.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
  const page = mount(Checkout, { global: { stubs: { "sh-scaffold": { template: "<div><slot/></div>" } } } });
  load({ store: "A", sku: "V1", currency: "CNY", quantity: "2" });
  await flushPromises();
  expect(api.mMallOfflineQuote).not.toHaveBeenCalled();
  merchant.storeNo = "A";
  await flushPromises();
  expect(api.mMallOfflineQuote).toHaveBeenCalledExactlyOnceWith("A", {
    lines: [{ skuVersionNo: "V1", quantity: 2 }], currency: "CNY", collectionMethod: "BANK_TRANSFER",
  });
  merchant.storeNo = "B";
  await flushPromises();
  finish({ quoteNo: "old" });
  await flushPromises();
  expect(page.find(".sh-btn").exists()).toBe(false);
  expect(api.mMallOfflineQuote).toHaveBeenCalledTimes(1);
  api.mMallOfflineQuote.mockResolvedValueOnce({ quoteNo: "fresh" });
  merchant.storeNo = "A";
  await flushPromises();
  const submit = page.get(".sh-btn");
  merchant.storeNo = "B";
  await submit.trigger("tap");
  expect(api.mMallPlaceOrder).not.toHaveBeenCalled();
  page.unmount();
});

it("普通报价要求升档时，按本店权益版本和原 SKU 请求升级报价，等待门店确认", async () => {
  vi.clearAllMocks();
  merchant.storeNo = "A";
  api.mMallOfflineQuote.mockRejectedValueOnce(new Error("UPGRADE_REQUIRED"));
  api.mMallStorefront.mockResolvedValueOnce({ store: { storeNo: "A" }, products: [{ skus: [
    { sku: { skuVersionNo: "V1", components: [{ kind: "PLAN", planVersionNo: "old" }] } },
    { sku: { skuVersionNo: "V2", components: [{ kind: "PLAN", planVersionNo: "chain" }] } },
  ] }] });
  api.mMallSubscriptionVersion.mockResolvedValueOnce({ storeNo: "A", entitlementVersion: 5 });
  api.mMallOfflineUpgradeQuote.mockResolvedValueOnce({ quoteNo: "upgrade" });
  const page = mount(Checkout, { global: { stubs: { "sh-scaffold": { template: "<div><slot/></div>" } } } });
  load({ store: "A", sku: "V2", currency: "CNY", quantity: "1", methods:"SALES_COLLECTION" });
  await flushPromises();
  expect(api.mMallOfflineUpgradeQuote).toHaveBeenCalledExactlyOnceWith("A", {
    targetSkuVersionNo: "V2", targetPlanVersionNo: "chain", expectedEntitlementVersion: 5,
    currency: "CNY", collectionMethod: "SALES_COLLECTION", operationNo: expect.any(String),
  });
  expect(page.text()).toContain("bizMall.checkout.upgradeHint");
  expect(api.mMallPlaceOrder).not.toHaveBeenCalled();
  page.unmount();
});

it("按可用方式向服务端报价，并在切换收款方式后作废上一份报价", async () => {
  vi.clearAllMocks();
  merchant.storeNo = "S";
  api.mMallOfflineQuote.mockResolvedValue({quoteNo:"q"});
  const page = mount(Checkout, {global:{stubs:{"sh-scaffold":{template:"<div><slot/></div>"}}}});
  load({store:"S", sku:"SV", currency:"CNY", methods:"SALES_COLLECTION,BANK_TRANSFER"});
  await flushPromises();
  expect(api.mMallOfflineQuote).toHaveBeenLastCalledWith("S", expect.objectContaining({collectionMethod:"SALES_COLLECTION"}));
  await page.get('[data-method="BANK_TRANSFER"]').trigger("tap");
  await flushPromises();
  expect(api.mMallOfflineQuote).toHaveBeenLastCalledWith("S", expect.objectContaining({collectionMethod:"BANK_TRANSFER"}));
  expect(api.mMallPlaceOrder).not.toHaveBeenCalled();
  page.unmount();
});
