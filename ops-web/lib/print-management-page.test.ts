// @vitest-environment happy-dom
import { afterEach,beforeEach,expect,it,vi } from "vitest";
import { act,createElement as h } from "react";
import { createRoot,type Root } from "react-dom/client";
import { QueryClient,QueryClientProvider } from "@tanstack/react-query";
const m=vi.hoisted(()=>({health:vi.fn(),alerts:vi.fn(),reconcile:vi.fn(),read:true,resolve:true,closed:false}));
vi.mock("@/lib/api",()=>({IS_MOCK:false,api:{printHealth:m.health,printAlerts:m.alerts,reconcilePrint:m.reconcile}}));
vi.mock("@/lib/use-can",()=>({useCan:()=> (p:string)=>p.endsWith(":read")?m.read:m.resolve}));
vi.mock("@/lib/stores/server-menu",()=>({useServerMenu:()=>m.closed,isPointUnimplemented:()=>m.closed}));
import PrintingPage from "@/app/printing/page";
let host:HTMLDivElement,root:Root,q:QueryClient;
const settle=()=>act(async()=>{await new Promise(r=>setTimeout(r,25));});
const field=(name:string)=>host.querySelector(`[name="${name}"]`) as HTMLInputElement;
async function input(name:string,value:string){await act(async()=>{const el=field(name);Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,"value")!.set!.call(el,value);el.dispatchEvent(new Event("input",{bubbles:true}));});}
async function form(index:number){await act(async()=>{host.querySelectorAll("form")[index].dispatchEvent(new Event("submit",{bubbles:true,cancelable:true}));});await settle();}
async function mount(){await act(async()=>root.render(h(QueryClientProvider,{client:q},h(PrintingPage))));await settle();}
async function target(store="S"){await input("entityNo","E");await input("storeNo",store);await form(0);}
async function chooseSource(source:string){await act(async()=>{const select=host.querySelector('[name="sourceKind"]') as HTMLSelectElement;select.value=source;select.dispatchEvent(new Event("change",{bubbles:true}));});}
async function prepare(){await chooseSource("SUB_ORDER");await input("from","2026-01-01T00:00");await input("to","2026-01-02T00:00");await input("reason","investigate");}
const op=(status="UNKNOWN")=>({operationNo:"OP1",type:"OPS_PRINT_RECONCILE",status,targetType:"STORE",targetNo:"S",result:null,error:null,createdAt:"2026-01-01T00:00:00Z",finishedAt:null});
beforeEach(()=>{
 (globalThis as typeof globalThis & {IS_REACT_ACT_ENVIRONMENT:boolean}).IS_REACT_ACT_ENVIRONMENT=true;
 vi.clearAllMocks();m.read=true;m.resolve=true;m.closed=false;
 m.health.mockResolvedValue({stores:[{activePrinters:1,pendingJobs:2,unknownJobs:3,blockedRequests:4,asOf:"2026-01-01T00:00:00Z"}],asOf:"2026-01-01T00:00:00Z"});
 m.alerts.mockResolvedValue([]);m.reconcile.mockResolvedValue(op());
 host=document.createElement("div");document.body.append(host);root=createRoot(host);q=new QueryClient({defaultOptions:{queries:{retry:false}}});
});
afterEach(async()=>{await act(async()=>root.unmount());q.clear();host.remove();});
it("does not fetch without read permission or when deployment gate is closed",async()=>{
 m.read=false;await mount();expect(host.textContent).toContain("没有打印查看权限");expect(m.health).not.toHaveBeenCalled();
 m.read=true;m.closed=true;await mount();expect(host.textContent).toContain("此部署未启用");expect(host.querySelector("form")).toBeNull();
});
it("read-only users can inspect but cannot submit",async()=>{m.resolve=false;await mount();await target();expect(m.health).toHaveBeenCalledWith({tenantNo:"MAIN",entityNo:"E",storeNo:"S"});expect(host.textContent).toContain("仅有查看权限");expect(field("sourceKind")).toBeNull();});
it("validates target and range without sending mutation",async()=>{await mount();await input("entityNo"," ");await form(0);expect(m.health).not.toHaveBeenCalled();await target();await form(2);expect(m.reconcile).not.toHaveBeenCalled();expect(host.querySelector('[role="alert"]')).not.toBeNull();});
it("filters alerts by severity and shows derived alert rows",async()=>{m.alerts.mockResolvedValue([{alertKey:"JOB_UNKNOWN:J1",alertType:"JOB_UNKNOWN",severity:"CRITICAL",targetType:"JOB",targetNo:"J1",storeNo:"S",since:"2026-01-01T00:00:00Z",revision:3,acknowledgeable:true}]);await mount();await target();expect(m.alerts.mock.lastCall?.[0]).toEqual({tenantNo:"MAIN",entityNo:"E",storeNo:"S"});expect(host.textContent).toContain("JOB_UNKNOWN");await act(async()=>{const el=host.querySelector('[name="severity"]') as HTMLSelectElement;el.value="CRITICAL";el.dispatchEvent(new Event("change",{bubbles:true}));});await form(1);expect(m.alerts.mock.lastCall?.[0]).toMatchObject({severity:"CRITICAL",tenantNo:"MAIN",entityNo:"E",storeNo:"S"});});
it("drops late health results and operation intent immediately on target edits",async()=>{
 let done!:(v:unknown)=>void;m.health.mockImplementationOnce(()=>new Promise(r=>{done=r;}));await mount();await target();await input("storeNo","OTHER");await act(async()=>done({stores:[{activePrinters:777}],asOf:"OLD-TARGET"}));await settle();expect(host.textContent).not.toContain("OLD-TARGET");expect(field("reason")).toBeNull();await form(0);expect(m.health.mock.lastCall?.[0].storeNo).toBe("OTHER");
});
it("defaults to dry run and keeps UNKNOWN distinct from completed output",async()=>{await mount();await target();await prepare();await form(2);expect(m.reconcile.mock.lastCall?.[0]).toMatchObject({dryRun:true,reason:"investigate",tenantNo:"MAIN",entityNo:"E",storeNo:"S"});expect(m.reconcile.mock.lastCall?.[1]).toBeTruthy();expect(host.textContent).toContain("结果未知，需人工核查");});
it("requires explicit confirmation for actual execution",async()=>{await mount();await target();await prepare();await act(async()=>field("dryRun").click());await form(2);expect(m.reconcile).not.toHaveBeenCalled();await act(async()=>field("confirm").click());await form(2);expect(m.reconcile.mock.lastCall?.[0].dryRun).toBe(false);});
it("locks duplicate submissions and retains exact failed intent key for error recovery",async()=>{
 let fail!:(e:Error)=>void;m.reconcile.mockImplementationOnce(()=>new Promise((_,r)=>{fail=r;}));await mount();await target();await prepare();await form(2);await form(2);expect(m.reconcile).toHaveBeenCalledTimes(1);const key=m.reconcile.mock.calls[0][1];await act(async()=>fail(Error("network")));await settle();expect(host.textContent).toContain("network");await form(2);expect(m.reconcile.mock.lastCall?.[1]).toBe(key);
 await input("reason","new intent");await form(2);expect(m.reconcile.mock.lastCall?.[1]).not.toBe(key);
});
it("recovers health errors without presenting an empty success snapshot",async()=>{m.health.mockRejectedValueOnce(Error("unavailable"));await mount();await target();expect(host.textContent).toContain("unavailable");await act(async()=>{[...host.querySelectorAll("button")].find(b=>b.textContent==="重试")!.click();});await settle();expect(host.textContent).not.toContain("unavailable");expect(host.textContent).toContain("活动打印机");});
it("shows accepted operations as unfinished",async()=>{m.reconcile.mockResolvedValue(op("PENDING"));await mount();await target();await prepare();await form(2);expect(host.textContent).toContain("已受理，等待结果");expect(host.querySelector('[data-operation="OP1"]')).not.toBeNull();});
it("discards a reconciliation response arriving after target switch",async()=>{let done!:(v:unknown)=>void;m.reconcile.mockImplementationOnce(()=>new Promise(r=>{done=r;}));await mount();await target();await prepare();await form(2);await input("storeNo","OTHER");await form(0);await act(async()=>done({...op(),operationNo:"OLD-OP"}));await settle();expect(host.textContent).not.toContain("OLD-OP");expect(field("reason").value).toBe("");expect(field("dryRun").checked).toBe(true);});

it("offers business labels with authoritative source values and keeps cashier unavailable",async()=>{
 await mount();await target();await prepare();
 const select=host.querySelector('[name="sourceKind"]') as HTMLSelectElement;
 expect([...select.options].map(o=>[o.value,o.textContent])).toEqual([["SUB_ORDER","订单支付"],["REFUND","退款结果"],["RECHARGE","储值充值"]]);
 for(const sourceKind of ["SUB_ORDER","REFUND","RECHARGE"]){await chooseSource(sourceKind);await form(2);expect(m.reconcile.mock.lastCall?.[0].sourceKind).toBe(sourceKind);}
 expect(host.textContent).not.toContain("CASHIER");
});
it("matches tenant and entity/store input limits to backend identities",async()=>{
 await mount();expect(field("tenantNo").maxLength).toBe(32);expect(field("entityNo").maxLength).toBe(64);expect(field("storeNo").maxLength).toBe(64);
});

it("explicitly refreshes alerts when the filter is unchanged",async()=>{
 await mount();await target();
 expect(m.alerts).toHaveBeenCalledTimes(1);
 await form(1);
 expect(m.alerts).toHaveBeenCalledTimes(2);
 expect(m.alerts.mock.lastCall?.[0]).toEqual({tenantNo:"MAIN",entityNo:"E",storeNo:"S"});
});
