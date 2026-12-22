"use client";

// 线下收款的两个写动作，各一个弹窗：核款、补充收款资料。
//
// 提交后结果未明时弹窗锁住（不能关、不能再提交），只能「查询原记录」或用原请求重试 ——
// 换一个操作号重提就是第二笔核款。
import * as React from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { useFinancialLock } from "@/components/offline/financial-lock";
import { MallOfflineReviewAttempt, mallOfflineReceiver, receiptTimeForMode } from "@/lib/mall-offline-review";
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
import { OfflineReviewLock, useRefreshOrder } from "./order-refresh";
import { ActionResult, fmtAt, newOpNo, showErr, type MallCopy } from "./shared";

/** An unresolved review keeps its exact request in RAM for this mounted form. */
function useOfflineReview(c: MallCopy, storeNo: string, orderNo: string, onDone: (r: MallOfflineActionView) => void) {
  const lock = React.useContext(OfflineReviewLock);
  React.useEffect(() => () => lock(false), [lock]);
  const [attempt, setAttempt] = React.useState<MallOfflineReviewAttempt | null>(null);
  const [result, setResult] = React.useState<MallOfflineActionView | null>(null);
  const [, render] = React.useReducer((n: number) => n + 1, 0);
  const refresh = useRefreshOrder(storeNo, orderNo);
  const outcome = (r: MallOfflineActionView | null) => {
    render();
    if (!r) return;
    setResult(r); refresh();
    if (r.status === "ACCEPTED") return;
    // UNMATCHED and REJECTED must never look like an entitlement success.
    lock(false); onDone(r);
  };
  const save = useMutation({ mutationFn: (a: MallOfflineReviewAttempt) => a.submit(api, storeNo, orderNo), onSuccess: outcome, onSettled: () => render() });
  const lookup = useMutation({ mutationFn: () => attempt!.resolve((actionNo) => api.offlineAction(storeNo, orderNo, actionNo)),
    onSuccess: outcome, onSettled: () => render() });
  return { attempt, result, save, lookup,
    start: (intent: ConstructorParameters<typeof MallOfflineReviewAttempt>[0]) => {
      const a = attempt ?? new MallOfflineReviewAttempt(intent);
      lock(true); setAttempt(a); save.mutate(a);
    } };
}

function ReviewRecovery({ c, review }: { c: MallCopy; review: ReturnType<typeof useOfflineReview> }) {
  const { attempt, result, save, lookup } = review;
  if (!attempt) return null;
  const error = showErr(lookup.error ?? save.error);
  return <div className="space-y-2">
    {result && <ActionResult c={c} r={result} />}
    <Notice tone="warning">{attempt.phase === "accepted" ? c.actAcceptedHint : attempt.phase === "absent" ? c.reviewAbsent : c.reviewUnknown}</Notice>
    {!!(save.error || lookup.error) && <Notice tone="warning">{error instanceof Error ? error.message : String(error)}</Notice>}
    <Button variant="outline" loading={lookup.isPending} disabled={save.isPending} onClick={() => lookup.mutate()}>{c.reviewLookup}</Button>
    {attempt.phase === "absent" && <Button loading={save.isPending} disabled={lookup.isPending} onClick={() => save.mutate(attempt)}>{c.reviewRetry}</Button>}
  </div>;
}

/** 核款：核对申报（claimNo 有值）或直接录入实际到账 */
export function OfflineConfirmDialog({
  c, storeNo, orderNo, instructions, claimNo, claim, onDone, onCancel,
}: {
  c: MallCopy; storeNo: string; orderNo: string; instructions: MallOfflineInstructionsView; claimNo: string | null; claim?: MallOfflineClaimView;
  onDone: (r: MallOfflineActionView) => void; onCancel: () => void;
}) {
  const [actionNo] = React.useState(() => newOpNo("CFM"));
  const docs=useQuery({queryKey:["mall-offline",storeNo,orderNo,"documentation"],queryFn:()=>api.offlineReceiptDocumentation(storeNo,orderNo)});
  const payable = instructions.payable;
  const receiver = mallOfflineReceiver(instructions);
  const sales = instructions.collectionMethod === "SALES_COLLECTION";
  const collectors = useQuery({ queryKey: ["mall-sales-collectors", storeNo], queryFn: () => api.offlineCollectors(storeNo), enabled: sales });
  const review = useOfflineReview(c, storeNo, orderNo, onDone);
  const [f, setF] = React.useState({ collectorNo: "", currency: payable.currency, amount: toMajorInput(payable), at: "", bankRef: "", evidenceKey: "", historical: false, reason: "",testPayment:false });
  const minor = parseMajor(f.amount, f.currency);
  const submit = () => review.start({ kind: "confirm", request: { actionNo, claimNo: sales ? null : claimNo,
    actualAmount: { currency: f.currency, minor: minor! }, actualPaidAt: new Date(f.at).toISOString(),
    actualReceiver: receiver!, bankReference: sales ? null : f.bankRef.trim(),
    collectorNo: sales ? f.collectorNo : undefined, collectionReference: sales ? f.bankRef.trim() : undefined, evidenceKey: f.evidenceKey || null,testPayment:f.testPayment,
    historical: f.historical, reason: f.reason.trim() } });
  const mismatch = minor !== null && (minor !== payable.minor || f.currency !== payable.currency);
  const valid = /^[A-Z]{3}$/.test(f.currency) && (!sales || collectors.data?.some(x => x.collectorNo === f.collectorNo)) && minor !== null && f.at && receiver?.trim() && f.bankRef.trim() && (sales || f.evidenceKey) && f.reason.trim();
  return (
    <FormDialog open wide onClose={onCancel} title={claimNo ? fill(c.confirmForClaim, { no: claimNo }) : c.confirmDirect} desc={orderNo}
      submitText={c.btnSubmitConfirm} onSubmit={submit} submitting={review.save.isPending} locked={review.attempt !== null} disabled={!valid}>
      <Notice tone="warning">{f.testPayment ? c.testReceiptHint : sales ? c.salesConfirmNotice : c.confirmNotice}</Notice>
      {claim && <p className="txt-caption text-muted-foreground">{fill(c.claimDeclaredEcho, { amount: toMajorInput(claim.declaredAmount), at: fmtAt(claim.declaredPaidAt), ref: claim.bankReference || "—" })}</p>}
      {!receiver?.trim() && <Notice tone="warning">{c.receiverMissing}</Notice>}
      <fieldset disabled={review.attempt !== null} className="space-y-3">
        {sales && docs.data?.testAllowed && <CheckboxField label={c.testReceipt} checked={f.testPayment} onChange={v=>setF(x=>({...x,testPayment:v===true,at:receiptTimeForMode(v===true),bankRef:v===true?`TEST-${actionNo}`:"",reason:v===true?c.testReceipt:""}))}/>}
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
      <ReviewRecovery c={c} review={review} />
    </FormDialog>
  );
}

/** 只追加资料，不再次核款 */
export function SupplementDialog({ c, storeNo, orderNo, confirmationActionNo, onClose }: {
  c: MallCopy; storeNo: string; orderNo: string; confirmationActionNo: string; onClose: () => void;
}) {
  const [actionNo] = React.useState(() => newOpNo("docs"));
  const [note, setNote] = React.useState("");
  const [key, setKey] = React.useState("");
  const review = useOfflineReview(c, storeNo, orderNo, onClose);
  useFinancialLock(`supplement:${storeNo}:${orderNo}:${confirmationActionNo}`, review.attempt !== null);
  return (
    <FormDialog open wide onClose={onClose} title={c.supplement} desc={confirmationActionNo} submitText={c.btnSave}
      disabled={!note.trim() && !key} submitting={review.save.isPending} locked={review.attempt !== null}
      onSubmit={() => review.start({ kind: "supplement", request: { actionNo, confirmationActionNo, note: note.trim(), evidenceKeys: key ? [key] : [] } })}>
      <p className="txt-caption text-muted-foreground">{c.supplementHint}</p>
      <fieldset disabled={review.attempt !== null} className="space-y-3">
        <div className="space-y-1">
          <Label htmlFor="supplement-note">{c.supplementNote}</Label>
          <Textarea id="supplement-note" maxLength={1024} value={note} onChange={setNote} />
        </div>
        <EvidenceBox c={c} storeNo={storeNo} orderNo={orderNo} purposes={["PLATFORM_RECEIPT"]} selected={key} onSelect={setKey} />
      </fieldset>
      <ReviewRecovery c={c} review={review} />
    </FormDialog>
  );
}
