"use client";

import {useEffect,useRef,useState} from "react";
import {useQuery} from "@tanstack/react-query";
import {REJECTED_CODES,rejectedWith} from "@ai-shop/core/pending-command";
import {lookupOfflineRelease} from "@/lib/offline-release-recovery";
import {CashRefundAttempt,type SavedCashCommand} from "@/lib/cash-refund-attempt";
import {useI18n} from "@/lib/i18n";
import {usePendingCommand,usePendingKey} from "@/lib/pending-command";
import {useFinancialLock} from "./financial-lock";
import {api} from "@/lib/api";
import {useCopy} from "@/lib/use-copy";
import {useCan} from "@/lib/use-can";
import {parseCashMajor,cashMoneyLabel,remainingCash,refundableClear,type CashRefundRequest,type CashPayout,type CashRefund,type CashReceipt} from "@/lib/offline-cash-types";
import {Button} from "@/components/ui/button";
import {Field,DrawerSection} from "@/components/ui/drawer";
import {FormDialog} from "@/components/ui/form-dialog";
import {Input} from "@/components/ui/input";
import {Notice} from "@/components/ui/notice";

const COPY={zh:{title:"异常实收退款与占用解除",hint:"本页不执行银行转账。先退回经核实的原付款方，再上传独立退款凭证核验；退款未全部完成前不得释放占用。",refresh:"查询最新资金",cash:"真实到账 / 已退 / 剩余",pending:"退款处理中",normal:"正常权益对应款，不能在此退款",request:"申请退还剩余异常款",reason:"原因",payee:"经核实的原付款方标识",amount:"实际退回金额（元）",time:"实际退款时间",ref:"银行退款流水 / 对账参考",proof:"上传退款凭证",payout:"记录实际银行退回",recover:"恢复原退款",unknown:"结果待核实，原编号已保留。请先查询原记录，不要另发一笔。",lookup:"查询原记录",retry:"重试同一请求",refill:"重新填写，仍用原编号提交",refillHint:"没有查到上次的记录。原付款方、银行流水和凭证没有存在浏览器里，请重新填写。",error:"操作失败或结果未知，请查询原记录。",release:"银行对账并解除原订单占用",releaseProof:"上传独立银行对账凭证",releaseHint:"服务器将再次核验所有实收已退清且无待处理退款；不撤销其他订单权益。",empty:"暂无异常款退款",invalid:"请填写真实金额、时间、原付款方标识、流水及独立凭证。",PREPARED:"退款准备中",AWAITING_PAYOUT:"等待实际银行退款",PAYOUT_ACCEPTED:"退款核验中",REFUNDED:"已核实退回",REJECTED:"核验拒绝，请更正",ACCEPTED:"已受理",APPLIED:"已核验"},en:{title:"Exception cash refunds and release",hint:"This page does not transfer money. Return cash to the verified original payer, then upload separate refund proof. Release requires all cash returned.",refresh:"Read latest cash",cash:"Received / refunded / remaining",pending:"Refund pending",normal:"Regular entitlement payment: not refundable here",request:"Request remaining exception cash",reason:"Reason",payee:"Verified original payer reference",amount:"Actual returned amount (major units)",time:"Actual refund time",ref:"Bank refund / reconciliation reference",proof:"Upload refund proof",payout:"Record actual bank return",recover:"Recover original refund",unknown:"Result unknown. The original number is kept. Read its record first; do not submit another one.",lookup:"Read original record",retry:"Retry identical request",refill:"Fill in again, same number",refillHint:"No record of the earlier request. Payer, bank reference and proof are not kept in the browser; fill them in again.",error:"Failed or unknown. Read original record.",release:"Reconcile bank and release original hold",releaseProof:"Upload separate bank reconciliation proof",releaseHint:"The server verifies all cash fully returned and no refund pending. Other orders' entitlements remain intact.",empty:"No exception cash refunds",invalid:"Enter actual amount, time, original payer, bank reference and separate proof.",PREPARED:"Preparing refund",AWAITING_PAYOUT:"Awaiting actual bank return",PAYOUT_ACCEPTED:"Verifying return",REFUNDED:"Verified returned",REJECTED:"Rejected: correct details",ACCEPTED:"Accepted",APPLIED:"Verified"}};
type Target={kind:"mall"|"entity";scope:string;orderNo:string};
type Intent={kind:"request";command:CashRefundRequest}|{kind:"payout";refundNo:string;command:CashPayout}|{kind:"release";dispositions:Record<string,string>;command:{actionNo:string;reference:string;evidenceKey:string;reason:string}};
type Task={kind:"request";receipt:CashReceipt}|{kind:"payout";refund:CashRefund}|{kind:"release"};
const BLANK={reason:"",payee:"",amount:"",time:"",reference:"",proof:"",reconciliation:""};
type Props={kind:Target["kind"];scope:string;orderNo:string;canRelease:boolean;allowUnfulfilledMatchedCash?:boolean;onChanged:()=>unknown;onLock?:(locked:boolean)=>void};
export function CashRefundsSection(props:Props){
 const storageKey=usePendingKey("cash-refund",props.kind,props.scope,props.orderNo);
 return <CashRefunds key={storageKey} storageKey={storageKey} {...props}/>;
}
function savedOf(i:Intent):SavedCashCommand{
 if(i.kind==="request")return{kind:"request",no:i.command.refundNo,paymentNo:i.command.paymentNo};
 if(i.kind==="payout")return{kind:"payout",no:i.command.actionNo,refundNo:i.refundNo,amount:cashMoneyLabel(i.command.actualAmount)};
 return{kind:"release",no:i.command.actionNo};
}
function CashRefunds({kind,scope,orderNo,canRelease,allowUnfulfilledMatchedCash=false,onChanged,onLock,storageKey}:Props&{storageKey:string}){
 const {t}=useI18n(),[saved,command]=usePendingCommand<SavedCashCommand>(storageKey);
 const c=useCopy(COPY),allow=useCan(),entity=kind==="entity";
 const current=useRef(true);useEffect(()=>{current.current=true;return()=>{current.current=false;};},[]);
 const q=useQuery({queryKey:["exception-cash",kind,scope,orderNo],retry:false,queryFn:async()=>({receipts:await(entity?api.entityCashReceipts(scope,orderNo):api.mallCashReceipts(scope,orderNo)),refunds:await(entity?api.entityCashRefunds(scope,orderNo):api.mallCashRefunds(scope,orderNo))})});
 const [busy,b]=useState(false),[error,e]=useState("");
 const cashAttempt=useRef<CashRefundAttempt|null>(saved&&saved.kind!=="release"?CashRefundAttempt.restore(saved):null);
 // 完整内容只在内存里：在同一页还能原样重试，刷新后只剩编号
 const [intent,setIntent]=useState<Intent|null>(null),[absent,setAbsent]=useState(false);
 const [f,set]=useState(BLANK);
 useFinancialLock(`cash:${kind}:${scope}:${orderNo}`,busy);
 // 每件事一个弹窗；换一件事就清空，免得上一笔的流水号、凭证被带进下一笔
 const [task,setTask]=useState<Task|null>(null),lastTask=useRef("");
 function open(t:Task){const id=t.kind+("refund" in t?t.refund.refundNo:"receipt" in t?t.receipt.paymentNo:"");if(id!==lastTask.current)set(BLANK);lastTask.current=id;e("");setTask(t);}
 const canRefund=allow("commerce:mall:offline:refund:confirm")&&(!entity||allow("merchant:merchant:ban"));
 const canClose=allow("commerce:mall:offline:void")&&(!entity||allow("merchant:merchant:ban"));
 const status=(s:string)=>c[s as keyof typeof c]??s;
 useEffect(()=>{onLock?.(busy);return()=>onLock?.(false);},[busy,onLock]);
 async function refresh(){await q.refetch();if(current.current)await onChanged();}
 // 主体方案的退款接口把超时也报成 10400，那里不能凭它认定没有执行
 const refusals=entity?REJECTED_CODES.filter(code=>code!==10400):REJECTED_CODES;
 async function run(work:()=>Promise<unknown>,onError?:(err:unknown)=>Promise<void>){if(busy)return;b(true);e("");try{await work();}catch(err){if(current.current){e(c.error);await onError?.(err);}}finally{if(current.current)b(false);}}
 async function upload(file:File,purpose:"REFUND_PROOF"|"RECONCILIATION"){
  await run(async()=>{const r=entity?await api.reserveEntityPlanEvidence(scope,orderNo,purpose):await api.reserveOfflineEvidence(scope,orderNo,purpose);if(!current.current)return;
   if(entity)await api.uploadEntityPlanEvidence(scope,orderNo,r.assetKey,file);else await api.uploadOfflineEvidence(scope,orderNo,r.assetKey,file);
   if(current.current)set(x=>({...x,[purpose==="REFUND_PROOF"?"proof":"reconciliation"]:r.assetKey}));});
 }
 function done(){cashAttempt.current=null;command.clear();setIntent(null);setAbsent(false);}
 async function submit(i:Intent){
  e("");
  try{
   const other=command.restore();
   // 另一个标签页对这一单发过、还没弄清：先查那一次
   if(other&&other.no!==savedOf(i).no){setTask(null);setIntent(null);setAbsent(false);cashAttempt.current=other.kind==="release"?null:CashRefundAttempt.restore(other);return;}
   command.replace(savedOf(i));
  }catch{return e(t("pending.notSaved"));}
  setTask(null);setIntent(i);setAbsent(false);
  // 重新填写的是新内容、旧编号；原样重试的沿用冻结的那一份
  if(i.kind!=="release"&&i!==intent)cashAttempt.current=new CashRefundAttempt(i);
  await run(async()=>{
   if(i.kind!=="release"){
    const a=cashAttempt.current!;
    await a.submit(async frozen=>frozen.kind==="request"?(entity?api.requestEntityCashRefund(scope,orderNo,frozen.command):api.requestMallCashRefund(scope,orderNo,frozen.command)):(entity?api.payoutEntityCashRefund(scope,orderNo,frozen.refundNo,frozen.command):api.payoutMallCashRefund(scope,orderNo,frozen.refundNo,frozen.command)));
    if(current.current){if(a.phase==="done")done();else if(a.phase==="accepted")command.replace({...savedOf(i),accepted:true});}
   }
   else {const r=entity?await api.cancelEntityPlanPurchase(scope,orderNo,i.command):await api.voidOfflineOrder(scope,orderNo,{actionNo:i.command.actionNo,reconciliationReference:i.command.reference,evidenceKey:i.command.evidenceKey,reason:i.command.reason,unmatchedDispositions:i.dispositions});if(current.current){if(r.status!=="ACCEPTED"&&r.status!=="CLOSING")done();else command.replace({...savedOf(i),accepted:true});}}
   if(current.current)await refresh();
  },async err=>{if(rejectedWith(refusals)(err))await find(savedOf(i),true).catch(()=>{});});
 }
 /** `refused`：服务端刚回过明确的拒绝，再查无记录就可以清掉，换新号重来 */
 async function find(s:SavedCashCommand,refused:boolean){
  if(s.kind==="release"){
   let accepted=!!s.accepted;
   const a=await lookupOfflineRelease(api,kind,scope,orderNo,s.no,()=>{accepted=true;});
   if(!current.current)return;
   setAbsent(!a&&!accepted);
   if((!a&&!accepted&&refused)||(a&&a.status!=="ACCEPTED"))done();else if(a||accepted)command.replace({...s,accepted:true});
  }else {const rows=entity?await api.entityCashRefunds(scope,orderNo):await api.mallCashRefunds(scope,orderNo);if(!current.current)return;
   const a=cashAttempt.current!;a.lookup(rows);setAbsent(a.phase==="absent");
   if(a.phase==="done"||(a.phase==="absent"&&refused))done();
   else if(a.phase==="accepted"){command.replace({...s,accepted:true});if(s.kind==="payout"){if(entity)await api.recoverEntityCashRefund(scope,orderNo,s.refundNo!);else await api.recoverMallCashRefund(scope,orderNo,s.refundNo!);}}
  }if(current.current)await refresh();
 }
 async function lookup(){if(saved)await run(()=>find(saved,false));}
 /** 查无记录后重新填写：打开原来那件事的弹窗，提交时沿用存下的编号 */
 const refillTask=():Task|undefined=>{
  if(saved?.kind==="release")return{kind:"release"};
  if(saved?.kind==="request"){const receipt=q.data?.receipts.find(r=>r.paymentNo===saved.paymentNo);return receipt&&{kind:"request",receipt};}
  const refund=q.data?.refunds.find(r=>r.refundNo===saved?.refundNo);return refund&&{kind:"payout",refund};
 };
 const numberFor=(k:SavedCashCommand["kind"])=>saved?.kind===k?saved.no:k==="request"?`cash-${crypto.randomUUID()}`:crypto.randomUUID();
 function payout(r:CashRefund){const minor=parseCashMajor(f.amount);if(!minor||BigInt(minor)!==BigInt(r.amount.minor)||!f.time||!f.proof||!f.payee.trim()||!f.reference.trim())return e(c.invalid);
  void submit({kind:"payout",refundNo:r.refundNo,command:{actionNo:numberFor("payout"),actualAmount:{currency:r.amount.currency,minor},paidOutAt:new Date(f.time).toISOString().replace(/\.\d{3}Z$/,"Z"),payeeReference:f.payee.trim(),bankReference:f.reference.trim(),evidenceKey:f.proof}});
 }
 const field=(key:keyof typeof f,label:string,type="text")=><Field label={label}><Input type={type} step={type==="datetime-local"?"1":undefined} value={f[key]} onChange={v=>{const value=v.target.value;set(x=>({...x,[key]:value}));}}/></Field>;
 const proof=(purpose:"REFUND_PROOF"|"RECONCILIATION")=><Field label={purpose==="REFUND_PROOF"?c.proof:c.releaseProof}><Input type="file" accept="image/png,image/jpeg" onChange={v=>{const file=v.target.files?.[0];if(file)void upload(file,purpose);}}/>{f[purpose==="REFUND_PROOF"?"proof":"reconciliation"]&&<span>✓</span>}</Field>;
 return <DrawerSection title={c.title} desc={c.hint}>
  <Button variant="outline" disabled={busy} onClick={()=>void run(refresh)}>{c.refresh}</Button>
  {(error||q.error)&&<p role="alert">{error||c.error}</p>}
  {q.data?.receipts.map((r:CashReceipt)=><p key={r.paymentNo}>{r.paymentNo} · {c.cash}: {cashMoneyLabel({currency:r.amount.currency,minor:String(r.amount.minor)})} / {cashMoneyLabel({currency:r.amount.currency,minor:String(r.refundedMinor)})} / {cashMoneyLabel({currency:r.amount.currency,minor:String(remainingCash(r))})} · {r.pendingRefund?c.pending:!r.exceptionCash&&!allowUnfulfilledMatchedCash?c.normal:""}</p>)}
  {saved&&!busy&&<div role="status" className="space-y-2"><p>{c.unknown}</p><p>{[saved.kind==="request"?c.request:saved.kind==="payout"?c.payout:c.release,saved.no,saved.refundNo??saved.paymentNo,saved.amount].filter(Boolean).join(" · ")}</p>
   {absent&&!intent&&<p>{c.refillHint}</p>}
   <div className="flex flex-wrap gap-2"><Button onClick={()=>void lookup()}>{c.lookup}</Button>{absent&&intent&&<Button onClick={()=>void submit(intent)}>{c.retry}</Button>}{absent&&refillTask()&&<Button variant="outline" onClick={()=>open(refillTask()!)}>{c.refill}</Button>}</div></div>}
  <fieldset disabled={busy||!!saved} className="space-y-3 mt-3">
   {canRefund&&<div className="flex flex-wrap gap-2">{q.data?.receipts.filter(r=>(r.exceptionCash||allowUnfulfilledMatchedCash)&&!r.pendingRefund&&remainingCash(r)>0n).map(r=><Button key={r.paymentNo} size="sm" variant="outline" onClick={()=>open({kind:"request",receipt:r})}>{c.request} · {r.paymentNo}</Button>)}</div>}
   {q.data?.refunds.length===0&&<p>{c.empty}</p>}
   {q.data?.refunds.map(r=><div className="border rounded-card p-3 space-y-2" key={r.refundNo}><p>{r.refundNo} · {cashMoneyLabel({currency:r.amount.currency,minor:String(r.amount.minor)})} · {status(r.status)}</p><p>{r.reason} {r.rejection}</p>{r.actions.map(a=><p key={a.actionNo}>{a.actionNo} · {status(a.status)} · {a.rejection}</p>)}
    {canRefund&&["PREPARED","PAYOUT_ACCEPTED"].includes(r.status)&&<Button onClick={()=>void run(async()=>{if(entity)await api.recoverEntityCashRefund(scope,orderNo,r.refundNo);else await api.recoverMallCashRefund(scope,orderNo,r.refundNo);await refresh();})}>{c.recover}</Button>}
    {canRefund&&r.status==="AWAITING_PAYOUT"&&<Button size="sm" variant="outline" onClick={()=>open({kind:"payout",refund:r})}>{c.payout}</Button>}
   </div>)}
   {canRelease&&canClose&&<Button size="sm" variant="outline" disabled={!q.data||!refundableClear(q.data.receipts)} onClick={()=>open({kind:"release"})}>{c.release}</Button>}
  </fieldset>
  {task?.kind==="request"&&<FormDialog open onClose={()=>setTask(null)} title={c.request} desc={task.receipt.paymentNo} submitText={c.request} submitting={busy} disabled={!f.reason.trim()}
   onSubmit={()=>void submit({kind:"request",command:{refundNo:numberFor("request"),paymentNo:task.receipt.paymentNo,reason:f.reason.trim()}})}>
   {field("reason",c.reason)}
  </FormDialog>}
  {task?.kind==="payout"&&<FormDialog open onClose={()=>setTask(null)} title={c.payout} desc={`${task.refund.refundNo} · ${cashMoneyLabel({currency:task.refund.amount.currency,minor:String(task.refund.amount.minor)})}`} submitText={c.payout} submitting={busy} onSubmit={()=>payout(task.refund)}>
   {field("amount",c.amount)}{field("time",c.time,"datetime-local")}{field("payee",c.payee)}{field("reference",c.ref)}{proof("REFUND_PROOF")}
   {error&&<Notice tone="warning">{error}</Notice>}
  </FormDialog>}
  {task?.kind==="release"&&<FormDialog open danger onClose={()=>setTask(null)} title={c.release} desc={orderNo} submitText={c.release} submitting={busy} disabled={!f.reconciliation||!f.reference.trim()||!f.reason.trim()}
   onSubmit={()=>void submit({kind:"release",dispositions:Object.fromEntries((q.data?.receipts??[]).filter(r=>r.exceptionCash).map(r=>[r.paymentNo,f.reason.trim()])),command:{actionNo:numberFor("release"),reference:f.reference.trim(),evidenceKey:f.reconciliation,reason:f.reason.trim()}})}>
   <p className="txt-caption text-muted-foreground">{c.releaseHint}</p>{proof("RECONCILIATION")}{field("reference",c.ref)}{field("reason",c.reason)}
   {error&&<Notice tone="warning">{error}</Notice>}
  </FormDialog>}
 </DrawerSection>;
}
