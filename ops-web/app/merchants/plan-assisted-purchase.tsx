"use client";
import { minorToMajor } from "@ai-shop/core/money";
import { REJECTED_CODES, rejectedWith } from "@ai-shop/core/pending-command";
import {useState} from "react";
import {useQuery} from "@tanstack/react-query";
import {useI18n} from "@/lib/i18n";
import {usePendingCommand,usePendingKey} from "@/lib/pending-command";
import {useFinancialLock} from "@/components/offline/financial-lock";
import {api} from "@/lib/api";
import {useCopy} from "@/lib/use-copy";
import type {EntityPlanOffer,EntityAssistedRequest} from "@/lib/entity-plan-purchase-types";
import {Button} from "@/components/ui/button";
import {Select} from "@/components/ui/input";
import {Field} from "@/components/ui/drawer";
import {ASSISTED_PURCHASE_COPY} from "./plan-purchases-copy";
type Props={entityNo:string;offers:EntityPlanOffer[];onChanged:()=>unknown};
/** `refused`：服务端回过明确的拒绝，再查不到这一单就可以清掉重填 */
type PendingAssistance={command:EntityAssistedRequest;refused:boolean};
export function EntityAssistedPurchase(props:Props){
 const storageKey=usePendingKey("plan-assisted",props.entityNo);
 return <EntityAssistedForm key={storageKey} {...props} storageKey={storageKey}/>;
}
function EntityAssistedForm({entityNo,offers,onChanged,storageKey}:{storageKey:string} & Props){
 const [saved,command]=usePendingCommand<PendingAssistance>(storageKey),pending=saved?.command??null;
 const {t}=useI18n();
 const c=useCopy(ASSISTED_PURCHASE_COPY),q=useQuery({queryKey:["entity-assistance",entityNo],queryFn:()=>api.entityPlanAssistanceContext(entityNo)});
 const [offerNo,setOffer]=useState(""),[storeNo,setStore]=useState(""),[ownerAccountNo,setOwner]=useState("");
 const [absent,setAbsent]=useState(false),[busy,b]=useState(false),[error,e]=useState("");
 // 请求号已经存下，离开再进来还能接着查，所以只在请求进行中锁住
 useFinancialLock(`assisted:${entityNo}`,busy);
 async function submit(retry?:EntityAssistedRequest){
  let cmd:EntityAssistedRequest;
  e("");
  try{
   // 另一个标签页已经替这家下过单：先查清那一次
   if(!retry&&command.restore())return;
   const offer=offers.find(o=>o.offerNo===offerNo)!;
   cmd=command.begin(()=>({command:{requestNo:crypto.randomUUID(),offerNo,offerVersion:offer.version,storeNo,ownerAccountNo},refused:false})).command;
  }catch{return e(t("pending.notSaved"));}
  setAbsent(false);b(true);
  try{await api.assistedEntityPlanPurchase(entityNo,cmd);command.clear();await onChanged();}
  catch(err){
   e(c.error);
   // 这里的「拒绝」可能发生在订单已经落库之后，所以查过没有这一单才清
   if(rejectedWith(REJECTED_CODES)(err)){command.replace({command:cmd,refused:true});await find(cmd,true);}
  }finally{b(false);}
 }
 async function find(cmd:EntityAssistedRequest,refused:boolean){
  try{
   const rows=await api.entityPlanPurchases(entityNo);
   if(rows.some(o=>o.requestNo===cmd.requestNo)){command.clear();e("");await onChanged();}
   else if(refused)command.clear();
   else setAbsent(true);
  }catch{e(c.error);}
 }
 async function lookup(){if(!saved)return;b(true);e("");await find(saved.command,saved.refused);b(false);}
 return <section className="border rounded-card p-3 mt-3 space-y-2"><h3>{c.title}</h3><p>{c.hint}</p>{(error||q.error)&&<p role="alert">{error||c.error}</p>}
 {pending?<><p>{c.unknown} {pending.requestNo} · {pending.offerNo} · {pending.storeNo} · {pending.ownerAccountNo}</p><Button disabled={busy} onClick={()=>void lookup()}>{c.lookup}</Button>{absent&&<Button disabled={busy} onClick={()=>void submit(pending)}>{c.retry}</Button>}</>:<fieldset disabled={busy||!q.data} className="space-y-2">
 <Field label={c.owner}><Select value={ownerAccountNo} onChange={v=>setOwner(v.target.value)}><option value="">{c.pick}</option>{q.data?.owners.map(o=><option key={o.accountNo} value={o.accountNo}>{o.displayName} · {o.accountNo} · {o.subjectKind}</option>)}</Select></Field>
 <Field label={c.store}><Select value={storeNo} onChange={v=>setStore(v.target.value)}><option value="">{c.pick}</option>{q.data?.stores.map(s=><option key={s.storeNo} value={s.storeNo}>{s.name} · {s.storeNo}</option>)}</Select></Field>
 <Field label={c.offer}><Select value={offerNo} onChange={v=>setOffer(v.target.value)}><option value="">{c.pick}</option>{offers.filter(o=>o.enabled).map(o=><option key={o.offerNo} value={o.offerNo}>{o.name} · {o.price.currency} {minorToMajor(o.price.minor)}</option>)}</Select></Field>
 <Button disabled={!ownerAccountNo||!storeNo||!offers.some(o=>o.enabled&&o.offerNo===offerNo)} onClick={()=>void submit()}>{c.buy}</Button>
 </fieldset>}</section>;
}
