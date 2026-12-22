"use client";

// 退款的两个资金动作，各一个弹窗：按审核报价批准、录入线下出款。驳回只填理由，走确认框。
import * as React from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { compareMinor, parseMajor, toMajorInput } from "@/lib/commerce-money";
import type { MallMoney, MallRefundReviewQuoteView, MallRefundView } from "@/lib/types";
import { Field, FieldGrid } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import { EvidenceBox } from "./order-evidence";
import { Money, fmtAt, type MallCopy } from "./shared";

/** 按已生成的审核报价批准：金额不得超过报价上限 */
export function RefundApproveDialog({ c, storeNo, orderNo, refund, quote, onDone, onClose }: {
  c: MallCopy; storeNo: string; orderNo: string; refund: MallRefundView; quote: MallRefundReviewQuoteView; onDone: () => void; onClose: () => void;
}) {
  const p = quote.preview;
  const [f, setF] = React.useState({ cash: p?.cashLimit ? toMajorInput(p.cashLimit) : "", credit: p?.creditLimit ? toMajorInput(p.creditLimit) : "", evidence: "" });
  const cashMinor = p?.cashLimit ? parseMajor(f.cash, p.cashLimit.currency) : null;
  const creditMinor = p?.creditLimit ? parseMajor(f.credit || "0", p.creditLimit.currency) : null;
  const within = (v: string | null, lim?: MallMoney) => v !== null && !!lim && compareMinor({ currency: lim.currency, minor: v }, lim) <= 0;
  const valid = within(cashMinor, p?.cashLimit) && within(creditMinor, p?.creditLimit) && f.evidence.trim() && (cashMinor !== "0" || creditMinor !== "0");
  const save = useMutation({
    mutationFn: () => api.approveMallRefund(storeNo, orderNo, refund.refundNo!, {
      approvalDigest: p!.approvalDigest!, reviewQuoteNo: quote.reviewQuoteNo!,
      cashAmount: { currency: p!.cashLimit!.currency, minor: cashMinor! },
      restoreCredit: { currency: p!.creditLimit!.currency, minor: creditMinor! }, reviewEvidence: f.evidence.trim(),
    }),
    onSuccess: () => { notify.success(c.toastRefundApproved); onDone(); },
  });
  return (
    <FormDialog open wide onClose={onClose} title={c.btnApprove} desc={refund.refundNo} submitText={c.btnApprove}
      disabled={!valid} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <FieldGrid>
        <Field label={c.colReviewQuote}><code className="txt-caption">{quote.reviewQuoteNo}</code></Field>
        <Field label={c.colExpires}>{fmtAt(p?.expiresAt)}</Field>
        <Field label={c.cashLimit}><Money m={p?.cashLimit} /></Field>
        <Field label={c.creditLimit}><Money m={p?.creditLimit} /></Field>
      </FieldGrid>
      <div className="grid gap-3 md:grid-cols-2">
        <div className="space-y-1">
          <Label htmlFor="rf-cash" required>{c.colCash}</Label>
          <Input id="rf-cash" inputMode="decimal" value={f.cash} invalid={!!f.cash && !within(cashMinor, p?.cashLimit)}
            onChange={(e) => setF((x) => ({ ...x, cash: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="rf-credit">{c.colRestore}</Label>
          <Input id="rf-credit" inputMode="decimal" value={f.credit} onChange={(e) => setF((x) => ({ ...x, credit: e.target.value }))} />
        </div>
      </div>
      <div className="space-y-1">
        <Label htmlFor="rf-ev" required>{c.fieldReviewEvidence}</Label>
        <Textarea id="rf-ev" value={f.evidence} maxLength={1024} onChange={(v) => setF((x) => ({ ...x, evidence: v }))} />
      </div>
    </FormDialog>
  );
}

/** 录入线下出款：银行真的打出去之后才录 */
export function RefundPayoutDialog({ c, storeNo, orderNo, refund, onDone, onClose }: {
  c: MallCopy; storeNo: string; orderNo: string; refund: MallRefundView; onDone: () => void; onClose: () => void;
}) {
  const cur = refund.cashAmount!.currency;
  const [f, setF] = React.useState({ amount: toMajorInput(refund.cashAmount!), at: "", payee: "", bankRef: "", evidenceKey: "" });
  const minor = parseMajor(f.amount, cur);
  const save = useMutation({
    mutationFn: () => api.confirmOfflineRefundPayout(storeNo, orderNo, refund.refundNo!, { actualAmount: { currency: cur, minor: minor! },
      paidOutAt: new Date(f.at).toISOString(), payeeReference: f.payee.trim(), bankReference: f.bankRef.trim(), evidenceKey: f.evidenceKey }),
    onSuccess: result => { if (result.status === "SUCCEEDED") notify.success(c.toastPayout); else notify.info(c.payoutPending); onDone(); },
  });
  const valid = minor !== null && f.at && f.payee.trim() && f.bankRef.trim() && f.evidenceKey;
  return (
    <FormDialog open wide onClose={onClose} title={c.btnPayout} desc={refund.refundNo} submitText={c.btnConfirmPayout}
      disabled={!valid} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <Notice tone="warning">{fill(c.payoutNotice, { amount: refund.cashAmount ? toMajorInput(refund.cashAmount) : "", cur })}</Notice>
      <EvidenceBox c={c} storeNo={storeNo} orderNo={orderNo} purposes={["REFUND_PROOF"]} selected={f.evidenceKey}
        onSelect={(k) => setF((x) => ({ ...x, evidenceKey: k }))} />
      <div className="grid gap-3 md:grid-cols-2">
        <div className="space-y-1">
          <Label htmlFor="po-amt" required>{c.fieldPayoutAmount}</Label>
          <Input id="po-amt" inputMode="decimal" value={f.amount} onChange={(e) => setF((x) => ({ ...x, amount: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="po-at" required>{c.fieldPaidOutAt}</Label>
          <Input id="po-at" type="datetime-local" value={f.at} onChange={(e) => setF((x) => ({ ...x, at: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="po-payee" required>{c.fieldPayee}</Label>
          <Input id="po-payee" value={f.payee} onChange={(e) => setF((x) => ({ ...x, payee: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="po-ref" required>{c.fieldBankRef}</Label>
          <Input id="po-ref" value={f.bankRef} onChange={(e) => setF((x) => ({ ...x, bankRef: e.target.value }))} />
        </div>
      </div>
    </FormDialog>
  );
}
