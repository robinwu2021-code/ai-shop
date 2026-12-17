// @vitest-environment happy-dom
import { flushPromises, mount } from "@vue/test-utils";
import { expect, it, vi } from "vitest";
import "./component-setup";
const api = vi.hoisted(() => ({ mMallRights:vi.fn(), mMallFeatures:vi.fn(), mMallSubscriptionVersion:vi.fn() }));
vi.mock("@/api", () => ({api}));
vi.mock("vue-i18n", () => ({useI18n: () => ({t:(k:string,p?:object)=>k + JSON.stringify(p ?? {})})}));
import Rights from "@/pages/biz-mall-order/MallOrderRights.vue";

it("renders only intervals owned by the paid source, and reads features with the store identity", async () => {
  api.mMallRights.mockResolvedValue({storeNo:"s", items:[{entitlementCode:"POS",slices:[
    {sourceNo:"another",startsAt:1,endsAt:Date.UTC(2035,1)}, {sourceNo:"this",startsAt:1,endsAt:Date.UTC(2030,1)}]}]});
  api.mMallFeatures.mockResolvedValue({storeNo:"s",features:[
    {entitlementCode:"POS",featureCode:"CHECKOUT",canUse:true},{entitlementCode:"POS",featureCode:"ISSUE_REFUND",canUse:false}
  ]});
  api.mMallSubscriptionVersion.mockResolvedValue({storeNo:"s",currentPlan:{displayName:"Pro"}});
  const page=mount(Rights, { props:{storeNo:"s",sources:[{orderComponentNo:"component",periodNo:"this",entitlementCodes:["POS"],lifecycle:"NORMAL"}]}});
  await flushPromises();
  expect(page.text()).toContain("2030");
  expect(page.text()).not.toContain("2035");
  expect(page.text()).toContain("CHECKOUT");
  expect(page.text()).not.toContain("ISSUE_REFUND");
  expect(api.mMallRights).toHaveBeenCalledWith("s");
  expect(page.text()).toContain("Pro");
});
