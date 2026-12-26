"use client";

import { minorToMajor } from "@ai-shop/core/money";
import {useState} from "react";
import {useQuery,useQueryClient} from "@tanstack/react-query";
import {useFinancialLock} from "@/components/offline/financial-lock";
import {api} from "@/lib/api";
import {REJECTED_OR_BLOCKED_CODES,rejectedWith} from "@ai-shop/core/pending-command";
import {useAuth} from "@/lib/auth";
import {usePendingCommand} from "@/lib/pending-command";
import {useCan} from "@/lib/use-can";
import {useCopy} from "@/lib/use-copy";
import {parseMajor} from "@/lib/commerce-money";
import type {EntityPlanPurchase,EntityPlanConfirm} from "@/lib/entity-plan-purchase-types";
import {Button} from "@/components/ui/button";
import {useConfirm} from "@/components/ui/confirm-dialog";
import {DataTable,type Column} from "@/components/ui/data-table";
import {Drawer} from "@/components/ui/drawer";
import {FormDialog} from "@/components/ui/form-dialog";
import {Input} from "@/components/ui/input";
import {Label} from "@/components/ui/label";
import {CashRefundsSection} from "@/components/offline/cash-refunds";
import {ReceiptDocumentationSection} from "../mall/order-drawer";
import {MALL_COPY} from "../mall/copy";
import {PlanRefundReviewPanel} from "./plan-refund-review";
import {EntityAssistedPurchase} from "./plan-assisted-purchase";
import {ASSISTED_PURCHASE_COPY,PLAN_PURCHASES_COPY} from "./plan-purchases-copy";

const amountOf = (o: EntityPlanPurchase) => `${o.offer.price.currency} ${minorToMajor(o.offer.price.minor)}`;

/**
 * 一家主体的线下购买：先列单，点开一单在**同一个抽屉里**换成这一单的核款（抽屉不叠抽屉）。
 * `locked` = 有结果未定、而编号只在内存里的资金命令：此时不能退回列表，退回会卸载这一单、丢掉唯一的动作号。
 */
export function EntityPurchasesDrawer({entityNo,entityName,locked,onClose}:{entityNo:string;entityName:string;locked:boolean;onClose:()=>void}) {
 const c=useCopy(PLAN_PURCHASES_COPY);
 const [orderNo,select]=useState<string|null>(null);
 const q=useQuery({queryKey:["entity-plan-purchases",entityNo],queryFn:()=>api.entityPlanPurchases(entityNo)});
 const selected=q.data?.find(o=>o.orderNo===orderNo);
 const columns:Column<EntityPlanPurchase>[]=[
  {header:c.order,cell:o=><code>{o.orderNo}</code>},{header:c.name,cell:o=>o.offer.name},
  {header:c.price,numeric:true,cell:amountOf},{header:c.status,cell:o=>c[o.status as keyof typeof c]??o.status},
  {header:c.actions,cell:o=><Button size="sm" variant="ghost" onClick={()=>select(o.orderNo)}>{c.open}</Button>},
 ];
 return <Drawer open onOpenChange={o=>!o&&onClose()} title={c.title} desc={`${entityName} · ${selected?.orderNo??entityNo}`} width="w-[720px]"
  footer={selected?<Button variant="outline" disabled={locked} onClick={()=>select(null)}>{c.back}</Button>:<Button variant="outline" loading={q.isFetching} onClick={()=>q.refetch()}>{c.refresh}</Button>}>
  <p className="mb-3 txt-caption text-muted-foreground">{c.hint}</p>
  {selected?<EntityPlanPurchaseDetail key={`${entityNo}:${selected.orderNo}`} order={selected} onChanged={()=>q.refetch()}/>
   :<DataTable columns={columns} rows={q.data} loading={q.isLoading} error={q.error} onRetry={()=>q.refetch()} rowKey={o=>o.orderNo} empty={c.empty}/>}
 </Drawer>;
}

/** 运营代商家下单：只创建待付款订单。结果未定时由 EntityAssistedPurchase 登记资金锁，挡住关闭；建成后转到购买记录看那一单 */
export function EntityAssistedPurchaseDrawer({entityNo,entityName,onClose,onDone}:{entityNo:string;entityName:string;onClose:()=>void;onDone:()=>void}) {
 const c=useCopy(PLAN_PURCHASES_COPY),a=useCopy(ASSISTED_PURCHASE_COPY),qc=useQueryClient();
 const offers=useQuery({queryKey:["entity-plan-offers",entityNo],queryFn:()=>api.entityPlanOffers(entityNo)});
 return <Drawer open onOpenChange={o=>!o&&onClose()} title={a.title} desc={`${entityName} · ${entityNo}`}>
  {offers.error&&<p role="alert">{c.error} <Button size="sm" variant="outline" onClick={()=>offers.refetch()}>{c.refresh}</Button></p>}
  <EntityAssistedPurchase entityNo={entityNo} offers={offers.data??[]} onChanged={()=>{void qc.invalidateQueries({queryKey:["entity-plan-purchases",entityNo]});onDone();}}/>
 </Drawer>;
}

type DetailProps={order:EntityPlanPurchase;onChanged:()=>unknown};
/** 核款命令按租户、操作员、订单存在浏览器里；换人或换单就换一份 */
export function EntityPlanPurchaseDetail(props:DetailProps) {
 const username=useAuth(s=>s.username),tenant=useAuth(s=>s.tenantNo);
 const storageKey=["plan-confirm",tenant,username,props.order.entityNo,props.order.orderNo].map(encodeURIComponent).join(":");
 return <PurchaseDetail key={storageKey} {...props} storageKey={storageKey}/>;
}
function PurchaseDetail({order:o,onChanged,storageKey}:DetailProps&{storageKey:string}) {
 const c=useCopy(PLAN_PURCHASES_COPY),mallCopy=useCopy(MALL_COPY),allow=useCan();
 const [busy,b]=useState(false),[error,e]=useState(""),[evidence,k]=useState("");
 const [f,set]=useState({amount:"",at:"",reference:"",reason:""});
 const [attempt,command]=usePendingCommand<EntityPlanConfirm>(storageKey),[absent,markAbsent]=useState(false);
 const [confirming,showConfirm]=useState(false);
 const {confirm:ask,dialog}=useConfirm();
 // 结果未定的核款已经存下，离开再进来还能接着查，所以只在请求进行中锁住
 useFinancialLock(`confirm:${o.entityNo}:${o.orderNo}`,busy);
 const claim=o.status==="SUBMITTED"?o.claims.find(x=>x.status==="SUBMITTED"):undefined;
 const canConfirm=allow("commerce:mall:offline:confirm")&&allow("merchant:merchant:ban");
 const canVoid=allow("commerce:mall:offline:void")&&allow("merchant:merchant:ban");
 const direct=o.purchaseSource==="OPERATOR"&&o.status==="AWAITING_PAYMENT";
 const closing=["PREPARED","AWAITING_PAYMENT","CANCELLATION_REQUESTED"].includes(o.status);
 async function perform(work:()=>Promise<unknown>){b(true);e("");try{await work();await onChanged();}catch{e(c.error);await onChanged();}finally{b(false);}}
 async function confirm(retry?:EntityPlanConfirm){
  const minor=parseMajor(f.amount,o.offer.price.currency);
  if(!retry&&(!minor||!Number.isSafeInteger(Number(minor))||!f.at||!f.reason.trim()||!f.reference.trim()||!evidence||(!claim&&!direct)))return e(c.noProof);
  let cmd:EntityPlanConfirm;
  try{
   // 另一个标签页已经发过这一单的核款：先查清那一次
   if(!retry&&command.restore()){showConfirm(false);return;}
   cmd=command.begin(()=>({actionNo:crypto.randomUUID(),claimNo:claim?.claimNo??null,amount:{currency:o.offer.price.currency,minor:Number(minor)},paidAt:new Date(f.at).toISOString().replace(/\.\d{3}Z$/,"Z"),bankReference:f.reference.trim(),evidenceKey:evidence,reason:f.reason.trim()}));
  }catch{return e(c.notSaved);}
  let fixable=false;
  markAbsent(false);b(true);e("");try{const r=await api.confirmEntityPlanPurchase(o.entityNo,o.orderNo,cmd);if(r.status!=="ACCEPTED")command.clear();await onChanged();}catch(err){
   if(rejectedWith(REJECTED_OR_BLOCKED_CODES)(err)){
    try {const fresh=await api.entityPlanPurchase(o.entityNo,o.orderNo);if(!fresh.actions.some(x=>x.actionNo===cmd.actionNo)){command.clear();e((err as {code?:number}).code===10400?c.noProof:(err as Error).message||c.error);fixable=true;}else e(c.unknown);}catch{e(c.unknown);}
   }else e(c.unknown);
  // 服务端明确拒收才留在弹窗里改；其余都收起，结果未定的去下面「查询原动作」
  }finally{b(false);if(!fixable)showConfirm(false);}
 }
 async function lookup(){if(!attempt)return;await perform(async()=>{const fresh=await api.entityPlanPurchase(o.entityNo,o.orderNo),found=fresh.actions.find(x=>x.actionNo===attempt.actionNo);if(found&&found.status!=="ACCEPTED")command.clear();markAbsent(!found);});}
 const status=(s:string)=>c[s as keyof typeof c]??s;
 return <section className="border rounded-card p-3 mt-3 space-y-2"><strong>{o.offer.name}</strong><p>{o.orderNo} · {o.purchaseSource==="OPERATOR"?c.operator:c.merchant}</p><p>{o.offer.price.currency} {minorToMajor(o.offer.price.minor)} · {status(o.status)}</p>
  {o.instructions&&<p>{Object.values(o.instructions.instructions).join(" · ")}</p>}
  {o.actions.map(x=><p key={x.actionNo}>{status(x.status)} · {x.reason}</p>)}
  {o.claims.map(x=><div key={x.claimNo}><p>{status(x.status)} · {x.declaration.amount.currency} {minorToMajor(x.declaration.amount.minor)} · {x.reviewNote}</p><Button variant="outline" onClick={()=>perform(async()=>{const r=await api.entityPlanEvidenceUrl(o.entityNo,o.orderNo,x.declaration.evidenceKey);window.open(r.url,"_blank","noopener,noreferrer");})}>{c.buyerProof}</Button></div>)}
  {attempt?<div><p role="status">{c.unknown}</p><Button disabled={busy} onClick={lookup}>{c.lookup}</Button>{absent&&<Button disabled={busy} onClick={()=>confirm(attempt)}>{c.retry}</Button>}</div>:null}
  {!attempt&&<div className="flex gap-2">
   {(claim||direct)&&canConfirm&&<Button disabled={busy} onClick={()=>{e("");showConfirm(true);}}>{c.confirm}</Button>}
   {claim&&allow("commerce:mall:offline:review")&&allow("merchant:merchant:ban")&&<Button variant="destructive" disabled={busy} onClick={()=>void ask({title:c.decline,desc:`${o.offer.name} · ${o.orderNo}`,danger:true,requireReason:true,reasonHint:c.reason,action:reason=>perform(()=>api.declineEntityPlanPurchase(o.entityNo,o.orderNo,claim.claimNo,reason))})}>{c.decline}</Button>}
  </div>}
  {/* 核款与拒绝申报各一个弹窗：要填的不一样，此前两份「审核理由」还共用同一个值 */}
  <FormDialog open={confirming&&(!!claim||direct)&&canConfirm} title={c.confirm} desc={`${o.offer.name} · ${o.orderNo} · ${amountOf(o)}`} submitText={c.confirm} submitting={busy} onClose={()=>showConfirm(false)} onSubmit={()=>void confirm()}>
   <div className="space-y-1"><Label required>{c.price}</Label><Input aria-label={c.price} value={f.amount} onChange={v=>set({...f,amount:v.target.value})}/></div>
   <div className="space-y-1"><Label required>{c.paidAt}</Label><Input aria-label={c.paidAt} type="datetime-local" step="1" value={f.at} onChange={v=>set({...f,at:v.target.value})}/></div>
   <div className="space-y-1"><Label required>{c.reference}</Label><Input aria-label={c.reference} value={f.reference} onChange={v=>set({...f,reference:v.target.value})}/></div>
   <div className="space-y-1"><Label required>{c.reason}</Label><Input aria-label={c.reason} value={f.reason} onChange={v=>set({...f,reason:v.target.value})}/></div>
   <div className="space-y-1"><Label required>{c.proof}{evidence&&" ✓"}</Label><Input aria-label={c.proof} type="file" accept="image/png,image/jpeg" disabled={busy} onChange={v=>{const file=v.target.files?.[0];if(file)void perform(async()=>{const r=await api.reserveEntityPlanEvidence(o.entityNo,o.orderNo,closing&&!claim&&!direct?"RECONCILIATION":"PLATFORM_RECEIPT");await api.uploadEntityPlanEvidence(o.entityNo,o.orderNo,r.assetKey,file);k(r.assetKey);});}}/></div>
   {error&&<p role="alert" className="txt-body text-destructive">{error}</p>}
  </FormDialog>
  {((canConfirm&&["PREPARED","CONFIRMING","PAID_PENDING","REFUND_PENDING"].includes(o.status))||(canVoid&&o.status==="CLOSING"))&&<Button disabled={busy} onClick={()=>perform(()=>api.recoverEntityPlanPurchase(o.entityNo,o.orderNo))}>{c.recover}</Button>}

  {["REFUND_REVIEW","REFUND_REVIEWED"].includes(o.status)&&allow("merchant:merchant:read")&&<PlanRefundReviewPanel entityNo={o.entityNo} orderNo={o.orderNo} canClose={allow("commerce:refund:review")&&allow("merchant:merchant:ban")} onChanged={onChanged}/>}
  {o.mallOffline && o.actions.some(action=>action.paymentNo) && allow("commerce:mall:order:read") && <ReceiptDocumentationSection canSupplement={canConfirm} c={mallCopy} storeNo={o.storeNo} orderNo={o.orderNo}/>}
  <CashRefundsSection kind="entity" allowUnfulfilledMatchedCash={o.status==="REVIEW_REQUIRED"} scope={o.entityNo} orderNo={o.orderNo} canRelease={closing||["UNMATCHED","REVIEW_REQUIRED"].includes(o.status)} onChanged={onChanged}/>
  {error&&!confirming&&<p role="alert">{error}</p>}
  {dialog}
 </section>;
}
