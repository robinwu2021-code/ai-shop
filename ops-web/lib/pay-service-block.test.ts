// @vitest-environment happy-dom
import {afterEach,beforeEach,describe,expect,it,vi} from "vitest";
import {act,createElement as h} from "react";
import {createRoot,type Root} from "react-dom/client";
import {QueryClient,QueryClientProvider} from "@tanstack/react-query";
const calls=vi.hoisted(()=>({apply:vi.fn(),status:vi.fn(),success:vi.fn(),allowed:true}));
vi.mock("@/lib/api",()=>({api:{applyPayService:calls.apply,payServiceStatus:calls.status}}));
vi.mock("@/lib/use-can",()=>({useCan:()=>(code:string)=>calls.allowed&&code==="merchant:merchant:pay-apply"}));
vi.mock("@/lib/notify",()=>({notify:{success:calls.success,error:vi.fn()}}));
vi.mock("@/lib/i18n",()=>({useT:()=>(v:string)=>v,useI18n:()=>({locale:"zh",t:(v:string)=>v})}));
import {PayServiceBlock,PAY_APPLY_PERM} from "@/app/merchants/pay-service-block";
import {MERCHANTS_COPY} from "@/app/merchants/copy";
let host:HTMLDivElement,root:Root,q:QueryClient;
const approved={status:"APPROVED",merchantRef:"PM-test",linkStatus:"VERIFIED",profileStatus:"APPROVED",reviewReason:null,merchantOpsUrl:"https://pay.example/merchants?keyword=PM-test",onboardingOpsUrl:"https://pay.example/merchants/onboarding-review"};
beforeEach(()=>{
 (globalThis as typeof globalThis&{IS_REACT_ACT_ENVIRONMENT:boolean}).IS_REACT_ACT_ENVIRONMENT=true;
 vi.resetAllMocks();calls.allowed=true;calls.status.mockResolvedValue(approved);calls.apply.mockResolvedValue({merchantRef:"PM-test",status:"ACCEPTED",storeLinks:[],applicationRef:null});
 host=document.createElement("div");document.body.append(host);root=createRoot(host);q=new QueryClient({defaultOptions:{queries:{retry:false},mutations:{retry:false}}});
});
afterEach(async()=>{await act(async()=>root.unmount());q.clear();host.remove();});
async function settle(){await act(async()=>{await new Promise(r=>setTimeout(r,30));});}
async function mount(entity="M1"){await act(async()=>root.render(h(QueryClientProvider,{client:q},h(PayServiceBlock,{merchantNo:entity,merchantName:`Entity ${entity}`,c:MERCHANTS_COPY.zh}))));await settle();}
describe("支付服务块只读（台湾 P0 O1）",()=>{
 it("retains the existing permission and offers no apply action",async()=>{
  expect(PAY_APPLY_PERM).toBe("merchant:merchant:pay-apply");
  await mount();expect(host.textContent).not.toContain(MERCHANTS_COPY.zh.payServiceApply);expect(host.textContent).toContain(MERCHANTS_COPY.zh.payServiceReadOnly);
  expect(host.querySelector("input")).toBeNull();expect(calls.apply).not.toHaveBeenCalled();
 });
 it("reads actual profile approval and links into the payment center (no jump to the near-pay console)",async()=>{
  await mount();expect(calls.status).toHaveBeenCalledWith("M1");expect(host.textContent).toContain("APPROVED");
  const links=[...host.querySelectorAll("a")].map(a=>a.getAttribute("href"));
  expect(links).toEqual(["/payment-center?tab=merchants&action=view&id=PM-test","/payment-center?tab=onboardings"]);
  expect(links.some(h=>h?.includes("pay.example"))).toBe(false);
 });
 it("makes no payment read or submission without permission",async()=>{
  calls.allowed=false;await mount();expect(host.textContent).toBe("");expect(calls.status).not.toHaveBeenCalled();expect(calls.apply).not.toHaveBeenCalled();
 });
 it("keeps query failures visible without inventing an unsubmitted or approved state",async()=>{
  calls.status.mockRejectedValue(new Error("unavailable"));await mount();expect(host.querySelector('[role="alert"]')?.textContent).toBe(MERCHANTS_COPY.zh.payServiceLoadFailed);expect(host.textContent).not.toContain("APPROVED");expect(host.querySelector("a")).toBeNull();
 });
});
