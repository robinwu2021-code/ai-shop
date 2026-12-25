import type {SvRechargeOffer,SvProgress,SvRechargeCreate,SvSelectedCustomer} from '@/api/stored-value-types';
import {uniCommandSlot} from '@shared/ports/pending-command';
export interface SvPending {body:SvRechargeCreate;key:string;customer:SvSelectedCustomer;plan:SvRechargeOffer;progress:SvProgress|null}
/** Local recovery is never a payment authorization. The server still validates every original command. */
export function storedValuePending(merchant:string,store:string,actor=''){
 const legacyKey=`sv.offline:${merchant}:${store}`,mapKey=actor?`sv.offline.v3:${merchant}:${store}:${actor}`:`sv.offline.v2:${merchant}:${store}`;
 const map=uniCommandSlot<Record<string,SvPending>>(()=>mapKey),single=uniCommandSlot<SvPending>(()=>legacyKey);
 function valid(p:SvPending){return p?.body?.storeNo===store&&!!p.key&&!!p.plan&&(p.body.scopeType==='BRAND'?'optionRef' in p.plan&&p.plan.optionRef===p.body.optionRef:'planNo' in p.plan&&p.plan.planNo===p.body.planNo)&&p.customer?.customerRef===p.body.customerRef;}
 function entries():Record<string,SvPending>{
  try{return Object.fromEntries(Object.entries(map.read()??{}).filter(([,p])=>valid(p)));}catch{return {};}
 }
 function legacy():SvPending|null{if(actor)return null;try{const p=single.read();return p&&valid(p)?p:null;}catch{return null;}}
 function write(scope:string,p:SvPending){const all=entries();all[scope]=p;map.write(all);}
 function remove(scope:string,p:SvPending){
  const all=entries();if(all[scope]?.key===p.key)delete all[scope];
  if(Object.keys(all).length)map.write(all);else map.remove(null);
  if(legacy()?.key===p.key)single.remove(null);
 }
 return {entries,legacy,write,remove};
}
