// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
const s=vi.hoisted(()=>({apply:vi.fn(),routes:vi.fn(),context:vi.fn()}));
vi.mock("@/lib/api",()=>({api:{smsRoutes:s.routes,onBehalfContext:s.context,listAdmissions:async()=>({records:[],total:0}),
  onBehalfStoreIndustries:async()=>[
 {industryCode:"RETAIL_TEST",subIndustryCode:null,businessTypeCode:"RETAIL",nameZh:"Retail",sort:1,enabled:true},
 {industryCode:"RETAIL_TEST",subIndustryCode:"SHOP",businessTypeCode:"RETAIL",nameZh:"Shop",sort:1,enabled:true},
 {industryCode:"FOOD_TEST",subIndustryCode:null,businessTypeCode:"FOOD",nameZh:"Food",sort:2,enabled:true},
 {industryCode:"FOOD_TEST",subIndustryCode:"CAFE",businessTypeCode:"FOOD",nameZh:"Cafe",sort:1,enabled:true}],
 listIndustries:async()=>[],applyOnBehalf:s.apply}}));
vi.mock("@/lib/notify",()=>({notify:{success:vi.fn(),error:vi.fn()}}));
vi.mock("@/lib/i18n",()=>({useT:()=>(x:string)=>x,useI18n:()=>({locale:"zh",t:(x:string)=>x})}));
import { OnBehalfTab } from "@/app/merchants/on-behalf-tab";
import { MERCHANTS_COPY } from "@/app/merchants/copy";
import { SmsRouteCard } from "@/app/system/sms-route-card";
import { SYSTEM_COPY } from "@/app/system/copy";
let host:HTMLDivElement,root:Root,q:QueryClient;
beforeEach(()=>{(globalThis as typeof globalThis&{IS_REACT_ACT_ENVIRONMENT:boolean}).IS_REACT_ACT_ENVIRONMENT=true;vi.clearAllMocks();s.context.mockResolvedValue({market:"TW",recordOnly:true,marketEnabled:true});s.routes.mockResolvedValue([{prefix:"+86",channel:"ali",ready:false},{prefix:"+886",channel:"mitake",ready:true}]);s.apply.mockResolvedValue({applyNo:"TEST-APPLY",ownerUserNo:"OWNER"});host=document.createElement("div");document.body.append(host);root=createRoot(host);q=new QueryClient({defaultOptions:{queries:{retry:false},mutations:{retry:false}}});});
afterEach(async()=>{await act(async()=>root.unmount());q.clear();host.remove();});
async function settle(){await act(async()=>{await new Promise(r=>setTimeout(r,30));});}
async function mount(child:ReturnType<typeof h>){await act(async()=>root.render(h(QueryClientProvider,{client:q},child)));await settle();}
async function input(id:string,value:string){await act(async()=>{const e=document.querySelector(id) as HTMLInputElement;Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,"value")!.set!.call(e,value);e.dispatchEvent(new Event("input",{bubbles:true}));});}
function submit(){return [...document.querySelectorAll("button")].find(b=>b.textContent===MERCHANTS_COPY.zh.obSubmit)!;}
async function select(id:string,value:string){await act(async()=>{const e=document.querySelector(id) as HTMLSelectElement;e.value=value;e.dispatchEvent(new Event("change",{bubbles:true}));});}
async function openApplication(){await mount(h(OnBehalfTab,{c:MERCHANTS_COPY.zh,canSubmit:true}));await act(async()=>[...host.querySelectorAll("button")].find(b=>b.textContent===MERCHANTS_COPY.zh.obNew)!.click());await settle();}
async function required(){await input("#ob-name","Test merchant");await input("#ob-license","/test-only/license.png");await input("#ob-store-name","Test store");await input("#ob-store-address","Taipei test address");await select("#ob-store-industry","RETAIL_TEST");await select("#ob-store-sub-industry","SHOP");}
it("Taiwan accepts raw contact text and submits email ownership using the configured region",async()=>{
 await openApplication();await required();await input("#ob-owner-email","owner@example.test");await input("#ob-phone","09 1234 5678 / 分机");
 expect(submit().disabled).toBe(false);expect(document.querySelector("[role=dialog]")?.textContent).not.toContain(MERCHANTS_COPY.zh.soPhoneBad);
 await act(async()=>submit().click());await settle();expect(s.apply).toHaveBeenCalledWith(expect.objectContaining({ownerEmail:"owner@example.test",phone:"09 1234 5678 / 分机",storeProfile:{name:"Test store",address:"Taipei test address",industryCode:"RETAIL_TEST",subIndustryCode:"SHOP",businessTypeCode:"RETAIL"}}));expect(s.apply.mock.calls[0]![0]).not.toHaveProperty("market");
});
it("Taiwan may leave its contact phone empty but must identify a registered email owner",async()=>{
 await openApplication();await required();expect(submit().disabled).toBe(true);await input("#ob-owner-email","owner@example.test");expect(submit().disabled).toBe(false);
});
it("a mainland deployment retains mobile validation and phone ownership",async()=>{
 s.context.mockResolvedValue({market:"CN",recordOnly:false,marketEnabled:true});await openApplication();await required();
 await input("#ob-phone","+886900001111");expect(submit().disabled).toBe(true);await input("#ob-phone"," 13800138000 ");expect(submit().disabled).toBe(false);await act(async()=>submit().click());await settle();expect(s.apply).toHaveBeenCalledWith(expect.objectContaining({ownerEmail:undefined,phone:"13800138000"}));
});
it("system settings show the SMS routing table read-only, with unready channels marked",async()=>{
 await mount(h(SmsRouteCard,{c:SYSTEM_COPY.zh}));const text=host.textContent??"";expect(text).toContain("+886");expect(text).toContain("mitake");expect(text).toContain(SYSTEM_COPY.zh.smsRouteReadyNo);expect(host.querySelector("input,select,[role=checkbox]")).toBeNull();expect([...host.querySelectorAll("button")].find(b=>b.textContent==="common.save")).toBeUndefined();
});

it("a mainland deployment uses its server context without offering a client market override",async()=>{
 s.context.mockResolvedValue({market:"CN",recordOnly:false,marketEnabled:true});await openApplication();expect(document.querySelector("#ob-market")).toBeNull();expect(document.querySelector("#ob-owner-email")).toBeNull();expect(document.querySelector("[role=dialog]")?.textContent).toContain("CN");await required();await input("#ob-phone","13800138000");expect(submit().disabled).toBe(false);expect(s.context).toHaveBeenCalledTimes(1);expect(s.routes).not.toHaveBeenCalled();
});
it("store details are required and changing industry discards the former subindustry and business type",async()=>{
 await openApplication();await input("#ob-name","Entity");await input("#ob-license","/test-license.png");await input("#ob-owner-email","owner@example.test");expect(submit().disabled).toBe(true);
 await required();expect(submit().disabled).toBe(false);await select("#ob-store-industry","FOOD_TEST");expect(submit().disabled).toBe(true);expect((document.querySelector("#ob-store-sub-industry") as HTMLSelectElement).value).toBe("");
 await select("#ob-store-sub-industry","CAFE");await act(async()=>submit().click());await settle();expect(s.apply).toHaveBeenCalledWith(expect.objectContaining({storeProfile:expect.objectContaining({industryCode:"FOOD_TEST",subIndustryCode:"CAFE",businessTypeCode:"FOOD"})}));
});
