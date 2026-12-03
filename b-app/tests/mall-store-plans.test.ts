// @vitest-environment happy-dom
import { expect, it, vi } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { reactive } from "vue";
import { uniMock } from "./component-setup";

const api = vi.hoisted(() => ({ mMallStorefront: vi.fn(), mMallPlans: vi.fn(), mMallSubscriptionVersion: vi.fn() }));
const merchant = reactive({ storeNo: "A", can: () => true });
let show: () => void;
vi.mock("@/api", () => ({ api }));
vi.mock("@/stores/merchant", () => ({ useMerchantStore: () => merchant }));
vi.mock("@dcloudio/uni-app", () => ({ onShow: (cb: () => void) => { show = cb; }, onHide: vi.fn() }));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (key: string, params?: object) => key + JSON.stringify(params ?? {}) }) }));
import Store from "@/pages/biz-mall/index.vue";

it("shows the store's plan and buys the matched industry offer; late reads cannot change the selected store", async () => {
  const price = {currency:"TWD", minor:"19900"};
  api.mMallStorefront.mockImplementation(async (storeNo: string) => ({store:{storeNo}, canProcure:true, businessTypeCode:"RETAIL", currency:"TWD",
    products:[{product:{kind:"PLAN",name:"PRO"}, skus:[{sku:{skuNo:"pro",skuVersionNo:"v1",price,components:[{kind:"PLAN",planVersionNo:"p1"}]},
      offlineReadiness:{available:true,paymentOptions:[{channel:"OFFLINE",payMethod:"SALES_COLLECTION",currency:"TWD"},{channel:"OFFLINE",payMethod:"BANK_TRANSFER",currency:"CNY"}]}}]}]}));
  let finish!: (v: unknown) => void;
  api.mMallPlans.mockReturnValueOnce(new Promise(r => {finish = r;}));
  api.mMallPlans.mockResolvedValue({businessTypeCode:"RETAIL",plans:[{planVersionNo:"p1",displayName:"Retail Pro",entitlementCodes:["POS"],priceOptions:[
    {skuNo:"pro",skuVersionNo:"v1",periodDays:30,price,title:"Monthly"}],purchaseAvailable:true}]});
  api.mMallSubscriptionVersion.mockImplementation(async (storeNo: string) => ({storeNo,currentPlan:{displayName:"Current " + storeNo}}));
  const page = mount(Store, {global:{stubs:{"sh-scaffold":{template:"<div><slot/></div>"}}}});
  show();
  await flushPromises();
  merchant.storeNo="B";
  await flushPromises();
  expect(api.mMallPlans).toHaveBeenCalledWith("B","RETAIL");
  expect(page.text()).toContain("Current B");
  expect(page.text()).toContain("Retail Pro");
  expect(page.text()).toContain("POS");
  const option = page.get(".plan-purchase");
  await option.trigger("tap");
  expect(uniMock.navigateTo).toHaveBeenCalledWith({url:expect.stringContaining("sku=v1")});
  expect(uniMock.navigateTo).toHaveBeenCalledWith({url:expect.stringContaining("store=B")});
  expect(uniMock.navigateTo).toHaveBeenCalledWith({url:expect.stringContaining("methods=SALES_COLLECTION&")});
  finish({businessTypeCode:"RETAIL", plans:[{displayName:"Late A",priceOptions:[],entitlementCodes:[]}]});
  await flushPromises();
  expect(page.text()).not.toContain("Late A");
  page.unmount();
});
