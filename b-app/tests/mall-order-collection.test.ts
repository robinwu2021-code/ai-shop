// @vitest-environment happy-dom
import { expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import "./component-setup";

const api = vi.hoisted(() => ({mMallOrder: vi.fn(), mMallClaims: vi.fn(), mMallInstructions: vi.fn(), mManagementContext: async () => ({actorKey:"U1"})}));
let load: (q: Record<string,string>) => void;
let show: () => void;
vi.mock("@/api", () => ({api}));
vi.mock("@/stores/merchant", () => ({useMerchantStore: () => ({storeNo:"TEST",can:() => true,ensureProfile:async () => {},ensureStoreTimeZone:async () => {}})}));
vi.mock("@dcloudio/uni-app", () => ({
  onLoad: (cb: typeof load) => { load = cb; }, onShow: (cb: typeof show) => { show = cb; }, onHide: vi.fn(),
}));
vi.mock("vue-i18n", () => ({useI18n: () => ({t: (key: string) => key, te: () => true})}));
import Order from "@/pages/biz-mall-order/index.vue";

it("业务员收款显示订单指引并等待核款；银行订单仍可提交付款申报", async () => {
  api.mMallOrder.mockResolvedValue({summary:{order:{status:"AWAITING_PAYMENT"}, paymentStatus:"UNPAID"},lines:[]});
  api.mMallClaims.mockResolvedValue([]);
  for (const method of ["SALES_COLLECTION", "BANK_TRANSFER"]) {
    api.mMallInstructions.mockResolvedValue({collectionMethod:method, payable:{currency:"CNY",minor:"100"},
      instructions:{contactInstructions:"UAT sales desk",bankCode:"123",bankAccount:"bank-abc"}});
    const page=mount(Order,{global:{stubs:{"sh-scaffold":{template:"<div><slot/></div>"}}}});
    load({orderNo:"o"}); show(); await flushPromises();
    if (method === "SALES_COLLECTION") {
      expect(page.text()).toContain("UAT sales desk");
      expect(page.text()).toContain("bizMall.collection.wait");
      expect(page.text()).not.toContain("bank-abc");
      expect(page.text()).not.toContain("bizMall.claim.title");
    } else {
      expect(page.text()).toContain("bank-abc");
      expect(page.text()).toContain("bizMall.claim.title");
    }
    page.unmount();
  }
});
