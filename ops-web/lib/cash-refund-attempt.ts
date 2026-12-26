import type {CashRefund,CashRefundRequest,CashPayout} from "./offline-cash-types";
export type CashIntent={kind:"request";command:CashRefundRequest}|{kind:"payout";refundNo:string;command:CashPayout};
/**
 * 存进浏览器的那一份：只有编号、金额和进展。付款方标识、银行流水、凭证、理由都不存 ——
 * 刷新后先按编号查，查不到再由运营重填，仍用这个编号提交。
 */
export interface SavedCashCommand {
 kind:"request"|"payout"|"release";
 /** 申请退款是退款申请号，其余是动作号 */
 no:string;
 refundNo?:string;
 paymentNo?:string;
 /** 给人看的摘要，如「TWD 125.00」 */
 amount?:string;
 /** 见过「已受理」：之后就算查不到，也不许再发 */
 accepted?:boolean;
}
/** 只拿编号去查用的，没有提交内容 */
function lookupIntent(s:SavedCashCommand):CashIntent{
 return s.kind==="request"?{kind:"request",command:{refundNo:s.no,paymentNo:s.paymentNo!,reason:""}}
  :{kind:"payout",refundNo:s.refundNo!,command:{actionNo:s.no} as CashPayout};
}
/** Sensitive payout details live only in this mounted attempt. */
export class CashRefundAttempt {
 readonly intent:CashIntent;
 phase:"ready"|"unknown"|"absent"|"accepted"|"done"="ready";
 /** 刷新后凭编号续上：能查，不能原样重发 */
 static restore(s:SavedCashCommand){
  const a=new CashRefundAttempt(lookupIntent(s));a.phase=s.accepted?"accepted":"unknown";a.restored=true;return a;
 }
 restored=false;
 constructor(intent:CashIntent){this.intent=intent.kind==="request"?{kind:"request",command:Object.freeze({...intent.command})}:{kind:"payout",refundNo:intent.refundNo,command:Object.freeze({...intent.command,actualAmount:Object.freeze({...intent.command.actualAmount})})};}
 private outcome(r:CashRefund){
  const i=this.intent;
  // Trusted refund completion may belong to another operator or the native late path.
  // Unlock without asserting that this local proof/action was accepted.
  if(i.kind==="payout"&&r.refundNo===i.refundNo&&r.status==="REFUNDED"){this.phase="done";return r;}
  if(i.kind==="request"){if(r.refundNo===i.command.refundNo||r.paymentNo===i.command.paymentNo)this.phase="done";}
  else {const a=r.actions.find(a=>a.actionNo===i.command.actionNo);if(a)this.phase=a.status==="ACCEPTED"?"accepted":"done";}
  return r;
 }
 async submit(write:(intent:CashIntent)=>Promise<CashRefund>){
  if(this.restored||!["ready","absent"].includes(this.phase))throw new Error("LOOKUP_REQUIRED");
  this.phase="unknown";return this.outcome(await write(this.intent));
 }
 lookup(rows:CashRefund[]){
  const i=this.intent,r=rows.find(r=>i.kind==="request"?(r.refundNo===i.command.refundNo||(r.refundNo.startsWith("late-")&&r.paymentNo===i.command.paymentNo)):r.refundNo===i.refundNo);
  if(r)this.outcome(r);
  const found=i.kind==="request"?!!r:!!r?.actions.some(a=>a.actionNo===i.command.actionNo);
  // An accepted receipt may disappear from a stale replica; never authorize a repeat.
  if(!found&&this.phase!=="accepted"&&this.phase!=="done"&&(i.kind==="request"||!!r))this.phase="absent";
  return r;
 }
}
