"use client";

// 线下收款的两个写动作，各一个弹窗：核款、补充收款资料。
//
// 提交后结果未明时弹窗收起，页面上换成「查询原动作 / 原样重试」，原请求存在浏览器里 ——
// 换一个操作号重提就是第二笔核款。明确被拒的留在弹窗里改，改完用新号。
import * as React from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { REJECTED_OR_BLOCKED_CODES, rejectedWith } from "@ai-shop/core/pending-command";
import { useI18n } from "@/lib/i18n";
import { usePendingCommand } from "@/lib/pending-command";
import { MallOfflineReviewAttempt, mallOfflineReceiver, receiptTimeForMode, type OfflineReviewIntent, type SavedOfflineReview } from "@/lib/mall-offline-review";
import { api } from "@/lib/api";
import { describeError } from "@/lib/commerce-reason";
import { fill } from "@/lib/use-copy";
import { parseMajor, toMajorInput } from "@/lib/commerce-money";
import type { MallOfflineActionView, MallOfflineClaimView, MallOfflineInstructionsView } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import { EvidenceBox } from "./order-evidence";
import { useRefreshOrder } from "./order-refresh";
import { ActionResult, fmtAt, newOpNo, showErr, type MallCopy } from "./shared";

export type OfflineReview = ReturnType<typeof useOfflineReview>;

/**
 * 核款 / 补充资料的提交。动作号与原内容先存进浏览器再发，按操作员和订单分开：
 * 刷新、关掉标签页再回来，都接着查原来那一次。`storageKey` 变了要让组件重新挂载。
 */
export function useOfflineReview(storageKey: string, storeNo: string, orderNo: string, onDone: (r: MallOfflineActionView) => void) {
  const [saved, command] = usePendingCommand<SavedOfflineReview>(storageKey);
  const attempt = React.useRef<MallOfflineReviewAttempt | null>(saved && new MallOfflineReviewAttempt(saved.intent, saved));
  const [result, setResult] = React.useState<MallOfflineActionView | null>(null);
  const [notSaved, setNotSaved] = React.useState(false);
  // 与「已存下」同一刻置真：react-query 的 isPending 晚一拍，弹窗会先被收掉、填的内容就没了
  const [sending, setSending] = React.useState(false);
  const refresh = useRefreshOrder(storeNo, orderNo);
  const forget = () => { attempt.current = null; setResult(null); command.clear(); };
  const outcome = (r: MallOfflineActionView | null) => {
    if (r) refresh();
    // UNMATCHED and REJECTED must never look like an entitlement success.
    if (r && r.status !== "ACCEPTED") { forget(); onDone(r); return; }
    if (r) setResult(r);
    command.replace(attempt.current!.saved());
  };
  const read = () => attempt.current!.resolve((actionNo) => api.offlineAction(storeNo, orderNo, actionNo));
  const save = useMutation({
    mutationFn: async (a: MallOfflineReviewAttempt) => {
      try { return await a.submit(api, storeNo, orderNo); }
      catch (e) {
        // 明确拒绝、又查无此动作，才算没有执行：清掉，留在表单里改
        if (!a.gated && rejectedWith(REJECTED_OR_BLOCKED_CODES)(e)) {
          const found = await read().catch(() => undefined);
          if (found) return found;
          if (found === null && a.phase === "absent") { forget(); throw e; }
        }
        command.replace(a.saved());
        throw e;
      }
    },
    onSuccess: outcome,
    onSettled: () => setSending(false),
  });
  const send = (a: MallOfflineReviewAttempt) => { setSending(true); save.mutate(a); };
  const lookup = useMutation({ mutationFn: read, onSuccess: outcome });
  /** 只给被审批拦下的用。先再查一次：另一个标签页可能已经在审批通过后提交成功 */
  const discard = useMutation({ mutationFn: read, onSuccess: (r) => (r ? outcome(r) : forget()) });
  return {
    pending: saved, phase: attempt.current?.phase, gated: !!attempt.current?.gated,
    result, notSaved, sending, save, lookup, discard,
    start(build: () => OfflineReviewIntent) {
      if (sending) return;
      setNotSaved(false);
      try {
        // 另一个标签页已经发过这一单的：先查清那一次
        const other = command.restore();
        if (other) { attempt.current = new MallOfflineReviewAttempt(other.intent, other); return; }
        const a = new MallOfflineReviewAttempt(build());
        command.begin(() => a.saved());
        attempt.current = a;
      } catch { setNotSaved(true); return; }
      send(attempt.current);
    },
    retry() { if (attempt.current && !sending) send(attempt.current); },
  };
}

/** 结果未明时顶替提交按钮的那一块：查询原动作，确认没有记录之后才能原样重试 */
export function OfflineReviewRecovery({ c, review }: { c: MallCopy; review: OfflineReview }) {
  const { pending, phase, result, sending, save, lookup, discard } = review;
  if (!pending || sending) return null;
  const busy = lookup.isPending || discard.isPending;
  const error = showErr(lookup.error ?? save.error);
  return <div className="my-3 space-y-2">
    {result && <ActionResult c={c} r={result} />}
    <Notice tone="warning">{phase === "accepted" ? c.actAcceptedHint : phase === "absent" ? c.reviewAbsent : c.reviewUnknown}</Notice>
    {!!(save.error || lookup.error) && <Notice tone="warning">{error instanceof Error ? error.message : String(error)}</Notice>}
    <div className="flex flex-wrap gap-2">
      <Button variant="outline" loading={lookup.isPending} disabled={busy} onClick={() => lookup.mutate()}>{c.reviewLookup}</Button>
      {phase === "absent" && <Button disabled={busy} onClick={review.retry}>{c.reviewRetry}</Button>}
      {review.gated && <Button variant="outline" loading={discard.isPending} disabled={busy} onClick={() => discard.mutate()}>{c.reviewDiscard}</Button>}
    </div>
  </div>;
}

/** 弹窗里的提交反馈：被拒的原因、存不下 */
function ReviewProblem({ review }: { review: OfflineReview }) {
  const { t } = useI18n();
  if (review.notSaved) return <Notice tone="danger">{t("pending.notSaved")}</Notice>;
  return review.save.error ? <Notice tone="danger">{describeError(review.save.error)}</Notice> : null;
}

/** 核款：核对申报（claimNo 有值）或直接录入实际到账 */
export function OfflineConfirmDialog({
  c, storeNo, orderNo, instructions, claimNo, claim, review, onCancel,
}: {
  c: MallCopy; storeNo: string; orderNo: string; instructions: MallOfflineInstructionsView; claimNo: string | null; claim?: MallOfflineClaimView;
  review: OfflineReview; onCancel: () => void;
}) {
  const docs=useQuery({queryKey:["mall-offline",storeNo,orderNo,"documentation"],queryFn:()=>api.offlineReceiptDocumentation(storeNo,orderNo)});
  const payable = instructions.payable;
  const receiver = mallOfflineReceiver(instructions);
  const sales = instructions.collectionMethod === "SALES_COLLECTION";
  const collectors = useQuery({ queryKey: ["mall-sales-collectors", storeNo], queryFn: () => api.offlineCollectors(storeNo), enabled: sales });
  const [f, setF] = React.useState({ collectorNo: "", currency: payable.currency, amount: toMajorInput(payable), at: "", bankRef: "", evidenceKey: "", historical: false, reason: "",testPayment:false });
  const minor = parseMajor(f.amount, f.currency);
  const submit = () => review.start(() => ({ kind: "confirm", request: { actionNo: newOpNo("CFM"), claimNo: sales ? null : claimNo,
    actualAmount: { currency: f.currency, minor: minor! }, actualPaidAt: new Date(f.at).toISOString(),
    actualReceiver: receiver!, bankReference: sales ? null : f.bankRef.trim(),
    collectorNo: sales ? f.collectorNo : undefined, collectionReference: sales ? f.bankRef.trim() : undefined, evidenceKey: f.evidenceKey || null,testPayment:f.testPayment,
    historical: f.historical, reason: f.reason.trim() } }));
  const mismatch = minor !== null && (minor !== payable.minor || f.currency !== payable.currency);
  const valid = /^[A-Z]{3}$/.test(f.currency) && (!sales || collectors.data?.some(x => x.collectorNo === f.collectorNo)) && minor !== null && f.at && receiver?.trim() && f.bankRef.trim() && (sales || f.evidenceKey) && f.reason.trim();
  return (
    <FormDialog open wide onClose={onCancel} title={claimNo ? fill(c.confirmForClaim, { no: claimNo }) : c.confirmDirect} desc={orderNo}
      submitText={c.btnSubmitConfirm} onSubmit={submit} submitting={review.sending} disabled={!valid}>
      <Notice tone="warning">{f.testPayment ? c.testReceiptHint : sales ? c.salesConfirmNotice : c.confirmNotice}</Notice>
      {claim && <p className="txt-caption text-muted-foreground">{fill(c.claimDeclaredEcho, { amount: toMajorInput(claim.declaredAmount), at: fmtAt(claim.declaredPaidAt), ref: claim.bankReference || "—" })}</p>}
      {!receiver?.trim() && <Notice tone="warning">{c.receiverMissing}</Notice>}
      <fieldset disabled={review.sending} className="space-y-3">
        {sales && docs.data?.testAllowed && <CheckboxField label={c.testReceipt} checked={f.testPayment} onChange={v=>setF(x=>({...x,testPayment:v===true,at:receiptTimeForMode(v===true),bankRef:v===true?`TEST-${newOpNo("CFM")}`:"",reason:v===true?c.testReceipt:""}))}/>}
        {sales && <p className="txt-caption text-muted-foreground">{c.docsLater}</p>}
        {sales && <div className="space-y-1">
          <Label htmlFor="cf-collector" required>{c.fieldCollector}</Label>
          <Select id="cf-collector" value={f.collectorNo} onChange={e => setF(x => ({ ...x, collectorNo: e.target.value }))}>
            <option value="">{c.pickCollector}</option>
            {collectors.data?.map(x => <option key={x.collectorNo} value={x.collectorNo}>{x.displayName}</option>)}
          </Select>
          {!!collectors.error && <Notice tone="danger">{describeError(collectors.error)}</Notice>}
          {!collectors.isFetching && !collectors.error && !collectors.data?.length && <Notice tone="warning">{c.collectorsEmpty}</Notice>}
        </div>}

        <EvidenceBox c={c} storeNo={storeNo} orderNo={orderNo} purposes={["PLATFORM_RECEIPT"]} selected={f.evidenceKey}
          onSelect={(k) => setF((x) => ({ ...x, evidenceKey: k }))} />
        <div className="grid gap-3 md:grid-cols-2">
          <div className="space-y-1">
            <Label htmlFor="cf-currency" required>{c.fieldActualCurrency}</Label>
            <Input id="cf-currency" maxLength={3} value={f.currency} onChange={e => setF(x => ({ ...x, currency: e.target.value.toUpperCase() }))} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="cf-amt" required>{fill(c.fieldActualAmount, { cur: f.currency })}</Label>
            <Input id="cf-amt" inputMode="decimal" value={f.amount} invalid={!!f.amount && minor === null} onChange={(e) => setF((x) => ({ ...x, amount: e.target.value }))} />
            {mismatch && <p className="txt-caption text-destructive">{fill(c.amountMismatchHint, { want: toMajorInput(payable) })}</p>}
          </div>
          <div className="space-y-1">
            <Label htmlFor="cf-at" required>{c.fieldActualPaidAt}</Label>
            <Input id="cf-at" type="datetime-local" step={1} value={f.at} onChange={(e) => setF((x) => ({ ...x, at: e.target.value }))} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="cf-recv" required>{c.fieldReceiver}</Label>
            <div id="cf-recv" className="txt-body">{Object.entries(instructions.instructions).map(([k, v]) => `${k}: ${v}`).join(" · ") || "—"}</div>
          </div>
          <div className="space-y-1">
            <Label htmlFor="cf-ref" required>{sales ? c.fieldSalesReference : c.fieldBankRef}</Label>
            <Input id="cf-ref" value={f.bankRef} onChange={(e) => setF((x) => ({ ...x, bankRef: e.target.value }))} />
          </div>
        </div>
        <CheckboxField label={c.fieldHistorical} checked={f.historical} onChange={(v) => setF((x) => ({ ...x, historical: v === true }))} />
        <div className="space-y-1">
          <Label htmlFor="cf-reason" required>{c.fieldReason}</Label>
          <Textarea id="cf-reason" value={f.reason} onChange={(v) => setF((x) => ({ ...x, reason: v }))} />
        </div>
      </fieldset>
      <ReviewProblem review={review} />
    </FormDialog>
  );
}

/** 只追加资料，不再次核款 */
export function SupplementDialog({ c, storeNo, orderNo, confirmationActionNo, review, onClose }: {
  c: MallCopy; storeNo: string; orderNo: string; confirmationActionNo: string; review: OfflineReview; onClose: () => void;
}) {
  const [note, setNote] = React.useState("");
  const [key, setKey] = React.useState("");
  return (
    <FormDialog open wide onClose={onClose} title={c.supplement} desc={confirmationActionNo} submitText={c.btnSave}
      disabled={!note.trim() && !key} submitting={review.sending}
      onSubmit={() => review.start(() => ({ kind: "supplement", request: { actionNo: newOpNo("docs"), confirmationActionNo, note: note.trim(), evidenceKeys: key ? [key] : [] } }))}>
      <p className="txt-caption text-muted-foreground">{c.supplementHint}</p>
      <fieldset disabled={review.sending} className="space-y-3">
        <div className="space-y-1">
          <Label htmlFor="supplement-note">{c.supplementNote}</Label>
          <Textarea id="supplement-note" maxLength={1024} value={note} onChange={setNote} />
        </div>
        <EvidenceBox c={c} storeNo={storeNo} orderNo={orderNo} purposes={["PLATFORM_RECEIPT"]} selected={key} onSelect={setKey} />
      </fieldset>
      <ReviewProblem review={review} />
    </FormDialog>
  );
}
