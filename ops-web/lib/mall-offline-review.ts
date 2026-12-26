import type { MallOfflineActionView, MallOfflineConfirmRequest, MallOfflineVoidRequest, MallOfflineSupplementRequest } from "./types";
import type { CommerceApi } from "./api/contracts/commerce";

/** Only explicit TEST mode may use the operator's current time. Real receipts require actual facts. */
export function receiptTimeForMode(testPayment:boolean,now=new Date()):string {
  return testPayment?new Date(now.getTime()-now.getTimezoneOffset()*60000).toISOString().slice(0,19):"";
}

/** Missing frozen order data must block confirmation, including an older backend response. */
export function mallOfflineReceiver(instructions: { platformMerchantNo?: string | null }): string | null {
  const receiver = instructions.platformMerchantNo;
  return typeof receiver === "string" && receiver.trim() ? receiver : null;
}

export type OfflineReviewIntent = { kind: "confirm"; request: MallOfflineConfirmRequest } | { kind: "void"; request: MallOfflineVoidRequest } | { kind:"supplement";request:MallOfflineSupplementRequest };

/** 存进浏览器的那一份：原动作号与原内容，加上已经确定的进展 */
export interface SavedOfflineReview {
  intent: OfflineReviewIntent;
  /** 见过「已受理」：之后就算查不到，也不许再发 */
  accepted?: boolean;
  /** 上一次是被审批拦下的：后端没执行，审批通过后用同一份内容再提交 */
  gated?: boolean;
}

/**
 * 一次核款 / 补充资料。内容要存（见 offline-dialogs 的 useOfflineReview）：后端逐字比对同号的内容，
 * 少一项就没法原样重试。银行流水号与凭证编号是平台这边的对账资料，不是付款方的个人信息。
 */
export class MallOfflineReviewAttempt {
  private readonly intent: OfflineReviewIntent;
  gated = false;
  phase: "ready" | "unknown" | "accepted" | "absent" | "done" = "ready";
  constructor(intent: OfflineReviewIntent, saved?: SavedOfflineReview) {
    if (saved) { this.phase = saved.accepted ? "accepted" : saved.gated ? "absent" : "unknown"; this.gated = !!saved.gated; }
    this.intent = intent.kind === "confirm"
      ? { kind: "confirm", request: Object.freeze({ ...intent.request, actualAmount: Object.freeze({ ...intent.request.actualAmount }) }) }
      : intent.kind === "supplement" ? {kind:"supplement",request:Object.freeze({...intent.request,evidenceKeys:Object.freeze([...intent.request.evidenceKeys]) as unknown as string[]})}
      : { kind: "void", request: Object.freeze({ ...intent.request,
        unmatchedDispositions: Object.freeze({ ...intent.request.unmatchedDispositions }) }) };
  }
  private outcome(result: MallOfflineActionView) {
    this.phase = result.status === "ACCEPTED" ? "accepted" : "done";
    return result;
  }
  async submit(api: Pick<CommerceApi, "confirmOfflinePayment" | "voidOfflineOrder"> & Partial<Pick<CommerceApi,"supplementOfflineReceipt">>, storeNo: string, orderNo: string) {
    if (this.phase !== "ready" && this.phase !== "absent") throw new Error("LOOKUP_REQUIRED");
    // A thrown response may follow a committed action. Only a read-only lookup can enable retry.
    this.phase = "unknown";
    this.gated = false;
    try {
      return this.outcome(await (this.intent.kind === "confirm"
        ? api.confirmOfflinePayment(storeNo, orderNo, this.intent.request)
        : this.intent.kind === "supplement" ? api.supplementOfflineReceipt!(storeNo,orderNo,this.intent.request) : api.voidOfflineOrder(storeNo, orderNo, this.intent.request)));
    } catch (e) {
      // 审批门禁拦下（T9b）：后端明确没执行，等同查过「不存在」，审批通过后可直接用同一份内容再点
      if (e instanceof Error && e.message.startsWith("APPROVAL_")) { this.phase = "absent"; this.gated = true; }
      throw e;
    }
  }
  saved(): SavedOfflineReview {
    return { intent: this.intent, accepted: this.phase === "accepted", gated: this.gated };
  }
  async resolve(lookup: (actionNo: string) => Promise<MallOfflineActionView | null>) {
    const result = await lookup(this.intent.request.actionNo);
    if (result) return this.outcome(result);
    // Once ACCEPTED was observed, an absent read must never authorize a new submission.
    if (this.phase !== "accepted") this.phase = "absent";
    return null;
  }
}
